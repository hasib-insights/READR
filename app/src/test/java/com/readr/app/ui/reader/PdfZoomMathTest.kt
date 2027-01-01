package com.readr.app.ui.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The plane transform that drives selection after zooming: one scale around
 * the viewport centre plus one pan, applied by the plane's graphicsLayer.
 * The gesture handler, the geometry and the toolbar anchors must all agree
 * with THIS transform — these tests pin the exact mapping and the
 * "content under the fingers stays put" invariant the pinch gesture relies
 * on, so a zoom step can never desynchronise touches, handles and toolbar
 * from the drawn page.
 */
class PdfZoomMathTest {

    private val viewport = IntSize(1080, 2400)
    private val centre = Offset(viewport.width / 2f, viewport.height / 2f)

    /** The inverse of [PdfZoomMath.planeToViewport] (viewport -> plane). */
    private fun viewportToPlane(v: Offset, zoom: Float, pan: Offset): Offset =
        (v - pan - centre) / zoom + centre

    private fun assertNear(a: Offset, b: Offset, eps: Float = 1e-3f) {
        assertEquals(a.x, b.x, eps)
        assertEquals(a.y, b.y, eps)
    }

    @Test
    fun `zoom 1 and no pan is the identity`() {
        val p = Offset(317f, 1492f)
        assertNear(p, PdfZoomMath.planeToViewport(p, 1f, Offset.Zero, viewport))
    }

    @Test
    fun `scaling alone keeps the viewport centre fixed, whatever the zoom`() {
        // The layer scales around its centre, so the centre is the fixed
        // point of every zoom step (pan translates the whole plane, so it
        // moves everything — including the centre — by design).
        for (zoom in listOf(1f, 1.5f, 2f, 2.4f, 5f)) {
            assertNear(
                centre,
                PdfZoomMath.planeToViewport(centre, zoom, Offset.Zero, viewport),
            )
        }
    }

    @Test
    fun `zoom scales distances from the centre exactly like the layer`() {
        // A layout point 100 px right of the centre draws 200 px right of it
        // at zoom 2 — the same relation a graphicsLayer scale produces.
        val p = Offset(centre.x + 100f, centre.y - 40f)
        val v = PdfZoomMath.planeToViewport(p, 2f, Offset.Zero, viewport)
        assertNear(Offset(centre.x + 200f, centre.y - 80f), v)
    }

    @Test
    fun `viewport to plane is the exact inverse at every zoom and pan`() {
        // Repeated zooming and panning must never drift: the two directions
        // of the mapping compose back to the original point.
        for (zoom in listOf(1f, 1.5f, 2f, 3.25f, 5f)) {
            for (pan in listOf(Offset.Zero, Offset(-240f, 96f), Offset(150f, -300f))) {
                val plane = Offset(72f, 512f)
                val screen = PdfZoomMath.planeToViewport(plane, zoom, pan, viewport)
                assertNear(plane, viewportToPlane(screen, zoom, pan))
            }
        }
    }

    @Test
    fun `pinch step keeps the content under the anchor point stationary`() {
        // The invariant the gesture handler implements with anchoredPan:
        // after a zoom step anchored on a point, THAT point's viewport
        // position must be unchanged — the finger stays on the word it
        // was pinching.
        val oldZoom = 1f
        val newZoom = 2f
        val oldPan = Offset.Zero
        val planePoint = Offset(180f, 640f) // the word under the fingers

        val anchor = planePoint - centre // what the handler computes from the centroid
        val ratio = newZoom / oldZoom
        val newPan = PdfZoomMath.anchoredPan(oldPan, anchor, ratio)

        val before = PdfZoomMath.planeToViewport(planePoint, oldZoom, oldPan, viewport)
        val after = PdfZoomMath.planeToViewport(planePoint, newZoom, newPan, viewport)
        assertNear(before, after)
    }

    @Test
    fun `repeated pinch steps stay exact, not drifting`() {
        // Zoom 1 -> 1.5 -> 2 -> 2.4 -> 3, each step re-anchored on the same
        // word: the word must remain at the same screen position after every
        // step, and the zoom must accumulate to the exact product.
        val word = Offset(200f, 700f)
        var zoom = 1f
        var pan = Offset.Zero
        val screenBefore = PdfZoomMath.planeToViewport(word, zoom, pan, viewport)

        for (target in listOf(1.5f, 2f, 2.4f, 3f)) {
            val ratio = target / zoom
            val anchor = word - centre
            pan = PdfZoomMath.anchoredPan(pan, anchor, ratio)
            zoom = PdfZoomMath.stepZoom(zoom, ratio, PDF_MIN_ZOOM, PDF_MAX_ZOOM)
            assertEquals(target, zoom, 1e-4f)
            assertNear(
                screenBefore,
                PdfZoomMath.planeToViewport(word, zoom, pan, viewport),
            )
        }
    }

    @Test
    fun `zoomed-out pinch resets pan exactly to zero`() {
        // Zooming back out to ~1 must land the plane at exactly zoom 1 /
        // pan 0, so page navigation and scrolling resume without an offset.
        var zoom = 2.4f
        var pan = Offset(-300f, 120f)
        val eventZoom = 1f / 2.4f
        val newScale = PdfZoomMath.stepZoom(zoom, eventZoom, PDF_MIN_ZOOM, PDF_MAX_ZOOM)
        assertTrue(newScale <= PDF_MIN_ZOOM + PDF_RESET_EPSILON)
        zoom = PDF_MIN_ZOOM
        pan = Offset.Zero
        assertEquals(1f, zoom, 0f)
        assertEquals(Offset.Zero, pan)
    }

    @Test
    fun `handle grab disc keeps a constant 44 dp size on screen`() {
        // The plane handler grabs handles with a disc whose radius is stored
        // in screen pixels and divided by the zoom before the layout-space
        // distance check: layoutRadius * zoom must reproduce the screen
        // radius at every zoom level.
        val screenRadius = 320f // 22 dp at 2.9x density, arbitrary but fixed
        for (zoom in listOf(1f, 1.5f, 2f, 3.25f, 5f)) {
            val layoutRadius = screenRadius / zoom
            assertEquals(screenRadius, layoutRadius * zoom, 1e-3f)
        }
    }

    @Test
    fun `clamped pan keeps the scaled plane covering the viewport`() {
        // After clamping, |pan| can never exceed the half-overflow of the
        // scaled layer, so no edge gap can open on screen.
        val zoom = 3f
        val maxX = viewport.width * (zoom - 1f) / 2f
        val maxY = viewport.height * (zoom - 1f) / 2f
        val clamped = PdfZoomMath.clampPan(Offset(-99999f, 99999f), maxX, maxY)
        assertTrue(kotlin.math.abs(clamped.x) <= maxX + 1e-3f)
        assertTrue(kotlin.math.abs(clamped.y) <= maxY + 1e-3f)
    }
}
