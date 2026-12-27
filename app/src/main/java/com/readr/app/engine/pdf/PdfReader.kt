package com.readr.app.engine.pdf

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/**
 * PDF engine built on the framework [PdfRenderer]: streaming page rendering
 * with a small LRU cache, so large PDFs never load fully into memory.
 *
 * The renderer can be fed either a legacy private copy ([File]) or, since
 * 1.1.0, a SAF content URI opened in place through a
 * [ParcelFileDescriptor] — no copy of the document is made.
 *
 * All access is synchronized. Pages already handed to the UI are NEVER
 * recycled on [close]: the outgoing reader screen may still draw them for a
 * frame or two while the transition runs, and drawing a recycled bitmap
 * crashes the app. Dropping the references instead lets the GC reclaim the
 * pixel memory safely right after the screen leaves composition.
 */
class PdfReader private constructor(private val pfd: ParcelFileDescriptor) : AutoCloseable {

    /** Legacy source: a private copy inside app storage. */
    constructor(file: File) : this(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))

    /** SAF source: the document is read in place from its content URI. */
    constructor(uri: Uri, resolver: ContentResolver) : this(
        resolver.openFileDescriptor(uri, "r")
            ?: throw FileNotFoundException("Cannot open $uri")
    )

    private val renderer = PdfRenderer(pfd)

    @Volatile
    private var closed = false

    private val cache = object : LinkedHashMap<Pair<Int, Int>, Bitmap>(8, 0.8f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Int, Int>, Bitmap>): Boolean =
            size > MAX_CACHED_PAGES
    }

    val pageCount: Int = renderer.pageCount

    /** (width, height) of the first page, used for fit-page calculations. */
    val firstPageSize: Pair<Int, Int> by lazy {
        synchronized(this) {
            check(!closed) { "PdfReader is closed" }
            renderer.openPage(0).use { page -> page.width to page.height }
        }
    }

    /**
     * (width, height) of [index] in PDF points (1/72 in), cached. The text
     * layer maps extracted word boxes onto the rendered page by dividing by
     * these — page sizes can differ within one document.
     */
    @Synchronized
    fun pageSize(index: Int): Pair<Int, Int> {
        check(!closed) { "PdfReader is closed" }
        return pageSizes.getOrPut(index) {
            renderer.openPage(index).use { page -> page.width to page.height }
        }
    }

    /**
     * A read-only duplicate of the source descriptor for secondary parsers:
     * the text layer keeps its own file handle so rendering and extraction
     * never contend for one descriptor.
     */
    fun openTextSource(): ParcelFileDescriptor {
        check(!closed) { "PdfReader is closed" }
        return pfd.dup()
    }

    private val pageSizes = HashMap<Int, Pair<Int, Int>>()

    /** Renders [index] at the requested bitmap width, cached per (page, width). */
    @Synchronized
    fun renderPage(index: Int, targetWidth: Int): Bitmap {
        check(!closed) { "PdfReader is closed" }
        cache[key(index, targetWidth)]?.let { return it }
        renderer.openPage(index).use { page ->
            val width = targetWidth.coerceIn(64, 2400)
            val scale = width.toFloat() / page.width
            val height = (page.height * scale).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            val matrix = Matrix().apply { setScale(scale, scale) }
            page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            cache[key(index, targetWidth)] = bitmap
            return bitmap
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        // Order matters: the renderer must close before its descriptor.
        runCatching { renderer.close() }
        runCatching { pfd.close() }
        // Deliberately NOT recycling cached bitmaps — see the class comment.
        cache.clear()
    }

    private fun key(index: Int, width: Int) = index to width

    private companion object {
        /** Current page, the next and the previous: everything the pager shows. */
        const val MAX_CACHED_PAGES = 3
    }
}
