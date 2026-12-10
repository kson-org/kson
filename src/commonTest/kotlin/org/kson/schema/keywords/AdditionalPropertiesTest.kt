package org.kson.schema.keywords

import org.kson.CoreCompileConfig
import org.kson.KsonCore
import org.kson.schema.JsonSchemaTest
import org.kson.parser.messages.MessageType.SCHEMA_ADDITIONAL_PROPERTIES_NOT_ALLOWED
import org.kson.parser.messages.MessageType.SCHEMA_ADDITIONAL_PROPERTY_SCHEMA_MISMATCH
import org.kson.parser.messages.MessageType.SCHEMA_OBJECT_OR_BOOLEAN
import org.kson.parser.messages.MessageType.SCHEMA_REF_RESOLUTION_FAILED
import org.kson.parser.messages.MessageType.SCHEMA_VALUE_TOO_LARGE
import org.kson.parser.messages.MessageType.SCHEMA_VALUE_TYPE_MISMATCH
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class AdditionalPropertiesTest : JsonSchemaTest {
    @Test
    fun testErrorMessageIncludesPropertyName() {
        val errors = assertKsonSchemaErrors(
            """
                {
                    "foo": 1,
                    "unknownProp": 2
                }
            """,
            """
                {
                    "properties": {
                        "foo": {}
                    },
                    "additionalProperties": false
                }
            """,
            listOf(SCHEMA_ADDITIONAL_PROPERTIES_NOT_ALLOWED)
        )

        assertEquals("Additional property 'unknownProp' is not allowed. Allowed properties: foo", errors[0].message.toString())
    }

    @Test
    fun testErrorMessageIncludesSchemaTitle() {
        val errors = assertKsonSchemaErrors(
            """
                {
                    "foo": 1,
                    "unknownProp": 2
                }
            """,
            """
                {
                    "title": "TaskModel",
                    "properties": {
                        "foo": {}
                    },
                    "additionalProperties": false
                }
            """,
            listOf(SCHEMA_ADDITIONAL_PROPERTIES_NOT_ALLOWED)
        )

        assertEquals("Additional property 'unknownProp' is not allowed in TaskModel. Allowed properties: foo", errors[0].message.toString())
    }

    @Test
    fun testErrorMessageListsAllowedPropertiesInSchemaOrder() {
        val errors = assertKsonSchemaErrors(
            """
                {
                    "unknownProp": 1
                }
            """,
            """
                {
                    "properties": {
                        "b": {},
                        "c": {},
                        "a": {}
                    },
                    "additionalProperties": false
                }
            """,
            listOf(SCHEMA_ADDITIONAL_PROPERTIES_NOT_ALLOWED)
        )

        assertEquals("Additional property 'unknownProp' is not allowed. Allowed properties: b, c, a", errors[0].message.toString())
    }

    @Test
    fun testErrorMessageOmitsAllowedPropertiesWhenNoneDeclared() {
        val errors = assertKsonSchemaErrors(
            """
                {
                    "unknownProp": 1
                }
            """,
            """
                {
                    "additionalProperties": false
                }
            """,
            listOf(SCHEMA_ADDITIONAL_PROPERTIES_NOT_ALLOWED)
        )

        assertEquals("Additional property 'unknownProp' is not allowed", errors[0].message.toString())
    }

    @Test
    fun testErrorMessageListsPatternsWhenNoNamedProperties() {
        val errors = assertKsonSchemaErrors(
            """
                {
                    "x-foo": 1,
                    "unknownProp": 2
                }
            """,
            """
                {
                    "title": "TaskModel",
                    "patternProperties": {
                        "^x-": {}
                    },
                    "additionalProperties": false
                }
            """,
            listOf(SCHEMA_ADDITIONAL_PROPERTIES_NOT_ALLOWED)
        )

        assertEquals("Additional property 'unknownProp' is not allowed in TaskModel. Property names must match '^x-'", errors[0].message.toString())
    }

    @Test
    fun testErrorMessageListsNamesAndPatterns() {
        val errors = assertKsonSchemaErrors(
            """
                {
                    "foo": 1,
                    "x-foo": 2,
                    "unknownProp": 3
                }
            """,
            """
                {
                    "properties": {
                        "foo": {}
                    },
                    "patternProperties": {
                        "^x-": {},
                        "^y-": {}
                    },
                    "additionalProperties": false
                }
            """,
            listOf(SCHEMA_ADDITIONAL_PROPERTIES_NOT_ALLOWED)
        )

        assertEquals("Additional property 'unknownProp' is not allowed. Allowed properties: foo, or names matching '^x-' or '^y-'", errors[0].message.toString())
    }

    @Test
    fun testSchemaValidatorEmitsContextualError() {
        val errors = assertKsonSchemaErrors(
            """
                metadata:
                  integration: SNOWFLAKE
            """,
            """
                properties:
                  metadata:
                    type: object
                    additionalProperties:
                      title: MetadataModel
                      type: object
                      .
                    .
                  .
            """,
            listOf(
                SCHEMA_ADDITIONAL_PROPERTY_SCHEMA_MISMATCH,
                SCHEMA_VALUE_TYPE_MISMATCH
            )
        )

        assertEquals("Property 'integration' must conform to 'MetadataModel'", errors[0].message.toString())
        assertEquals("Expected one of: object, but got: string", errors[1].message.toString())
    }

    @Test
    fun testSchemaValidatorWithoutTitleUsesDefault() {
        val errors = assertKsonSchemaErrors(
            """
                metadata:
                  integration: SNOWFLAKE
            """,
            """
                properties:
                  metadata:
                    type: object
                    additionalProperties:
                      type: object
                      .
                    .
                  .
            """,
            listOf(
                SCHEMA_ADDITIONAL_PROPERTY_SCHEMA_MISMATCH,
                SCHEMA_VALUE_TYPE_MISMATCH
            )
        )

        assertEquals("Property 'integration' must conform to 'JSON Object Schema'", errors[0].message.toString())
        assertEquals("Expected one of: object, but got: string", errors[1].message.toString())
    }

    @Test
    fun testCombinatorUsesRefShortNames() {
        // Two lone `$ref`s to untitled `$defs` entries — the combinator description should name them
        // by the last JSON Pointer token (e.g. "TaskGroupModel") rather than the raw ref string.
        // Both branches fail the same way (string is not an object); `OneOf`'s universal-message
        // collapsing and `MessageSink`'s (location, message) dedup each yield a single
        // `SCHEMA_VALUE_TYPE_MISMATCH` in the final list.
        for ((keyword, prefix) in listOf("oneOf" to "one of", "anyOf" to "any of", "allOf" to "all of")) {
            val errors = assertKsonSchemaErrors(
                """
                    task_a: "oops, should be an object"
                """,
                """
                    {
                        "additionalProperties": {
                            "$keyword": [
                                {"${'$'}ref": "#/${'$'}defs/TaskGroupModel"},
                                {"${'$'}ref": "#/${'$'}defs/TaskModel"}
                            ]
                        },
                        "${'$'}defs": {
                            "TaskGroupModel": {"type": "object"},
                            "TaskModel": {"type": "object"}
                        }
                    }
                """,
                listOf(
                    SCHEMA_ADDITIONAL_PROPERTY_SCHEMA_MISMATCH,
                    SCHEMA_VALUE_TYPE_MISMATCH
                )
            )

            assertEquals(
                "Property 'task_a' must conform to '$prefix: TaskGroupModel, TaskModel'",
                errors[0].message.toString()
            )
        }
    }

    @Test
    fun testOneOfMixesTitledAndUntitledBranches() {
        // When one branch has a title and another is a lone ref, we use the title for the titled
        // branch and the pointer tail for the ref — each branch's best available short name.
        val errors = assertKsonSchemaErrors(
            """
                task_a: "oops, should be an object"
            """,
            """
                {
                    "additionalProperties": {
                        "oneOf": [
                            {"title": "NamedModel", "type": "object"},
                            {"${'$'}ref": "#/${'$'}defs/TaskModel"}
                        ]
                    },
                    "${'$'}defs": {
                        "TaskModel": {"type": "object"}
                    }
                }
            """,
            listOf(
                SCHEMA_ADDITIONAL_PROPERTY_SCHEMA_MISMATCH,
                SCHEMA_VALUE_TYPE_MISMATCH
            )
        )

        assertEquals(
            "Property 'task_a' must conform to 'one of: NamedModel, TaskModel'",
            errors[0].message.toString()
        )
    }

    @Test
    fun testCombinatorWithAnonymousBranchFallsBackToGeneric() {
        // Strict all-or-nothing: an anonymous branch (no title, no ref) poisons the combinator
        // description, so we fall back to the generic "JSON Object Schema" rather than emit a
        // partial list that invites the reader to assume those are the only allowed shapes.
        for (keyword in listOf("oneOf", "anyOf", "allOf")) {
            val errors = assertKsonSchemaErrors(
                """
                    task_a: "oops, should be an object"
                """,
                """
                    {
                        "additionalProperties": {
                            "$keyword": [
                                {"${'$'}ref": "#/${'$'}defs/TaskModel"},
                                {"type": "object", "properties": {"foo": {}}}
                            ]
                        },
                        "${'$'}defs": {
                            "TaskModel": {"type": "object"}
                        }
                    }
                """,
                listOf(
                    SCHEMA_ADDITIONAL_PROPERTY_SCHEMA_MISMATCH,
                    SCHEMA_VALUE_TYPE_MISMATCH
                )
            )

            assertEquals(
                "Property 'task_a' must conform to 'JSON Object Schema'",
                errors[0].message.toString()
            )
        }
    }

    @Test
    fun testRefShortNameIsPercentDecoded() {
        // `%7E0` is `~0` percent-encoded, which the pointer reads as `~`
        val errors = assertKsonSchemaErrors(
            """
                task_a: "oops, should be an object"
            """,
            $$"""
                {
                    "additionalProperties": {
                        "oneOf": [
                            {"$ref": "#/$defs/a%7E0b"},
                            {"$ref": "#/$defs/Other"}
                        ]
                    },
                    "$defs": {
                        "a~b": {"type": "object"},
                        "Other": {"type": "object"}
                    }
                }
            """,
            listOf(
                SCHEMA_ADDITIONAL_PROPERTY_SCHEMA_MISMATCH,
                SCHEMA_VALUE_TYPE_MISMATCH
            )
        )

        assertEquals(
            "Property 'task_a' must conform to 'one of: a~b, Other'",
            errors[0].message.toString()
        )
    }

    @Test
    fun testLoneRefPrefersTargetTitleOverPointerTail() {
        // When the ref's target declares its own `title`, that title wins over the pointer tail —
        // a target that names itself should be trusted over a name scraped from the pointer.
        val errors = assertKsonSchemaErrors(
            """
                task_a: "oops, should be an object"
            """,
            """
                {
                    "additionalProperties": {
                        "oneOf": [
                            {"${'$'}ref": "#/${'$'}defs/task_group"},
                            {"${'$'}ref": "#/${'$'}defs/task"}
                        ]
                    },
                    "${'$'}defs": {
                        "task_group": {"title": "TaskGroupModel", "type": "object"},
                        "task":       {"title": "TaskModel",      "type": "object"}
                    }
                }
            """,
            listOf(
                SCHEMA_ADDITIONAL_PROPERTY_SCHEMA_MISMATCH,
                SCHEMA_VALUE_TYPE_MISMATCH
            )
        )

        assertEquals(
            "Property 'task_a' must conform to 'one of: TaskGroupModel, TaskModel'",
            errors[0].message.toString()
        )
    }

    @Test
    fun testLoneRefOutsideCombinatorUsesTargetTitle() {
        // A lone `$ref` sitting directly under `additionalProperties` (no `oneOf`/`anyOf`/`allOf` wrapper)
        // should still get the nice short name — the target declares `title: TaskModel`, so that wins.
        val errors = assertKsonSchemaErrors(
            """
                task_a: "oops, should be an object"
            """,
            """
                {
                    "additionalProperties": {"${'$'}ref": "#/${'$'}defs/task"},
                    "${'$'}defs": {
                        "task": {"title": "TaskModel", "type": "object"}
                    }
                }
            """,
            listOf(
                SCHEMA_ADDITIONAL_PROPERTY_SCHEMA_MISMATCH,
                SCHEMA_VALUE_TYPE_MISMATCH
            )
        )

        assertEquals("Property 'task_a' must conform to 'TaskModel'", errors[0].message.toString())
    }

    @Test
    fun testLoneRefOutsideCombinatorFallsBackToPointerTail() {
        // Target has no `title`, so we fall back to the last JSON Pointer token ("TaskModel") rather
        // than exposing the raw ref string.
        val errors = assertKsonSchemaErrors(
            """
                task_a: "oops, should be an object"
            """,
            """
                {
                    "additionalProperties": {"${'$'}ref": "#/${'$'}defs/TaskModel"},
                    "${'$'}defs": {
                        "TaskModel": {"type": "object"}
                    }
                }
            """,
            listOf(
                SCHEMA_ADDITIONAL_PROPERTY_SCHEMA_MISMATCH,
                SCHEMA_VALUE_TYPE_MISMATCH
            )
        )

        assertEquals("Property 'task_a' must conform to 'TaskModel'", errors[0].message.toString())
    }

    @Test
    fun testExplicitDescriptionWinsOverCombinatorSynthesis() {
        // If the outer schema declares its own `description`, that should be used verbatim —
        // synthesis only kicks in when neither `description` nor `title` is set.
        val errors = assertKsonSchemaErrors(
            """
                task_a: "oops, should be an object"
            """,
            """
                {
                    "additionalProperties": {
                        "description": "A hand-written explanation",
                        "oneOf": [
                            {"${'$'}ref": "#/${'$'}defs/TaskGroupModel"},
                            {"${'$'}ref": "#/${'$'}defs/TaskModel"}
                        ]
                    },
                    "${'$'}defs": {
                        "TaskGroupModel": {"type": "object"},
                        "TaskModel": {"type": "object"}
                    }
                }
            """,
            listOf(
                SCHEMA_ADDITIONAL_PROPERTY_SCHEMA_MISMATCH,
                SCHEMA_VALUE_TYPE_MISMATCH
            )
        )

        assertEquals(
            "Property 'task_a' must conform to 'A hand-written explanation'",
            errors[0].message.toString()
        )
    }

    @Test
    fun testCombinatorAlongsideOtherValidatorsFallsBackToGeneric() {
        // `synthesizeDescription`'s `singleOrNull()` guard: when the schema carries a `oneOf` *plus*
        // another validator (here, `minProperties`), we don't try to name the combinator — the shape
        // isn't a lone combinator, so we fall through to the generic description.
        val errors = assertKsonSchemaErrors(
            """
                task_a: "oops, should be an object"
            """,
            """
                {
                    "additionalProperties": {
                        "minProperties": 1,
                        "oneOf": [
                            {"${'$'}ref": "#/${'$'}defs/TaskGroupModel"},
                            {"${'$'}ref": "#/${'$'}defs/TaskModel"}
                        ]
                    },
                    "${'$'}defs": {
                        "TaskGroupModel": {"type": "object"},
                        "TaskModel": {"type": "object"}
                    }
                }
            """,
            listOf(
                SCHEMA_ADDITIONAL_PROPERTY_SCHEMA_MISMATCH,
                SCHEMA_VALUE_TYPE_MISMATCH
            )
        )

        assertEquals(
            "Property 'task_a' must conform to 'JSON Object Schema'",
            errors[0].message.toString()
        )
    }

    @Test
    fun testCombinatorBesideACommentADefaultAndDefinitionsIsStillNamed() {
        val errors = assertKsonSchemaErrors(
            """
                task_a: "oops, should be an object"
            """,
            $$"""
                {
                    "additionalProperties": {
                        "$comment": "a task or a group of them",
                        "default": {},
                        "definitions": {"unused": {}},
                        "oneOf": [
                            {"$ref": "#/$defs/TaskGroupModel"},
                            {"$ref": "#/$defs/TaskModel"}
                        ]
                    },
                    "$defs": {
                        "TaskGroupModel": {"type": "object"},
                        "TaskModel": {"type": "object"}
                    }
                }
            """,
            listOf(
                SCHEMA_ADDITIONAL_PROPERTY_SCHEMA_MISMATCH,
                SCHEMA_VALUE_TYPE_MISMATCH
            )
        )

        assertEquals(
            "Property 'task_a' must conform to 'one of: TaskGroupModel, TaskModel'",
            errors[0].message.toString()
        )
    }

    @Test
    fun testCombinatorBesideAKeywordThatConstrainsNothingIsStillNamed() {
        // a keyword holding what is not a schema is not given, so the `oneOf` is still the only keyword of its schema
        val errorTypes = mapOf(
            "42" to SCHEMA_OBJECT_OR_BOOLEAN,
            $$"""{"$ref": "#/nope"}""" to SCHEMA_REF_RESOLUTION_FAILED
        )
        for (keyword in listOf("not", "contains", "propertyNames", "additionalProperties", "items", "if")) {
            for ((notASchema, errorType) in errorTypes) {
                val errors = validateAgainstSchemaWithErrors(
                    """
                        task_a: "oops, should be an object"
                    """,
                    $$"""
                        {
                            "additionalProperties": {
                                "$$keyword": $$notASchema,
                                "oneOf": [
                                    {"$ref": "#/$defs/TaskGroupModel"},
                                    {"$ref": "#/$defs/TaskModel"}
                                ]
                            },
                            "$defs": {
                                "TaskGroupModel": {"type": "object"},
                                "TaskModel": {"type": "object"}
                            }
                        }
                    """,
                    listOf(errorType)
                )

                assertEquals(
                    "Property 'task_a' must conform to 'one of: TaskGroupModel, TaskModel'",
                    errors[0].message.toString(),
                    "$keyword: $notASchema"
                )
            }
        }
    }

    @Test
    fun testSchemaValidatorPassesValidProperties() {
        assertKsonEnforcesSchema(
            """
                metadata:
                  integration:
                    name: snowflake
            """,
            """
                properties:
                  metadata:
                    type: object
                    additionalProperties:
                      type: object
                      .
                    .
                  .
            """,
            true
        )
    }

    @Test
    fun testPropertiesThenPatternPropertiesThenAdditionalPropertiesReportInThatOrder() {
        val errors = assertKsonSchemaErrors(
            """
                extra: 1
                pattern_b: 2
                named: 3
                pattern_a: 4
            """.trimIndent(),
            """
                additionalProperties: { type: boolean }
                patternProperties: { '^pattern_': { type: string }, '_a$': { maximum: 0 } }
                properties: { named: { type: string } }
            """.trimIndent(),
            listOf(
                SCHEMA_VALUE_TYPE_MISMATCH,
                SCHEMA_VALUE_TYPE_MISMATCH,
                SCHEMA_VALUE_TYPE_MISMATCH,
                SCHEMA_VALUE_TOO_LARGE,
                SCHEMA_ADDITIONAL_PROPERTY_SCHEMA_MISMATCH,
                SCHEMA_VALUE_TYPE_MISMATCH
            )
        )
        assertEquals(listOf(2, 1, 3, 3, 0, 0), errors.map { it.location.start.line })
    }

    @Test
    fun testAPropertyMatchedByAnEntryThatIsNoSchemaIsNotAdditional() {
        val parsed = KsonCore.parseSchema(
            "{ properties: { named: 42 }, patternProperties: { '^p': 43 }, additionalProperties: false }"
        )
        val schema = assertNotNull(parsed.jsonSchema)
        val messages = KsonCore.parseToAst("{ named: 1, p: 2, other: 3 }", CoreCompileConfig(schemaJson = schema)).messages
        assertEquals(listOf(SCHEMA_ADDITIONAL_PROPERTIES_NOT_ALLOWED), messages.map { it.message.type })
        val message = messages.single().message.toString()
        listOf("other", "named", "^p").forEach { assertContains(message, it) }
    }
}
