package org.kson

import org.kson.tooling.navigation.CaretPath
import org.kson.tooling.navigation.KsonValuePathBuilder
import org.kson.tooling.navigation.NewKeySite
import org.kson.parser.Coordinates
import org.kson.parser.Location
import org.kson.value.navigation.json_pointer.JsonPointer
import org.kson.tooling.KsonTooling.parse
import org.kson.tooling.Range
import org.kson.walker.TreePointer
import kotlin.test.*

/**
 * Tests for [KsonValuePathBuilder]
 */
class KsonValuePathBuilderTest {

    /**
     * Helper to test path building at the <caret> position in the document.
     *
     * [documentWithCaret] contains a single <caret> marker indicating the cursor position.
     * [expectedPath] is the expected path result.
     * [includePropertyKeys] controls whether property keys should be included in the path.
     */
    private fun assertPathAtCaret(
        documentWithCaret: String,
        expectedPath: JsonPointer?,
        includePropertyKeys: Boolean = true
    ) {
        val caretMarker = "<caret>"
        val caretIndex = documentWithCaret.indexOf(caretMarker)
        require(caretIndex >= 0) { "Document must contain $caretMarker marker" }

        // Calculate line and column
        val beforeCaret = documentWithCaret.take(caretIndex)
        val line = beforeCaret.count { it == '\n' }
        val column = caretIndex - (beforeCaret.lastIndexOf('\n') + 1)

        // Remove caret marker from document
        val document = documentWithCaret.replace(caretMarker, "")

        val actualPath = KsonValuePathBuilder(parse(document), Coordinates(line, column))
            .buildTreePointerToPosition(includePropertyKeys = includePropertyKeys)

        assertEquals(expectedPath, actualPath?.pointer, "Path does not match expected value")
    }

