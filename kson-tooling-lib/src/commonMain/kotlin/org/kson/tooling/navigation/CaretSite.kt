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
import org.kson.value.navigation.json_pointer.JsonPointer
import org.kson.walker.AstNodeWalker
import org.kson.walker.NodeChildren
import org.kson.walker.TreeNavigationResult
import org.kson.walker.TreePointer
import org.kson.walker.navigate
import org.kson.walker.navigateToLocationWithPointer

/**
 * What a caret in a document is on, and what it is editing
 * - [on]: the value the caret is on, or null when it's on nothing:
 *     - `name: Jo<caret>hn` → `/name`
 *     - `name: <caret>` and `}<caret>` → null
 * - [editing]: see [Editing]; every caret is editing something
 */
internal sealed interface CaretSite {
    val on: TreePointer<AstNode>?
    val editing: Editing

    /**
     * What the caret is editing: the value being written, and the location of the text an edit there replaces
     * - `name: Jo<caret>hn`: [pointer] `/name`, [replacing] `John`
     * - `name: <caret>`: [pointer] `/name`, [replacing] null
     * - `na<caret>me: John`: [pointer] the root object (a key is written into its object), [replacing] `name`
     *
     * @property pointer The value being written, or the object a new key is written into
     * @property replacing The location of the text an edit at the caret replaces, or null when it replaces nothing.
     *   The quotes around a string or key aren't part of that text
     */
    data class Editing(val pointer: TreePointer<AstNode>, val replacing: Location?)

    /**
     * The caret is at a value that has no children, such as a string, a number or an embed, so it's on that value and
     * editing it
     * - `name: Jo<caret>hn`: on `/name`, editing `/name`, replacing `John`
     * - `name: "John"<caret>`: the same, replacing `John` without its quotes
     * - `tags: [red<caret>]`: on `/tags/0`, editing `/tags/0`, replacing `red`
     *
     * @property pointer The value the caret is at
     * @property location The location of the value's text: a string excludes its quotes, an embed includes its
     *   delimiters
     */
    data class OnValue(val pointer: TreePointer<AstNode>, val location: Location) : CaretSite {
        override val on: TreePointer<AstNode> get() = pointer
        override val editing: Editing get() = Editing(pointer, location)
    }

    /**
     * The caret is at a key, so it's on the key's property and editing the object the key is written into
     * - `na<caret>me: x`: on `/name`, editing the root object, replacing `name`
     * - `"name<caret>": x`: the same, from the key's text or either quote
     * - `{ name<caret> }`: the same, though the parser dropped the key because it has no value
     *
     * @property objectPointer The object the key is in
     * @property name The key's name, with escapes decoded
     * @property location The location of the key's text, without its quotes
     */
    data class OnKey(val objectPointer: TreePointer<AstNode>, val name: String, val location: Location) : CaretSite {
        override val on: TreePointer<AstNode> get() = objectPointer.child(name)
        override val editing: Editing get() = Editing(objectPointer, location)
    }

    /**
     * The caret isn't at the text of a key or value: it's at whitespace, punctuation, a comment, or after a token the
     * parser dropped
     *
     * Some punctuation belongs to a value, and there the caret is on that value:
     * - `name:<caret> x`: on `/name` (the colon belongs to it), editing `/name`
     * - `tags: <caret>[red]`: on `/tags` (the `[` belongs to it), editing `/tags`
     * - `tags: [red, <caret>]`: on `/tags` (the `]` belongs to it), editing `/tags/1` (the item being written)
     *
     * Otherwise, it's on nothing:
     * - `name: <caret>`: on nothing, editing `/name`
     * - `{a: 1, <caret> }`: on nothing, editing the object
     * - `a: 1⏎co<caret>`: on nothing (the parser dropped `co`), editing the root object
     *
     * An edit at these carets replaces nothing, except after an empty list item's dash, where it replaces the item:
     * - `items:⏎  - <caret>`: on nothing, editing `/items/0`, replacing `- `
     */
    data class InGap(override val on: TreePointer<AstNode>?, override val editing: Editing) : CaretSite

