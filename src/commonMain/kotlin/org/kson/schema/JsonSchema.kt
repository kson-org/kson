package org.kson.schema
import org.kson.value.KsonNumber
import org.kson.value.KsonString
import org.kson.value.KsonValue
import org.kson.parser.LoggedMessage
import org.kson.parser.MessageSink
import org.kson.parser.NumberParser
import org.kson.parser.messages.MessageType
import org.kson.schema.validators.AllOfValidator
import org.kson.schema.validators.AnyOfValidator
import org.kson.schema.validators.OneOfValidator
import org.kson.schema.validators.PropertiesValidator
import org.kson.schema.validators.RefValidator
import org.kson.schema.validators.RequiredValidator
import org.kson.schema.validators.TypeValidator
import org.kson.validation.SourceContext
import org.kson.validation.Validator

/** Fallback description used when a schema has no title, description, or recognizable structure to describe. */
private const val GENERIC_OBJECT_SCHEMA_DESCRIPTION = "JSON Object Schema"

/** A value read at a schema position */
sealed interface Subschema {
  /** The errors in this subschema and the subschemas below it */
  val errors: List<LoggedMessage>
}

/** A schema that validates [KsonValue]s */
sealed interface JsonSchema: Subschema, Validator {
  /** The keywords of this schema */
  val keywords: List<JsonSchemaValidator>

  /**
   * A guaranteed non-null description for this schema that may be used in user-facing messages.  Should be defaulted
   * to something reasonable (if not as helpful) when the schema provides neither a description nor a title
   */
  fun descriptionWithDefault(): String
  override fun validate(ksonValue: KsonValue, messageSink: MessageSink, sourceContext: SourceContext)
}

/** A value at a schema position that is not a schema */
internal sealed interface NotASchema : Subschema {
  /** A value that is neither an object nor a boolean */
  class Unreadable(value: KsonValue) : NotASchema {
    override val errors: List<LoggedMessage> =
      listOf(LoggedMessage(value.location, MessageType.SCHEMA_OBJECT_OR_BOOLEAN.create()))
  }

  /** A schema object whose `$ref` does not resolve */
  class DanglingRef(val ref: KsonString, failure: RefResolution.Failure) : NotASchema {
    override val errors: List<LoggedMessage> = listOf(
      LoggedMessage(ref.location, when (failure) {
        is RefResolution.NotFound -> MessageType.SCHEMA_REF_RESOLUTION_FAILED.create(ref.value)
        is RefResolution.MalformedPointer -> failure.message
      })
    )
  }
}

internal fun JsonSchema.isValid(
  ksonValue: KsonValue,
  messageSink: MessageSink,
  sourceContext: SourceContext = SourceContext()
): Boolean {
  val numErrors = messageSink.loggedMessages().size
  validate(ksonValue, messageSink, sourceContext)
  return messageSink.loggedMessages().size == numErrors
}

/**
 * The main [JsonSchema] object representation
 */
