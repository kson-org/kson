package org.kson.schema

import org.kson.schema.keywords.Annotation
import org.kson.schema.keywords.Comment
import org.kson.schema.keywords.Default
import org.kson.schema.keywords.Definitions
import org.kson.schema.keywords.Description
import org.kson.schema.keywords.PrefixItems
import org.kson.schema.keywords.Title
import org.kson.schema.keywords.Type
import org.kson.schema.keywords.toDisplayString
import org.kson.parser.Coordinates
import org.kson.parser.Location
import org.kson.parser.LoggedMessage
import org.kson.parser.messages.MessageType
import kotlin.test.*
import org.kson.CoreCompileConfig
import org.kson.KsonCore

class SchemaReadingTest : JsonSchemaTest {

    /**
     * Assertion helper for testing that [source] is partially parsed by the schema parser
     * (produces non-null jsonSchema) but has validation errors listed in [expectedMessageTypes]
     */
    private fun assertSchemaHasValidationErrors(
        source: String,
        expectedMessageTypes: List<MessageType>
    ) {
        val result = KsonCore.parseSchema(source)
        assertEquals(
            expectedMessageTypes,
            result.messages.map { it.message.type },
            "Should have the expected validation errors."
        )
        assertTrue(result.messages.isNotEmpty(), "Should have error messages for validation errors")
    }

    /**
     * Assertion helper for testing that [source] produces a [JsonObjectSchema] with no errors
     */
    private fun assertValidObjectSchema(source: String): JsonObjectSchema {
        val schema = assertValidSchema(source)
        assertTrue(schema is JsonObjectSchema, "Should produce a JsonObjectSchema")
        return schema
    }

    @Test
    fun testParseBooleanSchema() {
        val trueSchema = assertValidSchema("true")
        assertTrue(trueSchema is JsonBooleanSchema)
        assertTrue(trueSchema.valid)

        val falseSchema = assertValidSchema("false")
        assertTrue(falseSchema is JsonBooleanSchema)
        assertFalse(falseSchema.valid)
    }

    @Test
    fun testParseEmptySchema() {
        assertSchemaHasValidationErrors("", listOf(MessageType.SCHEMA_EMPTY_SCHEMA))
    }

    @Test
    fun testParseMinimalObjectSchema() {
        assertValidObjectSchema("{}")
    }

    @Test
    fun testParseSchemaWithTitle() {
        val schema = assertValidObjectSchema("title: 'Test Schema'")
        assertEquals("Test Schema", schema.title)
    }

    @Test
    fun testParseSchemaWithDescription() {
        val schema = assertValidObjectSchema("description: 'A test schema'")
        assertEquals("A test schema", schema.description)
    }

    @Test
    fun testParseSchemaWithEmbedBlockDescription() {
        val schema = assertValidObjectSchema(
            """
            description: %markdown
              A **rich** description of this schema.
              %%
            type: object
            """.trimIndent()
        )
        assertEquals("A **rich** description of this schema.", schema.description)
    }

    @Test
    fun testParseSchemaWithMultilineEmbedBlockDescription() {
        val schema = assertValidObjectSchema(
            """
            |description: %markdown
            |  A **person** object representing a user in the system.
            |  
            |  Must include at least a `name` and `email`.
            |  %%
            |type: object
            """.trimMargin()
        )
        assertEquals(
            "A **person** object representing a user in the system.\n\nMust include at least a `name` and `email`.",
            schema.description
        )
    }

    @Test
    fun testParseSchemaWithTaglessEmbedBlockDescription() {
        val schema = assertValidObjectSchema(
            """
            description: %
              A plain embed block description.
              %%
            type: object
            """.trimIndent()
        )
        assertEquals("A plain embed block description.", schema.description)
    }

    @Test
    fun testParseSchemaWithInvalidDescriptionType() {
        assertSchemaHasValidationErrors(
            "description: 123",
            listOf(MessageType.SCHEMA_STRING_OR_EMBED_BLOCK_REQUIRED)
        )
    }

    @Test
    fun testParseSchemaWithComment() {
        val schema = assertValidObjectSchema($$"""'$comment': 'A comment on this schema'""")
        assertEquals("A comment on this schema", schema.keyword<Comment>()?.value)
    }

    @Test
    fun testParseSchemaWithCommentReadsNoAnnotation() {
        val schema = assertValidObjectSchema($$"""'$comment': 'A comment on this schema'""")
        assertEquals(emptyList(), schema.keywords.filterIsInstance<Annotation>())
    }

    @Test
    fun testParseSchemaWithEmbedBlockComment() {
        val schema = assertValidObjectSchema(
            $$"""
            |'$comment': %markdown
            |  A **rich** comment on this schema.
            |  %%
            |type: object
            """.trimMargin()
        )
        assertEquals("A **rich** comment on this schema.", schema.keyword<Comment>()?.value)
    }

