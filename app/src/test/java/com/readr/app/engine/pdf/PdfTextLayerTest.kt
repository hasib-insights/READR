package com.readr.app.engine.pdf

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Extraction tested against an actual PDF document (checked in at
 * `app/src/test/resources/selection-test.pdf`): a text page
 * with multiple lines, a sentence page, and an image-only page — the scanned
 * case, where no text layer exists at all.
 *
 * Robolectric provides the Android runtime pieces pdfbox-android touches
 * (android.util.Log, android.graphics.Paint) on the JVM; the pdfbox glyph
 * lists ride on the test classpath (`resources/com/tom_roush/...`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PdfTextLayerTest {

    private fun layer(): PdfTextLayer {
        val bytes = javaClass.getResourceAsStream("/selection-test.pdf")!!.readBytes()
        return PdfTextLayer { bytes.inputStream() }
    }

    @Test
    fun `extracts words with boxes from a real pdf`() {
        layer().use { layer ->
            val page1 = runBlocking { layer.page(0) }
            assertNotNull(page1)
            page1!!
            // Ground truth from pdfplumber: 31 words across 4 visual lines.
            assertEquals(31, page1.words.size)
            assertEquals(4, page1.lines.size)
            assertTrue(page1.hasText)
            assertTrue(page1.text.contains("quick brown fox"))

            // Every word box sits inside the page (points, top-left origin).
            for (word in page1.words) {
                assertTrue(word.rect.left >= 0f && word.rect.right <= 613f)
                assertTrue(word.rect.top >= 0f && word.rect.bottom <= 793f)
            }

            // Lines are ordered downward; line one starts with "The".
            val lineTops = page1.lines.map { it.rect.top }
            assertTrue(lineTops[1] > lineTops[0])
            assertEquals("The", page1.words.first().text)
        }
    }

    @Test
    fun `hit testing and ranges agree with the extracted words`() {
        layer().use { layer ->
            val page = runBlocking { layer.page(0) }!!
            // Touching the centre of a word selects that word.
            val fox = page.words.first { it.text == "fox" }
            val centreX = (fox.rect.left + fox.rect.right) / 2f
            val centreY = (fox.rect.top + fox.rect.bottom) / 2f
            val hit = page.wordAt(centreX, centreY)
            assertTrue(hit >= 0)
            assertEquals("fox", page.words[hit].text)

            // A point above the text falls back to the nearest word.
            val near = page.nearestWord(centreX, -100f)
            assertTrue(near >= 0)

            // Word-snapped selection: fox and the word after it (word index
            // range is inclusive on both ends).
            val foxIndex = page.words.indexOf(fox)
            val range = page.charRange(foxIndex, foxIndex + 1)
            assertEquals("fox jumps", page.text.substring(range.first, range.last + 1))
            assertEquals("fox jumps", page.textOf(foxIndex, foxIndex + 1))

            // Highlight boxes: one rect for the selected run on one line.
            val rects = page.lineRects(foxIndex, foxIndex + 1)
            assertEquals(1, rects.size)
            assertTrue(rects[0].width >= fox.rect.width)
        }
    }

    @Test
    fun `image-only pages have no text layer`() {
        layer().use { layer ->
            val scanned = runBlocking { layer.page(2) }
            assertNotNull(scanned)
            scanned!!
            assertFalse(scanned.hasText)
            assertEquals(0, scanned.words.size)
            assertTrue(scanned.text.isBlank())
        }
    }
}
