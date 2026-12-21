package org.kson.schema

import org.kson.parser.LoggedMessage
import org.kson.schema.keywords.*
import org.kson.schema.readers.*
import org.kson.uri.UriReference
import org.kson.value.KsonBoolean
import org.kson.value.KsonObject
import org.kson.value.KsonString
import org.kson.value.KsonValue
import org.kson.value.navigation.json_pointer.ReferenceToken

internal object Draft7 : Draft {
    /** A schema's keywords and errors come in the order of these readers */
    private val readers: List<KeywordReader> = listOf(
        RefReader,
        IdReader,
        TitleReader,
        stringOrEmbedBlock("description", ::Description),
        stringOrEmbedBlock($$"$comment", ::Comment),
        DefaultReader,
        schemaMap("definitions", ::Defs),
        TypeReader,
        number("minimum", ::Minimum),
        number("maximum", ::Maximum),
        number("multipleOf", ::MultipleOf),
        number("exclusiveMinimum", ::ExclusiveMinimum),
        number("exclusiveMaximum", ::ExclusiveMaximum),
        integer("minLength", ::MinLength),
        integer("maxLength", ::MaxLength),
        PatternReader,
        EnumReader,
        ItemsAndAdditionalItemsReader,
        schema("contains", ::Contains),
        integer("minItems", ::MinItems),
        integer("maxItems", ::MaxItems),
        UniqueItemsReader,
        PropertyKeywordsReader,
        RequiredReader,
        integer("minProperties", ::MinProperties),
        integer("maxProperties", ::MaxProperties),
        ConstReader,
        schemaList("allOf", ::AllOf),
        schemaList("anyOf", ::AnyOf),
        schemaList("oneOf", ::OneOf),
        schema("not", ::Not),
        IfReader,
        DependenciesReader,
        schema("propertyNames", ::PropertyNames),
    )

    override val metaSchema: SchemaDocument =
        SchemaDocument(KsonDraft7MetaSchema.value, UriReference.parse(KsonDraft7MetaSchema.ID))

    override fun schemaValue(value: KsonValue): SchemaValue = Draft7SchemaValue(value)

    override fun read(value: KsonValue, lookup: SchemaLookup): Subschema = when (value) {
        is KsonBoolean -> JsonBooleanSchema(value.value)
        is KsonObject -> readObject(propertiesThatApply(value), lookup)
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
        val keywords = mutableListOf<Keyword>()
        val errors = mutableListOf<LoggedMessage>()
        for (reader in readers) {
            val reading = SchemaReading(properties, lookup, reader.subschemaPaths(properties).toSet(), ref)
            keywords += reader.read(reading)
            errors += reading.errors
        }
        return JsonObjectSchema(errors, keywords)
    }

    private class Draft7SchemaValue(override val value: KsonValue) : SchemaValue {
        private val properties = propertiesThatApply(value)

        override val id: KsonString? = properties[$$"$id"] as? KsonString

        override val ref: KsonString? = properties[$$"$ref"] as? KsonString

        override val subschemaPaths: List<List<ReferenceToken>>
            get() = readers.flatMap { it.subschemaPaths(properties) }
    }
}

/** Draft 7 ignores the keywords beside a `$ref` */
private fun propertiesThatApply(value: KsonValue): Map<String, KsonValue> {
    val properties = (value as? KsonObject)?.propertyLookup.orEmpty()
    val ref = properties[$$"$ref"]
    return if (ref is KsonString) mapOf($$"$ref" to ref) else properties
}
