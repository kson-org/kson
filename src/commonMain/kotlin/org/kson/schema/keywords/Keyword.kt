package org.kson.schema.keywords

import org.kson.parser.MessageSink
import org.kson.schema.ValidationContext
import org.kson.value.KsonValue

// schema todo capture file/location info from schema to link back to schema def?
/** A keyword of a schema */
sealed interface Keyword {
    /** Reports to [messageSink] each way [ksonValue] violates this keyword */
    fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {}
}

/** The interfaces that group keywords, each implemented by many keyword classes */
internal val keywordCategories = setOf(Keyword::class, Assertion::class, Applicator::class, Annotation::class)
