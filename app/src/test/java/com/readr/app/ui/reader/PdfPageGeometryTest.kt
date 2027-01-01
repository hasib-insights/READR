package com.readr.app.ui.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.readr.app.engine.pdf.PdfLine
import com.readr.app.engine.pdf.PdfPageText
import com.readr.app.engine.pdf.PdfWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    // --- handle anchors: both below the selected text -----------------------

    /** Two words on one line, the minimum shape a selection needs. */
    private fun twoWordPage(): PdfPageText {
        val w0 = PdfWord("Hello", 0, 5, Rect(72f, 100f, 130f, 112f), 0)
        val w1 = PdfWord("world", 6, 11, Rect(300f, 100f, 360f, 112f), 0)
        return PdfPageText(
            0, "Hello world",
            listOf(w0, w1),
            listOf(PdfLine(listOf(w0, w1), Rect(72f, 100f, 360f, 112f))),
        )
    }

    @Test
    fun `both handle anchors sit at the bottom edge of the selection`() {
        // Both teardrops must hang BELOW the selected text: the start anchor
        // at the bottom-LEFT of the first word, the end anchor at the
        // bottom-RIGHT of the last word — never above or inside the line.
        val sel = PdfSelection(twoWordPage(), 0, 1)
        val start = sel.startAnchorPagePoint()
        val end = sel.endAnchorPagePoint()
        assertEquals(72f, start.x, 1e-4f)
        assertEquals(112f, start.y, 1e-4f) // first word's bottom, not its top (100f)
        assertEquals(360f, end.x, 1e-4f)
        assertEquals(112f, end.y, 1e-4f) // last word's bottom, not its top (100f)
    }

    @Test
    fun `anchors convert through the drawn geometry onto the selection edges`() {
        val sel = PdfSelection(twoWordPage(), 0, 1)
        val g = geom(612f, 792f, 1080f, 2400f)
        val startSlot = sel.startAnchorSlot(g)
        val endSlot = sel.endAnchorSlot(g)
        assertEquals(g.toSlot(Offset(72f, 112f)), startSlot)
        assertEquals(g.toSlot(Offset(360f, 112f)), endSlot)
    }

    @Test
    fun `handle grab box contains the drawn teardrop at every zoom`() {
        // The grab test must cover at least the drawn dot: the teardrop
        // hangs 2..~19 dp below the anchor, and the touch box centre is
        // dropped 2 dp with a 24 dp half-extent — inside at every zoom.
        val anchor = Offset(500f, 300f)
        val centre = anchor + Offset(0f, 2f)
        assertTrue(anchor.isWithinBox(centre, 24f))
        assertTrue(anchor.plus(Offset(0f, 19f)).isWithinBox(centre, 24f))
        assertFalse(anchor.plus(Offset(0f, 30f)).isWithinBox(centre, 24f))
        // A press right on the teardrop's dot is a handle grab.
        assertTrue(Offset(508f, 316f).isWithinBox(centre, 24f))
    }
}
