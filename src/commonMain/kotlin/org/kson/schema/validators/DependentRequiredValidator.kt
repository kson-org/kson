package org.kson.schema.validators

import org.kson.value.KsonValue
import org.kson.schema.asObjectInstance
import org.kson.value.KsonString
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.JsonSchemaValidator
import org.kson.schema.ValidationContext
import org.kson.validation.ValidationMode

/**
 * The `dependentRequired` keyword: an object that has a property named in [byProperty] must also have the properties
 * listed under that name.
 */
internal class DependentRequiredValidator(val byProperty: Map<String, Set<KsonString>>) : JsonSchemaValidator {
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue.asObjectInstance() ?: return
        // a not-yet-typed required dependency is mere incompleteness, never a contradiction
        if (context.sourceContext.mode == ValidationMode.PARTIAL) return
        val properties = node.propertyMap
        byProperty.forEach { (name, required) ->
            val requiredByName = properties[name]?.propName ?: return@forEach
            required.forEach {
                if (!properties.containsKey(it.value)) {
                    messageSink.error(requiredByName.location,
                        MessageType.SCHEMA_MISSING_REQUIRED_DEPENDENCIES.create(requiredByName.value, it.value))
                }
            }
        }
    }
}
