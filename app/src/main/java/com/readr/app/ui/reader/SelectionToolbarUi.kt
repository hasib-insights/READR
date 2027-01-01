package com.readr.app.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Soft light-blue wash behind the selected characters — clearly visible on
 * cream paper and dark themes alike while the glyphs stay readable.
 */
internal val SelectionHighlight = Color(0x66A8D2FF)

/** Dark warm toolbar so it reads on both the paper and the PDF themes. */
internal val SelectionBarBg = Color(0xE61C1A17)
internal val SelectionBarFg = Color(0xFFD8CFBC)

/** Sage accent for the toolbar actions. */
internal val SelectionAccent = Color(0xFF9DBE8C)

/**
 * Soft blue for the selection handles — coherent with the highlight and
 * quiet on both the paper and the PDF themes.
 */
internal val SelectionHandleAccent = Color(0xFF5B9BE8)

/**
 * Side of the invisible touch box around each selection handle, in dp.
 * The plane gesture handler uses the same rectangle (via the shared
 * constants below) so a press anywhere on the box belongs to the handle —
 * never to a fresh long-press — and the grab area equals the drawn touch
 * surface at every zoom level.
 */
internal const val SELECTION_HANDLE_TOUCH_DP = 48

/**
 * How far the touch box's centre sits BELOW the selection edge (the tip the
 * stem points at). Both handles hang under the selected text; shifting the
 * box centre down keeps the visible dot fully inside the touchable area
 * while still covering the text just above the edge.
 */
internal const val SELECTION_HANDLE_CENTER_DROP_DP = 2

/**
 * Top offset of the teardrop inside the touch box, in dp: the stem starts
 * exactly on the selection edge (half box − center drop) and the dot hangs
 * below it, fully inside the box.
 */
internal const val SELECTION_HANDLE_DOT_TOP_DP = (SELECTION_HANDLE_TOUCH_DP / 2) - SELECTION_HANDLE_CENTER_DROP_DP

/**
 * The selection toolbar: exactly Copy and Translate — small, dark, sage
 * accent, nothing else. Shown near the selection, hidden as soon as the
 * selection clears. The toolbar owns every touch on its own body (padding,
 * divider, edges): taps there must never fall through to the reading
 * surface, where they would be read as "tap outside" and wipe the very
 * selection the user is working with.
 */
@Composable
fun SelectionToolbar(
    onCopy: () -> Unit,
    onTranslate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = SelectionBarBg,
        shadowElevation = 8.dp,
        modifier = modifier.pointerInput(Unit) { detectTapGestures(onTap = { }) },
    ) {
        Row(
            Modifier
                .height(44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolbarAction(Icons.Filled.ContentCopy, "Copy", onCopy)
            ToolbarDivider()
            ToolbarAction(Icons.Filled.Translate, "Translate", onTranslate)
        }
    }
}

@Composable
private fun ToolbarAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = SelectionAccent,
            modifier = Modifier.size(16.dp),
        )
        Text(
            label,
            color = SelectionBarFg,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}

@Composable
private fun ToolbarDivider() {
    Box(
        Modifier
            .width(1.dp)
            .height(20.dp)
    )
}

/**
 * One selection handle: a blue teardrop whose stem tip lands exactly on the
 * selection edge and whose dot hangs BELOW the selected text — the standard
 * Android selection look, identical for both the start and the end handle.
 * [anchor] is in the caller's local pixel coordinates (bottom edge of the
 * first / last selected character box); drag deltas are reported in the same
 * space so the caller can extend the selection.
 *
 * The visible dot is 16 dp, but the touch surface is a 48 dp box around the
 * teardrop, so grabbing and dragging an edge is easy while the visual stays
 * minimal.
 */
@Composable
fun SelectionHandle(
    anchor: Offset,
    isStart: Boolean,
    onDrag: (Offset) -> Unit,
    onDragStarted: () -> Unit = {},
    onDragEnded: () -> Unit = {},
) {
    val touchPx = with(LocalDensity.current) { SELECTION_HANDLE_TOUCH_DP.dp.toPx() }
    val dropPx = with(LocalDensity.current) { SELECTION_HANDLE_CENTER_DROP_DP.dp.toPx() }
    val anchorX = anchor.x
    val anchorY = anchor.y
    Box(
        Modifier
            // Touch box: centred horizontally on the edge, centre shifted
            // slightly below it so the hanging dot stays inside the box.
            .offset {
                IntOffset(
                    (anchorX - touchPx / 2).roundToInt(),
                    (anchorY + dropPx - touchPx / 2).roundToInt(),
                )
            }
            .size(SELECTION_HANDLE_TOUCH_DP.dp)
            .pointerInput(isStart) {
                detectDragGestures(
                    onDragStart = { onDragStarted() },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        onDrag(dragAmount)
                    },
                    onDragEnd = { onDragEnded() },
                    onDragCancel = { onDragEnded() },
                )
            },
    ) {
        // Both handles hang below the edge: stem from the tip, dot under it.
        HandleDot(
            modifier = Modifier.offset(
                x = ((SELECTION_HANDLE_TOUCH_DP - 16) / 2).dp,
                y = SELECTION_HANDLE_DOT_TOP_DP.dp,
            ),
        )
    }
}

@Composable
private fun HandleDot(modifier: Modifier = Modifier) {
    Canvas(modifier.size(16.dp)) {
        val stroke = 1.6.dp.toPx()
        drawLine(
            SelectionHandleAccent,
            start = Offset(size.width / 2f, 0f),
            end = Offset(size.width / 2f, size.height * 0.62f),
            strokeWidth = stroke,
        )
        drawCircle(
            SelectionHandleAccent,
            radius = size.minDimension / 2f,
            center = Offset(size.width / 2f, size.height * 0.66f),
        )
    }
}

/** Quiet confirmation after Copy. */
@Composable
fun CopiedPill(visible: Boolean, modifier: Modifier = Modifier) {
    Pill(visible, modifier) {
        Text("Copied", color = SelectionAccent, style = MaterialTheme.typography.labelMedium)
    }
}

/** Scanned/image-only page: no text layer exists — say so, offer nothing fake. */
@Composable
fun ScannedPageHint(visible: Boolean, modifier: Modifier = Modifier) {
    Pill(visible, modifier) {
        Text(
            "Scanned page — OCR is needed for text selection",
            color = SelectionBarFg,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
private fun Pill(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier,
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = SelectionBarBg,
            shadowElevation = 4.dp,
        ) {
            Box(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) { content() }
        }
    }
}
