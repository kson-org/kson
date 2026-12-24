package org.kson.schema

import org.kson.parser.LoggedMessage
import org.kson.schema.keywords.Keyword
import org.kson.schema.keywords.Ref
import org.kson.schema.readers.KeywordReader
import org.kson.schema.readers.SchemaReading
import org.kson.uri.UriReference
import org.kson.value.KsonBoolean
import org.kson.value.KsonObject
import org.kson.value.KsonString
import org.kson.value.KsonValue
import org.kson.value.navigation.json_pointer.ReferenceToken

/** A draft of JSON Schema */
internal abstract class Draft {
    /** The URI that names this draft in a schema document's `$schema` */
    abstract val uri: UriReference

    /** The meta-schemas a schema can reference without supplying them */
    abstract val metaSchemas: List<SchemaDocument>

    protected abstract val readers: List<KeywordReader>

    /** Returns the properties of a schema object that apply in this draft */
    protected open fun propertiesThatApply(properties: Map<String, KsonValue>): Map<String, KsonValue> = properties

    fun schemaValue(value: KsonValue): SchemaValue {
        val properties = propertiesThatApply((value as? KsonObject)?.propertyLookup.orEmpty())
        return object : SchemaValue {
            override val value: KsonValue = value

            override val id: KsonString? = properties[$$"$id"] as? KsonString

            override val ref: KsonString? = properties[$$"$ref"] as? KsonString

            override val subschemaPaths: List<List<ReferenceToken>>
                get() = readers.flatMap { it.subschemaPaths(properties) }
        }
    }

    /** Reads [value] as a subschema, finding its subschemas and `$ref` target through [lookup] */
    fun read(value: KsonValue, lookup: SchemaLookup): Subschema = when (value) {
        is KsonBoolean -> JsonBooleanSchema(value.value)
        is KsonObject -> readObject(propertiesThatApply(value.propertyLookup), lookup)
        else -> NotASchema.Unreadable(value)
    }

    private fun readObject(properties: Map<String, KsonValue>, lookup: SchemaLookup): Subschema {
        val reference = properties[$$"$ref"] as? KsonString ?: return readKeywords(properties, lookup, ref = null)
        return when (val resolution = lookup.schemaNamedBy(reference.value)) {
            is SchemaResolution.Found -> readKeywords(properties, lookup, Ref(reference, resolution.target))
            is SchemaResolution.Failed -> NotASchema.DanglingRef(reference, resolution.failure)
        }
    }

    private fun readKeywords(properties: Map<String, KsonValue>, lookup: SchemaLookup, ref: Ref?): JsonObjectSchema {
        val keywords = listOfNotNull<Keyword>(ref).toMutableList()
        val errors = mutableListOf<LoggedMessage>()
        for (reader in readers) {
            val reading = SchemaReading(properties, lookup, reader.subschemaPaths(properties).toSet())
            keywords += reader.read(reading)
            errors += reading.errors
        }
        return JsonObjectSchema(errors, keywords)
    }
}

/** A value in a schema document, with the `$id`, `$ref` and subschema paths that apply to it in a draft */
internal interface SchemaValue {
    val value: KsonValue

    val id: KsonString?

    val ref: KsonString?

    val subschemaPaths: List<List<ReferenceToken>>
}
