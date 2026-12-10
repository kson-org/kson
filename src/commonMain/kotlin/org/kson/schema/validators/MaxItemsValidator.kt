package org.kson.schema.validators

import org.kson.value.KsonValue
import org.kson.value.KsonList
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.JsonSchemaValidator
import org.kson.schema.ValidationContext

internal class MaxItemsValidator(private val maxItems: Long) : JsonSchemaValidator {
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue as? KsonList ?: return
        val actualNumItems = node.elements.size
        if (actualNumItems > maxItems) {
            messageSink.error(
                node.location,
                MessageType.SCHEMA_ARRAY_TOO_LONG.create(maxItems.toString(), actualNumItems.toString())
            )
        }
    }
}
