package org.kson

import org.kson.tooling.KsonTooling
import org.kson.tooling.indentForLine
import org.kson.tools.IndentType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Starts the line [indentForLine] is asked about: the rest of that line is what the line holds */
private const val CARET = "<caret>"

class LineIndentTest {
    /**
     * Assert that [indentForLine] gives [expected] for the line of [document] that starts with [CARET], while that line
     * holds what follows the caret: nothing, as right after ENTER, unless the test puts something there.
     *
     * When [expected] is not null, also assert that [typed] at that indent gives a document that parses without errors:
     * in particular, no deceptive-indent errors.  That holds wherever [typed] parses cleanly at some indent; where it
     * parses at none, a syntax error elsewhere in the document rules the check out.
     *
     * Failures compare whole documents, with the line placed at each indent and that indent drawn visibly (`·` for a
     * space, `→` for a tab), so a wrong indent shows as a misplaced line
     */
    private fun assertIndent(
        document: String,
        expected: String?,
        typed: String = caretLine(document).trim(),
        indentType: IndentType = IndentType.Space(2)
    ) {
        caretLine(document) // fails unless the document has exactly one caret, at the start of a line
        val lines = document.split("\n")
        val line = lines.indexOfFirst { it.startsWith(CARET) }
        // in a document with Windows line endings, the line keeps its `\r`
        val lineEnd = if (lines[line].endsWith("\r")) "\r" else ""
        fun withLine(text: String) = lines.toMutableList().apply { set(line, text + lineEnd) }.joinToString("\n")
        fun parsesCleanly(text: String) = KsonCore.parseToAst(withLine(text)).messages.isEmpty()

        val widest = lines.maxOf { it.length }
        if (expected != null && (0..widest).any { parsesCleanly(" ".repeat(it) + typed) }) {
            val typedDocument = withLine(expected + typed)
            val messages = KsonCore.parseToAst(typedDocument).messages
            assertTrue(messages.isEmpty(), "expected indent should give a clean parse of:\n$typedDocument\nbut got: $messages")
        }

        val actual = indentForLine(KsonTooling.parse(document.replace(CARET, "")), line, indentType)

        val shown = lines.map { it.removeSuffix("\r") }
        fun render(indent: String?): String =
            if (indent == null) "(no opinion)"
            else shown.toMutableList().apply { set(line, drawn(indent) + typed) }.joinToString("\n")

        assertEquals(render(expected), render(actual))
    }

    /** What the line of [document] that starts with [CARET] holds after it */
    private fun caretLine(document: String): String {
        val caretLines = document.split("\n").filter { CARET in it }
        require(caretLines.size == 1 && caretLines.single().startsWith(CARET)) {
            "the document needs exactly one $CARET, at the start of a line:\n$document"
        }
        return caretLines.single().removePrefix(CARET)
    }

    /** [indent] drawn visibly: `·` for a space, `→` for a tab */
    private fun drawn(indent: String): String = indent.replace(" ", "·").replace("\t", "→")

    // A new entry joins an open container: align with the container's first entry

    @Test
    fun testPropertyAfterDashedObjectAlignsWithItsFirstProperty() {
        // a list element could also go here, at column 0, but blank lines continue the innermost container
        assertIndent("- one: val\n<caret>", typed = "two: val", expected = "  ")
    }

    @Test
    fun testPropertyContinuesNestedObject() {
        assertIndent(
            """
            a:
              b: 1
            <caret>
            """.trimIndent(),
            typed = "c: 2", expected = "  "
        )
    }

    @Test
    fun testPropertyContinuesRootObject() {
        assertIndent("a: 1\n<caret>", typed = "b: 2", expected = "")
    }

    @Test
    fun testPropertyAfterDashedObjectInNestedList() {
        assertIndent(
            """
            items:
              - one: val
            <caret>
            """.trimIndent(),
            typed = "two: val", expected = "    "
        )
    }

    @Test
    fun testPropertyAfterCommentAlignsWithObject() {
        assertIndent(
            """
            a:
              b: 1
              # note
            <caret>
            """.trimIndent(),
            typed = "c: 2", expected = "  "
        )
    }

    @Test
    fun testAlignmentDoesNotDependOnIndentSize() {
        assertIndent("- one: val\n<caret>", typed = "two: val", expected = "  ", indentType = IndentType.Space(4))
    }

    @Test
    fun testAlignmentKeepsTabs() {
        assertIndent("a:\n\tb: 1\n<caret>", typed = "c: 2", expected = "\t", indentType = IndentType.Tab())
        assertIndent("\t- one: val\n<caret>", typed = "two: val", expected = "\t  ", indentType = IndentType.Tab())
    }

