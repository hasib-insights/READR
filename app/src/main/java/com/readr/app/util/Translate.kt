package com.readr.app.util

import java.io.InputStream
import java.net.URLEncoder
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.readr.app.domain.model.DocumentFormat

/**
 * Google Translate integration: READR never calls a translation API and
 * holds no keys. Translating a selection opens the installed Google
 * Translate app through the official [Intent.ACTION_TRANSLATE] contract
 * (API 33+; on older Android it simply does not resolve), falling back to
 * the official Google Translate web app (translate.google.com) in the
 * browser. Only the text the user explicitly taps Translate on is handed
 * over — never the document, and nothing is sent on READR's own behalf.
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
     * Cleans a selection for hand-off: control characters and line/paragraph
     * separators become spaces (Google Translate's intent contract takes
     * plain one-line-ish text), the result is trimmed and capped so a huge
     * selection can never flood the intent or the URL.
     */
    fun prepareSelection(text: String): String =
        text
            .replace(Regex("[\\p{Cntrl}\u2028\u2029]"), " ")
            .trim()
            .take(MAX_TEXT_CHARS)

    /**
     * Official web-app URL with the selection prefilled. The web page still
     * lets the user change source/target, copy the result, or hear it.
     */
    fun buildUrl(text: String, source: String, target: String): String {
        val cleaned = prepareSelection(text)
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
     * Opens the selection in Google Translate: the installed app first, then
     * the official web app as fallback. Returns what happened so the caller
     * can surface a quiet confirmation or a failure hint.
     */
    fun launchTranslate(context: Context, text: String, fallbackTarget: String): TranslateLaunch {
        val cleaned = prepareSelection(text)
        if (cleaned.isBlank()) return TranslateLaunch.FAILED

        // Preferred: the installed Google Translate app via the official
        // ACTION_TRANSLATE contract (Android T+; not resolvable on older
        // versions, which falls through to the web app below).
        val appIntent = Intent(Intent.ACTION_TRANSLATE)
            .putExtra(Intent.EXTRA_TEXT, cleaned)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (appIntent.resolveActivity(context.packageManager) != null) {
            return runCatching {
                context.startActivity(appIntent)
                TranslateLaunch.APP
            }.getOrDefault(TranslateLaunch.FAILED)
        }

        // Fallback: the official translate.google.com web app in the
        // browser, source detection and target language prefilled.
        val webIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse(buildUrl(cleaned, AUTO, fallbackTarget)),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(webIntent)
            TranslateLaunch.WEB
        }.getOrDefault(TranslateLaunch.FAILED)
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

/** Where a translation hand-off ended up. */
enum class TranslateLaunch {
    /** The installed Google Translate app handled ACTION_TRANSLATE. */
    APP,

    /** No translate app — the official web app opened in the browser. */
    WEB,

    /** Neither an app nor a browser was available; nothing was opened. */
    FAILED,
}
