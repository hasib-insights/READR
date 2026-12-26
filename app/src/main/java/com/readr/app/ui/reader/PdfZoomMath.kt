package com.readr.app.ui.reader

import androidx.compose.ui.geometry.Offset

/**
 * Pure zoom math for the PDF surface. Kept free of anything but geometry so
 * the unit tests exercise the exact transformation the gesture handler
 * applies on screen.
 *
 * The whole document is ONE plane: a single scale + pan is applied to the
 * container that holds every page (see [PdfContent]), so these helpers are
 * evaluated once per gesture event against the viewport — never per page.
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
}