    @Test
    fun testPropertyInDelimitedObjectAlignsWithFirstProperty() {
        assertIndent("{ a: 1,\n<caret>\n}", typed = "b: 2", expected = "  ")
        assertIndent("k: { a: 1,\n<caret>\n}", typed = "b: 2", expected = "     ")
    }

    // A blank line where both a property and a list element could go: continue the innermost container

    @Test
    fun testBlankLineContinuesNestedListOverParentObject() {
        assertIndent(
            """
            a:
              - x
            <caret>
            """.trimIndent(),
            typed = "- y", expected = "  "
        )
    }

    // A container closed by an end marker: continue the container around it

    @Test
    fun testPropertyAfterEndDotJoinsEnclosingObject() {
        assertIndent(
            """
            a:
              b:
                c: 1 .
            <caret>
            """.trimIndent(),
            typed = "d: 1", expected = "  "
        )
        // the end dot on a line of its own
        assertIndent(
            """
            a:
              b:
                c: 1
                .
            <caret>
            """.trimIndent(),
            typed = "d: 1", expected = "  "
        )
    }

    @Test
    fun testElementAfterEndDashJoinsEnclosingList() {
        assertIndent(
            """
            -
              - 1
              =
            <caret>
            """.trimIndent(),
            typed = "- 2", expected = ""
        )
    }

    @Test
    fun testPropertyAfterEmbedBlockAlignsWithItsKey() {
        assertIndent(
            """
            key: %
              content
              %%
            <caret>
            """.trimIndent(),
            typed = "next: 1", expected = ""
        )
    }

    // A new entry starts a value: indent one level past the key or dash that owns it

    @Test
    fun testValueOfKeyIndentsPastKey() {
        assertIndent("key:\n<caret>", typed = "nested: 1", expected = "  ")
    }

    @Test
    fun testValueOfDashedKeyIndentsPastKey() {
        assertIndent("- key:\n<caret>", typed = "nested: 1", expected = "    ")
    }

    @Test
    fun testValueOfNestedKeyIndentsPastKey() {
        assertIndent(
            """
            a:
              b:
            <caret>
            """.trimIndent(),
            typed = "nested: 1", expected = "    "
        )
    }

    @Test
    fun testValueOfKeyWithTrailingCommentIndentsPastKey() {
        assertIndent("key: # note\n<caret>", typed = "nested: 1", expected = "  ")
    }

    @Test
    fun testValueOfBareDashIndentsPastDash() {
        assertIndent("-\n<caret>", typed = "- 1", expected = "  ")
    }

    @Test
    fun testValueIndentUsesIndentType() {
        assertIndent("key:\n<caret>", typed = "nested: 1", expected = "    ", indentType = IndentType.Space(4))
        assertIndent("key:\n<caret>", typed = "nested: 1", expected = "\t", indentType = IndentType.Tab())
    }

    @Test
    fun testFirstEntryInDelimitersIndentsPastOwner() {
        assertIndent("{\n<caret>\n}", typed = "a: 1", expected = "  ")
        assertIndent("k: {\n<caret>\n}", typed = "a: 1", expected = "  ")
        assertIndent("- k: {\n<caret>\n}", typed = "a: 1", expected = "    ")
        assertIndent("k: [\n<caret>\n]", typed = "1", expected = "  ")
        assertIndent("k: <\n<caret>\n>", typed = "- 1", expected = "  ")
    }

    @Test
    fun testFirstEntryUnderOpenerOnItsOwnLineIndentsPastOpener() {
        assertIndent(
            """
            k:
              {
            <caret>
              }
            """.trimIndent(),
            typed = "a: 1", expected = "    "
        )
        assertIndent(
            """
            -
              [
            <caret>
              ]
            """.trimIndent(),
            typed = "1", expected = "    "
        )
    }

    @Test
    fun testFirstEntryAfterDashAndOpenerIndentsPastOpener() {
        assertIndent("- {\n<caret>\n  }", typed = "a: 1", expected = "    ")
        assertIndent("- <\n<caret>\n  >", typed = "- 1", expected = "    ")
    }

    @Test
    fun testFirstEntryOfDocumentIsNotIndented() {
        assertIndent("# a comment\n<caret>", typed = "a: 1", expected = "")
    }

    // The line already holds content, such as text ENTER split off the previous line, or a dash typed on it

    @Test
    fun testSplitOffValueIndentsPastKey() {
        assertIndent("key: \n<caret>value", expected = "  ")
    }

