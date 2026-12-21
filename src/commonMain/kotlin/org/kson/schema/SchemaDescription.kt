package org.kson.schema

import org.kson.schema.keywords.*

/** Fallback description used when a schema has no title, description, or recognizable structure to describe. */
private const val GENERIC_OBJECT_SCHEMA_DESCRIPTION = "JSON Object Schema"

/** A name for this schema in messages: its `description` or `title`, else one built from its structure */
internal fun JsonSchema.descriptionWithDefault(): String = when (this) {
    is JsonBooleanSchema -> if (valid) "This schema accepts all JSON as valid" else "This schema rejects all JSON as invalid"
    is JsonObjectSchema -> description ?: title ?: synthesizeDescription() ?: GENERIC_OBJECT_SCHEMA_DESCRIPTION
}

/** A description from the structure of a lone `$ref` or combinator, or `null` when too generic to name. */
private fun JsonObjectSchema.synthesizeDescription(): String? {
    return when (val sole = keywords.singleOrNull { (it is Assertion || it is Applicator) && it !is Type }) {
        is Ref -> sole.refShortName()
        is OneOf -> combinatorDescription("one of", sole.branches)
        is AnyOf -> combinatorDescription("any of", sole.branches)
        is AllOf -> combinatorDescription("all of", sole.members)
        else -> null
    }
}

/** `null` as soon as any branch is anonymous: a partial list would read as the only allowed shapes. */
private fun combinatorDescription(prefix: String, branches: List<JsonSchema>): String? {
    if (branches.isEmpty()) return null
    val names = branches.map { branchName(it) ?: return null }
    return "$prefix: ${names.joinToString(", ")}"
}

private fun branchName(branch: JsonSchema): String? {
    if (branch !is JsonObjectSchema) return null
    branch.title?.let { return it }
    return branch.ref?.refShortName()
}