internal class JsonObjectSchema(
    override val errors: List<LoggedMessage>,
    val title: String?,
    val description: String?,
    val comment: String?,
    val default: KsonValue?,
    val definitions: Map<KsonString, JsonSchema>?,

    override val keywords: List<JsonSchemaValidator>
) : JsonSchema {

  /** The `$ref` of this schema */
  internal val ref: RefValidator? get() = keywords.filterIsInstance<RefValidator>().firstOrNull()

  override fun descriptionWithDefault(): String {
    return description ?: title ?: synthesizeDescription() ?: GENERIC_OBJECT_SCHEMA_DESCRIPTION
  }

  /** A description from the structure of a lone `$ref` or combinator, or `null` when too generic to name. */
  private fun synthesizeDescription(): String? {
    return when (val sole = keywords.singleOrNull { it !is TypeValidator }) {
      is RefValidator -> sole.refShortName()
      is OneOfValidator -> combinatorDescription("one of", sole.oneOf)
      is AnyOfValidator -> combinatorDescription("any of", sole.anyOf)
      is AllOfValidator -> combinatorDescription("all of", sole.allOf)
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

  /**
   * This schema plus the target of its `$ref` and each `allOf` member, transitively: all of them
   * constrain the same document.  Property schemas aren't followed, so a self-referential
   * `child: { $ref: node }` can't recurse, and a `$ref` to a target already followed on the way to it is skipped,
   * so neither can a `$ref` cycle.  A schema reached along several `allOf`/`$ref` paths is
   * visited once per path, which only gets expensive in schemas nobody writes.
   */
  private fun compositionSources(): List<JsonObjectSchema> {
    val sources = mutableListOf<JsonObjectSchema>()
    val pending = ArrayDeque(listOf(this to emptyList<JsonSchema>()))
    while (pending.isNotEmpty()) {
      val (schema, followedTargets) = pending.removeFirst()
      sources.add(schema)
      val target = schema.ref?.resolvedSchema()
      if (target is JsonObjectSchema && followedTargets.none { it === target }) {
        pending.add(target to followedTargets + target)
      }
      schema.keywords.filterIsInstance<AllOfValidator>()
        .flatMap { it.allOf.filterIsInstance<JsonObjectSchema>() }
        .mapTo(pending) { it to followedTargets }
    }
    return sources
  }

  /**
   * Those of the [present] properties that `const` or `enum` fixes to a value set, directly or through a `$ref`,
   * across every [compositionSources] schema.  A property several of them pin is pinned to the
   * intersection, which may be empty.
   */
  internal fun pinnedProperties(present: Set<String>): Map<String, Set<KsonValue>> {
    val pins = mutableMapOf<String, Set<KsonValue>>()
    compositionSources().forEach { source ->
      source.ownPinnedProperties(present).forEach { (property, values) ->
        pins[property] = pins[property]?.intersect(values) ?: values
      }
    }
    return pins
  }

  /** The properties required across every [compositionSources] schema. */
  internal fun requiredProperties(): Set<String> =
    compositionSources().flatMapTo(mutableSetOf()) { it.ownRequiredProperties() }

  /** The properties required or declared across every [compositionSources] schema. */
  internal fun knownProperties(): Set<String> =
    compositionSources().flatMapTo(mutableSetOf()) { source ->
      source.ownRequiredProperties() + source.ownPropertySchemas().keys.map { it.value }
    }

  private fun ownPinnedProperties(present: Set<String>): Map<String, Set<KsonValue>> =
    ownPropertySchemas().filterKeys { it.value in present }.mapNotNull { (name, propertySchema) ->
      (propertySchema as? JsonObjectSchema)?.pinnedValues()?.let { name.value to it }
    }.toMap()

  /** The values allowed by all of this schema's keywords that pin, or `null` if none of them pins */
  internal fun pinnedValues(): Set<KsonValue>? =
    keywords.mapNotNull { it.pinnedValues() }.reduceOrNull { pinned, next -> pinned intersect next }

  private fun ownRequiredProperties(): Set<String> =
    keywords.filterIsInstance<RequiredValidator>()
      .firstOrNull()
      ?.required
      ?.mapTo(mutableSetOf()) { it.value } ?: emptySet()

  private fun ownPropertySchemas(): Map<KsonString, Subschema> =
    keywords.filterIsInstance<PropertiesValidator>()
      .firstOrNull()
      ?.propertySchemas ?: emptyMap()

  override fun validate(ksonValue: KsonValue, messageSink: MessageSink, sourceContext: SourceContext) =
    validate(ksonValue, messageSink, ValidationContext(sourceContext, propertyName = null))

  /** Validates [ksonValue], which is a property's value when [context] names the property */
  internal fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) =
    keywords.forEach { it.validate(ksonValue, messageSink, context) }
}

/**
 * The most basic valid JsonSchema: `true` accepts all Json, `false` accepts none.
 */
internal class JsonBooleanSchema(val valid: Boolean) : JsonSchema {
  override val errors: List<LoggedMessage> get() = emptyList()
  override val keywords: List<JsonSchemaValidator> get() = emptyList()

  override fun descriptionWithDefault() = if (valid) "This schema accepts all JSON as valid" else "This schema rejects all JSON as invalid"
  override fun validate(ksonValue: KsonValue, messageSink: MessageSink, sourceContext: SourceContext) {
    if (valid) {
      return
    } else {
      messageSink.error(ksonValue.location, MessageType.SCHEMA_FALSE_SCHEMA_ERROR.create())
    }
  }
}

/** The integer [ksonNumber] denotes, or `null`: JSON Schema counts a decimal like `1.0` as an integer. */
internal fun asSchemaInteger(ksonNumber: KsonNumber): Long? {
  return when (ksonNumber.value) {
    is NumberParser.ParsedNumber.Integer -> ksonNumber.value.value
    is NumberParser.ParsedNumber.Decimal -> {
      if (ksonNumber.value.asString.matches(allZerosDecimalRegex)) {
        ksonNumber.value.value.toLong()
      } else {
        null
      }
    }
  }
}

private val allZerosDecimalRegex = Regex(".*\\.0*")
