package org.kson.parser.behavior.quotedstring

import org.kson.ast.EmbedBlockNode
import org.kson.ast.FalseNode
import org.kson.ast.KsonRoot
import org.kson.ast.KsonRootImpl
import org.kson.ast.KsonValueNode
import org.kson.ast.KsonValueNodeError
import org.kson.ast.ListElementNodeImpl
import org.kson.ast.ListNode
import org.kson.ast.NullNode
import org.kson.ast.NumberNode
import org.kson.ast.ObjectKeyNodeImpl
import org.kson.ast.ObjectNode
import org.kson.ast.ObjectPropertyNodeImpl
import org.kson.ast.QuotedStringNode
import org.kson.ast.TrueNode
import org.kson.ast.UnquotedStringNode
import org.kson.parser.Location
import org.kson.parser.MessageSink
import org.kson.parser.behavior.Whitespace.isWhitespace
import org.kson.parser.behavior.StringQuote
import org.kson.parser.behavior.StringQuote.DoubleQuote
import org.kson.parser.behavior.StringQuote.SingleQuote
import org.kson.parser.messages.MessageType
import org.kson.stdlibx.exceptions.FatalParseException
import org.kson.stdlibx.exceptions.ShouldNotHappenException

/**
 * Validates that all strings for a given [KsonRoot] contain only valid KSON strings, i.e. strings which exactly follow
 * the JSON String rules specified in [Section 7. Strings of RFC8259](https://datatracker.ietf.org/doc/html/rfc8259#section-7),
 * with the single extension of allowing single-quoted strings, which behave symmetrically to double-quoted strings,
 * escaping `'` in place of `"` (see [StringQuote])
 */
class KsonStringValidator {
    fun validate(ast: KsonRoot, messageSink: MessageSink) {
        if (ast is KsonRootImpl) {
            validateNode(ast.rootNode, messageSink)
        }
    }

    private fun validateNode(node: KsonValueNode, messageSink: MessageSink) {
        when (node) {
            is ObjectNode -> validateObjectProperties(node, messageSink)
            is ListNode -> validateListElements(node, messageSink)
            is QuotedStringNode -> validateQuotedString(node, messageSink)
            is EmbedBlockNode -> {
                listOf(node.embedTagNode, node.embedContentNode)
                    .filterIsInstance<QuotedStringNode>()
                    .forEach { validateQuotedString(it, messageSink) }
            }
            // No validation needed for other node types
            is UnquotedStringNode,
            is NumberNode, is TrueNode, is FalseNode, is NullNode,
            is KsonValueNodeError -> {
                // No string validation needed
            }
        }
    }

    private fun validateObjectProperties(node: ObjectNode, messageSink: MessageSink) {
        node.properties.forEach { property ->
            if (property !is ObjectPropertyNodeImpl) return@forEach
            // Validate the key if it's a quoted string
            if (property.key is ObjectKeyNodeImpl) {
                val keyNode = property.key.key
                if (keyNode is QuotedStringNode) {
                    validateQuotedString(keyNode, messageSink)
                }
            }
            // Recursively validate the value
            validateNode(property.value, messageSink)
        }
    }

    private fun validateListElements(node: ListNode, messageSink: MessageSink) {
        node.elements.forEach { element ->
            if (element is ListElementNodeImpl) {
                validateNode(element.value, messageSink)
            }
        }
    }

    private fun validateQuotedString(node: QuotedStringNode, messageSink: MessageSink) {
        validateRawStringContent(node.rawStringContent, node.stringQuote, node.location, messageSink)
    }

    /**
     * Validates the raw string content for invalid escapes, invalid unicode escapes, and illegal control characters.
     *
     * @param rawContent The raw string content (excluding quotes)
     * @param stringQuote The [StringQuote] defining how [rawContent] is delimited
     * @param baseLocation The location of the STRING_CONTENT token in the source
     * @param messageSink The sink for reporting validation errors
     */
    private fun validateRawStringContent(
        rawContent: String,
        stringQuote: StringQuote,
        baseLocation: Location,
        messageSink: MessageSink
    ) {
        val scanner = StringContentScanner(rawContent, baseLocation)

        while (!scanner.eof()) {
            val char = scanner.peek()

            if (isIllegalControlChar(char)) {
                // a CRLF is a single newline, so report it as one problem
                val controlChars = if (char == '\r' && scanner.peekNext() == '\n') "\r\n" else char.toString()
                messageSink.error(
                    scanner.currentLocation(controlChars.length),
                    MessageType.STRING_CONTROL_CHARACTER.create(controlChars)
                )
                // Stop validating if we just hit a raw newline in this string. The user must decide whether this string
                // ends here or needs an escape, so any validation past this before that's resolved is noise
                if (controlChars.endsWith('\n')) {
                    break
                }
                repeat(controlChars.length) { scanner.advance() }
                continue
            }

            if (char == '\\') {
                val escapeStartLocation = scanner.currentLocation()
                scanner.advance()
                if (!scanner.eof() && isIllegalControlChar(scanner.peek())) {
                    // a backslash cannot escape a raw control character, so report this character with our illegal
                    // control character handling above rather than as an illegal escape sequence
                    continue
                }

                validateEscapeSequence(scanner, escapeStartLocation, stringQuote, messageSink)
            } else {
                scanner.advance()
            }
        }
    }

    /**
     * Returns true if the given character is an illegal control character, as defined in the JSON RFC8259 spec
     */
    private fun isIllegalControlChar(char: Char): Boolean = char.code in 0x00..0x1F

