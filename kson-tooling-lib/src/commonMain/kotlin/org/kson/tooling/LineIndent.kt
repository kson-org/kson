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

/** The tokens that end a container: its closing delimiter, or the end-dot or end-dash of an undelimited one */
private val CONTAINER_CLOSERS = setOf(
    TokenType.CURLY_BRACE_R,
    TokenType.SQUARE_BRACKET_R,
    TokenType.ANGLE_BRACKET_R,
    TokenType.DOT,
    TokenType.END_DASH
)

/**
 * An entry to put on the line being indented, so that parsing will tell us which object or list that entry joins
 *
 * A good placeholder must be complete, fit on one line, and not open or close anything, so that it won't change how
 * the lines around it parse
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
 * Returns null when the line is outside [document], inside an embed block, starts with a closer, or is somewhere an
 * entry wouldn't parse, such as after an unclosed `{`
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
        in CONTAINER_CLOSERS, in EMBED_PARTS -> null
        else -> indentByPlaceholder(lines, line, indentType, listOf(Placeholder.PROPERTY))
    }
}

private fun indentByPlaceholder(lines: List<String>, line: Int, indentType: IndentType, placeholders: List<Placeholder>): String? {
    // on a blank line both placeholders can land; keep the deepest, as that's where the user was just writing
    val landing = placeholders.mapNotNull { land(lines, line, it) }.maxByOrNull { it.depth } ?: return null
    return indentFor(landing, lines, indentType)
}

private fun land(lines: List<String>, line: Int, placeholder: Placeholder): PlaceholderLanding? {
    val linesWithPlaceholder = lines.toMutableList()
    linesWithPlaceholder[line] = placeholder.text
    val parsed = KsonCore.parseToAst(linesWithPlaceholder.joinToString("\n"), CoreCompileConfig(ignoreErrors = true))
    val root = (parsed.ast as? KsonRootImpl)?.rootNode ?: return null

    return if (isErrorAtOrBeforeLine(root, line)) null else findLanding(root, line)
}

private class PlaceholderLanding(
    val entry: AstNode,
    val container: AstNode,
    val owner: AstNode?, // the key or dash [container] belongs to, or null at the top level
    val depth: Int,
)

private fun findLanding(container: AstNode, line: Int, owner: AstNode? = null, depth: Int = 0): PlaceholderLanding? {
    val entries = entriesOf(container) ?: return null

    for (entry in entries) {
        if (entry.location.start.line == line) return PlaceholderLanding(entry, container, owner, depth)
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
 * The indent for the line [landing] is on
 *
 * When the line is after another entry in an object or list, match the first entry's indentation. When it's the first
 * entry, indent one level past its opener (`{`, `[`, `<`) or its owner (the key or dash it belongs to). Use the
 * opener unless there isn't one, or it's on the same line as the key, as in `k: {`
 *
 * Top-level entries have no owner, so without an opener they aren't indented
 */
private fun indentFor(landing: PlaceholderLanding, lines: List<String>, indentType: IndentType): String? {
    val firstEntry = entriesOf(landing.container)?.first() ?: return null
    if (firstEntry === landing.entry) {
        val owner = landing.owner
        val opener = landing.container.takeIf { isDelimited(it) }
        val anchor = when {
            opener == null -> owner ?: return ""
            owner is ObjectPropertyNodeImpl && opener.location.start.line == owner.location.start.line -> owner
            else -> opener
        }
        return whitespaceBefore(anchor, lines) + indentType.indentString
    }
    return whitespaceBefore(firstEntry, lines)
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

/** Whitespace that aligns a new line under [node], keeping tabs and converting everything else to spaces */
private fun whitespaceBefore(node: AstNode, lines: List<String>): String {
    val start = node.location.start
    return lines[start.line].take(start.column).map { if (it == '\t') '\t' else ' ' }.joinToString("")
}
