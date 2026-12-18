package org.kson.schema.validators

import org.kson.value.KsonValue
import org.kson.schema.asObjectInstance
import org.kson.value.KsonString
import org.kson.parser.MessageSink
import org.kson.schema.JsonBooleanSchema
import org.kson.schema.JsonObjectSchema
import org.kson.schema.JsonSchemaValidator
import org.kson.schema.NotASchema
import org.kson.schema.Subschema
import org.kson.schema.ValidationContext

/** The `properties` keyword: [byName] holds the schema for the value of each property it names */
internal class PropertiesValidator(val byName: Map<KsonString, Subschema>) : JsonSchemaValidator {
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue.asObjectInstance() ?: return
        val objectProperties = node.propertyLookup
        byName.forEach { (key, schema) ->
            objectProperties[key.value]?.let { objectProperty ->
                when (schema) {
                    is JsonObjectSchema ->
                        schema.validate(objectProperty, messageSink, ValidationContext(context.sourceContext, key.value))
                    is JsonBooleanSchema -> schema.validate(objectProperty, messageSink, context.sourceContext)
                    is NotASchema -> Unit
                }
            }
        }
    }
}
