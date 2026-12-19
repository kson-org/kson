package org.kson.schema.keywords

import org.kson.value.KsonValue

/** A keyword that attaches information to the instance and constrains nothing */
internal sealed interface Annotation : Keyword

/** The `title` keyword */
internal class Title(val value: String) : Annotation

/** The `description` keyword */
internal class Description(val value: String) : Annotation

/** The `default` keyword */
internal class Default(val value: KsonValue) : Annotation
