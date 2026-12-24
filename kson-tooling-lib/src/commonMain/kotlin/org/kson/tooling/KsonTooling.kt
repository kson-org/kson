@file:OptIn(ExperimentalJsExport::class)
@file:JsExport

package org.kson.tooling

import org.kson.tooling.navigation.NavigatedSchema
import org.kson.tooling.navigation.SchemaInformation
import org.kson.tooling.navigation.SchemaNavigator
import org.kson.tooling.navigation.extractSchemaInfo
import org.kson.ast.AstNode
import org.kson.ast.ObjectKeyNodeImpl
import org.kson.ast.ObjectNode
import org.kson.ast.ObjectPropertyNodeImpl
import org.kson.ast.StringNodeImpl
import org.kson.parser.Coordinates
import org.kson.parser.Location
import org.kson.schema.SchemaDocumentIndex
import org.kson.schema.RefResolution
import org.kson.schema.ResolvedRef
import org.kson.schema.SchemaDocument
import org.kson.schema.descend
import org.kson.tooling.navigation.CaretSite
import org.kson.tooling.navigation.isAtOrAfter
import org.kson.tools.IndentType
import org.kson.validation.SourceContext
import org.kson.value.KsonBoolean
import org.kson.value.KsonString
import org.kson.value.KsonValue
import org.kson.value.toKsonValueOrNull
import org.kson.walker.AstNodeWalker
import org.kson.walker.TreePointer
import org.kson.walker.navigate
import org.kson.walker.nodesAlong
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport

/**
 * Tooling utilities for IDE features like hover information and completions.
 *
 * This module provides schema-aware navigation and introspection capabilities
 * for building IDE integrations.
 */
object KsonTooling {

    /**
     * Get schema information for a position in a document.
     *
     * Finds the KsonValue at the given position and retrieves schema information
     * for it. Filters schemas based on validation — only returns info from schemas
     * compatible with the existing document properties (for oneOf/anyOf combinators).
     * When multiple valid schemas exist, their information is combined with separators.
     * A position in whitespace, in a comment, or just past a comma or closer is on no
     * value, so it has no info.
     *
     * @param document The pre-parsed document being edited
     * @param schema The pre-parsed schema for the document, read error-tolerantly so a localized parse error still drives results
     * @param line The zero-based line number
     * @param column The zero-based column number
     * @return Formatted text, or null if no schema info available
     */
    fun getSchemaInfoAtLocation(
        document: ToolingDocument,
        schema: ToolingDocument,
        line: Int,
        column: Int
    ): String? {
        val parsedSchema = schema.partialKsonValue ?: return null
        val documentPointer = CaretSite.at(document, Coordinates(line, column))?.on ?: return null
        val validSchemas = resolveSchemas(SchemaDocumentIndex(SchemaDocument(parsedSchema)), document, documentPointer)

        val schemaInfos = validSchemas.mapNotNull { ref ->
            ref.resolvedValue.extractSchemaInfo()
        }

        return schemaInfos.distinct().joinToString("\n\n---\n\n")
    }

    /**
     * Get schema location for a position in a document.
     *
     * Finds the KsonValue at the given position and returns its location in the
     * schema document. Filters schemas based on validation — only returns locations
     * for schemas compatible with the existing document properties.  A `true` or `false`
     * schema is only returned when nothing else defines the property.  A position in
     * whitespace, in a comment, or just past a comma or closer is on no value, so it has
     * no location.
     *
     * @param document The pre-parsed document being edited
     * @param schema The pre-parsed schema for the document, read error-tolerantly so a localized parse error still drives results
     * @param line The zero-based line number
     * @param column The zero-based column number
     * @return List of Range objects with zero-based coordinates, or empty list if no schema info available
     */
    fun getSchemaLocationAtLocation(
        document: ToolingDocument,
        schema: ToolingDocument,
        line: Int,
        column: Int
    ): List<Range> {
        val parsedSchema = schema.partialKsonValue ?: return emptyList()
        val documentPointer = CaretSite.at(document, Coordinates(line, column))?.on ?: return emptyList()
        val validSchemas = resolveSchemas(SchemaDocumentIndex(SchemaDocument(parsedSchema)), document, documentPointer)

        val definitions = validSchemas.filterNot { it.resolvedValue is KsonBoolean }.ifEmpty { validSchemas }
        return definitions.map {
            Range(
                it.resolvedValue.location.start.line,
                it.resolvedValue.location.start.column,
                it.resolvedValue.location.end.line,
                it.resolvedValue.location.end.column
            )
        }
    }

