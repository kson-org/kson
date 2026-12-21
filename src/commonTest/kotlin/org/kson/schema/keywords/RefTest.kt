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
import org.kson.value.KsonString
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
        assertNotNull(keyword<Defs>()).byName.getValue(name)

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

    private fun reference(ref: String): KsonString = assertIs(KsonCore.parseToAst("'$ref'").ksonValue)

    /** These schemas are not parsed, because Draft 7 hides the keywords beside a `$ref` */
    @Test
    fun aChainPassesOnlyThroughSchemasThatJustReference() {
        val number = JsonObjectSchema(emptyList(), listOf(Type(listOf("number"))))
        val titled = JsonObjectSchema(emptyList(), listOf(Ref(reference("#/number"), lazyOf(number)), Title("titled")))
        val positive = JsonObjectSchema(
            emptyList(),
            listOf(Ref(reference("#/titled"), lazyOf(titled)), ExclusiveMinimum(0.0))
        )
        val negated = JsonObjectSchema(emptyList(), listOf(Ref(reference("#/titled"), lazyOf(titled)), Not(number)))

        assertSame(number, Ref(reference("#/titled"), lazyOf(titled)).resolvedSchema())
        assertSame(positive, Ref(reference("#/positive"), lazyOf(positive)).resolvedSchema())
        assertSame(negated, Ref(reference("#/negated"), lazyOf(negated)).resolvedSchema())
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
