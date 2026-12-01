package org.kson.parser.behavior.embedblock

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class EmbedDelimTest {
    /**
     * Regression test for the case where a trailing slash would be incorrectly escaped
     */
    @Test
    fun testEscapeEmbedContentAtBoundary() {
        assertEquals("""
                %\%\n
            """.trimIndent(),
            EmbedDelim.Percent.escapeEmbedContent("""
                %%\n
            """.trimIndent()))
    }

    @Test
    fun testEscapeSubsequentEmbedDelims() {
        assertEquals("""
                %\%\%\%
            """.trimIndent(),
            EmbedDelim.Percent.escapeEmbedContent("""
                %%%%
            """.trimIndent()),
            "should detect the first and second embed-ends without double-counting")

        assertEquals("""
                %\\%\\%\\%
            """.trimIndent(),
            EmbedDelim.Percent.escapeEmbedContent("""
                %\%\%\%
            """.trimIndent()),
            "should detect the first and second embed-ends without double-counting")
    }

    @Test
    fun testEscapeEmbedContentForMultipleDelims() {
        /**
         * Test a noisy and subtle case: this should only add an escaping slash
         * between the first two %s, and then the second two %s.  All other slashes
         * are NOT %-delim escapes
         */
        assertEquals(
            """
                \%\\\\%\\%\\%\\n
            """.trimIndent(),
            EmbedDelim.Percent.escapeEmbedContent("""
                \%\\\%\%\%\\n
            """.trimIndent()))
    }

    @Test
    fun testUnescapeDelimWithTrailingSlash() {
        assertEquals(
            """
                %%\n
            """.trimIndent(),
            EmbedDelim.Percent.unescapeEmbedContent("""
                %\%\n
            """.trimIndent()))
    }

    @Test
    fun testEscapedRunsNeverContainAdjacentDelims() {
        for (delim in listOf(EmbedDelim.Percent, EmbedDelim.Dollar)) {
            for (n in 1..8) {
                val run = delim.char.toString().repeat(n)
                val escaped = delim.escapeEmbedContent(run)
                assertFalse(escaped.contains(delim.closeDelimiter), "escaped run of $n must not contain a close delim: $escaped")
                assertEquals(run, delim.unescapeEmbedContent(escaped))
            }
        }
    }

    @Test
    fun testEscapeRoundTripsRunsWithBackslashes() {
        for (delim in listOf(EmbedDelim.Percent, EmbedDelim.Dollar)) {
            val alphabet = listOf(delim.char.toString(), "\\", "a")
            // every string over a small alphabet, up to length 7: each level extends the previous one
            var level = listOf("")
            val strings = mutableListOf("")
            repeat(7) {
                level = level.flatMap { s -> alphabet.map { s + it } }
                strings += level
            }
            for (s in strings) {
                val escaped = delim.escapeEmbedContent(s)
                assertFalse(escaped.contains(delim.closeDelimiter), "escaped form of '$s' must not contain a close delim: $escaped")
                assertEquals(s, delim.unescapeEmbedContent(escaped), "round trip of '$s'")
            }
        }
    }

    @Test
    fun testFindEscapePositionsInRuns() {
        assertEquals(listOf(1, 3), EmbedDelim.Percent.findEscapePositions("""%\%\%""").toList())
        assertEquals(listOf(1, 3), EmbedDelim.Dollar.findEscapePositions("""$\$\$""").toList())
    }
}
