package org.kson.tooling

import org.kson.CoreCompileConfig
import org.kson.KsonCore
import org.kson.ast.AstNode
import org.kson.ast.KsonRootImpl
import org.kson.parser.Coordinates
import org.kson.parser.Location
import org.kson.parser.Token
import org.kson.parser.TokenType
import org.kson.tooling.navigation.isAtOrAfter
import org.kson.walker.AstNodeWalker
import org.kson.walker.TreePointer
import org.kson.walker.navigateToLocationWithPointer

/**
 * A key inserted at the caret joins the object [objectPointer] points to, replacing [replaceRange]: the unquoted key
 * typed so far, or nothing.
 */
internal data class NewKeySite(val objectPointer: TreePointer<AstNode>, val replaceRange: Range) {
    companion object {
        /**
         * Where a key inserted at [caret] goes: into the object [objectPointer] points to, replacing the unquoted key
         * typed so far, if any.  Null when the key would run into the tokens around it, would join another object, or
         * the caret is past the end of its line.
         */
        fun at(document: ToolingDocument, caret: Coordinates, objectPointer: TreePointer<AstNode>): NewKeySite? =
            KeyPlacement(document, caret).newKeySite(objectPointer)
    }
}

/** The tokens a new key may directly follow without running into them */
private val KEY_CAN_FOLLOW =
    setOf(TokenType.WHITESPACE, TokenType.CURLY_BRACE_L, TokenType.SQUARE_BRACKET_L, TokenType.COMMA)

/** The tokens a new property may directly precede without running into them */
private val PROPERTY_CAN_PRECEDE =
    setOf(TokenType.WHITESPACE, TokenType.EOF, TokenType.CURLY_BRACE_R, TokenType.SQUARE_BRACKET_R, TokenType.COMMA)

/** The key [KeyPlacement.keyLandsIn] splices in to see where an inserted key would land */
private const val PROBE_KEY = "probe"

/** Where a key inserted at [caret] in [document] would go */
private class KeyPlacement(private val document: ToolingDocument, private val caret: Coordinates) {
    fun newKeySite(objectPointer: TreePointer<AstNode>): NewKeySite? {
        val replaced = standaloneKeyLocation() ?: return null
        if (!keyLandsIn(objectPointer, replaced)) return null
        val replaceRange = Range(replaced.start.line, replaced.start.column, replaced.end.line, replaced.end.column)
        return NewKeySite(objectPointer, replaceRange)
    }

    /**
     * Where a key inserted here would stand: over the unquoted key typed so far, or at the caret.  Null when it would
     * run into the tokens around it, or the caret is past the end of its line.
     */
    private fun standaloneKeyLocation(): Location? {
        val typedKey = tokenBefore(caret)
            ?.takeIf { it.tokenType == TokenType.UNQUOTED_STRING }
            ?.lexeme?.location
        val start = typedKey?.start ?: caret
        val end = typedKey?.end ?: caret

        val startsAtBoundary = tokenBefore(start)?.let { it.tokenType in KEY_CAN_FOLLOW } ?: true
        val endsAtBoundary = tokenAt(end).tokenType in PROPERTY_CAN_PRECEDE
        if (!startsAtBoundary || !endsAtBoundary) return null
        // a caret in whitespace can fall between token boundaries, so its offset is counted from the text
        return typedKey ?: offsetOf(caret)?.let { Location(caret, caret, it, it) }
    }

    private fun tokenBefore(position: Coordinates): Token? =
        document.tokens.lastOrNull { !it.lexeme.location.start.isAtOrAfter(position) }

    private fun tokenAt(position: Coordinates): Token =
        document.tokens.firstOrNull { !position.isAtOrAfter(it.lexeme.location.end) } ?: document.tokens.last()

    /** The offset of [position] in the text, or null when the text has no such position */
    private fun offsetOf(position: Coordinates): Int? {
        val lines = document.content.split('\n')
        val line = lines.getOrNull(position.line)
        if (line == null || position.column > line.length) return null
        return lines.take(position.line).sumOf { it.length + 1 } + position.column
    }

    /**
     * Whether a key inserted at [replaced] joins the object [objectPointer] points to.  Only the parser knows where an
     * undelimited object ends, so this splices in a probe key and parses the result.  The parse is strict: where the
     * document doesn't parse, its error-tolerant tree can't be trusted to place the key, so the answer is no.  This
     * also rejects a key followed by a `:`, as the probe's value is a number, which the parser won't accept as a key.
     */
    private fun keyLandsIn(objectPointer: TreePointer<AstNode>, replaced: Location): Boolean {
        val content = document.content
        val probe = KsonCore.parseToAst(
            content.substring(0, replaced.startOffset) + "$PROBE_KEY: 0" + content.substring(replaced.endOffset),
            CoreCompileConfig(sourceContext = document.sourceContext)
        )
        if (probe.hasErrors()) return false
        val probeRoot = (probe.ast as? KsonRootImpl)?.rootNode ?: return false
        val probeValue = Coordinates(replaced.start.line, replaced.start.column + "$PROBE_KEY: ".length)
        // The probe's tree keeps duplicate keys, so a key already named like the probe can't hide it
        val landedAt = AstNodeWalker.navigateToLocationWithPointer(probeRoot, probeValue)?.pointerFromRoot
        return landedAt == objectPointer.child(PROBE_KEY)
    }
}
