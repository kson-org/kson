package org.kson.schema.keywords

import org.kson.parser.MessageSink
import org.kson.schema.ValidationContext
import org.kson.value.KsonValue

/** A keyword that applies the schemas it holds to the instance, or to part of it */
sealed interface Applicator : Keyword {
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext)
}
