package org.kson.schema

import org.kson.parser.*
import org.kson.parser.messages.MessageType.*
import org.kson.schema.validators.*
import org.kson.uri.UriReference
import org.kson.value.*

/**
 * Parses a JSON Schema string into our JsonSchema model.
 */
internal object SchemaParser {
    /**
     * Parse the root of [schemaDocumentIndex] as a complete JSON Schema, not a sub-schema, or give null when the root
     * is [not a schema][NotASchema].  See [parseSchemaElement] for sub-schema parsing.
     */
    fun parseSchemaRoot(schemaDocumentIndex: SchemaDocumentIndex, messageSink: MessageSink): JsonSchema? =
        parseSchemaElement(
            schemaDocumentIndex.root.value, messageSink, schemaDocumentIndex.rootBaseUri, schemaDocumentIndex
        ) as? JsonSchema

    /**
     *  Parse [schemaValue] as a JSON sub-schema. See [parseSchemaRoot] for full schema parsing.
     *
     *  @param schemaValue The schema value to parse
     *  @param messageSink The message sink for errors
     *  @param currentBaseUri The current base URI context for resolving references
     *  @param schemaDocumentIndex The indexed documents for resolving $id and $ref references
     */
    fun parseSchemaElement(
        schemaValue: KsonValue,
        messageSink: MessageSink,
        currentBaseUri: UriReference,
        schemaDocumentIndex: SchemaDocumentIndex,
        propertyName: String? = null
    ): Subschema {
        return when (schemaValue) {
            is KsonBoolean -> JsonBooleanSchema(schemaValue.value)
            is KsonObject -> parseObjectSchema(schemaValue, messageSink, currentBaseUri, schemaDocumentIndex, propertyName = propertyName)
            else -> {
                messageSink.error(schemaValue.location, SCHEMA_OBJECT_OR_BOOLEAN.create())
                NotASchema.Unreadable
            }
        }
    }

    private fun parseObjectSchema(
        schemaObject: KsonObject,
        messageSink: MessageSink,
        currentBaseUri: UriReference,
        schemaDocumentIndex: SchemaDocumentIndex,
        propertyName: String? = null
    ): Subschema {
        val schemaProperties = schemaObject.propertyLookup

        when (val refOutcome = tryResolveRef(schemaObject, currentBaseUri, schemaDocumentIndex, messageSink)) {
            is RefOutcome.Resolved -> return refOutcome.schema
            is RefOutcome.Failed -> return NotASchema.DanglingRef
            is RefOutcome.NotPresent -> Unit // fall through to parse the remaining keywords
        }

        reportNonStringId(schemaObject, messageSink)
        val updatedBaseUri = currentBaseUri.withIdOf(schemaObject)

        val metadata = parseMetadata(schemaProperties, updatedBaseUri, schemaDocumentIndex, messageSink)
        val typeValidator = parseTypeValidator(schemaProperties, propertyName, messageSink)

        // Order here drives the order errors land in messageSink; preserve it.
        val validators = buildList {
            addIfNotNull(parseNumericValidator(schemaProperties, "minimum", messageSink, ::MinimumValidator))
            addIfNotNull(parseNumericValidator(schemaProperties, "maximum", messageSink, ::MaximumValidator))
            addIfNotNull(parseNumericValidator(schemaProperties, "multipleOf", messageSink, ::MultipleOfValidator))
            addIfNotNull(parseNumericValidator(schemaProperties, "exclusiveMinimum", messageSink, ::ExclusiveMinimumValidator))
            addIfNotNull(parseNumericValidator(schemaProperties, "exclusiveMaximum", messageSink, ::ExclusiveMaximumValidator))

            addIfNotNull(parseIntegerValidator(schemaProperties, "minLength", messageSink, ::MinLengthValidator))
            addIfNotNull(parseIntegerValidator(schemaProperties, "maxLength", messageSink, ::MaxLengthValidator))

            addIfNotNull(parsePatternValidator(schemaProperties, messageSink))

            addIfNotNull(parseEnumValidator(schemaProperties, messageSink))

            addIfNotNull(parseItemsValidator(schemaProperties, updatedBaseUri, schemaDocumentIndex, messageSink))

            addIfNotNull(parseSubSchemaValidator(schemaProperties, "contains", updatedBaseUri, schemaDocumentIndex, messageSink, ::ContainsValidator))

            addIfNotNull(parseIntegerValidator(schemaProperties, "minItems", messageSink, ::MinItemsValidator))
            addIfNotNull(parseIntegerValidator(schemaProperties, "maxItems", messageSink, ::MaxItemsValidator))

            addIfNotNull(parseUniqueItemsValidator(schemaProperties, messageSink))

            addIfNotNull(parsePropertyValidators(schemaProperties, metadata.title, updatedBaseUri, schemaDocumentIndex, messageSink))

            addIfNotNull(parseRequiredValidator(schemaProperties, messageSink))

            addIfNotNull(parseIntegerValidator(schemaProperties, "minProperties", messageSink, ::MinPropertiesValidator))
            addIfNotNull(parseIntegerValidator(schemaProperties, "maxProperties", messageSink, ::MaxPropertiesValidator))

            addIfNotNull(schemaProperties["const"]?.let(::ConstValidator))

            addIfNotNull(parseSchemaListValidator(schemaProperties, "allOf", updatedBaseUri, schemaDocumentIndex, messageSink, ::AllOfValidator))
            addIfNotNull(parseSchemaListValidator(schemaProperties, "anyOf", updatedBaseUri, schemaDocumentIndex, messageSink, ::AnyOfValidator))
            addIfNotNull(parseSchemaListValidator(schemaProperties, "oneOf", updatedBaseUri, schemaDocumentIndex, messageSink, ::OneOfValidator))

            addIfNotNull(parseSubSchemaValidator(schemaProperties, "not", updatedBaseUri, schemaDocumentIndex, messageSink, ::NotValidator))

            addIfNotNull(parseIfThenElseValidator(schemaProperties, updatedBaseUri, schemaDocumentIndex, messageSink))

            addIfNotNull(parseDependenciesValidator(schemaProperties, updatedBaseUri, schemaDocumentIndex, messageSink))

            addIfNotNull(parseSubSchemaValidator(schemaProperties, "propertyNames", updatedBaseUri, schemaDocumentIndex, messageSink, ::PropertyNamesValidator))
        }

        return JsonObjectSchema(
            metadata.title, metadata.description, metadata.comment,
            metadata.default, metadata.definitions,
            typeValidator, validators
        )
    }

