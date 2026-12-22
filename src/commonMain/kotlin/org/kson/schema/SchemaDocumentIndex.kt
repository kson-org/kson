package org.kson.schema

import org.kson.parser.messages.Message
import org.kson.stdlibx.concurrent.withLock
import org.kson.uri.UriReference
import org.kson.value.navigation.json_pointer.FragmentPointer
import org.kson.value.navigation.json_pointer.ReferenceToken
import org.kson.value.navigation.json_pointer.fragmentPointer
import org.kson.value.KsonList
import org.kson.value.KsonObject
import org.kson.value.KsonString
import org.kson.value.KsonValue

/** A schema document's root [value] and the URI it was retrieved from, which may differ from its `$id` */
data class SchemaDocument(val value: KsonValue, val retrievalUri: UriReference? = null)

/**
 * An index of the schemas in [root] and [additionalDocuments]. The index resolves the references and `$id`s in each
 * given document.
 *
 * An index is immutable and does not fetch documents. [missingDocumentUris] lists the referenced documents that were
 * not passed.
 *
 * Each document is read in the draft its top-level `$schema` names.  A document that names no draft KSON supports is
 * read in [root]'s draft, or in Draft 7 if it is [root].
 *
 * @param root the root schema document, which may have no retrieval URI
 * @param additionalDocuments the documents [root] references, directly or through each other
 * @throws IllegalArgumentException if a retrieval URI in [additionalDocuments] is missing, empty or fragment-only
 */
