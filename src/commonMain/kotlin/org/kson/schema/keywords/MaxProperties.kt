package org.kson.schema.keywords

import org.kson.value.KsonValue
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.ValidationContext

internal class MaxProperties(private val maxProperties: Long) : Assertion {
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue.asObjectInstance() ?: return
        val actualNumProperties = node.propertyMap.size
        if (actualNumProperties > maxProperties) {
            messageSink.error(
                node.location,
                MessageType.SCHEMA_OBJECT_TOO_MANY_PROPERTIES.create(maxProperties.toString(), actualNumProperties.toString())
            )
        }
    }
}
