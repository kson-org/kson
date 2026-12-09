package org.kson.tooling.navigation

import org.kson.ast.AstNode
import org.kson.parser.Coordinates
import org.kson.parser.Location
import org.kson.parser.Token
import org.kson.parser.TokenType
import org.kson.value.navigation.json_pointer.JsonPointer
import org.kson.walker.AstNodeWalker
import org.kson.walker.NodeChildren
import org.kson.walker.TreeNavigationResult
import org.kson.walker.TreePointer
import org.kson.walker.navigate
import org.kson.walker.navigateToLocationWithPointer
import org.kson.tooling.ToolingDocument

/** True when this position is at or beyond [other] in document (line, then column) order. */
internal fun Coordinates.isAtOrAfter(other: Coordinates): Boolean =
    line > other.line || (line == other.line && column >= other.column)

/**
 * Context information about a token at a specific location.
 *
 * @param lastToken The last token, other than a comma, that starts at or before the location
 * @param isInsideToken Whether the location is inside the token rather than past it
 */
private data class TokenContext(
    val lastToken: Token?,
    val isInsideToken: Boolean
)

/**
 * The result of resolving a caret position: the pointer through the document's AST from its root to
 * the target value, plus the span of the value the caret is currently authoring (the "placeholder").
 *
 * [placeholderLocation] is the half-typed value at the caret, which must not disqualify the schema branches it selects
 * among; it is null when the caret isn't on a string, number, or other single value. During narrowing the navigator
 * forgives validation errors raised inside this span, so the half-typed value never disqualifies a branch.
 *
 * [caretPastValueToken] is true when the caret sits at or beyond a committed string value's
 * close-quote token — the "value is finished" position (`key: 'value'|`) used to stop offering
 * value completions once the caret has moved past a quoted value.  It is false while the caret is
 * still inside the value (including between a string's quotes, `'|'` / `'ac|'`) and for non-value
 * contexts.  An unquoted scalar's end-of-token position (`key: value|`) is deliberately treated as
 * still authoring — mid-typing is the common completion trigger and clients prefix-filter — so it
 * never sets this flag.
 */
data class CaretPath(
    val pointer: TreePointer<AstNode>,
    val placeholderLocation: Location?,
    val caretPastValueToken: Boolean = false
)

/**
 * Builds a JSON Pointer path from the document root to a specific cursor
 * location in a KSON document.
 *
 * Operates entirely on a pre-parsed [ToolingDocument] — no re-parsing is performed.
 * Token-context analysis uses the document's [ToolingDocument.meaningfulTokens]
 * (WHITESPACE and COMMENT filtered out), and tree navigation uses the document's
 * raw AST via [AstNodeWalker] and its navigation extensions.
 *
 * Using the AST directly (rather than [org.kson.value.KsonValue]) means path
 * building works even on broken documents — error nodes in the AST are treated
 * as leaves that navigation passes through, while the surrounding tree structure
 * remains intact.
 *
 * The builder handles several cursor-position scenarios for completion:
 * - **Position after colon**: adds the property name to target the value being entered
 * - **Position after comma**: targets the object or list holding the comma
 * - **Position outside token**: removes the last path element to target the parent
 *
 * For the value the caret is on (hover, definition, `$ref`), see [CaretSite.on].
 *
 * @param document The pre-parsed KSON document
 * @param location The cursor position (zero-based line and column)
 */