class SchemaDocumentIndex(
    val root: SchemaDocument,
    additionalDocuments: List<SchemaDocument> = emptyList()
) {
    /** A JSON Pointer into one of the index's documents */
    private data class DocumentPointer(val document: Int, val path: List<ReferenceToken>) {
        fun below(tokens: List<ReferenceToken>) = DocumentPointer(document, path + tokens)
    }

    /** One of the index's documents, with the [draft] it is read in */
    private class IndexedDocument(val schemaDocument: SchemaDocument, val draft: Draft, val isMetaSchema: Boolean) {
        val value: KsonValue get() = schemaDocument.value

        val initialBaseUri: UriReference get() = schemaDocument.initialBaseUri
    }

    /** The drafts a `$schema` can name */
    private val drafts: List<Draft> = listOf(Draft7, Draft202012)

    private val metaSchemas = drafts.flatMap { it.metaSchemas }

    /** The root, the additional documents and the meta-schemas of the [drafts] */
    private val documents: List<IndexedDocument>

    /** The root of the last of [root] and [additionalDocuments] retrieved from each URI, by that URI */
    private val documentRootsByUri: Map<UriReference, DocumentPointer>

    /** Each schema found, by its pointer */
    private val schemas = mutableMapOf<DocumentPointer, SchemaValue>()

    /** The schemas whose `$id` resolves to each URI, by that URI */
    private val schemasById = mutableMapOf<UriReference, MutableSet<DocumentPointer>>()

    /**
     * Ranks schemas whose `$id`s resolve to the same URI: the URI identifies the highest-ranked one.  The meta-schemas
     * rank lowest.
     *
     * TODO: report an error when several schemas share a URI, which draft 7 leaves undefined, instead of picking one
     */
    private val idOrder = compareBy<DocumentPointer>(
        { !documents[it.document].isMetaSchema },
        { it.path.size },
        { it.document },
        { schemas.getValue(it).value.location.startOffset }
    )

    /** The subschema read at each pointer so far.  Every read and write of this map locks on the map itself. */
    private val schemasRead = mutableMapOf<DocumentPointer, Subschema>()

    /** The base URI [root]'s value is read under: its retrieval URI without a fragment, or else empty */
    val rootBaseUri: UriReference = root.initialBaseUri

    init {
        require(additionalDocuments.all { it.initialBaseUri.toString().isNotEmpty() }) {
            "Each additional schema document needs the URI it was retrieved from"
        }
        val rootDraft = root.namedDraft() ?: Draft7
        documents = (listOf(root) + additionalDocuments + metaSchemas).map { schemaDocument ->
            val draft = schemaDocument.namedDraft() ?: rootDraft
            IndexedDocument(schemaDocument, draft, isMetaSchema = metaSchemas.any { it === schemaDocument })
        }
        // only their `$id`s identify the meta-schemas, so any other schema claiming one of their URIs wins
        documentRootsByUri = documents.withIndex().filterNot { it.value.isMetaSchema }
            .associate { (index, document) -> document.initialBaseUri to DocumentPointer(index, emptyList()) }
        Indexer().indexDocuments()
    }

    private val rootPointer =
        DocumentPointer(document = documents.indexOfFirst { it.schemaDocument === root }, path = emptyList())

    /** The subschema [root] holds */
    internal val rootSchema: Subschema get() = schemaAt(rootPointer)

    /**
     * The subschema at [pointer], which must point to a value.  There is one subschema per pointer: it is read when
     * first asked for, and every later call returns the same object.
     */
    private fun schemaAt(pointer: DocumentPointer): Subschema =
        withLock(schemasRead) { schemasRead[pointer] ?: readSchemaAt(pointer).also { schemasRead[pointer] = it } }

    /**
     * Reads the value at [pointer] as a subschema.  Reading never fails: whatever is wrong with the value becomes one
     * of the subschema's [errors][Subschema.errors].
     */
    private fun readSchemaAt(pointer: DocumentPointer): Subschema =
        draftOf(pointer).read(checkNotNull(valueAt(pointer)), LookupAt(pointer))

    /** The [SchemaLookup] of the schema object at [pointer] */
    private inner class LookupAt(private val pointer: DocumentPointer) : SchemaLookup {
        override fun subschema(path: List<ReferenceToken>) = schemaAt(pointer.below(path))

        override fun schemaNamedBy(ref: String): SchemaResolution {
            val refUri = keywordsBaseUriOf(pointer).resolve(ref)
            val target = pointerNamedBy(refUri) ?: return SchemaResolution.Failed(resolutionFailure(refUri))
            // no lock of its own: schemaAt's cache already returns one schema per pointer
            return SchemaResolution.Found(lazy(LazyThreadSafetyMode.PUBLICATION) { schemaAt(target) })
        }
    }

    /**
     * The subschema read from [value], which must be a value inside one of the documents: the very object, not one
     * equal to it
     */
    // schema todo remove once tooling navigates by schema instead of by value: this searches the documents
    fun schemaOf(value: KsonValue): Subschema {
        val pointer = documents.indices.firstNotNullOfOrNull { document ->
            pathTo(value, documents[document].value)?.let { DocumentPointer(document, it) }
        }
        return schemaAt(requireNotNull(pointer) { "The value is in none of the documents" })
    }

    /** The retrieval URIs of referenced documents that were not supplied */
    val missingDocumentUris: List<UriReference>
        get() = schemas.mapNotNull { (pointer, schemaValue) ->
            val ref = schemaValue.ref ?: return@mapNotNull null
            val refUri = keywordsBaseUriOf(pointer).resolve(ref.value)
            refUri.withoutFragment().takeIf {
                it.toString().isNotEmpty() && schemaIdentifiedBy(refUri) == null && schemaIdentifiedBy(it) == null
            }
        }.distinct()

    /**
     * Resolves [ref] to the schema with that `$id` or retrieval URI, or else follows its JSON Pointer fragment within
     * the schema the rest of its URI identifies.
     *
     * @param ref The reference string (e.g., "#foo", "#/definitions/address", "other.json#/definitions/address")
     * @param currentBaseUri The current base URI context for resolving relative references
     * @return The schema [ref] names with the base URI it is read under, or why [ref] names none
     */
    fun resolveRef(ref: String, currentBaseUri: UriReference): RefResolution {
        val refUri = currentBaseUri.resolve(ref)
        val target = pointerNamedBy(refUri) ?: return resolutionFailure(refUri)
        return RefResolution.Found(ResolvedRef(checkNotNull(valueAt(target)), baseUriOf(target)))
    }

    /**
     * Resolves the `$ref` in [value], if any, following a chain of `$ref`s to the schema it ultimately
     * refers to.  A `$ref` that doesn't resolve or leads back into the chain ends it, and becomes the result's
     * [unresolvedRef][ResolvedRef.unresolvedRef].
     *
     * @param value The value that might contain a `$ref`
     * @param currentBaseUri The base URI [value] is read under
     * @return The schema at the end of the chain, and the base URI it is read under
     */
    // schema todo this follows a `$ref` in place of its schema, as Draft 7 does, whatever the draft of the document
    //   [value] is in
    fun resolveRefIfPresent(value: KsonValue, currentBaseUri: UriReference): ResolvedRef {
        val followed = mutableListOf<KsonValue>()
        var current = ResolvedRef(value, currentBaseUri)
        while (true) {
            val ref = Draft7.schemaValue(current.resolvedValue).ref ?: return current
            followed.add(current.resolvedValue)
            val target = when (val resolution = resolveRef(ref.value, current.resolvedValueBaseUri)) {
                is RefResolution.Found -> resolution.target
                is RefResolution.Failure ->
                    return current.copy(unresolvedRef = UnresolvedRef.MissingTarget(ref, resolution))
            }
            val leadsBack = followed.any { it === target.resolvedValue }
            if (leadsBack) return current.copy(unresolvedRef = UnresolvedRef.Cycle(ref))
            current = target
        }
    }

    /**
     * Returns the pointer to the schema [uri] identifies, or null if no document was retrieved from [uri] and no
     * schema's `$id` resolves to it
     */
    private fun schemaIdentifiedBy(uri: UriReference): DocumentPointer? {
        val identifyingUri = uri.withoutEmptyFragment()
        return documentRootsByUri[identifyingUri] ?: schemasById[identifyingUri]?.maxWithOrNull(idOrder)
    }

    /**
     * Returns the pointer to the value [uri] names, or null if it names none.  That value is the schema [uri]
     * identifies, or else the value that [uri]'s JSON Pointer fragment names within the schema the rest of [uri]
     * identifies.
     */
    private fun pointerNamedBy(uri: UriReference): DocumentPointer? {
        schemaIdentifiedBy(uri)?.let { return it }
        val pointer = (uri.fragmentPointer() as? FragmentPointer.Valid)?.pointer ?: return null
        return schemaIdentifiedBy(uri.withoutFragment())?.below(pointer.tokens)?.takeIf { valueAt(it) != null }
    }

    /** Returns the base URI the value at [pointer] is read under.  Its own `$id`, if it has one, is not applied. */
    private fun baseUriOf(pointer: DocumentPointer): UriReference =
        enclosingPointers(pointer).fold(documents[pointer.document].initialBaseUri) { baseUri, enclosing ->
            schemas[enclosing]?.baseUriUnder(baseUri) ?: baseUri
        }

    /** Returns the base URI of the keywords of the schema at [pointer] */
    private fun keywordsBaseUriOf(pointer: DocumentPointer): UriReference {
        val baseUri = baseUriOf(pointer)
        return schemas[pointer]?.baseUriUnder(baseUri) ?: baseUri
    }

    /** Returns the draft of the document [pointer] points into */
    private fun draftOf(pointer: DocumentPointer): Draft = documents[pointer.document].draft

    /** Returns the draft among the [drafts] that this document's `$schema` names, if any */
    private fun SchemaDocument.namedDraft(): Draft? {
        val schema = (value as? KsonObject)?.propertyLookup?.get($$"$schema") as? KsonString ?: return null
        val uri = UriReference.parse(schema.value).withoutEmptyFragment()
        return drafts.find { it.uri == uri }
    }

    /** Returns the pointers to the values enclosing the value at [pointer], outermost first */
    private fun enclosingPointers(pointer: DocumentPointer): List<DocumentPointer> =
        pointer.path.indices.map { DocumentPointer(pointer.document, pointer.path.subList(0, it)) }

    /** Returns the value at [pointer], or null if there is none. */
    private fun valueAt(pointer: DocumentPointer): KsonValue? =
        pointer.path.fold<ReferenceToken, KsonValue?>(documents[pointer.document].value) { value, token ->
            when (value) {
                is KsonObject -> value.propertyLookup[token.name]
                is KsonList -> token.arrayIndex?.let { value.elements.getOrNull(it) }
                else -> null
            }
        }

    /**
     * Finds the schemas in the [documents].  Reading a schema identifies it by its `$id`, follows its `$ref` and
     * registers its subschemas.
     *
     * A schema is read again when something found later can change its base URI or where its `$ref` leads: an
     * enclosing value turning out to be a schema with an `$id`, or its `$ref`'s resource gaining or losing an `$id`.
     *
     * A value stays a schema once a `$ref` has pointed to it, even if a schema found later redirects that `$ref`.
     */
    private inner class Indexer {
        /** The schemas to read, some of them again */
        private val unread = ArrayDeque<DocumentPointer>()

        /** The URI each schema's `$id` resolved to when the schema was last read */
        private val idUris = mutableMapOf<DocumentPointer, UriReference>()

        /** The schemas whose `$ref` has pointed into each resource, by the resource's URI */
        private val referringSchemas = mutableMapOf<UriReference, MutableSet<DocumentPointer>>()

        /** For each value that has an `$id` but is not a schema yet, the schemas found inside it so far */
        private val awaitingEnclosingSchema = mutableMapOf<DocumentPointer, MutableList<DocumentPointer>>()

        fun indexDocuments() {
            documents.indices.forEach { register(DocumentPointer(it, emptyList())) }
            while (unread.isNotEmpty()) read(unread.removeFirst())
        }

        /** Makes the value at [pointer] a schema and queues it for reading, unless it is a schema already */
        private fun register(pointer: DocumentPointer) {
            if (pointer in schemas) return
            schemas[pointer] = draftOf(pointer).schemaValue(checkNotNull(valueAt(pointer)))
            unread += pointer
            awaitingEnclosingSchema.remove(pointer)?.let(unread::addAll)
            for (enclosing in enclosingPointers(pointer)) {
                if (enclosing in schemas) continue
                if (draftOf(enclosing).schemaValue(checkNotNull(valueAt(enclosing))).id != null) {
                    awaitingEnclosingSchema.getOrPut(enclosing, ::mutableListOf) += pointer
                }
            }
        }

        private fun read(schema: DocumentPointer) {
            val schemaValue = schemas.getValue(schema)
            val keywordsBaseUri = keywordsBaseUriOf(schema)
            if (schemaValue.id != null) identifyById(schema, keywordsBaseUri)
            schemaValue.ref?.let { follow(schema, keywordsBaseUri.resolve(it.value)) }
            schemaValue.subschemaPaths.forEach { register(schema.below(it)) }
        }

        private fun follow(schema: DocumentPointer, refUri: UriReference) {
            referringSchemas.getOrPut(refUri.withoutFragment(), ::mutableSetOf) += schema
            pointerNamedBy(refUri)?.let(::register)
        }

        /**
         * Identifies [schema] by [idUri], the URI its `$id` resolves to under its current base URI.  [schema] stops
         * being identified by the URI its `$id` resolved to before, if that was different.
         */
        private fun identifyById(schema: DocumentPointer, idUri: UriReference) {
            val previousIdUri = idUris.put(schema, idUri)
            if (previousIdUri == idUri) return
            if (previousIdUri != null) {
                schemasById.getValue(previousIdUri) -= schema
                unread += referringSchemas[previousIdUri].orEmpty()
            }
            schemasById.getOrPut(idUri, ::mutableSetOf) += schema
            unread += referringSchemas[idUri].orEmpty()
        }
    }
}