    companion object {
        /**
         * The site of [caret] in [document], or null when [document] has text but none of it parses, so there's no tree
         * to find the caret in
         *
         * A blank document also has no tree, but it's clear the caret is on nothing and editing the root
         */
        fun at(document: ToolingDocument, caret: Coordinates): CaretSite? {
            val rootNode = document.rootAstNode
                ?: return if (document.content.isBlank()) InGap(null, EDITING_ROOT) else null
            return CaretSiteResolver(document, rootNode, caret).resolve()
        }
    }
}

/**
 * Finds the [CaretSite] of [caret] in a [document] that has a tree ([rootNode])
 *
 * The caret's token is the last token that starts at or before the caret, not counting commas or a closer or colon when
 * the token before it ends at the caret.  What [resolve] returns depends on that token:
 * - no token at or before the caret: [CaretSite.InGap] with [EDITING_ROOT], `<caret>a: 1`
 * - the caret's token is outside the tree (the parser dropped it): [CaretSite.InGap] with [editingOutsideTree],
 *   `a: 1⏎co<caret>`
 * - the caret is at its token (inside it or next to it, see [isCaretAtToken]): [siteAtToken], `a: Jo<caret>hn`
 * - the caret is after its token: [CaretSite.InGap] with [editingAfterToken], `a: <caret>`
 *
 * In the last two, a [CaretSite.InGap] editing a `[ ]` list is editing its new item instead when the caret is at the
 * end of the list ([editingItemInList]): `a: [red, <caret>]` is editing `/a/1`
 */
private class CaretSiteResolver(val document: ToolingDocument, val rootNode: AstNode, val caret: Coordinates) {
    /** The tokens up to and including the caret's token */
    private val tokensUpToCaret = document.meaningfulTokens
        .dropLast(1)
        .takeWhile { caret.isAtOrAfter(it.lexeme.location.start) } // Stop at the first token after the caret
        .filter { it.tokenType != TokenType.COMMA }
        // `["red"<caret>]` is at `"red"`, not `]`
        // `name<caret>: x` is at `name`, not `:`
        .let { tokens ->
            val lastTokenType = tokens.lastOrNull()?.tokenType
            val endsWithCloserOrColon = lastTokenType in CONTAINER_CLOSERS || lastTokenType == TokenType.COLON
            val previous = tokens.getOrNull(tokens.size - 2)
            if (endsWithCloserOrColon && previous?.lexeme?.location?.end == caret) tokens.dropLast(1) else tokens
        }

    fun resolve(): CaretSite {
        val token = tokensUpToCaret.lastOrNull() ?: return CaretSite.InGap(null, EDITING_ROOT)
        val caretIsAtToken = isCaretAtToken(token)
        val node = nodeOfToken(token, caretIsAtToken) ?: return CaretSite.InGap(null, editingOutsideTree())
        val site = if (caretIsAtToken) {
            siteAtToken(token, node)
        } else {
            CaretSite.InGap(null, editingAfterToken(token, node))
        }
        return when (site) {
            is CaretSite.InGap -> editingItemInList(site.editing.pointer)
                ?.let { site.copy(editing = CaretSite.Editing(it, null)) }
                ?: site
            is CaretSite.OnKey, is CaretSite.OnValue -> site
        }
    }

    /**
     * The site when the caret is at [token], whose node is [node]
     * - at a colon, or at the token right after one when [node] holds the colon: [CaretSite.InGap], on the property,
     *   editing it (a colon has no node of its own)
     *     - `a:<caret> 1`
     *     - `{a: <caret>}`: the `}` stands where the missing value goes
     * - at a key: [CaretSite.OnKey], on the property, editing the object and replacing the key's text (a key has no
     *   node of its own)
     *     - `na<caret>me: 1`
     * - at a value with no children: [CaretSite.OnValue], on [node], editing it and replacing its text
     *     - `a: Jo<caret>hn`
     * - at anything else: [CaretSite.InGap], on [node], editing it and replacing nothing
     *     - `a: <caret>{b: 1}`: on the inner object, which is `/a` (the colon is outside it)
     *     - `a: [- <caret>]`: on the outer list, but editing the dash's empty item, `/a/0/0`
     */
    private fun siteAtToken(token: Token, node: TreeNavigationResult<AstNode>): CaretSite {
        val colon = token.takeIf { it.tokenType == TokenType.COLON }
            ?: tokenBefore(token)?.takeIf { it.tokenType == TokenType.COLON }
        colon?.let { propertyOfColon(it, node) }?.let { return CaretSite.InGap(it, CaretSite.Editing(it, null)) }
        val pointer = node.pointerFromRoot
        val children = AstNodeWalker.getChildren(node.value)
        if (children is NodeChildren.Object) {
            keyOf(token)?.let { return CaretSite.OnKey(pointer, it.name, it.location) }
        }
        return if (children is NodeChildren.Leaf) {
            CaretSite.OnValue(pointer, AstNodeWalker.getLocation(node.value))
        } else {
            CaretSite.InGap(pointer, editingEmptyItemBeforeCloser(token) ?: CaretSite.Editing(pointer, null))
        }
    }