    @Test
    fun testParseSchemaWithInvalidCommentType() {
        assertSchemaHasValidationErrors(
            $$"""'$comment': 123""",
            listOf(MessageType.SCHEMA_STRING_OR_EMBED_BLOCK_REQUIRED)
        )
    }

    @Test
    fun testParseSchemaWithTypeString() {
        assertValidObjectSchema("type: string")
    }

    @Test
    fun testParseSchemaWithTypeArray() {
        assertValidObjectSchema("""
            type:
              - string
              - number
        """.trimIndent())
    }

    @Test
    fun testParseSchemaWithInvalidTypeArrayEntry() {
        assertSchemaHasValidationErrors(
            """
                type:
                  - string
                  - 123
            """.trimIndent(),
            listOf(MessageType.SCHEMA_TYPE_ARRAY_ENTRY_ERROR)
        )
    }

    @Test
    fun testParseSchemaWithNumericValidators() {
        assertValidObjectSchema("""
            minimum: 0
            maximum: 100
            multipleOf: 5
            exclusiveMinimum: -1
            exclusiveMaximum: 101
        """.trimIndent())
    }

    @Test
    fun testParseSchemaWithInvalidMinimum() {
        assertSchemaHasValidationErrors(
            "minimum: 'not a number'",
            listOf(MessageType.SCHEMA_NUMBER_REQUIRED)
        )
    }

    @Test
    fun testParseSchemaWithStringValidators() {
        assertValidObjectSchema("""
            minLength: 1
            maxLength: 10
            pattern: '^[a-z]+$'
        """.trimIndent())
    }

    @Test
    fun testParseSchemaWithArrayValidators() {
        assertValidObjectSchema("""
            minItems: 1
            maxItems: 5
            uniqueItems: true
            items:
              type: string
        """.trimIndent())
    }

    @Test
    fun testParseSchemaWithObjectValidators() {
        assertValidObjectSchema("""
            minProperties: 1
            maxProperties: 10
            required:
              - name
              - age
            properties:
              name:
                type: string
                .
              age:
                type: number
        """.trimIndent())
    }

    @Test
    fun testParseSchemaWithInvalidRequiredArray() {
        assertSchemaHasValidationErrors(
            """
                required:
                  - 123
                  - name
            """.trimIndent(),
            listOf(MessageType.SCHEMA_STRING_ARRAY_ENTRY_ERROR)
        )
    }

    @Test
    fun testParseSchemaWithIfThenElse() {
        assertValidObjectSchema("""
            if:
              type: string
              .
            then:
              minLength: 1
              .
            else:
              type: number
        """.trimIndent())
    }

    @Test
    fun testParseSchemaWithDependencies() {
        assertValidObjectSchema("""
            dependencies:
              name:
                - age
              address:
                type: object
        """.trimIndent())
    }

    @Test
    fun testParseInvalidSchemaType() {
        assertSchemaHasValidationErrors(
            "123",
            listOf(MessageType.SCHEMA_OBJECT_OR_BOOLEAN)
        )
    }

    @Test
    fun testParseSchemaWithIntegerLengths() {
        assertValidObjectSchema("""
            minLength: 1.0
            maxLength: 10.0
            minItems: 2.0
            maxItems: 5.0
        """.trimIndent())
    }

    @Test
    fun testIntegerLengthsWrittenWithExponentsAreEnforced() {
        // an integer written with an exponent must still be read as the integer, not dropped as a non-integer
        assertKsonEnforcesSchema("'eleven char'", "maxLength: 1e1", false)
        assertKsonEnforcesSchema("'ten chars!'", "maxLength: 1e1", true)
        assertKsonEnforcesSchema("[1, 2]", "minItems: 0.3e1", false)
        assertKsonEnforcesSchema("{a: 1}", "maxProperties: 1e400", true)
    }

    @Test
    fun testParseSchemaWithInvalidIntegerLengths() {
        assertSchemaHasValidationErrors(
            """
            minLength: 1.5
            maxLength: 'not a number'
            """.trimIndent(),
            listOf(MessageType.SCHEMA_INTEGER_REQUIRED)
        )
    }

    @Test
    fun testRefWithAllowedProperties() {
        // Test that $ref with only title and description does not generate errors
        assertValidObjectSchema(
            $$"""
            definitions:
              someType:
                type: string
                .
              .
            properties:
              myRef:
                '$ref': '#/definitions/someType'
                title: 'Reference with title'
                description: 'This is allowed alongside $ref'
            """.trimIndent()
        )
    }

    @Test
    fun testRefToMalformedDefinitionReportsError() {
        // A $ref pointing to a definition that is not a valid schema (a number,
        // where a schema object or boolean is required) must report an error.
        val schema = $$"""
            definitions:
              broken: 42
              .
            '$ref': '#/definitions/broken'
        """.trimIndent()
        val ksonSource = """
            key: value
        """
        assertKsonSchemaErrors(
            ksonSource,
            schema,
            listOf(MessageType.SCHEMA_OBJECT_OR_BOOLEAN)
        )
    }

