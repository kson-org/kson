package org.kson.schema

import org.kson.parser.MessageSink
import org.kson.value.*

// schema todo capture file/location info from schema to link back to schema def?
/** A keyword of a schema */
interface JsonSchemaValidator {
    /** Reports each way [ksonValue] violates this keyword to [messageSink] */
    fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext)

    // schema todo introspection on the execution interface: this asks a validator what it *declares*,
    //   not whether a document passes.  It exists because a schema keeps only its compiled validators,
    //   so callers must recover declarations by casting (see JsonObjectSchema.ownPinnedProperties).
    //   If a third consumer needs that, give JsonObjectSchema a parsed declaration model instead and
    //   drop this method.
    /** The finite set of values this validator restricts its target to (const/enum), or null if it doesn't pin to a finite set. */
    fun pinnedValues(): Set<KsonValue>? = null
}

/**
 * This value as an object, null if it's not. An embed block counts as an object.
 */
internal fun KsonValue.asObjectInstance(): KsonObject? = when (this) {
    is KsonObject -> this
    is EmbedBlock -> asKsonObject()
    else -> null
}

/**
 * This value as a string, null if it's not. An embed block's contents count as a string.
 */
internal fun KsonValue.asStringInstance(): KsonString? = when (this) {
    is KsonString -> this
    is EmbedBlock -> embedContent
    else -> null
}

/**
 * Count Unicode code points in a string, not UTF-16 code units.
 * This is required by JSON Schema specification.
 */
internal fun countCodePoints(str: String): Int {
    var count = 0
    var index = 0
    while (index < str.length) {
        val char = str[index]
        index += if (char.isHighSurrogate() && index + 1 < str.length && str[index + 1].isLowSurrogate()) {
            // This is a surrogate pair, count as one code point
            2
        } else {
            // Regular character, count as one code point
            1
        }
        count++
    }
    return count
}
