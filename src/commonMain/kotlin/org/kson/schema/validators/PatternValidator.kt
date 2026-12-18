package org.kson.schema.validators

import org.kson.value.KsonValue
import org.kson.schema.asStringInstance
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.JsonSchemaValidator
import org.kson.schema.ValidationContext

internal class PatternValidator(private val pattern: Regex) : JsonSchemaValidator {
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue.asStringInstance() ?: return
        val str = node.value
        if (!pattern.containsMatchIn(str)) {
            messageSink.error(node.location, MessageType.SCHEMA_STRING_PATTERN_MISMATCH.create(pattern.pattern))
        }
    }
}
