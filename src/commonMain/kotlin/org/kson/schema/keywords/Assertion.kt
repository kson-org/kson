package org.kson.schema.keywords

import org.kson.parser.MessageSink
import org.kson.schema.ValidationContext
import org.kson.value.KsonValue

/** A keyword that checks the instance directly, without a subschema */
internal sealed interface Assertion : Keyword {
    /** Validates [ksonValue] against this keyword and reports errors to [messageSink] */
    fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext)
}
