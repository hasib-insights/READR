package com.readr.app.ui.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The exact page geometry PDF selection relies on: fit-width scale, vertical
 * centring inside the slot, equal top/bottom crop for tall pages, and the
 * two conversion directions (touch -> document points, document -> slot
 * pixels) round-tripping exactly. These tests pin the mapping that keeps
 * selection, highlights and handles on the real glyphs.
 */
class PdfPageGeometryTest {

    private fun geom(pageW: Float, pageH: Float, slotW: Float, slotH: Float) =
        PdfPageGeometry.fitWidth(pageW, pageH, slotW, slotH)

    @Test
    fun `scale follows the slot width, not the bitmap width`() {
        // A4-ish page (612 x 792 pt) drawn into a 1080 px wide slot. The
        // bitmap's own pixel width is a render-resolution detail and must
        // never leak into the mapping.
        val g = geom(612f, 792f, 1080f, 2400f)
        assertEquals(1080f / 612f, g.scale, 1e-4f)
        assertEquals(1080f, g.toSlot(Offset(612f, 0f)).x, 1e-3f)
        assertEquals(0f, g.toSlot(Offset(0f, 0f)).x, 1e-3f)
    }

    @Test
    fun `page shorter than the slot is centred vertically`() {
        // Drawn height = 792 * (1080 / 612) = 1397.65 px, centred in 2400 px.
        val g = geom(612f, 792f, 1080f, 2400f)
        val expectedOriginY = (2400f - 792f * (1080f / 612f)) / 2f
        assertEquals(expectedOriginY, g.originY, 1e-3f)
        assertEquals(expectedOriginY, g.toSlot(Offset(0f, 0f)).y, 1e-3f)      // page top
        assertEquals(2400f - expectedOriginY, g.toSlot(Offset(0f, 792f)).y, 1e-3f) // page bottom
    }

    @Test
    fun `page taller than the slot is cropped equally top and bottom`() {
        val g = geom(612f, 1400f, 1080f, 1400f)
        val drawnH = 1400f * (1080f / 612f)
        assertEquals((1400f - drawnH) / 2f, g.originY, 1e-3f)
        assertTrue("tall pages must crop, not letterbox", g.originY < 0f)
    }

    @Test
    fun `vertical mode slot matches the page exactly so origin is zero`() {
        // The column item is sized by the page aspect: slotH == drawnH.
        val slotW = 1080f
        val g = geom(612f, 792f, slotW, slotW * 792f / 612f)
        assertEquals(0f, g.originY, 1e-3f)
        assertEquals(0f, g.originX, 1e-4f)
    }

    @Test
    fun `touch and highlight conversions round-trip`() {
        val g = geom(612f, 792f, 1080f, 2400f)
        val word = Rect(72f, 100f, 200f, 112f) // a word box in page points
        val slotRect = g.toSlotRect(word)
        assertEquals(word.left * g.scale, slotRect.left, 1e-3f)
        assertEquals(g.toSlot(Offset(word.left, word.top)), Offset(slotRect.left, slotRect.top))
        assertEquals(g.toSlot(Offset(word.right, word.bottom)), Offset(slotRect.right, slotRect.bottom))

        // A touch at the centre of the DRAWN box converts back onto the word.
        val touch = Offset(
            (slotRect.left + slotRect.right) / 2f,
            (slotRect.top + slotRect.bottom) / 2f,
        )
        val pagePt = g.toPage(touch)
        assertTrue(pagePt.x > word.left && pagePt.x < word.right)
        assertTrue(pagePt.y > word.top && pagePt.y < word.bottom)
    }

    @Test
    fun `selection handle anchors sit on the first and last word`() {
        // Anchor points derive from the end word boxes, so a fixed geometry
        // must place them exactly on the box corners they describe.
        val g = geom(612f, 792f, 1080f, 2400f)
        val first = Rect(72f, 100f, 130f, 112f)
        val last = Rect(300f, 100f, 360f, 112f)
        val startRoundTrip = g.toPage(g.toSlot(Offset(first.left, first.top)))
        val endRoundTrip = g.toPage(g.toSlot(Offset(last.right, last.top)))
        assertEquals(first.left, startRoundTrip.x, 1e-3f)
        assertEquals(first.top, startRoundTrip.y, 1e-3f)
        assertEquals(last.right, endRoundTrip.x, 1e-3f)
        assertEquals(last.top, endRoundTrip.y, 1e-3f)
        val slotStart = g.toSlot(Offset(first.left, first.top))
        val slotEnd = g.toSlot(Offset(last.right, last.top))
        assertTrue(slotEnd.x > slotStart.x)
    }
}
