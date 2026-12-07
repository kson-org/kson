package org.kson.schema

import org.kson.validation.SourceContext

/** The context in which a keyword validates a value */
internal class ValidationContext(val sourceContext: SourceContext, val propertyName: String?)
