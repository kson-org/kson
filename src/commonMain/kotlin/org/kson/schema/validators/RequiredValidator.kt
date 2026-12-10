package org.kson.schema.validators

import org.kson.value.KsonValue
import org.kson.schema.asObjectInstance
import org.kson.value.KsonString
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.JsonSchemaValidator
import org.kson.schema.ValidationContext
import org.kson.validation.ValidationMode

internal class RequiredValidator(internal val required: List<KsonString>) : JsonSchemaValidator {
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue.asObjectInstance() ?: return
        // a not-yet-typed required property is mere incompleteness, never a contradiction
        if (context.sourceContext.mode == ValidationMode.PARTIAL) return
        val propertyNames = node.propertyMap.keys
        val missingProperties = required.filter { !propertyNames.contains(it.value) }
        if (missingProperties.isNotEmpty()) {
            val missingPropertyNames = missingProperties.joinToString(", ") { it.value }
            messageSink.error(
                node.location.trimToFirstLine(),
                MessageType.SCHEMA_REQUIRED_PROPERTY_MISSING.create(missingPropertyNames)
            )
        }
    }
}
