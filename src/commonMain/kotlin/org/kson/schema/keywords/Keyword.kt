package org.kson.schema.keywords

// schema todo capture file/location info from schema to link back to schema def?
/** A keyword of a schema */
sealed interface Keyword

/** The interfaces that group keyword classes */
internal val keywordCategories =
    setOf(Keyword::class, Assertion::class, Applicator::class, Annotation::class, ReservedLocation::class)
