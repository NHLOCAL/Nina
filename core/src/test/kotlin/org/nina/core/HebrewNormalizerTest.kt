package org.nina.core

import org.junit.Assert.*
import org.junit.Test

class HebrewNormalizerTest {
    @Test fun `normalization removes Hebrew marks without changing mixed text order`() {
        assertEquals("שלום World 123", HebrewNormalizer.normalize("שָׁלוֹם World 123"))
        assertEquals("שָׁלוֹם", HebrewNormalizer.normalize("שָׁלוֹם", ignoreMarks = false))
    }

    @Test fun `matches map to original offsets including trailing marks`() {
        val text = "א שָׁלוֹם שָׁלוֹם!"
        val matches = HebrewNormalizer.findAll(text, "שלום")
        assertEquals(listOf("שָׁלוֹם", "שָׁלוֹם"), matches.map { text.substring(it.start, it.endExclusive) })
        assertEquals(2, matches.first().start)
        assertEquals(emptyList<TextMatch>(), HebrewNormalizer.findAll(text, "ֻ"))
    }

    @Test fun `search handles canonical Hebrew presentation forms and surrogate offsets`() {
        val text = "😀 שָׁלוֹם"
        val match = HebrewNormalizer.findAll(text, "שלום").single()
        assertEquals(3, match.start)
        assertEquals(text.length, match.endExclusive)
    }

    @Test fun `search supports case insensitive non Hebrew words and overlapping matches`() {
        assertEquals(listOf(TextMatch(0, 3)), HebrewNormalizer.findAll("AbC", "abc"))
        assertEquals(listOf(TextMatch(0, 2), TextMatch(1, 3)), HebrewNormalizer.findAll("aaa", "aa"))
    }
}
