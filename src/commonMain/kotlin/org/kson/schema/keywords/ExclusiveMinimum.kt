package org.kson.schema.keywords

import org.kson.value.KsonValue
import org.kson.value.KsonNumber
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.ValidationContext

internal class ExclusiveMinimum(private val exclusiveMinimum: Double) : Assertion {
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue as? KsonNumber ?: return
        val number = node.value.asDouble
        if (number <= exclusiveMinimum) {
            messageSink.error(node.location, MessageType.SCHEMA_VALUE_TOO_SMALL_EXCLUSIVE.create(exclusiveMinimum.toString()))
        }
    }
}
