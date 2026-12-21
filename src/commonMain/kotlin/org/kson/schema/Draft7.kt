package org.kson.schema

import org.kson.parser.LoggedMessage
import org.kson.parser.messages.MessageType.*
import org.kson.schema.keywords.*
import org.kson.schema.keywords.Enum
import org.kson.uri.UriReference
import org.kson.value.*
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
        is KsonObject -> readObject(value, lookup)
        else -> NotASchema.Unreadable(value)
    }

    private fun readObject(schemaObject: KsonObject, lookup: SchemaLookup): Subschema {
        val ref = schemaValue(schemaObject).ref
        if (ref != null) {
            return when (val resolution = lookup.schemaNamedBy(ref.value)) {
                is SchemaResolution.Found -> JsonObjectSchema(emptyList(), listOf(Ref(ref, resolution.target)))
                is SchemaResolution.Failed -> NotASchema.DanglingRef(ref, resolution.failure)
            }
        }
        val properties = propertiesThatApply(schemaObject)
        val keywords = mutableListOf<Keyword>()
        val errors = mutableListOf<LoggedMessage>()
        for (reader in readers) {
            val reading = SchemaReading(properties, lookup, reader.subschemaPaths(properties).toSet())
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

private object RefReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> {
        val ref = reading[$$"$ref"]
        if (ref != null && ref !is KsonString) reading.error(ref.location, SCHEMA_STRING_REQUIRED.create($$"$ref"))
        return emptyList()
    }
}

/** `$id` identifies the schema and gives no keyword */
private object IdReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> {
        val id = reading[$$"$id"]
        if (id != null && id !is KsonString) reading.error(id.location, SCHEMA_STRING_REQUIRED.create($$"$id"))
        return emptyList()
    }
}

private object TitleReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> {
        val title = reading["title"] ?: return emptyList()
        if (title !is KsonString) {
            reading.error(title.location, SCHEMA_STRING_REQUIRED.create("title"))
            return emptyList()
        }
        return listOf(Title(title.value))
    }
}

private object DefaultReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> = listOfNotNull(reading["default"]?.let(::Default))
}

private object TypeReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> {
        return when (val type = reading["type"]) {
            null -> emptyList()
            is KsonString -> listOf(Type(listOf(type.value)))
            is KsonList -> listOf(Type(type.elements.mapNotNull { element ->
                if (element !is KsonString) reading.error(element.location, SCHEMA_TYPE_ARRAY_ENTRY_ERROR.create())
                (element as? KsonString)?.value
            }))
            else -> {
                reading.error(type.location, SCHEMA_TYPE_TYPE_ERROR.create())
                emptyList()
            }
        }
    }
}

private object PatternReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> {
        val pattern = reading["pattern"] ?: return emptyList()
        if (pattern !is KsonString) {
            reading.error(pattern.location, SCHEMA_STRING_REQUIRED.create("pattern"))
            return emptyList()
        }
        val regex = runCatching { Regex(pattern.value) }
            .onFailure { reading.error(pattern.location, SCHEMA_INVALID_REGEX.create("pattern", pattern.value)) }
            .getOrNull()
        return listOfNotNull(regex?.let(::Pattern))
    }
}

private object EnumReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> {
        val enum = reading["enum"] ?: return emptyList()
        if (enum !is KsonList) {
            reading.error(enum.location, SCHEMA_ARRAY_REQUIRED.create("enum"))
            return emptyList()
        }
        return listOf(Enum(enum))
    }
}

/**
 * Reads `items`, either a schema for every item or a list of schemas for the leading items, and `additionalItems`, a
 * schema for the items after that list.  Beside an `items` schema, `additionalItems` applies to nothing.
 */
private object ItemsAndAdditionalItemsReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> {
        val itemsValue = reading["items"] ?: return emptyList()
        if (itemsValue is KsonList) {
            val prefixItems =
                PrefixItems(itemsValue.elements.indices.map { reading.subschema(path("items", it.toString())) })
            val items = if ("additionalItems" !in reading) null else {
                reading.jsonSchema(path("additionalItems"))?.let { Items(it, prefixItems) }
            }
            return listOfNotNull(prefixItems, items)
        }
        val itemsSchema = reading.jsonSchema(path("items")) ?: return emptyList()
        // read for its errors only
        if ("additionalItems" in reading) reading.subschema(path("additionalItems"))
        return listOf(Items(itemsSchema, prefixItems = null))
    }

    override fun subschemaPaths(properties: Map<String, KsonValue>): List<List<ReferenceToken>> {
        val items = if (properties["items"] is KsonList) {
            schemasInList(properties, "items")
        } else {
            schemaAt(properties, "items")
        }
        return items + schemaAt(properties, "additionalItems")
    }
}

