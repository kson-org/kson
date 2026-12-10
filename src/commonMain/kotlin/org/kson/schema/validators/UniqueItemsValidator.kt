package org.kson.schema.validators

import org.kson.value.KsonList
import org.kson.value.KsonValue
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.JsonSchemaValidator
import org.kson.schema.ValidationContext

internal class UniqueItemsValidator(private val uniqueItems: Boolean) : JsonSchemaValidator {
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue as? KsonList ?: return
        if (uniqueItems && !areItemsUnique(node.elements)) {
            messageSink.error(node.location, MessageType.SCHEMA_ARRAY_ITEMS_NOT_UNIQUE.create())
        }
    }

    /**
     * Check if all items in a list are unique using JSON Schema equality semantics.
     */
    private fun areItemsUnique(elements: List<KsonValue>): Boolean {
        val seen = mutableSetOf<KsonValue>()
        for (element in elements) {
            if (!seen.add(element)) {
                return false
            }
        }
        return true
    }
}
