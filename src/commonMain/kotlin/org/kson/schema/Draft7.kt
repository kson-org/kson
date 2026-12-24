package org.kson.schema

import org.kson.schema.keywords.*
import org.kson.schema.readers.*
import org.kson.uri.UriReference
import org.kson.value.KsonString
import org.kson.value.KsonValue

internal object Draft7 : Draft() {
    override val readers: List<KeywordReader> = listOf(
        RefReader,
        IdReader,
        TitleReader,
        stringOrEmbedBlock("description", ::Description),
        stringOrEmbedBlock($$"$comment", ::Comment),
        DefaultReader,
        schemaMap("definitions", ::Definitions),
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

    override val uri: UriReference = UriReference.parse(KsonDraft7MetaSchema.ID)

    override val metaSchemas: List<SchemaDocument> = listOf(SchemaDocument(KsonDraft7MetaSchema.value, uri))

    /** Draft 7 ignores the keywords beside a `$ref` */
    override fun propertiesThatApply(properties: Map<String, KsonValue>): Map<String, KsonValue> {
        val ref = properties[$$"$ref"]
        return if (ref is KsonString) mapOf($$"$ref" to ref) else properties
    }
}
