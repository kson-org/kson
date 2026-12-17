package org.kson.schema.validators

import org.kson.value.KsonString
import org.kson.value.KsonValue
import org.kson.parser.MessageSink
import org.kson.parser.messages.MessageType.SCHEMA_REF_CYCLE
import org.kson.schema.*
import org.kson.uri.UriReference
import org.kson.value.navigation.json_pointer.FragmentPointer
import org.kson.value.navigation.json_pointer.fragmentPointer

/**
 * Validator for JSON Schema `$ref` references
 *
 * @param ref the `$ref`'s value
 * @param target the subschema [ref] names
 */
internal class RefValidator(
    private val ref: KsonString,
    private val target: Lazy<Subschema>
) : JsonSchemaValidator {
    private val chainEnd: RefChainEnd by lazy { followRefs(target.value) }

    /** The schema at the end of the chain of `$ref`s this one starts, or null when the chain reaches none */
    internal fun resolvedSchema(): JsonSchema? = (chainEnd as? RefChainEnd.Reached)?.subschema as? JsonSchema

    override fun pinnedValues(): Set<KsonValue>? = (resolvedSchema() as? JsonObjectSchema)?.pinnedValues()

    /**
     * A short name for the referenced schema: its `title`, else the last JSON Pointer token of
     * [ref] (`#/$defs/TaskModel` -> `TaskModel`), else `null`.
     */
    fun refShortName(): String? = (resolvedSchema() as? JsonObjectSchema)?.title ?: pointerTail(ref.value)

    /** Validates [ksonValue] against the schema this `$ref` leads to, or reports why it leads to none */
    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        when (val chainEnd = chainEnd) {
            is RefChainEnd.Reached -> when (val end = chainEnd.subschema) {
                is JsonSchema -> end.validate(ksonValue, messageSink, context.sourceContext)
                is NotASchema -> end.errors.forEach { messageSink.error(it.location, it.message) }
            }
            is RefChainEnd.Cycle ->
                messageSink.error(chainEnd.ref.location, SCHEMA_REF_CYCLE.create(chainEnd.ref.value))
        }
    }

    /**
     * Follows the `$ref` of [subschema] to its target, the target's `$ref` to its own target, and so on.  The chain
     * ends at a subschema without a `$ref` to follow, or at a `$ref` that leads back to a schema in the chain.
     * The whole chain is followed to its end, since following only one `$ref` at a time would never notice a cycle.
     */
    private fun followRefs(subschema: Subschema): RefChainEnd {
        val followed = mutableListOf<Subschema>()
        var current = subschema
        while (true) {
            val refKeyword = (current as? JsonObjectSchema)?.ref ?: return RefChainEnd.Reached(current)
            followed.add(current)
            val target = refKeyword.target.value
            if (followed.any { it === target }) return RefChainEnd.Cycle(refKeyword.ref)
            current = target
        }
    }

    /** Where a chain of `$ref`s ends */
    private sealed interface RefChainEnd {
        /** The chain ends at [subschema], which has no `$ref` to follow */
        data class Reached(val subschema: Subschema) : RefChainEnd

        /** The chain leads back to a schema in it at the `$ref` whose value is [ref] */
        data class Cycle(val ref: KsonString) : RefChainEnd
    }
}

/** The last token of a `$ref` fragment that is a rooted JSON Pointer, else `null`. */
private fun pointerTail(refString: String): String? {
    val pointer = (UriReference.parse(refString).fragmentPointer() as? FragmentPointer.Valid)?.pointer ?: return null
    return pointer.tokens.lastOrNull()?.name?.ifBlank { null }
}
