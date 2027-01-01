package com.readr.app.engine.pdf

import android.os.ParcelFileDescriptor
import androidx.compose.ui.geometry.Rect
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/** Smallest rectangle covering both [a] and [b] (page points, top-left origin). */
private fun merge(a: Rect, b: Rect): Rect = Rect(
    minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom),
)

/**
 * One selectable word of a PDF page. [start]/[end] are the character range
 * inside the page text, [rect] is the word box in PDF points with a top-left
 * origin (matching what [PdfReader] reports as page size), [line] indexes
 * [PdfPageText.lines].
 */
class PdfWord(
    val text: String,
    val start: Int,
    val end: Int,
    val rect: Rect,
    val line: Int,
)

/** One visual line of words, with the union box of its words. */
class PdfLine(val words: List<PdfWord>, val rect: Rect)

/**
 * The extracted text layer of one PDF page: the plain text, its words and
 * their boxes. Empty for scanned/image-only pages — those have no text
 * layer, and READR says so instead of pretending text is selectable.
 */
class PdfPageText(
    val page: Int,
    val text: String,
    val words: List<PdfWord>,
    val lines: List<PdfLine>,
) {
    val hasText: Boolean get() = words.isNotEmpty()

    /**
     * Median word height in page points — the yardstick that keeps touch
     * forgiveness proportional to the real text size on every document.
     */
    val medianWordHeight: Float by lazy {
        if (words.isEmpty()) 0f
        else words.map { it.rect.height }.sorted()[words.size / 2].coerceAtLeast(1f)
    }

    /**
     * Index of the word whose box contains the point (page points), or -1.
     * [tolerance] widens every box by that many points on each side, so a
     * finger that grazes a glyph edge still lands on the word — while a
     * finger outside all boxes (margin, paragraph gap, page edge) misses.
     */
    fun wordAt(x: Float, y: Float, tolerance: Float = 0f): Int =
        words.indexOfFirst {
            x >= it.rect.left - tolerance && x <= it.rect.right + tolerance &&
                y >= it.rect.top - tolerance && y <= it.rect.bottom + tolerance
        }.takeIf { it >= 0 } ?: -1

    /**
     * Nearest word for a drag that has slipped off the glyphs — with hard
     * limits so blank space can never produce a selection:
     *
     *  - only words on the line BAND around [y] are considered (within half
     *    a word height above or below the point). A margin, a paragraph gap
     *    or the page edge has no band, so it hits no word;
     *  - the winner must be within [maxSnap] points of the point (distance
     *    to the word box, 0 when inside it), so a touch in the middle of a
     *    wide inter-word or inter-column gap snaps to nothing.
     *
     * Returns -1 when no word qualifies — callers keep the current
     * selection instead of jumping somewhere random.
     */
    fun nearestWordNear(x: Float, y: Float, maxSnap: Float): Int {
        if (words.isEmpty()) return -1
        var best = -1
        var bestDist = Float.MAX_VALUE
        for (i in words.indices) {
            val r = words[i].rect
            val bandHalf = r.height / 2f
            if (y < r.top - bandHalf || y > r.bottom + bandHalf) continue
            val dx = when {
                x < r.left -> r.left - x
                x > r.right -> x - r.right
                else -> 0f
            }
            if (dx < bestDist) {
                bestDist = dx
                best = i
            }
        }
        return if (bestDist <= maxSnap) best else -1
    }

    /** Character range covering the word index range [first]..[last]. */
    fun charRange(first: Int, last: Int): IntRange {
        if (words.isEmpty()) return IntRange.EMPTY
        val a = first.coerceIn(0, words.size - 1)
        val b = last.coerceIn(0, words.size - 1)
        val lo = minOf(a, b)
        val hi = maxOf(a, b)
        return words[lo].start until words[hi].end
    }

    /** Selected text for the word index range. */
    fun textOf(first: Int, last: Int): String =
        charRange(first, last).let { text.substring(it.first, it.last + 1) }

    /** Highlight boxes (page points) for the word index range, merged per line. */
    fun lineRects(first: Int, last: Int): List<Rect> {
        if (words.isEmpty()) return emptyList()
        val a = first.coerceIn(0, words.size - 1)
        val b = last.coerceIn(0, words.size - 1)
        val lo = minOf(a, b)
        val hi = maxOf(a, b)
        val selected = (lo..hi).map { words[it] }
        return selected.groupBy { it.line }.keys.sorted().mapNotNull { line ->
            val lineWords = selected.filter { it.line == line }
            if (lineWords.isEmpty()) null
            else lineWords.fold(lineWords.first().rect) { acc, w -> merge(acc, w.rect) }
        }
    }

    /** Box of the first and the last word of the word index range. */
    fun endBoxes(first: Int, last: Int): Pair<Rect, Rect> {
        val a = first.coerceIn(0, words.size - 1)
        val b = last.coerceIn(0, words.size - 1)
        val lo = minOf(a, b)
        val hi = maxOf(a, b)
        return words[lo].rect to words[hi].rect
    }
}

