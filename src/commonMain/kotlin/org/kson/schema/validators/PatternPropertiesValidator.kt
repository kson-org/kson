package org.kson.schema.validators

import org.kson.value.KsonValue
import org.kson.schema.asObjectInstance
import org.kson.parser.MessageSink
import org.kson.schema.JsonSchemaValidator
import org.kson.schema.ValidationContext
import org.kson.schema.JsonSchema
import org.kson.schema.Subschema

/**
 * The `patternProperties` keyword: each property whose name matches a pattern in [byPattern] is validated by that
 * pattern's schema.
 */
internal class PatternPropertiesValidator(val byPattern: List<Pair<Regex, Subschema>>) : JsonSchemaValidator {
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue.asObjectInstance() ?: return
        node.propertyLookup.forEach { (propertyName, propertyValue) ->
            byPattern.forEach { (regex, schema) ->
                if (regex.containsMatchIn(propertyName) && schema is JsonSchema) {
                    schema.validate(propertyValue, messageSink, context.sourceContext)
                }
            }
        }
    }
}