    private fun validateEscapeSequence(
        scanner: StringContentScanner,
        escapeStartLocation: Location,
        stringQuote: StringQuote,
        messageSink: MessageSink
    ) {
        if (scanner.eof()) {
            // Incomplete escape at end of string
            messageSink.error(escapeStartLocation, MessageType.STRING_BAD_ESCAPE.create("\\"))
            return
        }

        val nextChar = scanner.peek()
        if (nextChar == 'u') {
            validateUnicodeEscape(scanner, escapeStartLocation, messageSink)
        } else {
            validateRegularEscape(scanner, nextChar, stringQuote, escapeStartLocation, messageSink)
        }
    }

    private fun validateUnicodeEscape(
        scanner: StringContentScanner,
        escapeStartLocation: Location,
        messageSink: MessageSink
    ) {
        // Unicode escape - must be \uXXXX where X is hex digit
        // Collect up to 5 more chars (\u + 4 hex digits)
        val escapeBuilder = StringBuilder("\\")
        var charsConsumed = 0
        while (!scanner.eof() && charsConsumed < 5 && !isWhitespace(scanner.peek())) {
            escapeBuilder.append(scanner.peek())
            scanner.advance()
            charsConsumed++
        }

        val escapeText = escapeBuilder.toString()
        if (!isValidUnicodeEscape(escapeText)) {
            val errorLocation = Location.create(
                escapeStartLocation.start.line, escapeStartLocation.start.column,
                escapeStartLocation.start.line, escapeStartLocation.start.column + escapeText.length,
                escapeStartLocation.startOffset, escapeStartLocation.startOffset + escapeText.length
            )
            messageSink.error(errorLocation, MessageType.STRING_BAD_UNICODE_ESCAPE.create(escapeText))
        }
    }

    private fun validateRegularEscape(
        scanner: StringContentScanner,
        nextChar: Char,
        stringQuote: StringQuote,
        escapeStartLocation: Location,
        messageSink: MessageSink
    ) {
        val escapeError = when {
            isValidStringEscape(nextChar, stringQuote) -> null
            nextChar == SingleQuote.quoteChar || nextChar == DoubleQuote.quoteChar ->
                MessageType.STRING_BAD_QUOTE_ESCAPE.create(nextChar.toString())
            else -> MessageType.STRING_BAD_ESCAPE.create("\\$nextChar")
        }
        if (escapeError != null) {
            val errorLocation = Location.create(
                escapeStartLocation.start.line, escapeStartLocation.start.column,
                escapeStartLocation.start.line, escapeStartLocation.start.column + 2,
                escapeStartLocation.startOffset, escapeStartLocation.startOffset + 2
            )
            messageSink.error(errorLocation, escapeError)
        }
        scanner.advance() // consume the escaped character
    }

    /**
     * A string may escape any of [validNonQuoteEscapes], along with the quote that delimits it
     */
    private fun isValidStringEscape(escapedChar: Char, stringQuote: StringQuote): Boolean {
        return escapedChar in validNonQuoteEscapes || escapedChar == stringQuote.quoteChar
    }

    private fun isValidUnicodeEscape(unicodeEscapeText: String): Boolean {
        if (!unicodeEscapeText.startsWith("\\u")) {
            throw FatalParseException("Should only be asked to validate unicode escapes")
        }

        // clip off the `\u` to make this code point easier to inspect
        val unicodeCodePoint = unicodeEscapeText.replaceFirst("\\u", "")

        if (unicodeCodePoint.length != 4) {
            // must have four chars
            return false
        }

        for (codePointChar in unicodeCodePoint) {
            if (!validHexChars.contains(codePointChar)) {
                return false
            }
        }

        return true
    }

    /**
     * Scanner for character-by-character processing with position tracking.
     * Models after NumberParser.Scanner and JsonPointerParser.Scanner, but adds
     * line/column/offset tracking for error location reporting.
     */
    private class StringContentScanner(
        private val source: String,
        baseLocation: Location
    ) {
        private var currentIndex = 0
        private var currentLine = baseLocation.start.line
        private var currentColumn = baseLocation.start.column
        private var currentOffset = baseLocation.startOffset

        fun peek(): Char = if (!eof()) {
            source[currentIndex]
        } else {
            throw ShouldNotHappenException("`eof()` should be checked before calling this")
        }

        /**
         * The [Char] after [peek], or `null` if there is none
         */
        fun peekNext(): Char? = source.getOrNull(currentIndex + 1)

        fun advance() {
            if (!eof()) {
                val char = source[currentIndex++]
                if (char == '\n') {
                    currentLine++
                    currentColumn = 0
                } else {
                    currentColumn++
                }
                currentOffset++
            }
        }

        fun eof(): Boolean = currentIndex >= source.length

        fun currentLocation(length: Int = 1): Location = Location.create(
            currentLine, currentColumn,
            currentLine, currentColumn + length,
            currentOffset, currentOffset + length
        )
    }
}

/**
 * Enumerate the set of KSON string escapes valid in every quoted string for easy validation.  A string may also escape
 * the quote that delimits it (see [StringQuote]), and `\u` is also supported, but is validated separately against
 * [validHexChars]. Note that these are exactly the escapes allowed by [Section 7. Strings of RFC8259](https://datatracker.ietf.org/doc/html/rfc8259#section-7), minus the `"` escape
 */
private val validNonQuoteEscapes = setOf('\\', '/', 'b', 'f', 'n', 'r', 't')
private val validHexChars = setOf(
    '0', '1', '2', '3', '4', '5', '6', '7', '8', '9',
    'a', 'b', 'c', 'd', 'e', 'f', 'A', 'B', 'C', 'D', 'E', 'F'
)