/**
 * Word-level text layer over a PDF, extracted with pdfbox-android from the
 * same file [PdfReader] renders. [openSource] supplies a fresh stream of the
 * document (READR hands over a duplicate of its render descriptor); tests
 * pass plain file streams, which keeps extraction runnable on the JVM.
 * Extraction runs lazily per page on IO with a small LRU cache, so selection
 * never loads more than the pages actually touched.
 *
 * Coordinates are PDF points, top-left origin, mapped through the page crop
 * box and the page rotation so they line up with what [PdfReader] draws.
 */
class PdfTextLayer(private val openSource: () -> java.io.InputStream) : AutoCloseable {

    private val mutex = Mutex()
    private var document: PDDocument? = null
    private var sourceStream: java.io.InputStream? = null
    private var closed = false

    private val cache = object : LinkedHashMap<Int, PdfPageText>(4, 0.8f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, PdfPageText>): Boolean =
            size > MAX_CACHED_PAGES
    }

    /** Extracts (and caches) the text layer of [page]; null when unavailable. */
    suspend fun page(page: Int): PdfPageText? = mutex.withLock {
        withContext(Dispatchers.IO) { extractLocked(page) }
    }

    /**
     * Cache-only lookup for the gesture path: a long-press needs the text
     * layer immediately. Extraction is warmed up for the current page, so a
     * null here just means "not ready yet" — the caller retries next time.
     */
    @Synchronized
    fun peek(page: Int): PdfPageText? = if (closed) null else cache[page]

    private fun extractLocked(page: Int): PdfPageText? {
        if (closed) return null
        cache[page]?.let { return it }
        val doc = document ?: runCatching {
            val stream = runCatching { openSource() }.getOrNull() ?: return null
            sourceStream = stream
            PDDocument.load(stream)
        }.getOrNull()?.also { document = it } ?: return null
        return runCatching { WordBoxStripper(page).process(doc) }
            .getOrNull()
            ?.also { cache[page] = it }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        cache.clear()
        runCatching { document?.close() }
        document = null
        runCatching { sourceStream?.close() }
        sourceStream = null
    }

    private companion object {
        /** Current page and its neighbours: everything selection touches. */
        const val MAX_CACHED_PAGES = 6
    }
}

/**
 * pdfbox stripper that collects words with boxes while it walks the page:
 * the stripper's word/line separators drive word and line boundaries, every
 * [TextPosition] contributes its direction-adjusted box.
 */
private class WordBoxStripper(private val pageNumber: Int) : PDFTextStripper() {

    private class PendingWord {
        val sb = StringBuilder()
        var start = 0
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
    }

    private val text = StringBuilder()
    private val words = ArrayList<PdfWord>()
    private val lines = ArrayList<PdfLine>()
    private var pending: PendingWord? = null
    private var pendingLine: ArrayList<PdfWord>? = null

    /** Result holder for the use{} scope. */
    var result: PdfPageText? = null
        private set