    /** Editing the empty item whose dash comes right before [closer]: `[- <caret>]`.  Null when there isn't one. */
    private fun editingEmptyItemBeforeCloser(closer: Token): CaretSite.Editing? {
        if (closer.tokenType !in CONTAINER_CLOSERS) return null
        val listDash = tokenBefore(closer)?.takeIf { it.tokenType == TokenType.LIST_DASH } ?: return null
        return nodeOfToken(listDash, caretIsAtToken = false)?.let(::editingAt)
    }

    /**
     * What the caret is editing when it's after [token], not at it:
     * - after a comma: the container the comma is in, `{a: 1, <caret>}`
     * - after a colon: the value of its key, `a: <caret>`
     * - after an opener: what it opened, `[ <caret>`, `- <caret>`
     * - after anything else: the parent of [token]'s node, `1 <caret>`, `{…}<caret>`
     */
    private fun editingAfterToken(token: Token, node: TreeNavigationResult<AstNode>): CaretSite.Editing {
        val comma = tokenAfter(token)?.takeIf { it.tokenType == TokenType.COMMA }
        if (comma != null && caret.isAtOrAfter(comma.lexeme.location.end)) {
            AstNodeWalker.navigateToLocationWithPointer(rootNode, comma.lexeme.location.end)
                ?.let { return CaretSite.Editing(it.pointerFromRoot, null) }
        }

        if (token.tokenType == TokenType.COLON) {
            propertyOfColon(token, node)?.let { return CaretSite.Editing(it, null) }
        }

        if (token.tokenType in CONTAINER_OPENERS) {
            return editingAt(node)
        }

        return CaretSite.Editing(node.pointerFromRoot.parent() ?: node.pointerFromRoot, null)
    }

    /**
     * What the caret is editing when the caret's token is outside the tree, as in `a: 1⏎co<caret>`
     * - find the last token that is in the tree, and edit as if the caret were right after it ([editingAfterToken]);
     *   if no token is in the tree, edit the root
     * - then step out of any list ([nearestNonList]): the caret is writing a key, and a key can't go in a list
     */
    private fun editingOutsideTree(): CaretSite.Editing {
        val editing = tokensUpToCaret.asReversed()
            .firstNotNullOfOrNull { token ->
                nodeOfToken(token, caretIsAtToken = false)?.let { editingAfterToken(token, it) }
            }
            ?: EDITING_ROOT

        return editing.copy(pointer = nearestNonList(editing.pointer))
    }

    /**
     * The property [colon] belongs to, when [colon] is inside [node]: `a: 1` → `/a`.  Null when the colon is outside
     * [node], or [propertyOfKey] is null for the token before it.
     */
    private fun propertyOfColon(colon: Token, node: TreeNavigationResult<AstNode>): TreePointer<AstNode>? {
        val nodeLocation = AstNodeWalker.getLocation(node.value)
        if (!Location.containsCoordinates(nodeLocation, colon.lexeme.location.start)) return null
        val key = tokenBefore(colon) ?: return null
        return propertyOfKey(key, node)
    }

    /**
     * The property [key] belongs to, when [node] is an object and [key] is part of a key: `"a": 1` → `/a`, from the
     * key's text or either quote.  Null otherwise.
     */
    private fun propertyOfKey(key: Token, node: TreeNavigationResult<AstNode>): TreePointer<AstNode>? {
        if (AstNodeWalker.getChildren(node.value) !is NodeChildren.Object) return null
        val keyName = keyOf(key)?.name ?: return null
        return node.pointerFromRoot.child(keyName)
    }

