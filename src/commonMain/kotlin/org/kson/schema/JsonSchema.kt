package org.kson.schema
import org.kson.value.KsonNumber
import org.kson.value.KsonString
import org.kson.value.KsonValue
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
sealed interface Subschema

/** A schema that validates [KsonValue]s */
sealed interface JsonSchema: Subschema, Validator {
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
  data object Unreadable : NotASchema

  /** A schema object whose `$ref` does not resolve */
  data object DanglingRef : NotASchema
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
    val title: String?,
    val description: String?,
    val comment: String?,
    val default: KsonValue?,
    val definitions: Map<KsonString, JsonSchema>?,

    private val typeValidator: TypeValidator?,
    private val schemaValidators: List<JsonSchemaValidator>
) : JsonSchema {

  override fun descriptionWithDefault(): String {
    return description ?: title ?: synthesizeDescription() ?: GENERIC_OBJECT_SCHEMA_DESCRIPTION
  }

  /** A description from the structure of a lone `$ref` or combinator, or `null` when too generic to name. */
  private fun synthesizeDescription(): String? {
    val sole = schemaValidators.singleOrNull() ?: return null
    return when (sole) {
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
    return branch.soleRefValidator()?.refShortName()
  }

  private fun soleRefValidator(): RefValidator? = schemaValidators.singleOrNull() as? RefValidator

  /**
   * This schema plus the target of a lone `$ref` and each `allOf` member, transitively: all of them
   * constrain the same document.  Property schemas aren't followed, so a self-referential
   * `child: { $ref: node }` can't recurse, and a `$ref` to a target already followed on the way to it is skipped,
   * so neither can a `$ref` cycle.  A schema reached along several `allOf`/`$ref` paths is
   * visited once per path, which only gets expensive in schemas nobody writes.
   */
  private fun compositionSources(): List<JsonObjectSchema> {
    val sources = mutableListOf<JsonObjectSchema>()
    val pending = ArrayDeque(listOf(this to emptyList<RefValidator>()))
    while (pending.isNotEmpty()) {
      val (schema, followedRefs) = pending.removeFirst()
      sources.add(schema)
      val ref = schema.soleRefValidator()
      if (ref != null && followedRefs.none(ref::hasSameTargetAs)) {
        (ref.resolvedSchema() as? JsonObjectSchema)?.let { pending.add(it to followedRefs + ref) }
      }
      schema.schemaValidators.filterIsInstance<AllOfValidator>()
        .flatMap { it.allOf.filterIsInstance<JsonObjectSchema>() }
        .mapTo(pending) { it to followedRefs }
    }
    return sources
  }

  /**
   * Those of the [present] properties that `const` or `enum` fixes to a value set, directly or through a lone
   * `$ref`, across every [compositionSources] schema.  A property several of them pin is pinned to the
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

  /** The values this schema's lone validator restricts its target to, or `null` if it doesn't pin. */
  internal fun pinnedValues(): Set<KsonValue>? = schemaValidators.singleOrNull()?.pinnedValues()

  private fun ownRequiredProperties(): Set<String> =
    schemaValidators.filterIsInstance<RequiredValidator>()
      .firstOrNull()
      ?.required
      ?.mapTo(mutableSetOf()) { it.value } ?: emptySet()

  private fun ownPropertySchemas(): Map<KsonString, Subschema> =
    schemaValidators.filterIsInstance<PropertiesValidator>()
      .firstOrNull()
      ?.propertySchemas ?: emptyMap()

  override fun validate(ksonValue: KsonValue, messageSink: MessageSink, sourceContext: SourceContext) {
    if (typeValidator != null) {
      if (!typeValidator.validate(ksonValue, messageSink)) {
        // the wrong type: nothing else can meaningfully be checked
        return
      }
    }

    schemaValidators.forEach { validator ->
      validator.validate(ksonValue, messageSink, sourceContext)
    }
  }
}

/**
 * The most basic valid JsonSchema: `true` accepts all Json, `false` accepts none.
 */
internal class JsonBooleanSchema(val valid: Boolean) : JsonSchema {
  override fun descriptionWithDefault() = if (valid) "This schema accepts all JSON as valid" else "This schema rejects all JSON as invalid"
  override fun validate(ksonValue: KsonValue, messageSink: MessageSink, sourceContext: SourceContext) {
    if (valid) {
      return
    } else {
      messageSink.error(ksonValue.location, MessageType.SCHEMA_FALSE_SCHEMA_ERROR.create())
    }
  }
}

/**
 * The integer [ksonNumber] denotes, or `null` if it is not one.  JSON Schema counts "any number with a zero fractional
 * part" as an integer, however it is written: `1.0`, `1e2` and `1.5e1` are all integers.
 *
 * An integer beyond [Long]'s range is clamped to [Long.MAX_VALUE] or [Long.MIN_VALUE].  It is still an integer for
 * `type`, and as a length or count bound (`maxLength` and the like) it accepts exactly the instances the true value
 * would, since no real length or count reaches [Long.MAX_VALUE].
 */
internal fun asSchemaInteger(ksonNumber: KsonNumber): Long? {
  return when (val number = ksonNumber.value) {
    is NumberParser.ParsedNumber.Integer -> number.value
    is NumberParser.ParsedNumber.Decimal -> decimalAsSchemaInteger(number.asString)
  }
}

/**
 * Works on the decimal's text rather than its [Double], which is exact for any precision: `1.0000000000000001` is not
 * an integer, though as a [Double] it is `1.0`.
 *
 * @param decimal a valid JSON number with a fraction or exponent, its exponent marker normalized to `e`
 */
private fun decimalAsSchemaInteger(decimal: String): Long? {
  val negative = decimal.startsWith('-')
  val mantissa = decimal.removePrefix("-").substringBefore('e')
  val wholePart = mantissa.substringBefore('.')
  val allDigits = wholePart + mantissa.substringAfter('.', "")

  // Drop leading zeros (shifting the point left with them) and trailing zeros (which leave the point where it is):
  // what remains starts and ends with a non-zero digit, or is empty if the number is zero
  val significantDigits = allDigits.trimStart('0').trimEnd('0')
  if (significantDigits.isEmpty()) {
    return 0
  }
  val leadingZeros = allDigits.length - allDigits.trimStart('0').length

  // Where the decimal point falls in significantDigits once the exponent has moved it.  A huge exponent only needs to
  // be big enough to move the point past every digit, so bound it to keep this arithmetic from overflowing.
  val exponentText = decimal.substringAfter('e', "0")
  val exponent = exponentText.toLongOrNull()?.coerceIn(-EXPONENT_BOUND, EXPONENT_BOUND)
    ?: if (exponentText.startsWith('-')) -EXPONENT_BOUND else EXPONENT_BOUND
  val pointPosition = wholePart.length - leadingZeros + exponent

  // a non-zero digit after the point means a non-zero fractional part
  if (pointPosition < significantDigits.length) {
    return null
  }

  val clamped = if (negative) Long.MIN_VALUE else Long.MAX_VALUE
  // more digits than Long.MAX_VALUE (19) is out of range, and too many to build as a string
  if (pointPosition > Long.MAX_VALUE.toString().length) {
    return clamped
  }
  val integerDigits = significantDigits + "0".repeat((pointPosition - significantDigits.length).toInt())
  return (if (negative) "-$integerDigits" else integerDigits).toLongOrNull() ?: clamped
}

/** Larger than any digit count a document could hold, so moving the point this far puts it past every digit */
private const val EXPONENT_BOUND = 1_000_000_000_000L
