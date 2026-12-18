package org.kson.schema.keywords

import org.kson.value.KsonValue
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType.SCHEMA_ONE_OF_MULTIPLE_MATCHES
import org.kson.parser.messages.MessageType.SCHEMA_ONE_OF_VALIDATION_FAILED
import org.kson.schema.JsonSchema
import org.kson.schema.ValidationContext
import org.kson.schema.descriptionWithDefault
import org.kson.validation.ValidationMode

/**
 * The `oneOf` keyword: the instance must be valid against exactly one of its [branches].
 */
class OneOf internal constructor(val branches: List<JsonSchema>) : Applicator {

    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val matchAttemptMessageSinks: MutableList<LabelledMessageSink> = mutableListOf()
        val matchedSchemas: MutableList<JsonSchema> = mutableListOf()

        // every branch is evaluated, since more than one matching is itself a failure
        branches.forEach {
            val oneOfMessageSink = MessageSink()
            it.validate(ksonValue, oneOfMessageSink, context.sourceContext)
            matchAttemptMessageSinks.add(LabelledMessageSink(it.descriptionWithDefault(), oneOfMessageSink))
            if (!oneOfMessageSink.hasMessages()) {
                matchedSchemas.add(it)
            }
        }

        when {
            matchedSchemas.size == 1 -> { /* success */ }

            matchedSchemas.isEmpty() -> {
                reportUnionMatchFailure(
                    branches, ksonValue, messageSink, matchAttemptMessageSinks,
                    SCHEMA_ONE_OF_VALIDATION_FAILED.create(), context.sourceContext
                )
            }

            // a half-typed document may match several branches until the disambiguating value is typed
            context.sourceContext.mode == ValidationMode.PARTIAL -> { /* viable */ }

            else -> {
                val matchedDescriptions = matchedSchemas.joinToString(", ") { it.descriptionWithDefault() }
                messageSink.error(ksonValue.location.trimToFirstLine(), SCHEMA_ONE_OF_MULTIPLE_MATCHES.create(matchedDescriptions))
            }
        }
    }
}
