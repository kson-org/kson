package org.kson.schema.validators

import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.JsonSchemaValidator
import org.kson.schema.ValidationContext
import org.kson.schema.asSchemaInteger
import org.kson.value.*

/** The `type` keyword: the instance must be of one of its [allowedTypes] */
internal class TypeValidator(private val allowedTypes: List<String>) : JsonSchemaValidator {
  /**
   * Reports [ksonValue] to [messageSink] if it has none of the allowed types, naming the property [context] gives,
   * if any.
   */
  override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
    val nodeType = when (ksonValue) {
      is KsonBoolean -> "boolean"
      is KsonNull -> "null"
      is KsonNumber -> {
        if (asSchemaInteger(ksonValue) != null) {
          "integer"
        } else {
          "number"
        }
      }
      is KsonString -> "string"
      is KsonList -> "array"
      is KsonObject -> "object"
      is EmbedBlock -> "string"
    }

    // if our node is an integer, this type is valid if the more-general "number" is an allowedType
    val integerAcceptedAsNumber = nodeType == "integer" && allowedTypes.contains("number")
    // embed blocks are strings, but also validate as objects so schemas can constrain their tag/content
    val embedAcceptedAsObject = ksonValue is EmbedBlock && allowedTypes.contains("object")
    if (!allowedTypes.contains(nodeType) && !integerAcceptedAsNumber && !embedAcceptedAsObject) {
      messageSink.error(ksonValue.location, MessageType.SCHEMA_VALUE_TYPE_MISMATCH.create(context.propertyName ?: "", allowedTypes.joinToString(), nodeType))
    }
  }
}
