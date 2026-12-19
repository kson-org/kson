package org.kson.schema.keywords

import org.kson.value.KsonValue
import org.kson.value.KsonString
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.ValidationContext
import org.kson.validation.ValidationMode

/** The `required` keyword: an object must have every property [required] names */
internal class Required(internal val required: List<KsonString>) : Assertion {
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val node = ksonValue.asObjectInstance() ?: return
        // a not-yet-typed required property is mere incompleteness, never a contradiction
        if (context.sourceContext.mode == ValidationMode.PARTIAL) return
        val propertyNames = node.propertyMap.keys
        val missingProperties = required.filter { !propertyNames.contains(it.value) }
        if (missingProperties.isNotEmpty()) {
            val missingPropertyNames = missingProperties.joinToString(", ") { it.value }
            messageSink.error(
                node.location.trimToFirstLine(),
                MessageType.SCHEMA_REQUIRED_PROPERTY_MISSING.create(missingPropertyNames)
            )
        }
    }
}
