package com.readr.app.ui.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect

/**
 * The exact drawn geometry of one PDF page inside its layout slot.
 *
 * A PDF page is measured in points; READR renders it into a bitmap and
 * Compose then draws that bitmap scaled to the SLOT WIDTH
 * (ContentScale.FillWidth) and centred vertically inside the slot
 * (Alignment.Center — cropped top and bottom when it overflows). Selection
 * must go through THIS drawn geometry: the bitmap's own pixel scale never
 * appears on screen, and mapping touches with the bitmap scale instead of
 * the slot scale is exactly what made selection land near — but not on —
 * the word under the finger.
 *
 * One instance answers both directions:
 *
 *  - touch -> document: [toPage] converts a slot pixel into page points
 *    for word hit-testing;
 *  - document -> screen: [toSlot] / [toSlotRect] convert word boxes from
 *    the text layer into slot pixels for highlights, handles and toolbar
 *    anchors.
 *
 * Pure math with no Android runtime dependency, so unit tests pin down the
 * exact scale, centring and crop behaviour.
 */
internal class PdfPageGeometry private constructor(
    /** Page points -> slot pixels. */
    val scale: Float,
    val originX: Float,
    val originY: Float,
) {
    /** Page point -> slot pixel. */
    fun toSlot(page: Offset): Offset =
        Offset(page.x * scale + originX, page.y * scale + originY)

    /** Slot pixel -> page point. */
    fun toPage(slot: Offset): Offset =
        Offset((slot.x - originX) / scale, (slot.y - originY) / scale)

    /** Page-point rect -> slot-pixel rect. */
    fun toSlotRect(rect: Rect): Rect {
        val a = toSlot(Offset(rect.left, rect.top))
        val b = toSlot(Offset(rect.right, rect.bottom))
        return Rect(a.x, a.y, b.x, b.y)
    }

    companion object {
        /**
         * Fit-width draw geometry, matching how the page image is actually
         * drawn: the bitmap is scaled uniformly so its width equals the slot
         * width, and the drawn page is centred vertically inside the slot.
         * A page taller than the slot gets a negative [originY] — exactly
         * the equal top/bottom crop ContentScale.FillWidth produces.
         */
        fun fitWidth(pageW: Float, pageH: Float, slotW: Float, slotH: Float): PdfPageGeometry {
            require(pageW > 0f && pageH > 0f && slotW > 0f && slotH > 0f) {
                "fitWidth needs positive page and slot sizes"
            }
            val scale = slotW / pageW
            val drawnH = pageH * scale
            return PdfPageGeometry(scale, 0f, (slotH - drawnH) / 2f)
        }
    }
}

/**
 * The two handle anchor points of a selection, in PAGE POINTS. Both anchors
 * sit at the BOTTOM edge of the selection's outermost word — the start
 * handle at the bottom-left corner of the first selected word, the end
 * handle at the bottom-right corner of the last selected word — so both
 * teardrops hang BELOW the selected text, like the standard Android text
 * selection look. Kept here so the drawn handles and the zoom-safe hit test
 * below use one definition.
 */
internal fun PdfSelection.startAnchorPagePoint(): Offset {
    val (b0, _) = pageText.endBoxes(firstWord, lastWord)
    return Offset(b0.left, b0.bottom)
}

internal fun PdfSelection.endAnchorPagePoint(): Offset {
    val (_, b1) = pageText.endBoxes(firstWord, lastWord)
    return Offset(b1.right, b1.bottom)
}

/** Slot-pixel anchor of the start handle for [selection] on its page. */
internal fun PdfSelection.startAnchorSlot(geom: PdfPageGeometry): Offset =
    geom.toSlot(startAnchorPagePoint())

/** Slot-pixel anchor of the end handle for [selection] on its page. */
internal fun PdfSelection.endAnchorSlot(geom: PdfPageGeometry): Offset =
    geom.toSlot(endAnchorPagePoint())

/** Reusable point-in-disc check for zoom-safe grab tests. */
internal fun Offset.isWithinDisc(centre: Offset, radius: Float): Boolean {
    val dx = x - centre.x
    val dy = y - centre.y
    return dx * dx + dy * dy <= radius * radius
}

/**
 * Reusable point-in-box check: the handle grab test compares against the
 * handle's touch box, whose rectangle (unlike a disc) matches the drawn
 * touch surface exactly — corners included — at every zoom level.
 */
internal fun Offset.isWithinBox(centre: Offset, halfExtent: Float): Boolean {
    val dx = kotlin.math.abs(x - centre.x)
    val dy = kotlin.math.abs(y - centre.y)
    return dx <= halfExtent && dy <= halfExtent
}
