package org.kson

import org.kson.parser.Coordinates
import org.kson.tooling.KsonTooling.parse
import org.kson.tooling.NewKeySite
import org.kson.tooling.Range
import org.kson.tooling.navigation.KsonValuePathBuilder
import org.kson.value.navigation.json_pointer.JsonPointer
import org.kson.walker.TreePointer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Tests for [NewKeySite]
 */
class NewKeySiteTest {
    /** The [NewKeySite] at the <caret> position in [documentWithCaret]. */
    private fun newKeySiteAtCaret(documentWithCaret: String): NewKeySite? {
        val caretIndex = documentWithCaret.indexOf("<caret>")
        require(caretIndex >= 0) { "Document must contain <caret> marker" }
        val beforeCaret = documentWithCaret.take(caretIndex)
        val caret = Coordinates(beforeCaret.count { it == '\n' }, caretIndex - (beforeCaret.lastIndexOf('\n') + 1))
        val document = parse(documentWithCaret.replace("<caret>", ""))
        val objectPointer = KsonValuePathBuilder(document, caret).buildCaretPath(includePropertyKeys = false)!!.pointer
        return NewKeySite.at(document, caret, objectPointer)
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