    /**
     * Parses a keyword whose value must be a JSON number into a validator built by [factory].
     * Reports [SCHEMA_NUMBER_REQUIRED] when the keyword is present but not a [KsonNumber].
     */
    private inline fun parseNumericValidator(
        schemaProperties: Map<String, KsonValue>,
        key: String,
        messageSink: MessageSink,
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
        schemaProperties: Map<String, KsonValue>,
        key: String,
        messageSink: MessageSink,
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
     * `propertyNames`) into a validator built by [factory]. No validator is added when the
     * value is [not a schema][NotASchema] (the underlying parse reports the error).
     */
    private inline fun parseSubSchemaValidator(
        schemaProperties: Map<String, KsonValue>,
        key: String,
        updatedBaseUri: UriReference,
        schemaDocumentIndex: SchemaDocumentIndex,
        messageSink: MessageSink,
        factory: (JsonSchema) -> JsonSchemaValidator,
    ): JsonSchemaValidator? {
        val value = schemaProperties[key] ?: return null
        val schema = parseSchemaElement(value, messageSink, updatedBaseUri, schemaDocumentIndex)
        if (schema !is JsonSchema) return null
        return factory(schema)
    }

    /**
     * Parses a keyword whose value must be a list of sub-schemas (e.g. `allOf`, `anyOf`, `oneOf`)
     * into a validator built by [factory]. Elements that are not schemas are skipped. Reports
     * [SCHEMA_ARRAY_REQUIRED] when the keyword is present but not a [KsonList].
     */
    private fun parseSchemaListValidator(
        schemaProperties: Map<String, KsonValue>,
        key: String,
        updatedBaseUri: UriReference,
        schemaDocumentIndex: SchemaDocumentIndex,
        messageSink: MessageSink,
        factory: (List<JsonSchema>) -> JsonSchemaValidator,
    ): JsonSchemaValidator? {
        val value = schemaProperties[key] ?: return null
        if (value !is KsonList) {
            messageSink.error(value.location, SCHEMA_ARRAY_REQUIRED.create(key))
            return null
        }
        val entries = ArrayList<JsonSchema>()
        for (element in value.elements) {
            val schema = parseSchemaElement(element, messageSink, updatedBaseUri, schemaDocumentIndex)
            if (schema is JsonSchema) entries.add(schema)
        }
        return factory(entries)
    }