/** The JSON Pointer tokens from [from] to [target] inside it, or null when [target] is not inside [from] */
private fun pathTo(target: KsonValue, from: KsonValue): List<ReferenceToken>? = when {
    from === target -> emptyList()
    // a value is located inside its parent, so the search skips any value that does not contain the target
    target.location !in from.location -> null
    from is KsonObject -> from.propertyLookup.firstNotNullOfOrNull { (key, value) ->
        pathTo(target, value)?.let { listOf(ReferenceToken(key)) + it }
    }
    from is KsonList -> from.elements.withIndex().firstNotNullOfOrNull { (index, element) ->
        pathTo(target, element)?.let { listOf(ReferenceToken(index.toString())) + it }
    }
    else -> null
}

/** The base URI this document's root `$id` resolves against: its retrieval URI without a fragment, or else empty */
private val SchemaDocument.initialBaseUri: UriReference
    get() = retrievalUri?.withoutFragment() ?: UriReference.parse("")

/**
 * The schema at the end of [path] with the base URI it is read under, or this schema when [path] is empty.  Each value
 * in [path] sits directly inside the one before it, the first directly inside this schema.
 */
fun ResolvedRef.descend(path: List<KsonValue>): ResolvedRef = path.fold(this) { parent, value ->
    ResolvedRef(value, parent.resolvedValueBaseUri.withIdOf(parent.resolvedValue))
}

