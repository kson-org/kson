package org.kson.schema

import org.kson.value.KsonString
import org.kson.value.KsonValue
import org.kson.value.navigation.json_pointer.ReferenceToken

/** A draft of JSON Schema */
internal interface Draft {
    val metaSchema: SchemaDocument

    fun schemaValue(value: KsonValue): SchemaValue

    /** Reads [value] as a subschema, finding its subschemas and `$ref` target through [lookup] */
    fun read(value: KsonValue, lookup: SchemaLookup): Subschema
}

/** A value in a schema document, with the `$id`, `$ref` and subschema paths that apply to it in a draft */
internal interface SchemaValue {
    val value: KsonValue

    val id: KsonString?

    val ref: KsonString?

    val subschemaPaths: List<List<ReferenceToken>>
}
