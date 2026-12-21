package org.kson.parser.messages

import org.kson.ast.renderForJsonString
import org.kson.parser.behavior.StringUnquoted
import org.kson.stdlibx.exceptions.ShouldNotHappenException

/**
 * Severity levels for messages
 */
enum class MessageSeverity {
    ERROR,
    WARNING
}

/**
 * Instances of [Message] are created with [MessageType.create]. [Message]s can be created during Parsing or
 * post-processing. Post-processing messages are created by any of the validators, for example
 * [org.kson.validation.IndentValidator] or [org.kson.schema.keywords.Keyword].
 *
 * Core parse messages (created during lexing/parsing) are wrapped in [CoreParseMessage] when they pass through
 * [org.kson.parser.KsonMarker.error]. All other messages from validators and post-processors remain unwrapped.
 */
interface Message {
    val type: MessageType

    /**
     * Ensure [Message] classes implement equals and hashcode so that messages behave well in collections
     * (being able to de-dupe in a Set for instance is important)
     */
    override operator fun equals(other: Any?): Boolean
    override fun hashCode(): Int

    override fun toString(): String

    companion object {
        /**
         * Returns true if this message results in a fatal parse error during the core parse in [org.kson.parser.Parser]
         */
        fun isFatalParseError(message: Message): Boolean =
            message is CoreParseMessage && message.type.severity == MessageSeverity.ERROR
    }
}

/**
 * A [Message] wrapper that delegates all behavior to the underlying message
 * but marks it as having been created during core parsing (lexing/parsing phase).
 *
 * This is only instantiated when messages pass through the parser,
 * indicating they were created before or during the parsing phase.
 */
class CoreParseMessage(private val delegate: Message) : Message by delegate


/**
 * Enum for all our user-facing messages.
 *
 * This keeps things organized for if/when we want to localize,
 * and also facilitates easy/robust testing against [MessageType] types (rather than for instance brittle string
 * matches on error message content)
 */
