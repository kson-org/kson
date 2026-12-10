package org.kson.schema.validators

import org.kson.value.KsonValue
import org.kson.schema.asObjectInstance
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.JsonBooleanSchema
import org.kson.schema.JsonSchemaValidator
import org.kson.schema.ValidationContext
import org.kson.schema.JsonSchema

/**
 * The `additionalProperties` keyword: [schema] applies to each property that [properties] does not name and
 * [patternProperties] does not match.  Its error for a property that `false` disallows names [schemaTitle].
 */
internal class AdditionalPropertiesValidator(
    val schema: JsonSchema,
    properties: PropertiesValidator?,
    patternProperties: PatternPropertiesValidator?,
    private val schemaTitle: String?
) : JsonSchemaValidator {
    private val namedProperties: List<String> = properties?.byName.orEmpty().keys.map { it.value }
    private val namedPropertySet: Set<String> = namedProperties.toSet()
    private val patterns: List<Regex> = patternProperties?.byPattern.orEmpty().map { it.first }

    private fun isAdditional(propertyName: String): Boolean =
        propertyName !in namedPropertySet && patterns.none { it.containsMatchIn(propertyName) }

    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue.asObjectInstance() ?: return
        val additionalProperties = node.propertyMap.filter { isAdditional(it.key) }.values
        if (schema is JsonBooleanSchema) {
            if (schema.valid) return
            val allowedPropertiesString = namedProperties.joinToString(", ")
            val allowedPatternsString = patterns.joinToString(" or ") { "'${it.pattern}'" }
            additionalProperties.forEach { property ->
                messageSink.error(
                    property.propName.location, MessageType.SCHEMA_ADDITIONAL_PROPERTIES_NOT_ALLOWED.create(
                        property.propName.value, schemaTitle ?: "", allowedPropertiesString, allowedPatternsString
                    )
                )
            }
            return
        }
        additionalProperties.forEach { property ->
            val propertyMessageSink = MessageSink()
            schema.validate(property.propValue, propertyMessageSink, context.sourceContext)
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
