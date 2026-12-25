package com.readr.app.ui.reader

import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.readr.app.domain.model.TextBlock
import com.readr.app.domain.model.TextDocument
import kotlinx.coroutines.yield

/**
 * Result of horizontal-mode text pagination: the flat block stream (EPUB /
 * DOCX / TXT) split into viewport-sized pages, plus a block→page lookup used
 * for position round-trips between the two navigation modes, the page slider
 * and chapter jumps.
 */
class TextPages(
    val pages: List<List<Int>>,
    totalBlocks: Int,
) {
    /** Page index for every flat block index. */
    val blockToPage: IntArray = IntArray(totalBlocks).also { map ->
        pages.forEachIndexed { pageIndex, page ->
            page.forEach { block -> if (block < map.size) map[block] = pageIndex }
        }
    }

    val pageCount: Int get() = pages.size

    fun pageOf(block: Int): Int = blockToPage.getOrElse(block) { 0 }

    fun firstBlockOf(page: Int): Int = pages.getOrNull(page)?.firstOrNull() ?: 0
}

/**
 * Paginates [document] into pages of [pageHeightPx] using the same [TextMeasurer]
 * metrics the reader renders with, so pages hold as much text as actually fits.
 * Runs on the caller's dispatcher but yields every ~40 blocks — measuring a
 * whole book is chunked, keeping the UI responsive while the pages build.
 *
 * Heights are estimates by design (images decode asynchronously, tables wrap
 * at runtime); a page that ends up slightly taller than the viewport scrolls
 * internally instead of clipping content.
 */
suspend fun buildTextPages(
    document: TextDocument,
    measurer: TextMeasurer,
    usableWidthPx: Int,
    pageHeightPx: Int,
    density: Density,
    font: FontFamily,
    fontSizeSp: Int,
    lineHeightSp: TextUnit,
): TextPages {
    if (pageHeightPx <= 0 || usableWidthPx <= 0) {
        // Degenerate viewport (layout not ready): one block per page keeps
        // navigation usable until a real pass can run.
        var flat = 0
        val fallback = ArrayList<List<Int>>()
        for (chapter in document.chapters) {
            for (bi in 0 until chapter.blockCount) {
                fallback += listOf(flat)
                flat++
            }
        }
        return TextPages(fallback, document.totalBlocks)
    }

    val pages = ArrayList<MutableList<Int>>()
    var current = ArrayList<Int>()
    var used = 0f
    var flat = 0

    for (chapter in document.chapters) {
        for (bi in 0 until chapter.blockCount) {
            val block = chapter.blockAt(bi)
            val bottomGap = with(density) {
                (if (block is TextBlock.Paragraph) 10.dp else 12.dp).toPx()
            }
            val height = blockEstimatedHeight(
                block, measurer, usableWidthPx, density, font, fontSizeSp, lineHeightSp,
            ) + bottomGap

            if (current.isNotEmpty() && used + height > pageHeightPx) {
                pages += current
                current = ArrayList()
                used = 0f
            }
            current += flat
            used += height
            flat++
            if (flat % 40 == 0) yield()
        }
    }
    if (current.isNotEmpty()) pages += current

    return TextPages(pages, document.totalBlocks)
}

/** Estimated rendered height (px) of one block, mirroring [BlockItem] styles. */
private fun blockEstimatedHeight(
    block: TextBlock,
    measurer: TextMeasurer,
    widthPx: Int,
    density: Density,
    font: FontFamily,
    fontSizeSp: Int,
    lineHeightSp: TextUnit,
): Float {
    val unit = with(density) { 1.dp.toPx() }
    return when (block) {
        is TextBlock.Paragraph -> when {
            block.imageSource != null -> 200f * unit

            block.headingLevel > 0 -> {
                val scale = when (block.headingLevel) {
                    1 -> 1.62f
                    2 -> 1.42f
                    3 -> 1.26f
                    4 -> 1.15f
                    else -> 1.05f
                }
                measurer.measure(
                    buildAnnotated(block.spans),
                    style = TextStyle(
                        fontFamily = FontFamily.Serif,
                        fontSize = (fontSizeSp * scale).sp,
                        lineHeight = (fontSizeSp * scale * 1.25f).sp,
                    ),
                    constraints = Constraints(maxWidth = widthPx),
                ).size.height + 14f * unit
            }

            block.spans.all { it.text.isBlank() } -> (fontSizeSp / 2f) * unit

            else -> {
                val width = if (block.isListItem) {
                    (widthPx - 16f * unit).toInt().coerceAtLeast(1)
                } else {
                    widthPx
                }
                measurer.measure(
                    buildAnnotated(block.spans),
                    style = TextStyle(
                        fontFamily = font,
                        fontSize = fontSizeSp.sp,
                        lineHeight = lineHeightSp,
                    ),
                    constraints = Constraints(maxWidth = width),
                ).size.height.toFloat()
            }
        }

        is TextBlock.Table -> {
            val cols = block.rows.maxOfOrNull { it.size } ?: 1
            val cellWidth = (widthPx / cols - 12f * unit).toInt().coerceAtLeast(1)
            val style = TextStyle(fontFamily = font, fontSize = (fontSizeSp * 0.9f).sp)
            block.rows.sumOf { row ->
                row.maxOfOrNull { cell ->
                    measurer.measure(
                        cell,
                        style = style,
                        constraints = Constraints(maxWidth = cellWidth),
                    ).size.height
                } ?: 0
            } + (12f * block.rows.size + 9f) * unit
        }
    }
}
