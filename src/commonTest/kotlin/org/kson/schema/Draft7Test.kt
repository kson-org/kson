package org.kson.schema

import org.kson.KsonCore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class Draft7Test {
    private fun value(schema: String) = assertNotNull(KsonCore.parseToAst(schema).ksonValue)

    private fun paths(schema: String) =
        Draft7.schemaValue(value(schema)).subschemaPaths.map { path -> path.joinToString("/") { it.name } }

    @Test
    fun theValuesUnderEachSubschemaKeywordAreSubschemas() {
        assertEquals(
            setOf("not", "items", "allOf/0", "allOf/1", "properties/b", "properties/a", "if"),
            paths("{ not: {}, items: {}, allOf: [{}, {}], properties: { b: {}, a: {} }, if: {} }").toSet()
        )
        assertEquals(
            setOf("definitions/d", "additionalProperties", "contains", "propertyNames"),
            paths("{ definitions: { d: {} }, additionalProperties: {}, contains: {}, propertyNames: {} }").toSet()
        )
    }

    @Test
    fun aValueUnderASubschemaKeywordIsASubschemaEvenWhereNoKeywordIsReadFromIt() {
        assertEquals(
            setOf("then", "else", "additionalItems", "patternProperties/*", "not"),
            paths("{ then: {}, else: {}, additionalItems: {}, patternProperties: { '*': {} }, not: 42 }").toSet()
        )
    }

    @Test
    fun aListOfPropertyNamesUnderDependenciesIsNotASubschema() {
        assertEquals(listOf("dependencies/a"), paths("dependencies: { a: {}, b: [a] }"))
    }

    @Test
    fun aSchemaWithAStringRefHasNoSubschemas() {
        assertEquals(emptyList(), paths($$"{ '$ref': '#', properties: { a: {} } }"))
        assertEquals(listOf("properties/a"), paths($$"{ '$ref': 42, properties: { a: {} } }"))
    }

    @Test
    fun aStringRefIsTheOnlyKeywordReadFromItsSchema() {
        val schema = value($$"{ '$ref': '#/definitions/a', title: t, minimum: x, definitions: { a: {} } }")
        val root = assertIs<JsonObjectSchema>(SchemaDocumentIndex(SchemaDocument(schema)).rootSchema)

        assertEquals(listOf("Ref"), root.keywords.map { it::class.simpleName })
        assertEquals(emptyList(), root.errors)
    }

    @Test
    fun aStringRefHidesTheIdBesideIt() {
        val withAStringRef = Draft7.schemaValue(value($$"{ '$id': 'a.json', '$ref': '#' }"))
        assertEquals("#", withAStringRef.ref?.value)
        assertNull(withAStringRef.id)

        val withAnotherRef = Draft7.schemaValue(value($$"{ '$id': 'a.json', '$ref': 42 }"))
        assertNull(withAnotherRef.ref)
        assertEquals("a.json", withAnotherRef.id?.value)
    }

    @Test
    fun aValueThatIsNotAnObjectHasNoIdRefOrSubschemas() {
        val notAnObject = Draft7.schemaValue(value("42"))

        assertNull(notAnObject.id)
        assertNull(notAnObject.ref)
        assertEquals(emptyList(), notAnObject.subschemaPaths)
    }
}