    /**
     * Resolve a $ref reference within a schema document at the given position.
     *
     * Checks if the cursor is positioned on a $ref string value, and if so,
     * resolves it to the target location within the same schema document.
     * As in validation, a reference names a schema there by its `$id` or by a JSON Pointer.
     *
     * @param schema The pre-parsed schema document, read error-tolerantly so a localized parse error still drives results
     * @param line The zero-based line number
     * @param column The zero-based column number
     * @return List of Range objects pointing to the referenced schema location(s), or empty list if not a ref or not found
     */
    fun resolveRefAtLocation(
        schema: ToolingDocument,
        line: Int,
        column: Int
    ): List<Range> {
        val parsedSchema = schema.partialKsonValue ?: return emptyList()
        val schemaAst = schema.rootAstNode ?: return emptyList()
        val documentPointer = when (val site = CaretSite.at(schema, Coordinates(line, column))) {
            is CaretSite.OnValue -> site.pointer
            is CaretSite.OnKey, is CaretSite.InGap, null -> return emptyList()
        }

        // Return early if we are not in a $ref string
        if( documentPointer.pointer.tokens.lastOrNull()?.name != $$"$ref") { return emptyList() }

        // Navigate to the node at the cursor position
        val nodeAtPosition = AstNodeWalker.navigate(schemaAst, documentPointer) ?: return emptyList()
        // TODO - Currently we lookup the whole ref string. With sublocations we might be able to find the 'sublocation' to look up.
        val refString = (nodeAtPosition.toKsonValueOrNull() as? KsonString)?.value ?: return emptyList()

        // Resolve the reference and return its location
        val schemaDocumentIndex = SchemaDocumentIndex(SchemaDocument(parsedSchema))
        // a draft 7 `$ref` ignores the `$id` beside it, so it resolves against the base URI its holder is read under
        // schema todo a Draft 2020-12 `$ref` resolves against the `$id` beside it, but this applies Draft 7's rule
        val pathToHolder = AstNodeWalker.nodesAlong(schemaAst, documentPointer).dropLast(1)
            .map { it.toKsonValueOrNull() ?: return emptyList() }
        val baseUri = ResolvedRef(parsedSchema, schemaDocumentIndex.rootBaseUri)
            .descend(pathToHolder).resolvedValueBaseUri
        val resolvedRef = (schemaDocumentIndex.resolveRef(refString, baseUri) as? RefResolution.Found)
            ?.target ?: return emptyList()

        return listOf(
            Range(
                resolvedRef.resolvedValue.location.start.line,
                resolvedRef.resolvedValue.location.start.column,
                resolvedRef.resolvedValue.location.end.line,
                resolvedRef.resolvedValue.location.end.column
            )
        )
    }

