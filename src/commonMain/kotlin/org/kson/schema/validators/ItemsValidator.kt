package org.kson.schema.validators

import org.kson.value.KsonList
import org.kson.value.KsonValue
import org.kson.parser.Location
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.JsonSchemaValidator
import org.kson.schema.ValidationContext
import org.kson.schema.JsonSchema
import org.kson.schema.Subschema
import org.kson.validation.SourceContext

internal class ItemsValidator(private val itemsValidator: LeadingItemsValidator, private val additionalItemsValidator: AdditionalItemsValidator?) : JsonSchemaValidator {

    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue as? KsonList ?: return
        val validatedCount = itemsValidator.validateArray(node, messageSink, context.sourceContext)
        val remainingItems = if (validatedCount < node.elements.size) {
            node.elements.subList(validatedCount, node.elements.size)
        } else {
            emptyList()
        }
        additionalItemsValidator?.validateArray(remainingItems, node.elements.size, node.location, messageSink, context.sourceContext)
    }
}

internal sealed interface LeadingItemsValidator {
    /**
     * Validates leading items and returns the count of items validated (i.e., the tuple length).
     */
    fun validateArray(list: KsonList, messageSink: MessageSink, sourceContext: SourceContext): Int
}

internal data class LeadingItemsTupleValidator(private val schemas: List<Subschema>) : LeadingItemsValidator {
    override fun validateArray(list: KsonList, messageSink: MessageSink, sourceContext: SourceContext): Int {
        for (i in schemas.indices) {
            if (i >= list.elements.size) {
                break
            }
            val schema = schemas[i]
            if (schema is JsonSchema) schema.validate(list.elements[i], messageSink, sourceContext)
        }
        return schemas.size
    }
}

internal data class LeadingItemsSchemaValidator(private val jsonSchema: JsonSchema): LeadingItemsValidator {
    override fun validateArray(list: KsonList, messageSink: MessageSink, sourceContext: SourceContext): Int {
        list.elements.forEach {
            jsonSchema.validate(it, messageSink, sourceContext)
        }
        return list.elements.size
    }
}

internal sealed interface AdditionalItemsValidator {
    fun validateArray(remainingItems: List<KsonValue>, actualCount: Int, location: Location, messageSink: MessageSink, sourceContext: SourceContext)
}
internal data class AdditionalItemsBooleanValidator(val allowed: Boolean, private val tupleLength: Int): AdditionalItemsValidator {
    override fun validateArray(remainingItems: List<KsonValue>, actualCount: Int, location: Location, messageSink: MessageSink, sourceContext: SourceContext) {
        if (!allowed && remainingItems.isNotEmpty()) {
            messageSink.error(location, MessageType.SCHEMA_ADDITIONAL_ITEMS_NOT_ALLOWED.create(
                tupleLength.toString(),
                actualCount.toString()
            ))
        }
    }
}
internal data class AdditionalItemsSchemaValidator(val schema: JsonSchema): AdditionalItemsValidator {
    override fun validateArray(remainingItems: List<KsonValue>, actualCount: Int, location: Location, messageSink: MessageSink, sourceContext: SourceContext) {
        remainingItems.forEach {
            schema.validate(it, messageSink, sourceContext)
        }
    }
}
