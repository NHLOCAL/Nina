package org.nina.core

import java.text.Normalizer
import java.util.Locale

data class TextMatch(val start: Int, val endExclusive: Int)

object HebrewNormalizer {
    fun normalize(text: String, ignoreMarks: Boolean = true): String = mapped(text, ignoreMarks, false).text

    /** Offsets are UTF-16 positions in the source, matching Android selection offsets. */
    fun findAll(text: String, query: String, ignoreMarks: Boolean = true): List<TextMatch> {
        val source = mapped(text, ignoreMarks, true)
        val needle = mapped(query, ignoreMarks, true).text
        if (needle.isEmpty()) return emptyList()
        val matches = mutableListOf<TextMatch>()
        var offset = 0
        while (offset <= source.text.length - needle.length) {
            val found = source.text.indexOf(needle, offset)
            if (found < 0) break
            matches += TextMatch(source.starts[found], source.ends[found + needle.length - 1])
            offset = found + 1
        }
        return matches.distinct()
    }

    private data class Mapped(val text: String, val starts: List<Int>, val ends: List<Int>)

    private fun mapped(original: String, ignoreMarks: Boolean, lowerCase: Boolean): Mapped {
        val result = StringBuilder()
        val starts = mutableListOf<Int>()
        val ends = mutableListOf<Int>()
        var index = 0
        while (index < original.length) {
            val codePoint = original.codePointAt(index)
            val end = index + Character.charCount(codePoint)
            val originalCharacter = original.substring(index, end)
            val decomposed = if (ignoreMarks && codePoint in 0xFB1D..0xFB4F) {
                Normalizer.normalize(originalCharacter, Normalizer.Form.NFKD)
            } else originalCharacter
            for (character in decomposed) {
                if (ignoreMarks && isHebrewMark(character.code)) {
                    if (ends.isNotEmpty()) ends[ends.lastIndex] = end
                } else {
                    val normalized = if (lowerCase) character.toString().lowercase(Locale.ROOT) else character.toString()
                    result.append(normalized)
                    repeat(normalized.length) { starts += index; ends += end }
                }
            }
            index = end
        }
        return Mapped(result.toString(), starts, ends)
    }

    private fun isHebrewMark(value: Int): Boolean = value in 0x0591..0x05BD || value == 0x05BF ||
        value in 0x05C1..0x05C2 || value in 0x05C4..0x05C5 || value == 0x05C7
}
