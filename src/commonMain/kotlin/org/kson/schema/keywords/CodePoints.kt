package org.kson.schema.keywords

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
