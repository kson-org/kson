package org.kson.schema.keywords

import org.kson.KsonCore
import org.kson.parser.MessageSink
import org.kson.schema.JsonObjectSchema
import org.kson.schema.JsonSchemaTest
import org.kson.schema.ValidationContext
import org.kson.parser.messages.MessageType.SCHEMA_ADDITIONAL_PROPERTY_SCHEMA_MISMATCH
import org.kson.parser.messages.MessageType.SCHEMA_VALUE_TYPE_MISMATCH
import org.kson.validation.SourceContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

class TypeTest : JsonSchemaTest {
    @Test
    fun testErrorMessageIncludesPropertyName() {
        val errors = assertKsonSchemaErrors(
            """
                name: test
                value: hello
            """.trimIndent(),
            """
                properties:
                  name:
                    type: string
                    .
                  value:
                    type: number
                    .
                  .
            """.trimIndent(),
            listOf(SCHEMA_VALUE_TYPE_MISMATCH)
        )

        assertEquals("Property 'value': Expected one of: number, but got: string", errors[0].message.toString())
    }

    @Test
    fun testErrorMessageWithoutPropertyName() {
        val errors = assertKsonSchemaErrors(
            """
                hello
            """.trimIndent(),
            """
                type: number
            """.trimIndent(),
            listOf(SCHEMA_VALUE_TYPE_MISMATCH)
        )

        assertEquals("Expected one of: number, but got: string", errors[0].message.toString())
    }

    @Test
    fun testErrorMessageThroughRefHasNoPropertyName() {
        val errors = assertKsonSchemaErrors(
            "name: 1",
            $$"""
                properties: { name: { '$ref': '#/$defs/Name' } }
                '$defs': { Name: { type: string } }
            """.trimIndent(),
            listOf(SCHEMA_VALUE_TYPE_MISMATCH)
        )

        assertEquals("Expected one of: string, but got: integer", errors[0].message.toString())
    }

    @Test
    fun testErrorMessageThroughRefToPropertySchemaHasNoPropertyName() {
        val errors = assertKsonSchemaErrors(
            """
                foo: 1
                bar: 2
            """.trimIndent(),
            $$"properties: { foo: { type: string }, bar: { '$ref': '#/properties/foo' } }",
            listOf(SCHEMA_VALUE_TYPE_MISMATCH, SCHEMA_VALUE_TYPE_MISMATCH)
        )

        assertEquals(
            listOf(
                "Property 'foo': Expected one of: string, but got: integer",
                "Expected one of: string, but got: integer"
            ),
            errors.map { it.message.toString() }
        )
    }

    @Test
    fun testErrorMessageForPatternPropertiesHasNoPropertyName() {
        val errors = assertKsonSchemaErrors(
            "a: 1",
            "patternProperties: { '^a': { type: string } }",
            listOf(SCHEMA_VALUE_TYPE_MISMATCH)
        )

        assertEquals("Expected one of: string, but got: integer", errors[0].message.toString())
    }

    @Test
    fun testErrorMessageForAdditionalPropertiesHasNoPropertyName() {
        val errors = assertKsonSchemaErrors(
            "a: 1",
            "additionalProperties: { type: string }",
            listOf(SCHEMA_ADDITIONAL_PROPERTY_SCHEMA_MISMATCH, SCHEMA_VALUE_TYPE_MISMATCH)
        )

        assertEquals(
            listOf(
                "Property 'a' must conform to 'JSON Object Schema'",
                "Expected one of: string, but got: integer"
            ),
            errors.map { it.message.toString() }
        )
    }

    @Test
    fun testErrorMessageInAllOfOfPropertyHasNoPropertyName() {
        val errors = assertKsonSchemaErrors(
            "a: 1",
            "properties: { a: { allOf: [ { type: string } ] } }",
            listOf(SCHEMA_VALUE_TYPE_MISMATCH)
        )

        assertEquals("Expected one of: string, but got: integer", errors[0].message.toString())
    }

    @Test
    fun testErrorMessageForNestedPropertyNamesOnlyThatProperty() {
        val errors = assertKsonSchemaErrors(
            """
                a:
                  b: 1
            """.trimIndent(),
            "properties: { a: { properties: { b: { type: string } } } }",
            listOf(SCHEMA_VALUE_TYPE_MISMATCH)
        )

        assertEquals("Property 'b': Expected one of: string, but got: integer", errors[0].message.toString())
    }

    @Test
    fun testSchemaNamesPropertyOnlyWhenValidatedAsItsValue() {
        val schema = assertIs<JsonObjectSchema>(assertValidSchema("type: string"))
        val value = assertNotNull(KsonCore.parseToAst("1").ksonValue)

        fun errorMessages(propertyName: String?): List<String> {
            val messageSink = MessageSink()
            if (propertyName == null) {
                schema.validate(value, messageSink, SourceContext())
            } else {
                schema.validate(value, messageSink, ValidationContext(SourceContext(), propertyName))
            }
            return messageSink.loggedMessages().map { it.message.toString() }
        }

        assertEquals(
            listOf("Property 'a': Expected one of: string, but got: integer"),
            errorMessages(propertyName = "a")
        )
        assertEquals(
            listOf("Expected one of: string, but got: integer"),
            errorMessages(propertyName = null)
        )
    }

    @Test
    fun testIntegerMatchesAnyNumberWithZeroFractionalPart() {
        // JSON Schema's integer is "any number with a zero fractional part", however the number is written
        for (integer in listOf("100", "1.0", "1e2", "1E2", "-1e2", "1.0e1", "1.5e1", "12.30e1", "0.05e2", "1e+2", "0e-5")) {
            assertKsonEnforcesSchema(integer, "type: integer", true, "$integer should be an integer")
        }
    }

    @Test
    fun testIntegerRejectsNonZeroFractionalPart() {
        for (nonInteger in listOf("1.5", "1e-1", "1.25e1", "-1.5e0", "5e-324")) {
            assertKsonEnforcesSchema(nonInteger, "type: integer", false, "$nonInteger should not be an integer")
        }
    }

    @Test
    fun testIntegerCheckIsExactBeyondDoublePrecision() {
        // as a Double this is exactly 1.0, but its fractional part is not zero
        assertKsonEnforcesSchema("1.0000000000000001", "type: integer", false)
    }

    @Test
    fun testIntegerBeyondLongRangeIsAnInteger() {
        assertKsonEnforcesSchema("1e400", "type: integer", true)
        assertKsonEnforcesSchema("-1e400", "type: integer", true)
    }
}
