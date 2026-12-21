package org.kson.schema
import org.kson.value.KsonNumber
import org.kson.value.KsonString
import org.kson.value.KsonValue
import org.kson.parser.LoggedMessage
import org.kson.parser.MessageSink
import org.kson.parser.NumberParser
import org.kson.parser.messages.MessageType
import org.kson.schema.keywords.*
import org.kson.schema.keywords.Annotation
import org.kson.schema.keywords.Enum
import org.kson.validation.SourceContext
import org.kson.validation.Validator

/** A value read at a schema position */
sealed interface Subschema {
  /** The errors in this subschema and the subschemas below it */
  val errors: List<LoggedMessage>
}

/** A schema that validates [KsonValue]s */
sealed interface JsonSchema: Subschema, Validator {
  /** The keywords of this schema */
  val keywords: List<Keyword>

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
    override val keywords: List<Keyword>
) : JsonSchema {

  /** This schema's [K] keyword, or null if it has none */
  inline fun <reified K : Keyword> keyword(): K? {
    require(K::class !in keywordCategories) { "${K::class.simpleName} is a category of keywords, not a keyword" }
    return keywords.firstNotNullOfOrNull { it as? K }
  }

  val title: String? get() = keyword<Title>()?.value
  val description: String? get() = keyword<Description>()?.value

  internal val ref: Ref? get() = keyword<Ref>()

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
      schema.keyword<AllOf>()?.members.orEmpty().filterIsInstance<JsonObjectSchema>()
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
  private fun pinnedValues(visited: Set<JsonObjectSchema> = emptySet()): Set<KsonValue>? {
    if (this in visited) return null
    return keywords.mapNotNull { keyword ->
      when (keyword) {
        is Const -> setOf(keyword.value)
        is Enum -> keyword.values.toSet()
        is Ref -> (keyword.resolvedSchema() as? JsonObjectSchema)?.pinnedValues(visited + this)
        else -> null
      }
    }.reduceOrNull { pinned, next -> pinned intersect next }
  }

  private fun ownRequiredProperties(): Set<String> =
    keyword<Required>()?.required?.mapTo(mutableSetOf()) { it.value } ?: emptySet()

  private fun ownPropertySchemas(): Map<KsonString, Subschema> = keyword<Properties>()?.byName ?: emptyMap()

  override fun validate(ksonValue: KsonValue, messageSink: MessageSink, sourceContext: SourceContext) =
    validate(ksonValue, messageSink, ValidationContext(sourceContext, propertyName = null))

  /** Validates [ksonValue], which is a property's value when [context] names the property */
  internal fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) =
    keywords.forEach {
      when (it) {
        is Assertion -> it.validate(ksonValue, messageSink, context)
        is Applicator -> it.validate(ksonValue, messageSink, context)
        is Annotation, is ReservedLocation -> Unit
      }
    }
}

/**
 * The most basic valid JsonSchema: `true` accepts all Json, `false` accepts none.
 */
internal class JsonBooleanSchema(val valid: Boolean) : JsonSchema {
  override val errors: List<LoggedMessage> get() = emptyList()
  override val keywords: List<Keyword> get() = emptyList()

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
