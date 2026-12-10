package org.kson.schema.validators

import org.kson.value.KsonValue
import org.kson.value.KsonList
import org.kson.parser.MessageSink
import org.kson.schema.JsonSchemaValidator
import org.kson.schema.ValidationContext
import org.kson.schema.JsonSchema
import org.kson.schema.Subschema

/**
 * The `prefixItems` keyword: [schemas] holds the schema for each leading item of an array, by position.
 */
internal class PrefixItemsValidator(val schemas: List<Subschema>) : JsonSchemaValidator {
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue as? KsonList ?: return
        schemas.zip(node.elements).forEach { (schema, item) ->
            if (schema is JsonSchema) schema.validate(item, messageSink, context.sourceContext)
        }
    }
}
