package org.kson.schema.readers

import org.kson.parser.messages.Message
import org.kson.parser.messages.MessageType.*
import org.kson.schema.JsonSchema
import org.kson.schema.Subschema
import org.kson.schema.keywords.*
import org.kson.schema.keywords.Enum
import org.kson.value.*
import org.kson.value.navigation.json_pointer.ReferenceToken

/** Checks that `$ref` is a string and gives no keyword */
internal object RefReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> {
        val ref = reading[$$"$ref"]
        if (ref != null && ref !is KsonString) reading.error(ref.location, SCHEMA_STRING_REQUIRED.create($$"$ref"))
        return emptyList()
    }
}

/** `$id` identifies the schema and gives no keyword */
internal object IdReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> {
        val id = reading[$$"$id"]
        if (id != null && id !is KsonString) reading.error(id.location, SCHEMA_STRING_REQUIRED.create($$"$id"))
        return emptyList()
    }
}

internal object TitleReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> {
        val title = reading["title"] ?: return emptyList()
        if (title !is KsonString) {
            reading.error(title.location, SCHEMA_STRING_REQUIRED.create("title"))
            return emptyList()
        }
        return listOf(Title(title.value))
    }
}

internal object DefaultReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> = listOfNotNull(reading["default"]?.let(::Default))
}

internal object TypeReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> {
        return when (val type = reading["type"]) {
            null -> emptyList()
            is KsonString -> listOf(Type(listOf(type.value)))
            is KsonList -> {
                val types = stringEntries(type, reading, SCHEMA_TYPE_ARRAY_ENTRY_ERROR.create()).map { it.value }
                listOf(Type(types))
            }
            else -> {
                reading.error(type.location, SCHEMA_TYPE_TYPE_ERROR.create())
                emptyList()
            }
        }
    }
}

internal object PatternReader : KeywordReader {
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

internal object EnumReader : KeywordReader {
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
internal object ItemsAndAdditionalItemsReader : KeywordReader {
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

/** Reads `prefixItems`, a list of schemas for the leading items, and `items`, a schema for the items after them */
internal object PrefixItemsAndItemsReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> {
        val prefixItems = when (val value = reading["prefixItems"]) {
            null -> null
            is KsonList ->
                PrefixItems(value.elements.indices.map { reading.subschema(path("prefixItems", it.toString())) })
            else -> {
                reading.error(value.location, SCHEMA_ARRAY_REQUIRED.create("prefixItems"))
                null
            }
        }
        val items = if ("items" in reading) reading.jsonSchema(path("items"))?.let { Items(it, prefixItems) } else null
        return listOfNotNull(prefixItems, items)
    }

    override fun subschemaPaths(properties: Map<String, KsonValue>): List<List<ReferenceToken>> =
        schemasInList(properties, "prefixItems") + schemaAt(properties, "items")
}

internal object UniqueItemsReader : KeywordReader {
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
internal object PropertyKeywordsReader : KeywordReader {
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

internal object RequiredReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> {
        val required = reading["required"] ?: return emptyList()
        if (required !is KsonList) {
            reading.error(required.location, SCHEMA_ARRAY_REQUIRED.create("required"))
            return emptyList()
        }
        return listOf(Required(stringEntries(required, reading, SCHEMA_STRING_ARRAY_ENTRY_ERROR.create("required"))))
    }
}

internal object ConstReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> = listOfNotNull(reading["const"]?.let(::Const))
}

/** `then` and `else` are read even without an `if` schema, so their errors are reported */
internal object IfReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> {
        val condition = if ("if" in reading) reading.jsonSchema(path("if")) else null
        val then = if ("then" in reading) reading.jsonSchema(path("then")) else null
        val otherwise = if ("else" in reading) reading.jsonSchema(path("else")) else null
        return listOfNotNull(condition?.let { If(it, then, otherwise) })
    }

    override fun subschemaPaths(properties: Map<String, KsonValue>): List<List<ReferenceToken>> =
        schemaAt(properties, "if") + schemaAt(properties, "then") + schemaAt(properties, "else")
}

internal object DependenciesReader : KeywordReader {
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
                val notAString = SCHEMA_DEPENDENCIES_ARRAY_STRING_REQUIRED.create("dependencies")
                dependentRequired[name] = stringEntries(value, reading, notAString).toSet()
            } else {
                reading.jsonSchema(path("dependencies", name))?.let { dependentSchemas[name] = it }
            }
        }
        return listOf(DependentSchemas(dependentSchemas), DependentRequired(dependentRequired))
    }

    override fun subschemaPaths(properties: Map<String, KsonValue>): List<List<ReferenceToken>> =
        (properties["dependencies"] as? KsonObject)?.propertyLookup.orEmpty()
            .filterValues { it !is KsonList }.keys.map { path("dependencies", it) }
}

internal object DependentRequiredReader : KeywordReader {
    override fun read(reading: SchemaReading): List<Keyword> {
        val dependentRequired = reading["dependentRequired"] ?: return emptyList()
        if (dependentRequired !is KsonObject) {
            reading.error(dependentRequired.location, SCHEMA_OBJECT_REQUIRED.create("dependentRequired"))
            return emptyList()
        }
        val byProperty = dependentRequired.propertyLookup.mapNotNull { (name, names) ->
            if (names !is KsonList) {
                reading.error(names.location, SCHEMA_DEPENDENT_REQUIRED_LIST_REQUIRED.create())
                return@mapNotNull null
            }
            val notAString = SCHEMA_DEPENDENCIES_ARRAY_STRING_REQUIRED.create("dependentRequired")
            name to stringEntries(names, reading, notAString).toSet()
        }
        return listOf(DependentRequired(byProperty.toMap()))
    }
}

/** The entries of [list] that are strings.  Each other entry is reported as [notAString] and left out. */
private fun stringEntries(list: KsonList, reading: SchemaReading, notAString: Message): List<KsonString> =
    list.elements.mapNotNull { element ->
        if (element !is KsonString) reading.error(element.location, notAString)
        element as? KsonString
    }