enum class MessageType(
    /**
     * The severity of this message type
     */
    val severity: MessageSeverity = MessageSeverity.ERROR
) {
    BLANK_SOURCE {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Unable to parse a blank file.  A KSON document must describe a value."
        }
    },
    EMBED_BLOCK_NO_CLOSE {
        override fun expectedArgs(): List<String> {
            return listOf("Embed delimiter")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val embedDelimiter = parsedArgs.getArg("Embed delimiter")
            return "Unclosed \"$embedDelimiter\""
        }
    },
    EOF_NOT_REACHED {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Unexpected trailing content. The previous content parsed as a complete KSON document."
        }
    },
    ONLY_UNEXPECTED_CONTENT {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Unexpected content. No content can be parsed as a KSON document."
        }
    },
    LIST_NO_CLOSE {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Unclosed list"
        }
    },
    LIST_NO_OPEN {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "This must close a list, but this is not a list"
        }
    },
    LIST_INVALID_ELEM {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Unable to parse this list element as a legal KSON value"
        }
    },
    OBJECT_BAD_INTERNALS {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Object properties must be `key: value` pairs"
        }
    },
    OBJECT_NO_CLOSE {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Unclosed object"
        }
    },
    OBJECT_NO_OPEN {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "This must close an object, but this is not an object"
        }
    },
    OBJECT_KEY_NO_VALUE {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "This object key must be followed by a value"
        }
    },
    OBJECT_KEYWORD_RESERVED_WORD {
        override fun expectedArgs(): List<String> {
            return listOf("Reserved Word")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val reservedWord = parsedArgs.getArg("Reserved Word")
            return "`$reservedWord` cannot be used as an object key"
        }
    },
    OBJECT_KEY_REQUIRES_QUOTES {
        override fun expectedArgs(): List<String> {
            return listOf("Object key")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val objectKey = parsedArgs.getArg("Object key")
            return "`$objectKey` must be quoted to be used as an object key: " +
                    "object keys are strings, and $UNQUOTED_STRING_START_RULE"
        }
    },
    IGNORED_OBJECT_END_DOT {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "This end-dot is ignored because this object is `{}`-delimited. " +
                    "End-dots only affect non-delimited objects"
        }
    },
    IGNORED_DASH_LIST_END_DASH {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "This end-dash is ignored because this list is `<>`-delimited. " +
                    "End-dashes only affect non-delimited dashed lists"
        }
    },
    STRING_NO_CLOSE {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Unclosed string"
        }
    },
    STRING_CONTROL_CHARACTER {
        override fun expectedArgs(): List<String> {
            return listOf("Control Character")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val badControlChars = parsedArgs.getArg("Control Character")
            require(badControlChars?.length == 1 || badControlChars == "\r\n") {
                "Expected arg to be a single control character or a CRLF"
            }

            val multiLineHint = if (badControlChars.endsWith('\n')) " (for multi-line text, use an Embed Block)" else ""
            return "Control characters must be escaped in strings$multiLineHint. " +
                    "This escape may be used instead: \"${renderForJsonString(badControlChars)}\""
        }
    },
    STRING_BAD_UNICODE_ESCAPE {
        override fun expectedArgs(): List<String> {
            return listOf("Unicode `\\uXXXX` Escape")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val badUnicodeEscape = parsedArgs.getArg("Unicode `\\uXXXX` Escape")
            return "Invalid Unicode code point: $badUnicodeEscape.  Must be a 4 digit hex number"
        }
    },
    STRING_BAD_ESCAPE {
        override fun expectedArgs(): List<String> {
            return listOf("\\-prefixed String Escape")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val badStringEscape = parsedArgs.getArg("\\-prefixed String Escape")
            return "Invalid string escape: $badStringEscape"
        }
    },
    STRING_BAD_QUOTE_ESCAPE {
        override fun expectedArgs(): List<String> {
            return listOf("Escaped Quote")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val escapedQuote = parsedArgs.getArg("Escaped Quote")
            return "Invalid string escape: \\$escapedQuote.  A string may only escape the quote that delimits it, " +
                    "so the backslash before this $escapedQuote is illegal"
        }
    },
    INVALID_DIGITS {
        override fun expectedArgs(): List<String> {
            return listOf("Unexpected Character")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val unexpectedCharacter = parsedArgs.getArg("Unexpected Character")
            return "Invalid character `$unexpectedCharacter` found in this number. $STRING_QUOTING_HINT"
        }
    },
    DANGLING_EXP_INDICATOR {
        override fun expectedArgs(): List<String> {
            return listOf("Exponent character: E or e")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val exponentCharacter = parsedArgs.getArg("Exponent character: E or e")
            return "Dangling exponent error: `$exponentCharacter` must be followed by an exponent. $STRING_QUOTING_HINT"
        }
    },
    LEADING_ZEROS {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Leading zeros are not allowed in numbers. $STRING_QUOTING_HINT"
        }
    },

    /**
     * Catch-all for characters we don't recognize as legal KSON that don't (yet?) have a more specific and
     * helpful error such as [OBJECT_NO_OPEN] or [DANGLING_LIST_DASH]
     */
    ILLEGAL_CHARACTERS {
        override fun expectedArgs(): List<String> {
            return listOf("The Illegal Characters")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val illegalCharacter = parsedArgs.getArg("The Illegal Characters")
            return "KSON does not allow \"$illegalCharacter\" here"
        }

    },
    LONE_CARRIAGE_RETURN(MessageSeverity.WARNING) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "A carriage return (\\r) should be followed by a newline (\\n)."
        }
    },
    ILLEGAL_MINUS_SIGN {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "A dash `-` must be followed by a space (to make a list element), " +
                    "or a number (to make a negative number). $STRING_QUOTING_HINT"
        }
    },
    DANGLING_DECIMAL {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "A decimal must be followed by digits. $STRING_QUOTING_HINT"
        }
    },
    DANGLING_LIST_DASH(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "A list dash `- ` must be followed by a value"
        }
    },
    EMPTY_COMMAS {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Redundant comma found. A comma must delimit a value, one comma per value"
        }
    },
    MAX_NESTING_LEVEL_EXCEEDED {
        override fun expectedArgs(): List<String> {
            return listOf("Max Nesting Level")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val maxNestingLevel = parsedArgs.getArg("Max Nesting Level")
            return "The nesting of objects and/or lists in this KSON " +
                    "exceeds the configured maximum supported nesting level of $maxNestingLevel"
        }
    },
    INTEGER_OVERFLOW {
        override fun expectedArgs(): List<String> {
            return listOf("Overflow Number")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val overflowNumber = parsedArgs.getArg("Overflow Number")
            return "The integer \"$overflowNumber\" is too large and cannot be represented."
        }
    },
    SCHEMA_ADDITIONAL_ITEMS_NOT_ALLOWED(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Allowed Count", "Actual Count")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val allowedCount = parsedArgs.getArg("Allowed Count")
            val actualCount = parsedArgs.getArg("Actual Count")
            return "Expected at most $allowedCount items, but found $actualCount"
        }
    },
    SCHEMA_ADDITIONAL_PROPERTIES_NOT_ALLOWED(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Property Name", "Schema Title", "Allowed Properties", "Allowed Patterns")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val propertyName = parsedArgs.getArg("Property Name")
            val schemaTitle = parsedArgs.getArg("Schema Title")
            val allowedProperties = parsedArgs.getArg("Allowed Properties")
            val allowedPatterns = parsedArgs.getArg("Allowed Patterns")
            val suffix = if (schemaTitle.isNullOrEmpty()) "" else " in $schemaTitle"
            val hasNames = !allowedProperties.isNullOrEmpty()
            val hasPatterns = !allowedPatterns.isNullOrEmpty()
            val allowedSuffix = when {
                hasNames && hasPatterns -> ". Allowed properties: $allowedProperties, or names matching $allowedPatterns"
                hasNames -> ". Allowed properties: $allowedProperties"
                hasPatterns -> ". Property names must match $allowedPatterns"
                else -> ""
            }
            return "Additional property '$propertyName' is not allowed$suffix$allowedSuffix"
        }
    },
    SCHEMA_ADDITIONAL_PROPERTY_SCHEMA_MISMATCH(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Property Name", "Schema Description")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val propertyName = parsedArgs.getArg("Property Name")
            val schemaDescription = parsedArgs.getArg("Schema Description")
            return "Property '$propertyName' must conform to '$schemaDescription'"
        }
    },
    SCHEMA_ANY_OF_VALIDATION_FAILED(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Value must match at least one sub-schema"
        }
    },
    SCHEMA_SUB_SCHEMA_ERRORS(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Sub-schema error summary")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val subSchemaErrors = parsedArgs.getArg("Sub-schema error summary")
            return "Value matches none of these sub-schemas:\n$subSchemaErrors"
        }
    },
    SCHEMA_OTHER_SUB_SCHEMA_ERRORS(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Sub-schema error summary")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val subSchemaErrors = parsedArgs.getArg("Sub-schema error summary")
            return "Other sub-schemas tried:\n$subSchemaErrors"
        }
    },
    SCHEMA_ARRAY_REQUIRED(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Schema Property Name")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val schemaPropertyName = parsedArgs.getArg("Schema Property Name")
            return "Schema property \"$schemaPropertyName\" must be an array"
        }
    },
    SCHEMA_BOOLEAN_REQUIRED(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Schema Property Name")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val schemaPropertyName = parsedArgs.getArg("Schema Property Name")
            return "Schema property \"$schemaPropertyName\" must be true or false"
        }
    },
    SCHEMA_CONTAINS_VALIDATION_FAILED(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Array must contain at least one item that matches the contains schema"
        }
    },
    SCHEMA_DEPENDENCIES_ARRAY_STRING_REQUIRED(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Schema Property Name")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val schemaPropertyName = parsedArgs.getArg("Schema Property Name")
            return "Property names in a \"$schemaPropertyName\" list must be strings"
        }
    },
    SCHEMA_DEPENDENT_REQUIRED_LIST_REQUIRED(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Each entry of \"dependentRequired\" must be a list of property names"
        }
    },
    SCHEMA_EMPTY_SCHEMA(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Schema must not be empty"
        }
    },
    SCHEMA_ENUM_VALUE_NOT_ALLOWED(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Allowed Values")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val allowedValues = parsedArgs.getArg("Allowed Values")
            return "Value must be one of: $allowedValues"
        }
    },
    SCHEMA_FALSE_SCHEMA_ERROR(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Schema always fails"
        }
    },
    SCHEMA_INTEGER_REQUIRED(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Schema Property Name")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val schemaPropertyName = parsedArgs.getArg("Schema Property Name")
            return "Schema property \"$schemaPropertyName\" must be an integer"
        }
    },
    SCHEMA_NOT_VALIDATION_FAILED(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Value must not match the specified schema"
        }
    },
    SCHEMA_NUMBER_REQUIRED(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Schema Property Name")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val schemaPropertyName = parsedArgs.getArg("Schema Property Name")
            return "Schema property \"$schemaPropertyName\" must be a number"
        }
    },
    SCHEMA_OBJECT_OR_BOOLEAN(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Schema must be an object or boolean"
        }
    },
    SCHEMA_OBJECT_REQUIRED(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Schema Property Name")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val schemaPropertyName = parsedArgs.getArg("Schema Property Name")
            return "Schema property \"$schemaPropertyName\" must be an object"
        }
    },
    SCHEMA_ONE_OF_VALIDATION_FAILED(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Value must match exactly one of the specified schemas"
        }
    },
    SCHEMA_ONE_OF_MULTIPLE_MATCHES(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Matched schemas")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val matchedSchemas = parsedArgs.getArg("Matched schemas")
            return "Must match only ONE schema, but matched: $matchedSchemas"
        }
    },
    SCHEMA_REQUIRED_PROPERTY_MISSING(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Missing Properties")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val missingProperties = parsedArgs.getArg("Missing Properties")
            return "Missing required properties: $missingProperties"
        }
    },
    SCHEMA_STRING_ARRAY_ENTRY_ERROR(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Schema Property Name")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val schemaPropertyName = parsedArgs.getArg("Schema Property Name")
            return "Schema \"$schemaPropertyName\" array entries must be strings"
        }
    },
    SCHEMA_STRING_REQUIRED(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Schema Property Name")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val schemaPropertyName = parsedArgs.getArg("Schema Property Name")
            return "Schema property \"$schemaPropertyName\" must be a string"
        }
    },
    SCHEMA_STRING_OR_EMBED_BLOCK_REQUIRED(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Schema Property Name")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val schemaPropertyName = parsedArgs.getArg("Schema Property Name")
            return "Schema property \"$schemaPropertyName\" must be a string or embed block"
        }
    },
    SCHEMA_TYPE_ARRAY_ENTRY_ERROR(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Schema \"type\" array entries must be strings"
        }
    },
    SCHEMA_TYPE_TYPE_ERROR(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Schema \"type\" must be a string or array of strings"
        }
    },
    SCHEMA_UNUSABLE(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Schema Problem Location", "Schema Problem")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val schemaProblemLocation = parsedArgs.getArg("Schema Problem Location")
            val schemaProblem = parsedArgs.getArg("Schema Problem")
            return "This document was not validated because its schema has problems.  " +
                    "First problem in the schema, at $schemaProblemLocation: $schemaProblem"
        }
    },
    SCHEMA_VALUE_MUST_BE_MULTIPLE_OF(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Multiple Of Value")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val multipleOfValue = parsedArgs.getArg("Multiple Of Value")
            return "Value must be multiple of $multipleOfValue"
        }
    },
    SCHEMA_STRING_LENGTH_TOO_SHORT(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Minimum Length", "Actual Length")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val minLength = parsedArgs.getArg("Minimum Length")
            val actualLength = parsedArgs.getArg("Actual Length")
            return "String length must be >= $minLength, but is $actualLength"
        }
    },
    SCHEMA_STRING_LENGTH_TOO_LONG(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Maximum Length", "Actual Length")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val maxLength = parsedArgs.getArg("Maximum Length")
            val actualLength = parsedArgs.getArg("Actual Length")
            return "String length must be <= $maxLength, but is $actualLength"
        }
    },
    SCHEMA_VALUE_TYPE_MISMATCH(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Property Name", "Expected Types", "Actual Type")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val propertyName = parsedArgs.getArg("Property Name")
            val expectedTypes = parsedArgs.getArg("Expected Types")
            val actualType = parsedArgs.getArg("Actual Type")
            val prefix = if (propertyName.isNullOrEmpty()) "" else "Property '$propertyName': "
            return "${prefix}Expected one of: $expectedTypes, but got: $actualType"
        }
    },
    SCHEMA_ARRAY_ITEMS_NOT_UNIQUE(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Items in this array must be unique"
        }
    },
    SCHEMA_VALUE_TOO_LARGE(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Maximum Value")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val maximum = parsedArgs.getArg("Maximum Value")
            return "Value must be <= $maximum"
        }
    },
    SCHEMA_VALUE_TOO_LARGE_EXCLUSIVE(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Exclusive Maximum Value")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val exclusiveMaximum = parsedArgs.getArg("Exclusive Maximum Value")
            return "Value must be < $exclusiveMaximum"
        }
    },
    SCHEMA_VALUE_TOO_SMALL(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Minimum Value")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val minimum = parsedArgs.getArg("Minimum Value")
            return "Value must be >= $minimum"
        }
    },
    SCHEMA_VALUE_TOO_SMALL_EXCLUSIVE(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Exclusive Minimum Value")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val exclusiveMinimum = parsedArgs.getArg("Exclusive Minimum Value")
            return "Value must be > $exclusiveMinimum"
        }
    },
    SCHEMA_VALUE_NOT_EQUAL_TO_CONST(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Required Value")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val requiredValue = parsedArgs.getArg("Required Value")
            return "Value must be exactly equal to $requiredValue"
        }
    },
    SCHEMA_ARRAY_TOO_LONG(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Maximum Number Of Items", "Actual Number Of Items")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val maxItems = parsedArgs.getArg("Maximum Number Of Items")
            val actualItems = parsedArgs.getArg("Actual Number Of Items")
            return "Array length must be <= $maxItems, but is $actualItems"
        }
    },
    SCHEMA_ARRAY_TOO_SHORT(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Minimum Number Of Items", "Actual Number Of Items")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val minItems = parsedArgs.getArg("Minimum Number Of Items")
            val actualItems = parsedArgs.getArg("Actual Number Of Items")
            return "Array length must be >= $minItems, but is $actualItems"
        }
    },
    SCHEMA_OBJECT_TOO_MANY_PROPERTIES(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Maximum Number Of Properties", "Actual Number Of Properties")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val maxProperties = parsedArgs.getArg("Maximum Number Of Properties")
            val actualProperties = parsedArgs.getArg("Actual Number Of Properties")
            return "Object must have <= $maxProperties properties, but has $actualProperties"
        }
    },
    SCHEMA_OBJECT_TOO_FEW_PROPERTIES(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Minimum Number Of Properties", "Actual Number Of Properties")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val minProperties = parsedArgs.getArg("Minimum Number Of Properties")
            val actualProperties = parsedArgs.getArg("Actual Number Of Properties")
            return "Object must have >= $minProperties properties, but has $actualProperties"
        }
    },
    SCHEMA_STRING_PATTERN_MISMATCH(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Pattern")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val pattern = parsedArgs.getArg("Pattern")
            return "String must match pattern: $pattern"
        }
    },
    SCHEMA_MISSING_REQUIRED_DEPENDENCIES(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Required by", "Missing property")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val requiredBy = parsedArgs.getArg("Required by")
            val missingProperty = parsedArgs.getArg("Missing property")
            return "Property '$missingProperty' is not provided, but it is required by '$requiredBy'"
        }
    },
    SCHEMA_DEPENDENCIES_SCHEMA_ERROR(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return listOf("Required by", "Schema error")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val requiredBy = parsedArgs.getArg("Required by")
            val schemaError = parsedArgs.getArg("Schema error")
            return "Error from '$requiredBy' dependency schema: '$schemaError'"
        }
    },
    PLAIN_OBJECT_PROPERTY_OVER_INDENTED(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Deceptive indentation. This property is indented deeper than the first property of its object, " +
                    "making it appear nested. Align it, or edit to fix the structure"
        }
    },
    PLAIN_OBJECT_PROPERTY_UNDER_INDENTED(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Deceptive indentation. This property is indented shallower than the first property of its " +
                    "object, making it appear to be outside an object that has not ended. Align it, or make the " +
                    "intended structure explicit with an end-dot `.` or delimiters `{}`"
        }
    },
    DELIMITED_OBJECT_PROPERTY_OVER_INDENTED(MessageSeverity.WARNING) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Misleading indentation. This property is indented deeper than the first property of this " +
                    "delimited object, so the object structure may be misread in spite of the delimiters. " +
                    "Consider aligning it so the shape matches the structure"
        }
    },
    DELIMITED_OBJECT_PROPERTY_UNDER_INDENTED(MessageSeverity.WARNING) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Misleading indentation. This property is indented shallower than the first property of this " +
                    "delimited object, so the object structure may be misread in spite of the delimiters. " +
                    "Consider aligning it so the shape matches the structure"
        }
    },
    PLAIN_LIST_ELEMENT_OVER_INDENTED(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Deceptive indentation. This element is indented deeper than the first element of its list, " +
                    "making it appear nested. Align it, or edit to fix the structure"
        }
    },
    PLAIN_LIST_ELEMENT_UNDER_INDENTED(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Deceptive indentation. This element is indented shallower than the first element of its " +
                    "list, making it appear to be outside a list that has not ended. Align it, or make the " +
                    "intended structure explicit with an end-dash `=` or delimiters `<>`"
        }
    },
    DELIMITED_LIST_ELEMENT_OVER_INDENTED(MessageSeverity.WARNING) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Misleading indentation. This element is indented deeper than the first element of this " +
                    "delimited list, so the list structure may be misread in spite of the delimiters. " +
                    "Consider aligning it so the shape matches the structure"
        }
    },
    DELIMITED_LIST_ELEMENT_UNDER_INDENTED(MessageSeverity.WARNING) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Misleading indentation. This element is indented shallower than the first element of this " +
                    "delimited list, so the list structure may be misread in spite of the delimiters. " +
                    "Consider aligning it so the shape matches the structure"
        }
    },
    PLAIN_OBJECT_PROPERTY_NESTING_ISSUE(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Deceptive indentation. This value is not indented deeper than its key, " +
                    "making it appear to be a separate entity rather than part of this property. " +
                    "Indent it to reflect this document's structure"
        }
    },
    DELIMITED_OBJECT_PROPERTY_NESTING_ISSUE(MessageSeverity.WARNING) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Misleading indentation. This value is not indented deeper than its key, " +
                    "so the object structure may be misread in spite of the delimiters. " +
                    "Consider indenting it so the shape matches the structure"
        }
    },
    PLAIN_LIST_ELEMENT_NESTING_ISSUE(MessageSeverity.ERROR) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Deceptive indentation. This value is not indented deeper than its dash, " +
                    "making it appear to be a separate entity rather than part of this element. " +
                    "Indent it to reflect this document's structure"
        }
    },
    DELIMITED_LIST_ELEMENT_NESTING_ISSUE(MessageSeverity.WARNING) {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Misleading indentation. This value is not indented deeper than its dash, " +
                    "so the list structure may be misread in spite of the delimiters. " +
                    "Consider indenting it so the shape matches the structure"
        }
    },
    OBJECT_DUPLICATE_KEY(MessageSeverity.WARNING) {
        override fun expectedArgs(): List<String> {
            return listOf("Key name")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val keyName = parsedArgs.getArg("Key name")
            return "Duplicate key \"$keyName\" in object"
        }
    },
    JSON_POINTER_BAD_START {
        override fun expectedArgs(): List<String> {
            return listOf("Bad Start Character")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val badStartChar = parsedArgs.getArg("Bad Start Character")
            return "JSON Pointer must start with '/' but found '$badStartChar' at position 0"
        }
    },
    JSON_POINTER_INVALID_CHARACTER {
        override fun expectedArgs(): List<String> {
            return listOf("Invalid Character")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val invalidChar = parsedArgs.getArg("Invalid Character")
            return "Invalid character in reference token: '$invalidChar'"
        }
    },
    JSON_POINTER_INVALID_ESCAPE {
        override fun expectedArgs(): List<String> {
            return listOf("Invalid Escape Character")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val invalidEscapeChar = parsedArgs.getArg("Invalid Escape Character")
            return "Invalid escape sequence: '~$invalidEscapeChar'. " +
                    "Valid escape sequences are '~0' for '~' and '~1' for '/'"
        }
    },
    JSON_POINTER_INCOMPLETE_ESCAPE {
        override fun expectedArgs(): List<String> {
            return emptyList()
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            return "Incomplete escape sequence '~' at end of token. Must be '~0' or '~1'. "
        }
    },
    SCHEMA_INVALID_REGEX {
        override fun expectedArgs(): List<String> {
            return listOf("Schema Property Name", "Pattern")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val schemaPropertyName = parsedArgs.getArg("Schema Property Name")
            val pattern = parsedArgs.getArg("Pattern")
            return "Schema property \"$schemaPropertyName\" contains an invalid regex pattern: $pattern"
        }
    },
    FATAL_PARSE_ERROR {
        override fun expectedArgs(): List<String> {
            return listOf("Error Detail")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val errorDetail = parsedArgs.getArg("Error Detail")
            return "Fatal parsing error: $errorDetail"
        }
    },
    SCHEMA_REF_RESOLUTION_FAILED {
        override fun expectedArgs(): List<String> {
            return listOf("Reference")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val reference = parsedArgs.getArg("Reference")
            return "Failed to resolve schema reference: $reference"
        }
    },
    SCHEMA_REF_CYCLE {
        override fun expectedArgs(): List<String> {
            return listOf("Reference")
        }

        override fun doFormat(parsedArgs: ParsedErrorArgs): String {
            val reference = parsedArgs.getArg("Reference")
            return "Schema reference \"$reference\" leads back to itself without reaching a schema"
        }
    };

    /**
     * Create a [Message] instance from this [MessageType].  The [args] expected here are defined in this
     * [MessageType]'s [expectedArgs].
     */
    fun create(vararg args: String?): Message {
        val givenArgs = ArrayList<String>()
        for ((index, value) in args.withIndex()) {
            requireNotNull(value) {
                "Illegal `null` arg at position $index of the given `args`.  Message arguments must not be `null`."
            }
            givenArgs.add(value)
        }
        val expectedArgs = expectedArgs()
        val numExpectedArgs = expectedArgs.size
        if (givenArgs.size != numExpectedArgs) {
            throw ShouldNotHappenException(
                "`${this::class.simpleName}.${this::create.name}` requires $numExpectedArgs arg(s) for: ${
                    renderArgList(expectedArgs, "`")
                }, but got ${givenArgs.size}: " + renderArgList(givenArgs)
            )
        }

        return MessageImpl(this, this.doFormat(ParsedErrorArgs(this, givenArgs)))
    }

    /**
     * Data class for messages ensures that
     */
    data class MessageImpl(override val type: MessageType,
                           private val renderedMessage: String) : Message {
        override fun toString(): String {
            return renderedMessage
        }
    }

    /**
     * The list of arguments this [MessageType] expects/requires to [create] a [Message], in the order they
     * are expected to be passed to [create]
     */
    protected abstract fun expectedArgs(): List<String>

    /**
     * Members must implement this to format themselves as [String]s, given arguments [parsedArgs].
     *
     * [parsedArgs] maps the arg names given by [expectedArgs] to the arg values passed to [create]
     *
     * These implementations are the home of all our user-facing message text: wording shared between
     * messages should be factored into constants in this file (see [UNQUOTED_STRING_START_RULE] and
     * [STRING_QUOTING_HINT]), and no message wording should be composed anywhere else.  Keeping every
     * string a user might see behind this method is what makes localization a tractable future
     * project: localizing these implementations localizes KSON's messages.
     */
    protected abstract fun doFormat(parsedArgs: ParsedErrorArgs): String

    /**
     * Lookup wrapper for [MessageType.create] arguments to protect against typo'ed lookups
     */
    protected class ParsedErrorArgs(private val messageType: MessageType, args: List<String>) {
        // zip the given args up with corresponding argName for lookups
        private val parsedArgs: Map<String, String> = messageType.expectedArgs().zip(args).toMap()

        /**
         * Get an arg by name, or error loudly if no such arg exists
         */
        fun getArg(argName: String): String? {
            if (parsedArgs[argName] != null) {
                return parsedArgs[argName]
            } else {
                // someone's asking for an invalid or typo'ed arg name
                throw IllegalArgumentException(
                    "Invalid arg name \"" + argName + "\" given for " + messageType::class.simpleName
                            + ".  \"" + argName + "\" is not defined in " + messageType::expectedArgs.name
                            + ": " + renderArgList(messageType.expectedArgs())
                )
            }
        }
    }

}

/**
 * User-facing statement of the rule enforced by [StringUnquoted.isUnquotedStartChar], shared by every
 * message that explains why a value cannot be an unquoted string.  If that rule ever changes, this
 * statement must change with it.
 */
internal const val UNQUOTED_STRING_START_RULE = "unquoted strings must start with a letter or `_`"

/**
 * Shared tip for messages diagnosing invalid numbers.  [org.kson.parser.Lexer] reads any value starting
 * with a digit or `-` as a number candidate, so a value rejected as a number may well be a string missing
 * its quotes---this tip teaches about that.
 */
internal const val STRING_QUOTING_HINT = "If a string was intended, add quotes: $UNQUOTED_STRING_START_RULE"

private fun renderArgList(args: List<String>, quote: String = "\"") = if (args.isEmpty()) {
    "[]"
} else {
    args.joinToString("$quote, $quote", "[ $quote", "$quote ]")
}
