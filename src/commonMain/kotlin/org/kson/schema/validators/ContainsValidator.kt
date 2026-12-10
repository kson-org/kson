package org.kson.schema.validators

import org.kson.value.KsonValue
import org.kson.value.KsonList
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.ValidationContext
import org.kson.schema.JsonSchema
import org.kson.validation.ValidationMode

/**
 * The `contains` keyword: at least one item of an array must be valid by [schema].
 */
internal class ContainsValidator(val schema: JsonSchema) : Applicator {

    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue as? KsonList ?: return
        // a half-typed array may not contain the required element yet — incompleteness, not a contradiction
        if (context.sourceContext.mode == ValidationMode.PARTIAL) return
        val foundMatchingElement = node.elements.any { element ->
            val containsMessageSink = MessageSink()
            schema.validate(element, containsMessageSink)
            !containsMessageSink.hasMessages()
        }
        if (!foundMatchingElement) {
            messageSink.error(node.location, MessageType.SCHEMA_CONTAINS_VALIDATION_FAILED.create())
        }
    }
}
