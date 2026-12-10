package org.kson.schema

import org.kson.CoreCompileConfig
import org.kson.KsonCore
import org.kson.parser.Location
import org.kson.parser.LoggedMessage
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType
import org.kson.schema.keywords.Properties
import org.kson.validation.SourceContext
import org.kson.value.KsonList
import org.kson.value.KsonObject
import org.kson.value.KsonValue
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Interface to tie together our Json Schema tests and give a home to our custom assertions for these tests
 */
interface JsonSchemaTest {
    /**
     * Pass a [sourceContext] carrying [org.kson.validation.ValidationMode.PARTIAL] to exercise
     * draft-mode validation; it defaults to a full validation.
     *
     * @param externalSchemaSources the sources of the external schema documents [schemaJson] references, by
     *   retrieval URI
     */
    fun assertKsonEnforcesSchema(ksonSource: String,
                                 schemaJson: String,
                                 shouldAcceptAsValid: Boolean,
                                 message: String? = null,
                                 sourceContext: SourceContext = SourceContext(),
                                 externalSchemaSources: Map<String, String> = emptyMap()) {
        val jsonSchema = assertValidSchema(schemaJson, message, externalSchemaSources)
        val parseResult = KsonCore.parseToAst(
            ksonSource.trimIndent(),
            coreCompileConfig = CoreCompileConfig(schemaJson = jsonSchema, sourceContext = sourceContext)
        )
        // accepted as valid if and only if we parsed without error
        val acceptedAsValid = parseResult.messages.isEmpty()

        assertEquals(
            shouldAcceptAsValid,
            acceptedAsValid,
            message)
    }

    /**
     * Pass a [sourceContext] carrying [org.kson.validation.ValidationMode.PARTIAL] to exercise
     * draft-mode validation; it defaults to a full validation.
     *
     * @param externalSchemaSources the sources of the external schema documents [schemaJson] references, by
     *   retrieval URI
     */
    fun assertKsonSchemaErrors(
        ksonSource: String,
        schemaJson: String,
        expectedParseMessageTypes: List<MessageType>,
        message: String? = null,
        sourceContext: SourceContext = SourceContext(),
        externalSchemaSources: Map<String, String> = emptyMap()): List<LoggedMessage> {
        val jsonSchema = assertValidSchema(schemaJson, externalSchemaSources = externalSchemaSources)
        val parseResult = KsonCore.parseToAst(
            ksonSource.trimIndent(),
            coreCompileConfig = CoreCompileConfig(schemaJson = jsonSchema, sourceContext = sourceContext)
        )

        assertTrue(parseResult.messages.isNotEmpty(), "Expected schema validation errors but got none")
        assertEquals(expectedParseMessageTypes, parseResult.messages.map { it.message.type })
        return parseResult.messages
    }

    fun assertKsonSchemaErrorAtLocation(
        ksonSource: String,
        schemaJson: String,
        expectedParseMessageTypes: List<MessageType>,
        expectedParseMessageLocation: List<Location>,
        message: String? = null
    ): List<LoggedMessage> {
        val messages = assertKsonSchemaErrors(
            ksonSource,
            schemaJson,
            expectedParseMessageTypes,
            message
        )
        assertEquals(expectedParseMessageLocation, messages.map { it.location })
        return messages
    }

    /**
     * Validates [ksonSource] against [schemaJson], a schema with errors of its own, and returns the messages from
     * validating.  Parsing [schemaJson] must report errors of exactly the [expectedSchemaMessageTypes].
     */
    fun validateAgainstSchemaWithErrors(
        ksonSource: String,
        schemaJson: String,
        expectedSchemaMessageTypes: List<MessageType>
    ): List<LoggedMessage> {
        val schemaParseResult = KsonCore.parseSchema(schemaJson)
        assertEquals(
            expectedSchemaMessageTypes,
            schemaParseResult.messages.map { it.message.type },
            "Parsing the schema should report these errors"
        )
        val jsonSchema = assertNotNull(schemaParseResult.jsonSchema, "Should produce a schema despite its errors")
        return KsonCore.parseToAst(
            ksonSource.trimIndent(),
            coreCompileConfig = CoreCompileConfig(schemaJson = jsonSchema)
        ).messages
    }

    /**
     * Assertion helper for testing that [source] is successfully parsed by the schema parser
     * (produces non-null jsonSchema) with no error messages, and that none of the schemas it holds has
     * two keywords of one class
     */
    fun assertValidSchema(
        source: String,
        message: String? = null,
        externalSchemaSources: Map<String, String> = emptyMap()
    ): JsonSchema {
        val messageSink = MessageSink()
        val schemaDocumentIndex = indexWithExternalDocuments(source, message, externalSchemaSources)
        val jsonSchema = SchemaParser.parseSchemaRoot(schemaDocumentIndex, messageSink)

        val parseMessages = messageSink.loggedMessages()
        assertTrue(
            parseMessages.isEmpty(), "Should have no error messages when parsing succeeds, got: " +
                    parseMessages.joinToString("\n") + message
        )
        assertNotNull(jsonSchema, "Should produce a non-null schema when parsing succeeds $message")
        schemaDocumentIndex.assertNoRepeatedKeywordClasses()

        return jsonSchema
    }

    /** The schema [source] holds, indexed with the documents it references, loaded from [externalSchemaSources] */
    private fun indexWithExternalDocuments(
        source: String,
        message: String?,
        externalSchemaSources: Map<String, String>
    ): SchemaDocumentIndex {
        val parsedSource = KsonCore.parseToAst(source)
        val rootValue =
            assertNotNull(parsedSource.ksonValue, "Schema should parse, got: ${parsedSource.messages} $message")
        val root = SchemaDocument(rootValue)
        val documents = mutableListOf<SchemaDocument>()
        var schemaDocumentIndex = SchemaDocumentIndex(root)
        while (schemaDocumentIndex.missingDocumentUris.isNotEmpty()) {
            for (uri in schemaDocumentIndex.missingDocumentUris) {
                val documentSource =
                    assertNotNull(externalSchemaSources[uri.toString()], "Missing schema fixture: $uri $message")
                val documentValue = assertNotNull(KsonCore.parseToAst(documentSource).ksonValue, uri.toString())
                documents.add(SchemaDocument(documentValue, uri))
            }
            schemaDocumentIndex = SchemaDocumentIndex(root, documents)
        }
        return schemaDocumentIndex
    }
}

/** The subschema of the property [name] among the `properties` of this schema */
internal fun JsonObjectSchema.propertySchema(name: String): Subschema =
    assertNotNull(keyword<Properties>()).byName.entries.single { (propertyName, _) -> propertyName.value == name }.value

/** Asserts that no object in this index's root document, read as a schema, has two keywords of one class */
internal fun SchemaDocumentIndex.assertNoRepeatedKeywordClasses() {
    root.value.selfAndDescendants().forEach { value ->
        val keywords = (schemaOf(value) as? JsonObjectSchema)?.keywords ?: return@forEach
        val classNames = keywords.map { it::class.simpleName }
        assertEquals(classNames.distinct(), classNames, "The schema at ${value.location} has two keywords of one class")
    }
}

private fun KsonValue.selfAndDescendants(): Sequence<KsonValue> = sequenceOf(this) + when (this) {
    is KsonObject -> propertyLookup.values.asSequence().flatMap { it.selfAndDescendants() }
    is KsonList -> elements.asSequence().flatMap { it.selfAndDescendants() }
    else -> emptySequence()
}