    @Test
    fun testRefWithMalformedPointerReportsError() {
        // `~2` is no JSON Pointer escape: only `~0` and `~1` are
        val result = KsonCore.parseSchema($$"""'$ref': '#/$defs/a~2b'""")
        assertEquals(
            listOf(
                LoggedMessage(
                    Location(Coordinates(0, 9), Coordinates(0, 21), 9, 21),
                    MessageType.JSON_POINTER_INVALID_ESCAPE.create("2")
                )
            ),
            result.messages
        )
        assertEquals(
            "Invalid escape sequence: '~2'. Valid escape sequences are '~0' for '~' and '~1' for '/'",
            result.messages.single().message.toString()
        )
    }

    @Test
    fun testRefToNothingReportsError() {
        val result = KsonCore.parseSchema($$"""'$ref': '#/$defs/missing'""")
        assertEquals(
            listOf(
                LoggedMessage(
                    Location(Coordinates(0, 9), Coordinates(0, 24), 9, 24),
                    MessageType.SCHEMA_REF_RESOLUTION_FAILED.create($$"#/$defs/missing")
                )
            ),
            result.messages
        )
    }

    @Test
    fun testRefToAListItemResolvesOnlyByAnIndexWithoutSignOrLeadingZero() {
        fun schema(index: String) = $$"""
            items:
              - type: string
              - type: number
                .
            properties:
              a:
                '$ref': '#/items/$$index'
        """.trimIndent()
        assertKsonEnforcesSchema("a: 1", schema("1"), true)
        for (index in listOf("01", "+1", "-0")) {
            val ref = "#/items/$index"
            assertEquals(
                listOf(MessageType.SCHEMA_REF_RESOLUTION_FAILED.create(ref)),
                KsonCore.parseSchema(schema(index)).messages.map { it.message },
                ref
            )
        }
    }

    @Test
    fun testRefToRefWithMalformedPointerReportsError() {
        // `wrapper` is only parsed once validation follows the root `$ref` to it
        val schema = $$"""
            '$ref': '#/$defs/wrapper'
            '$defs':
              wrapper:
                '$ref': '#/$defs/a~2b'
        """.trimIndent()
        assertKsonSchemaErrorAtLocation(
            "key: value",
            schema,
            listOf(MessageType.JSON_POINTER_INVALID_ESCAPE),
            listOf(Location(Coordinates(3, 13), Coordinates(3, 25), 59, 71))
        )
    }

    @Test
    fun testRefCycleReportsError() {
        // the root `$ref` leads to `a`, then to `b`, whose `$ref` leads back to `a`
        val schema = $$"""
            '$ref': '#/definitions/a'
            definitions:
              a: { '$ref': '#/definitions/b' }
              b: { '$ref': '#/definitions/a' }
        """.trimIndent()
        assertKsonSchemaErrorAtLocation(
            "key: value",
            schema,
            listOf(MessageType.SCHEMA_REF_CYCLE),
            listOf(Location(Coordinates(3, 16), Coordinates(3, 31), 90, 105))
        )
    }

    @Test
    fun testPointerRefUnderAPlainNameIdResolvesInItsDocument() {
        // a plain-name `$id` names a fragment of the document, so `#/definitions/target` still addresses the
        // document's root
        assertValidObjectSchema(
            $$"""
            properties:
              field:
                '$ref': '#anchored'
                .
              .
            definitions:
              anchored:
                '$id': '#anchored'
                properties:
                  x:
                    '$ref': '#/definitions/target'
                    .
                  .
                .
              target:
                type: number
            """.trimIndent()
        )
    }

    @Test
    fun testRefWithinASchemaWithARelativeIdResolvesInThatSchema() {
        // `a` is read under `other`'s `$id`, so its `#/definitions/b` addresses `other`
        val schema = $$"""
            '$id': 'http://example.com/root.json'
            properties:
              field:
                '$ref': 'sub/other.json#/definitions/a'
                .
              .
            definitions:
              other:
                '$id': 'sub/other.json'
                definitions:
                  a:
                    '$ref': '#/definitions/b'
                    .
                  b:
                    type: string
        """.trimIndent()
        assertKsonEnforcesSchema("field: ok", schema, true)
        assertKsonSchemaErrors("field: 1", schema, listOf(MessageType.SCHEMA_VALUE_TYPE_MISMATCH))
    }

    @Test
    fun testRefWithinASchemaFoundByAPlainNameIdResolvesInItsDocument() {
        // `anchored` sits in other.json, so its `#/definitions/t` addresses other.json's `t` rather than root.json's
        val schema = $$"""
            '$id': 'http://example.com/root.json'
            properties:
              x:
                '$ref': 'other.json#anchored'
                .
              .
            definitions:
              t: {}
              other:
                '$id': 'other.json'
                definitions:
                  t:
                    type: string
                    .
                  anchored:
                    '$id': '#anchored'
                    allOf:
                      - '$ref': '#/definitions/t'
        """.trimIndent()
        assertKsonEnforcesSchema("x: ok", schema, true)
        assertKsonSchemaErrors("x: 1", schema, listOf(MessageType.SCHEMA_VALUE_TYPE_MISMATCH))
    }

