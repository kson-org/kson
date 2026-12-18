package org.kson.schema.validators

import org.kson.value.KsonValue
import org.kson.schema.asObjectInstance
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.JsonSchemaValidator
import org.kson.schema.ValidationContext
import org.kson.schema.JsonSchema

/**
 * The `dependentSchemas` keyword: an object that has a property named in [byProperty] must also be valid by the schema
 * under that name.
 */
internal class DependentSchemasValidator(val byProperty: Map<String, JsonSchema>) : JsonSchemaValidator {
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue.asObjectInstance() ?: return
        val properties = node.propertyMap
        byProperty.forEach { (name, dependency) ->
            val requiredBy = properties[name] ?: return@forEach
            val dependencyErrorsMessageSink = MessageSink()
            dependency.validate(node, dependencyErrorsMessageSink, context.sourceContext)
            dependencyErrorsMessageSink.loggedMessages().forEach { message ->
                messageSink.error(message.location,
                    MessageType.SCHEMA_DEPENDENCIES_SCHEMA_ERROR.create(requiredBy.propName.value, message.message.toString()))
            }
        }
    }
}