    @Test
    fun testLineStartingWithDashIsPlacedAsListElement() {
        // blank, this line would continue the inner object at column 2; a dash says it is the outer list's next element
        assertIndent("- one: val\n<caret>-", typed = "- two", expected = "")
        assertIndent(
            """
            a:
              - x
            <caret>-
            """.trimIndent(),
            typed = "- y", expected = "  "
        )
        assertIndent("- key:\n<caret>-", typed = "- x", expected = "    ")
    }

    @Test
    fun testDashFollowedByTabStartsListElement() {
        assertIndent("- one: val\n<caret>-\tx", expected = "")
    }

    @Test
    fun testAlreadyIndentedFirstLineIsPlacedByWhatItHolds() {
        assertIndent("<caret>  - a\n- b", expected = "")
        assertIndent("<caret>  # note\na: 1", expected = "")
    }

    @Test
    fun testLineHoldingMoreThanAnEntryIsPlacedByItsFirstEntry() {
        assertIndent(
            """
            k:
              a: 1
            <caret>b: {
                c: 1
              }
            """.trimIndent(),
            expected = "  "
        )
        assertIndent(
            """
            k:
              a: 1
            <caret>x: %
                content
                %%
            next: 1
            """.trimIndent(),
            expected = "  "
        )
        assertIndent(
            """
            k: {
              a: 1,
            <caret>b: 2, c: 3
            }
            """.trimIndent(),
            expected = "  "
        )
    }

    // No opinion: the editor keeps its own indent

    @Test
    fun testNoOpinionInsideEmbedContent() {
        assertIndent(
            """
            key: %
              first
            <caret>
              %%
            """.trimIndent(),
            expected = null
        )
    }

    @Test
    fun testNoOpinionWhereNoEntryCanGo() {
        // the end-dot closes the root object, so nothing may follow it
        assertIndent("a: 1 .\n<caret>", expected = null)
    }

    @Test
    fun testNoOpinionOnLineStartingWithClosingDelimiterOrEndMarker() {
        assertIndent(
            """
            k: {
              a: 1
            <caret>}
            """.trimIndent(),
            expected = null
        )
        assertIndent(
            """
            a:
              b: 1
            <caret>.
            """.trimIndent(),
            expected = null
        )
        assertIndent(
            """
            -
              - 1
            <caret>=
            """.trimIndent(),
            expected = null
        )
    }

    @Test
    fun testNoOpinionOnEntryFollowedByCloserOnItsLine() {
        // the placeholder stands in for the whole line, so it takes the closer with it: the document no longer parses
        assertIndent(
            """
            k: {
              a: 1,
            <caret>b: 2 }
            next: 3
            """.trimIndent(),
            expected = null
        )
    }

    @Test
    fun testNoOpinionForLineOutsideDocument() {
        assertEquals(null, indentForLine(KsonTooling.parse("a: 1"), 1, IndentType.Space(2)))
        assertEquals(null, indentForLine(KsonTooling.parse("a: 1"), -1, IndentType.Space(2)))
    }

    // The document as editors actually hand it over

    @Test
    fun testLineAlreadyHoldingEditorIndentIsTreatedAsBlank() {
        // editors apply their own indent on ENTER before asking us, so a "blank" line often holds whitespace
        assertIndent("a:\n  - x\n<caret>    ", typed = "- y", expected = "  ")
        assertIndent("a:\n  - x\n<caret>\t", typed = "- y", expected = "  ")
    }

    @Test
    fun testWindowsLineEndings() {
        // each line but the last keeps its `\r`, so a blank line arrives as "\r"
        assertIndent(
            """
            a:
              - x
            <caret>
            b: 1
            """.trimIndent().replace("\n", "\r\n"),
            typed = "- y", expected = "  "
        )
        assertIndent(
            """
            - one: val
            <caret>
            - next
            """.trimIndent().replace("\n", "\r\n"),
            typed = "two: val", expected = "  "
        )
        assertIndent(
            """
            a:
              b: 1
            <caret>-
            c: 2
            """.trimIndent().replace("\n", "\r\n"),
            typed = "- x", expected = null
        )
    }

    @Test
    fun testLineInMiddleOfDocument() {
        assertIndent(
            """
            a:
              b: 1
            <caret>
              d: 3
            """.trimIndent(),
            typed = "c: 2", expected = "  "
        )
        assertIndent(
            """
            - one: val
            <caret>
            - next
            """.trimIndent(),
            typed = "two: val", expected = "  "
        )
    }

    @Test
    fun testEmptyDocument() {
        assertIndent("<caret>", typed = "a: 1", expected = "")
    }

    // A syntax error elsewhere: the answer should still be right, or no opinion, but never wrong

