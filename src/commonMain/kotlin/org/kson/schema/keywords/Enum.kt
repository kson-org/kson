package org.kson.schema.keywords

import org.kson.value.KsonList
import org.kson.value.KsonValue
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.ValidationContext

/** The `enum` keyword: the instance must equal one of its [values] */
internal class Enum(private val enum: KsonList) : Assertion {
    val values: List<KsonValue> get() = enum.elements

    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val enumValues = enum.elements
        if (!enumValues.contains(ksonValue)) {
            reportEnumValueNotAllowed(ksonValue, messageSink, enumValues)
        }
    }
}

internal fun reportEnumValueNotAllowed(ksonValue: KsonValue, messageSink: MessageSink, allowedValues: Iterable<KsonValue>) {
    val allowed = allowedValues.joinToString(", ") { it.toDisplayString() }
    messageSink.error(ksonValue.location, MessageType.SCHEMA_ENUM_VALUE_NOT_ALLOWED.create(allowed))
}
