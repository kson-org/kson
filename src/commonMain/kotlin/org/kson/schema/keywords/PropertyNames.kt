package org.kson.schema.keywords

import org.kson.value.KsonValue
import org.kson.parser.MessageSink
import org.kson.schema.ValidationContext
import org.kson.schema.JsonSchema

/**
 * The `propertyNames` keyword: the name of every property of an object must be valid against [schema].
 */
internal class PropertyNames(val schema: JsonSchema) : Applicator {

    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue.asObjectInstance() ?: return
        node.propertyMap.forEach { (_, property) ->
            schema.validate(property.propName, messageSink, context.sourceContext)
        }
    }
}
