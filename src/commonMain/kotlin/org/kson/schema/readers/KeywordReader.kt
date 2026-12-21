package org.kson.schema.readers

import org.kson.parser.Location
import org.kson.parser.LoggedMessage
import org.kson.parser.MessageSink
import org.kson.parser.messages.Message
import org.kson.parser.messages.MessageType.SCHEMA_ARRAY_REQUIRED
import org.kson.parser.messages.MessageType.SCHEMA_INTEGER_REQUIRED
import org.kson.parser.messages.MessageType.SCHEMA_NUMBER_REQUIRED
import org.kson.parser.messages.MessageType.SCHEMA_OBJECT_REQUIRED
import org.kson.parser.messages.MessageType.SCHEMA_STRING_OR_EMBED_BLOCK_REQUIRED
import org.kson.schema.JsonSchema
import org.kson.schema.SchemaLookup
import org.kson.schema.Subschema
import org.kson.schema.asSchemaInteger
import org.kson.schema.keywords.Keyword
import org.kson.schema.keywords.Ref
import org.kson.value.EmbedBlock
import org.kson.value.KsonList
import org.kson.value.KsonNumber
import org.kson.value.KsonObject
import org.kson.value.KsonString
import org.kson.value.KsonValue
import org.kson.value.navigation.json_pointer.ReferenceToken

/** Reads keywords from the properties of a schema object */
internal fun interface KeywordReader {
    fun read(reading: SchemaReading): List<Keyword>

    /**
     * The paths to the subschemas under this reader's keywords.  For example, in
     * `{ properties: { a: {} }, items: [{}] }` the reader of `properties` declares `properties/a`, so its [read] can
     * read the subschema there but not at `items/0`.
     */
    fun subschemaPaths(properties: Map<String, KsonValue>): List<List<ReferenceToken>> = emptyList()
}

/** Gives one [KeywordReader] the properties and subschemas of a schema object, and collects the [errors] it finds */
internal class SchemaReading(
    private val properties: Map<String, KsonValue>,
    private val lookup: SchemaLookup,
    private val declaredPaths: Set<List<ReferenceToken>>,
    val ref: Ref?
) {
    private val messageSink = MessageSink()

    /** The errors found by the reader and in the subschemas it read, in reading order */
    val errors: List<LoggedMessage> get() = messageSink.loggedMessages()

    operator fun get(name: String): KsonValue? = properties[name]

    operator fun contains(name: String): Boolean = name in properties

    fun error(location: Location, message: Message) = messageSink.error(location, message)

    /** The subschema at [path] below the schema object.  Its errors are added to [errors]. */
    fun subschema(path: List<ReferenceToken>): Subschema {
        check(path in declaredPaths) { "A reader read the subschema at $path without declaring its path" }
        val schema = lookup.subschema(path)
        schema.errors.forEach { error(it.location, it.message) }
        return schema
    }

    fun jsonSchema(path: List<ReferenceToken>): JsonSchema? = subschema(path) as? JsonSchema
}

/** Reads [name], whose value must be a number */
internal fun number(name: String, keyword: (Double) -> Keyword) = KeywordReader { reading ->
    when (val value = reading[name]) {
        null -> emptyList()
        is KsonNumber -> listOf(keyword(value.value.asDouble))
        else -> {
            reading.error(value.location, SCHEMA_NUMBER_REQUIRED.create(name))
            emptyList()
        }
    }
}

/** Reads [name], whose value must be an integer.  A number that is not an integer gives no keyword and no error. */
internal fun integer(name: String, keyword: (Long) -> Keyword) = KeywordReader { reading ->
    when (val value = reading[name]) {
        null -> emptyList()
        is KsonNumber -> listOfNotNull(asSchemaInteger(value)?.let(keyword))
        else -> {
            reading.error(value.location, SCHEMA_INTEGER_REQUIRED.create(name))
            emptyList()
        }
    }
}

private fun schemaHolder(
    read: (SchemaReading) -> List<Keyword>,
    paths: (Map<String, KsonValue>) -> List<List<ReferenceToken>>
): KeywordReader = object : KeywordReader {
    override fun read(reading: SchemaReading) = read(reading)
    override fun subschemaPaths(properties: Map<String, KsonValue>) = paths(properties)
}

/** Reads [name], whose value is a schema */
internal fun schema(name: String, keyword: (JsonSchema) -> Keyword) = schemaHolder(
    { reading ->
        val schema = if (name in reading) reading.jsonSchema(path(name)) else null
        listOfNotNull(schema?.let(keyword))
    },
    { schemaAt(it, name) }
)

/** Reads [name], whose value must be an object of schemas.  Entries that are not schemas are skipped. */
internal fun schemaMap(name: String, keyword: (Map<String, JsonSchema>) -> Keyword) = schemaHolder(
    { reading ->
        val schemas = readSchemaMap(reading, name)?.mapNotNull { (propertyName, schema) ->
            (schema as? JsonSchema)?.let { propertyName.value to it }
        }?.toMap()
        listOfNotNull(schemas?.let(keyword))
    },
    { schemasInObject(it, name) }
)

/** Reads [name], whose value must be a list of schemas.  Elements that are not schemas are skipped. */
internal fun schemaList(name: String, keyword: (List<JsonSchema>) -> Keyword) = schemaHolder(
    { reading ->
        when (val value = reading[name]) {
            null -> emptyList()
            is KsonList -> {
                val schemas = value.elements.indices.mapNotNull { reading.jsonSchema(path(name, it.toString())) }
                listOf(keyword(schemas))
            }
            else -> {
                reading.error(value.location, SCHEMA_ARRAY_REQUIRED.create(name))
                emptyList()
            }
        }
    },
    { schemasInList(it, name) }
)

/** Reads [name], whose value must be a string or an embed block */
internal fun stringOrEmbedBlock(name: String, keyword: (String) -> Keyword) = KeywordReader { reading ->
    when (val value = reading[name]) {
        null -> emptyList()
        is KsonString -> listOf(keyword(value.value))
        is EmbedBlock -> listOf(keyword(value.embedContent.value))
        else -> {
            reading.error(value.location, SCHEMA_STRING_OR_EMBED_BLOCK_REQUIRED.create(name))
            emptyList()
        }
    }
}

/** Returns the subschemas in the object at [name] by property name, or null when there is no object at [name] */
internal fun readSchemaMap(reading: SchemaReading, name: String): Map<KsonString, Subschema>? =
    when (val value = reading[name]) {
        null -> null
        is KsonObject -> value.propertyMap.entries.associate { (key, property) ->
            property.propName to reading.subschema(path(name, key))
        }
        else -> {
            reading.error(value.location, SCHEMA_OBJECT_REQUIRED.create(name))
            null
        }
    }

internal fun schemaAt(properties: Map<String, KsonValue>, name: String): List<List<ReferenceToken>> =
    if (name in properties) listOf(path(name)) else emptyList()

internal fun schemasInObject(properties: Map<String, KsonValue>, name: String): List<List<ReferenceToken>> =
    (properties[name] as? KsonObject)?.propertyLookup.orEmpty().keys.map { path(name, it) }

internal fun schemasInList(properties: Map<String, KsonValue>, name: String): List<List<ReferenceToken>> =
    (properties[name] as? KsonList)?.elements.orEmpty().indices.map { path(name, it.toString()) }

internal fun path(vararg tokens: String): List<ReferenceToken> = tokens.map(::ReferenceToken)