    /**
     * Outcome of the `$ref` short-circuit at the top of [parseObjectSchema].
     *
     * - [NotPresent]: no `$ref` keyword (or `$ref` was present but non-string, which was already
     *   reported). The caller continues parsing the remaining keywords.
     * - [Resolved]: `$ref` was a valid string that resolved; the caller returns [schema] directly
     *   without evaluating any other keyword.
     * - [Failed]: `$ref` was a string that failed to resolve; the error was reported and the
     *   caller returns [NotASchema.DanglingRef].
     */
    private sealed class RefOutcome {
        object NotPresent : RefOutcome()
        data class Resolved(val schema: JsonSchema) : RefOutcome()
        object Failed : RefOutcome()
    }

    /**
     * Handles the `$ref` short-circuit branch at the top of [parseObjectSchema]. See [RefOutcome]
     * for the three-way outcome.
     */
    private fun tryResolveRef(
        schemaObject: KsonObject,
        currentBaseUri: UriReference,
        schemaDocumentIndex: SchemaDocumentIndex,
        messageSink: MessageSink,
    ): RefOutcome {
        val refString = schemaObject.propertyLookup[$$"$ref"] ?: return RefOutcome.NotPresent
        if (refString !is KsonString) {
            messageSink.error(refString.location, SCHEMA_STRING_REQUIRED.create($$"$ref"))
            return RefOutcome.NotPresent
        }
        val target = when (val resolution = schemaDocumentIndex.resolveRef(refString.value, currentBaseUri)) {
            is RefResolution.Found -> resolution.target
            is RefResolution.Failure -> {
                reportUnresolvedRef(UnresolvedRef.MissingTarget(refString, resolution), messageSink)
                return RefOutcome.Failed
            }
        }
        val refValidator = RefValidator(target, schemaDocumentIndex, refString.value)
        return RefOutcome.Resolved(
            JsonObjectSchema(null, null, null, null, null, null, listOf(refValidator))
        )
    }

    /** Reports why [unresolvedRef] couldn't be followed */
    internal fun reportUnresolvedRef(unresolvedRef: UnresolvedRef, messageSink: MessageSink) {
        val ref = unresolvedRef.ref
        val message = when (unresolvedRef) {
            is UnresolvedRef.MissingTarget -> when (val failure = unresolvedRef.failure) {
                is RefResolution.NotFound -> SCHEMA_REF_RESOLUTION_FAILED.create(ref.value)
                is RefResolution.MalformedPointer -> failure.message
            }
            is UnresolvedRef.Cycle -> SCHEMA_REF_CYCLE.create(ref.value)
        }
        messageSink.error(ref.location, message)
    }

