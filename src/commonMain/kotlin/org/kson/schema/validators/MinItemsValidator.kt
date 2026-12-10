package org.kson.schema.validators

import org.kson.value.KsonValue
import org.kson.value.KsonList
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.JsonSchemaValidator
import org.kson.schema.ValidationContext
import org.kson.validation.ValidationMode

internal class MinItemsValidator(private val minItems: Long) : JsonSchemaValidator {
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue as? KsonList ?: return
        // a half-typed array hasn't reached its minimum yet — incompleteness, not a contradiction
        if (context.sourceContext.mode == ValidationMode.PARTIAL) return
        val actualNumItems = node.elements.size
        if (actualNumItems < minItems) {
            messageSink.error(
                node.location,
                MessageType.SCHEMA_ARRAY_TOO_SHORT.create(minItems.toString(), actualNumItems.toString())
            )
        }
    }
}
