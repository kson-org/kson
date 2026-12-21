package org.kson

import org.kson.tooling.KsonTooling
import org.kson.tooling.indentForLine
import org.kson.tools.FormattingStyle
import org.kson.tools.IndentType
import org.kson.tools.KsonFormatterConfig
import org.kson.tools.format
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [indentForLine] against the formatter: on documents it has already formatted, ENTER must never undo format-on-save.
 *
 * Each test checks every line of every one of [formattedDocuments], and lists every line it gets wrong rather than
 * stopping at the first
 */
class LineIndentFormatterAgreementTest {
    private val twoSpaces = IndentType.Space(2)

    /** Documents exactly as the formatter writes them, as [testDocumentsAreFormatted] checks */
    private val formattedDocuments = listOf(
        """
            items:
              - name: a
                size: 1

              - name: b
                tags:
                  - x
                  - y
                  =

              - name: c
                .
            other: 1
        """,
        """
            # top comment
            a:
              # about x
              - x
              # about y
              - y
            # about b
            b: 1
            c:
              # about d
              d: 1
              # about e
              e: 2
              .
            # about f
            f: 3
        """,
        """
            items:
              # first item
              - name: a
                # about size
                size: 1

              # second item
              - name: b
                .
            # after items
            done: true
        """,
        """
            outer:
              inner:
                deep: 1
                .
              sibling: 2
              .
            list:
              - - 1
                - 2
                =
              - 3
        """,
        """
            script: %bash
              # say hi
              echo hi
              %%
            after: 1
        """,
        """
            - - a: 1
                b: 2

              - c: 3
              =
            - d: 4
        """,
    ).map { it.trimIndent() }

    /** The entries typed onto each new line */
    private val typedEntries = listOf("new: 1", "- new")

    @Test
    fun testDocumentsAreFormatted() {
        for (document in formattedDocuments) {
            assertTrue(parsesCleanly(document), "should parse cleanly:\n$document")
            assertEquals(document, formatted(document))
        }
    }

    @Test
    fun testExistingLinesOfFormattedDocumentsKeepTheirIndent() {
        // Home+ENTER asks for the indent of a line already written: it must stay where it is, or we have no opinion
        assertAllAgree(formattedDocuments.associateWith { document ->
            val lines = document.split("\n")
            lines.indices.filter { lines[it].isNotBlank() }.mapNotNull { line -> existingLineCheck(lines, line) }
        })
    }

    @Test
    fun testEntriesTypedIntoFormattedDocumentsLandWhereTheFormatterPutsThem() {
        assertAllAgree(formattedDocuments.associateWith { document ->
            val lines = document.split("\n")
            val newLines = lines.indices.filter { lines[it].isNotBlank() }.map { it + 1 }
            newLines.flatMap { newLine -> typedEntries.flatMap { typed -> typedEntryChecks(lines, newLine, typed) } }
        })
    }

    /**
     * A check that [line] of [lines] stays at its indent, as [Pair] of the line drawn at that indent and at the one
     * [indentForLine] gives it; null where [indentForLine] has no opinion
     */
    private fun existingLineCheck(lines: List<String>, line: Int): Pair<String, String>? {
        val indent = indentForLine(KsonTooling.parse(lines.joinToString("\n")), line, twoSpaces) ?: return null
        val content = lines[line].trim()
        val current = lines[line].takeWhile { it == ' ' }
        return render(lines, line, current, content, insert = false) to render(lines, line, indent, content, insert = false)
    }

    /**
     * Checks that [typed] on a new [newLine] of [lines] lands where the formatter puts it, as [Pair]s of the line drawn
     * at the formatter's indent and at the one [indentForLine] gives it.  There is one for each indent [indentForLine]
     * gives: where ENTER puts the blank line, and where the line goes once it starts with [typed].  None where an entry
     * of this kind cannot go at that indent, as the formatter has nothing to say about a document that does not parse
     */
    private fun typedEntryChecks(lines: List<String>, newLine: Int, typed: String): List<Pair<String, String>> {
        val afterEnter = indentForLine(KsonTooling.parse(withLine(lines, newLine, "")), newLine, twoSpaces)
        val onceTyped = indentForLine(KsonTooling.parse(withLine(lines, newLine, typed)), newLine, twoSpaces)
        return listOfNotNull(afterEnter, onceTyped).distinct().mapNotNull { indent ->
            val placed = withLine(lines, newLine, indent + typed)
            if (!parsesCleanly(placed)) return@mapNotNull null
            val formatterIndent = formatted(placed).split("\n").first { it.trim() == typed }.takeWhile { it == ' ' }
            render(lines, newLine, formatterIndent, typed, insert = true) to
                render(lines, newLine, indent, typed, insert = true)
        }
    }

    /**
     * Assert that every document got checked, and that both sides of every check agree, listing every one that does not.
     * A document with no checks would let the tests pass while [indentForLine] has no opinion anywhere
     */
    private fun assertAllAgree(checksByDocument: Map<String, List<Pair<String, String>>>) {
        val unchecked = checksByDocument.filterValues { it.isEmpty() }.keys
        assertTrue(unchecked.isEmpty(), "nothing was checked in:\n${unchecked.joinToString(SEPARATOR)}")

        val wrong = checksByDocument.values.flatten().filter { (expected, actual) -> expected != actual }
        assertEquals(wrong.joinToString(SEPARATOR) { it.first }, wrong.joinToString(SEPARATOR) { it.second })
    }

    /** [lines] with [content] at [indent] put on [line] (inserted, or replacing what is there), that indent drawn visibly */
    private fun render(lines: List<String>, line: Int, indent: String, content: String, insert: Boolean): String {
        val shown = indent.replace(" ", "·") + content
        return lines.toMutableList().apply { if (insert) add(line, shown) else set(line, shown) }.joinToString("\n")
    }

    private fun withLine(lines: List<String>, line: Int, text: String): String =
        lines.toMutableList().apply { add(line, text) }.joinToString("\n")

    private fun formatted(document: String): String =
        format(document, KsonFormatterConfig(twoSpaces, FormattingStyle.PLAIN))

    private fun parsesCleanly(document: String): Boolean = KsonCore.parseToAst(document).messages.isEmpty()

    private companion object {
        const val SEPARATOR = "\n\n--------\n\n"
    }
}
