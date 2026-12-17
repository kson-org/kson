package org.kson.schema

import org.kson.parser.MessageSink
import org.kson.validation.SourceContext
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

internal abstract class JsonNumberValidator : JsonSchemaValidator {
    final override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        if (ksonValue !is KsonNumber) {
            return
        }

        validateNumber(ksonValue, messageSink)
    }

    abstract fun validateNumber(node: KsonNumber, messageSink: MessageSink)
}

internal abstract class JsonArrayValidator : JsonSchemaValidator {
    final override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        if (ksonValue !is KsonList) {
            return
        }

        validateArray(ksonValue, messageSink, context.sourceContext)
    }

    abstract fun validateArray(node: KsonList, messageSink: MessageSink, sourceContext: SourceContext)
}

internal abstract class JsonObjectValidator : JsonSchemaValidator {
    final override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val ksonObject = if (ksonValue is KsonObject)
            ksonValue
        else if (ksonValue is EmbedBlock) {
            ksonValue.asKsonObject()
        } else {
            return
        }

        validateObject(ksonObject, messageSink, context.sourceContext)
    }

    abstract fun validateObject(node: KsonObject, messageSink: MessageSink, sourceContext: SourceContext)
}

internal abstract class JsonStringValidator : JsonSchemaValidator {
    final override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        val stringValue = when (ksonValue) {
            is KsonString -> ksonValue
            is EmbedBlock -> ksonValue.embedContent
            else -> return
        }

        validateString(stringValue, messageSink, context.sourceContext)
    }

    abstract fun validateString(node: KsonString, messageSink: MessageSink, sourceContext: SourceContext)

    /**
     * Count Unicode code points in a string, not UTF-16 code units.
     * This is required by JSON Schema specification.
     */
    protected fun countCodePoints(str: String): Int {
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
}