    /**
     * Get completion suggestions for a position in a document.
     *
     * Finds the KsonValue at the given position and retrieves completion
     * suggestions based on the schema.
     *
     * @param document The pre-parsed document being edited
     * @param schema The pre-parsed schema for the document, read error-tolerantly so a localized parse error still drives results
     * @param line The zero-based line number
     * @param column The zero-based column number
     * @return List of completion items, or empty list if no completions available
     */
    fun getCompletionsAtLocation(
        document: ToolingDocument,
        schema: ToolingDocument,
        line: Int,
        column: Int
    ): List<CompletionItem> {
        val parsedSchema = schema.partialKsonValue ?: return emptyList()
        val caret = Coordinates(line, column)
        val caretSite = CaretSite.at(document, caret) ?: return emptyList()
        // Past a key's close quote, a pick would be added after the key, not replace it
        if (caretSite is CaretSite.OnKey && !caretSite.location.end.isAtOrAfter(caret)) return emptyList()

        val (pointer, replacing) = caretSite.editing
        val schemaDocumentIndex = SchemaDocumentIndex(SchemaDocument(parsedSchema))
        val validSchemas = resolveSchemas(schemaDocumentIndex, document, pointer, replacing)

        val propertiesToHide = propertiesToHide(document, caretSite)
        val completions = SchemaInformation.getCompletions(validSchemas)
            .filterNot { it.kind == CompletionKind.PROPERTY && it.label in propertiesToHide }

        // A caret resting past the end of a complete, committed value (e.g. `key: 'value'|`) is done
        // choosing a value, so further value suggestions there are noise.  Property suggestions
        // (filling out an object) and value suggestions for an empty or still-being-edited slot
        // (including the caret between a string's quotes) are left untouched.
        val offered = if (caretIsPastCommittedValue(document, caretSite.editing, caret)) {
            completions.filterNot { it.kind == CompletionKind.VALUE }
        } else {
            completions
        }
        return PropertySnippetBuilder.addSnippetEdits(offered, document, caret, pointer, schemaDocumentIndex)
    }

    /**
     * The properties already in the object [caretSite] is editing, except the one whose key the caret is at:
     * `na<caret>me: x` still offers `name`.  Empty when the caret isn't editing an object.
     */
    private fun propertiesToHide(document: ToolingDocument, caretSite: CaretSite): Set<String> {
        val root = document.rootAstNode ?: return emptySet()
        val editedObject = AstNodeWalker.navigate(root, caretSite.editing.pointer) as? ObjectNode ?: return emptySet()
        val keys = editedObject.properties
            .filterIsInstance<ObjectPropertyNodeImpl>()
            .mapNotNull { (it.key as? ObjectKeyNodeImpl)?.key as? StringNodeImpl }
        val keysToHide = if (caretSite is CaretSite.OnKey) {
            keys.filterNot { Location.containsCoordinates(it.location, caretSite.location.start) }
        } else {
            keys
        }
        return keysToHide.map { it.processedStringContent }.toSet()
    }

    /**
     * Whether the caret is past the end of the text [editing] replaces, at a value that parses:
     * - `key: 'value'<caret>` is (the replaced text is `value`, inside the quotes)
     * - `key: 'val<caret>ue'` and `key: value<caret>` aren't: the caret is still in or at the end of that text
     * - `key: <caret>` isn't: it replaces nothing
     * (A value in error never counts, so a broken value is never treated as finished.)
     */
    private fun caretIsPastCommittedValue(document: ToolingDocument, editing: CaretSite.Editing, caret: Coordinates): Boolean {
        val root = document.rootAstNode ?: return false
        val replacing = editing.replacing ?: return false
        if (replacing.end.isAtOrAfter(caret)) return false
        return AstNodeWalker.navigate(root, editing.pointer)?.toKsonValueOrNull() != null
    }

    /**
     * Parse KSON source into a [ToolingDocument] that can be reused across
     * multiple tooling operations, avoiding redundant parsing.
     *
     * The document is parsed with error tolerance so that partial results
     * are available even for documents with syntax errors.
     *
     * @param content The KSON source text
     * @param filepath The filepath of the document, used to provide context to validators
     * @return A reusable [ToolingDocument]
     */
    fun parse(content: String, filepath: String? = null): ToolingDocument =
        ToolingDocument(content, SourceContext(filepath))

    /**
     * Get document symbols from a pre-parsed [ToolingDocument].
     *
     * @param document The pre-parsed KSON document
     * @return List of document symbols, or empty list if parsing failed
     */
    fun getDocumentSymbols(document: ToolingDocument): List<DocumentSymbol> {
        return document.documentSymbols
    }