    @Test
    fun testSchemaFoundByARelativeIdIsReadUnderTheBaseUriItSitsUnder() {
        // `other` sits under root.json, so its `$id` resolves against root.json, not against deep/z.json, which refers
        // to it
        val schema = $$"""
            '$id': 'http://example.com/a/root.json'
            properties:
              x:
                '$ref': 'deep/z.json'
                .
              .
            definitions:
              z:
                '$id': 'deep/z.json'
                allOf:
                  - '$ref': '../sub/other.json'
                    =
                .
              other:
                '$id': 'sub/other.json'
                definitions:
                  t:
                    type: string
                    .
                  .
                allOf:
                  - '$ref': '#/definitions/t'
        """.trimIndent()
        assertKsonEnforcesSchema("x: ok", schema, true)
        assertKsonSchemaErrors("x: 1", schema, listOf(MessageType.SCHEMA_VALUE_TYPE_MISMATCH))
    }

    @Test
    fun testRefUnderARelativeRootIdResolves() {
        // `x`'s ref and `other`'s `$id` both resolve against the root's `$id`, to sub/other.json
        val schema = $$"""
            '$id': 'sub/root.json'
            properties:
              x:
                '$ref': 'other.json'
                .
              .
            definitions:
              other:
                '$id': 'other.json'
                type: string
        """.trimIndent()
        assertKsonEnforcesSchema("x: ok", schema, true)
        assertKsonSchemaErrors("x: 1", schema, listOf(MessageType.SCHEMA_VALUE_TYPE_MISMATCH))
    }

    @Test
    fun testRootRefBesideTheRootIdResolvesInTheRootDocument() {
        // `other.json` resolves against the retrieval URI, not the root's `$id`
        val schema = $$"""
            '$id': 'http://example.com/root.json'
            '$ref': '#/definitions/a'
            definitions:
              a:
                '$ref': 'other.json'
        """.trimIndent()
        val externalSchemaSources = mapOf("other.json" to "type: string")
        assertKsonEnforcesSchema("ok", schema, true, externalSchemaSources = externalSchemaSources)
        assertKsonSchemaErrors(
            "1",
            schema,
            listOf(MessageType.SCHEMA_VALUE_TYPE_MISMATCH),
            externalSchemaSources = externalSchemaSources
        )
    }

    @Test
    fun testRootRefBesideARelativeRootIdNamesTheSchemaUnderTheRetrievalUri() {
        val schema = $$"""
            '$id': 'sub/root.json'
            '$ref': '#/definitions/target'
            definitions:
              target:
                type: string
        """.trimIndent()
        assertKsonEnforcesSchema("ok", schema, true)
        assertKsonSchemaErrors("1", schema, listOf(MessageType.SCHEMA_VALUE_TYPE_MISMATCH))
    }

    @Test
    fun testPointerRefUnderARootIdWithAnEmptyFragmentResolves() {
        // `http://example.com/root.json#` identifies the same schema as `http://example.com/root.json`
        val schema = $$"""
            '$id': 'http://example.com/root.json#'
            properties:
              x:
                '$ref': '#/definitions/a'
                .
              .
            definitions:
              a:
                type: string
        """.trimIndent()
        assertKsonSchemaErrors("x: 1", schema, listOf(MessageType.SCHEMA_VALUE_TYPE_MISMATCH))
    }

    @Test
    fun testNonStringIdReportsError() {
        assertSchemaHasValidationErrors($$"""'$id': 42""", listOf(MessageType.SCHEMA_STRING_REQUIRED))
    }

    @Test
    fun testInvalidRegexInPatternReportsError() {
        assertSchemaHasValidationErrors(
            "pattern: '*'",
            listOf(MessageType.SCHEMA_INVALID_REGEX)
        )
    }

    @Test
    fun testInvalidRegexInPatternPropertiesReportsError() {
        assertSchemaHasValidationErrors(
            """
                patternProperties:
                  '*':
                    type: string
            """.trimIndent(),
            listOf(MessageType.SCHEMA_INVALID_REGEX)
        )
    }

    @Test
    fun testMalformedNotSubSchemaDoesNotSilentlyAccept() {
        // A `not` whose schema is malformed constrains nothing, so the schema's error is what tells the user
        // something is wrong
        assertSchemaHasValidationErrors(
            "not: 42",
            listOf(MessageType.SCHEMA_OBJECT_OR_BOOLEAN)
        )
    }

    @Test
    fun testMalformedIfSubSchemaDoesNotSilentlyAccept() {
        assertSchemaHasValidationErrors(
            """
                if: 42
                then:
                  type: string
            """.trimIndent(),
            listOf(MessageType.SCHEMA_OBJECT_OR_BOOLEAN)
        )
    }

