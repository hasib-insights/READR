package com.readr.app.util

import java.io.InputStream
import java.net.URLEncoder
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import com.readr.app.domain.model.DocumentFormat

/**
 * Google Translate integration: READR never calls a translation API, holds no
 * keys and adds no INTERNET permission. Translating opens the official
 * Google Translate web app (translate.google.com) in the user's browser with
 * exactly the text they selected — nothing else ever leaves the device.
 */
object Translate {

    const val AUTO = "auto"
    private const val MAX_TEXT_CHARS = 4500

    /** Languages offered in READR's translate sheet (Google Translate codes). */
    val LANGUAGES: List<Language> = listOf(
        Language("en", "English"),
        Language("es", "Spanish"),
        Language("fr", "French"),
        Language("de", "German"),
        Language("pt", "Portuguese"),
        Language("it", "Italian"),
        Language("nl", "Dutch"),
        Language("ru", "Russian"),
        Language("uk", "Ukrainian"),
        Language("pl", "Polish"),
        Language("tr", "Turkish"),
        Language("ar", "Arabic"),
        Language("fa", "Persian"),
        Language("ur", "Urdu"),
        Language("hi", "Hindi"),
        Language("bn", "Bengali"),
        Language("zh-CN", "Chinese (Simplified)"),
        Language("zh-TW", "Chinese (Traditional)"),
        Language("ja", "Japanese"),
        Language("ko", "Korean"),
        Language("vi", "Vietnamese"),
        Language("th", "Thai"),
        Language("id", "Indonesian"),
        Language("ms", "Malay"),
    )

    data class Language(val code: String, val label: String)

    fun languageLabel(code: String?): String = when (code) {
        null, AUTO -> "Detect language"
        else -> LANGUAGES.firstOrNull { it.code == code }?.label ?: code
    }

    /**
     * Official web-app URL with the selection prefilled. The web page still
     * lets the user change source/target, copy the result, or hear it.
     */
    fun buildUrl(text: String, source: String, target: String): String {
        val cleaned = text
            .replace(Regex("[\\p{Cntrl}\u2028\u2029]"), " ")
            .trim()
            .take(MAX_TEXT_CHARS)
        // URLEncoder is form-encoding (spaces become "+"); translate.google.com
        // reads query parameters, so spaces must be "%20" and a literal "+"
        // stays encoded as "%2B" — converting "+" to "%20" after encoding
        // keeps user-typed plus signs intact.
        val encoded = URLEncoder.encode(cleaned, "UTF-8").replace("+", "%20")
        val sl = source.takeUnless { it.isBlank() } ?: AUTO
        val tl = target.takeUnless { it.isBlank() } ?: "en"
        return "https://translate.google.com/?sl=$sl&tl=$tl&text=$encoded&op=translate"
    }

    /**
     * Inspects a zip-based stream (EPUB/DOCX are both "PK" archives) without
     * copying the file: characteristic entry names decide the format. Used by
     * the importer when the display name does not disambiguate. Only entry
     * NAMES are read — never the contents — and the scan is capped so a
     * hostile archive cannot stall the app.
     */
    fun sniffZipFormat(input: InputStream, fileName: String?): com.readr.app.domain.model.DocumentFormat? {
        val names = ArrayList<String>(64)
        try {
            ZipInputStream(input.buffered(64 * 1024)).use { zip ->
                var entry: ZipEntry? = zip.nextEntry
                var seen = 0
                while (entry != null && seen < 500) {
                    names.add(entry.name)
                    seen++
                    entry = zip.nextEntry
                }
            }
        } catch (e: Exception) {
            return fileName?.let { DocumentFormat.fromFileName(it) }
        }
        if (names.isEmpty()) {
            return fileName?.let { DocumentFormat.fromFileName(it) }
        }
        return FileUtils.sniffZipFormat(names, fileName)
    }
}
