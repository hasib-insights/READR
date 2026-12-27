package com.readr.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslateTest {

    @Test
    fun `builds the official web app url with encoded text`() {
        val url = Translate.buildUrl("Hola mundo", Translate.AUTO, "en")
        assertTrue(url.startsWith("https://translate.google.com/?sl=auto&tl=en&text="))
        assertTrue(url.endsWith("&op=translate"))
        // Spaces must be percent-encoded for the query string.
        assertTrue(url.contains("Hola%20mundo"))
    }

    @Test
    fun `escapes control characters that would break the url`() {
        val url = Translate.buildUrl("line1\nline2\ttab", "es", "en")
        assertFalse(url.contains("\n"))
        assertFalse(url.contains("\t"))
        assertTrue(url.contains("line1"))
    }

    @Test
    fun `caps extremely long selections`() {
        val text = "a".repeat(20_000)
        val url = Translate.buildUrl(text, Translate.AUTO, "de")
        // Encoded single char is one char; the cap keeps the URL browser-safe.
        assertFalse(url.length > 4700)
    }

    @Test
    fun `falls back to sensible languages`() {
        val url = Translate.buildUrl("x", "", "")
        assertTrue(url.contains("sl=auto"))
        assertTrue(url.contains("tl=en"))
    }

    @Test
    fun `language list covers the required languages`() {
        val codes = Translate.LANGUAGES.map { it.code }
        assertTrue(codes.contains("en"))
        assertTrue(codes.contains("es"))
        assertTrue(codes.contains("zh-CN"))
        assertTrue(codes.contains("ar"))
        // Codes are unique and never the auto sentinel.
        assertEquals(codes.size, codes.toSet().size)
        assertFalse(codes.contains(Translate.AUTO))
    }

    @Test
    fun `labels resolve and unknown codes pass through`() {
        assertEquals("Detect language", Translate.languageLabel(null))
        assertEquals("Detect language", Translate.languageLabel(Translate.AUTO))
        assertEquals("Spanish", Translate.languageLabel("es"))
        assertEquals("xx", Translate.languageLabel("xx"))
    }

    @Test
    fun `prepareSelection cleans control characters for the intent hand-off`() {
        assertEquals("line1 line2 x", Translate.prepareSelection("line1\nline2\u2028x\u0007"))
        assertEquals("trimmed", Translate.prepareSelection("  trimmed  "))
    }

    @Test
    fun `prepareSelection caps at the same limit as the web fallback`() {
        assertEquals(4500, Translate.prepareSelection("a".repeat(10_000)).length)
        assertTrue(Translate.prepareSelection("   ").isEmpty())
    }
}