    /**
     * Build semantic tokens from a pre-parsed [ToolingDocument].
     *
     * @param document The pre-parsed KSON document
     * @return List of semantic tokens with absolute positions
     */
    fun getSemanticTokens(document: ToolingDocument): List<SemanticToken> {
        return SemanticTokenBuilder.build(document.tokens, document.ast)
    }

    /**
     * Get structural ranges (foldable regions) from a pre-parsed [ToolingDocument].
     *
     * Identifies multi-line objects, arrays (bracket, angle-bracket, and dash),
     * object properties, embed blocks, and comment blocks that can be collapsed
     * in an editor. Single-line constructs are excluded.
     *
     * @param document The pre-parsed KSON document
     * @return List of structural ranges, each spanning at least two lines
     */
    fun getStructuralRanges(document: ToolingDocument): List<StructuralRange> {
        return FoldingRangeBuilder.build(document.rootAstNode, document.tokens)
    }

    /**
     * Get enclosing ranges for a cursor position in a pre-parsed [ToolingDocument].
     *
     * Returns a list of ranges from innermost to outermost that contain
     * the cursor position. Used for smart expand/shrink selection.
     * Includes the full-document range as the outermost entry.
     *
     * @param document The pre-parsed KSON document
     * @param line Zero-based line number
     * @param column Zero-based column number
     * @return List of ranges from innermost to outermost, deduplicated,
     *         with the full-document range as the last element
     */
    fun getEnclosingRanges(document: ToolingDocument, line: Int, column: Int): List<Range> {
        val ksonValue = document.ksonValue
        val ancestors = if (ksonValue != null) {
            SelectionRangeBuilder.build(ksonValue, line, column).toMutableList()
        } else {
            mutableListOf()
        }
        // The lexer always produces at least an EOF token
        val eof = document.tokens.last()
        val documentRange = Range(0, 0, eof.lexeme.location.end.line, eof.lexeme.location.end.column)
        if (ancestors.lastOrNull() != documentRange) {
            ancestors.add(documentRange)
        }
        return ancestors
    }

    /**
     * Validate a KSON document and return diagnostic messages.
     *
     * Internally performs a strict re-parse (without error tolerance) to
     * produce accurate error messages. The [ToolingDocument]'s content and
     * [SourceContext][SourceContext] are used for the
     * strict parse, so validators receive the document's filepath.
     *
     * If a [schema] is provided, the document is validated against it,
     * and any schema validation messages are added to the document's
     * parse messages
     *
     * @param document The pre-parsed document to validate
     * @param schema Optional pre-parsed schema document
     * @return List of diagnostic messages
     */
    fun validateDocument(document: ToolingDocument, schema: ToolingDocument? = null): List<DiagnosticMessage> {
        return DiagnosticBuilder.build(document.content, schema?.content, document.sourceContext)
    }

    /**
     * Get sibling key ranges for a cursor position in a pre-parsed [ToolingDocument].
     *
     * If the cursor is on a property key, returns the selection ranges of all
     * sibling keys within the same parent object. Returns an empty list if the
     * cursor is not on a key.
     *
     * @param document The pre-parsed KSON document
     * @param line Zero-based line number
     * @param column Zero-based column number
     * @return List of ranges for sibling key symbols
     */
    fun getSiblingKeys(document: ToolingDocument, line: Int, column: Int): List<Range> {
        val symbols = document.documentSymbols
        if (symbols.isEmpty()) return emptyList()
        return SiblingKeyBuilder.build(symbols, line, column)
    }

    /**
     * The whitespace to put before the content of [line], or null to leave the line as the editor has it.
     * See [org.kson.tooling.indentForLine]
     *
     * @param document The pre-parsed KSON document
     * @param line Zero-based line number
     * @param insertSpaces Whether the editor indents with spaces rather than tabs
     * @param tabSize The number of spaces in one indent, when [insertSpaces] is true
     */
    fun indentForLine(document: ToolingDocument, line: Int, insertSpaces: Boolean, tabSize: Int): String? {
        val indentType = if (insertSpaces) IndentType.Space(tabSize) else IndentType.Tab()
        return indentForLine(document, line, indentType)
    }

