package org.kson.tools

import org.kson.KsonCore
import org.kson.parser.LoggedMessage
import org.kson.parser.messages.MessageType
import org.kson.value.navigation.json_pointer.JsonPointerGlob
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FormatterTest {
    private fun assertFormatting(
        source: String,
        expected: String,
        indentType: IndentType = IndentType.Space(2),
        formattingStyle: FormattingStyle = FormattingStyle.PLAIN,
        roundTrip: Boolean = true,
        embedBlockRules: List<InternalEmbedRule> = emptyList()
    ) {
        val config = KsonFormatterConfig(indentType, formattingStyle, embedBlockRules)
        val formattedKson = format(source, config)
        assertEquals(
            expected,
            formattedKson
        )
        assertFormattingRaisesNoNewMessages(source, formattedKson, formattingStyle)

        // Roundtrip: each format should preserve the semantics of a kson document
        /**
         * TODO There are two test cases that currently can't roundtrip. After we handled these corner cases we should
         * roundtrip for every test.
         **/
        var roundtripKson = formattedKson
        if (roundTrip) {
            FormattingStyle.entries.filter { it != formattingStyle }.forEach { intermediateStyle ->
                roundtripKson = format(roundtripKson, KsonFormatterConfig(indentType, intermediateStyle, embedBlockRules))
                assertFormattingRaisesNoNewMessages(source, roundtripKson, intermediateStyle)
            }
        }

        assertEquals(
            expected,
            format(roundtripKson, config),
            "Formatting with same style should be idempotent"
        )
    }

    /**
     * Formatting must never leave a user worse off than the document they handed us: every message
     * re-parsing [formatted] reports must be one [source] already reported.  A clean document therefore
     * stays clean in every [FormattingStyle], and every style stays a lossless way to move KSON around.
     *
     * The formatter is still free to _cure_ complaints, for instance laying out a document so its indentation stops
     * misleading is one of its key jobs.
     *
     * Messages are counted and compared by [MessageType] since formatting moves content around by design,
     * which makes their locations meaningless to compare.
     */
    private fun assertFormattingRaisesNoNewMessages(
        source: String,
        formatted: String,
        formattingStyle: FormattingStyle
    ) {
        val sourceMessageCounts = KsonCore.parseToAst(source).messages.groupingBy { it.message.type }.eachCount()
        val formattedMessages = KsonCore.parseToAst(formatted).messages
        val formattedMessageCounts = formattedMessages.groupingBy { it.message.type }.eachCount()
        val newMessages = formattedMessages.filter { loggedMessage ->
            val messageType = loggedMessage.message.type
            formattedMessageCounts.getValue(messageType) > (sourceMessageCounts[messageType] ?: 0)
        }

        assertTrue(
            newMessages.isEmpty(),
            "$formattingStyle formatting should not introduce messages, but raised:\n" +
                    LoggedMessage.print(newMessages) + "\n\nin formatted output:\n$formatted"
        )
    }

    private fun embedRule(pathPattern: String, tag: String? = null, minLength: Int = 0) = InternalEmbedRule(
        pathPattern = JsonPointerGlob(pathPattern),
        tag = tag,
        minLength = minLength
    )

    @Test
    fun testEmptySource() {
        assertFormatting("", "")
        assertFormatting("  ", "")
        assertFormatting("\n\n", "")
        assertFormatting("    \n   \n\n       \n", "")
    }

    @Test
    fun testColonWithWhitespace() {
        assertFormatting(
            """
            {
            key : value
            }
            """.trimIndent(),
            """
            key: value
            """.trimIndent()
        )
    }

    @Test
    fun testSimpleObject() {
        assertFormatting(
            """
            {
            key: value
            }
            """.trimIndent(),
            """
            key: value
            """.trimIndent()
        )

        assertFormatting(
            """
                    {
                 key: value
                           }
            """.trimIndent(),
            """
            key: value
            """.trimIndent()
        )
    }

    @Test
    fun testNestedObject() {
        assertFormatting(
            """
            {
            outer: {
            inner: value
            }
            }
            """.trimIndent(),
            """
            outer:
              inner: value
            """.trimIndent()
        )

        // Test with tabs
        assertFormatting(
            """
            {
            outer: {
            inner: value
            }
            }
            """.trimIndent(),
            """
            outer:
            ${"\t"}inner: value
            """.trimIndent(),
            IndentType.Tab()
        )
    }

    @Test
    fun testDifferentSpaceIndents() {
        assertFormatting(
            """
            {
            key1: value1,
            nested: {
            inner: value2
            }
            }
            """.trimIndent(),
            """
            key1: value1
            nested:
                inner: value2
            """.trimIndent(),
            IndentType.Space(4)
        )
    }

    @Test
    fun testMultipleNestsOnALine() {
        assertFormatting(
            """
            object: { child1: { child2: {
                                        child2Property: 2
                                }
            child1Property: 1
            }
            }
            """.trimIndent(),
            """
            object:
              child1:
                child2:
                  child2Property: 2
                  .
                child1Property: 1
            """.trimIndent()
        )

        assertFormatting(
            """
            [
                    [
            [
                            3
                  ]]]
            """.trimIndent(),
            """
            - - - 3
            """.trimIndent()
        )

        assertFormatting(
            """
            < - < - <
            - 3
            >
                    - 2
                        >
                        - 1
                     >
            """.trimIndent(),
            """
            - - - 3
                =
              - 2
              =
            - 1
            """.trimIndent()
        )
    }

    @Test
    fun testDashList() {
        assertFormatting(
            """
                      - one
              -   two
                     -    three
            """.trimIndent(),
            """
            - one
            - two
            - three
            """.trimIndent()
        )
    }

    @Test
    fun testDashListNesting() {
        assertFormatting(
            """
              key:
                - {
            a: b
                            }
            """.trimIndent(),
            """
            key:
              - a: b
            """.trimIndent()
        )
    }

    @Test
    fun testEmbedBlock() {
        // Embed blocks should preserve their exact internal formatting
        assertFormatting(
            """
            {
            code: %sql
            SELECT * 
              FROM table
                WHERE x = 1
            %%
            }
            """.trimIndent(),
            """
            code: %sql
              SELECT * 
                FROM table
                  WHERE x = 1
              %%
            """.trimIndent()
        )
    }

    @Test
    fun testEmbedBlockWithCRLFLineEndings() {
        // The \r of each CRLF must not leak into the embed tag or content, where it would be rendered
        // as a literal `\r` in the tag and an extra blank line in the content on every format
        assertFormatting(
            "code: %python\r\n  print(1)\r\n  print(2)\r\n  %%\r\n",
            """
            code: %python
              print(1)
              print(2)
              %%
            """.trimIndent()
        )
    }

    @Test
    fun testRawNewlineInEmbedTagDoesNotEndTheTag() {
        // A `%` embed tag ends at a raw newline, so formatting this object as an embed block must escape the raw
        // newline in its `embedTag` string: left raw, it would end the tag early and turn `b` into content
        assertFormatting(
            "embedTag: 'a\nb'\nembedContent: x",
            """
            %a\nb
            x
            %%
            """.trimIndent()
        )
    }

    /**
     * Regression test for an issue where our formatter was re-inserted embed blocks with escapes
     * processed, resulting in illegal KSON
     */
    @Test
    fun testEmbedBlockWithEscapes() {
        assertFormatting(
            """
                %
                This embed block %\% has escapes that should be respected when formatting %\\\%
                %%
            """.trimIndent(),
            """
                $
                This embed block %% has escapes that should be respected when formatting %\\%
                $$
            """.trimIndent()
        )
    }

    @Test
    fun testEmbedBlockWithTrailingSlashEscapes() {
        assertFormatting(
            """
                %
                This embed block has more escaped percents than dollars
                %\% %\% %\% $$\x
                so will format to a $-embed block.
                And it should not get tripped up by trailing slashes when escaping $\$\x
                %%
            """.trimIndent(),
            """
                $
                This embed block has more escaped percents than dollars
                %% %% %% $\$\x
                so will format to a $-embed block.
                And it should not get tripped up by trailing slashes when escaping $\\$\x
                $$
            """.trimIndent()
        )
    }

    @Test
    fun testFormattingKeepsQuoteEscapesWhenChangingDelimiter() {
        // When formatting changes quotes to minimize escaping, it only ever touches escaping related to the quote
        // it is introducing, so as not to corrupt any data (for instance if there is an invalid backslash before
        // an instance of the other quote)
        assertFormatting(
            """
            '\"q\" it\'s a\'s b\'s'
            """.trimIndent(),
            """
            "\"q\" it's a's b's"
            """.trimIndent()
        )
    }

    @Test
    fun testEmbedBlockWithInlineEndDelimiter() {
        assertFormatting(
            """
            {
            code: %sql
                  -- should preserve the minimum indent
                  SELECT * 
                    FROM table
                      WHERE x = 1%%
            }
            """.trimIndent(),
            """
            code: %sql
              -- should preserve the minimum indent
              SELECT * 
                FROM table
                  WHERE x = 1
              %%
            """.trimIndent()
        )
    }

    @Test
    fun testEmbedBlockWithPartialEmbedDelim() {
        assertFormatting(
            """
            code: %sql
              SELECT * 
                FROM table
                  WHERE x = 1
              %%
            """.trimIndent(),
            """
            code: %sql
              SELECT * 
                FROM table
                  WHERE x = 1
              %%
            """.trimIndent()
        )

        assertFormatting(
            """
            code: ${'$'}sql
              SELECT * 
                FROM table
                  WHERE x = 1
              ${'$'}${'$'}
            """.trimIndent(),
            """
            code: %sql
              SELECT * 
                FROM table
                  WHERE x = 1
              %%
            """.trimIndent()
        )
    }

    @Test
    fun testAlreadyIndentedEmbedBlock() {
        assertFormatting(
            """
            code: %sql
              SELECT * 
                FROM table
                  WHERE x = 1
              %%
            """.trimIndent(),
            """
            code: %sql
              SELECT * 
                FROM table
                  WHERE x = 1
              %%
            """.trimIndent()
        )
    }

    @Test
    fun testPreservesCommentFormatting() {
        assertFormatting(
            """
            # Header comment
            {
            # Property comment
            key: value     # Trailing comment with lots of space
            }
            """.trimIndent(),
            """
            # Header comment
            # Property comment
            # Trailing comment with lots of space
            key: value
            """.trimIndent()
        )
    }

    @Test
    fun testCommentAfterKeywordWithHangingValue() {
        assertFormatting(
            """
            key:
            # a value
            value

              # a property
              key2: value
            """.trimIndent(),
            """
            # a value
            key: value
            # a property
            key2: value
            """.trimIndent()
        )

        assertFormatting(
            """
            key:
              - 1 # a value
              - 2
            """.trimIndent(),
            """
            key:
              # a value
              - 1
              - 2
            """.trimIndent()
        )

        assertFormatting(
            """
        key:
                    - 1 
      # a value
                  - 2
            """.trimIndent(),
            """
            key:
              - 1
              # a value
              - 2
            """.trimIndent()
        )

        assertFormatting(
            """
            key:
                 # a value
                 # a value
                 # a value
                 value
              
                      # a property
              # a property
                   # a property
                 key2: value
            """.trimIndent(),
            """
            # a value
            # a value
            # a value
            key: value
            # a property
            # a property
            # a property
            key2: value
            """.trimIndent()
        )
    }

    @Test
    fun testCommentsWithNewlines() {
        assertFormatting(
            """
            x: {
            # comment
            
            # comment
            y: 12
            }
            """.trimIndent(),
            """
            x:
              # comment
              # comment
              y: 12
            """.trimIndent()
        )
    }

    @Test
    fun testCommentsOnNestedObjects() {
        assertFormatting(
            """
            key:
            # a value
            # a value
            value
              
            key2: {
            nested:
            # a value
            value
                
            # a property
            # a property
            nested2:
            value
            }
            """.trimIndent(),
            """
            # a value
            # a value
            key: value
            key2:
              # a value
              nested: value
              # a property
              # a property
              nested2: value
            """.trimIndent()
        )

    }

    @Test
    fun testEmbedBlocksAtDifferentNestingLevels() {
        assertFormatting(
            """
            {
            code1: %sql
            SELECT *
              FROM table
            %%
            nested: {
            code2internalIndent: %sql
                SELECT *
                  FROM table
            %%
            deeper: {
            code3: %sql
            SELECT *
                FROM table
            %%
            }
            }
            }
            """.trimIndent(),
            """
            code1: %sql
              SELECT *
                FROM table
              %%
            nested:
              code2internalIndent: %sql
                    SELECT *
                      FROM table
                %%
              deeper:
                code3: %sql
                  SELECT *
                      FROM table
                  %%
            """.trimIndent()
        )
    }

    @Test
    fun testEmbedBlockBlankLineFormatsSameWhetherIndentedOrEmpty() {
        val expected = "doc: %markdown\n  # Heading\n  \n  some text\n  %%"

        // a blank line indented to the block's minimum
        assertFormatting("doc: %markdown\n    # Heading\n    \n    some text\n    %%", expected)
        // the same block with that blank line totally empty should still format to the same value
        assertFormatting("doc: %markdown\n    # Heading\n\n    some text\n    %%", expected)
    }

    @Test
    fun testEmbedBlockWithNoIndentation() {
        assertFormatting(
            """
            {
            code: %sql
            raw1
            raw2
            raw3
            %%
            }
            """.trimIndent(),
            """
            code: %sql
              raw1
              raw2
              raw3
              %%
            """.trimIndent()
        )
    }

    @Test
    fun testEmbedBlockWithInconsistentIndentation() {
        assertFormatting(
            """
            {
            code: %sql
                indented
            not_indented
                  more_indented
            %%
            }
            """.trimIndent(),
            """
            code: %sql
                  indented
              not_indented
                    more_indented
              %%
            """.trimIndent()
        )
    }

    @Test
    fun testMultipleEmbedBlocksWithDifferentTags() {
        assertFormatting(
            """
            {
            sql: %sql
            SELECT 1
            %%
            
            pythonWithInternalIndent: %%python
                def foo():
                    return 1
            %%
            
            text: %
            plain text
              with some
                indentation
            %%
            }
            """.trimIndent(),
            """
            sql: %sql
              SELECT 1
              %%
            pythonWithInternalIndent: %%python
                  def foo():
                      return 1
              %%
            text: %
              plain text
                with some
                  indentation
              %%
            """.trimIndent()
        )
    }

    @Test
    fun testAngleBracketList() {
        assertFormatting(
            """
            {
            items: <
            - first
            - second
            - third
            >
            }
            """.trimIndent(),
            """
            items:
              - first
              - second
              - third
            """.trimIndent()
        )
    }

    @Test
    fun testNestedAngleBrackets() {
        assertFormatting(
            """
            <
            - outer1
            - <
            - inner1
            - inner2
            >
            - outer2
            - <
            - inner3
            - inner4
            >
            >
            """.trimIndent(),
            """
            - outer1
            - - inner1
              - inner2
              =
            - outer2
            - - inner3
              - inner4
            """.trimIndent()
        )

        assertFormatting(
            """
            - <
            - {
            key:
            - 1
            - 2
            - <
            - [
            - x
            ]
            >
            - y
            }
            >
            """.trimIndent(),
            """
            - - key:
                  - 1
                  - 2
                  - - - - x
                        =
                      =
                    =
                  - y
            """.trimIndent()
        )
    }

    @Test
    fun testMixedBracketTypes() {
        assertFormatting(
            """
              mixed: <
              - [1,2]
              - {x:y}
              - <
              - nested
              >
              >
            """.trimIndent(),
            """
              mixed:
                - - 1
                  - 2
                  =
                - x: y
                - - nested
            """.trimIndent()
        )

        assertFormatting(
            """
            {
            arrays: [
            - first
            - second
            ],
            angles: <
            - third
            - fourth
            >,
            mixed: <
            - [1,2]
            - {x:y}
            - <
              - nested
              >
            >
            }
            """.trimIndent(),
            """
            arrays:
              - - first
                - second
            angles:
              - third
              - fourth
            mixed:
              - - 1
                - 2
                =
              - x: y
              - - nested
            """.trimIndent()
        )
    }

    @Test
    fun testFormattingMixedUnnesting() {
        assertFormatting(
            """
            outer_key1: {
              inner_key: [1, 2, 3]
            }
            outer_key2: value
            """.trimIndent(),
            """
            outer_key1:
              inner_key:
                - 1
                - 2
                - 3
              .
            outer_key2: value
            """.trimIndent()
        )

        assertFormatting(
            """
             [
              [
                {
                  "inner_key": "x"
                }
              ],
              "outer_list_elem"
            ]
            """.trimIndent(),
            """
            - - inner_key: x
              =
            - outer_list_elem
            """.trimIndent()
        )
    }

    @Test
    fun testClosingDelimiterAfterContent() {
        assertFormatting(
            """
            [{
            key: value },
            {nested: {
            inner: value }}]
            """.trimIndent(),
            """
            - key: value
            - nested:
                inner: value
            """.trimIndent()
        )
    }

    @Test
    fun testEmptyNextLine() {
        assertFormatting(
            "key: {\n",
            """
            key: {
            """.trimIndent(),
            roundTrip = false
        )
    }

    @Test
    fun testNonDefaultIndentSize() {
        assertFormatting(
            """
            {
            key1: value1,
            nested: {
            key2_1: [
            x,
            y
            ]
            key2_2: {
            key2_2_1: value2_2_1
            }
            }
            key3: [
            value3_1,
            value3_2
            ]
            }
            """.trimIndent(),
            """
            key1: value1
            nested:
                key2_1:
                    - x
                    - y
                key2_2:
                    key2_2_1: value2_2_1
                    .
                .
            key3:
                - value3_1
                - value3_2
            """.trimIndent(),
            IndentType.Space(4)
        )
    }

    /**
     * The value of a dash list element is always "indented" exactly two spaces (dash+space for the first line),
     * regardless of the configured [IndentType], so that a value's continuation lines always align under where the
     * value began
     */
    @Test
    fun testDashListValueAlignmentWithWideIndent() {
        assertFormatting(
            """
            {
            list: [
            { one: val, two: val, three: { deep: val } },
            [ a, b, [ c ] ],
            plain
            ],
            key: value
            }
            """.trimIndent(),
            """
            list:
                - one: val
                  two: val
                  three:
                      deep: val

                - - a
                  - b
                  - - c
                    =
                  =
                - plain
            key: value
            """.trimIndent(),
            IndentType.Space(4)
        )

        assertFormatting(
            """
            [
            [ { one: val, two: val }, { one: val } ],
            [ [ a ], b ],
            last
            ]
            """.trimIndent(),
            """
            - - one: val
                two: val

              - one: val
              =
            - - - a
                =
              - b
              =
            - last
            """.trimIndent(),
            IndentType.Space(4)
        )
    }

    /**
     * See [testDashListValueAlignmentWithWideIndent]: embed content is part of the value, so it aligns the same way
     */
    @Test
    fun testEmbedBlockAlignmentUnderDashWithWideIndent() {
        assertFormatting(
            """
            list: [
            %
            echo first
            %%,
            plain
            ]
            """.trimIndent(),
            """
            list:
                - %
                  echo first
                  %%
                - plain
            """.trimIndent(),
            IndentType.Space(4)
        )
    }

    /**
     * See [testDashListValueAlignmentWithWideIndent]: delimited values hang off their dash the same way
     */
    @Test
    fun testDelimitedDashListValueAlignmentWithWideIndent() {
        assertFormatting(
            """
            [ { one: val, two: val }, [ a, b ], plain ]
            """.trimIndent(),
            """
            <
                - {
                      one: val
                      two: val
                  }
                - <
                      - a
                      - b
                  >
                - plain
            >
            """.trimIndent(),
            IndentType.Space(4),
            FormattingStyle.DELIMITED
        )
    }

    /**
     * Sanity check tab indents: the code paths are all shared with space indents, so we don't need to over-test
     * the tab case
     */
    @Test
    fun testTabIndentation() {
        assertFormatting(
            """
            key: 
                subkey: value
            """.trimIndent(),
            """
            key:
            ${"\t"}subkey: value
            """.trimIndent(),
            IndentType.Tab()
        )

        assertFormatting(
            """
            {
            outer: {
            inner: { very_inner: value }
            }
            }
            """.trimIndent(),
            """
            outer:
            ${"\t"}inner:
            ${"\t"}${"\t"}very_inner: value
            """.trimIndent(),
            IndentType.Tab()
        )
    }

    @Test
    fun testTabIndentWithEmbedBlock() {
        assertFormatting(
            """
            {
            code: %%sql
            SELECT * 
              FROM table
                WHERE x = 1
            %%
            }
            """.trimIndent(),
            """
            code: %%sql
            ${"\t"}SELECT * 
            ${"\t"}  FROM table
            ${"\t"}    WHERE x = 1
            ${"\t"}%%
            """.trimIndent(),
            IndentType.Tab()
        )
    }

    @Test
    fun testTabIndentWithMixedStructures() {
        assertFormatting(
            """
            {
            list: <
            - item1
            - {
            nested: value
            }
            - [
            1,
            2
            ]
            >
            }
            """.trimIndent(),
            """
            list:
            ${"\t"}- item1
            ${"\t"}- nested: value
            ${"\t"}- - 1
            ${"\t"}  - 2
            """.trimIndent(),
            IndentType.Tab()
        )
    }

    @Test
    fun testKeyNewlineIndentation() {
        assertFormatting(
            """
            {
            key1:
            {
            key2:
            {
            key3: 
            value
            }
            }
            }
            """.trimIndent(),
            """
            key1:
              key2:
                key3: value
            """.trimIndent()
        )
    }

    @Test
    fun testNestedKeyNewlineIndentation() {
        assertFormatting(
            """
            {
            outer: {
            inner1:
            [1, 2]
            inner2:
            {
            deepKey:
            "deep value"
            }
            }
            }
            """.trimIndent(),
            """
            outer:
              inner1:
                - 1
                - 2
              inner2:
                deepKey: 'deep value'
            """.trimIndent()
        )
    }

    @Test
    fun testKeyNewlineWithEmbedBlock() {
        assertFormatting(
            """
            {
            code:
            %%sql
            SELECT *
              FROM table
            %%
            }
            """.trimIndent(),
            """
            code: %%sql
              SELECT *
                FROM table
              %%
            """.trimIndent()
        )
    }

    @Test
    fun testGetCurrentLineIndentLevel() {
        val formatter = IndentFormatter(IndentType.Space(2))

        assertEquals(
            1, formatter.getCurrentLineIndentLevel("{"),
            "should indent one level after opening brace"
        )
        assertEquals(
            2, formatter.getCurrentLineIndentLevel("  {"),
            "should indent one level after opening brace with existing indent"
        )

        assertEquals(
            1, formatter.getCurrentLineIndentLevel("key:"),
            "should indent one level after colon"
        )
        assertEquals(
            2, formatter.getCurrentLineIndentLevel("  key:"),
            "should indent one level after colon with existing indent"
        )

        assertEquals(
            1, formatter.getCurrentLineIndentLevel("<"),
            "should indent one level after opening angle bracket"
        )
        assertEquals(
            2, formatter.getCurrentLineIndentLevel("  <"),
            "should indent one level after opening angle bracket with existing indent"
        )

        assertEquals(
            1, formatter.getCurrentLineIndentLevel("  - item"),
            "should maintain indent after dash in list"
        )

        assertEquals(
            1, formatter.getCurrentLineIndentLevel("  }"),
            "should match closing brace indent"
        )
        assertEquals(
            2, formatter.getCurrentLineIndentLevel("    }"),
            "should match closing brace indent with higher existing indent"
        )

        assertEquals(
            1, formatter.getCurrentLineIndentLevel("  >"),
            "should match closing angle bracket indent"
        )
        assertEquals(
            2, formatter.getCurrentLineIndentLevel("    >"),
            "should match closing angle bracket indent with higher existing indent"
        )

        assertEquals(
            1, formatter.getCurrentLineIndentLevel("  some text"),
            "should maintain indent for normal lines"
        )
        assertEquals(
            2, formatter.getCurrentLineIndentLevel("    other text"),
            "should maintain indent for normal lines with higher existing indent"
        )
    }

    @Test
    fun testEmptyLineIndentLevel() {
        val formatter = IndentFormatter(IndentType.Space(2))

        assertEquals(
            1, formatter.getCurrentLineIndentLevel("  "),
            "should maintain previous indent for empty lines"
        )
        assertEquals(
            2, formatter.getCurrentLineIndentLevel("    "),
            "should maintain previous indent for empty lines with higher existing indent"
        )
    }

    @Test
    fun testGetCurrentLineIndentLevelWithTabs() {
        val formatter = IndentFormatter(IndentType.Tab())

        assertEquals(
            1, formatter.getCurrentLineIndentLevel("{"),
            "should indent one level after opening brace with tab indentation"
        )
        assertEquals(
            2, formatter.getCurrentLineIndentLevel("\t{"),
            "should indent one level after opening brace with existing tab indent"
        )

        assertEquals(
            1, formatter.getCurrentLineIndentLevel("key:"),
            "should indent one level after colon with tab indentation"
        )
        assertEquals(
            2, formatter.getCurrentLineIndentLevel("\tkey:"),
            "should indent one level after colon with existing tab indent"
        )

        assertEquals(
            1, formatter.getCurrentLineIndentLevel("\tsome text"),
            "should maintain indent for normal lines with tab indentation"
        )
        assertEquals(
            2, formatter.getCurrentLineIndentLevel("\t\tother text"),
            "should maintain indent for normal lines with higher existing tab indent"
        )
    }

    @Test
    fun testGetCurrentLineIndentLevelWithEmbedBlocks() {
        val formatter = IndentFormatter(IndentType.Space(2))

        assertEquals(
            0, formatter.getCurrentLineIndentLevel("%%sql"),
            "should not change indent for embed block start"
        )
        assertEquals(
            1, formatter.getCurrentLineIndentLevel("  %%sql"),
            "should not change indent for embed block start with existing indent"
        )

        assertEquals(
            1, formatter.getCurrentLineIndentLevel("  SELECT *"),
            "should maintain indent inside embed block"
        )

        assertEquals(
            1, formatter.getCurrentLineIndentLevel("  %%"),
            "should decrease indent after embed block end"
        )
        assertEquals(
            2, formatter.getCurrentLineIndentLevel("    %%"),
            "should decrease indent after embed block end with higher existing indent"
        )
    }

    @Test
    fun testGetCurrentLineIndentLevelWithMixedStructures() {
        val formatter = IndentFormatter(IndentType.Space(2))

        assertEquals(
            1, formatter.getCurrentLineIndentLevel("{"),
            "should properly indent for nested structures"
        )
        assertEquals(
            2, formatter.getCurrentLineIndentLevel("  nested: {"),
            "should properly indent for nested object properties"
        )
        assertEquals(
            3, formatter.getCurrentLineIndentLevel("    items: <"),
            "should properly indent for nested angle brackets"
        )
        assertEquals(
            3, formatter.getCurrentLineIndentLevel("    - {"),
            "should properly indent for nested list items"
        )

        assertEquals(
            3, formatter.getCurrentLineIndentLevel("      }"),
            "should properly indent after closing nested delimiters"
        )
        assertEquals(
            2, formatter.getCurrentLineIndentLevel("    >"),
            "should properly indent after closing angle brackets"
        )
        assertEquals(
            1, formatter.getCurrentLineIndentLevel("  }"),
            "should properly indent after closing outer brace"
        )
    }

    @Test
    fun testGetCurrentLineIndentLevelWithMultipleChanges() {
        val formatter = IndentFormatter(IndentType.Space(2))

        assertEquals(
            2, formatter.getCurrentLineIndentLevel("{ {"),
            "should increase indent by more than 1 for multiple opening delimiters on one line"
        )
        assertEquals(
            3, formatter.getCurrentLineIndentLevel("{ { {"),
            "should increase indent by multiple levels for three opening delimiters"
        )
        assertEquals(
            2, formatter.getCurrentLineIndentLevel("key: {nested: {"),
            "should increase indent by more than 1 for nested properties"
        )

        assertEquals(
            1, formatter.getCurrentLineIndentLevel("  } }"),
            "should have no effect on the next line for multiple closing delimiters as they unindent their own line"
        )
        assertEquals(
            2, formatter.getCurrentLineIndentLevel("    } } }"),
            "should maintain existing indent levels for multiple closing delimiters"
        )
    }

    @Test
    fun testGetCurrentLineIndentLevelWithDeferredClosures() {
        val formatter = IndentFormatter(IndentType.Space(2))

        assertEquals(
            0, formatter.getCurrentLineIndentLevel("key:val }}}"),
            "should trigger an unindent on the next line, not their own line, for non-leading close delimiters"
        )
        assertEquals(
            4, formatter.getCurrentLineIndentLevel("              key:val }}}"),
            "should maintain existing indent for trailing delimiters with leading spaces"
        )
    }

    @Test
    fun testGetCurrentLineIndentLevelWithNestedClosures() {
        val formatter = IndentFormatter(IndentType.Space(2))

        assertEquals(
            2, formatter.getCurrentLineIndentLevel("    }}"),
            "should handle multiple nested structures closing at once"
        )
        assertEquals(
            3, formatter.getCurrentLineIndentLevel("      }}}"),
            "should handle three nested structures closing at once"
        )

        assertEquals(
            2, formatter.getCurrentLineIndentLevel("    }>"),
            "should work with mixed bracket types"
        )
        assertEquals(
            3, formatter.getCurrentLineIndentLevel("      ]}>"),
            "should work with multiple mixed bracket types"
        )
    }

    @Test
    fun testNestedPlainObjects() {
        assertFormatting(
            """
                key:
                nested_key: 10
                another_nest_key: 3 .
                unnested_key: 44
            """.trimIndent(),
            """
              key:
                nested_key: 10
                another_nest_key: 3
                .
              unnested_key: 44
            """.trimIndent()
        )
    }

    @Test
    fun testNestedDashLists() {
        assertFormatting(
            """
                - 
                - "sub-list elem 1"
                - "sub-list elem 2" =
                - "outer list elem 1"
            """.trimIndent(),
            """
              - - 'sub-list elem 1'
                - 'sub-list elem 2'
                =
              - 'outer list elem 1'
            """.trimIndent()
        )
    }

    @Test
    fun testPlainObjectsInPlainLists() {
        assertFormatting(
            """
                - key11: 11
                key12: 12
                - key21: 22
                key22: 22
                - key31: 31
                key32: 32
            """.trimIndent(),
            """
            - key11: 11
              key12: 12
            
            - key21: 22
              key22: 22
            
            - key31: 31
              key32: 32
            """.trimIndent()
        )
    }

    @Test
    fun testInvalidObjectsInPlainLists() {
        assertFormatting(
            """
            - key11: 11
              key12:
            """.trimIndent(),
            """
                - key11: 11
                  key12:
            """.trimIndent(),
            roundTrip = false
        )

        assertFormatting(
            """
            - {
              key11: 11
              key12:
              }
            """.trimIndent(),
            """
                - key11: 11
                  key12:
            """.trimIndent(),
            roundTrip = false
        )
    }

    @Test
    fun testInvalidKsonWithTrailingComments() {
        assertFormatting(
            """
            # error: list with no value
            -

            # trailing comment
        """.trimIndent(),
            """
            # error: list with no value
            -

            # trailing comment
        """.trimIndent(),
            roundTrip = false
        )
    }

    /**
     * If a KSON document is fairly well-formed but has some unexpected trialing content, we should still
     * be able to format the valid portion of the document
     */
    @Test
    fun testFormattingSucceedsWithInvalidTrailingContent() {
        assertFormatting(
            """
                {outer:{inner: value}}
                "Illegal trailing content"
            """.trimIndent(),
            """
                outer:
                  inner: value
                  .
                .

                "Illegal trailing content"
            """.trimIndent()
        )

        assertFormatting(
            """
                key: value trailingContent
                list: [1,2,3] extraTrailingContent
            """.trimIndent(),
            """
                key: value
                .
                
                trailingContent
                
                list:
                  - 1
                  - 2
                  - 3
                  =
                .
                
                extraTrailingContent
            """.trimIndent()
        )

        assertFormatting(
            """
                key: value extraValue list:[1,2,3]
            """.trimIndent(),
            """
                key: value
                .
                
                extraValue
          
                list:
                  - 1
                  - 2
                  - 3
            """.trimIndent()
        )
    }

    @Test
    fun testErrorsAreWrittenWithoutTheWhitespaceAfterThem() {
        assertFormatting(
            """
            - 1.
            - 2
            """.trimIndent(),
            """
            - 1.
            - 2
            """.trimIndent()
        )

        assertFormatting(
            "[1., 2]",
            """
            <
              - 1.
              - 2
            >
            """.trimIndent(),
            formattingStyle = FormattingStyle.DELIMITED
        )
    }

    @Test
    fun testDelimitedFormattingStyleObjects() {
        assertFormatting(
            """
                key: value
            """.trimIndent(),
            """
                {
                  key: value
                }
            """.trimIndent(),
            formattingStyle = FormattingStyle.DELIMITED
        )

        assertFormatting(
            """
                key: 
                  nested: value
                  .
                unnested: value
            """.trimIndent(),
            """
                {
                  key: {
                    nested: value
                  }
                  unnested: value
                }
            """.trimIndent(),
            formattingStyle = FormattingStyle.DELIMITED
        )
    }

    @Test
    fun testDelimitedFormattingStyleLists() {
        assertFormatting(
            """
                list: [1,2,3]
            """.trimIndent(),
            """
                {
                  list: <
                    - 1
                    - 2
                    - 3
                  >
                }
            """.trimIndent(),
            formattingStyle = FormattingStyle.DELIMITED
        )

        assertFormatting(
            """
                [1,2,3]
            """.trimIndent(),
            """
               <
                 - 1
                 - 2
                 - 3
               >
            """.trimIndent(),
            formattingStyle = FormattingStyle.DELIMITED
        )

        assertFormatting(
            """
                list: 
                  - 1
                  - 2
                  - key: value
                  - 
                     - "new list"
                     =
                  - test
            """.trimIndent(),
            """
                {
                  list: <
                    - 1
                    - 2
                    - {
                        key: value
                      }
                    - <
                        - 'new list'
                      >
                    - test
                  >
                }
            """.trimIndent(),
            formattingStyle = FormattingStyle.DELIMITED
        )
    }

    @Test
    fun testDelimitedFormattingStyleEmbed() {
        assertFormatting(
            """
                $
                content
                $$
            """.trimIndent(),
            """
                %
                content
                %%
                """.trimIndent(),
            formattingStyle = FormattingStyle.DELIMITED
        )

        assertFormatting(
            """
                embedBlock: $
                content
                $$
            """.trimIndent(),
            """
                {
                  embedBlock: %
                    content
                    %%
                }
            """.trimIndent(),
            formattingStyle = FormattingStyle.DELIMITED
        )
    }

    @Test
    fun testDelimitedFormattingStyleKeepsPipesThatStartLines() {
        assertFormatting(
            """
                table: %md
                  | a | b |
                  |---|---|
                  %%
            """.trimIndent(),
            """
                {
                  table: %md
                    | a | b |
                    |---|---|
                    %%
                }
            """.trimIndent(),
            formattingStyle = FormattingStyle.DELIMITED
        )
    }

    @Test
    fun testCompactFormattingStyleSimpleObject() {
        assertFormatting(
            """
                "type": "object"
                "properties": {
                x: w
                }
            """.trimIndent(),
            """
                type:object properties:x:w
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        assertFormatting(
            """
                {
                  key: value
                  key: value
                }
            """.trimIndent(),
            """
                key:value key:value
                """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        assertFormatting(
            """
                {
                  key: "quoted value"
                  key: value
                }
            """.trimIndent(),
            """
                key:'quoted value'key:value
                """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        assertFormatting(
            """
                key: 1
                another: key
            """.trimIndent(),
            """
                key:1 another:key
                """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )
    }

    @Test
    fun testCompactFormattingStyleList() {
        assertFormatting(
            """
                list: <
                 - 1
                 - 2
                 - 3
                 >
            """.trimIndent(),
            """
                list:[1 2 3]
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )
    }

    @Test
    fun testCompactFormattingStyleNestedStructures() {
        assertFormatting(
            """
                list:
                 - 1
                 - 2
                 -
                   - 3
                   - 4
                   =
                 key: value

            """.trimIndent(),
            """
                list:[1 2 [3 4]]key:value
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        assertFormatting(
            """
                list:
                 - 1
                 - 2
                 -
                   - 3
                   - 4
                   =
                 key:
                   nestedkey: value
                   .
                 anotherkey: value

            """.trimIndent(),
            """
                list:[1 2 [3 4]]key:nestedkey:value.anotherkey:value
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        assertFormatting(
            """
                - key: value
                - key: value
            """.trimIndent(),
            """
                [{key:value}{key:value}]
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        assertFormatting(
            """
                - key: true
                - key: value
            """.trimIndent(),
            """
                [{key:true}{key:value}]
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        assertFormatting(
            """
                - key: 3
                - key: value
            """.trimIndent(),
            """
                [{key:3}{key:value}]
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        assertFormatting(
            """
            nested:
                - [key:value]
                - key: value
            """.trimIndent(),
            """
                nested:[[{key:value}]{key:value}]
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        assertFormatting(
            """
                - key11:
                   key12: value1
                - key21: value2
            """.trimIndent(),
            """
                [{key11:key12:value1}{key21:value2}]
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        assertFormatting(
            """
                - key11:
                   key12: 
                    key13: value1
                - key21: value2
            """.trimIndent(),
            """
                [{key11:key12:key13:value1}{key21:value2}]
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )
    }

    @Test
    fun testCompactFormattingStyleWithComments() {
        assertFormatting(
            """
                # comment
                key: value
                key: value
            """.trimIndent(),
            """
                # comment
                key:value key:value
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        assertFormatting(
            """
                key: value
                # comment
                key: value
            """.trimIndent(),
            """
                key:value
                # comment
                key:value
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        assertFormatting(
            """
                list: [1,2,3]
                # comment
            """.trimIndent(),
            """
                list:[1 2 3]
                # comment
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )
    }

    /**
     * A comment spans the rest of its line, so it is the one thing after which compact output resumes at
     * column 0.  A nested object hence needs delimiters because with plain syntax, continuing at column 0
     * violates the validations in [org.kson.validation.IndentValidator].
     */
    @Test
    fun testCompactFormattingStyleDelimitsContainersBrokenByComments() {
        assertFormatting(
            """
                person:
                  name: Leonardo
                  # a comment
                  nickname: Fibonacci
            """.trimIndent(),
            """
                person:{
                name:Leonardo
                # a comment
                nickname:Fibonacci}
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        // a comment on the *first* property breaks the object just the same
        assertFormatting(
            """
                person:
                  # a comment
                  name: Leonardo
                  nickname: Fibonacci
            """.trimIndent(),
            """
                person:{
                # a comment
                name:Leonardo nickname:Fibonacci}
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        assertFormatting(
            """
                deployment:
                  production:
                    database:
                      primary_host: db-1
                      # failover only, do not point traffic here
                      replica_host: db-2
            """.trimIndent(),
            """
                deployment:production:database:{
                primary_host:db-1
                # failover only, do not point traffic here
                replica_host:db-2}
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        // a broken object closes on its `}`, so it takes no end dot even though a property follows it
        assertFormatting(
            """
                outer:
                  first:
                    inner:
                      x: 1
                      # c
                      y: 2
                      .
                    .
                  second: 2
            """.trimIndent(),
            """
                outer:first:inner:{
                x:1
                # c
                y:2}.second:2
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )
    }

    @Test
    fun testCompactFormattingStyleGroupsPropertiesBetweenComments() {
        assertFormatting(
            """
                person:
                  a: 1
                  b: 2
                  # a comment
                  c: 3
                  d: 4
            """.trimIndent(),
            """
                person:{
                a:1 b:2
                # a comment
                c:3 d:4}
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        // several comments break the same object several times
        assertFormatting(
            """
                person:
                  a: 1
                  # first comment
                  b: 2
                  c: 3
                  # second comment
                  d: 4
            """.trimIndent(),
            """
                person:{
                a:1
                # first comment
                b:2 c:3
                # second comment
                d:4}
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        // comments stacked on one property each take a line, and the property still lands at column 0
        assertFormatting(
            """
                person:
                  a: 1
                  # one
                  # two
                  # three
                  b: 2
            """.trimIndent(),
            """
                person:{
                a:1
                # one
                # two
                # three
                b:2}
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )
    }

    /**
     * A list always writes its own `[`, so unlike an object it never needs delimiting --- but its elements still
     * have to come down to the column its breaks land on, which means opening on a line of its own
     */
    @Test
    fun testCompactFormattingStyleListsBrokenByComments() {
        assertFormatting(
            """
                list:
                  - 1
                  # a comment
                  - 2
            """.trimIndent(),
            """
                list:[
                1
                # a comment
                2]
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        // the first element already opens a line when it is the commented one
        assertFormatting(
            """
                list:
                  # a comment
                  - 1
                  - 2
            """.trimIndent(),
            """
                list:[
                # a comment
                1 2]
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        // an object element breaks like any other object, and needs no second pair of braces to separate it
        assertFormatting(
            """
                - c: 3
                - a: 1
                  # c
                  b: 2
            """.trimIndent(),
            """
                [{c:3}{
                a:1
                # c
                b:2}]
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )
    }

    @Test
    fun testCompactFormattingStyleGroupsElementsBetweenComments() {
        assertFormatting(
            """
                list:
                  - 1
                  - 2
                  # a comment
                  - 3
                  - 4
            """.trimIndent(),
            """
                list:[
                1 2
                # a comment
                3 4]
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        // several comments break the same list several times
        assertFormatting(
            """
                list:
                  - 1
                  # first
                  - 2
                  - 3
                  # second
                  - 4
            """.trimIndent(),
            """
                list:[
                1
                # first
                2 3
                # second
                4]
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        // comments stacked on one element each take a line, and the element still lands at column 0
        assertFormatting(
            """
                list:
                  - 1
                  # one
                  # two
                  - 2
            """.trimIndent(),
            """
                list:[
                1
                # one
                # two
                2]
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )
    }

    /**
     * Regression test for a bug in compact formatting that would transfer a comment from a list to its list
     * elements. Comments should not change what they are anchored to due to a format.
     */
    @Test
    fun testCompactFormattingStyleKeepsElementCommentsAttached() {
        assertFormatting(
            """
                # a comment
                - a: 1
                  b: 2
            """.trimIndent(),
            """
                [
                # a comment
                {a:1 b:2}]
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        assertFormatting(
            """
                - z: 0
                # a comment
                - a: 1
            """.trimIndent(),
            """
                [
                {z:0}
                # a comment
                {a:1}]
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        assertFormatting(
            """
                - 1
                # a comment
                - a: 2
            """.trimIndent(),
            """
                - 1
                # a comment
                - a: 2
            """.trimIndent()
        )
    }

    /**
     * Regression test against a blank line in compact formatting where an object element is followed by a
     * commented one, from the object and the list each supplying the line break the comment needs
     */
    @Test
    fun testCompactFormattingStyleCommentedElementAfterObject() {
        assertFormatting(
            """
                - a: 1
                # a comment
                - 2
            """.trimIndent(),
            """
                [
                {a:1}
                # a comment
                2]
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )
    }

    /**
     * Regression test against empty objects having an unnecessary trailing space in compact formatting
     */
    @Test
    fun testCompactFormattingStyleEmptyObject() {
        assertFormatting(
            """
                - {}
                - a: 1
            """.trimIndent(),
            """
                [{}{a:1}]
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        assertFormatting(
            """
                - {}
                # a comment
                - a: 1
            """.trimIndent(),
            """
                [
                {}
                # a comment
                {a:1}]
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )
    }

    /**
     * A root container opens at column 0 already, so a comment breaking it lands exactly where its entries
     * sit and there is nothing to delimit.  Compact output should not pay for braces it does not need.
     */
    @Test
    fun testCompactFormattingStyleLeavesRootObjectUndelimited() {
        assertFormatting(
            """
                name: Leonardo
                # a comment
                nickname: Fibonacci
            """.trimIndent(),
            """
                name:Leonardo
                # a comment
                nickname:Fibonacci
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )

        assertFormatting(
            """
                a: 1
                b: 2
                # a comment
                c: 3
                d: 4
            """.trimIndent(),
            """
                a:1 b:2
                # a comment
                c:3 d:4
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )
    }

    @Test
    fun testCompactFormattingStyleEmbedBlock() {
        assertFormatting(
            """
                embed: ${'$'}tag
                  content
                  $$
                key: value  
            """.trimIndent(),
            """
                embed:%tag
                content
                %%key:value
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )
    }

    @Test
    fun testCompactFormattingStyleReservedKeywords() {
        assertFormatting(
            """
                key: true
                key: false
                key: null
            """.trimIndent(),
            """
                key:true key:false key:null
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )
    }

    @Test
    fun testCompactEndDotIsSpacedOffFromAPropertyInError() {
        assertFormatting(
            "{ x: { 200: 1 }, z: 1 }",
            "x:200: 1 .z:1",
            formattingStyle = FormattingStyle.COMPACT
        )
    }

    @Test
    fun testPlainFormattingEmptyObject() {
        assertFormatting(
            """
                key:
                {}
            """.trimIndent(),
            """
                key: {}
            """.trimIndent(),
            formattingStyle = FormattingStyle.PLAIN
        )

        assertFormatting(
            """
                  - {}
                  - items: {}
            """.trimIndent(),
            """
                  - {}
                  - items: {}
            """.trimIndent(),
            formattingStyle = FormattingStyle.PLAIN
        )
    }

    @Test
    fun testDelimitedFormattingEmptyObject() {
        assertFormatting(
            """
                key:
                {}
            """.trimIndent(),
            """
                {
                  key: {}
                }
            """.trimIndent(),
            formattingStyle = FormattingStyle.DELIMITED
        )
    }

    @Test
    fun testCompactFormattingEmptyObject() {
        assertFormatting(
            """
                key: {}
            """.trimIndent(),
            """
                key:{}
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )
    }

    @Test
    fun testPlainFormattingEmptyList() {
        assertFormatting(
            """
                key:
                <>
            """.trimIndent(),
            """
                key: <>
            """.trimIndent(),
            formattingStyle = FormattingStyle.PLAIN
        )
    }

    @Test
    fun testDelimitedFormattingEmptyList() {
        assertFormatting(
            """
                key:
                <>
            """.trimIndent(),
            """
                {
                  key: <>
                }
            """.trimIndent(),
            formattingStyle = FormattingStyle.DELIMITED
        )
    }

    @Test
    fun testCompactFormattingEmptyList() {
        assertFormatting(
            """
                key: <>
            """.trimIndent(),
            """
                key:<>
            """.trimIndent(),
            formattingStyle = FormattingStyle.COMPACT
        )
    }

    @Test
    fun testFormatEmptyNestedList() {
        assertFormatting(
            """
                -
                  <>
            """.trimIndent(),
            """
                - <>
            """.trimIndent()
        )
    }

    @Test
    fun testEmptyDocumentWithComment() {
        assertFormatting(
            """
                # just a comment
            """.trimIndent(),
            """
                # just a comment
            """.trimIndent()
        )


        assertFormatting(
            """
                # comment
                
            """.trimIndent(),
            """
                # comment
                
            """.trimIndent()
        )
    }

    @Test
    fun testTrailingContentWithEndDot() {
        assertFormatting(
            """
                outer:
                  nest1:
                    nest2: 4
                    .
                  .
                .
                outer2: 8 # unexpected trailing content
            """.trimIndent(),
            """
                outer:
                  nest1:
                    nest2: 4
                    .
                  .
                .
                
                outer2: 8 # unexpected trailing content
            """.trimIndent()
        )
    }

    @Test
    fun testMultipleTrailingContent() {
        assertFormatting(
            """
                outer:
                  nest1:
                    nest2: 4
                    .
                  .
                .
                outer2: 8 # unexpected trailing content
                .
                outer:
                  nest1:
                    nest2: 4
                    .
                  .
                .
                # unexpected trailing content
                outer2: 8
            """.trimIndent(),
            """
                outer:
                  nest1:
                    nest2: 4
                    .
                  .
                .
                
                outer2: 8 # unexpected trailing content
                .
                
                outer:
                  nest1:
                    nest2: 4
                    .
                  .
                .
                
                # unexpected trailing content
                outer2: 8
            """.trimIndent()
        )

        assertFormatting(
            """
                - 
                  - 
                    - list
                    =
                  =
                =
                key: value
                - 
                  - 
                    - list
                    =
                  =
                =
                key: value
            """.trimIndent(),
            """
                - - - list
                    =
                  =
                =
                
                key: value
                
                - - - list
                    =
                  =
                =
                
                key: value
            """.trimIndent()
        )
    }

    @Test
    fun testTrailingContentWithEndDash() {
        assertFormatting(
            """
                -
                  -
                    - list
                    =
                  =
                =
                key: value
            """.trimIndent(),
            """
                - - - list
                    =
                  =
                =

                key: value
            """.trimIndent()
        )
    }

    // Embed block rules tests

    @Test
    fun testExactPathMatchFormatsAsEmbedBlock() {
        assertFormatting(
            """
            config:
              script: "echo hello"
            """.trimIndent(),
            """
            config:
              script: %
                echo hello
                %%
            """.trimIndent(),
            embedBlockRules = listOf(embedRule("/config/script")),
        )
    }

    @Test
    fun testExactPathMatchWithTagFormatsAsEmbedBlockWithTag() {
        assertFormatting(
            """
            scripts:
              build: "make all"
            """.trimIndent(),
            """
            scripts:
              build: %bash
                make all
                %%
            """.trimIndent(),
            embedBlockRules = listOf(embedRule("/scripts/build", "bash")),
        )
    }

    @Test
    fun testEmbedRuleTagIsEscaped() {
        assertFormatting(
            """
            scripts:
              build: "make all"
            """.trimIndent(),
            // note that the quotes here are of course not escaped: escaped quotes are illegal in an embed tag
            """
            scripts:
              build: %"C:\\temp"\nbash
                make all
                %%
            """.trimIndent(),
            embedBlockRules = listOf(embedRule("/scripts/build", "\"C:\\temp\"\nbash")),
        )

        // leading spaces are escaped since they would otherwise be skipped as the space between delimiter and tag
        assertFormatting(
            """
            scripts:
              build: "make all"
            """.trimIndent(),
            """
            scripts:
              build: %\u0020\u0020bash
                make all
                %%
            """.trimIndent(),
            embedBlockRules = listOf(embedRule("/scripts/build", "  bash")),
        )
    }

    @Test
    fun testWildcardPatternMatchesAllChildren() {
        assertFormatting(
            """
            scripts:
              build: "make all"
              deploy: "rsync -av"
            """.trimIndent(),
            """
            scripts:
              build: %bash
                make all
                %%
              deploy: %bash
                rsync -av
                %%
            """.trimIndent(),
            embedBlockRules = listOf(embedRule("/scripts/*", "bash")),
        )
    }

    @Test
    fun testMultilineStringFormatsCorrectlyAsEmbedBlock() {
        assertFormatting(
            """
            scripts:
              build: "#!/bin/bash\necho 'Building...'\nmake all"
            """.trimIndent(),
            """
            scripts:
              build: %bash
                #!/bin/bash
                echo 'Building...'
                make all
                %%
            """.trimIndent(),
            embedBlockRules = listOf(embedRule("/scripts/build", "bash")),
        )
    }

    @Test
    fun testNonMatchingPathsAreFormattedNormally() {
        assertFormatting(
            """
            name: value
            scripts:
              build: "make all"
            """.trimIndent(),
            """
            name: value
            scripts:
              build: %bash
                make all
                %%
            """.trimIndent(),
            embedBlockRules = listOf(embedRule("/scripts/*", "bash")),
        )
    }

    @Test
    fun testRecursiveDescentMatchesNestedPaths() {
        assertFormatting(
            """
            data:
              level1:
                level2:
                  code: "print('hello')"
            """.trimIndent(),
            """
            data:
              level1:
                level2:
                  code: %python
                    print('hello')
                    %%
            """.trimIndent(),
            embedBlockRules = listOf(embedRule("/data/**/code", "python")),
        )
    }

    @Test
    fun testArrayIndexInPath() {
        assertFormatting(
            """
            scripts:
              - "echo first"
              - "echo second"
            """.trimIndent(),
            """
            scripts:
              - %
                echo first
                %%
              - 'echo second'
            """.trimIndent(),
            embedBlockRules = listOf(embedRule("/scripts/0")),
        )
    }

    @Test
    fun testArrayIndexWithLeadingZeroInPathMatchesNoItem() {
        val source = """
            scripts:
              - "echo first"
              - "echo second"
        """.trimIndent()
        assertFormatting(
            source,
            """
            scripts:
              - 'echo first'
              - %
                echo second
                %%
            """.trimIndent(),
            embedBlockRules = listOf(embedRule("/scripts/1")),
        )
        assertFormatting(
            source,
            """
            scripts:
              - 'echo first'
              - 'echo second'
            """.trimIndent(),
            embedBlockRules = listOf(embedRule("/scripts/01")),
        )
    }

    @Test
    fun testWildcardMatchesArrayIndices() {
        assertFormatting(
            """
            scripts:
              - "echo first"
              - "echo second"
            """.trimIndent(),
            """
            scripts:
              - %bash
                echo first
                %%
              - %bash
                echo second
                %%
            """.trimIndent(),
            embedBlockRules = listOf(embedRule("/scripts/*", "bash")),
        )
    }

    @Test
    fun testEmptyEmbedRulesHasNoEffect() {
        assertFormatting(
            """
            name: value
            """.trimIndent(),
            """
            name: value
            """.trimIndent(),
            embedBlockRules = emptyList()
        )
    }

    @Test
    fun testClassicFormatStyleIgnoresEmbedRules() {
        // escapes in the source must render identically whether or not an embed rule matches
        val source = """
            scripts:
              build: 'printf "%s\\n" \'done\' caf\u00e9'
            """.trimIndent()
        val expected = """
            {
              "scripts": {
                "build": "printf \"%s\\n\" 'done' caf\u00e9"
              }
            }
            """.trimIndent()

        assertFormatting(
            source,
            expected,
            formattingStyle = FormattingStyle.CLASSIC
        )
        assertFormatting(
            source,
            expected,
            embedBlockRules = listOf(embedRule("/scripts/build", "bash")),
            formattingStyle = FormattingStyle.CLASSIC,
            roundTrip = false
        )
    }

    @Test
    fun testMinLengthSkipsShortStrings() {
        assertFormatting(
            """
            scripts:
              build: "make all"
              deploy: "rsync -av --delete /src/ /dst/"
            """.trimIndent(),
            """
            scripts:
              build: 'make all'
              deploy: 'rsync -av --delete /src/ /dst/'
            """.trimIndent(),
            embedBlockRules = listOf(embedRule("/scripts/*", "bash", minLength = 80)),
        )
    }

    @Test
    fun testMinLengthIncludesStringsAtExactLength() {
        assertFormatting(
            """
            config:
              cmd: "abc"
            """.trimIndent(),
            """
            config:
              cmd: %
                abc
                %%
            """.trimIndent(),
            embedBlockRules = listOf(embedRule("/config/cmd", minLength = 3)),
        )
    }

    @Test
    fun testContentWithPercentSignsUsesDollarDelimiter() {
        assertFormatting(
            """
            scripts:
              build: "echo 100%% complete"
            """.trimIndent(),
            """
            scripts:
              build: $
                echo 100%% complete
                $$
            """.trimIndent(),
            embedBlockRules = listOf(embedRule("/scripts/build")),
        )
    }

    @Test
    fun testMalformedInputWithEmbedRulesDoesNotThrow() {
        // Regression: format() used to throw ShouldNotHappenException when the AST contained hidden
        // AstNodeError nodes (parsed with ignoreErrors = true) while embed block rules were active.
        val malformedInput = "version: v1name: namepipeline:  g1:    tasks:      task1:"
        val withRules = format(
            malformedInput,
            KsonFormatterConfig(embedBlockRules = listOf(embedRule("/pipeline/**/tasks/*")))
        )
        val withoutRules = format(malformedInput, KsonFormatterConfig())
        // With unrecoverable parse state, the embed rules fall back to a no-op — output matches the rule-free path.
        assertEquals(withoutRules, withRules)
    }
}
