package org.kson.schema.validators

import org.kson.value.KsonValue
import org.kson.value.KsonList
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.JsonSchemaValidator
import org.kson.schema.ValidationContext
import org.kson.schema.JsonBooleanSchema
import org.kson.schema.JsonSchema

/**
 * The `items` keyword: [schema] applies to each item of an array after those [prefixItems] covers, or to every item
 * without [prefixItems].
 *
 * @param prefixItems the `prefixItems` keyword of the same schema, if it has one
 */
internal class ItemsValidator(
    val schema: JsonSchema,
    private val prefixItems: PrefixItemsValidator?
) : JsonSchemaValidator {
    private val prefixLength: Int = prefixItems?.schemas?.size ?: 0

    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue as? KsonList ?: return
        val itemsAfterPrefix = node.elements.drop(prefixLength)
        if (prefixItems != null && schema is JsonBooleanSchema) {
            if (!schema.valid && itemsAfterPrefix.isNotEmpty()) {
                messageSink.error(node.location, MessageType.SCHEMA_ADDITIONAL_ITEMS_NOT_ALLOWED.create(
                    prefixLength.toString(),
                    node.elements.size.toString()
                ))
            }
            return
        }
        itemsAfterPrefix.forEach {
            schema.validate(it, messageSink, context.sourceContext)
        }
    }
}
