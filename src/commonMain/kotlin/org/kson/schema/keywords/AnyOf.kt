package org.kson.schema.keywords

import org.kson.value.KsonValue
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType.SCHEMA_ANY_OF_VALIDATION_FAILED
import org.kson.schema.JsonSchema
import org.kson.schema.ValidationContext
import org.kson.schema.descriptionWithDefault

/**
 * The `anyOf` keyword: the instance must be valid against at least one of its [branches].
 */
class AnyOf internal constructor(val branches: List<JsonSchema>) : Applicator {

    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val matchAttemptMessageSinks: MutableList<LabelledMessageSink> = mutableListOf()
        val anyValid = branches.any {
            val anyOfMessageSink = MessageSink()
            it.validate(ksonValue, anyOfMessageSink, context.sourceContext)
            matchAttemptMessageSinks.add(LabelledMessageSink(it.descriptionWithDefault(), anyOfMessageSink))
            !anyOfMessageSink.hasMessages()
        }

        if (!anyValid) {
            reportUnionMatchFailure(
                branches, ksonValue, messageSink, matchAttemptMessageSinks,
                SCHEMA_ANY_OF_VALIDATION_FAILED.create(), context.sourceContext
            )
        }
    }
}
