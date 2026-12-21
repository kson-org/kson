package org.kson.tooling

import org.kson.CoreCompileConfig
import org.kson.KsonCore
import org.kson.ast.AstNode
import org.kson.ast.AstNodeError
import org.kson.ast.BoundaryStyle
import org.kson.ast.KsonRootImpl
import org.kson.ast.ListElementNodeImpl
import org.kson.ast.ListNode
import org.kson.ast.ObjectNode
import org.kson.ast.ObjectPropertyNodeImpl
import org.kson.parser.TokenType
import org.kson.tools.IndentType

private val EMBED_PARTS = setOf(TokenType.EMBED_CONTENT, TokenType.EMBED_CLOSE_DELIM)
private val CLOSERS = setOf(
    TokenType.CURLY_BRACE_R,
    TokenType.SQUARE_BRACKET_R,
    TokenType.ANGLE_BRACKET_R,
    TokenType.DOT,
    TokenType.END_DASH
)

/**
 * A stand-in entry put on the line being indented, so the parser can tell us which container that entry joins.
 * Each is the smallest complete entry of its kind: it has a value, fits on one line, and opens or closes nothing,
 * so it cannot change how the lines around it parse
 */
private enum class Placeholder(val text: String) {
    PROPERTY("pk: 0"),
    LIST_ELEMENT("- 0"),
}

/**
 * The whitespace to put before the content of [line] (zero-based) in [document], so that an entry there sits
 * where KSON's indent rules and the formatter expect it
 *
 * [indentType] is the indent added when the line starts a new level. Otherwise, the indent is copied
 * from the first entry of its object or list
 *
 * The line's current indent is ignored, so this works both for a blank line ENTER just made and for a line
 * that already has content, which editors also re-indent
 *
 * Returns null when there is no indent to suggest, because the line:
 * - is outside [document]
 * - is inside an embed block
 * - starts with a closing delimiter or end marker
 * - closes a delimiter after its entry, as in `b: 2 }`
 * - is somewhere no entry could go
 * - comes after a syntax error, such as an unclosed `{`
 */
internal fun indentForLine(document: ToolingDocument, line: Int, indentType: IndentType): String? {
    val lines = document.content.split("\n")
    if (line !in lines.indices) return null

    val firstTokenOnLine = document.tokens.firstOrNull { it.lexeme.location.start.line == line }

    return when (firstTokenOnLine?.tokenType) {
        null, TokenType.EOF -> indentByPlaceholder(lines, line, indentType, listOf(Placeholder.PROPERTY, Placeholder.LIST_ELEMENT))
        TokenType.COMMENT -> {
            // A comment goes with the next meaningful token. When there's no next meaningful token, the comment ends
            // the document and goes at column 0, unless the document has errors. In that case, the comment could be
            // inside an unclosed container. Since we can't be certain, we return `null`.
            val nextToken = document.meaningfulTokens.firstOrNull {
                it.lexeme.location.start.line > line && it.tokenType != TokenType.EOF
            } ?: return if (KsonCore.parseToAst(document.content).hasErrors()) null else ""
            val nextLine = nextToken.lexeme.location.start.line
            indentForLine(document, nextLine, indentType)
        }
        TokenType.LIST_DASH -> indentByPlaceholder(lines, line, indentType, listOf(Placeholder.LIST_ELEMENT))
        in CLOSERS, in EMBED_PARTS -> null
        else -> indentByPlaceholder(lines, line, indentType, listOf(Placeholder.PROPERTY))
    }
}

private fun indentByPlaceholder(lines: List<String>, line: Int, indentType: IndentType, placeholders: List<Placeholder>): String? {
    // on a blank line both placeholders can land; keep the deepest, as that's where the user was just writing
    val landing = placeholders.mapNotNull { land(lines, line, it) }.maxByOrNull { it.depth } ?: return null
    return indentFor(landing, lines, indentType)
}

private fun land(lines: List<String>, line: Int, placeholder: Placeholder): Landing? {
    val linesWithPlaceholder = lines.toMutableList()
    linesWithPlaceholder[line] = placeholder.text
    val parsed = KsonCore.parseToAst(linesWithPlaceholder.joinToString("\n"), CoreCompileConfig(ignoreErrors = true))
    val root = (parsed.ast as? KsonRootImpl)?.rootNode ?: return null

    return if (isErrorAtOrBeforeLine(root, line)) null else findLanding(root, line)
}

private class Landing(
    val entry: AstNode,       // the placeholder's own entry
    val container: AstNode,   // the object or list it joined
    val owner: AstNode?,      // the entry whose value is [container], or null when [container] is the document's root
    val depth: Int,           // how many containers enclose [container]
)

private fun findLanding(container: AstNode, line: Int, owner: AstNode? = null, depth: Int = 0): Landing? {
    val entries = entriesOf(container) ?: return null

    for (entry in entries) {
        if (entry.location.start.line == line) return Landing(entry, container, owner, depth)
        val value = when (entry) {
            is ObjectPropertyNodeImpl -> entry.value
            is ListElementNodeImpl -> entry.value
            else -> continue
        }
        findLanding(value, line, entry, depth + 1)?.let { return it }
    }
    return null
}

private fun isErrorAtOrBeforeLine(node: AstNode, line: Int): Boolean = when {
    node.location.start.line > line -> false
    node is AstNodeError -> true
    node is ObjectPropertyNodeImpl -> isErrorAtOrBeforeLine(node.value, line)
    node is ListElementNodeImpl -> isErrorAtOrBeforeLine(node.value, line)
    else -> entriesOf(node)?.any { isErrorAtOrBeforeLine(it, line) } ?: false
}

/**
 * The indent for the line [landing] is on.
 *
 * When the line is after another entry in an object or list, match the first entry's indentation. When it's the first
 * entry, indent one level past its opener (`{`, `[`, `<`) or its owner (the key or dash whose value it's in). Use the
 * opener unless there isn't one, or it's on the same line as the key, as in `k: {`.
 *
 * Top-level entries have no owner, so without an opener they aren't indented.
 */
private fun indentFor(landing: Landing, lines: List<String>, indentType: IndentType): String? {
    val firstEntry = entriesOf(landing.container)?.first() ?: return null
    if (firstEntry === landing.entry) {
        val owner = landing.owner
        val opener = landing.container.takeIf { isDelimited(it) }
        val anchor = when {
            opener == null -> owner ?: return ""
            owner is ObjectPropertyNodeImpl && opener.location.start.line == owner.location.start.line -> owner
            else -> opener
        }
        return whitespaceBefore(lines[anchor.location.start.line], anchor.location.start.column) + indentType.indentString
    }
    return whitespaceBefore(lines[firstEntry.location.start.line], firstEntry.location.start.column)
}

private fun entriesOf(node: AstNode): List<AstNode>? = when (node) {
    is ObjectNode -> node.properties
    is ListNode -> node.elements
    else -> null
}

private fun isDelimited(container: AstNode): Boolean = when (container) {
    is ObjectNode -> container.style == BoundaryStyle.DELIMITED
    is ListNode -> container.style == BoundaryStyle.DELIMITED
    else -> false
}

/** Whitespace as wide as the first [column] characters of [lineText], keeping its tabs */
private fun whitespaceBefore(lineText: String, column: Int): String =
    lineText.take(column).map { if (it == '\t') '\t' else ' ' }.joinToString("")
