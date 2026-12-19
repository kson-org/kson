package org.kson.schema.keywords

/** The `$comment` keyword: a note for the schema's readers, which validation ignores */
internal class Comment(val value: String) : ReservedLocation
