package com.readr.app.ui.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize

/**
 * Pure zoom math for the PDF surface. Kept free of anything but geometry so
 * the unit tests exercise the exact transformation the gesture handler
 * applies on screen.
 *
 * The whole document is ONE plane: a single scale + pan is applied to the
 * container that holds every page (see [PdfContent]), so these helpers are
 * evaluated once per gesture event against the viewport — never per page.
 *
 * The plane transform this object describes is the one the plane's
 * [androidx.compose.ui.graphics.graphicsLayer] block applies: content is
 * scaled around the viewport centre (TransformOrigin.Center) and then moved
 * by [pan]. Selection math lives in plane LAYOUT space (the unzoomed space
 * inside that layer) and steps out to the screen only through
 * [planeToViewport].
 */
internal object PdfZoomMath {

    /**
     * The pan step that keeps the content under the fingers stationary.
     * With the layer scaled around its centre, a content point q (relative
     * to the centre) sits at `pan + scale * q` on screen. Solving
     * `newPan + newScale * q = oldPan + oldScale * q` for the point that was
     * under the centroid gives `newPan = anchor * (1 - ratio) + pan * ratio`.
     */
    fun anchoredPan(currentPan: Offset, anchor: Offset, ratio: Float): Offset =
        anchor * (1f - ratio) + currentPan * ratio

    /** Bounds the pan per axis so the scaled viewport still covers the screen. */
    fun clampPan(pan: Offset, maxX: Float, maxY: Float): Offset =
        Offset(pan.x.coerceIn(-maxX, maxX), pan.y.coerceIn(-maxY, maxY))

    /** One pinch step of zoom, clamped to the shared bounds. */
    fun stepZoom(current: Float, zoomChange: Float, min: Float, max: Float): Float =
        (current * zoomChange).coerceIn(min, max)

    /**
     * Plane layout point -> viewport point through the plane transform:
     * `pan + centre + zoom * (plane - centre)`. This is the exact transform
     * the plane's graphicsLayer paints with, so screen-space anchors (the
     * selection toolbar, the copied pill) computed through it land on the
     * same pixels the plane drew — at every zoom level and pan offset.
     *
     * It is also the inverse of what Compose hit-testing does to pointer
     * positions delivered INSIDE the layer (NodeCoordinator.fromParentPosition
     * maps them down with the inverse layer transform), which is why the
     * plane gesture handlers already receive plane layout points.
     */
    fun planeToViewport(plane: Offset, zoom: Float, pan: Offset, viewport: IntSize): Offset {
        val centre = Offset(viewport.width / 2f, viewport.height / 2f)
        return pan + centre + (plane - centre) * zoom
    }
}
