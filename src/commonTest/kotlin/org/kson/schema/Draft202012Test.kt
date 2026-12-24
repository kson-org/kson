package org.kson.schema

import org.kson.KsonCore
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.keywords.Definitions
import org.kson.schema.keywords.Defs
import org.kson.schema.keywords.Minimum
import org.kson.schema.keywords.Ref
import org.kson.schema.keywords.Title
import org.kson.uri.UriReference
import org.kson.validation.SourceContext
import org.kson.value.KsonValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Draft202012Test {
    private val draft2020Uri = "https://json-schema.org/draft/2020-12/schema"

    private val draft7Uri = "http://json-schema.org/draft-07/schema#"

    private fun value(source: String): KsonValue = assertNotNull(KsonCore.parseToAst(source.trimIndent()).ksonValue)

    private fun paths(schema: String) =
        Draft202012.schemaValue(value(schema)).subschemaPaths.map { path -> path.joinToString("/") { it.name } }

    private fun compile(root: SchemaDocument, additionalDocuments: List<SchemaDocument> = emptyList()): JsonSchema {
        val schema = SchemaDocumentIndex(root, additionalDocuments).rootSchema
        assertEquals(emptyList(), schema.errors)
        return assertIs(schema)
    }

    private fun compile(source: String): JsonSchema = compile(SchemaDocument(value(source)))

    private fun schemaErrors(root: SchemaDocument): List<MessageType> =
        SchemaDocumentIndex(root).rootSchema.errors.map { it.message.type }

    private fun accepts(schema: JsonSchema, instance: String): Boolean = schema.isValid(value(instance), MessageSink())

    private fun validationMessages(schema: JsonSchema, instance: String): List<MessageType> {
        val messageSink = MessageSink()
        schema.validate(value(instance), messageSink, SourceContext())
        return messageSink.loggedMessages().map { it.message.type }
    }

    /**
     * Returns a schema document that starts with [schemaLine].  It rejects 7 in Draft 2020-12, which applies the
     * `maximum` beside its `$ref`, and accepts 7 in Draft 7, which hides it.
     */
    private fun maximumBesideRef(schemaLine: String) = SchemaDocument(
        value(
            $$"""
                $$schemaLine
                '$ref': '#/$defs/number'
                maximum: 1
                '$defs':
                  number:
                    type: number
            """
        )
    )

    @Test
    fun aRootIsReadInTheDraftItsSchemaNamesAndOtherwiseInDraft7() {
        fun readIn2020(schemaLine: String) = !accepts(compile(maximumBesideRef(schemaLine)), "7")

        assertTrue(readIn2020($$"'$schema': '$$draft2020Uri'"))
        assertTrue(readIn2020($$"'$schema': '$$draft2020Uri#'"))
        assertFalse(readIn2020($$"'$schema': '$$draft7Uri'"))
        assertFalse(readIn2020($$"'$schema': 'http://json-schema.org/draft-07/schema'"))
        assertFalse(readIn2020($$"'$schema': 'https://json-schema.org/draft/2019-09/schema'"))
        assertFalse(readIn2020(""))
    }

    @Test
    fun aSuppliedDocumentIsReadInTheDraftItsSchemaNamesAndOtherwiseInTheRootsDraft() {
        fun bounded(schemaLine: String) =
            maximumBesideRef(schemaLine).copy(retrievalUri = UriReference.parse("https://example.test/bounded.json"))
        val root = SchemaDocument(
            value($$"{ '$schema': '$$draft2020Uri', '$ref': 'bounded.json' }"),
            UriReference.parse("https://example.test/root.json")
        )

        assertTrue(accepts(compile(root, listOf(bounded($$"'$schema': '$$draft7Uri'"))), "7"))
        assertFalse(accepts(compile(root, listOf(bounded(""))), "7"))
    }

    @Test
    fun aSuppliedDocumentIsIndexedInTheDraftItsSchemaNames() {
        val defs = SchemaDocument(
            value(
                $$"""
                    '$schema': '$$draft2020Uri'
                    '$defs':
                      number:
                        '$id': 'urn:example:number'
                """
            ),
            UriReference.parse("https://example.test/defs.json")
        )
        // the root is read in Draft 7, which has no `$defs`
        val index = SchemaDocumentIndex(SchemaDocument(value("type: object")), listOf(defs))

        assertIs<RefResolution.Found>(index.resolveRef("urn:example:number", index.rootBaseUri))
    }

    @Test
    fun aSchemaCanReferenceTheMetaSchemaOfAnotherDraftWithoutSupplyingIt() {
        val root = SchemaDocument(value($$"{ '$schema': '$$draft2020Uri', '$ref': '$$draft7Uri' }"))

        assertEquals(emptyList(), SchemaDocumentIndex(root).missingDocumentUris)
        val schema = compile(root)
        assertTrue(accepts(schema, "type: object"))
        assertFalse(accepts(schema, "type: 5"))
    }

    @Test
    fun definitionsAndDependenciesStillHoldSubschemasButAdditionalItemsDoesNot() {
        assertEquals(
            setOf($$"$defs/d", "definitions/e", "items", "dependencies/f", "prefixItems/0", "dependentSchemas/a"),
            paths(
                $$"""
                    '$defs': { d: {} }
                    definitions: { e: {} }
                    items: {}
                    additionalItems: {}
                    prefixItems: [{}]
                    dependentSchemas: { a: {} }
                    dependentRequired: { b: [c] }
                    dependencies: { f: {} }
                """
            ).toSet()
        )
    }

    @Test
    fun aStringRefKeepsTheIdAndTheSubschemasBesideIt() {
        val schemaValue = Draft202012.schemaValue(value($$"{ '$id': 'a.json', '$ref': '#', properties: { a: {} } }"))

        assertEquals("a.json", schemaValue.id?.value)
        assertEquals("#", schemaValue.ref?.value)
        assertEquals(listOf(listOf("properties", "a")), schemaValue.subschemaPaths.map { path -> path.map { it.name } })
    }

    @Test
    fun aStringRefIsReadAsOneKeywordAmongTheOthers() {
        val root = assertIs<JsonObjectSchema>(
            compile($$"{ '$schema': '$$draft2020Uri', '$ref': '#/$defs/a', title: t, minimum: 1, '$defs': { a: {} } }")
        )

        assertEquals(listOf(Ref::class, Title::class, Defs::class, Minimum::class), root.keywords.map { it::class })
    }

    @Test
    fun aRefThatIsNotAStringIsAnError() {
        val root = SchemaDocument(value($$"{ '$schema': '$$draft2020Uri', '$ref': 1, minimum: 1 }"))

        assertEquals(listOf(MessageType.SCHEMA_STRING_REQUIRED), schemaErrors(root))
    }

    @Test
    fun theKeywordsBesideARefApplyAndAnIdBesideItIdentifiesItsSchema() {
        val root = SchemaDocument(
            value(
                $$"""
                    '$schema': '$$draft2020Uri'
                    '$id': 'https://example.test/root/'
                    '$ref': '#/$defs/number'
                    minimum: 5
                    '$defs':
                      number:
                        type: number
                """
            )
        )

        assertFalse(accepts(compile(root), "3"))
        assertTrue(accepts(compile(root), "7"))
        val index = SchemaDocumentIndex(root)
        assertIs<RefResolution.Found>(index.resolveRef("https://example.test/root/", index.rootBaseUri))
    }

    @Test
    fun aRefIsFollowedUnderTheIdBesideIt() {
        val root = SchemaDocument(
            value(
                $$"""
                    '$schema': '$$draft2020Uri'
                    allOf: [
                      {
                        '$id': 'http://example.test/other.json',
                        '$ref': '#/extension/x',
                        extension: { x: { '$id': 'http://example.test/inner.json' } }
                      }
                    ]
                    extension: { x: { '$id': 'http://example.test/outer.json' } }
                """
            )
        )

        val index = SchemaDocumentIndex(root)

        assertIs<RefResolution.Found>(index.resolveRef("http://example.test/inner.json", index.rootBaseUri))
        assertEquals(RefResolution.NotFound, index.resolveRef("http://example.test/outer.json", index.rootBaseUri))
    }

    @Test
    fun aRefsMissingDocumentIsReportedUnderTheIdBesideIt() {
        val root = SchemaDocument(
            value(
                $$"""
                    '$schema': '$$draft2020Uri'
                    properties:
                      field:
                        '$id': 'http://example.test/nested/'
                        '$ref': 'dep.json'
                """
            ),
            UriReference.parse("file:///root.json")
        )

        val index = SchemaDocumentIndex(root)

        assertEquals(listOf(UriReference.parse("http://example.test/nested/dep.json")), index.missingDocumentUris)
    }

    @Test
    fun anObjectWhoseRefNamesNothingIsNotASchemaSoOnlyItsRefIsReported() {
        fun withRefTo(target: String) = SchemaDocument(
            value(
                $$"""
                    '$schema': '$$draft2020Uri'
                    '$ref': '$$target'
                    minimum: low
                    '$defs':
                      a: {}
                """
            )
        )

        assertEquals(listOf(MessageType.SCHEMA_NUMBER_REQUIRED), schemaErrors(withRefTo($$"#/$defs/a")))
        val namingNothing = withRefTo($$"#/$defs/missing")
        assertIs<NotASchema.DanglingRef>(SchemaDocumentIndex(namingNothing).rootSchema)
        assertEquals(listOf(MessageType.SCHEMA_REF_RESOLUTION_FAILED), schemaErrors(namingNothing))
    }

    @Test
    fun eachRefAlongAChainAppliesTheKeywordsBesideIt() {
        val schema = compile(
            $$"""
                '$schema': '$$draft2020Uri'
                '$ref': '#/$defs/positive'
                '$defs':
                  positive:
                    '$ref': '#/$defs/number'
                    exclusiveMinimum: 0
                    .
                  number:
                    type: number
            """
        )

        assertTrue(accepts(schema, "3"))
        assertFalse(accepts(schema, "-3"))
        assertFalse(accepts(schema, "three"))
    }

    @Test
    fun aTitleBesideARefNamesItsSchemaInDraft202012ButNotInDraft7() {
        fun descriptionIn(schemaLine: String) = compile(
            $$"""
                $$schemaLine
                oneOf: [{ '$ref': '#/$defs/kitty' }, { '$ref': '#/$defs/dog' }]
                '$defs':
                  kitty: { '$ref': '#/$defs/cat', title: Kitty }
                  cat: { title: Cat }
                  dog: { title: Dog }
            """
        ).descriptionWithDefault()

        assertEquals("one of: Kitty, Dog", descriptionIn($$"'$schema': '$$draft2020Uri'"))
        assertEquals("one of: Cat, Dog", descriptionIn(""))
    }

    @Test
    fun theSchemaARefBesideOtherKeywordsNamesPinsAndRequiresPropertiesAlongWithThem() {
        val schema = assertIs<JsonObjectSchema>(
            compile(
                $$"""
                    '$schema': '$$draft2020Uri'
                    '$ref': '#/$defs/cat'
                    required: [name]
                    '$defs':
                      cat:
                        required: [kind]
                        properties:
                          kind:
                            const: cat
                """
            )
        )

        assertEquals(mapOf("kind" to setOf(value("cat"))), schema.pinnedProperties(setOf("kind")))
        assertEquals(setOf("name", "kind"), schema.requiredProperties())
    }

    @Test
    fun theSchemasUnderDefsAndDefinitionsAreIdentifiedAndRead() {
        val root = SchemaDocument(
            value(
                $$"""
                    '$schema': '$$draft2020Uri'
                    '$defs':
                      current:
                        '$id': 'urn:example:current'
                        minimum: low
                        .
                      .
                    definitions:
                      legacy:
                        '$id': 'urn:example:legacy'
                        type: 5
                """
            )
        )

        val index = SchemaDocumentIndex(root)
        assertIs<RefResolution.Found>(index.resolveRef("urn:example:current", index.rootBaseUri))
        assertIs<RefResolution.Found>(index.resolveRef("urn:example:legacy", index.rootBaseUri))
        assertEquals(listOf(MessageType.SCHEMA_NUMBER_REQUIRED, MessageType.SCHEMA_TYPE_TYPE_ERROR), schemaErrors(root))
    }

    @Test
    fun aRefCanNameASchemaUnderDefinitionsByItsId() {
        val schema = compile(
            $$"""
                '$schema': '$$draft2020Uri'
                '$ref': 'urn:example:number'
                definitions:
                  number:
                    '$id': 'urn:example:number'
                    type: number
            """
        )

        assertTrue(accepts(schema, "3"))
        assertFalse(accepts(schema, "three"))
    }

    @Test
    fun aSchemaWithBothDefsAndDefinitionsHasAKeywordForEach() {
        val root = assertIs<JsonObjectSchema>(
            compile(
                $$"""
                    '$schema': '$$draft2020Uri'
                    '$defs': { a: { title: current } }
                    definitions: { a: { title: legacy } }
                """
            )
        )

        val defs = assertNotNull(root.keyword<Defs>())
        val definitions = assertNotNull(root.keyword<Definitions>())
        assertEquals("current", assertIs<JsonObjectSchema>(defs.byName["a"]).title)
        assertEquals("legacy", assertIs<JsonObjectSchema>(definitions.byName["a"]).title)
    }

    @Test
    fun prefixItemsGivesTheSchemasOfTheLeadingItemsAndItemsThoseOfTheItemsAfterThem() {
        val schema =
            compile($$"{ '$schema': '$$draft2020Uri', prefixItems: [{ type: string }], items: { type: number } }")
        assertTrue(accepts(schema, "[a, 1, 2]"))
        assertFalse(accepts(schema, "[1]"))
        assertFalse(accepts(schema, "[a, b]"))

        val noMoreItems = compile($$"{ '$schema': '$$draft2020Uri', prefixItems: [{ type: string }], items: false }")
        assertTrue(accepts(noMoreItems, "[a]"))
        assertEquals(listOf(MessageType.SCHEMA_ADDITIONAL_ITEMS_NOT_ALLOWED), validationMessages(noMoreItems, "[a, 1]"))
    }

    @Test
    fun prefixItemsMustBeAListAndEachOfItsEntriesKeepsItsPosition() {
        val notAList = SchemaDocument(value($$"{ '$schema': '$$draft2020Uri', prefixItems: { type: string } }"))
        assertEquals(listOf(MessageType.SCHEMA_ARRAY_REQUIRED), schemaErrors(notAList))

        val root = SchemaDocument(value($$"{ '$schema': '$$draft2020Uri', prefixItems: [5, { type: number }] }"))
        assertEquals(listOf(MessageType.SCHEMA_OBJECT_OR_BOOLEAN), schemaErrors(root))
        val schema = assertIs<JsonSchema>(SchemaDocumentIndex(root).rootSchema)
        assertTrue(accepts(schema, "[a, 1]"))
        assertFalse(accepts(schema, "[1, a]"))
    }

    @Test
    fun dependentSchemasAndDependentRequiredApplyToAnObjectWithTheirProperty() {
        val schema = compile(
            $$"""
                '$schema': '$$draft2020Uri'
                dependentRequired: { a: [b] }
                dependentSchemas: { c: { required: [d] } }
            """
        )

        assertFalse(accepts(schema, "a: 1"))
        assertTrue(accepts(schema, "{ a: 1, b: 2 }"))
        assertFalse(accepts(schema, "c: 1"))
        assertTrue(accepts(schema, "{ c: 1, d: 2 }"))
    }

    @Test
    fun dependentRequiredMustBeAnObjectOfListsOfPropertyNames() {
        val errorsBySchema = mapOf(
            "dependentRequired: 5" to MessageType.SCHEMA_OBJECT_REQUIRED.create("dependentRequired"),
            "dependentRequired: { a: b }" to MessageType.SCHEMA_DEPENDENT_REQUIRED_LIST_REQUIRED.create(),
            "dependentRequired: { a: [1] }" to
                MessageType.SCHEMA_DEPENDENCIES_ARRAY_STRING_REQUIRED.create("dependentRequired")
        )
        for ((schema, error) in errorsBySchema) {
            val root = SchemaDocument(value($$"{ '$schema': '$$draft2020Uri', $$schema }"))
            assertEquals(listOf(error), SchemaDocumentIndex(root).rootSchema.errors.map { it.message }, schema)
        }
    }

    @Test
    fun itemsIsOneSchemaNotAList() {
        val schema = compile($$"{ '$schema': '$$draft2020Uri', items: { type: number } }")
        assertTrue(accepts(schema, "[1, 2]"))
        assertFalse(accepts(schema, "[1, two]"))

        val listOfSchemas = SchemaDocument(value($$"{ '$schema': '$$draft2020Uri', items: [{ type: number }] }"))
        assertEquals(listOf(MessageType.SCHEMA_OBJECT_OR_BOOLEAN), schemaErrors(listOfSchemas))
    }

    @Test
    fun bothFormsOfDependenciesAreEnforced() {
        val schema = compile(
            $$"""
                '$schema': '$$draft2020Uri'
                dependencies: { a: [b], c: { required: [d] } }
            """
        )

        assertFalse(accepts(schema, "a: 1"))
        assertFalse(accepts(schema, "c: 1"))
        assertTrue(accepts(schema, "{ a: 1, b: 2, c: 3, d: 4 }"))
    }
}
