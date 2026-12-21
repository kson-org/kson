package org.kson.schema.keywords

import org.kson.schema.JsonSchema

/** The `definitions` keyword: schemas held [by name][byName] for `$ref`s to point to, none of which it applies */
internal class Defs(val byName: Map<String, JsonSchema>) : ReservedLocation