private object UniqueItemsReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> {
        val uniqueItems = reading["uniqueItems"] ?: return emptyList()
        if (uniqueItems !is KsonBoolean) {
            reading.error(uniqueItems.location, SCHEMA_BOOLEAN_REQUIRED.create("uniqueItems"))
            return emptyList()
        }
        return listOf(UniqueItems(uniqueItems.value))
    }
}

/** Reads `properties`, `patternProperties` and `additionalProperties`, a schema for the other properties */
private object PropertyKeywordsReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> {
        val properties = readSchemaMap(reading, "properties")?.let(::Properties)
        val patternProperties = readPatternProperties(reading)
        val title = (reading["title"] as? KsonString)?.value
        val additionalProperties = if ("additionalProperties" !in reading) null else {
            reading.jsonSchema(path("additionalProperties"))
                ?.let { AdditionalProperties(it, properties, patternProperties, title) }
        }
        return listOfNotNull(properties, patternProperties, additionalProperties)
    }

    override fun subschemaPaths(properties: Map<String, KsonValue>): List<List<ReferenceToken>> =
        schemasInObject(properties, "properties") + schemasInObject(properties, "patternProperties") +
            schemaAt(properties, "additionalProperties")

    private fun readPatternProperties(reading: SchemaReading): PatternProperties? {
        val patternProperties = reading["patternProperties"] ?: return null
        if (patternProperties !is KsonObject) {
            reading.error(patternProperties.location, SCHEMA_OBJECT_REQUIRED.create("patternProperties"))
            return null
        }
        val byPattern = mutableListOf<Pair<Regex, Subschema>>()
        for ((pattern, property) in patternProperties.propertyMap.entries) {
            runCatching { Regex(pattern) }
                .onSuccess { regex -> byPattern.add(regex to reading.subschema(path("patternProperties", pattern))) }
                .onFailure {
                    reading.error(property.propName.location, SCHEMA_INVALID_REGEX.create("patternProperties", pattern))
                }
        }
        return PatternProperties(byPattern)
    }
}

private object RequiredReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> {
        val required = reading["required"] ?: return emptyList()
        if (required !is KsonList) {
            reading.error(required.location, SCHEMA_ARRAY_REQUIRED.create("required"))
            return emptyList()
        }
        return listOf(Required(required.elements.mapNotNull { element ->
            if (element !is KsonString) {
                reading.error(element.location, SCHEMA_STRING_ARRAY_ENTRY_ERROR.create("required"))
            }
            element as? KsonString
        }))
    }
}

private object ConstReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> = listOfNotNull(reading["const"]?.let(::Const))
}

/** `then` and `else` are read even without an `if` schema, so their errors are reported */
private object IfReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> {
        val condition = if ("if" in reading) reading.jsonSchema(path("if")) else null
        val then = if ("then" in reading) reading.jsonSchema(path("then")) else null
        val otherwise = if ("else" in reading) reading.jsonSchema(path("else")) else null
        return listOfNotNull(condition?.let { If(it, then, otherwise) })
    }

    override fun subschemaPaths(properties: Map<String, KsonValue>): List<List<ReferenceToken>> =
        schemaAt(properties, "if") + schemaAt(properties, "then") + schemaAt(properties, "else")
}

private object DependenciesReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> {
        val dependencies = reading["dependencies"] ?: return emptyList()
        if (dependencies !is KsonObject) {
            reading.error(dependencies.location, SCHEMA_OBJECT_REQUIRED.create("dependencies"))
            return emptyList()
        }
        val dependentSchemas = mutableMapOf<String, JsonSchema>()
        val dependentRequired = mutableMapOf<String, Set<KsonString>>()
        dependencies.propertyLookup.forEach { (name, value) ->
            if (value is KsonList) {
                dependentRequired[name] = requiredDependencies(value, reading)
            } else {
                reading.jsonSchema(path("dependencies", name))?.let { dependentSchemas[name] = it }
            }
        }
        return listOf(DependentSchemas(dependentSchemas), DependentRequired(dependentRequired))
    }

    override fun subschemaPaths(properties: Map<String, KsonValue>): List<List<ReferenceToken>> =
        (properties["dependencies"] as? KsonObject)?.propertyLookup.orEmpty()
            .filterValues { it !is KsonList }.keys.map { path("dependencies", it) }

    private fun requiredDependencies(names: KsonList, reading: SchemaReading): Set<KsonString> =
        names.elements.mapNotNullTo(mutableSetOf()) { element ->
            if (element !is KsonString) {
                reading.error(element.location, SCHEMA_DEPENDENCIES_ARRAY_STRING_REQUIRED.create())
            }
            element as? KsonString
        }
}

/** Draft 7 ignores the keywords beside a `$ref` */
private fun propertiesThatApply(value: KsonValue): Map<String, KsonValue> {
    val properties = (value as? KsonObject)?.propertyLookup.orEmpty()
    val ref = properties[$$"$ref"]
    return if (ref is KsonString) mapOf($$"$ref" to ref) else properties
}
