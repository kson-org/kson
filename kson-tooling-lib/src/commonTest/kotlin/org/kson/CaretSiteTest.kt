package org.kson

import org.kson.parser.Coordinates
import org.kson.tooling.KsonTooling.parse
import org.kson.tooling.navigation.CaretSite
import org.kson.value.navigation.json_pointer.JsonPointer
import kotlin.test.*

/**
 * Tests for [CaretSite.on]
 */
class CaretSiteTest {

    /**
     * Asserts that [CaretSite.on] gives [expectedPath] at the <caret> marker in [documentWithCaret]
     */
    private fun assertPathAtCaret(documentWithCaret: String, expectedPath: JsonPointer?) {
        val caretMarker = "<caret>"
        val caretIndex = documentWithCaret.indexOf(caretMarker)
        require(caretIndex >= 0) { "Document must contain $caretMarker marker" }

        val beforeCaret = documentWithCaret.take(caretIndex)
        val line = beforeCaret.count { it == '\n' }
        val column = caretIndex - (beforeCaret.lastIndexOf('\n') + 1)
        val document = documentWithCaret.replace(caretMarker, "")

        val actualPath = CaretSite.on(parse(document), Coordinates(line, column))

        assertEquals(expectedPath, actualPath?.pointer, "Path does not match expected value")
    }

    @Test
    fun testOn_simpleProperty() {
        assertPathAtCaret(
            """
            name: <caret>John
            age: 30
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("name"))
        )
    }

    @Test
    fun testOn_secondProperty() {
        assertPathAtCaret(
            """
            name: John
            age: <caret>30
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("age"))
        )
    }

    @Test
    fun testOn_nestedProperty() {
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
    fun testOn_deeplyNestedProperty() {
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
    fun testOn_arrayItem() {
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
    fun testOn_afterEmptyValueCloserAndComma_forDefinition() {
        // a definition lookup describes the token at the caret, and whitespace past a comma is on none
        assertPathAtCaret(
            "{\"outer\": {\"x\": },\n<caret>\n}",
            expectedPath = null
        )
    }

    @Test
    fun testOn_afterQuotedValueAndComma_forDefinition() {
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
    fun testOn_rightAfterComma_forDefinition() {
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
    fun testOn_betweenQuotedValueAndComma_forDefinition() {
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
    fun testOn_betweenQuotedListItemAndComma() {
        assertPathAtCaret(
            "{\"tags\": [\"red\"<caret>, \"blue\"]}",
            expectedPath = JsonPointer.fromTokens(listOf("tags", "0"))
        )
    }

    @Test
    fun testOn_betweenCloserAndComma_forDefinition() {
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
    fun testOn_beforeSpacedComma_forDefinition() {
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
    fun testOn_betweenValueAndCloser_forDefinition() {
        assertPathAtCaret(
            "{status: act<caret>}",
            expectedPath = JsonPointer.fromTokens(listOf("status"))
        )
    }

    @Test
    fun testOn_betweenColonAndCloser() {
        // the caret touching the `}` right after a colon is in that empty value, at any depth
        assertPathAtCaret(
            "{a: <caret>}",
            expectedPath = JsonPointer.fromTokens(listOf("a"))
        )
        assertPathAtCaret(
            "{x: {a: <caret>}}",
            expectedPath = JsonPointer.fromTokens(listOf("x", "a"))
        )
    }

    @Test
    fun testOn_betweenColonAndQuotedValue() {
        // the caret just before a value's open quote is in that value
        assertPathAtCaret(
            "{\"a\": <caret>\"x\"}",
            expectedPath = JsonPointer.fromTokens(listOf("a"))
        )
    }

    @Test
    fun testOn_betweenColonAndUnreadableValue() {
        // the caret before a value the parser cannot read, here a list without dashes, is still on its property
        assertPathAtCaret(
            "{x: <caret><1>}",
            expectedPath = JsonPointer.fromTokens(listOf("x"))
        )
    }

    @Test
    fun testOn_definitionAfterDelimitedObject() {
        // whitespace past the `}` is on no token, so it resolves to neither the object nor `dark` inside it
        assertPathAtCaret(
            "settings: {theme: dark} <caret>",
            expectedPath = null
        )
    }

    @Test
    fun testOn_definitionAfterBracketList() {
        assertPathAtCaret(
            "a: [1, 2] <caret>",
            expectedPath = null
        )
    }

    @Test
    fun testOn_definitionOffAToken() {
        // a definition lookup describes the token at the caret, and a comment, the space after a colon or an empty
        // document holds none
        assertPathAtCaret("a: x # a <caret>note\nb: y", expectedPath = null)
        assertPathAtCaret("# a <caret>note\na: x", expectedPath = null)
        assertPathAtCaret("name: <caret>\nage: 30", expectedPath = null)
        assertPathAtCaret("<caret>", expectedPath = null)
    }

    @Test
    fun testOn_definitionAtKeyBeingTyped() {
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
    fun testOn_nestedArrayItem() {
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
    fun testOn_rootLevel() {
        // When caret is at the start of a line with a property, it returns that property's path
        assertPathAtCaret(
            """
            <caret>name: John
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("name"))
        )
    }

    @Test
    fun testOn_classic_simpleProperty() {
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
    fun testOn_classic_secondProperty() {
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
    fun testOn_classic_nestedProperty() {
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
    fun testOn_classic_deeplyNestedProperty() {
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
    fun testOn_classic_arrayItem() {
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
    fun testOn_classic_nestedArrayItem() {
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
    fun testOn_classic_rootLevel() {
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
    fun testOn_classic_multiLevelNesting() {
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
    fun testOn_classic_onPropertyKey_forDefinition() {
        // When cursor is on property key, for definition, path should keep the property
        assertPathAtCaret(
            """
            {
              "user<caret>name": "johndoe"
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("username")) // Keeps "username" for definition lookup
        )
    }

    @Test
    fun testOn_classic_escapedPropertyKey_onKey() {
        // Cursor on a quoted key with escapes — definition lookup should use processed name
        assertPathAtCaret(
            """
            {
              "key<caret>\twith\ttabs": "value"
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("key\twith\ttabs"))
        )
    }

    @Test
    fun testOn_classic_quoteEscapedPropertyKey_onKey() {
        // Cursor on a double-quoted key with an invalid `\'` escape does not process the invalid escape
        assertPathAtCaret(
            """
            {
              "it<caret>\'s": "value"
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("it\\'s"))
        )
    }
}
