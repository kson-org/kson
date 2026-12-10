package org.kson.schema.validators

import org.kson.value.KsonValue
import org.kson.schema.asObjectInstance
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.JsonSchemaValidator
import org.kson.schema.ValidationContext
import org.kson.validation.ValidationMode

internal class MinPropertiesValidator(private val minProperties: Long) : JsonSchemaValidator {
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue.asObjectInstance() ?: return
        // a half-typed object hasn't reached its minimum yet — incompleteness, not a contradiction
        if (context.sourceContext.mode == ValidationMode.PARTIAL) return
        val actualNumProperties = node.propertyMap.size
        if (actualNumProperties < minProperties) {
            messageSink.error(
                node.location,
                MessageType.SCHEMA_OBJECT_TOO_FEW_PROPERTIES.create(minProperties.toString(), actualNumProperties.toString())
            )
        }
    }
}
