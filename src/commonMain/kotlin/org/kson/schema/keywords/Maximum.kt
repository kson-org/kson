package org.kson.schema.keywords

import org.kson.value.KsonValue
import org.kson.value.KsonNumber
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.ValidationContext

internal class Maximum(private val maximum: Double) : Assertion {
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue as? KsonNumber ?: return
        val number = node.value.asDouble
        if (number > maximum) {
            messageSink.error(node.location, MessageType.SCHEMA_VALUE_TOO_LARGE.create(maximum.toString()))
        }
    }
}