    init {
        setSortByPosition(true)
    }

    fun process(doc: PDDocument): PdfPageText? {
        setStartPage(pageNumber + 1)
        setEndPage(pageNumber + 1)
        try {
            getText(doc)
        } catch (e: IOException) {
            return null
        }
        endWord()
        flushLine()
        return PdfPageText(pageNumber, text.toString(), words.toList(), lines.toList())
    }

    override fun writeString(run: String, textPositions: List<TextPosition>) {
        for (t in textPositions) {
            val box = boxOf(t) ?: continue
            for (ch in t.unicode) {
                if (ch.isWhitespace()) {
                    // Whitespace can arrive as a real glyph (drawn or
                    // zero-advance space) as well as through the stripper's
                    // word-separator path below — keep it in the page text
                    // either way, or word ranges lose their spaces.
                    endWord()
                    text.append(ch)
                } else {
                    val w = pending ?: PendingWord().also { pending = it }
                    if (w.sb.isEmpty()) w.start = text.length
                    w.sb.append(ch)
                    w.left = minOf(w.left, box.left)
                    w.top = minOf(w.top, box.top)
                    w.right = maxOf(w.right, box.right)
                    w.bottom = maxOf(w.bottom, box.bottom)
                }
            }
        }
    }

    override fun writeWordSeparator() {
        endWord()
        text.append(' ')
    }

    override fun writeLineSeparator() {
        endWord()
        text.append('\n')
        flushLine()
    }

    override fun writeParagraphSeparator() {
        endWord()
        text.append('\n')
        flushLine()
    }

    private fun flushLine() {
        val line = pendingLine
        pendingLine = null
        if (line.isNullOrEmpty()) return
        val rect = line.fold(line.first().rect) { acc, w -> merge(acc, w.rect) }
        lines += PdfLine(line.toList(), rect)
    }

    private fun endWord() {
        val w = pending ?: return
        pending = null
        if (w.sb.isEmpty()) return
        // The word's glyphs land in the page text FIRST, so the recorded
        // [start, end) range covers exactly the word — with the append after
        // the word record, every end was captured before its own glyphs and
        // multi-word ranges lost their final word.
        text.append(w.sb)
        val rect = Rect(w.left, w.top, w.right, w.bottom)
        if (pendingLine == null) pendingLine = ArrayList()
        val line = lines.size
        val word = PdfWord(w.sb.toString(), w.start, text.length, rect, line)
        words += word
        pendingLine!! += word
    }

    /**
     * Direction-adjusted glyph box in view space: XDirAdj/YDirAdj already
     * give a top-left-origin coordinate pair (YDirAdj is the baseline);
     * the crop box offsets it into the space PdfRenderer draws.
     */
    private fun boxOf(t: TextPosition): Rect? {
        val width = t.widthDirAdj
        val height = t.heightDir
        if (width <= 0f || height <= 0f) return null
        val page = currentPage ?: return null
        val crop = page.cropBox
        val left = t.xDirAdj - crop.lowerLeftX
        val baselineY = t.yDirAdj - crop.lowerLeftY
        val top = baselineY - height
        val bottom = baselineY + height * DESCENDER_RATIO
        val rect = Rect(left, top, left + width, bottom)
        return rotate(rect, page.rotation, crop.width, crop.height)
    }

    private fun rotate(rect: Rect, rotation: Int, pageW: Float, pageH: Float): Rect = when (rotation) {
        90 -> Rect(
            pageH - rect.bottom, rect.left,
            pageH - rect.top, rect.right,
        )
        180 -> Rect(
            pageW - rect.right, pageH - rect.bottom,
            pageW - rect.left, pageH - rect.top,
        )
        270 -> Rect(
            rect.top, pageW - rect.right,
            rect.bottom, pageW - rect.left,
        )
        else -> rect
    }

    private companion object {
        /** Glyph boxes stop at the baseline in the stripper's space; the
         *  highlight reaches a little below so descenders stay covered. */
        const val DESCENDER_RATIO = 0.25f
    }
}
