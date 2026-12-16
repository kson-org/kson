package org.kson.schema.validators

import org.kson.schema.JsonSchemaTest
import org.kson.parser.messages.MessageType.SCHEMA_VALUE_TYPE_MISMATCH
import kotlin.test.Test
import kotlin.test.assertEquals

class TypeValidatorTest : JsonSchemaTest {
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
