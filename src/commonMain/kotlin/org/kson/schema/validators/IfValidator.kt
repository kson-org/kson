package org.kson.schema.validators

import org.kson.value.KsonValue
import org.kson.parser.MessageSink
import org.kson.schema.JsonSchema
import org.kson.schema.ValidationContext
import org.kson.schema.isValid
import org.kson.validation.SourceContext
import org.kson.validation.ValidationMode

/**
 * The `if` keyword with the `then` and `else` beside it, which have no effect without it: [then] applies to an
 * instance that is valid by [condition], and [else] to one that is not.  [condition] itself constrains nothing.
 */
class IfValidator internal constructor(val condition: JsonSchema, val then: JsonSchema?, val `else`: JsonSchema?) :
    Applicator {

    override fun validate(ksonValue: KsonValue, messageSink: MessageSink, context: ValidationContext) {
        branchToApply(ksonValue, context.sourceContext)?.validate(ksonValue, messageSink, context.sourceContext)
    }

    private fun branchToApply(ksonValue: KsonValue, sourceContext: SourceContext): JsonSchema? =
        when (sourceContext.mode) {
            ValidationMode.FULL -> fullValidationBranch(ksonValue, sourceContext)
            ValidationMode.PARTIAL -> partialValidationBranch(ksonValue, sourceContext)
        }

    /** The `then` if [ksonValue] satisfies the `if`, otherwise the `else`. */
    private fun fullValidationBranch(ksonValue: KsonValue, sourceContext: SourceContext): JsonSchema? =
        if (ifHolds(ksonValue, sourceContext)) then else `else`

    /**
     * As [fullValidationBranch], except where the `if` holds only because partial validation skips constraints
     * such as `required` (`if: {required: [kind]}` holds for a value without `kind`).  Such a value gets the
     * `else`, as under full validation, provided the `else` accepts it or is missing.
     */
    private fun partialValidationBranch(ksonValue: KsonValue, sourceContext: SourceContext): JsonSchema? = when {
        !ifHolds(ksonValue, sourceContext) -> `else`
        ifHolds(ksonValue, sourceContext.copy(mode = ValidationMode.FULL)) -> then
        `else`?.isValid(ksonValue, MessageSink(), sourceContext) != false -> `else`
        else -> then
    }

    private fun ifHolds(ksonValue: KsonValue, sourceContext: SourceContext): Boolean =
        condition.isValid(ksonValue, MessageSink(), sourceContext)
}
