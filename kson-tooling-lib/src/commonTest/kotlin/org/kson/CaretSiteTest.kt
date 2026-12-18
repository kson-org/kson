package org.kson

import org.kson.parser.Coordinates
import org.kson.parser.Location
import org.kson.tooling.KsonTooling.parse
import org.kson.tooling.navigation.CaretSite
import org.kson.value.navigation.json_pointer.JsonPointer
import kotlin.test.*

/**
 * Tests for [CaretSite]
 */
class CaretSiteTest {

    /**
     * The [CaretSite] at the <caret> marker in [documentWithCaret], with the marker removed from the document
     */
    private fun caretSiteAt(documentWithCaret: String): CaretSite? {
        val caretMarker = "<caret>"
        val caretIndex = documentWithCaret.indexOf(caretMarker)
        require(caretIndex >= 0) { "Document must contain $caretMarker marker" }

        val beforeCaret = documentWithCaret.take(caretIndex)
        val line = beforeCaret.count { it == '\n' }
        val column = caretIndex - (beforeCaret.lastIndexOf('\n') + 1)
        val document = documentWithCaret.replace(caretMarker, "")

        return CaretSite.at(parse(document), Coordinates(line, column))
    }

    /**
     * Asserts that [CaretSite.on] is [expectedPath] at the <caret> marker in [documentWithCaret]
     */
    private fun assertOnAtCaret(documentWithCaret: String, expectedPath: JsonPointer?) {
        assertEquals(expectedPath, caretSiteAt(documentWithCaret)?.on?.pointer, "Path does not match expected value")
    }

    /**
     * Asserts that [CaretSite.Editing.pointer] is [expectedPath] at the <caret> marker in [documentWithCaret]
     */
    private fun assertEditingAtCaret(documentWithCaret: String, expectedPath: JsonPointer?) {
        assertEquals(expectedPath, caretSiteAt(documentWithCaret)?.editing?.pointer?.pointer, "Path does not match expected value")
    }