    @Test
    fun testThenAndElseErrorsBesideABadIf() {
        assertSchemaHasValidationErrors(
            $$"""
                if:
                  '$ref': '#/missing'
                  .
                then:
                  type: 7
                  .
                else:
                  minimum: low
            """.trimIndent(),
            listOf(
                MessageType.SCHEMA_REF_RESOLUTION_FAILED,
                MessageType.SCHEMA_TYPE_TYPE_ERROR,
                MessageType.SCHEMA_NUMBER_REQUIRED
            )
        )
    }

    @Test
    fun testThenAndElseErrorsWithoutAnIf() {
        assertSchemaHasValidationErrors(
            """
                then:
                  type: 7
                  .
                else:
                  minimum: low
            """.trimIndent(),
            listOf(
                MessageType.SCHEMA_TYPE_TYPE_ERROR,
                MessageType.SCHEMA_NUMBER_REQUIRED
            )
        )
    }

    @Test
    fun testMalformedPropertyNamesSubSchemaDoesNotSilentlyAccept() {
        assertSchemaHasValidationErrors(
            "propertyNames: 42",
            listOf(MessageType.SCHEMA_OBJECT_OR_BOOLEAN)
        )
    }

    /** The messages validating [document] by [schema] reports */
    private fun validationMessages(schema: JsonSchema, document: String): List<LoggedMessage> =
        KsonCore.parseToAst(document, CoreCompileConfig(schemaJson = schema)).messages

    @Test
    fun testASchemaHoldsTheErrorsOfItsSubschemasInReadingOrder() {
        val schemaDocumentIndex = SchemaDocumentIndex(SchemaDocument(assertNotNull(KsonCore.parseToAst("""
            properties: { a: 42, b: { type: 6 } }
            anyOf: [43]
        """.trimIndent()).ksonValue)))
        val root = assertIs<JsonObjectSchema>(schemaDocumentIndex.rootSchema)

        assertEquals(
            listOf(
                MessageType.SCHEMA_OBJECT_OR_BOOLEAN,
                MessageType.SCHEMA_TYPE_TYPE_ERROR,
                MessageType.SCHEMA_OBJECT_OR_BOOLEAN
            ),
            root.errors.map { it.message.type }
        )
        val b = root.propertySchema("b")
        assertEquals(listOf(MessageType.SCHEMA_TYPE_TYPE_ERROR), b.errors.map { it.message.type })
    }

    @Test
    fun testMalformedPropertySchemaConstrainsNothing() {
        val parsed = KsonCore.parseSchema("properties: { a: 42, b: { type: string } }")
        assertEquals(listOf(MessageType.SCHEMA_OBJECT_OR_BOOLEAN), parsed.messages.map { it.message.type })
        val schema = assertNotNull(parsed.jsonSchema)

        assertEquals(emptyList(), validationMessages(schema, "{a: 1, b: x}"))
        assertEquals(
            listOf(MessageType.SCHEMA_VALUE_TYPE_MISMATCH),
            validationMessages(schema, "{a: 1, b: 2}").map { it.message.type }
        )
    }

    @Test
    fun testAnyOfLeavesOutABranchWithAnUnresolvedRef() {
        val parsed = KsonCore.parseSchema($$"anyOf: [ { '$ref': '#/nope' }, { type: string } ]")
        assertEquals(listOf(MessageType.SCHEMA_REF_RESOLUTION_FAILED), parsed.messages.map { it.message.type })
        val schema = assertNotNull(parsed.jsonSchema)

        assertEquals(
            listOf(MessageType.SCHEMA_VALUE_TYPE_MISMATCH),
            validationMessages(schema, "1").map { it.message.type }
        )
        assertEquals(emptyList(), validationMessages(schema, "s"))
    }

    @Test
    fun testErrorsAreReportedInTheOrderKeywordsAreRead() {
        val parsed = KsonCore.parseSchema($$"""
            minimum: x
            items: { type: 5 }
            properties: { a: 42, b: { type: 6 } }
            required: [1]
            anyOf: [42, { type: 7 }]
            allOf: [ { '$ref': '#/nope' } ]
            definitions: { d: { minLength: y } }
            title: 9
        """.trimIndent())

        assertEquals(
            listOf(
                MessageType.SCHEMA_STRING_REQUIRED to 7,
                MessageType.SCHEMA_INTEGER_REQUIRED to 6,
                MessageType.SCHEMA_NUMBER_REQUIRED to 0,
                MessageType.SCHEMA_TYPE_TYPE_ERROR to 1,
                MessageType.SCHEMA_OBJECT_OR_BOOLEAN to 2,
                MessageType.SCHEMA_TYPE_TYPE_ERROR to 2,
                MessageType.SCHEMA_STRING_ARRAY_ENTRY_ERROR to 3,
                MessageType.SCHEMA_REF_RESOLUTION_FAILED to 5,
                MessageType.SCHEMA_OBJECT_OR_BOOLEAN to 4,
                MessageType.SCHEMA_TYPE_TYPE_ERROR to 4
            ),
            parsed.messages.map { it.message.type to it.location.start.line }
        )
    }