    /**
     * The user-facing and nav metadata keywords parsed once at the top of a schema object.
     * Grouped to keep [parseObjectSchema] focused on validator assembly.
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
     * `definitions` recursively parses each sub-schema and keeps those that are schemas.
     */
    private fun parseMetadata(
        schemaProperties: Map<String, KsonValue>,
        updatedBaseUri: UriReference,
        schemaDocumentIndex: SchemaDocumentIndex,
        messageSink: MessageSink,
    ): SchemaMetadata {
        val title = schemaProperties["title"]?.let { titleValue ->
            if (titleValue is KsonString) {
                titleValue.value
            } else {
                messageSink.error(titleValue.location, SCHEMA_STRING_REQUIRED.create("title"))
                null
            }
        }
        val description = parseStringOrEmbedBlock(schemaProperties, "description", messageSink)
        val comment = parseStringOrEmbedBlock(schemaProperties, $$"$comment", messageSink)
        val default = schemaProperties["default"]
        val definitions = schemaProperties["definitions"]?.let { definitionsValue ->
            if (definitionsValue is KsonObject) {
                definitionsValue.propertyMap.entries.mapNotNull { (_, value) ->
                    val schema = parseSchemaElement(value.propValue, messageSink, updatedBaseUri, schemaDocumentIndex)
                    (schema as? JsonSchema)?.let { value.propName to it }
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
    private fun parseStringOrEmbedBlock(
        schemaProperties: Map<String, KsonValue>,
        key: String,
        messageSink: MessageSink,
    ): String? {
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
    private fun parseTypeValidator(
        schemaProperties: Map<String, KsonValue>,
        propertyName: String?,
        messageSink: MessageSink,
    ): TypeValidator? {
        val typeValue = schemaProperties["type"] ?: return null
        return when (typeValue) {
            is KsonString -> TypeValidator(typeValue.value, propertyName)
            is KsonList -> {
                val typeArrayEntries = ArrayList<String>()
                for (element in typeValue.elements) {
                    if (element is KsonString) {
                        typeArrayEntries.add(element.value)
                    } else {
                        messageSink.error(element.location, SCHEMA_TYPE_ARRAY_ENTRY_ERROR.create())
                    }
                }
                TypeValidator(typeArrayEntries, propertyName)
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
    private fun parsePropertyValidators(
        schemaProperties: Map<String, KsonValue>,
        title: String?,
        updatedBaseUri: UriReference,
        schemaDocumentIndex: SchemaDocumentIndex,
        messageSink: MessageSink,
    ): JsonSchemaValidator? {
        val propertySchemas = schemaProperties["properties"]?.let { properties ->
            if (properties is KsonObject) {
                properties.propertyMap.entries.associate { (_, value) ->
                    value.propName to parseSchemaElement(value.propValue, messageSink, updatedBaseUri, schemaDocumentIndex, value.propName.value)
                }
            } else {
                messageSink.error(properties.location, SCHEMA_OBJECT_REQUIRED.create("properties"))
                null
            }
        }

        val compiledPatterns = schemaProperties["patternProperties"]?.let { patternProperties ->
            if (patternProperties is KsonObject) {
                val validEntries = mutableListOf<CompiledPatternSchema>()
                for ((_, prop) in patternProperties.propertyMap.entries) {
                    runCatching { Regex(prop.propName.value) }
                        .onSuccess { regex ->
                            val schema = parseSchemaElement(prop.propValue, messageSink, updatedBaseUri, schemaDocumentIndex)
                            validEntries.add(CompiledPatternSchema(regex, schema))
                        }
                        .onFailure { messageSink.error(prop.propName.location, SCHEMA_INVALID_REGEX.create("patternProperties", prop.propName.value)) }
                }
                validEntries
            } else {
                messageSink.error(patternProperties.location, SCHEMA_OBJECT_REQUIRED.create("patternProperties"))
                null
            }
        }

        val additionalPropertiesValidator = schemaProperties["additionalProperties"]?.let { additionalProperties ->
            when (additionalProperties) {
                is KsonBoolean -> AdditionalPropertiesBooleanValidator(
                    additionalProperties.value,
                    title,
                    propertySchemas.orEmpty().keys.map { it.value },
                    compiledPatterns.orEmpty().map { it.regex.pattern })
                else -> (parseSchemaElement(
                    additionalProperties, messageSink, updatedBaseUri, schemaDocumentIndex
                ) as? JsonSchema)?.let { AdditionalPropertiesSchemaValidator(it) }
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
    private fun parsePatternValidator(
        schemaProperties: Map<String, KsonValue>,
        messageSink: MessageSink,
    ): JsonSchemaValidator? {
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
    private fun parseEnumValidator(
        schemaProperties: Map<String, KsonValue>,
        messageSink: MessageSink,
    ): JsonSchemaValidator? {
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
    private fun parseUniqueItemsValidator(
        schemaProperties: Map<String, KsonValue>,
        messageSink: MessageSink,
    ): JsonSchemaValidator? {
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
    private fun parseItemsValidator(
        schemaProperties: Map<String, KsonValue>,
        updatedBaseUri: UriReference,
        schemaDocumentIndex: SchemaDocumentIndex,
        messageSink: MessageSink,
    ): JsonSchemaValidator? {
        val itemsValue = schemaProperties["items"] ?: return null
        if (itemsValue is KsonList) {
            val tupleSchemas = itemsValue.elements.mapNotNull {
                parseSchemaElement(it, messageSink, updatedBaseUri, schemaDocumentIndex) as? JsonSchema
            }
            val additionalItems = parseAdditionalItemsValidator(
                schemaProperties, tupleSchemas.size, messageSink, updatedBaseUri, schemaDocumentIndex
            )
            return ItemsValidator(LeadingItemsTupleValidator(tupleSchemas), additionalItems)
        }
        val itemsSchema = parseSchemaElement(itemsValue, messageSink, updatedBaseUri, schemaDocumentIndex)
        if (itemsSchema !is JsonSchema) return null
        val additionalItems = parseAdditionalItemsValidator(
            schemaProperties, 0, messageSink, updatedBaseUri, schemaDocumentIndex
        )
        return ItemsValidator(LeadingItemsSchemaValidator(itemsSchema), additionalItems)
    }

    /**
     * Parses the `required` keyword. The value must be a [KsonList] of [KsonString] property
     * names; non-string entries are reported as [SCHEMA_STRING_ARRAY_ENTRY_ERROR], a non-list
     * value as [SCHEMA_ARRAY_REQUIRED].
     */
    private fun parseRequiredValidator(
        schemaProperties: Map<String, KsonValue>,
        messageSink: MessageSink,
    ): JsonSchemaValidator? {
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
     * Parses the coordinated `if` / `then` / `else` trio. `then` and `else` are parsed even when `if` is absent
     * or is not a schema, so their errors are reported.  A `then` or `else` that is not a schema is left out.
     */
    private fun parseIfThenElseValidator(
        schemaProperties: Map<String, KsonValue>,
        updatedBaseUri: UriReference,
        schemaDocumentIndex: SchemaDocumentIndex,
        messageSink: MessageSink,
    ): JsonSchemaValidator? {
        val ifSchema = schemaProperties["if"]?.let {
            parseSchemaElement(it, messageSink, updatedBaseUri, schemaDocumentIndex) as? JsonSchema
        }
        val thenSchema = schemaProperties["then"]?.let {
            parseSchemaElement(it, messageSink, updatedBaseUri, schemaDocumentIndex) as? JsonSchema
        }
        val elseSchema = schemaProperties["else"]?.let {
            parseSchemaElement(it, messageSink, updatedBaseUri, schemaDocumentIndex) as? JsonSchema
        }
        return ifSchema?.let { IfValidator(it, thenSchema, elseSchema) }
    }

    /**
     * Parses the `dependencies` keyword. Each entry in the dependencies object is either a list of
     * property names (array form) or a sub-schema; non-string entries in the array form are
     * reported as [SCHEMA_DEPENDENCIES_ARRAY_STRING_REQUIRED]. A non-object `dependencies` value
     * is reported as [SCHEMA_OBJECT_REQUIRED].
     */
    private fun parseDependenciesValidator(
        schemaProperties: Map<String, KsonValue>,
        updatedBaseUri: UriReference,
        schemaDocumentIndex: SchemaDocumentIndex,
        messageSink: MessageSink,
    ): JsonSchemaValidator? {
        val dependencies = schemaProperties["dependencies"] ?: return null
        if (dependencies !is KsonObject) {
            messageSink.error(dependencies.location, SCHEMA_OBJECT_REQUIRED.create("dependencies"))
            return null
        }
        val dependencyMap = buildMap<String, DependencyValidator> {
            dependencies.propertyLookup.forEach { (key, value) ->
                parseSingleDependency(value, updatedBaseUri, schemaDocumentIndex, messageSink)?.let { put(key, it) }
            }
        }
        return DependenciesValidator(dependencyMap)
    }

    /**
     * Parses one entry of the `dependencies` map: a [KsonList] of property names produces a
     * [DependencyValidatorArray]; any other value is parsed as a sub-schema and wrapped in a
     * [DependencyValidatorSchema]. Returns `null` when the value is not a schema so the key
     * is simply skipped.
     */
    private fun parseSingleDependency(
        value: KsonValue,
        updatedBaseUri: UriReference,
        schemaDocumentIndex: SchemaDocumentIndex,
        messageSink: MessageSink,
    ): DependencyValidator? {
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
        val depSchema = parseSchemaElement(value, messageSink, updatedBaseUri, schemaDocumentIndex)
        if (depSchema !is JsonSchema) return null
        return DependencyValidatorSchema(depSchema)
    }

    private fun parseAdditionalItemsValidator(
        schemaProperties: Map<String, KsonValue>,
        tupleLength: Int,
        messageSink: MessageSink,
        currentBaseUri: UriReference,
        schemaDocumentIndex: SchemaDocumentIndex
    ): AdditionalItemsValidator? {
        return schemaProperties["additionalItems"]?.let { additionalItems ->
            when (additionalItems) {
                is KsonBoolean -> AdditionalItemsBooleanValidator(additionalItems.value, tupleLength)
                else -> (parseSchemaElement(
                    additionalItems,
                    messageSink,
                    currentBaseUri,
                    schemaDocumentIndex
                ) as? JsonSchema)?.let { AdditionalItemsSchemaValidator(it) }
            }
        }
    }
}

/** Adds [element] to the receiver only when it is non-null. */
private fun <T : Any> MutableCollection<T>.addIfNotNull(element: T?) {
    if (element != null) add(element)
}

/** Reports an `$id` that isn't a string, as JSON Schema requires it to be one */
private fun reportNonStringId(schemaObject: KsonObject, messageSink: MessageSink) {
    val idValue = schemaObject.propertyLookup[$$"$id"] ?: return
    if (idValue !is KsonString) {
        messageSink.error(idValue.location, SCHEMA_STRING_REQUIRED.create($$"$id"))
    }
}
