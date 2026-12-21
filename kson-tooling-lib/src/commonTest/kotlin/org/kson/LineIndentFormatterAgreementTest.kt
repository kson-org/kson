package org.kson

import org.kson.tooling.KsonTooling
import org.kson.tooling.indentForLine
import org.kson.tools.FormattingStyle
import org.kson.tools.IndentType
import org.kson.tools.KsonFormatterConfig
import org.kson.tools.format
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Check that [indentForLine] agrees with [format] on each document
 */
class LineIndentFormatterAgreementTest {
    private fun assertAgreement(source: String) {
        for (indentType in setOf(IndentType.Space(2), IndentType.Tab())) {
            for (formattingStyle in setOf(FormattingStyle.PLAIN, FormattingStyle.DELIMITED)) {
                val formatted = format(source, KsonFormatterConfig(indentType, formattingStyle))
                val document = KsonTooling.parse(formatted)
                val reindented = formatted.split("\n").mapIndexed { line, text ->
                    val indent = indentForLine(document, line, indentType)
                    if (indent != null && text.isNotBlank()) indent + text.trimStart() else text
                }.joinToString("\n")
                assertEquals(
                    renderWhitespace(formatted),
                    renderWhitespace(reindented),
                    "$formattingStyle, ${indentType::class.simpleName}"
                )
            }
        }
    }

    private fun renderWhitespace(text: String) = text.replace(" ", "·").replace("\t", "→")

    @Test
    fun testNestedObjectsAndLists() {
        assertAgreement("""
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
        """.trimIndent())
    }

    @Test
    fun testListOfObjects() {
        assertAgreement("""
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
        """.trimIndent())
    }

    @Test
    fun testListsInsideLists() {
        assertAgreement("""
            - - a: 1
                b: 2

              - c: 3
              =
            - d: 4
        """.trimIndent())
    }

    @Test
    fun testComments() {
        assertAgreement("""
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
            items:
              # first item
              - name: a
                # about size
                size: 1

              # second item
              - name: b
                .
            # about f
            f: 3
        """.trimIndent())
    }

    @Test
    fun testEmbedBlock() {
        assertAgreement("""
            script: %bash
              # say hi
              echo hi
              %%
            after: 1
        """.trimIndent())
    }
}
