package org.kson.schema

import org.kson.schema.keywords.*
import org.kson.schema.readers.*
import org.kson.uri.UriReference

internal object Draft202012 : Draft() {
    override val readers: List<KeywordReader> = listOf(
        RefReader,
        IdReader,
        TitleReader,
        stringOrEmbedBlock("description", ::Description),
        stringOrEmbedBlock($$"$comment", ::Comment),
        DefaultReader,
        schemaMap($$"$defs", ::Defs),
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
        PrefixItemsAndItemsReader,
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
        schemaMap("dependentSchemas", ::DependentSchemas),
        DependentRequiredReader,
        schema("propertyNames", ::PropertyNames),
    )

    override val uri: UriReference = UriReference.parse("https://json-schema.org/draft/2020-12/schema")

    override val metaSchemas: List<SchemaDocument> = emptyList()
}
