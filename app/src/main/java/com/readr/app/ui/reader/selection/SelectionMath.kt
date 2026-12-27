package com.readr.app.ui.reader.selection

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextLayoutResult
import java.text.BreakIterator

/** Smallest rectangle covering both [a] and [b]. */
private fun merge(a: Rect, b: Rect): Rect = Rect(
    minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom),
)

/**
 * Pure selection logic shared by the text reader (EPUB/DOCX/TXT) and the PDF
 * text layer: word and sentence boundaries through ICU [BreakIterator] and
 * per-line highlight rect merging. Kept free of Android runtime classes so
 * the unit tests exercise the exact ranges the gestures produce.
 */
object SelectionMath {

    /**
     * The word range around [offset]. A press that lands on whitespace or a
     * boundary expands onto the nearest real word — first forward (Android
     * behaviour for taps after a word), then backward.
     */
    fun wordRangeNearest(text: String, offset: Int): IntRange? {
        if (text.isEmpty()) return null
        val o = offset.coerceIn(0, text.length - 1)
        val range = wordRange(text, o)
        if (!text.substring(range.first, range.last + 1).isBlank()) return range
        var i = range.last + 1
        while (i < text.length) {
            val r = wordRange(text, i)
            if (!text.substring(r.first, r.last + 1).isBlank()) return r
            i = r.last + 1
        }
        var j = range.first - 1
        while (j >= 0) {
            val r = wordRange(text, j)
            if (!text.substring(r.first, r.last + 1).isBlank()) return r
            j = r.first - 1
        }
        return null
    }

    /** The word range containing [offset] via ICU word breaks. */
    fun wordRange(text: String, offset: Int): IntRange = boundaryRange(text, offset) {
        BreakIterator.getWordInstance()
    }

    /** The sentence range containing [offset] via ICU sentence breaks. */
    fun sentenceRange(text: String, offset: Int): IntRange = boundaryRange(text, offset) {
        BreakIterator.getSentenceInstance()
    }

    /** Normalises any pair of offsets into an ascending inclusive range. */
    fun normalize(a: Int, b: Int): IntRange = if (a <= b) a..b else b..a

    private inline fun boundaryRange(
        text: String,
        offset: Int,
        iterator: () -> BreakIterator,
    ): IntRange {
        if (text.isEmpty()) return 0 until 0
        val it = iterator()
        it.setText(text)
        // An offset at the very end selects the last segment, so never hand
        // the iterator the end boundary as a "position inside text".
        val o = offset.coerceIn(0, text.length - 1)
        val start = if (it.isBoundary(o)) o else it.preceding(o)
        val s = if (start == BreakIterator.DONE) 0 else start
        val end = it.following(o)
        val e = if (end == BreakIterator.DONE) text.length else end
        return s until e
    }

    /**
     * Highlight rects (layout coordinates) covering the character [range]:
     * one rect per visual line, char-exact — the standard Android look for
     * a selection spanning multiple lines.
     */
    fun lineRects(layout: TextLayoutResult, range: IntRange): List<Rect> {
        if (range.isEmpty() || range.last >= layout.layoutInput.text.length) {
            val clamped = normalize(range.first, range.last.coerceAtMost(layout.layoutInput.text.length - 1))
            if (clamped.isEmpty()) return emptyList()
            return lineRects(layout, clamped)
        }
        val rects = ArrayList<Rect>()
        var i = range.first
        while (i <= range.last) {
            val line = layout.getLineForOffset(i)
            var rect = layout.getBoundingBox(i)
            var j = i + 1
            while (j <= range.last && layout.getLineForOffset(j) == line) {
                rect = merge(rect, layout.getBoundingBox(j))
                j++
            }
            rects += rect
            i = j
        }
        return rects
    }

    /** The box of a single character, for the drag handles. */
    fun charBox(layout: TextLayoutResult, offset: Int): Rect =
        layout.getBoundingBox(offset.coerceIn(0, layout.layoutInput.text.length - 1))
}
