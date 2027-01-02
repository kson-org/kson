package org.kson.schema.keywords

import org.kson.value.KsonValue
import org.kson.value.KsonNumber
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.ValidationContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

internal class MultipleOf(private val multipleOf: Double) : Assertion {
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue as? KsonNumber ?: return
        val number = node.value.asDouble
        if (multipleOf != 0.0) {
            val remainder = number % multipleOf
            val epsilon = MAX_ROUNDING_ERROR * max(abs(number), abs(multipleOf))
            // `%` keeps the dividend's sign, so a true multiple can leave a remainder near 0 or near ±multipleOf
            if (abs(remainder) > epsilon && abs(abs(remainder) - abs(multipleOf)) > epsilon) {
                messageSink.error(
                    node.location,
                    MessageType.SCHEMA_VALUE_MUST_BE_MULTIPLE_OF.create(multipleOf.toString())
                )
            }
        }
    }
}

/**
 * The most that rounding can move a true multiple's remainder, relative to the size of the number.  Storing a value as
 * a [Double] is off by up to 2^-53 of its size, and both the number and `multipleOf` are rounded this way.
 */
private val MAX_ROUNDING_ERROR = 2.0.pow(-52)
