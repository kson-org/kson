package org.kson.schema.validators

import org.kson.value.KsonValue
import org.kson.schema.asObjectInstance
import org.kson.parser.MessageSink
import org.kson.schema.JsonSchemaValidator
import org.kson.schema.ValidationContext
import org.kson.schema.JsonSchema

internal class PropertyNamesValidator(private val propertyNamesSchema: JsonSchema) : JsonSchemaValidator {
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue.asObjectInstance() ?: return
        node.propertyMap.forEach { (_, property) ->
            propertyNamesSchema.validate(property.propName, messageSink, context.sourceContext)
        }
    }
}