    @Test
    fun testAnObjectOfSchemasThatIsNoObjectIsReported() {
        val parsed = KsonCore.parseSchema("""
            definitions: 1
            properties: [2]
        """.trimIndent())

        assertEquals(
            listOf(
                "Schema property \"definitions\" must be an object" to 0,
                "Schema property \"properties\" must be an object" to 1
            ),
            parsed.messages.map { it.message.toString() to it.location.start.line }
        )
    }

    @Test
    fun testAnEntryThatIsNoSchemaIsReportedInItsPlaceAmongTheSchemas() {
        val parsed = KsonCore.parseSchema("""
            patternProperties: {
              a: { type: 1 }
              '[': {}
              b: { type: 2 }
            }
            dependencies: {
              c: { type: 3 }
              d: [4]
              e: { type: 5 }
            }
        """.trimIndent())

        assertEquals(
            listOf(
                MessageType.SCHEMA_TYPE_TYPE_ERROR to 1,
                MessageType.SCHEMA_INVALID_REGEX to 2,
                MessageType.SCHEMA_TYPE_TYPE_ERROR to 3,
                MessageType.SCHEMA_TYPE_TYPE_ERROR to 6,
                MessageType.SCHEMA_DEPENDENCIES_ARRAY_STRING_REQUIRED to 7,
                MessageType.SCHEMA_TYPE_TYPE_ERROR to 8
            ),
            parsed.messages.map { it.message.type to it.location.start.line }
        )
    }

    @Test
    fun testARefThatIsNoStringIsReportedFirstAndTheKeywordsBesideItApply() {
        val parsed = KsonCore.parseSchema($$"""
            minimum: x
            '$id': 42
            '$ref': 43
            maximum: 5
        """.trimIndent())

        assertEquals(
            listOf(
                MessageType.SCHEMA_STRING_REQUIRED to 2,
                MessageType.SCHEMA_STRING_REQUIRED to 1,
                MessageType.SCHEMA_NUMBER_REQUIRED to 0
            ),
            parsed.messages.map { it.message.type to it.location.start.line }
        )
        assertEquals(
            listOf(MessageType.SCHEMA_VALUE_TOO_LARGE),
            validationMessages(assertNotNull(parsed.jsonSchema), "6").map { it.message.type }
        )
    }

    @Test
    fun testASubschemaThatIsNoSchemaConstrainsNothing() {
        val unresolved = $$"{ '$ref': '#/nope' }"
        val keywords = listOf(
            "items: SUB",
            "items: [SUB]",
            "items: [true]\nadditionalItems: SUB",
            "contains: SUB",
            "properties: { a: SUB }",
            "patternProperties: { a: SUB }",
            "additionalProperties: SUB",
            "propertyNames: SUB",
            "dependencies: { a: SUB }",
            "allOf: [SUB]",
            "not: SUB",
            "if: SUB\nthen: false\nelse: false",
            "if: true\nthen: SUB",
            "if: false\nelse: SUB"
        )
        for (keyword in keywords) {
            for (subschema in listOf("42", unresolved)) {
                val source = keyword.replace("SUB", subschema)
                val parsed = KsonCore.parseSchema(source)
                assertEquals(1, parsed.messages.size, source)
                val schema = assertNotNull(parsed.jsonSchema, source)
                for (document in listOf("{a: 1}", "[1, 2]", "[]", "1")) {
                    assertEquals(emptyList(), validationMessages(schema, document), "$source on $document")
                }
            }
        }
    }

    /** Values that are not schemas, each with the error reading it reports */
    private val notSchemas = mapOf(
        "42" to MessageType.SCHEMA_OBJECT_OR_BOOLEAN,
        $$"{ '$ref': '#/nope' }" to MessageType.SCHEMA_REF_RESOLUTION_FAILED
    )

    @Test
    fun testAKeywordThatHoldsOneSchemaIsNotGivenWhenWhatItHoldsIsNotASchema() {
        for (keyword in listOf("not", "contains", "propertyNames", "additionalProperties", "items")) {
            for ((notASchema, errorType) in notSchemas) {
                val source = "$keyword: $notASchema"
                val parsed = KsonCore.parseSchema(source)
                assertEquals(listOf(errorType), parsed.messages.map { it.message.type }, source)
                assertEquals(emptyList(), assertNotNull(parsed.jsonSchema).keywords, source)
            }
        }

        for (notASchema in notSchemas.keys) {
            val besideATuple =
                assertNotNull(KsonCore.parseSchema("items: [true]\nadditionalItems: $notASchema").jsonSchema)
            assertIs<PrefixItems>(besideATuple.keywords.single(), notASchema)
        }
    }