    /**
     * Editing [node], replacing its text when it has no children
     * - `- <caret>` replaces `- ` (an empty list item)
     * - `a: [<caret>]` replaces nothing: [node] is a list
     */
    private fun editingAt(node: TreeNavigationResult<AstNode>): CaretSite.Editing {
        return CaretSite.Editing(
            node.pointerFromRoot,
            AstNodeWalker.getLocation(node.value).takeIf { AstNodeWalker.getChildren(node.value) is NodeChildren.Leaf }
        )
    }

    /**
     * A pointer to the new item the caret is adding to the list at [pointer].  Null when the caret isn't inside the
     * list's `[ ]`, or is before or in its last item
     * - `[<caret>]` → item 0
     * - `[red, <caret>]`, `[red <caret> ]` → item 1
     * - `[<caret> red]` → null: a new item would go before `red`, but item 0 already names `red`
     * - `<caret>[red]`, `[red]<caret>`, `- <caret>`, `< <caret> >` → null: outside the brackets, or not a `[ ]` list
     * - `[kind: x <caret>]` → null: a key typed here joins the object `kind: x`, which has no braces to end it
     */
    private fun editingItemInList(pointer: TreePointer<AstNode>): TreePointer<AstNode>? {
        val node = AstNodeWalker.navigate(rootNode, pointer) ?: return null
        val children = AstNodeWalker.getChildren(node)
        if (children !is NodeChildren.Array) return null
        if (!isCaretBetweenSquareBrackets(node)) return null
        if (children.elements.any { !caret.isAtOrAfter(AstNodeWalker.getLocation(it).end) }) return null
        if (children.elements.lastOrNull()?.let(::isObjectWithoutBraces) == true) return null
        return pointer.child(children.elements.size.toString())
    }

    /**
     * Whether the caret is between [node]'s `[` and `]`: `[<caret>]` and `[red <caret>]` are, `<caret>[red]` and
     * `[red]<caret>` aren't, nor is any caret in a list without square brackets
     */
    private fun isCaretBetweenSquareBrackets(node: AstNode): Boolean {
        val opener = firstTokenOf(node) ?: return false
        val closer = lastTokenOf(node) ?: return false
        return opener.tokenType == TokenType.SQUARE_BRACKET_L &&
            closer.tokenType == TokenType.SQUARE_BRACKET_R &&
            caret.isAtOrAfter(opener.lexeme.location.end) &&
            closer.lexeme.location.start.isAtOrAfter(caret)
    }

    /** Whether [node] is an object written without braces, as `kind: x` in `[kind: x]` */
    private fun isObjectWithoutBraces(node: AstNode): Boolean =
        AstNodeWalker.getChildren(node) is NodeChildren.Object &&
            firstTokenOf(node)?.tokenType != TokenType.CURLY_BRACE_L

    /** The nearest pointer at or above [pointer] that isn't a list */
    private fun nearestNonList(pointer: TreePointer<AstNode>): TreePointer<AstNode> {
        var current = pointer
        while (AstNodeWalker.navigate(rootNode, current)
                ?.let { AstNodeWalker.getChildren(it) is NodeChildren.Array } == true
        ) {
            current = current.parent() ?: break
        }
        return current
    }

    /**
     * Whether [caret] is inside or next to [token], except right after a closer:
     * `<caret>xxx`, `x<caret>xx`, `xxx<caret>` and `<caret>}` are, `}<caret>` is not.
     */
    private fun isCaretAtToken(token: Token): Boolean {
        val tokenLocation = token.lexeme.location
        if (token.tokenType in CONTAINER_CLOSERS && caret == tokenLocation.end) return false
        return Location.containsCoordinates(tokenLocation, caret)
    }

