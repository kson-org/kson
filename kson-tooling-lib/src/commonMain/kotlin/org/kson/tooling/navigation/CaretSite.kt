package org.kson.tooling.navigation

import org.kson.ast.AstNode
import org.kson.parser.Coordinates
import org.kson.parser.Location
import org.kson.parser.Token
import org.kson.parser.TokenType
import org.kson.parser.behavior.StringQuote
import org.kson.parser.behavior.quotedstring.QuotedStringContentTransformer
import org.kson.stdlibx.exceptions.ShouldNotHappenException
import org.kson.tooling.ToolingDocument
import org.kson.walker.AstNodeWalker
import org.kson.walker.NodeChildren
import org.kson.walker.TreePointer
import org.kson.walker.navigateToLocationWithPointer

/**
 * What a caret in a document is on
 */
internal object CaretSite {
    /**
     * The value the caret is on, found from the last token the caret is inside or next to (never a comma or EOF):
     * - a value → that value, e.g. `[1, 2<caret>]` → `/1`
     * - a key → its property's value, e.g. `a<caret>: 1` → `/a`
     * - a colon, or the token right after one → that property's value, e.g. `a:<caret> 1` and `{a: <caret>}` → `/a`
     *
     * @return null when the caret is inside or next to no token (in a comment, or after `name: `), or the document
     *   doesn't parse
     */
    fun on(document: ToolingDocument, caret: Coordinates): TreePointer<AstNode>? {
        val token = document.meaningfulTokens.lastOrNull {
            it.tokenType !in SKIPPED_TOKENS && isPositionInsideToken(it, caret)
        } ?: return null
        val rootNode = document.rootAstNode ?: return null
        val (node, pointer) = AstNodeWalker.navigateToLocationWithPointer(rootNode, token.lexeme.location.start)
            ?: return null
        val tokenIndex = document.meaningfulTokens.indexOf(token)
        val previousToken = document.meaningfulTokens.getOrNull(tokenIndex - 1)

        if (AstNodeWalker.getChildren(node) !is NodeChildren.Object) {
            return pointer
        }

        val colon = when {
            token.tokenType == TokenType.COLON -> token
            previousToken?.tokenType == TokenType.COLON -> previousToken
            else -> null
        }
        val colonKey = colon
            ?.takeIf { Location.containsCoordinates(AstNodeWalker.getLocation(node), colon.lexeme.location.start) }
            ?.let { findPropertyNameBeforeColon(it, document.meaningfulTokens) }

        val name = colonKey ?: keyName(token, document.meaningfulTokens)
        return name?.let { pointer.child(it) } ?: pointer
    }
}

/** Tokens the caret is never on: a comma separates values, and EOF comes after them */
private val SKIPPED_TOKENS = setOf(TokenType.COMMA, TokenType.EOF)

/** The tokens that end a container: its closing delimiter, or the end-dot or end-dash of an undelimited one */
internal val CONTAINER_CLOSERS = setOf(
    TokenType.CURLY_BRACE_R,
    TokenType.SQUARE_BRACKET_R,
    TokenType.ANGLE_BRACKET_R,
    TokenType.DOT,
    TokenType.END_DASH
)

/**
 * Whether [position] is inside or next to [token], except right after a closer:
 * `<caret>xxx`, `x<caret>xx`, `xxx<caret>` and `<caret>}` are, `}<caret>` is not.
 */
internal fun isPositionInsideToken(
    token: Token?,
    position: Coordinates
): Boolean {
    val tokenLocation = token?.lexeme?.location ?: return false
    if (token.tokenType in CONTAINER_CLOSERS && position == tokenLocation.end) return false
    return Location.containsCoordinates(tokenLocation, position)
}

/**
 * The name of the key that [token] belongs to, with escapes decoded, or null when [token] isn't part of a key
 * - `name` → `name`
 * - `"caf\u00e9"`, from its text or either quote → `café`
 */
internal fun keyName(token: Token, meaningfulTokens: List<Token>): String? {
    val textIndex = when (token.tokenType) {
        TokenType.UNQUOTED_STRING -> return token.lexeme.text
        TokenType.STRING_CONTENT -> meaningfulTokens.indexOf(token)
        TokenType.STRING_CLOSE_QUOTE -> meaningfulTokens.indexOf(token) - 1
        TokenType.STRING_OPEN_QUOTE -> meaningfulTokens.indexOf(token) + 1
        else -> return null
    }

    val text = meaningfulTokens[textIndex]
    val openQuote = meaningfulTokens.getOrNull(textIndex - 1)

    if (text.tokenType != TokenType.STRING_CONTENT || openQuote?.tokenType != TokenType.STRING_OPEN_QUOTE) {
        throw ShouldNotHappenException("A key's text must sit between its quotes")
    }

    val stringQuote = StringQuote.fromChar(openQuote.lexeme.text.single())
    return QuotedStringContentTransformer(text.lexeme.text, text.lexeme.location, stringQuote).processedContent
}

/** The name of the key right before [colonToken], or null when there's no key there. */
internal fun findPropertyNameBeforeColon(colonToken: Token, meaningfulTokens: List<Token>): String? {
    val keyToken = meaningfulTokens.getOrNull(meaningfulTokens.indexOf(colonToken) - 1) ?: return null
    return keyName(keyToken, meaningfulTokens)
}
