package org.kson.schema.keywords

import org.kson.schema.JsonSchema

/**
 * The `definitions` keyword.  Introduced in Draft 4 and the predecessor of [Defs], which replaced it in
 * Draft 2019-09.  Both hold schemas by name for `$ref`s to point to, and a schema can have both.
 */
internal class Definitions(val byName: Map<String, JsonSchema>) : ReservedLocation
