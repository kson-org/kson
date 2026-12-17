package org.kson.schema

import org.kson.parser.*
import org.kson.parser.messages.MessageType.*
import org.kson.schema.validators.*
import org.kson.value.*
import org.kson.value.navigation.json_pointer.ReferenceToken

/**
 * Gives the schema at the root of a [SchemaDocumentIndex], and reports schema errors to a [MessageSink].
 */
internal object SchemaParser {
    /**
     * The schema at the root of [schemaDocumentIndex], or null when the root is [not a schema][NotASchema].
     * Reports its [errors][Subschema.errors] to [messageSink].
     */
    fun parseSchemaRoot(schemaDocumentIndex: SchemaDocumentIndex, messageSink: MessageSink): JsonSchema? {
        val root = schemaDocumentIndex.rootSchema
        root.errors.forEach { messageSink.error(it.location, it.message) }
        return root as? JsonSchema
    }
}

/**
 * Reads [value] as a subschema, looking up its subschemas and the schema its `$ref` names with [lookup].  What is
 * wrong with [value], and what is wrong with the subschemas below it, become the subschema's
 * [errors][Subschema.errors] in the order they are read.
 */
internal fun readSchema(value: KsonValue, lookup: SchemaLookup): Subschema = when (value) {
    is KsonBoolean -> JsonBooleanSchema(value.value)
    is KsonObject -> ObjectSchemaReader(value, lookup).read()
    else -> NotASchema.Unreadable(value)
}