    @Test
    fun testAdditionalItemsIsNotReadBesideAnItemsThatIsNotASchema() {
        for ((notASchema, errorType) in notSchemas) {
            val source = "items: $notASchema\nadditionalItems: { type: 5 }"
            assertEquals(listOf(errorType), KsonCore.parseSchema(source).messages.map { it.message.type }, source)
        }
    }

    @Test
    fun testDefinitionsLeavesOutAnEntryThatIsNotASchema() {
        for ((notASchema, errorType) in notSchemas) {
            val source = "definitions: { a: {}, b: $notASchema, c: {} }"
            val parsed = KsonCore.parseSchema(source)
            assertEquals(listOf(errorType), parsed.messages.map { it.message.type }, source)
            val root = assertIs<JsonObjectSchema>(parsed.jsonSchema, source)
            val definitions = assertNotNull(root.keyword<Definitions>(), source)
            assertEquals(listOf("a", "c"), definitions.byName.keys.toList(), source)
        }
    }

    @Test
    fun testAMalformedValueAndARefThatNamesNothingAreNotSchemas() {
        val root = assertIs<JsonObjectSchema>(SchemaDocumentIndex(SchemaDocument(assertNotNull(KsonCore.parseToAst($$"""
            properties: { malformed: 42, unresolved: { '$ref': '#/nope' } }
        """.trimIndent()).ksonValue))).rootSchema)

        val malformed = assertIs<NotASchema.Unreadable>(root.propertySchema("malformed"))
        assertEquals(listOf(MessageType.SCHEMA_OBJECT_OR_BOOLEAN), malformed.errors.map { it.message.type })
        val unresolved = assertIs<NotASchema.DanglingRef>(root.propertySchema("unresolved"))
        assertEquals("#/nope", unresolved.ref.value)
        assertEquals(listOf(MessageType.SCHEMA_REF_RESOLUTION_FAILED), unresolved.errors.map { it.message.type })
    }

    @Test
    fun testAMalformedRootAndARootRefThatNamesNothingAreNotSchemas() {
        fun rootOf(source: String) =
            SchemaDocumentIndex(SchemaDocument(assertNotNull(KsonCore.parseToAst(source).ksonValue))).rootSchema

        val malformed = assertIs<NotASchema.Unreadable>(rootOf("42"))
        assertEquals(listOf(MessageType.SCHEMA_OBJECT_OR_BOOLEAN), malformed.errors.map { it.message.type })
        val unresolved = assertIs<NotASchema.DanglingRef>(rootOf($$"""'$ref': '#/nope'"""))
        assertEquals("#/nope", unresolved.ref.value)
        assertEquals(listOf(MessageType.SCHEMA_REF_RESOLUTION_FAILED), unresolved.errors.map { it.message.type })
    }

    @Test
    fun testASubschemaWhoseRefLeadsToWhatIsNoSchemaIsNotLeftOut() {
        // `contains: 42` and `if: 42` constrain nothing, while a `$ref` to `b: 42` rejects every instance
        val refToB = $$"{ '$ref': '#/definitions/b' }"
        val failures = mapOf(
            "contains: SUB" to MessageType.SCHEMA_CONTAINS_VALIDATION_FAILED,
            "if: SUB\nthen: true\nelse: false" to MessageType.SCHEMA_FALSE_SCHEMA_ERROR
        )
        for ((keyword, failure) in failures) {
            for ((subschema, expected) in mapOf("42" to emptyList(), refToB to listOf(failure))) {
                val source = keyword.replace("SUB", subschema) + "\ndefinitions: { b: 42 }"
                val schema = assertNotNull(KsonCore.parseSchema(source).jsonSchema, source)
                assertEquals(expected, validationMessages(schema, "[1]").map { it.message.type }, source)
            }
        }
    }

    @Test
    fun testAValueIsReadAsASchemaOnlyUnderASubschemaKeywordOrWhereARefPointsToIt() {
        val pointedTo = KsonCore.parseSchema($$"""
            '$ref': '#/$defs/a'
            '$defs': { a: { type: string } }
        """.trimIndent())
        assertEquals(emptyList(), pointedTo.messages)
        assertEquals(
            listOf(MessageType.SCHEMA_VALUE_TYPE_MISMATCH),
            validationMessages(assertNotNull(pointedTo.jsonSchema), "1").map { it.message.type }
        )

        val underAKeywordDraft7DoesNotKnow = KsonCore.parseSchema($$"'$defs': { a: { type: 5 } }")
        assertEquals(emptyList(), underAKeywordDraft7DoesNotKnow.messages)
        val underDefinitions = KsonCore.parseSchema("definitions: { a: { type: 5 } }")
        assertEquals(listOf(MessageType.SCHEMA_TYPE_TYPE_ERROR), underDefinitions.messages.map { it.message.type })
    }