    @Test
    fun testBuildTreePointerToPosition_simpleProperty() {
        assertPathAtCaret(
            """
            name: <caret>John
            age: 30
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("name"))
        )
    }

    @Test
    fun testBuildTreePointerToPosition_secondProperty() {
        assertPathAtCaret(
            """
            name: John
            age: <caret>30
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("age"))
        )
    }

    @Test
    fun testBuildTreePointerToPosition_nestedProperty() {
        assertPathAtCaret(
            """
            person:
              name: <caret>Alice
              age: 25
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("person", "name"))
        )
    }

    @Test
    fun testBuildTreePointerToPosition_deeplyNestedProperty() {
        assertPathAtCaret(
            """
            company:
              address:
                city: <caret>Boston
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("company", "address", "city"))
        )
    }

    @Test
    fun testBuildTreePointerToPosition_arrayItem() {
        assertPathAtCaret(
            """
            tags:
              - <caret>kotlin
              - multiplatform
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("tags", "0")) // Path includes array index
        )
    }

    @Test
    fun testBuildTreePointerToPosition_freshDashListItem() {
        // a dash with no value yet opens the list's next item, so the caret targets that index
        assertPathAtCaret(
            """
            tags:
              - kotlin
              - <caret>
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("tags", "1")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_keyBeingTypedInPlainObject() {
        // the colon-less key lands in trailing content, so the path comes from `John` instead
        assertPathAtCaret(
            """
            person:
              name: John
              a<caret>
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("person")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_keyBeingTypedAfterList() {
        // a key can only belong to an object, so the path walks back out of the list above it
        assertPathAtCaret(
            """
            person:
              hobbies:
                - reading
              a<caret>
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("person")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_keyBeingTypedAfterDelimitedObject() {
        // the `}` ends `inner`, so the key belongs to the object around it, even though the last
        // value in `inner` ends right where the `}` begins
        assertPathAtCaret(
            """
            outer:
              inner: {x: y}
              a<caret>
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("outer")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_afterDelimitedListItem() {
        // a closed item leaves the caret in the list, just as `- y` would
        assertPathAtCaret(
            """
            items:
              - {x: y}
            <caret>
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("items")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_afterBracketList() {
        // the `]` ends `a`, so the caret is back in the root object, even though `2` ends right
        // where the `]` begins
        assertPathAtCaret(
            """
            a: [1, 2]
            <caret>
            """.trimIndent(),
            expectedPath = JsonPointer.ROOT,
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_afterDelimitedDashList() {
        // likewise the `>` ends `a`, even though `y` ends right where the `>` begins
        assertPathAtCaret(
            """
            a: <- x - y>
            <caret>
            """.trimIndent(),
            expectedPath = JsonPointer.ROOT,
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_afterEndDashedList() {
        // likewise the end-dash ends `a`, even though `y` ends right where the `=` begins
        assertPathAtCaret(
            """
            a:
              - x
              - y=
            <caret>
            """.trimIndent(),
            expectedPath = JsonPointer.ROOT,
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_afterIgnoredEndDot() {
        // an end-dot inside `{}` is ignored, so it ends nothing and the caret is still in `settings`
        assertPathAtCaret(
            "settings: {theme: dark. <caret> }",
            expectedPath = JsonPointer.fromTokens(listOf("settings")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_afterEmptyValueCloser() {
        // past the `}` of `{a: }` the caret is in the object around it, not in the empty value of `a`
        assertPathAtCaret(
            "{x: {a: } <caret> }",
            expectedPath = JsonPointer.ROOT,
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_afterEmptyValueCloserAndComma_forCompletion() {
        // past the comma after the `}` of an object with an empty value, the caret is in the container around it
        assertPathAtCaret(
            "{\"outer\": {\"x\": },\n<caret>\n}",
            expectedPath = JsonPointer.ROOT,
            includePropertyKeys = false
        )
        assertPathAtCaret(
            "{\"outer\": {\"x\": },<caret> \"b\": 2}",
            expectedPath = JsonPointer.ROOT,
            includePropertyKeys = false
        )
        assertPathAtCaret(
            "{\"list\": [{\"k\": },<caret> {}]}",
            expectedPath = JsonPointer.fromTokens(listOf("list")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_afterEmptyValueCloserAndComma_forDefinition() {
        // a definition lookup describes the token at the caret, and whitespace past a comma is on none
        assertPathAtCaret(
            "{\"outer\": {\"x\": },\n<caret>\n}",
            expectedPath = null
        )
    }

    @Test
    fun testBuildTreePointerToPosition_afterQuotedValueAndComma_forCompletion() {
        // a quoted string's span ends before its close quote, so the comma starts outside it; the caret past the
        // comma is still in `outer`, as it is after an unquoted value
        assertPathAtCaret(
            "{\"outer\": {\"a\": \"x\",\n<caret>\n}}",
            expectedPath = JsonPointer.fromTokens(listOf("outer")),
            includePropertyKeys = false
        )
        assertPathAtCaret(
            "{\"outer\": {\"a\": 1,\n<caret>\n}}",
            expectedPath = JsonPointer.fromTokens(listOf("outer")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_afterQuotedValueAndComma_forDefinition() {
        // whitespace past a comma is on no token, whatever the value before it
        assertPathAtCaret(
            "{\"outer\": {\"a\": \"x\",\n<caret>\n}}",
            expectedPath = null
        )
        assertPathAtCaret(
            "{\"outer\": {\"a\": 1,\n<caret>\n}}",
            expectedPath = null
        )
    }

    @Test
    fun testBuildTreePointerToPosition_afterQuotedListItemAndComma() {
        // likewise the caret past `"red",` is still in the list
        assertPathAtCaret(
            "{\"tags\": [\"red\",\n<caret>\n]}",
            expectedPath = JsonPointer.fromTokens(listOf("tags")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_rightAfterComma_forCompletion() {
        // the caret touching the comma's end is past the comma, in `outer`
        assertPathAtCaret(
            "{\"outer\": {\"a\": 1,<caret>\n}}",
            expectedPath = JsonPointer.fromTokens(listOf("outer")),
            includePropertyKeys = false
        )
        assertPathAtCaret(
            "{\"outer\": {\"a\": \"x\",<caret>\n}}",
            expectedPath = JsonPointer.fromTokens(listOf("outer")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_rightAfterComma_forDefinition() {
        // a comma is neither a key nor a value, so a caret at the end of the comma is on no token
        assertPathAtCaret(
            "{\"outer\": {\"a\": 1,<caret>\n}}",
            expectedPath = null
        )
        assertPathAtCaret(
            "{\"outer\": {\"a\": \"x\",<caret>\n}}",
            expectedPath = null
        )
    }

    @Test
    fun testBuildTreePointerToPosition_beforeComma_forCompletion() {
        // the caret touching the value is still on it, as at `a: tr<caret>` without a comma
        assertPathAtCaret(
            "{\"outer\": {\"a\": tr<caret>,\n}}",
            expectedPath = JsonPointer.fromTokens(listOf("outer", "a")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_betweenQuotedValueAndComma_forCompletion() {
        // likewise the caret touching the close quote is on the value, as at `"a": "x"<caret>` without a comma
        assertPathAtCaret(
            "{\"outer\": {\"a\": \"x\"<caret>,\n}}",
            expectedPath = JsonPointer.fromTokens(listOf("outer", "a")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_betweenQuotedValueAndComma_forDefinition() {
        assertPathAtCaret(
            "{\"outer\": {\"a\": \"x\"<caret>,\n}}",
            expectedPath = JsonPointer.fromTokens(listOf("outer", "a"))
        )
        assertPathAtCaret(
            "outer:\n  a: 'x'<caret>,\n  b: 1",
            expectedPath = JsonPointer.fromTokens(listOf("outer", "a"))
        )
    }

    @Test
    fun testBuildTreePointerToPosition_betweenQuotedListItemAndComma() {
        assertPathAtCaret(
            "{\"tags\": [\"red\"<caret>, \"blue\"]}",
            expectedPath = JsonPointer.fromTokens(listOf("tags", "0")),
            includePropertyKeys = false
        )
        assertPathAtCaret(
            "{\"tags\": [\"red\"<caret>, \"blue\"]}",
            expectedPath = JsonPointer.fromTokens(listOf("tags", "0"))
        )
    }

    @Test
    fun testBuildTreePointerToPosition_betweenCloserAndComma_forCompletion() {
        // a closer ends a value, so a caret at the end of the closer is past the value, in the object around the value
        assertPathAtCaret(
            "{\"outer\": {\"x\": 1}<caret>, \"b\": 2}",
            expectedPath = JsonPointer.ROOT,
            includePropertyKeys = false
        )
        assertPathAtCaret(
            "{\"outer\": [1, 2]<caret>, \"b\": 2}",
            expectedPath = JsonPointer.ROOT,
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_betweenCloserAndComma_forDefinition() {
        // a caret touching the `}` is past it, as whitespace past the `}` is, so on no token
        assertPathAtCaret(
            "{\"outer\": {\"x\": 1}<caret>, \"b\": 2}",
            expectedPath = null
        )
        assertPathAtCaret(
            "{\"outer\": {\"x\": 1} <caret>, \"b\": 2}",
            expectedPath = null
        )
    }

    @Test
    fun testBuildTreePointerToPosition_touchingCloserWithoutComma() {
        assertPathAtCaret(
            "{\"outer\": {\"x\": 1}<caret>\n}",
            expectedPath = JsonPointer.ROOT,
            includePropertyKeys = false
        )
        assertPathAtCaret(
            "a: [1, 2]<caret>\nb: 3",
            expectedPath = JsonPointer.ROOT,
            includePropertyKeys = false
        )
        assertPathAtCaret(
            "a: <- x - y><caret>\nb: 3",
            expectedPath = JsonPointer.ROOT,
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_touchingEmptyValueCloser() {
        // touching the `}` of `{a: }` is past it, in the object around it, not in the empty value of `a`
        assertPathAtCaret(
            "{x: {a: }<caret> }",
            expectedPath = JsonPointer.ROOT,
            includePropertyKeys = false
        )
        assertPathAtCaret(
            "{\"outer\": {\"x\": }<caret>, \"b\": 2}",
            expectedPath = JsonPointer.ROOT,
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_touchingEndDotOrEndDash() {
        assertPathAtCaret(
            "a:\n  x: y.<caret>\nb: 3",
            expectedPath = JsonPointer.ROOT,
            includePropertyKeys = false
        )
        assertPathAtCaret(
            "a:\n  - x\n  - y=<caret>\nb: 3",
            expectedPath = JsonPointer.ROOT,
            includePropertyKeys = false
        )
        // an end-dot inside `{}` ends nothing, so past it the caret is still in `settings`
        assertPathAtCaret(
            "settings: {theme: dark.<caret> }",
            expectedPath = JsonPointer.fromTokens(listOf("settings")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_beforeSpacedComma_forDefinition() {
        // whitespace before a comma is on no token, as whitespace past one is
        assertPathAtCaret(
            "{\"outer\": {\"a\": 1 <caret>,\n}}",
            expectedPath = null
        )
        assertPathAtCaret(
            "{\"outer\": {\"a\": \"x\" <caret>,\n}}",
            expectedPath = null
        )
    }

    @Test
    fun testBuildTreePointerToPosition_afterValueSpacedFromItsComma() {
        assertPathAtCaret(
            "{\"outer\": {\"a\": 1 ,\n<caret>\n}}",
            expectedPath = JsonPointer.fromTokens(listOf("outer")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_afterCommaBetweenDashListsInBrackets_forCompletion() {
        // `[- 1, - 2]` is a bracket list of two dash lists.  Past the comma the caret is in the bracket list, not in
        // the first dash list
        assertPathAtCaret(
            "{outer: [- 1,<caret> - 2]}",
            expectedPath = JsonPointer.fromTokens(listOf("outer")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_afterCommaOutsideTree_forCompletion() {
        // a comma after an undelimited object is trailing content outside the tree, so the caret is resolved from the
        // token before the comma
        assertPathAtCaret(
            "a:\n  b: 1,\n  <caret>",
            expectedPath = JsonPointer.fromTokens(listOf("a")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_afterCommaBeforeFurtherComma_forCompletion() {
        // extra commas directly after the comma form an error element, so the error element is the node at the
        // comma's end
        assertPathAtCaret(
            "{x: [1,<caret>,, 2]}",
            expectedPath = JsonPointer.fromTokens(listOf("x", "1")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_betweenValueAndCloser_forCompletion() {
        // the caret is at the `}`, not past it, so it is still on `act`
        assertPathAtCaret(
            "{status: act<caret>}",
            expectedPath = JsonPointer.fromTokens(listOf("status")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_betweenValueAndCloser_forDefinition() {
        assertPathAtCaret(
            "{status: act<caret>}",
            expectedPath = JsonPointer.fromTokens(listOf("status")),
            includePropertyKeys = true
        )
    }

    @Test
    fun testBuildTreePointerToPosition_betweenColonAndCloser() {
        // the caret touching the `}` right after a colon is in that empty value, at any depth
        assertPathAtCaret(
            "{a: <caret>}",
            expectedPath = JsonPointer.fromTokens(listOf("a")),
            includePropertyKeys = false
        )
        assertPathAtCaret(
            "{a: <caret>}",
            expectedPath = JsonPointer.fromTokens(listOf("a"))
        )
        assertPathAtCaret(
            "{x: {a: <caret>}}",
            expectedPath = JsonPointer.fromTokens(listOf("x", "a")),
            includePropertyKeys = false
        )
        assertPathAtCaret(
            "{x: {a: <caret>}}",
            expectedPath = JsonPointer.fromTokens(listOf("x", "a"))
        )
    }

    @Test
    fun testBuildTreePointerToPosition_betweenColonAndQuotedValue() {
        // the caret just before a value's open quote is in that value
        assertPathAtCaret(
            "{\"a\": <caret>\"x\"}",
            expectedPath = JsonPointer.fromTokens(listOf("a")),
            includePropertyKeys = false
        )
        assertPathAtCaret(
            "{\"a\": <caret>\"x\"}",
            expectedPath = JsonPointer.fromTokens(listOf("a"))
        )
    }

    @Test
    fun testBuildTreePointerToPosition_betweenColonAndUnreadableValue() {
        // the caret before a value the parser cannot read, here a list without dashes, is still on its property
        assertPathAtCaret(
            "{x: <caret><1>}",
            expectedPath = JsonPointer.fromTokens(listOf("x")),
            includePropertyKeys = false
        )
        assertPathAtCaret(
            "{x: <caret><1>}",
            expectedPath = JsonPointer.fromTokens(listOf("x"))
        )
    }

    @Test
    fun testBuildTreePointerToPosition_betweenColonAndComma() {
        // a comma is not part of a value, so a caret before the comma is still right after the colon
        assertPathAtCaret(
            "{a: <caret>,}",
            expectedPath = JsonPointer.fromTokens(listOf("a")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_definitionAfterDelimitedObject() {
        // whitespace past the `}` is on no token, so it resolves to neither the object nor `dark` inside it
        assertPathAtCaret(
            "settings: {theme: dark} <caret>",
            expectedPath = null
        )
    }

    @Test
    fun testBuildTreePointerToPosition_definitionAfterBracketList() {
        assertPathAtCaret(
            "a: [1, 2] <caret>",
            expectedPath = null
        )
    }

    @Test
    fun testBuildTreePointerToPosition_definitionOffAToken() {
        // a definition lookup describes the token at the caret, and a comment, the space after a colon or an empty
        // document holds none
        assertPathAtCaret("a: x # a <caret>note\nb: y", expectedPath = null)
        assertPathAtCaret("# a <caret>note\na: x", expectedPath = null)
        assertPathAtCaret("name: <caret>\nage: 30", expectedPath = null)
        assertPathAtCaret("<caret>", expectedPath = null)
    }

    @Test
    fun testBuildTreePointerToPosition_definitionAtKeyBeingTyped() {
        // only completion knows the caret is mid-keystroke: a definition lookup on content the
        // parser dropped resolves nothing rather than guessing from a token elsewhere
        assertPathAtCaret(
            """
            person:
              name: John
              a<caret>
            """.trimIndent(),
            expectedPath = null
        )
    }

    @Test
    fun testBuildTreePointerToPosition_nestedArrayItem() {
        assertPathAtCaret(
            """
            users:
              - name: <caret>Alice
                age: 30
              - name: Bob
                age: 25
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("users", "0", "name")) // Path includes array index and property name
        )
    }

    @Test
    fun testBuildTreePointerToPosition_afterColon() {
        assertPathAtCaret(
            """
            name: <caret>
            age: 30
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("name")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_emptyDocument() {
        assertPathAtCaret(
            "<caret>",
            expectedPath = JsonPointer.ROOT, // Empty document returns root pointer for schema completions
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_rootLevel() {
        // When caret is at the start of a line with a property, it returns that property's path
        assertPathAtCaret(
            """
            <caret>name: John
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("name"))
        )
    }


    @Test
    fun testBuildTreePointerToPosition_classic_simpleProperty() {
        assertPathAtCaret(
            """
            {
              "name": "<caret>John",
              "age": 30
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("name"))
        )
    }

    @Test
    fun testBuildTreePointerToPosition_classic_secondProperty() {
        assertPathAtCaret(
            """
            {
              "name": "John",
              "age": <caret>30
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("age"))
        )
    }

    @Test
    fun testBuildTreePointerToPosition_classic_nestedProperty() {
        assertPathAtCaret(
            """
            {
              "person": {
                "name": "<caret>Alice",
                "age": 25
              }
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("person", "name"))
        )
    }

    @Test
    fun testBuildTreePointerToPosition_classic_deeplyNestedProperty() {
        assertPathAtCaret(
            """
            {
              "company": {
                "address": {
                  "city": "<caret>Boston"
                }
              }
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("company", "address", "city"))
        )
    }

    @Test
    fun testBuildTreePointerToPosition_classic_arrayItem() {
        assertPathAtCaret(
            """
            {
              "tags": [
                "<caret>kotlin",
                "multiplatform"
              ]
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("tags", "0")) // Path includes array index
        )
    }

    @Test
    fun testBuildTreePointerToPosition_classic_nestedArrayItem() {
        assertPathAtCaret(
            """
            {
              "users": [
                {
                  "name": "<caret>Alice",
                  "age": 30
                },
                {
                  "name": "Bob",
                  "age": 25
                }
              ]
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("users", "0", "name")) // Path includes array index and property name
        )
    }

    @Test
    fun testBuildTreePointerToPosition_classic_afterColon() {
        assertPathAtCaret(
            """
            {
              "name": <caret>,
              "age": 30
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("name")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_classic_emptyDocument() {
        assertPathAtCaret(
            "<caret>",
            expectedPath = JsonPointer.ROOT, // Empty document returns root pointer for schema completions
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_classic_rootLevel() {
        assertPathAtCaret(
            """
            {<caret>
              "name": "John"
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(emptyList()) // At root level inside braces
        )
    }

    @Test
    fun testBuildTreePointerToPosition_classic_multiLevelNesting() {
        assertPathAtCaret(
            """
            {
              "root": {
                "level1": {
                  "level2": {
                    "level<caret>3": "value"
                  }
                }
              }
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("root", "level1", "level2", "level3"))
        )
    }

    @Test
    fun testBuildTreePointerToPosition_classic_fixInvalidDocumentWithoutKey() {
        assertPathAtCaret(
            """
            {
              "key": <caret>
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("key")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_classic_onPropertyKey_forCompletion() {
        // When cursor is on property key, for completion, path should drop last element (go to parent)
        assertPathAtCaret(
            """
            {
              "user<caret>name": "johndoe"
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(emptyList()), // Drops "username", returns empty (parent of root)
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_classic_onPropertyKey_forDefinition() {
        // When cursor is on property key, for definition, path should keep the property
        assertPathAtCaret(
            """
            {
              "user<caret>name": "johndoe"
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("username")), // Keeps "username" for definition lookup
            includePropertyKeys = true
        )
    }

    @Test
    fun testBuildTreePointerToPosition_classic_repeatedPropertyName_afterColon() {
        // When a property name appears at multiple nesting levels, the path builder
        // should still correctly add the inner property name after its colon.
        // Regression test: previously the string comparison guard against duplicate
        // pointer tokens would false-negative when the same name appeared at both levels.
        assertPathAtCaret(
            """
            {
              "name": {
                "name": <caret>
              }
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("name", "name")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_classic_escapedPropertyKey_afterColon() {
        // Property key with escape sequences — the path should use the processed
        // (unescaped) key, matching what the AST walker produces.
        assertPathAtCaret(
            """
            {
              "key\twith\ttabs": <caret>
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("key\twith\ttabs")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_classic_escapedPropertyKey_onKey() {
        // Cursor on a quoted key with escapes — definition lookup should use processed name
        assertPathAtCaret(
            """
            {
              "key<caret>\twith\ttabs": "value"
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("key\twith\ttabs")),
            includePropertyKeys = true
        )
    }

    @Test
    fun testBuildTreePointerToPosition_classic_quoteEscapedPropertyKey_afterColon() {
        // A key may only escape the quote that delimits it, so `\'` is processed in the single-quoted
        // key but kept as an invalid escape in the double-quoted one
        assertPathAtCaret(
            """
            {
              'it\'s': {
                "it\'s": <caret>
              }
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("it's", "it\\'s")),
            includePropertyKeys = false
        )
    }

    @Test
    fun testBuildTreePointerToPosition_classic_quoteEscapedPropertyKey_onKey() {
        // Cursor on a double-quoted key with an invalid `\'` escape does not process the invalid escape
        assertPathAtCaret(
            """
            {
              "it<caret>\'s": "value"
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("it\\'s")),
            includePropertyKeys = true
        )
    }

    /**
     * Helper to test the completion placeholder span ([CaretPath.placeholderLocation]) at the
     * <caret> position. The placeholder is only populated for completion (includePropertyKeys =
     * false), so that is the mode asserted here.
     *
     * [expectedPlaceholderText], when non-null, is the exact source substring the placeholder must
     * span; a placeholder is the value the caret is authoring, so the occurrence looked for is the
     * one nearest before the caret. Pass null to assert the caret contributes no placeholder.
     */
    private fun assertPlaceholderAtCaret(
        documentWithCaret: String,
        expectedPlaceholderText: String?
    ) {
        val caretMarker = "<caret>"
        val caretIndex = documentWithCaret.indexOf(caretMarker)
        require(caretIndex >= 0) { "Document must contain $caretMarker marker" }

        // Calculate line and column
        val beforeCaret = documentWithCaret.take(caretIndex)
        val line = beforeCaret.count { it == '\n' }
        val column = caretIndex - (beforeCaret.lastIndexOf('\n') + 1)

        // Remove caret marker from document
        val document = documentWithCaret.replace(caretMarker, "")

        val caretPath: CaretPath? = KsonValuePathBuilder(parse(document), Coordinates(line, column))
            .buildCaretPath(includePropertyKeys = false)
        val placeholder = caretPath?.placeholderLocation

        val expected = expectedPlaceholderText?.let { text ->
            val start = document.lastIndexOf(text, caretIndex)
            require(start >= 0) { "Expected placeholder text not found before the caret: \"$text\"" }
            locationOf(document, start, start + text.length)
        }

        assertEquals(expected, placeholder, "Placeholder span does not match expected value")
    }

    /** Builds the [Location] covering the half-open offset range [[startOffset], [endOffset]) in [document]. */
    private fun locationOf(document: String, startOffset: Int, endOffset: Int): Location {
        fun coordinatesAt(offset: Int): Coordinates {
            val prefix = document.take(offset)
            return Coordinates(prefix.count { it == '\n' }, offset - (prefix.lastIndexOf('\n') + 1))
        }
        return Location(coordinatesAt(startOffset), coordinatesAt(endOffset), startOffset, endOffset)
    }

    @Test
    fun testBuildCaretPath_placeholder_scalarCaretInside() {
        // The caret sits inside a scalar value, so that scalar's own span is the placeholder.
        assertPlaceholderAtCaret(
            """
            name: Jo<caret>hn
            age: 30
            """.trimIndent(),
            expectedPlaceholderText = "John"
        )
    }

    @Test
    fun testBuildCaretPath_placeholder_quotedScalarExcludesQuotes() {
        // For a quoted string the placeholder spans the content, not the surrounding quotes.
        assertPlaceholderAtCaret(
            """
            name: "Jo<caret>hn"
            """.trimIndent(),
            expectedPlaceholderText = "John"
        )
    }

    @Test
    fun testBuildCaretPath_placeholder_scalarCaretAtCloser() {
        // A caret at the `}` that ends a scalar, not past it, is still authoring that scalar.
        assertPlaceholderAtCaret(
            "{status: act<caret>}",
            expectedPlaceholderText = "act"
        )
    }

    @Test
    fun testBuildCaretPath_placeholder_freshDashListItem() {
        assertPlaceholderAtCaret(
            """
            items:
              - <caret>
            """.trimIndent(),
            expectedPlaceholderText = "- "
        )
    }

    @Test
    fun testBuildCaretPath_placeholder_freshDashListItemAfterCommittedItem() {
        assertPlaceholderAtCaret(
            """
            items:
              - one
              - <caret>
            """.trimIndent(),
            expectedPlaceholderText = "- "
        )
    }

    @Test
    fun testBuildCaretPath_placeholder_insideListLiteralIsNull() {
        // A list literal is a committed structural choice whose own type must still narrow, so it
        // contributes no placeholder.
        assertPlaceholderAtCaret(
            """
            value: [<caret>]
            """.trimIndent(),
            expectedPlaceholderText = null
        )
    }

    @Test
    fun testBuildCaretPath_placeholder_onListLiteralIsNull() {
        // Same when the caret is on the list literal's opening bracket rather than inside it.
        assertPlaceholderAtCaret(
            """
            value: <caret>[]
            """.trimIndent(),
            expectedPlaceholderText = null
        )
    }

    @Test
    fun testBuildCaretPath_placeholder_propertyNameLineIsNull() {
        // A fresh property-name line follows a committed sibling's last token (not a dash), so there
        // is no placeholder and the committed sibling still narrows.
        assertPlaceholderAtCaret(
            """
            name: John
            <caret>
            """.trimIndent(),
            expectedPlaceholderText = null
        )
    }

    /** The [NewKeySite] at the <caret> position in [documentWithCaret]. */
    private fun newKeySiteAtCaret(documentWithCaret: String): NewKeySite? {
        val caretIndex = documentWithCaret.indexOf("<caret>")
        require(caretIndex >= 0) { "Document must contain <caret> marker" }
        val beforeCaret = documentWithCaret.take(caretIndex)
        val caret = Coordinates(beforeCaret.count { it == '\n' }, caretIndex - (beforeCaret.lastIndexOf('\n') + 1))
        return KsonValuePathBuilder(parse(documentWithCaret.replace("<caret>", "")), caret).newKeySite()
    }

    @Test
    fun testNewKeySite_replacesTheKeyTypedSoFar() {
        assertEquals(
            NewKeySite(TreePointer(JsonPointer.ROOT), Range(1, 0, 1, 2)),
            newKeySiteAtCaret("tags: []\nna<caret>")
        )
    }

    @Test
    fun testNewKeySite_caretInsideWhitespace() {
        // The caret falls inside the whitespace from `dark` to `size`, at no token's edge
        assertEquals(
            NewKeySite(TreePointer(JsonPointer.fromTokens(listOf("settings"))), Range(2, 2, 2, 2)),
            newKeySiteAtCaret("settings:\n  theme: dark\n  <caret>\n  size: 3")
        )
    }

    @Test
    fun testNewKeySite_emptyDashItemBeforeAClosingBrace() {
        // The brace closes the object rather than being the dash's value, so the key goes into the dash's item
        assertEquals(
            NewKeySite(TreePointer(JsonPointer.fromTokens(listOf("items", "0"))), Range(2, 6, 2, 6)),
            newKeySiteAtCaret("{\n  items:\n    - <caret>\n}")
        )
    }

    @Test
    fun testNewKeySite_nullWhereTheKeyWouldJoinAnotherObject() {
        // Completions here are for the list, but a key typed here would end it and join the root object
        assertNull(newKeySiteAtCaret("tags:\n  - red\n<caret>"))
    }
}
