package org.kson.schema.keywords

import org.kson.parser.MessageSink
import org.kson.schema.ValidationContext
import org.kson.value.KsonValue

/** A keyword that applies the schemas it holds to the instance, or to part of it */
sealed interface Applicator : Keyword {
    /** Validates [ksonValue] against this keyword and reports errors to [messageSink] */
    fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext)
}