    @Test
    fun testTypeAnnotationsAndDefinitionsAreKeywords() {
        val root = assertIs<JsonObjectSchema>(SchemaDocumentIndex(SchemaDocument(assertNotNull(KsonCore.parseToAst($$"""
            title: 'a title'
            description: 'a description'
            '$comment': 'a comment'
            default: 7
            definitions: { d: { title: defined } }
            type: [integer, string]
            minimum: 3
        """.trimIndent()).ksonValue))).rootSchema)

        assertEquals("a title", root.keyword<Title>()?.value)
        assertEquals("a description", root.keyword<Description>()?.value)
        assertEquals("a comment", root.keyword<Comment>()?.value)
        assertEquals("7", root.keyword<Default>()?.value?.toDisplayString())
        assertEquals(listOf("integer", "string"), root.keyword<Type>()?.allowedTypes)
        val defined = assertNotNull(root.keyword<Definitions>()).byName.getValue("d")
        assertEquals("defined", assertIs<JsonObjectSchema>(defined).title)
    }

    @Test
    fun testAFailedTypeStopsNoOtherKeyword() {
        val errorOfEachKeyword = listOf(
            MessageType.SCHEMA_VALUE_TYPE_MISMATCH,
            MessageType.SCHEMA_VALUE_TOO_SMALL,
            MessageType.SCHEMA_ENUM_VALUE_NOT_ALLOWED
        )
        val schema = assertNotNull(KsonCore.parseSchema("{ type: string, minimum: 3, enum: [5] }").jsonSchema)
        assertEquals(errorOfEachKeyword, validationMessages(schema, "1").map { it.message.type })

        val propertySchema =
            assertNotNull(KsonCore.parseSchema("properties: { p: { type: string, minimum: 3, enum: [5] } }").jsonSchema)
        assertEquals(errorOfEachKeyword, validationMessages(propertySchema, "p: 1").map { it.message.type })
    }

    @Test
    fun testKeywordsComeInTheOrderOfTheDraftsReadersWhateverTheSchemasOrder() {
        val root = assertIs<JsonObjectSchema>(SchemaDocumentIndex(SchemaDocument(assertNotNull(KsonCore.parseToAst("""
            propertyNames: true
            dependencies: { a: {}, b: [a] }
            additionalItems: true
            items: [true]
            additionalProperties: true
            minimum: 1
            title: 'last in the schema'
        """.trimIndent()).ksonValue))).rootSchema)

        assertEquals(
            listOf(
                "Title", "Minimum", "PrefixItems", "Items", "AdditionalProperties", "DependentSchemas",
                "DependentRequired", "PropertyNames"
            ),
            root.keywords.map { it::class.simpleName }
        )
    }

    @Test
    fun testPropertiesThenPatternPropertiesThenAdditionalPropertiesAreReadInThatOrder() {
        val parsed = KsonCore.parseSchema("""
            additionalProperties: { type: 1 }
            patternProperties: { a: { type: 2 } }
            properties: { b: { type: 3 } }
        """.trimIndent())

        assertEquals(listOf(2, 1, 0), parsed.messages.map { it.location.start.line })
        assertEquals(
            listOf("Properties", "PatternProperties", "AdditionalProperties"),
            assertNotNull(parsed.jsonSchema).keywords.map { it::class.simpleName }
        )
    }

    @Test
    fun testOneOfLeavesOutABranchThatIsNoSchema() {
        val schema = assertNotNull(KsonCore.parseSchema("oneOf: [42, { type: string }]").jsonSchema)
        assertEquals(
            listOf(MessageType.SCHEMA_VALUE_TYPE_MISMATCH),
            validationMessages(schema, "1").map { it.message.type }
        )
    }

    @Test
    fun testAUnionWhoseBranchesAreAllNoSchemaRejectsEveryInstance() {
        val failures = mapOf(
            "anyOf" to MessageType.SCHEMA_ANY_OF_VALIDATION_FAILED,
            "oneOf" to MessageType.SCHEMA_ONE_OF_VALIDATION_FAILED
        )
        for ((keyword, failure) in failures) {
            val schema = assertNotNull(KsonCore.parseSchema($$"$$keyword: [42, { '$ref': '#/nope' }]").jsonSchema)
            for (document in listOf("{a: 1}", "[1, 2]", "1")) {
                assertEquals(
                    listOf(failure, MessageType.SCHEMA_SUB_SCHEMA_ERRORS),
                    validationMessages(schema, document).map { it.message.type },
                    "$keyword on $document"
                )
            }
        }
    }

    @Test
    fun testRootThatIsNoSchemaGivesNone() {
        assertNull(KsonCore.parseSchema("42").jsonSchema)
        assertNull(KsonCore.parseSchema($$"'$ref': '#/nope'").jsonSchema)
    }

    @Test
    fun testRefOnlyWithNoOtherProperties() {
        // Test that $ref alone works without errors
        assertValidObjectSchema(
            $$"""
            definitions:
              simpleType:
                type: string
                .
              .
            properties:
              myProperty:
                '$ref': '#/definitions/simpleType'
            """.trimIndent()
        )
    }
}
