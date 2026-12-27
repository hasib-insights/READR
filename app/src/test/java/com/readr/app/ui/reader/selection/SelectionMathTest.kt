package com.readr.app.ui.reader.selection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The selection ranges the long-press and drag gestures produce, verified as
 * pure text logic (ICU word/sentence breaks + whitespace expansion).
 */
class SelectionMathTest {

    @Test
    fun `word range covers the word under the offset`() {
        val text = "The quick brown fox jumps"
        assertEquals(4 until 9, SelectionMath.wordRange(text, 6))     // quick
        assertEquals(16 until 19, SelectionMath.wordRange(text, 17))  // fox
        assertEquals(0 until 3, SelectionMath.wordRange(text, 0))     // The
        // Offsets at the very end select the last word.
        assertEquals(20 until 25, SelectionMath.wordRange(text, 25))
        assertEquals(20 until 25, SelectionMath.wordRange(text, 22))
    }

    @Test
    fun `word range respects punctuation`() {
        val text = "Hello, world!"
        assertEquals(0 until 5, SelectionMath.wordRange(text, 2))     // Hello
        assertEquals(7 until 12, SelectionMath.wordRange(text, 9))    // world
    }

    @Test
    fun `press on whitespace expands to the nearest word`() {
        val text = "The   quick"
        // Offset 5 sits inside the gap; forward expansion finds quick.
        assertEquals(6 until 11, SelectionMath.wordRangeNearest(text, 5))
        // Offset 10 inside 'quick' is direct.
        assertEquals(6 until 11, SelectionMath.wordRangeNearest(text, 8))
    }

    @Test
    fun `press at the very end expands backward`() {
        val text = "End "
        assertEquals(0 until 3, SelectionMath.wordRangeNearest(text, text.length - 1))
    }

    @Test
    fun `empty text yields no selection`() {
        assertNull(SelectionMath.wordRangeNearest("", 0))
        assertTrue(SelectionMath.wordRange("", 0).isEmpty())
    }

    @Test
    fun `sentence range covers the sentence under the offset`() {
        val text = "First one. Second one! Third?"
        val range = SelectionMath.sentenceRange(text, 5)
        assertTrue(text.substring(range.first, range.last + 1).startsWith("First one."))
        val second = SelectionMath.sentenceRange(text, 15)
        assertTrue(text.substring(second.first, second.last + 1).contains("Second one!"))
    }

    @Test
    fun `normalize orders any pair of offsets`() {
        assertEquals(2..5, SelectionMath.normalize(5, 2))
        assertEquals(2..5, SelectionMath.normalize(2, 5))
        assertEquals(3..3, SelectionMath.normalize(3, 3))
    }
}
