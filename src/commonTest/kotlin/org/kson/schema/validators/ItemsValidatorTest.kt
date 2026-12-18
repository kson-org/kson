package org.kson.schema.validators

import org.kson.KsonCore
import org.kson.parser.LoggedMessage
import org.kson.schema.JsonSchemaTest
import org.kson.parser.messages.MessageType.SCHEMA_REF_RESOLUTION_FAILED
import org.kson.parser.messages.MessageType.SCHEMA_VALUE_TYPE_MISMATCH
import org.kson.value.KsonList
import kotlin.test.assertIs
import org.kson.parser.messages.MessageType.SCHEMA_ADDITIONAL_ITEMS_NOT_ALLOWED
import kotlin.test.Test
import kotlin.test.assertEquals

class ItemsValidatorTest : JsonSchemaTest {
    private val tupleWithDanglingRefFirst = $$"""[{ "$ref": "#/missing" }, { "type": "string" }]"""

    /** Validates [document] against [schema], expecting only the schema's unresolved-`$ref` error */
    private fun validateBySchemaWithUnresolvedRef(document: String, schema: String): List<LoggedMessage> =
        validateAgainstSchemaWithErrors(document, schema, listOf(SCHEMA_REF_RESOLUTION_FAILED))

    @Test
    fun testItemsAfterADanglingRefKeepTheirPositions() {
        val schema = """{ "items": $tupleWithDanglingRefFirst }"""
        assertEquals(emptyList(), validateBySchemaWithUnresolvedRef("""[1, "x"]""", schema))

        val secondItemNotAString = """["x", 1]"""
        val messages = validateBySchemaWithUnresolvedRef(secondItemNotAString, schema)
        assertEquals(listOf(SCHEMA_VALUE_TYPE_MISMATCH), messages.map { it.message.type })
        val secondItem = assertIs<KsonList>(KsonCore.parseToAst(secondItemNotAString).ksonValue).elements[1]
        assertEquals(secondItem.location, messages.single().location)
    }

    @Test
    fun testAdditionalItemsCountsADanglingRefEntry() {
        val schema = """{ "items": $tupleWithDanglingRefFirst, "additionalItems": false }"""
        assertEquals(emptyList(), validateBySchemaWithUnresolvedRef("""[1, "x"]""", schema))

        val messages = validateBySchemaWithUnresolvedRef("""[1, "x", 2]""", schema)
        assertEquals(listOf(SCHEMA_ADDITIONAL_ITEMS_NOT_ALLOWED), messages.map { it.message.type })
        assertEquals("Expected at most 2 items, but found 3", messages.single().message.toString())
    }

    @Test
    fun testAdditionalItemsErrorIncludesCounts() {
        val errors = assertKsonSchemaErrors(
            """
                {
                    "tuple": [1, 2, 3, 4, 5]
                }
            """,
            """
                {
                    "properties": {
                        "tuple": {
                            "items": [
                                { "type": "number" },
                                { "type": "number" },
                                { "type": "number" }
                            ],
                            "additionalItems": false
                        }
                    }
                }
            """,
            listOf(SCHEMA_ADDITIONAL_ITEMS_NOT_ALLOWED)
        )

        assertEquals("Expected at most 3 items, but found 5", errors[0].message.toString())
    }

    @Test
    fun testAdditionalItemsAllowedProducesNoError() {
        assertKsonEnforcesSchema(
            """
                {
                    "tuple": [1, 2, 3]
                }
            """,
            """
                {
                    "properties": {
                        "tuple": {
                            "items": [
                                { "type": "number" },
                                { "type": "number" },
                                { "type": "number" }
                            ],
                            "additionalItems": false
                        }
                    }
                }
            """,
            true
        )
    }

    @Test
    fun testLeadingItemsReportBeforeTheItemsAfterThem() {
        val errors = assertKsonSchemaErrors(
            "[1, 2, 3, x]",
            "{ additionalItems: { type: string }, items: [{ type: string }, { type: string }] }",
            listOf(SCHEMA_VALUE_TYPE_MISMATCH, SCHEMA_VALUE_TYPE_MISMATCH, SCHEMA_VALUE_TYPE_MISMATCH)
        )
        assertEquals(listOf(1, 4, 7), errors.map { it.location.start.column })
    }

    @Test
    fun testAdditionalItemsBesideASingleItemsSchemaAppliesToNothing() {
        assertKsonEnforcesSchema("[1, 2]", "{ items: { type: number }, additionalItems: false }", true)
    }

    @Test
    fun testAdditionalItemsWithoutItemsIsNotRead() {
        assertKsonEnforcesSchema("[1, 2]", "{ additionalItems: 42 }", true)
    }
}