/** The base URI for [schema]'s keywords when [schema] is read under this URI by Draft 7 */
// schema todo this hardcodes Draft 7 instead of the draft of the document [schema] is in
fun UriReference.withIdOf(schema: KsonValue): UriReference = Draft7.schemaValue(schema).baseUriUnder(this)

/**
 * Returns the base URI of this schema's keywords under [uri]: its `$id` resolved against [uri], or [uri] when it
 * has none
 */
private fun SchemaValue.baseUriUnder(uri: UriReference): UriReference =
    id?.let { uri.resolve(it.value).withoutEmptyFragment() } ?: uri

/** This URI without its fragment when that is empty, as `other.json#` identifies the same schema as `other.json` */
private fun UriReference.withoutEmptyFragment(): UriReference = if (fragment == "") withoutFragment() else this

/** Why [uri] names no value */
private fun resolutionFailure(uri: UriReference): RefResolution.Failure =
    when (val fragmentPointer = uri.fragmentPointer()) {
        is FragmentPointer.Malformed -> RefResolution.MalformedPointer(fragmentPointer.message)
        else -> RefResolution.NotFound
    }

/**
 * A schema node resolved during navigation, carrying the context of how it was found.
 *
 * @param resolvedValue The value at this location
 * @param resolvedValueBaseUri The base URI [resolvedValue] is read under.  Its own `$id`, if it has one, is
 *   not applied yet: whatever reads its keywords applies it first, with [withIdOf].
 * @param unresolvedRef The `$ref` [resolvedValue] holds that couldn't be followed, if any
 */