    /**
     * Navigates to the node that [token] belongs to, typically the deepest node that contains the token's start.
     *
     * In `{a: b}<caret>`, `b` ends where `}` begins, so looking up `}`'s start would find `b` rather than the object
     * itself.  When [token] is one of [CONTAINER_CLOSERS] and [caretIsAtToken] is false, the lookup uses the token's
     * end instead, and the found node is returned if it ends exactly where the token ends.  Otherwise the lookup
     * returns the deepest node that contains the token's start, just like any other token.  The parser ignores an
     * end-dot inside `{}`, so no node ends at the end-dot and the lookup uses the start.
     *
     * Null when [token] is outside the tree (the parser dropped it).
     */
    private fun nodeOfToken(
        token: Token,
        caretIsAtToken: Boolean
    ): TreeNavigationResult<AstNode>? {
        val tokenLocation = token.lexeme.location
        if (!caretIsAtToken && token.tokenType in CONTAINER_CLOSERS) {
            val closed = AstNodeWalker.navigateToLocationWithPointer(rootNode, tokenLocation.end)
            if (closed != null && AstNodeWalker.getLocation(closed.value).end == tokenLocation.end) return closed
        }
        return AstNodeWalker.navigateToLocationWithPointer(rootNode, tokenLocation.start)
    }

    /** The token right before [token] in the document, commas included */
    private fun tokenBefore(token: Token): Token? =
        document.meaningfulTokens.getOrNull(document.meaningfulTokens.indexOf(token) - 1)

    /** The token right after [token] in the document, commas included */
    private fun tokenAfter(token: Token): Token? =
        document.meaningfulTokens.getOrNull(document.meaningfulTokens.indexOf(token) + 1)

    /** The token [node] starts with, as `[` for `[red]` */
    private fun firstTokenOf(node: AstNode): Token? {
        val start = AstNodeWalker.getLocation(node).start
        return document.meaningfulTokens.firstOrNull { it.lexeme.location.start == start }
    }

    /** The token [node] ends with, as `]` for `[red]` */
    private fun lastTokenOf(node: AstNode): Token? {
        val end = AstNodeWalker.getLocation(node).end
        return document.meaningfulTokens.lastOrNull { it.tokenType != TokenType.EOF && it.lexeme.location.end == end }
    }

    /** A key's name, with escapes decoded, and the location of its text, without quotes */
    private data class Key(val name: String, val location: Location)

    /** The [Key] that [token] belongs to, with escapes decoded, or null when [token] isn't part of a key */
    private fun keyOf(token: Token): Key? {
        val text = when (token.tokenType) {
            TokenType.UNQUOTED_STRING -> return Key(token.lexeme.text, token.lexeme.location)
            TokenType.STRING_CONTENT -> token
            TokenType.STRING_CLOSE_QUOTE -> tokenBefore(token)
            TokenType.STRING_OPEN_QUOTE -> tokenAfter(token)
            else -> return null
        }

        val openQuote = text?.let { tokenBefore(it) }

        if (text?.tokenType != TokenType.STRING_CONTENT || openQuote?.tokenType != TokenType.STRING_OPEN_QUOTE) {
            throw ShouldNotHappenException("A key's text must sit between its quotes")
        }

        val stringQuote = StringQuote.fromChar(openQuote.lexeme.text.single())
        val name = QuotedStringContentTransformer(text.lexeme.text, text.lexeme.location, stringQuote).processedContent
        return Key(name, text.lexeme.location)
    }
}

/** Editing the root and replacing nothing */
private val EDITING_ROOT = CaretSite.Editing(TreePointer(JsonPointer.ROOT), null)

/** The tokens that start a container: its opening delimiter, or the list dash of an undelimited one */
private val CONTAINER_OPENERS = setOf(
    TokenType.CURLY_BRACE_L,
    TokenType.SQUARE_BRACKET_L,
    TokenType.ANGLE_BRACKET_L,
    TokenType.LIST_DASH,
)

/** The tokens that end a container: its closing delimiter, or the end-dot or end-dash of an undelimited one */
private val CONTAINER_CLOSERS = setOf(
    TokenType.CURLY_BRACE_R,
    TokenType.SQUARE_BRACKET_R,
    TokenType.ANGLE_BRACKET_R,
    TokenType.DOT,
    TokenType.END_DASH
)

/**
 * True when this position is at or beyond [other] in document (line, then column) order.
 *
 * TODO: this is a general [Coordinates] helper, so it belongs there, not with [CaretSite]
 */
internal fun Coordinates.isAtOrAfter(other: Coordinates): Boolean =
    line > other.line || (line == other.line && column >= other.column)
