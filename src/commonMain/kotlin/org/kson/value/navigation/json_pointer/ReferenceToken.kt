package org.kson.value.navigation.json_pointer

import kotlin.jvm.JvmInline

/**
 * One reference token of a [JsonPointer], unescaped.  In an object it selects the property called [name], and in an
 * array the element at [arrayIndex].
 */
@JvmInline
value class ReferenceToken(val name: String) {
    /**
     * Returns this token as an array index if it is valid according to RFC 6901 section 4, and null otherwise.
     *
     * Note: this also returns null for numbers too large to be represented as an [Int]
     */
    val arrayIndex: Int?
        get() {
            val isDigits = name.isNotEmpty() && name.all { it in '0'..'9' }
            val hasLeadingZero = name.length > 1 && name.startsWith('0')
            return if (isDigits && !hasLeadingZero) name.toIntOrNull() else null
        }
}