    @Test
    fun testSyntaxErrorAfterTheLine() {
        assertIndent(
            """
            a:
              b: 1
            <caret>
              d: 'unclosed
            """.trimIndent(),
            typed = "c: 2", expected = "  "
        )
        assertIndent(
            """
            a:
              b: 1
            <caret>
              d: {
            """.trimIndent(),
            typed = "c: 2", expected = "  "
        )
        assertIndent(
            """
            - one: val
            <caret>
            - [1, 2
            """.trimIndent(),
            typed = "two: val", expected = "  "
        )
    }

    @Test
    fun testSyntaxErrorBeforeTheLine() {
        // an unclosed delimiter or string swallows everything after it, so there is no structure left to place the line in
        assertIndent(
            """
            x: {
            a:
              b: 1
            <caret>
            """.trimIndent(),
            typed = "c: 2", expected = null
        )
        assertIndent(
            """
            x: [1, 2
            a:
              b: 1
            <caret>
            """.trimIndent(),
            typed = "c: 2", expected = null
        )
        assertIndent(
            """
            x: 'unclosed
            a:
              b: 1
            <caret>
            """.trimIndent(),
            typed = "c: 2", expected = null
        )
        assertIndent(
            """
            x: <
              - 1
            a:
              b: 1
            <caret>
            """.trimIndent(),
            typed = "c: 2", expected = null
        )
    }

    @Test
    fun testNoOpinionAfterOpenerWithoutCloser() {
        // editors usually auto-close the opener, as in testFirstEntryInDelimitersIndentsPastOwner; without a closer, the
        // editor's own rule applies
        assertIndent("k: {\n<caret>", typed = "a: 1", expected = null)
        assertIndent("k: [\n<caret>", typed = "1", expected = null)
        assertIndent("k: <\n<caret>", typed = "- 1", expected = null)
        assertIndent(
            """
            k: <
              - 1
            <caret>
            """.trimIndent(),
            typed = "- 2", expected = null
        )
    }

    @Test
    fun testNoOpinionInsideListWhereOnlyPropertiesBelong() {
        // a list without a key is not valid inside an object, so the parser can only guess where its entries go
        assertIndent(
            """
            k: {
              <
            <caret>
              >
            }
            """.trimIndent(),
            typed = "- 1", expected = null
        )
        assertIndent(
            """
            k: {
              [
            <caret>
              ]
            }
            """.trimIndent(),
            typed = "1", expected = null
        )
    }

    @Test
    fun testNoOpinionOnCommentLineInsideUnclosedDelimiter() {
        assertIndent(
            """
            k: {
              a: 1
            <caret># note
            """.trimIndent(),
            expected = null
        )
    }

    // A line holding a comment: KSON attaches the comment to the entry after it, and so does the formatter

    @Test
    fun testCommentLineGoesWithTheNextEntry() {
        assertIndent(
            """
            a:
              - x
            <caret># about y
              - y
            """.trimIndent(),
            expected = "  "
        )
        assertIndent(
            """
            a:
              - x
            <caret># about b
            b: 1
            """.trimIndent(),
            expected = ""
        )
        assertIndent(
            """
            items:
              - name: a
                size: 1
            <caret># second item
              - name: b
            """.trimIndent(),
            expected = "  "
        )
    }

    @Test
    fun testCommentLineSkipsBlankLinesAndOtherComments() {
        assertIndent(
            """
            a:
              - x
            <caret># first

              # second
              - y
            """.trimIndent(),
            expected = "  "
        )
    }

    @Test
    fun testNoOpinionOnCommentLineBeforeCloser() {
        // the formatter moves a comment that precedes a closer away from it, so no indent here would stay put
        assertIndent(
            """
            outer:
              inner:
                deep: 1
            <caret># note
                .
              sibling: 2
            """.trimIndent(),
            expected = null
        )
    }

    @Test
    fun testCommentLineAtEndOfDocumentIsNotIndented() {
        val document = """
            a:
              b: 1
            <caret># the end
        """.trimIndent()
        assertIndent(document, expected = "")
        // a final line ending must not change the answer
        assertIndent(document + "\n", expected = "")
        // nor must a warning, as the document still parses
        assertIndent(
            """
            k: {
              a: 1
                b: 2
            }
            <caret># the end
            """.trimIndent(),
            expected = ""
        )
    }

    @Test
    fun testHashInsideEmbedContentIsNotAComment() {
        // a `#` line in a bash embed is script text, not a KSON comment: the embed's content keeps the editor's indent
        assertIndent(
            """
            script: %bash
              echo hi
            <caret># say hi
              %%
            after: 1
            """.trimIndent(),
            expected = null
        )
    }
}
