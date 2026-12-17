package org.kson.schema.validators

import org.kson.KsonCore
import org.kson.parser.Coordinates
import org.kson.parser.Location
import org.kson.parser.LoggedMessage
import org.kson.parser.messages.MessageType
import org.kson.schema.JsonObjectSchema
import org.kson.schema.JsonSchemaTest
import org.kson.schema.SchemaDocument
import org.kson.schema.SchemaDocumentIndex
import org.kson.schema.Subschema
import org.kson.value.KsonObject
import org.kson.value.KsonValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class RefValidatorTest : JsonSchemaTest {
    private class SchemaFixture(source: String) {
        private val root = assertIs<KsonObject>(assertNotNull(KsonCore.parseToAst(source).ksonValue))
        private val schemaDocumentIndex = SchemaDocumentIndex(SchemaDocument(root))

        fun schemaAt(vararg path: String): Subschema {
            val value = path.fold<String, KsonValue>(root) { enclosing, name ->
                assertIs<KsonObject>(enclosing).propertyLookup.getValue(name)
            }
            return schemaDocumentIndex.schemaOf(value)
        }

        fun refAt(vararg path: String): RefValidator = assertNotNull(assertIs<JsonObjectSchema>(schemaAt(*path)).ref)
    }

    private val propertyRefToARefThatNamesNothing = $$"""
        properties: { p: { '$ref': '#/definitions/a' } }
        definitions:
          a: { '$ref': '#/nope' }
    """.trimIndent()

    @Test
    fun aChainEndsAtTheFirstSchemaWithoutARef() {
        val schemas = SchemaFixture(
            $$"""
                properties: { p: { '$ref': '#/definitions/a' } }
                definitions: { a: { '$ref': '#/definitions/b' }, b: { type: string } }
            """.trimIndent()
        )
        assertSame<Subschema?>(schemas.schemaAt("definitions", "b"), schemas.refAt("properties", "p").resolvedSchema())
    }

    @Test
    fun aChainThatLeadsBackIntoItselfHasNoEnd() {
        val schemas = SchemaFixture(
            $$"""
                properties: { p: { '$ref': '#/definitions/a' } }
                definitions: { a: { '$ref': '#/definitions/b' }, b: { '$ref': '#/definitions/a' } }
            """.trimIndent()
        )
        assertNull(schemas.refAt("properties", "p").resolvedSchema())
    }

    @Test
    fun aChainWhoseRefNamesNothingHasNoEnd() {
        assertNull(SchemaFixture(propertyRefToARefThatNamesNothing).refAt("properties", "p").resolvedSchema())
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
        assertEquals(SchemaFixture(schema).schemaAt("definitions", "b").errors, messages)
    }
}