/** Reads the schema object [schemaObject], looking up its subschemas and the schema its `$ref` names with [lookup] */
internal class ObjectSchemaReader(
    schemaObject: KsonObject,
    private val lookup: SchemaLookup
) {
    private val schemaProperties = schemaObject.propertyLookup
    private val messageSink = MessageSink()

    fun read(): Subschema {
        when (val ref = schemaProperties[$$"$ref"]) {
            is KsonString -> return readRef(ref)
            null -> Unit
            else -> messageSink.error(ref.location, SCHEMA_STRING_REQUIRED.create($$"$ref"))
        }

        return readKeywords()
    }

    private fun readKeywords(): JsonObjectSchema {
        reportNonStringId()

        val metadata = parseMetadata()
        val typeValidator = parseTypeValidator()

        // Order here drives the order errors land in messageSink; preserve it.
        val validators = buildList {
            addIfNotNull(parseNumericValidator("minimum", ::MinimumValidator))
            addIfNotNull(parseNumericValidator("maximum", ::MaximumValidator))
            addIfNotNull(parseNumericValidator("multipleOf", ::MultipleOfValidator))
            addIfNotNull(parseNumericValidator("exclusiveMinimum", ::ExclusiveMinimumValidator))
            addIfNotNull(parseNumericValidator("exclusiveMaximum", ::ExclusiveMaximumValidator))

            addIfNotNull(parseIntegerValidator("minLength", ::MinLengthValidator))
            addIfNotNull(parseIntegerValidator("maxLength", ::MaxLengthValidator))

            addIfNotNull(parsePatternValidator())

            addIfNotNull(parseEnumValidator())

            addIfNotNull(parseItemsValidator())

            addIfNotNull(parseSubSchemaValidator("contains", ::ContainsValidator))

            addIfNotNull(parseIntegerValidator("minItems", ::MinItemsValidator))
            addIfNotNull(parseIntegerValidator("maxItems", ::MaxItemsValidator))

            addIfNotNull(parseUniqueItemsValidator())

            addIfNotNull(parsePropertyValidators(metadata.title))

            addIfNotNull(parseRequiredValidator())

            addIfNotNull(parseIntegerValidator("minProperties", ::MinPropertiesValidator))
            addIfNotNull(parseIntegerValidator("maxProperties", ::MaxPropertiesValidator))

            addIfNotNull(schemaProperties["const"]?.let(::ConstValidator))

            addIfNotNull(parseSchemaListValidator("allOf", ::AllOfValidator))
            addIfNotNull(parseSchemaListValidator("anyOf", ::AnyOfValidator))
            addIfNotNull(parseSchemaListValidator("oneOf", ::OneOfValidator))

            addIfNotNull(parseSubSchemaValidator("not", ::NotValidator))

            addIfNotNull(parseIfThenElseValidator())

            addIfNotNull(parseDependenciesValidator())

            addIfNotNull(parseSubSchemaValidator("propertyNames", ::PropertyNamesValidator))
        }

        return JsonObjectSchema(
            messageSink.loggedMessages(),
            metadata.title, metadata.description, metadata.comment,
            metadata.default, metadata.definitions,
            listOfNotNull(typeValidator) + validators
        )
    }

    /**
     * The schema at [tokens] below this one.  Its errors become this schema's, in the order this schema reads its
     * subschemas.
     */
    private fun subschema(vararg tokens: String): Subschema {
        val schema = lookup.subschema(tokens.map(::ReferenceToken))
        schema.errors.forEach { messageSink.error(it.location, it.message) }
        return schema
    }

    /**
     * The [subschema] at [tokens] when it is a schema, or else null.  A keyword that holds one schema is not given
     * when what it holds is not a schema, though the errors there still become this schema's.
     */
    private fun jsonSchema(vararg tokens: String): JsonSchema? = subschema(*tokens) as? JsonSchema

    /**
     * A schema with a string `$ref`, which is its only keyword: Draft 7 ignores the keywords beside it, so they
     * are not read.  When the `$ref` names nothing, the schema object is [not a schema][NotASchema.DanglingRef].
     */
    private fun readRef(ref: KsonString): Subschema = when (val resolution = lookup.schemaNamedBy(ref.value)) {
        is SchemaResolution.Found -> JsonObjectSchema(
            emptyList(),
            null, null, null, null, null, listOf(RefValidator(ref, resolution.target))
        )
        is SchemaResolution.Failed -> NotASchema.DanglingRef(ref, resolution.failure)
    }

    /**
     * Parses a keyword whose value must be a JSON number into a validator built by [factory].
     * Reports [SCHEMA_NUMBER_REQUIRED] when the keyword is present but not a [KsonNumber].
     */
    private inline fun parseNumericValidator(
        key: String,
        factory: (Double) -> JsonSchemaValidator,
    ): JsonSchemaValidator? {
        val value = schemaProperties[key] ?: return null
        if (value !is KsonNumber) {
            messageSink.error(value.location, SCHEMA_NUMBER_REQUIRED.create(key))
            return null
        }
        return factory(value.value.asDouble)
    }

    /**
     * Parses a keyword whose value must be a schema integer (see [asSchemaInteger]) into a validator
     * built by [factory]. Reports [SCHEMA_INTEGER_REQUIRED] when the keyword is present but not a
     * [KsonNumber]; silently skips when the number exists but is not representable as an integer
     * (matching the original inline behavior).
     */
    private inline fun parseIntegerValidator(
        key: String,
        factory: (Long) -> JsonSchemaValidator,
    ): JsonSchemaValidator? {
        val value = schemaProperties[key] ?: return null
        if (value !is KsonNumber) {
            messageSink.error(value.location, SCHEMA_INTEGER_REQUIRED.create(key))
            return null
        }
        return asSchemaInteger(value)?.let(factory)
    }

    /**
     * Parses a keyword whose value is a single sub-schema (e.g. `contains`, `not`,
     * `propertyNames`) into a validator built by [factory].
     */
    private inline fun parseSubSchemaValidator(
        key: String,
        factory: (JsonSchema) -> JsonSchemaValidator,
    ): JsonSchemaValidator? {
        if (key !in schemaProperties) return null
        return jsonSchema(key)?.let(factory)
    }

    /**
     * Parses a keyword whose value must be a list of sub-schemas (e.g. `allOf`, `anyOf`, `oneOf`)
     * into a validator built by [factory]. Elements that are not schemas are skipped. Reports
     * [SCHEMA_ARRAY_REQUIRED] when the keyword is present but not a [KsonList].
     */
    private fun parseSchemaListValidator(
        key: String,
        factory: (List<JsonSchema>) -> JsonSchemaValidator,
    ): JsonSchemaValidator? {
        val value = schemaProperties[key] ?: return null
        if (value !is KsonList) {
            messageSink.error(value.location, SCHEMA_ARRAY_REQUIRED.create(key))
            return null
        }
        return factory(value.elements.indices.mapNotNull { jsonSchema(key, it.toString()) })
    }

    /**
     * The user-facing and nav metadata keywords parsed once at the top of a schema object.
     * Grouped to keep [read] focused on validator assembly.
     */
    private data class SchemaMetadata(
        val title: String?,
        val description: String?,
        val comment: String?,
        val default: KsonValue?,
        val definitions: Map<KsonString, JsonSchema>?,
    )

    /**
     * Parses `title`, `description`, `$comment`, `default`, and `definitions`. `title` accepts
     * only [KsonString]; `description` and `$comment` additionally accept [EmbedBlock].
     * `definitions` reads each sub-schema and keeps those that are schemas.
     */
    private fun parseMetadata(): SchemaMetadata {
        val title = schemaProperties["title"]?.let { titleValue ->
            if (titleValue is KsonString) {
                titleValue.value
            } else {
                messageSink.error(titleValue.location, SCHEMA_STRING_REQUIRED.create("title"))
                null
            }
        }
        val description = parseStringOrEmbedBlock("description")
        val comment = parseStringOrEmbedBlock($$"$comment")
        val default = schemaProperties["default"]
        val definitions = schemaProperties["definitions"]?.let { definitionsValue ->
            if (definitionsValue is KsonObject) {
                definitionsValue.propertyMap.entries.mapNotNull { (name, value) ->
                    jsonSchema("definitions", name)?.let { value.propName to it }
                }.toMap()
            } else {
                messageSink.error(definitionsValue.location, SCHEMA_OBJECT_REQUIRED.create("definitions"))
                null
            }
        }
        return SchemaMetadata(title, description, comment, default, definitions)
    }

    /**
     * Parses a keyword whose value may be either a [KsonString] or an [EmbedBlock], returning the
     * raw string content. Reports [SCHEMA_STRING_OR_EMBED_BLOCK_REQUIRED] for any other type.
     */
    private fun parseStringOrEmbedBlock(key: String): String? {
        val value = schemaProperties[key] ?: return null
        return when (value) {
            is KsonString -> value.value
            is EmbedBlock -> value.embedContent.value
            else -> {
                messageSink.error(value.location, SCHEMA_STRING_OR_EMBED_BLOCK_REQUIRED.create(key))
                null
            }
        }
    }

    /**
     * Parses the `type` keyword. Supports a single type string or an array of type strings; any
     * non-string array entry is reported as [SCHEMA_TYPE_ARRAY_ENTRY_ERROR], any non-string/array
     * value as [SCHEMA_TYPE_TYPE_ERROR].
     */
    private fun parseTypeValidator(): TypeValidator? {
        val typeValue = schemaProperties["type"] ?: return null
        return when (typeValue) {
            is KsonString -> TypeValidator(listOf(typeValue.value))
            is KsonList -> {
                val typeArrayEntries = ArrayList<String>()
                for (element in typeValue.elements) {
                    if (element is KsonString) {
                        typeArrayEntries.add(element.value)
                    } else {
                        messageSink.error(element.location, SCHEMA_TYPE_ARRAY_ENTRY_ERROR.create())
                    }
                }
                TypeValidator(typeArrayEntries)
            }
            else -> {
                messageSink.error(typeValue.location, SCHEMA_TYPE_TYPE_ERROR.create())
                null
            }
        }
    }

    /**
     * Parses the `properties` / `patternProperties` / `additionalProperties` cluster. These three
     * keywords coordinate to produce at most one [PropertiesValidator]. Returns `null` when none of
     * the three keywords are present. When `additionalProperties` is a boolean, the schema's [title],
     * declared property names, and `patternProperties` patterns are forwarded to
     * [AdditionalPropertiesBooleanValidator] so its error can describe what is allowed.
     */
    private fun parsePropertyValidators(title: String?): JsonSchemaValidator? {
        val propertySchemas = schemaProperties["properties"]?.let { properties ->
            if (properties is KsonObject) {
                properties.propertyMap.entries.associate { (name, value) ->
                    value.propName to subschema("properties", name)
                }
            } else {
                messageSink.error(properties.location, SCHEMA_OBJECT_REQUIRED.create("properties"))
                null
            }
        }

        val compiledPatterns = schemaProperties["patternProperties"]?.let { patternProperties ->
            if (patternProperties is KsonObject) {
                val validEntries = mutableListOf<CompiledPatternSchema>()
                for ((pattern, prop) in patternProperties.propertyMap.entries) {
                    runCatching { Regex(pattern) }
                        .onSuccess { regex ->
                            validEntries.add(CompiledPatternSchema(regex, subschema("patternProperties", pattern)))
                        }
                        .onFailure { messageSink.error(prop.propName.location, SCHEMA_INVALID_REGEX.create("patternProperties", pattern)) }
                }
                validEntries
            } else {
                messageSink.error(patternProperties.location, SCHEMA_OBJECT_REQUIRED.create("patternProperties"))
                null
            }
        }

        val additionalPropertiesValidator = schemaProperties["additionalProperties"]?.let {
            when (val schema = jsonSchema("additionalProperties")) {
                null -> null
                is JsonBooleanSchema -> AdditionalPropertiesBooleanValidator(
                    schema.valid,
                    title,
                    propertySchemas.orEmpty().keys.map { it.value },
                    compiledPatterns.orEmpty().map { it.regex.pattern })
                else -> AdditionalPropertiesSchemaValidator(schema)
            }
        }

        return if (propertySchemas != null || compiledPatterns != null || additionalPropertiesValidator != null) {
            PropertiesValidator(propertySchemas, compiledPatterns, additionalPropertiesValidator)
        } else {
            null
        }
    }

    /**
     * Parses the `pattern` keyword. The value must be a [KsonString] containing a valid regex.
     * An invalid regex is reported as [SCHEMA_INVALID_REGEX]; a non-string value as
     * [SCHEMA_STRING_REQUIRED].
     */
    private fun parsePatternValidator(): JsonSchemaValidator? {
        val pattern = schemaProperties["pattern"] ?: return null
        if (pattern !is KsonString) {
            messageSink.error(pattern.location, SCHEMA_STRING_REQUIRED.create("pattern"))
            return null
        }
        return runCatching { Regex(pattern.value) }
            .onFailure { messageSink.error(pattern.location, SCHEMA_INVALID_REGEX.create("pattern", pattern.value)) }
            .getOrNull()
            ?.let(::PatternValidator)
    }

    /**
     * Parses the `enum` keyword. The value must be a [KsonList]; non-list values are reported as
     * [SCHEMA_ARRAY_REQUIRED].
     */
    private fun parseEnumValidator(): JsonSchemaValidator? {
        val enum = schemaProperties["enum"] ?: return null
        if (enum !is KsonList) {
            messageSink.error(enum.location, SCHEMA_ARRAY_REQUIRED.create("enum"))
            return null
        }
        return EnumValidator(enum)
    }

    /**
     * Parses the `uniqueItems` keyword. The value must be a [KsonBoolean]; non-boolean values are
     * reported as [SCHEMA_BOOLEAN_REQUIRED].
     */
    private fun parseUniqueItemsValidator(): JsonSchemaValidator? {
        val uniqueItems = schemaProperties["uniqueItems"] ?: return null
        if (uniqueItems !is KsonBoolean) {
            messageSink.error(uniqueItems.location, SCHEMA_BOOLEAN_REQUIRED.create("uniqueItems"))
            return null
        }
        return UniqueItemsValidator(uniqueItems.value)
    }

    /**
     * Parses the `items` keyword. A [KsonList] value defines a tuple schema; any other value is
     * treated as a single schema applied to every item. Both paths pair with `additionalItems`
     * via [parseAdditionalItemsValidator] to build one [ItemsValidator].
     */
    private fun parseItemsValidator(): JsonSchemaValidator? {
        val itemsValue = schemaProperties["items"] ?: return null
        if (itemsValue is KsonList) {
            val tupleSchemas = itemsValue.elements.indices.map { subschema("items", it.toString()) }
            val additionalItems = parseAdditionalItemsValidator(tupleSchemas.size)
            return ItemsValidator(LeadingItemsTupleValidator(tupleSchemas), additionalItems)
        }
        val itemsSchema = jsonSchema("items") ?: return null
        val additionalItems = parseAdditionalItemsValidator(0)
        return ItemsValidator(LeadingItemsSchemaValidator(itemsSchema), additionalItems)
    }

    /**
     * Parses the `required` keyword. The value must be a [KsonList] of [KsonString] property
     * names; non-string entries are reported as [SCHEMA_STRING_ARRAY_ENTRY_ERROR], a non-list
     * value as [SCHEMA_ARRAY_REQUIRED].
     */
    private fun parseRequiredValidator(): JsonSchemaValidator? {
        val required = schemaProperties["required"] ?: return null
        if (required !is KsonList) {
            messageSink.error(required.location, SCHEMA_ARRAY_REQUIRED.create("required"))
            return null
        }
        val requiredArrayEntries = ArrayList<KsonString>()
        for (element in required.elements) {
            if (element is KsonString) {
                requiredArrayEntries.add(element)
            } else {
                messageSink.error(element.location, SCHEMA_STRING_ARRAY_ENTRY_ERROR.create("required"))
            }
        }
        return RequiredValidator(requiredArrayEntries)
    }

    /**
     * Parses the coordinated `if` / `then` / `else` trio. `then` and `else` are read even when `if` is absent
     * or is not a schema, so their errors are reported.  A `then` or `else` that is not a schema is left out.
     */
    private fun parseIfThenElseValidator(): JsonSchemaValidator? {
        val ifSchema = if ("if" in schemaProperties) jsonSchema("if") else null
        val thenSchema = if ("then" in schemaProperties) jsonSchema("then") else null
        val elseSchema = if ("else" in schemaProperties) jsonSchema("else") else null
        return ifSchema?.let { IfValidator(it, thenSchema, elseSchema) }
    }

    /**
     * Parses the `dependencies` keyword. Each entry in the dependencies object is either a list of
     * property names (array form) or a sub-schema; non-string entries in the array form are
     * reported as [SCHEMA_DEPENDENCIES_ARRAY_STRING_REQUIRED]. A non-object `dependencies` value
     * is reported as [SCHEMA_OBJECT_REQUIRED].
     */
    private fun parseDependenciesValidator(): JsonSchemaValidator? {
        val dependencies = schemaProperties["dependencies"] ?: return null
        if (dependencies !is KsonObject) {
            messageSink.error(dependencies.location, SCHEMA_OBJECT_REQUIRED.create("dependencies"))
            return null
        }
        val dependencyMap = buildMap<String, DependencyValidator> {
            dependencies.propertyLookup.forEach { (key, value) ->
                parseSingleDependency(key, value)?.let { put(key, it) }
            }
        }
        return DependenciesValidator(dependencyMap)
    }

    /**
     * Parses the `dependencies` entry for [key]: a [KsonList] of property names produces a
     * [DependencyValidatorArray]; any other value is read as a sub-schema and wrapped in a
     * [DependencyValidatorSchema]. Returns `null` when the value is not a schema so the key
     * is simply skipped.
     */
    private fun parseSingleDependency(key: String, value: KsonValue): DependencyValidator? {
        if (value is KsonList) {
            val dependencyArrayEntries = mutableSetOf<KsonString>()
            for (element in value.elements) {
                if (element is KsonString) {
                    dependencyArrayEntries.add(element)
                } else {
                    messageSink.error(element.location, SCHEMA_DEPENDENCIES_ARRAY_STRING_REQUIRED.create())
                }
            }
            return DependencyValidatorArray(dependencyArrayEntries)
        }
        return jsonSchema("dependencies", key)?.let(::DependencyValidatorSchema)
    }

    private fun parseAdditionalItemsValidator(tupleLength: Int): AdditionalItemsValidator? {
        return schemaProperties["additionalItems"]?.let { additionalItems ->
            when (additionalItems) {
                is KsonBoolean -> AdditionalItemsBooleanValidator(additionalItems.value, tupleLength)
                else -> jsonSchema("additionalItems")?.let(::AdditionalItemsSchemaValidator)
            }
        }
    }

    /** Reports an `$id` that isn't a string, as JSON Schema requires it to be one */
    private fun reportNonStringId() {
        val idValue = schemaProperties[$$"$id"] ?: return
        if (idValue !is KsonString) {
            messageSink.error(idValue.location, SCHEMA_STRING_REQUIRED.create($$"$id"))
        }
    }
}

/** Adds [element] to the receiver only when it is non-null. */
private fun <T : Any> MutableCollection<T>.addIfNotNull(element: T?) {
    if (element != null) add(element)
}
