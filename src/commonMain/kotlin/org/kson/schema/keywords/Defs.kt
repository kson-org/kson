package org.kson.schema.keywords

import org.kson.schema.JsonSchema

/**
 * The `$defs` keyword, or `definitions` in Draft 7: schemas held [by name][byName] for `$ref`s to point to, none of
 * which it applies
 */
internal class Defs(val byName: Map<String, JsonSchema>) : ReservedLocation