data class ResolvedRef(
    val resolvedValue: KsonValue,
    val resolvedValueBaseUri: UriReference,
    val unresolvedRef: UnresolvedRef? = null
) {
    /** True when [resolvedValue] holds an [unresolvedRef] */
    val endsAtUnresolvedRef: Boolean get() = unresolvedRef != null
}

/** The schema a `$ref` names, or why it names none */
sealed interface RefResolution {
    data class Found(val target: ResolvedRef) : RefResolution

    /** Why a `$ref` names no schema */
    sealed interface Failure : RefResolution

    /** No schema has the URI the `$ref` names */
    data object NotFound : Failure

    /** The `$ref`'s fragment is a malformed JSON Pointer, as [message] explains */
    data class MalformedPointer(val message: Message) : Failure
}

/** Finds the subschemas below a schema object that is being read, and the schema its `$ref` names */
internal interface SchemaLookup {
    /** Returns the subschema at [path] below the schema object */
    fun subschema(path: List<ReferenceToken>): Subschema

    /** Returns the schema that [ref] names, or why it names none.  [ref] is the value of the schema object's `$ref`. */
    fun schemaNamedBy(ref: String): SchemaResolution
}

/** The subschema a `$ref` names, or why it names none */
internal sealed interface SchemaResolution {
    /**
     * The `$ref` names [target].  [target] is read only when first asked for, because the `$ref` may name a schema
     * that is still being read, such as the one it is in.
     */
    class Found(val target: Lazy<Subschema>) : SchemaResolution

    /** The `$ref` names no schema, for the reason [failure] gives */
    class Failed(val failure: RefResolution.Failure) : SchemaResolution
}

/** A `$ref` that couldn't be followed to a schema, and why */
sealed interface UnresolvedRef {
    /** The `$ref`'s value */
    val ref: KsonString

    /** [ref] names no schema, for the reason [failure] gives */
    data class MissingTarget(override val ref: KsonString, val failure: RefResolution.Failure) : UnresolvedRef

    /** [ref] leads back to a schema earlier in its chain of `$ref`s */
    data class Cycle(override val ref: KsonString) : UnresolvedRef
}
