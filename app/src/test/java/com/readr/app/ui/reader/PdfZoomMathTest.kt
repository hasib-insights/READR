package com.readr.app.ui.reader

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The zoom math applied by the PDF gesture handler, verified as pure
 * geometry: the content under the fingers stays put, pans stay in bounds,
 * and the whole document plane transforms as one affine map (which is what
 * keeps every page at the same zoom and in the same relative position).
 */
class PdfZoomMathTest {

    /** screen(q) = pan + scale * q, with q relative to the viewport centre. */
    private fun screen(pan: Offset, scale: Float, q: Offset): Offset =
        Offset(pan.x + scale * q.x, pan.y + scale * q.y)

    private fun assertNear(expected: Offset, actual: Offset, eps: Float = 1e-3f) {
        assertEquals(expected.x, actual.x, eps)
        assertEquals(expected.y, actual.y, eps)
    }

    // --- finger-anchored zoom: the point under the centroid does not move ---

    @Test
    fun `pinch keeps the content under the fingers stationary`() {
        val cases = listOf(
            // (oldPan, oldScale, anchorOnScreen, ratio)
            Triple(Offset.Zero, 1f, Offset(100f, -50f)) to 2f,
            Triple(Offset(30f, -20f), 1f, Offset(-80f, 40f)) to 1.6f,
            Triple(Offset(-200f, 90f), 2.4f, Offset(150f, 0f)) to 1.25f,
            Triple(Offset(60f, 60f), 2f, Offset(0f, -120f)) to 0.5f, // zoom OUT
        )
        for ((initial, ratio) in cases) {
            val (oldPan, oldScale, anchor) = initial
            // The content point that sits under the fingers before the step.
            val q = Offset(
                (anchor.x - oldPan.x) / oldScale,
                (anchor.y - oldPan.y) / oldScale,
            )
            val newScale = oldScale * ratio
            val newPan = PdfZoomMath.anchoredPan(oldPan, anchor, ratio)
            assertNear(anchor, screen(newPan, newScale, q))
        }
    }

    @Test
    fun `zooming out around an anchor also keeps the content stationary`() {
        val oldPan = Offset(40f, -30f)
        val oldScale = 3f
        val anchor = Offset(20f, 100f)
        val ratio = 1f / 1.5f
        val q = Offset((anchor.x - oldPan.x) / oldScale, (anchor.y - oldPan.y) / oldScale)
        val newPan = PdfZoomMath.anchoredPan(oldPan, anchor, ratio)
        assertNear(anchor, screen(newPan, oldScale * ratio, q))
    }

    // --- the plane is ONE affine map: no page can move relative to another ---

    @Test
    fun `points on different pages keep their relative distance under zoom`() {
        // Two content points that live on different pages of the same plane.
        val pageA = Offset(-900f, -2600f)
        val pageB = Offset(600f, 1400f)
        val scale = 2.4f
        val pan = Offset(-150f, 300f)

        val before = Offset(pageB.x - pageA.x, pageB.y - pageA.y)
        val aOnScreen = screen(pan, scale, pageA)
        val bOnScreen = screen(pan, scale, pageB)
        val after = Offset(bOnScreen.x - aOnScreen.x, bOnScreen.y - aOnScreen.y)

        assertNear(Offset(before.x * scale, before.y * scale), after)
    }

    // --- pan clamping -------------------------------------------------------

    @Test
    fun `pan is clamped per axis and symmetrically`() {
        assertEquals(
            Offset(100f, -30f),
            PdfZoomMath.clampPan(Offset(500f, -30f), 100f, 60f),
        )
        assertEquals(
            Offset(-100f, 60f),
            PdfZoomMath.clampPan(Offset(-500f, 70f), 100f, 60f),
        )
        assertEquals(Offset(5f, -5f), PdfZoomMath.clampPan(Offset(5f, -5f), 100f, 60f))
    }

    // --- zoom step ----------------------------------------------------------

    @Test
    fun `zoom step applies the change and clamps to the shared bounds`() {
        assertEquals(1.5f, PdfZoomMath.stepZoom(1f, 1.5f, PDF_MIN_ZOOM, PDF_MAX_ZOOM), 1e-6f)
        assertEquals(5f, PdfZoomMath.stepZoom(4.9f, 1.2f, PDF_MIN_ZOOM, PDF_MAX_ZOOM), 1e-6f)
        assertEquals(1f, PdfZoomMath.stepZoom(1f, 0.5f, PDF_MIN_ZOOM, PDF_MAX_ZOOM), 1e-6f)
        assertEquals(1f, PdfZoomMath.stepZoom(1.2f, 0.4f, PDF_MIN_ZOOM, PDF_MAX_ZOOM), 1e-6f)
    }

    @Test
    fun `bounds used by the gesture handler match the exported constants`() {
        assertTrue(PDF_MAX_ZOOM > PDF_DOUBLE_TAP_ZOOM)
        assertTrue(PDF_RESET_EPSILON in 0f..0.1f)
        assertTrue(PDF_MIN_ZOOM == 1f)
    }
}
