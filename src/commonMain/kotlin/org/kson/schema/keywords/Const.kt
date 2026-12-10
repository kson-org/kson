package org.kson.schema.keywords

import org.kson.value.KsonValue
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.ValidationContext

/** The `const` keyword: the instance must equal its [value] */
internal class Const(val value: KsonValue) : Assertion {
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        if (ksonValue != value) {
            messageSink.error(ksonValue.location, MessageType.SCHEMA_VALUE_NOT_EQUAL_TO_CONST.create(value.toDisplayString()))
        }
    }
}
