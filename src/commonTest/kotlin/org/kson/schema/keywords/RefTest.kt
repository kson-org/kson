package org.kson.schema.keywords

import org.kson.KsonCore
import org.kson.parser.Coordinates
import org.kson.parser.Location
import org.kson.parser.LoggedMessage
import org.kson.parser.messages.MessageType
import org.kson.schema.JsonObjectSchema
import org.kson.schema.JsonSchema
import org.kson.schema.JsonSchemaTest
import org.kson.schema.SchemaDocument
import org.kson.schema.SchemaDocumentIndex
import org.kson.schema.propertySchema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class RefTest : JsonSchemaTest {
    private fun rootOf(schema: String): JsonObjectSchema = assertIs(
        SchemaDocumentIndex(SchemaDocument(assertNotNull(KsonCore.parseToAst(schema).ksonValue))).rootSchema
    )

    private fun JsonObjectSchema.definition(name: String): JsonSchema =
        assertNotNull(keyword<Defs>()?.byName ?: keyword<Definitions>()?.byName).getValue(name)

    private fun JsonObjectSchema.refOfProperty(name: String): Ref =
        assertNotNull(assertIs<JsonObjectSchema>(propertySchema(name)).ref)

    private val propertyRefToARefThatNamesNothing = $$"""
        properties: { p: { '$ref': '#/definitions/a' } }
        definitions:
          a: { '$ref': '#/nope' }
    """.trimIndent()

    @Test
    fun aChainEndsAtTheFirstSchemaWithoutARef() {
        val root = rootOf(
            $$"""
                properties: { p: { '$ref': '#/definitions/a' } }
                definitions: { a: { '$ref': '#/definitions/b' }, b: { type: string } }
            """.trimIndent()
        )
        assertSame(root.definition("b"), root.refOfProperty("p").resolvedSchema())
    }

    @Test
    fun aChainPassesOnlyThroughSchemasThatJustReference() {
        val root = rootOf(
            $$"""
                '$schema': 'https://json-schema.org/draft/2020-12/schema'
                properties:
                  titled: { '$ref': '#/$defs/titled' }
                  positive: { '$ref': '#/$defs/positive' }
                  negated: { '$ref': '#/$defs/negated' }
                  .
                '$defs':
                  number: { type: number }
                  titled: { '$ref': '#/$defs/number', title: titled }
                  positive: { '$ref': '#/$defs/titled', exclusiveMinimum: 0 }
                  negated: { '$ref': '#/$defs/titled', not: { type: number } }
            """.trimIndent()
        )

        assertSame(root.definition("number"), root.refOfProperty("titled").resolvedSchema())
        assertSame(root.definition("positive"), root.refOfProperty("positive").resolvedSchema())
        assertSame(root.definition("negated"), root.refOfProperty("negated").resolvedSchema())
    }

    @Test
    fun aChainThatLeadsBackIntoItselfHasNoEnd() {
        val root = rootOf(
            $$"""
                properties: { p: { '$ref': '#/definitions/a' } }
                definitions: { a: { '$ref': '#/definitions/b' }, b: { '$ref': '#/definitions/a' } }
            """.trimIndent()
        )
        assertNull(root.refOfProperty("p").resolvedSchema())
    }

    @Test
    fun aChainWhoseRefNamesNothingHasNoEnd() {
        assertNull(rootOf(propertyRefToARefThatNamesNothing).refOfProperty("p").resolvedSchema())
    }

    @Test
    fun validatingByAChainWhoseRefNamesNothingReportsThatRef() {
        val messages = validateAgainstSchemaWithErrors(
            "p: 1",
            propertyRefToARefThatNamesNothing,
            listOf(MessageType.SCHEMA_REF_RESOLUTION_FAILED)
        )
        assertEquals(
            listOf(
                LoggedMessage(
                    Location(Coordinates(2, 16), Coordinates(2, 22), 78, 84),
                    MessageType.SCHEMA_REF_RESOLUTION_FAILED.create("#/nope")
                )
            ),
            messages
        )
    }

    @Test
    fun validatingByAChainThatEndsAtWhatIsNoSchemaReportsWhatIsWrongThere() {
        val schema = $$"""
            properties: { p: { '$ref': '#/definitions/a' } }
            definitions: { a: { '$ref': '#/definitions/b' }, b: 42 }
        """.trimIndent()
        val messages = validateAgainstSchemaWithErrors("p: 1", schema, listOf(MessageType.SCHEMA_OBJECT_OR_BOOLEAN))
        assertEquals(
            listOf(
                LoggedMessage(
                    Location(Coordinates(1, 52), Coordinates(1, 54), 101, 103),
                    MessageType.SCHEMA_OBJECT_OR_BOOLEAN.create()
                )
            ),
            messages
        )
    }
}
