package org.kson.schema.validators

import org.kson.schema.JsonSchemaValidator

/** A keyword that checks the instance directly, without a subschema */
internal sealed interface Assertion : JsonSchemaValidator
