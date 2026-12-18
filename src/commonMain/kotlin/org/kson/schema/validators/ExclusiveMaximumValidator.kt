package org.kson.schema.validators

import org.kson.value.KsonValue
import org.kson.value.KsonNumber
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.JsonSchemaValidator
import org.kson.schema.ValidationContext

internal class ExclusiveMaximumValidator(private val exclusiveMaximum: Double) : JsonSchemaValidator {
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue as? KsonNumber ?: return
        val number = node.value.asDouble
        if (number >= exclusiveMaximum) {
            messageSink.error(node.location, MessageType.SCHEMA_VALUE_TOO_LARGE_EXCLUSIVE.create(exclusiveMaximum.toString()))
        }
    }
}
