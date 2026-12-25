package com.readr.app.importer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.readr.app.data.db.DocumentEntity
import com.readr.app.data.repo.DocumentRepository
import com.readr.app.domain.model.DocumentFormat
import com.readr.app.engine.docx.DocxEngine
import com.readr.app.engine.epub.EpubEngine
import com.readr.app.engine.pdf.PdfReader
import com.readr.app.engine.txt.TxtEngine
import com.readr.app.util.FileUtils
import com.readr.app.util.Translate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException

data class ParsedDocument(
    val title: String?,
    val author: String?,
    val coverBytes: ByteArray?,
    val pageCount: Int?,
    val wordCount: Long?,
)

/**
 * Opens documents through the Storage Access Framework — in place. Since
 * 1.1.0 READR does not copy documents into permanent storage:
 *
 *  - the picked [Uri] is stored together with a persistable read permission,
 *    so the document reopens without asking again (the user stays in control
 *    and can revoke access from the system file picker at any time);
 *  - PDFs are read straight from the content URI through a
 *    [ParcelFileDescriptor] — no copy at all;
 *  - EPUB, DOCX and TXT need random access, so metadata extraction and later
 *    reading use a transient working copy in the app CACHE that is deleted as
 *    soon as it is no longer needed. The original file is never modified.
 */
class DocumentImporter(
    private val context: Context,
    private val repository: DocumentRepository,
    private val coversDir: File,
) {

    data class ImportOutcome(val importedCount: Int, val failures: List<String>)

    suspend fun import(uris: List<Uri>): ImportOutcome = withContext(Dispatchers.IO) {
        CoverGenerator.init(context)
        val failures = ArrayList<String>()
        var imported = 0
        for (uri in uris) {
            val name = queryDisplayName(uri) ?: "Document"
            try {
                if (importOne(uri, name) != null) imported++
                else failures.add("$name: unsupported format")
            } catch (e: Exception) {
                failures.add("$name: ${readableError(e)}")
            }
        }
        ImportOutcome(imported, failures)
    }

    private suspend fun importOne(uri: Uri, displayName: String): Long? = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver

        // Persist the read grant so the document can be reopened without the
        // picker. Providers that do not support it still work for this session.
        runCatching {
            resolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }

        val header = readHeader(resolver, uri)
        var format = FileUtils.sniffFormat(header, displayName)

        // Ambiguous zip (PK header, unknown name): inspect the archive entries
        // directly from the stream — nothing is copied for the check.
        if (format == null) {
            format = resolver.openInputStream(uri)?.use { input ->
                Translate.sniffZipFormat(input, displayName)
            }
        }
        if (format == null) throw IllegalArgumentException("Unsupported document format")

        val parsed: ParsedDocument = when (format) {
            DocumentFormat.PDF -> parsePdf(uri, resolver)
            DocumentFormat.EPUB -> parseFromUri(uri, "epub") { temp ->
                EpubEngine.parse(temp).let { book ->
                    ParsedDocument(book.title, book.author, book.coverBytes, null, book.document.wordCount)
                }
            }
            DocumentFormat.DOCX -> parseFromUri(uri, "docx") { temp ->
                DocxEngine.parse(temp).let { book ->
                    ParsedDocument(book.title, book.author, null, null, book.document.wordCount)
                }
            }
            DocumentFormat.TXT -> parseFromUri(uri, "txt") { temp ->
                val doc = TxtEngine.parse(temp)
                val parsed = ParsedDocument(null, null, null, null, doc.wordCount)
                doc.close()
                parsed
            }
        }

        val title = parsed.title?.takeIf { it.isNotBlank() }
            ?: displayName.substringBeforeLast('.').replace('_', ' ').trim().ifEmpty { "Untitled" }

        val entity = DocumentEntity(
            title = title,
            author = parsed.author,
            format = format.name,
            fileName = displayName,
            // No private copy is made: the document is read in place.
            filePath = "",
            contentUri = uri.toString(),
            coverPath = null,
            sizeBytes = querySize(resolver, uri),
            pageCount = parsed.pageCount,
            wordCount = parsed.wordCount,
            addedAt = System.currentTimeMillis(),
            lastOpenedAt = null,
        )
        val id = repository.insert(entity)

        val coverFile = repository.coverFile(id)
        val coverOk = writeCover(coverFile, parsed.coverBytes, title, parsed.author, format)
        if (coverOk) repository.updateCoverPath(id, coverFile.path)

        id
    }

    /** Runs a parse against a transient cache copy, deleted immediately after. */
    private fun <T> parseFromUri(uri: Uri, ext: String, block: (File) -> T): T {
        val temp = File.createTempFile("readr_parse", ".$ext", context.cacheDir)
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            } ?: throw FileNotFoundException("Cannot open $uri")
            return block(temp)
        } finally {
            runCatching { temp.delete() }
        }
    }

    private fun parsePdf(uri: Uri, resolver: android.content.ContentResolver): ParsedDocument {
        PdfReader(uri, resolver).use { reader ->
            val coverBitmap = runCatching {
                reader.renderPage(0, 480)
            }.getOrNull()
            val coverBytes = coverBitmap?.let { bmp ->
                val out = java.io.ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
                out.toByteArray()
            }
            return ParsedDocument(null, null, coverBytes, reader.pageCount, null)
        }
    }

    /** Saves embedded cover bytes, or generates a designed cover when absent. */
    private fun writeCover(
        target: File,
        coverBytes: ByteArray?,
        title: String,
        author: String?,
        format: DocumentFormat,
    ): Boolean = runCatching {
        if (coverBytes != null && coverBytes.size > 128) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(coverBytes, 0, coverBytes.size, bounds)
            if (bounds.outWidth > 0) {
                val sample = maxOf(1, bounds.outWidth / 800)
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                val bitmap = BitmapFactory.decodeByteArray(coverBytes, 0, coverBytes.size, options)
                if (bitmap != null) {
                    target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                    bitmap.recycle()
                    return@runCatching true
                }
            }
        }
        CoverGenerator.generate(target, title, author, format)
        target.length() > 128
    }.getOrDefault(false)

    private fun readHeader(resolver: android.content.ContentResolver, uri: Uri): ByteArray {
        return resolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(64)
            val n = runCatching { input.read(buf) }.getOrDefault(0)
            if (n > 0) buf.copyOf(n) else ByteArray(0)
        } ?: ByteArray(0)
    }

    private fun querySize(resolver: android.content.ContentResolver, uri: Uri): Long = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx) else 0L
            } else 0L
        } ?: 0L
    }.getOrDefault(0L)

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            } ?: uri.lastPathSegment
        }.getOrNull()
    }

    private fun readableError(e: Exception): String = when (e) {
        is SecurityException -> "file access denied"
        is FileNotFoundException -> "file not found"
        is IllegalArgumentException -> e.message ?: "unsupported format"
        is java.io.IOException -> e.message ?: "read error"
        else -> e.message?.take(80) ?: "import failed"
    }
}