class KsonValuePathBuilder(
    private val document: ToolingDocument,
    private val location: Coordinates
) {
    /**
     * Resolves the caret position into a [CaretPath]: the pointer to the target value plus
     * the placeholder span of the value the caret is authoring.
     *
     * The placeholder is derived from the same token context that drives path adjustment, so it is
     * known precisely at the point the pointer is built — no re-derivation from the parsed value by
     * caret coordinates is needed.
     *
     * A caret can also fall outside the tree entirely: a key with no `:` yet is not a keyword, so an
     * undelimited object ends at it and everything from there on is trailing content.
     *
     * @return The resolved [CaretPath], or null if the document is completely unparseable
     */
    fun buildCaretPath(): CaretPath? {
        // Analyze token context using meaningful (non-whitespace) tokens
        val tokenContext = analyzeTokenContext(location)

        val rootNode = document.rootAstNode
            ?: return if (document.content.isBlank()) CaretPath(TreePointer(JsonPointer.ROOT), null) else null

        afterCommaCaretPath(rootNode, tokenContext.lastToken)?.let { return it }

        // Navigate to the target node and build the path via the AST walker.  A caret with no token at
        // or before it sits before the tree, which starts at its first meaningful token.
        val navResult = tokenContext.lastToken?.let { navigateFromToken(rootNode, it, tokenContext.isInsideToken) }
            ?: return caretOutsideTreePath(rootNode)

        // Adjust the path based on token context (colon handling, boundary checks)
        return adjustPathForLocationContext(
            pointer = navResult.pointerFromRoot,
            lastToken = tokenContext.lastToken,
            targetNode = navResult.value,
            isLocationInsideToken = tokenContext.isInsideToken,
            meaningfulTokens = document.meaningfulTokens
        )
    }

    /**
     * Caret past the comma that follows [lastToken]: target the object or list the comma is in.  In a list, a second
     * comma directly after the first is an error element, and the error element is the target.
     * Returns null when the caret is not in this position, or when the comma is outside the tree.
     */
    private fun afterCommaCaretPath(rootNode: AstNode, lastToken: Token?): CaretPath? {
        val tokens = document.meaningfulTokens
        val comma = lastToken?.let { tokens.getOrNull(tokens.indexOf(it) + 1) }
            ?.takeIf { it.tokenType == TokenType.COMMA && location.isAtOrAfter(it.lexeme.location.end) }
            ?: return null
        val container = AstNodeWalker.navigateToLocationWithPointer(rootNode, comma.lexeme.location.end) ?: return null
        return CaretPath(container.pointerFromRoot, placeholderLocation = null)
    }

    /**
     * The [CaretPath] for a caret the parser placed nothing at: past the end of the tree in trailing
     * content, or before its start.  Resolves from the last token at or before the caret that IS in
     * the tree, as if the caret sat in the whitespace just after that token, so a key being typed
     * into an undelimited object—which ends that object—still completes against it.
     */
    private fun caretOutsideTreePath(rootNode: AstNode): CaretPath {
        val (anchor, navResult) = meaningfulTokensUpTo(location).asReversed().firstNotNullOfOrNull { token ->
            navigateFromToken(rootNode, token, isInsideToken = false)?.let { token to it }
        } ?: return CaretPath(TreePointer(JsonPointer.ROOT), null)

        val caretPath = adjustPathForLocationContext(
            pointer = navResult.pointerFromRoot,
            lastToken = anchor,
            targetNode = navResult.value,
            isLocationInsideToken = false,
            meaningfulTokens = document.meaningfulTokens
        )
        return caretPath.copy(pointer = enclosingObjectPointer(rootNode, caretPath.pointer))
    }

    /**
     * [pointer] with any trailing list segments dropped.  A key belongs to an object, so a key typed
     * under a list belongs to the object that owns the list: `tags:\n  - red\nother: x` reads `other`
     * as a property of the object holding `tags`, not as part of the list.
     */
    private fun enclosingObjectPointer(rootNode: AstNode, pointer: TreePointer<AstNode>): TreePointer<AstNode> {
        var enclosing = pointer
        while (namesAList(rootNode, enclosing)) {
            enclosing = enclosing.parent() ?: break
        }
        return enclosing
    }

    /** True when [pointer] names a list in the tree rooted at [rootNode]. */
    private fun namesAList(rootNode: AstNode, pointer: TreePointer<AstNode>): Boolean {
        val node = AstNodeWalker.navigate(rootNode, pointer) ?: return false
        return AstNodeWalker.getChildren(node) is NodeChildren.Array
    }

    /**
     * Analyzes the token context at a specific location.
     *
     * Determines which token (if any) is at or before the location,
     * and whether the location is inside that token or past it.
     */
    private fun analyzeTokenContext(location: Coordinates): TokenContext {
        val lastToken = meaningfulTokensUpTo(location).lastOrNull()
        val isInsideToken = isPositionInsideToken(lastToken, location)
        return TokenContext(lastToken, isInsideToken)
    }

    /**
     * Navigates to the node that [token] belongs to, typically the deepest node that contains the token's start.
     *
     * In `{a: b}<caret>`, `b` ends where `}` begins, so looking up `}`'s start would find `b` rather than the object
     * itself.  When [token] is one of [CONTAINER_CLOSERS] and [isInsideToken] is false, the lookup uses the token's end
     * instead, and the found node is returned if it ends exactly where the token ends.  Otherwise the lookup returns the
     * deepest node that contains the token's start, just like any other token.  The parser ignores an end-dot inside
     * `{}`, so no node ends at the end-dot and the lookup uses the start.
     */
    private fun navigateFromToken(
        rootNode: AstNode,
        token: Token,
        isInsideToken: Boolean
    ): TreeNavigationResult<AstNode>? {
        val tokenLocation = token.lexeme.location
        if (!isInsideToken && token.tokenType in CONTAINER_CLOSERS) {
            val closed = AstNodeWalker.navigateToLocationWithPointer(rootNode, tokenLocation.end)
            if (closed != null && AstNodeWalker.getLocation(closed.value).end == tokenLocation.end) return closed
        }
        return AstNodeWalker.navigateToLocationWithPointer(rootNode, tokenLocation.start)
    }

    /**
     * The meaningful tokens that start at or before [location], in document order.
     * Commas and the EOF token are left out because neither is part of a value.
     */
    private fun meaningfulTokensUpTo(location: Coordinates): List<Token> {
        return document.meaningfulTokens
            .dropLast(1)  // Exclude EOF token
            .filter { it.tokenType != TokenType.COMMA && location.isAtOrAfter(it.lexeme.location.start) }
    }

    /**
     * Finds the nearest COLON at or before [lastToken] in the meaningful token stream.
     * Returns the COLON token if [lastToken] is itself a COLON, or if [isLocationInsideToken] is true and the token
     * immediately preceding [lastToken] is a COLON (handles the caret on a delimiter right after an empty value
     * position, such as the `}` in `{a: <caret>}`).
     */
    private fun findNearestPrecedingColon(
        lastToken: Token,
        isLocationInsideToken: Boolean,
        meaningfulTokens: List<Token>
    ): Token? {
        if (lastToken.tokenType == TokenType.COLON) return lastToken
        if (!isLocationInsideToken) return null
        val idx = meaningfulTokens.indexOf(lastToken)
        if (idx <= 0) return null
        val prev = meaningfulTokens[idx - 1]
        return if (prev.tokenType == TokenType.COLON) prev else null
    }

    /**
     * Adjusts the path based on token context.
     *
     * Handles special cases:
     * 1. Location after a colon: Add the property name to target the value being entered
     * 2. Location past the token: Remove the last path element to target the parent
     */
    private fun adjustPathForLocationContext(
        pointer: TreePointer<AstNode>,
        lastToken: Token?,
        targetNode: AstNode,
        isLocationInsideToken: Boolean,
        meaningfulTokens: List<Token>
    ): CaretPath {
        val colonToken = lastToken?.let { findNearestPrecedingColon(it, isLocationInsideToken, meaningfulTokens) }
        val colonPropertyName = colonToken?.let { findPropertyNameBeforeColon(it, meaningfulTokens) }

        // Cases are tried in priority order; each helper returns null when its case does not apply,
        // and the final leaf/as-is case always produces a result.
        afterColonCaretPath(pointer, colonToken, colonPropertyName, targetNode)?.let { return it }
        parentCaretPath(pointer, lastToken, isLocationInsideToken)?.let { return it }
        return leafOrAsIsCaretPath(pointer, lastToken, targetNode)
    }

    /**
     * Caret sitting right after `key:` with no value committed yet: target the value being entered by
     * appending the colon's property name.  Applies only when the colon falls INSIDE [targetNode]'s
     * bounds — i.e. [targetNode] is the parent object that owns the colon.  If the colon is outside
     * [targetNode], navigation already descended through the property into its value and the pointer
     * already contains the name; this structural check avoids false negatives from comparing repeated
     * property names at different levels (e.g. `{"name": {"name": }}`).  There is no half-typed value to
     * exclude from narrowing here (a committed value would instead land the caret inside its token).
     * Returns null when the caret is not in this position.
     */
    private fun afterColonCaretPath(
        pointer: TreePointer<AstNode>,
        colonToken: Token?,
        colonPropertyName: String?,
        targetNode: AstNode
    ): CaretPath? {
        if (colonToken == null || colonPropertyName == null) return null
        val atParentObject = AstNodeWalker.getChildren(targetNode) is NodeChildren.Object &&
                Location.containsCoordinates(AstNodeWalker.getLocation(targetNode), colonToken.lexeme.location.start)
        if (!atParentObject) return null
        return CaretPath(pointer.child(colonPropertyName), placeholderLocation = null)
    }

    /**
     * Location past the token: target the parent element by dropping the last path segment.  Excludes
     * the tokens that open a value the caret is now inside and the pointer already names: the container
     * delimiters (`[`, `{`, `<`) and a list dash, which opens an element the same way.  Dropping a segment
     * at any of those would overshoot to the grandparent.  Returns null when the caret is not in this position.
     */
    private fun parentCaretPath(
        pointer: TreePointer<AstNode>,
        lastToken: Token?,
        isLocationInsideToken: Boolean
    ): CaretPath? {
        val targetsParent = !isLocationInsideToken &&
                lastToken?.tokenType != TokenType.SQUARE_BRACKET_L &&
                lastToken?.tokenType != TokenType.CURLY_BRACE_L &&
                lastToken?.tokenType != TokenType.ANGLE_BRACKET_L &&
                lastToken?.tokenType != TokenType.LIST_DASH
        if (!targetsParent) return null
        return CaretPath(pointer.parent() ?: pointer, placeholderLocation = null)
    }

    /**
     * Fallback: return the path as-is.  A scalar value the caret is inside is the placeholder; an object
     * or array literal is a committed structural choice whose own type must still narrow (e.g. a list
     * literal where an object is expected), so it is never excluded.  [CaretPath.caretPastValueToken] is
     * set once the caret reaches the end of a committed string value's close-quote token.
     */
    private fun leafOrAsIsCaretPath(
        pointer: TreePointer<AstNode>,
        lastToken: Token?,
        targetNode: AstNode,
    ): CaretPath {
        val isLeafValue = AstNodeWalker.getChildren(targetNode) is NodeChildren.Leaf
        val placeholder = if (isLeafValue) AstNodeWalker.getLocation(targetNode) else null
        val caretPastValueToken = isLeafValue && lastToken != null &&
                lastToken.tokenType == TokenType.STRING_CLOSE_QUOTE &&
                location.isAtOrAfter(lastToken.lexeme.location.end)
        return CaretPath(pointer, placeholder, caretPastValueToken)
    }
}
