package com.readr.app.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.material.icons.filled.BookmarkBorder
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

/** Soft sage highlight behind the selected characters. */
internal val SelectionHighlight = Color(0x2E7A9B76)

/** Dark warm toolbar so it reads on both the paper and the PDF themes. */
internal val SelectionBarBg = Color(0xE61C1A17)
internal val SelectionBarFg = Color(0xFFD8CFBC)

/** Sage accent for the toolbar actions and handles. */
internal val SelectionAccent = Color(0xFF9DBE8C)

/**
 * The selection toolbar: Copy / Translate (+ Highlight for text documents),
 * small and dark with a sage accent. Shown near the selection, hidden as
 * soon as the selection clears.
 */
@Composable
fun SelectionToolbar(
    onCopy: () -> Unit,
    onTranslate: () -> Unit,
    onHighlight: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = SelectionBarBg,
        shadowElevation = 8.dp,
        modifier = modifier,
    ) {
        Row(
            Modifier
                .height(44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolbarAction(Icons.Filled.ContentCopy, "Copy", onCopy)
            ToolbarDivider()
            ToolbarAction(Icons.Filled.Translate, "Translate", onTranslate)
            if (onHighlight != null) {
                ToolbarDivider()
                ToolbarAction(Icons.Filled.BookmarkBorder, "Highlight", onHighlight)
            }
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
 * One selection handle: sage dot with a stem pointing up at the selection
 * edge. [anchor] is in the caller's local pixel coordinates (top of the
 * first / last selected character box); drag deltas are reported in the
 * same space so the caller can extend the selection.
 */
@Composable
fun SelectionHandle(
    anchor: Offset,
    isStart: Boolean,
    onDrag: (Offset) -> Unit,
    onDragStarted: () -> Unit = {},
    onDragEnded: () -> Unit = {},
) {
    val density = LocalDensity.current
    val dotPx = with(density) { 14.dp.toPx() }
    val stemPx = with(density) { 8.dp.toPx() }
    val anchorX = anchor.x
    val anchorY = anchor.y
    Box(
        Modifier
            // The stem tip touches the selection edge; the dot hangs below.
            .offset { IntOffset((anchorX - dotPx / 2).roundToInt(), (anchorY - stemPx).roundToInt()) }
            .size(36.dp)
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
        contentAlignment = Alignment.TopCenter,
    ) {
        HandleDot(isStart)
    }
}

@Composable
private fun HandleDot(isStart: Boolean) {
    Canvas(Modifier.size(14.dp)) {
        val stroke = 1.6.dp.toPx()
        drawLine(
            SelectionAccent,
            start = Offset(size.width / 2f, if (isStart) 0f else size.height),
            end = Offset(size.width / 2f, size.height * 0.62f),
            strokeWidth = stroke,
        )
        drawCircle(
            SelectionAccent,
            radius = size.minDimension / 2f,
            center = Offset(size.width / 2f, if (isStart) size.height * 0.66f else size.height * 0.34f),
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
