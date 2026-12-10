package org.kson.schema.validators

import org.kson.schema.JsonSchemaValidator

/** A keyword that applies the schemas it holds to the instance, or to part of it */
sealed interface Applicator : JsonSchemaValidator
