package com.readr.app.util

import com.readr.app.TestZips
import com.readr.app.domain.model.DocumentFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The importer sniffs ambiguous zip archives straight from the SAF input
 * stream (no copy) — these tests pin that behaviour down.
 */
class ZipStreamSniffTest {

    private fun zipOf(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, body) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun `detects docx by its document entry`() {
        val bytes = zipOf(
            "[Content_Types].xml" to "<xml/>",
            "word/document.xml" to "<doc/>",
        )
        assertEquals(
            DocumentFormat.DOCX,
            Translate.sniffZipFormat(ByteArrayInputStream(bytes), "archive.bin"),
        )
    }

    @Test
    fun `detects epub by container entry`() {
        val bytes = zipOf(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to "<container/>",
        )
        assertEquals(
            DocumentFormat.EPUB,
            Translate.sniffZipFormat(ByteArrayInputStream(bytes), null),
        )
    }

    @Test
    fun `falls back to the file name for unknown archives`() {
        val bytes = zipOf("some/entry.txt" to "x")
        assertEquals(
            DocumentFormat.DOCX,
            Translate.sniffZipFormat(ByteArrayInputStream(bytes), "unknown.docx"),
        )
        assertNull(Translate.sniffZipFormat(ByteArrayInputStream(bytes), "unknown.bin"))
    }

    @Test
    fun `garbage input falls back to the file name`() {
        val garbage = "this is not a zip at all".toByteArray()
        assertEquals(
            DocumentFormat.TXT,
            Translate.sniffZipFormat(ByteArrayInputStream(garbage), "notes.txt"),
        )
    }
}