    /**
     * Navigate to the schemas governing a document path.
     *
     * Navigation flattens combinators and conditionals into individual branches and
     * narrows them doc-aware at every level (see [SchemaNavigator.navigate]),
     * so no separate filtering pass is needed.
     *
     * Navigates [ToolingDocument.rootAstNode], the tree [documentPointer] was built on, so narrowing
     * reads the value the pointer names even past a list element in error, and still sees
     * successfully-parsed sibling values when the document has parse errors at the cursor.
     *
     * [placeholderLocation] is the span of the key or value the caret is authoring; it is passed to the
     * navigator, which forgives validation errors raised inside it so the half-typed key or value can't
     * disqualify the branches it selects among.  Completion passes it; hover / go-to-def leave it
     * null so the committed leaf narrows.
     */
    private fun resolveSchemas(
        schemaDocumentIndex: SchemaDocumentIndex,
        document: ToolingDocument,
        documentPointer: TreePointer<AstNode>,
        placeholderLocation: Location? = null
    ): List<NavigatedSchema> {
        return SchemaNavigator(schemaDocumentIndex, placeholderLocation)
            .navigate(documentPointer, document.rootAstNode)
    }
}

/**
 * Represents a completion item to be shown in the IDE.
 */
class CompletionItem(
    val label: String,              // The text to insert
    val detail: String?,            // Short description (e.g., "string")
    val documentation: String?,     // Full markdown documentation
    val kind: CompletionKind,       // Type of completion
    val snippetEdit: SnippetEdit? = null // Inserted instead of the label, by clients that support snippets
)

/** Replaces [range] with [newText], written in LSP snippet syntax. */
data class SnippetEdit(val range: Range, val newText: String)

/**
 * The type of completion item.
 */
enum class CompletionKind {
    PROPERTY,    // Object property name
    VALUE        // Enum value or suggested value
}

/**
 * Ranges are used to describe the start and end Coordinates inside a document
 *
 * @param startLine line where range starts
 * @param startColumn column where range starts
 * @param endLine line where range ends
 * @param endColumn column where range ends
 */
data class Range(val startLine: Int, val startColumn: Int, val endLine: Int, val endColumn: Int)

internal fun KsonValue.toRange(): Range = Range(
    location.start.line, location.start.column,
    location.end.line, location.end.column
)

/**
 * Represents a document symbol for the IDE outline view.
 */
data class DocumentSymbol(
    val name: String,
    val kind: DocumentSymbolKind,
    val range: Range,
    val selectionRange: Range,
    val detail: String?,
    val children: List<DocumentSymbol>
)

/**
 * Kind of a document symbol. Domain-level classification of KSON values.
 */
enum class DocumentSymbolKind {
    OBJECT,
    ARRAY,
    STRING,
    NUMBER,
    BOOLEAN,
    NULL,
    KEY,
    EMBED
}

/**
 * Represents a semantic token with absolute position.
 */
data class SemanticToken(
    val line: Int,
    val column: Int,
    val length: Int,
    val tokenType: SemanticTokenKind
)

/**
 * Kind of a semantic token. Domain-level classification of KSON tokens.
 */
enum class SemanticTokenKind {
    STRING,
    KEY,
    NUMBER,
    KEYWORD,
    OPERATOR,
    COMMENT,
    EMBED_TAG,
    EMBED_CONTENT,
    EMBED_DELIM
}

/**
 * A structural range representing a foldable region in a KSON document.
 */
data class StructuralRange(val startLine: Int, val endLine: Int, val kind: StructuralRangeKind)

/**
 * Kind of structural range.
 */
enum class StructuralRangeKind {
    OBJECT,
    ARRAY,
    EMBED,
    PROPERTY,
    COMMENT
}

/**
 * A diagnostic message from document validation.
 */
data class DiagnosticMessage(val message: String, val severity: DiagnosticSeverity, val range: Range)

/**
 * Severity of a diagnostic message.
 */
enum class DiagnosticSeverity {
    ERROR,
    WARNING
}