    @Test
    fun testOn_simpleProperty() {
        assertOnAtCaret(
            """
            name: <caret>John
            age: 30
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("name"))
        )
    }

    @Test
    fun testOn_secondProperty() {
        assertOnAtCaret(
            """
            name: John
            age: <caret>30
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("age"))
        )
    }

    @Test
    fun testOn_nestedProperty() {
        assertOnAtCaret(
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
        assertOnAtCaret(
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
        assertOnAtCaret(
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
        assertOnAtCaret(
            "{\"outer\": {\"x\": },\n<caret>\n}",
            expectedPath = null
        )
    }

    @Test
    fun testOn_afterQuotedValueAndComma_forDefinition() {
        // whitespace past a comma is on no token, whatever the value before it
        assertOnAtCaret(
            "{\"outer\": {\"a\": \"x\",\n<caret>\n}}",
            expectedPath = null
        )
        assertOnAtCaret(
            "{\"outer\": {\"a\": 1,\n<caret>\n}}",
            expectedPath = null
        )
    }

    @Test
    fun testOn_rightAfterComma_forDefinition() {
        // a comma is neither a key nor a value, so a caret at the end of the comma is on no token
        assertOnAtCaret(
            "{\"outer\": {\"a\": 1,<caret>\n}}",
            expectedPath = null
        )
        assertOnAtCaret(
            "{\"outer\": {\"a\": \"x\",<caret>\n}}",
            expectedPath = null
        )
    }

    @Test
    fun testOn_betweenQuotedValueAndComma_forDefinition() {
        assertOnAtCaret(
            "{\"outer\": {\"a\": \"x\"<caret>,\n}}",
            expectedPath = JsonPointer.fromTokens(listOf("outer", "a"))
        )
        assertOnAtCaret(
            "outer:\n  a: 'x'<caret>,\n  b: 1",
            expectedPath = JsonPointer.fromTokens(listOf("outer", "a"))
        )
    }

    @Test
    fun testOn_betweenQuotedListItemAndComma() {
        assertOnAtCaret(
            "{\"tags\": [\"red\"<caret>, \"blue\"]}",
            expectedPath = JsonPointer.fromTokens(listOf("tags", "0"))
        )
    }

    @Test
    fun testOn_quotedValueBeforeCloser() {
        // the caret touching a close quote is on the value, whether a comma or a closer follows
        assertOnAtCaret("""{name: "John"<caret>, age: 1}""", JsonPointer.fromTokens(listOf("name")))
        assertOnAtCaret("""tags: ["red"<caret>, green]""", JsonPointer.fromTokens(listOf("tags", "0")))
        assertOnAtCaret("""{name: "John"<caret>}""", JsonPointer.fromTokens(listOf("name")))
        assertOnAtCaret("""tags: ["red"<caret>]""", JsonPointer.fromTokens(listOf("tags", "0")))
        assertOnAtCaret("""name: "John"<caret>.""", JsonPointer.fromTokens(listOf("name")))
    }

    @Test
    fun testOn_droppedKeyBeforeCloser() {
        // likewise for a key the parser dropped because it has no value
        assertOnAtCaret("{na<caret>}", JsonPointer.fromTokens(listOf("na")))
        assertOnAtCaret("{\"na\"<caret>}", JsonPointer.fromTokens(listOf("na")))
    }

    @Test
    fun testOn_betweenTwoClosers() {
        // a caret touching the inner closer is past it, as it is when a space or a comma follows
        assertOnAtCaret("{outer: {x: 1}<caret>}", expectedPath = null)
        assertOnAtCaret("grid: [[red]<caret>]", expectedPath = null)
    }

    @Test
    fun testOn_betweenCloserAndComma_forDefinition() {
        // a caret touching the `}` is past it, as whitespace past the `}` is, so on no token
        assertOnAtCaret(
            "{\"outer\": {\"x\": 1}<caret>, \"b\": 2}",
            expectedPath = null
        )
        assertOnAtCaret(
            "{\"outer\": {\"x\": 1} <caret>, \"b\": 2}",
            expectedPath = null
        )
    }

    @Test
    fun testOn_beforeSpacedComma_forDefinition() {
        // whitespace before a comma is on no token, as whitespace past one is
        assertOnAtCaret(
            "{\"outer\": {\"a\": 1 <caret>,\n}}",
            expectedPath = null
        )
        assertOnAtCaret(
            "{\"outer\": {\"a\": \"x\" <caret>,\n}}",
            expectedPath = null
        )
    }

    @Test
    fun testOn_betweenValueAndCloser_forDefinition() {
        assertOnAtCaret(
            "{status: act<caret>}",
            expectedPath = JsonPointer.fromTokens(listOf("status"))
        )
    }

    @Test
    fun testOn_betweenColonAndCloser() {
        // the caret touching the `}` right after a colon is in that empty value, at any depth
        assertOnAtCaret(
            "{a: <caret>}",
            expectedPath = JsonPointer.fromTokens(listOf("a"))
        )
        assertOnAtCaret(
            "{x: {a: <caret>}}",
            expectedPath = JsonPointer.fromTokens(listOf("x", "a"))
        )
    }

    @Test
    fun testOn_betweenColonAndQuotedValue() {
        // the caret just before a value's open quote is in that value
        assertOnAtCaret(
            "{\"a\": <caret>\"x\"}",
            expectedPath = JsonPointer.fromTokens(listOf("a"))
        )
    }

    @Test
    fun testOn_betweenColonAndUnreadableValue() {
        // the caret before a value the parser cannot read, here a list without dashes, is still on its property
        assertOnAtCaret(
            "{x: <caret><1>}",
            expectedPath = JsonPointer.fromTokens(listOf("x"))
        )
    }

    @Test
    fun testOn_definitionAfterDelimitedObject() {
        // whitespace past the `}` is on no token, so it resolves to neither the object nor `dark` inside it
        assertOnAtCaret(
            "settings: {theme: dark} <caret>",
            expectedPath = null
        )
    }

    @Test
    fun testOn_definitionAfterBracketList() {
        assertOnAtCaret(
            "a: [1, 2] <caret>",
            expectedPath = null
        )
    }

    @Test
    fun testOn_definitionOffAToken() {
        // a definition lookup describes the token at the caret, and a comment, the space after a colon or an empty
        // document holds none
        assertOnAtCaret("a: x # a <caret>note\nb: y", expectedPath = null)
        assertOnAtCaret("# a <caret>note\na: x", expectedPath = null)
        assertOnAtCaret("name: <caret>\nage: 30", expectedPath = null)
        assertOnAtCaret("<caret>", expectedPath = null)
    }

    @Test
    fun testOn_definitionAtKeyBeingTyped() {
        // only completion knows the caret is mid-keystroke: a definition lookup on content the
        // parser dropped resolves nothing rather than guessing from a token elsewhere
        assertOnAtCaret(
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
        assertOnAtCaret(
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
        assertOnAtCaret(
            """
            <caret>name: John
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("name"))
        )
    }

    @Test
    fun testOn_classic_simpleProperty() {
        assertOnAtCaret(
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
        assertOnAtCaret(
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
        assertOnAtCaret(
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
        assertOnAtCaret(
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
        assertOnAtCaret(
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
        assertOnAtCaret(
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
        assertOnAtCaret(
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
        assertOnAtCaret(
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
        assertOnAtCaret(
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
        assertOnAtCaret(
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
        assertOnAtCaret(
            """
            {
              "it<caret>\'s": "value"
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("it\\'s"))
        )
    }

    @Test
    fun testEditing_freshDashListItem() {
        // a dash with no value yet opens the list's next item, so the caret targets that index
        assertEditingAtCaret(
            """
            tags:
              - kotlin
              - <caret>
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("tags", "1"))
        )
    }

    @Test
    fun testEditing_keyBeingTypedInPlainObject() {
        // the colon-less key lands in trailing content, so the path comes from `John` instead
        assertEditingAtCaret(
            """
            person:
              name: John
              a<caret>
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("person"))
        )
    }

    @Test
    fun testEditing_keyBeingTypedAfterList() {
        // a key can only belong to an object, so the path walks back out of the list above it
        assertEditingAtCaret(
            """
            person:
              hobbies:
                - reading
              a<caret>
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("person"))
        )
    }

    @Test
    fun testEditing_keyBeingTypedAfterDelimitedObject() {
        // the `}` ends `inner`, so the key belongs to the object around it, even though the last
        // value in `inner` ends right where the `}` begins
        assertEditingAtCaret(
            """
            outer:
              inner: {x: y}
              a<caret>
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("outer"))
        )
    }

    @Test
    fun testEditing_afterDelimitedListItem() {
        // a closed item leaves the caret in the list, just as `- y` would
        assertEditingAtCaret(
            """
            items:
              - {x: y}
            <caret>
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("items"))
        )
    }

    @Test
    fun testEditing_afterBracketList() {
        // the `]` ends `a`, so the caret is back in the root object, even though `2` ends right
        // where the `]` begins
        assertEditingAtCaret(
            """
            a: [1, 2]
            <caret>
            """.trimIndent(),
            expectedPath = JsonPointer.ROOT
        )
    }

    @Test
    fun testEditing_afterDelimitedDashList() {
        // likewise the `>` ends `a`, even though `y` ends right where the `>` begins
        assertEditingAtCaret(
            """
            a: <- x - y>
            <caret>
            """.trimIndent(),
            expectedPath = JsonPointer.ROOT
        )
    }

    @Test
    fun testEditing_afterEndDashedList() {
        // likewise the end-dash ends `a`, even though `y` ends right where the `=` begins
        assertEditingAtCaret(
            """
            a:
              - x
              - y=
            <caret>
            """.trimIndent(),
            expectedPath = JsonPointer.ROOT
        )
    }

    @Test
    fun testEditing_afterIgnoredEndDot() {
        // an end-dot inside `{}` is ignored, so it ends nothing and the caret is still in `settings`
        assertEditingAtCaret(
            "settings: {theme: dark. <caret> }",
            expectedPath = JsonPointer.fromTokens(listOf("settings"))
        )
    }

    @Test
    fun testEditing_afterEmptyValueCloser() {
        // past the `}` of `{a: }` the caret is in the object around it, not in the empty value of `a`
        assertEditingAtCaret(
            "{x: {a: } <caret> }",
            expectedPath = JsonPointer.ROOT
        )
    }

    @Test
    fun testEditing_afterEmptyValueCloserAndComma_forCompletion() {
        // past the comma after the `}` of an object with an empty value, the caret is in the container around it
        assertEditingAtCaret(
            "{\"outer\": {\"x\": },\n<caret>\n}",
            expectedPath = JsonPointer.ROOT
        )
        assertEditingAtCaret(
            "{\"outer\": {\"x\": },<caret> \"b\": 2}",
            expectedPath = JsonPointer.ROOT
        )
        assertEditingAtCaret(
            "{\"list\": [{\"k\": },<caret> {}]}",
            expectedPath = JsonPointer.fromTokens(listOf("list"))
        )
    }

    @Test
    fun testEditing_afterQuotedValueAndComma_forCompletion() {
        // a quoted string's span ends before its close quote, so the comma starts outside it; the caret past the
        // comma is still in `outer`, as it is after an unquoted value
        assertEditingAtCaret(
            "{\"outer\": {\"a\": \"x\",\n<caret>\n}}",
            expectedPath = JsonPointer.fromTokens(listOf("outer"))
        )
        assertEditingAtCaret(
            "{\"outer\": {\"a\": 1,\n<caret>\n}}",
            expectedPath = JsonPointer.fromTokens(listOf("outer"))
        )
    }

    @Test
    fun testEditing_afterQuotedListItemAndComma() {
        // likewise the caret past `"red",` is still in the list, writing its next item
        assertEditingAtCaret(
            "{\"tags\": [\"red\",\n<caret>\n]}",
            expectedPath = JsonPointer.fromTokens(listOf("tags", "1"))
        )
    }

    @Test
    fun testEditing_newItemAtEndOfBracketList() {
        // between a `[ ]` list's brackets and past its last item, the caret is writing a new item
        assertEditingAtCaret("tags: [<caret>]", expectedPath = JsonPointer.fromTokens(listOf("tags", "0")))
        assertEditingAtCaret("tags: [ <caret> ]", expectedPath = JsonPointer.fromTokens(listOf("tags", "0")))
        assertEditingAtCaret("tags: [red, <caret>]", expectedPath = JsonPointer.fromTokens(listOf("tags", "1")))
        assertEditingAtCaret("tags: [red,<caret>]", expectedPath = JsonPointer.fromTokens(listOf("tags", "1")))
        assertEditingAtCaret("tags: [red <caret>]", expectedPath = JsonPointer.fromTokens(listOf("tags", "1")))
        assertEditingAtCaret("tags: [red <caret> ]", expectedPath = JsonPointer.fromTokens(listOf("tags", "1")))
        assertEditingAtCaret("tags: [\n  red\n  <caret>\n]", expectedPath = JsonPointer.fromTokens(listOf("tags", "1")))
        assertEditingAtCaret("tags: [{x: 1} <caret>]", expectedPath = JsonPointer.fromTokens(listOf("tags", "1")))
        assertEditingAtCaret("tags: [- red, <caret>]", expectedPath = JsonPointer.fromTokens(listOf("tags", "1")))
        assertEditingAtCaret("grid: [[red], [<caret>]]", expectedPath = JsonPointer.fromTokens(listOf("grid", "1", "0")))
        assertEditingAtCaret("[red, <caret>]", expectedPath = JsonPointer.fromTokens(listOf("1")))
    }

    @Test
    fun testEditing_newItemAtEndOfBracketList_leavesOnUnchanged() {
        // only the editing reading moves to the new item; the caret is on what it touches, or on nothing
        assertOnAtCaret("tags: [red, <caret>]", expectedPath = JsonPointer.fromTokens(listOf("tags")))
        assertOnAtCaret("tags: [red, <caret> ]", expectedPath = null)
    }

    @Test
    fun testEditing_emptyDashItemBeforeCloser() {
        // a dash inside brackets starts a list of its own, so the caret is writing that list's item, with or without
        // a space before the closer
        assertEditingAtCaret("tags: [- <caret>]", expectedPath = JsonPointer.fromTokens(listOf("tags", "0", "0")))
        assertEditingAtCaret("tags: [- <caret> ]", expectedPath = JsonPointer.fromTokens(listOf("tags", "0", "0")))
        assertEditingAtCaret("tags: [red, - <caret>]", expectedPath = JsonPointer.fromTokens(listOf("tags", "1", "0")))
        assertEditingAtCaret("tags: [- red\n - <caret>]", expectedPath = JsonPointer.fromTokens(listOf("tags", "0", "1")))
        assertEditingAtCaret("grid: <- - <caret>>", expectedPath = JsonPointer.fromTokens(listOf("grid", "0", "0")))
        assertEditingAtCaret("{a: {b: - <caret>}}", expectedPath = JsonPointer.fromTokens(listOf("a", "b", "0")))
        // an opener after the dash starts the item's own value, so the item isn't empty
        assertEditingAtCaret("tags: - <caret>[red]", expectedPath = JsonPointer.fromTokens(listOf("tags", "0")))
    }

    @Test
    fun testEditing_emptyDashItemBeforeCloser_leavesOnUnchanged() {
        // touching the closer, the caret is on the outer list; with a space between them, it's on nothing
        assertOnAtCaret("tags: [- <caret>]", expectedPath = JsonPointer.fromTokens(listOf("tags")))
        assertOnAtCaret("tags: [- <caret> ]", expectedPath = null)
    }

    @Test
    fun testEditing_notANewItemOfBracketList() {
        // outside the brackets, before an item, in a list without brackets, or after an object without braces
        // (where a key typed would join that object), the caret is still editing the list
        assertEditingAtCaret("tags: <caret>[red]", expectedPath = JsonPointer.fromTokens(listOf("tags")))
        assertEditingAtCaret("tags: <caret>[]", expectedPath = JsonPointer.fromTokens(listOf("tags")))
        assertEditingAtCaret("[red]<caret>", expectedPath = JsonPointer.ROOT)
        assertEditingAtCaret("[red] <caret>", expectedPath = JsonPointer.ROOT)
        assertEditingAtCaret("tags: [<caret> red]", expectedPath = JsonPointer.fromTokens(listOf("tags")))
        assertEditingAtCaret("tags: [red, <caret> blue]", expectedPath = JsonPointer.fromTokens(listOf("tags")))
        assertEditingAtCaret("tags: [red, <caret>, blue]", expectedPath = JsonPointer.fromTokens(listOf("tags")))
        assertEditingAtCaret("tags:\n  - <caret> red", expectedPath = JsonPointer.fromTokens(listOf("tags")))
        assertEditingAtCaret("tags:\n  -<caret> red", expectedPath = JsonPointer.fromTokens(listOf("tags")))
        assertEditingAtCaret("tags: <<caret>>", expectedPath = JsonPointer.fromTokens(listOf("tags")))
        assertEditingAtCaret("tags: < <caret> >", expectedPath = JsonPointer.fromTokens(listOf("tags")))
        assertEditingAtCaret("objs: [kind: x <caret>]", expectedPath = JsonPointer.fromTokens(listOf("objs")))
        assertEditingAtCaret("objs: [kind: x, <caret>]", expectedPath = JsonPointer.fromTokens(listOf("objs")))
    }

    @Test
    fun testEditing_rightAfterComma_forCompletion() {
        // the caret touching the comma's end is past the comma, in `outer`
        assertEditingAtCaret(
            "{\"outer\": {\"a\": 1,<caret>\n}}",
            expectedPath = JsonPointer.fromTokens(listOf("outer"))
        )
        assertEditingAtCaret(
            "{\"outer\": {\"a\": \"x\",<caret>\n}}",
            expectedPath = JsonPointer.fromTokens(listOf("outer"))
        )
    }

    @Test
    fun testEditing_beforeComma_forCompletion() {
        // the caret touching the value is still on it, as at `a: tr<caret>` without a comma
        assertEditingAtCaret(
            "{\"outer\": {\"a\": tr<caret>,\n}}",
            expectedPath = JsonPointer.fromTokens(listOf("outer", "a"))
        )
    }

    @Test
    fun testEditing_betweenQuotedValueAndComma_forCompletion() {
        // likewise the caret touching the close quote is on the value, as at `"a": "x"<caret>` without a comma
        assertEditingAtCaret(
            "{\"outer\": {\"a\": \"x\"<caret>,\n}}",
            expectedPath = JsonPointer.fromTokens(listOf("outer", "a"))
        )
    }

    @Test
    fun testEditing_betweenQuotedListItemAndComma() {
        assertEditingAtCaret(
            "{\"tags\": [\"red\"<caret>, \"blue\"]}",
            expectedPath = JsonPointer.fromTokens(listOf("tags", "0"))
        )
    }

    @Test
    fun testEditing_betweenCloserAndComma_forCompletion() {
        // a closer ends a value, so a caret at the end of the closer is past the value, in the object around the value
        assertEditingAtCaret(
            "{\"outer\": {\"x\": 1}<caret>, \"b\": 2}",
            expectedPath = JsonPointer.ROOT
        )
        assertEditingAtCaret(
            "{\"outer\": [1, 2]<caret>, \"b\": 2}",
            expectedPath = JsonPointer.ROOT
        )
    }

    @Test
    fun testEditing_touchingCloserWithoutComma() {
        assertEditingAtCaret(
            "{\"outer\": {\"x\": 1}<caret>\n}",
            expectedPath = JsonPointer.ROOT
        )
        assertEditingAtCaret(
            "a: [1, 2]<caret>\nb: 3",
            expectedPath = JsonPointer.ROOT
        )
        assertEditingAtCaret(
            "a: <- x - y><caret>\nb: 3",
            expectedPath = JsonPointer.ROOT
        )
    }

    @Test
    fun testEditing_betweenTwoClosers() {
        // past the inner closer, so in the container around it
        assertEditingAtCaret("{outer: {x: 1}<caret>}", expectedPath = JsonPointer.ROOT)
        assertEditingAtCaret("grid: [[red]<caret>]", expectedPath = JsonPointer.fromTokens(listOf("grid", "1")))
    }

    @Test
    fun testEditing_touchingEmptyValueCloser() {
        // touching the `}` of `{a: }` is past it, in the object around it, not in the empty value of `a`
        assertEditingAtCaret(
            "{x: {a: }<caret> }",
            expectedPath = JsonPointer.ROOT
        )
        assertEditingAtCaret(
            "{\"outer\": {\"x\": }<caret>, \"b\": 2}",
            expectedPath = JsonPointer.ROOT
        )
    }

    @Test
    fun testEditing_touchingEndDotOrEndDash() {
        assertEditingAtCaret(
            "a:\n  x: y.<caret>\nb: 3",
            expectedPath = JsonPointer.ROOT
        )
        assertEditingAtCaret(
            "a:\n  - x\n  - y=<caret>\nb: 3",
            expectedPath = JsonPointer.ROOT
        )
        // an end-dot inside `{}` ends nothing, so past it the caret is still in `settings`
        assertEditingAtCaret(
            "settings: {theme: dark.<caret> }",
            expectedPath = JsonPointer.fromTokens(listOf("settings"))
        )
    }

    @Test
    fun testEditing_afterValueSpacedFromItsComma() {
        assertEditingAtCaret(
            "{\"outer\": {\"a\": 1 ,\n<caret>\n}}",
            expectedPath = JsonPointer.fromTokens(listOf("outer"))
        )
    }

    @Test
    fun testEditing_afterCommaBetweenDashListsInBrackets_forCompletion() {
        // `[- 1, - 2]` is a bracket list of two dash lists.  Past the comma the caret is in the bracket list, not in
        // the first dash list
        assertEditingAtCaret(
            "{outer: [- 1,<caret> - 2]}",
            expectedPath = JsonPointer.fromTokens(listOf("outer"))
        )
    }

    @Test
    fun testEditing_afterCommaOutsideTree_forCompletion() {
        // a comma after an undelimited object is trailing content outside the tree, so the caret is resolved from the
        // token before the comma
        assertEditingAtCaret(
            "a:\n  b: 1,\n  <caret>",
            expectedPath = JsonPointer.fromTokens(listOf("a"))
        )
    }

    @Test
    fun testEditing_afterCommaBeforeFurtherComma_forCompletion() {
        // extra commas directly after the comma form an error element, so the error element is the node at the
        // comma's end
        assertEditingAtCaret(
            "{x: [1,<caret>,, 2]}",
            expectedPath = JsonPointer.fromTokens(listOf("x", "1"))
        )
    }

    @Test
    fun testEditing_betweenValueAndCloser_forCompletion() {
        // the caret is at the `}`, not past it, so it is still on `act`
        assertEditingAtCaret(
            "{status: act<caret>}",
            expectedPath = JsonPointer.fromTokens(listOf("status"))
        )
    }

    @Test
    fun testEditing_betweenColonAndCloser() {
        // the caret touching the `}` right after a colon is in that empty value, at any depth
        assertEditingAtCaret(
            "{a: <caret>}",
            expectedPath = JsonPointer.fromTokens(listOf("a"))
        )
        assertEditingAtCaret(
            "{x: {a: <caret>}}",
            expectedPath = JsonPointer.fromTokens(listOf("x", "a"))
        )
    }

    @Test
    fun testEditing_betweenColonAndQuotedValue() {
        // the caret just before a value's open quote is in that value
        assertEditingAtCaret(
            "{\"a\": <caret>\"x\"}",
            expectedPath = JsonPointer.fromTokens(listOf("a"))
        )
    }

    @Test
    fun testEditing_betweenColonAndUnreadableValue() {
        // the caret before a value the parser cannot read, here a list without dashes, is still on its property
        assertEditingAtCaret(
            "{x: <caret><1>}",
            expectedPath = JsonPointer.fromTokens(listOf("x"))
        )
    }

    @Test
    fun testEditing_betweenColonAndComma() {
        // a comma is not part of a value, so a caret before the comma is still right after the colon
        assertEditingAtCaret(
            "{a: <caret>,}",
            expectedPath = JsonPointer.fromTokens(listOf("a"))
        )
    }

    @Test
    fun testEditing_afterColon() {
        assertEditingAtCaret(
            """
            name: <caret>
            age: 30
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("name"))
        )
    }

    @Test
    fun testEditing_emptyDocument() {
        assertEditingAtCaret(
            "<caret>",
            expectedPath = JsonPointer.ROOT // Empty document returns root pointer for schema completions
        )
    }

    @Test
    fun testEditing_classic_afterColon() {
        assertEditingAtCaret(
            """
            {
              "name": <caret>,
              "age": 30
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("name"))
        )
    }

    @Test
    fun testEditing_classic_emptyDocument() {
        assertEditingAtCaret(
            "<caret>",
            expectedPath = JsonPointer.ROOT // Empty document returns root pointer for schema completions
        )
    }

    @Test
    fun testEditing_classic_fixInvalidDocumentWithoutKey() {
        assertEditingAtCaret(
            """
            {
              "key": <caret>
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("key"))
        )
    }

    @Test
    fun testEditing_classic_onPropertyKey_forCompletion() {
        // When cursor is on property key, for completion, path should drop last element (go to parent)
        assertEditingAtCaret(
            """
            {
              "user<caret>name": "johndoe"
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(emptyList()) // Drops "username", returns empty (parent of root)
        )
    }

    @Test
    fun testEditing_classic_repeatedPropertyName_afterColon() {
        // A property name repeated at two levels: after the inner colon, the caret is editing the
        // inner property, `/name/name`, not the outer one.
        assertEditingAtCaret(
            """
            {
              "name": {
                "name": <caret>
              }
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("name", "name"))
        )
    }

    @Test
    fun testEditing_classic_escapedPropertyKey_afterColon() {
        // Property key with escape sequences — the path should use the processed
        // (unescaped) key, matching what the AST walker produces.
        assertEditingAtCaret(
            """
            {
              "key\twith\ttabs": <caret>
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("key\twith\ttabs"))
        )
    }

    @Test
    fun testEditing_classic_quoteEscapedPropertyKey_afterColon() {
        // A key may only escape the quote that delimits it, so `\'` is processed in the single-quoted
        // key but kept as an invalid escape in the double-quoted one
        assertEditingAtCaret(
            """
            {
              'it\'s': {
                "it\'s": <caret>
              }
            }
            """.trimIndent(),
            expectedPath = JsonPointer.fromTokens(listOf("it's", "it\\'s"))
        )
    }

    /**
     * Asserts that [CaretSite.Editing.replacing] spans [expectedReplacingText] at the <caret> marker in
     * [documentWithCaret].
     *
     * [expectedReplacingText], when non-null, is the exact source substring the span must cover; the value being
     * replaced is the one the caret is typing, so the occurrence looked for is the one nearest before the caret.
     * Pass null to assert the caret replaces nothing.
     */
    private fun assertReplacingAtCaret(documentWithCaret: String, expectedReplacingText: String?) {
        val caretIndex = documentWithCaret.indexOf("<caret>")
        val document = documentWithCaret.replace("<caret>", "")
        val expected = expectedReplacingText?.let { text ->
            val start = document.lastIndexOf(text, caretIndex)
            require(start >= 0) { "Expected replaced text not found before the caret: \"$text\"" }
            locationOf(document, start, start + text.length)
        }

        assertEquals(expected, caretSiteAt(documentWithCaret)?.editing?.replacing, "Replaced span does not match expected value")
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
    fun testReplacing_scalarCaretInside() {
        // The caret is inside a value, so an edit replaces that value's text.
        assertReplacingAtCaret(
            """
            name: Jo<caret>hn
            age: 30
            """.trimIndent(),
            expectedReplacingText = "John"
        )
    }

    @Test
    fun testReplacing_quotedScalarExcludesQuotes() {
        // For a quoted string, an edit replaces the text between the quotes, not the quotes.
        assertReplacingAtCaret(
            """
            name: "Jo<caret>hn"
            """.trimIndent(),
            expectedReplacingText = "John"
        )
    }

    @Test
    fun testReplacing_scalarCaretAtCloser() {
        // A caret at the `}` right after a value, not past it, is still writing that value.
        assertReplacingAtCaret(
            "{status: act<caret>}",
            expectedReplacingText = "act"
        )
    }

    @Test
    fun testReplacing_freshDashListItem() {
        assertReplacingAtCaret(
            """
            items:
              - <caret>
            """.trimIndent(),
            expectedReplacingText = "- "
        )
    }

    @Test
    fun testReplacing_freshDashListItemAfterCommittedItem() {
        assertReplacingAtCaret(
            """
            items:
              - one
              - <caret>
            """.trimIndent(),
            expectedReplacingText = "- "
        )
    }

    @Test
    fun testReplacing_insideListLiteralIsNull() {
        // Inside a list, an edit adds an item and replaces nothing.
        assertReplacingAtCaret(
            """
            value: [<caret>]
            """.trimIndent(),
            expectedReplacingText = null
        )
    }

    @Test
    fun testReplacing_onListLiteralIsNull() {
        // Same when the caret is at the list's opening bracket rather than inside it.
        assertReplacingAtCaret(
            """
            value: <caret>[]
            """.trimIndent(),
            expectedReplacingText = null
        )
    }

    @Test
    fun testReplacing_key() {
        // The caret is at a key, so an edit replaces the key's text, as it does at a value.
        assertReplacingAtCaret("na<caret>me: John", expectedReplacingText = "name")
        assertReplacingAtCaret("name<caret>: John", expectedReplacingText = "name")
    }

    @Test
    fun testReplacing_quotedKeyExcludesQuotes() {
        assertReplacingAtCaret("'na<caret>me': John", expectedReplacingText = "name")
        assertReplacingAtCaret("'name'<caret>: John", expectedReplacingText = "name")
    }

    @Test
    fun testReplacing_droppedKey() {
        // The parser drops a key with no value, but an edit still replaces its text.
        assertReplacingAtCaret("{ na<caret>me }", expectedReplacingText = "name")
    }

    @Test
    fun testReplacing_propertyNameLineIsNull() {
        // On a new line after a property, an edit adds a key and replaces nothing.
        assertReplacingAtCaret(
            """
            name: John
            <caret>
            """.trimIndent(),
            expectedReplacingText = null
        )
    }

    /**
     * Asserts that the [CaretSite] at the <caret> marker in [documentWithCaret] is a [T]
     */
    private inline fun <reified T : CaretSite> assertCaseAtCaret(documentWithCaret: String) {
        assertIs<T>(caretSiteAt(documentWithCaret), documentWithCaret)
    }

    @Test
    fun testCase_valueStart() {
        assertCaseAtCaret<CaretSite.InGap>("name:<caret> John")
        assertCaseAtCaret<CaretSite.OnValue>("name: <caret>John")
    }

    @Test
    fun testCase_valueEnd() {
        assertCaseAtCaret<CaretSite.OnValue>("name: John<caret>")
        assertCaseAtCaret<CaretSite.InGap>("name: John <caret>")
    }

    @Test
    fun testCase_quotedValueStart() {
        // The open quote is not on the value yet: its node is the object, so the colon rule wins
        assertCaseAtCaret<CaretSite.InGap>("name: <caret>\"John\"")
        assertCaseAtCaret<CaretSite.OnValue>("name: \"<caret>John\"")
    }

    @Test
    fun testCase_quotedValueEnd() {
        assertCaseAtCaret<CaretSite.OnValue>("name: \"John\"<caret>")
        assertCaseAtCaret<CaretSite.InGap>("name: \"John\" <caret>")
    }

    @Test
    fun testCase_valueBeforeCloser() {
        assertCaseAtCaret<CaretSite.OnValue>("tags: [red<caret>]")
        assertCaseAtCaret<CaretSite.OnValue>("tags: [\"red\"<caret>]")
        assertCaseAtCaret<CaretSite.InGap>("tags: [red]<caret>")
    }

    @Test
    fun testCase_valueAfterOpener() {
        assertCaseAtCaret<CaretSite.InGap>("tags: <caret>[red]")
        assertCaseAtCaret<CaretSite.OnValue>("tags: [<caret>red]")
    }

    @Test
    fun testCase_valueBeforeEndDot() {
        assertCaseAtCaret<CaretSite.OnValue>("a: x<caret>.")
        assertCaseAtCaret<CaretSite.InGap>("a: x.<caret>")
    }

    @Test
    fun testCase_valueBeforeEndDash() {
        assertCaseAtCaret<CaretSite.OnValue>(
            """
            a:
              - x<caret>
              =
            b: 1
            """.trimIndent()
        )
        assertCaseAtCaret<CaretSite.InGap>(
            """
            a:
              - x
              =<caret>
            b: 1
            """.trimIndent()
        )
    }

    @Test
    fun testCase_embed() {
        // An embed's delimiters are part of the value
        assertCaseAtCaret<CaretSite.InGap>("a:<caret> %%\nx\n%%")
        assertCaseAtCaret<CaretSite.OnValue>("a: <caret>%%\nx\n%%")
        assertCaseAtCaret<CaretSite.OnValue>("a: %%\nx\n%%<caret>")
        assertCaseAtCaret<CaretSite.InGap>("a: %%\nx\n%% <caret>")
    }

    @Test
    fun testCase_dashListItem() {
        assertCaseAtCaret<CaretSite.InGap>(
            """
            items:
              -<caret> one
            """.trimIndent()
        )
        assertCaseAtCaret<CaretSite.OnValue>(
            """
            items:
              - <caret>one
            """.trimIndent()
        )
    }

    @Test
    fun testCase_emptyDashListItem() {
        // At the end of the document, a caret at the dash is on the empty item; with an item after it, it's on the
        // list.  Settled with the list-items change.
        assertCaseAtCaret<CaretSite.OnValue>(
            """
            items:
              - one
              -<caret>
            """.trimIndent()
        )
        assertCaseAtCaret<CaretSite.InGap>(
            """
            items:
              - one
              -<caret>
              - two
            """.trimIndent()
        )
        assertCaseAtCaret<CaretSite.InGap>(
            """
            items:
              - one
              - <caret>
            """.trimIndent()
        )
    }

    @Test
    fun testCase_beforeFirstToken() {
        assertCaseAtCaret<CaretSite.InGap>("<caret>  a: 1")
        assertCaseAtCaret<CaretSite.OnKey>("  <caret>a: 1")
    }

    @Test
    fun testCase_keyStart() {
        assertCaseAtCaret<CaretSite.InGap>("{<caret> name: x}")
        assertCaseAtCaret<CaretSite.OnKey>("{ <caret>name: x}")
    }

    @Test
    fun testCase_keyEnd() {
        assertCaseAtCaret<CaretSite.OnKey>("name<caret>: x")
        assertCaseAtCaret<CaretSite.InGap>("name:<caret> x")
        assertCaseAtCaret<CaretSite.InGap>("name <caret>: x")
    }

    @Test
    fun testCase_quotedKey() {
        assertCaseAtCaret<CaretSite.OnKey>("<caret>\"name\": x")
        assertCaseAtCaret<CaretSite.OnKey>("\"name<caret>\": x")
        assertCaseAtCaret<CaretSite.OnKey>("\"name\"<caret>: x")
        assertCaseAtCaret<CaretSite.InGap>("\"name\":<caret> x")
    }

    @Test
    fun testCase_droppedKey() {
        // The parser drops a key with no value, but the caret is still at a key
        assertCaseAtCaret<CaretSite.OnKey>("{ name<caret> }")
        assertCaseAtCaret<CaretSite.OnKey>("{ name<caret>}")
        assertCaseAtCaret<CaretSite.OnKey>("{na<caret>me: }")
        assertCaseAtCaret<CaretSite.InGap>("{ name <caret>}")
    }

    @Test
    fun testCase_valueThenKey() {
        assertCaseAtCaret<CaretSite.OnValue>("{a: x<caret>,b: y}")
        assertCaseAtCaret<CaretSite.OnKey>("{a: x,<caret>b: y}")
    }

    @Test
    fun testCase_outsideTree() {
        assertCaseAtCaret<CaretSite.OnValue>("a: 1<caret>\nco")
        assertCaseAtCaret<CaretSite.InGap>("a: 1\nco<caret>")
    }

    @Test
    fun testCase_blankDocumentAndComment() {
        assertCaseAtCaret<CaretSite.InGap>("<caret>")
        assertCaseAtCaret<CaretSite.InGap>("a: x # com<caret>ment")
    }
}
