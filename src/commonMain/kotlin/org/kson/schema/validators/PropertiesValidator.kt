package org.kson.schema.validators

import org.kson.value.KsonValue
import org.kson.schema.asObjectInstance
import org.kson.value.KsonString
import org.kson.value.KsonObjectProperty
import org.kson.parser.Location
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.JsonBooleanSchema
import org.kson.schema.JsonObjectSchema
import org.kson.schema.JsonSchemaValidator
import org.kson.schema.JsonSchema
import org.kson.schema.NotASchema
import org.kson.schema.Subschema
import org.kson.schema.ValidationContext
import org.kson.validation.SourceContext

/** A pre-compiled regex from a JSON Schema `patternProperties` key, paired with its sub-schema. */
internal data class CompiledPatternSchema(val regex: Regex, val schema: Subschema)

internal class PropertiesValidator(internal val propertySchemas: Map<KsonString, Subschema>?,
                          private val compiledPatterns: List<CompiledPatternSchema>?,
                          private val additionalPropertiesValidator: AdditionalPropertiesValidator?)
    : JsonSchemaValidator {

    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue.asObjectInstance() ?: return
        val objectProperties = node.propertyLookup
        val seenKeys = mutableSetOf<String>()

        // First, validate regular properties
        propertySchemas?.forEach { (key, schema) ->
            objectProperties[key.value]?.let { objectProperty ->
                when (schema) {
                    is JsonObjectSchema ->
                        schema.validate(objectProperty, messageSink, ValidationContext(context.sourceContext, key.value))
                    is JsonBooleanSchema -> schema.validate(objectProperty, messageSink, context.sourceContext)
                    is NotASchema -> Unit
                }
            }
            seenKeys.add(key.value)
        }

        // Then validate pattern properties - need to check ALL patterns for each property
        compiledPatterns?.let { patterns ->
            objectProperties.forEach { (propertyName, propertyValue) ->
                if (validatePatternMatches(propertyName, propertyValue, patterns, messageSink, context.sourceContext)) {
                    seenKeys.add(propertyName)
                }
            }
        }

        // Finally, validate additional properties
        val remainingProperties = node.propertyMap.filter { !seenKeys.contains(it.key) }
        additionalPropertiesValidator?.validateProperties(remainingProperties, node.location, messageSink, context.sourceContext)
    }

    private fun validatePatternMatches(
        propertyName: String,
        propertyValue: org.kson.value.KsonValue,
        patterns: List<CompiledPatternSchema>,
        messageSink: MessageSink,
        sourceContext: SourceContext,
    ): Boolean {
        var matchedAnyPattern = false
        patterns.forEach { (regex, schema) ->
            if (regex.containsMatchIn(propertyName)) {
                matchedAnyPattern = true
                if (schema is JsonSchema) schema.validate(propertyValue, messageSink, sourceContext)
            }
        }
        return matchedAnyPattern
    }
}

internal sealed interface AdditionalPropertiesValidator {
    fun validateProperties(remainingProperties: Map<String, KsonObjectProperty>, location: Location, messageSink: MessageSink, sourceContext: SourceContext)
}

internal data class AdditionalPropertiesBooleanValidator(
    val allowed: Boolean,
    private val schemaTitle: String?,
    private val allowedPropertyNames: List<String>,
    private val allowedPatterns: List<String>,
) : AdditionalPropertiesValidator {
    override fun validateProperties(remainingProperties: Map<String, KsonObjectProperty>, location: Location, messageSink: MessageSink, sourceContext: SourceContext) {
        if (!allowed && remainingProperties.isNotEmpty()) {
            val allowedPropertiesString = allowedPropertyNames.joinToString(", ")
            val allowedPatternsString = allowedPatterns.joinToString(" or ") { "'$it'" }
            remainingProperties.forEach { (_, property) ->
                messageSink.error(
                    property.propName.location, MessageType.SCHEMA_ADDITIONAL_PROPERTIES_NOT_ALLOWED.create(
                        property.propName.value, schemaTitle ?: "", allowedPropertiesString, allowedPatternsString
                    )
                )
            }
        }
    }
}

internal data class AdditionalPropertiesSchemaValidator(val schema: JsonSchema) : AdditionalPropertiesValidator {
    override fun validateProperties(remainingProperties: Map<String, KsonObjectProperty>, location: Location, messageSink: MessageSink, sourceContext: SourceContext) {
        remainingProperties.forEach { (_, property) ->
            val propertyMessageSink = MessageSink()
            schema.validate(property.propValue, propertyMessageSink, sourceContext)
            if (propertyMessageSink.hasMessages()) {
                messageSink.error(
                    property.propName.location,
                    MessageType.SCHEMA_ADDITIONAL_PROPERTY_SCHEMA_MISMATCH.create(
                        property.propName.value,
                        schema.descriptionWithDefault()
                    )
                )
                propertyMessageSink.loggedMessages().forEach {
                    messageSink.error(it.location, it.message)
                }
            }
        }
    }
}
