package org.kson.schema

import org.kson.KsonCore
import org.kson.parser.messages.MessageType
import org.kson.uri.UriReference
import org.kson.value.KsonObject
import org.kson.value.KsonString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame

/**
 * Tests for how [SchemaDocumentIndex] indexes schemas and resolves `$ref`s among them.
 */
class SchemaDocumentIndexTest {

    /** The parts of a [ResolvedRef] these tests compare */
    private data class Resolved(val title: String?, val baseUri: String, val endsAtUnresolvedRef: Boolean = false) {
        constructor(resolved: ResolvedRef) : this(
            ((resolved.resolvedValue as KsonObject).propertyLookup["title"] as? KsonString)?.value,
            resolved.resolvedValueBaseUri.toString(),
            resolved.endsAtUnresolvedRef
        )
    }

    private fun value(source: String): KsonObject = KsonCore.parseToAst(source).ksonValue as KsonObject

    /** Resolves [ref] as [schema]'s root `$ref` would be. */
    private fun resolveRef(schema: String, ref: String): RefResolution {
        val schemaDocumentIndex = SchemaDocumentIndex(SchemaDocument(value(schema)))
        return schemaDocumentIndex.resolveRef(ref, schemaDocumentIndex.rootBaseUri)
    }

    /** Resolves the `$ref` of the value at [pointer] in [schema], following any chain of `$ref`s */
    private fun resolveRefAt(schema: String, pointer: String): Resolved {
        val schemaDocumentIndex = SchemaDocumentIndex(SchemaDocument(value(schema)))
        val resolution = schemaDocumentIndex.resolveRef("#$pointer", schemaDocumentIndex.rootBaseUri)
        val holder = assertIs<RefResolution.Found>(resolution, "no value at $pointer").target
        return Resolved(schemaDocumentIndex.resolveRefIfPresent(holder.resolvedValue, holder.resolvedValueBaseUri))
    }

    /** The schema this resolution found */
    private fun RefResolution.found(): Resolved = Resolved(assertIs<RefResolution.Found>(this).target)

    /** An `allOf` of `$ref`s to [refs], which the index follows in that order */
    private fun allOfRefs(refs: List<String>): String =
        refs.joinToString(prefix = "allOf: [", postfix = "]\n") { $$"{ '$ref': '$$it' }" }

    @Test
    fun followsAChainOfRefs() {
        // `first`'s title is ignored because it sits beside a `$ref`
        val schema = $$"""
            properties:
              field:
                '$ref': '#/$defs/first'
                .
              .
            '$defs':
              first:
                '$ref': '#/$defs/second'
                title: first
                .
              second:
                title: second
        """.trimIndent()
        assertEquals(Resolved("second", ""), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun resolvesARefBesideAnIdUnderTheParentSchemasId() {
        // `first`'s `$ref` would name the root's `second` if it were resolved under the root's base URI
        val schema = $$"""
            properties:
              field:
                '$ref': '#/definitions/outer/definitions/first'
                .
              .
            definitions:
              outer:
                '$id': 'http://example.com/outer.json'
                definitions:
                  first:
                    '$id': 'http://example.com/first.json'
                    '$ref': '#/definitions/second'
                    .
                  second:
                    title: 'outer second'
                    .
                  .
                .
              second:
                title: 'root second'
        """.trimIndent()
        assertEquals(
            Resolved("outer second", "http://example.com/outer.json"),
            resolveRefAt(schema, "/properties/field")
        )
    }

    @Test
    fun stopsAtARefLeadingBackIntoTheChain() {
        // `second`'s `$ref` leads back to `first`, which the chain already holds, so the chain ends
        // at `second`
        val schema = $$"""
            properties:
              field:
                '$ref': '#/$defs/first'
                .
              .
            '$defs':
              first:
                '$ref': '#/$defs/second'
                title: first
                .
              second:
                '$ref': '#/$defs/first'
                title: second
        """.trimIndent()
        assertEquals(Resolved("second", "", endsAtUnresolvedRef = true), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun stopsAtARefToNothing() {
        // `first`'s `$ref` names no schema, so the chain ends at `first`
        val schema = $$"""
            properties:
              field:
                '$ref': '#/$defs/first'
                .
              .
            '$defs':
              first:
                '$ref': '#/$defs/missing'
                title: first
        """.trimIndent()
        assertEquals(Resolved("first", "", endsAtUnresolvedRef = true), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun stopsAtARefWithAMalformedPointer() {
        // `~2` is no JSON Pointer escape, so `first`'s `$ref` names no schema and the chain ends at `first`
        val schema = $$"""
            properties:
              field:
                '$ref': '#/$defs/first'
                .
              .
            '$defs':
              first:
                '$ref': '#/$defs/a~2b'
                title: first
        """.trimIndent()
        assertEquals(Resolved("first", "", endsAtUnresolvedRef = true), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun distinguishesNotFoundFromMalformedPointer() {
        // `~2` is not a JSON Pointer escape, so the pointer is malformed even though its document is missing
        val schema = $$"""
            '$defs':
              target:
                title: target
        """.trimIndent()
        val malformed = RefResolution.MalformedPointer(MessageType.JSON_POINTER_INVALID_ESCAPE.create("2"))

        assertIs<RefResolution.Found>(resolveRef(schema, $$"#/$defs/target"))
        assertEquals(RefResolution.NotFound, resolveRef(schema, $$"#/$defs/missing"))
        assertEquals(RefResolution.NotFound, resolveRef(schema, "missing.json"))
        assertEquals(malformed, resolveRef(schema, $$"#/$defs/a~2b"))
        assertEquals(malformed, resolveRef(schema, "missing.json#/a~2b"))
    }

    @Test
    fun resolvesAPercentEncodedUtf8Pointer() {
        val schema = $$"""
            properties:
              field:
                '$ref': '#/$defs/caf%C3%A9'
                .
              .
            '$defs':
              café:
                title: café
        """.trimIndent()
        assertEquals(Resolved("café", ""), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun doesNotResolveAPointerThroughAnArrayIndexWithALeadingZero() {
        // `01` is not an RFC 6901 array index, so the `$ref` names nothing and `x` is read only under `second/`
        val schema = $$"""
            '$id': 'http://example.com/root.json'
            allOf:
              - '$ref': '#/items/01/properties/x'
                .
            items:
              - {}
              - '$id': 'http://example.com/second/'
                properties:
                  x:
                    '$id': 'x.json'
        """.trimIndent()
        assertEquals(RefResolution.NotFound, resolveRef(schema, "#/items/01/properties/x"))
        assertIs<RefResolution.Found>(resolveRef(schema, "http://example.com/second/x.json"))
        assertEquals(RefResolution.NotFound, resolveRef(schema, "http://example.com/x.json"))
    }

    @Test
    fun resolvesAPointerWithinTheSchemaItsRefNames() {
        val schema = $$"""
            properties:
              field:
                '$ref': 'other.json#/definitions/target'
                .
              .
            definitions:
              target:
                title: 'root target'
                .
              other:
                '$id': 'other.json'
                definitions:
                  target:
                    title: 'other target'
        """.trimIndent()
        assertEquals(Resolved("other target", "other.json"), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun readsASchemaFoundByItsIdUnderTheBaseUriItSitsUnder() {
        // `anchored` sits in other.json, so it is read under other.json, not under root.json, which refers to it
        val schema = $$"""
            '$id': 'http://example.com/root.json'
            properties:
              field:
                '$ref': 'other.json#anchored'
                .
              .
            definitions:
              other:
                '$id': 'other.json'
                definitions:
                  anchored:
                    '$id': '#anchored'
                    title: anchored
        """.trimIndent()
        assertEquals(Resolved("anchored", "http://example.com/other.json"), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun doesNotResolveAPlainNameFragmentToAnIdWithoutOne() {
        // `#target` names a fragment of this document, which no `$id` declares; the `$id` `target` names another
        // document
        val schema = $$"""
            properties:
              field:
                '$ref': '#target'
                .
              .
            definitions:
              target:
                '$id': target
                title: target
        """.trimIndent()
        assertEquals(Resolved(null, "", endsAtUnresolvedRef = true), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun doesNotReadAColonInARelativePathAsAScheme() {
        // against no base, `./a:b` is the relative path `a:b`, while the `$id` `a:b` is a URI with the scheme `a`
        val schema = $$"""
            properties:
              field:
                '$ref': './a:b'
                .
              .
            definitions:
              target:
                '$id': 'a:b'
                title: target
        """.trimIndent()
        assertEquals(Resolved(null, "", endsAtUnresolvedRef = true), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun doesNotResolveARefToAnIdUnderDefs() {
        // Draft 7 has no `$defs`, so `target` is data, whose `$id` identifies no schema
        val schema = $$"""
            properties:
              field:
                '$ref': 'http://example.com/target.json'
                .
              .
            '$defs':
              target:
                '$id': 'http://example.com/target.json'
                title: target
        """.trimIndent()
        assertEquals(Resolved(null, "", endsAtUnresolvedRef = true), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun doesNotResolveARefToAnIdBesideARef() {
        val schema = $$"""
            properties:
              field:
                '$ref': 'http://example.com/target.json'
                .
              .
            definitions:
              target:
                '$id': 'http://example.com/target.json'
                '$ref': '#/definitions/other'
                .
              other:
                title: other
        """.trimIndent()
        assertEquals(Resolved(null, "", endsAtUnresolvedRef = true), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun doesNotLetAnIdBesideARefReplaceTheSchemaWithThatId() {
        val schema = $$"""
            properties:
              field:
                '$ref': 'http://example.com/target.json'
                .
              .
            definitions:
              target:
                '$id': 'http://example.com/target.json'
                title: target
                .
              impostor:
                '$id': 'http://example.com/target.json'
                '$ref': '#/definitions/other'
                .
              other:
                title: other
        """.trimIndent()
        assertEquals(Resolved("target", ""), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun resolvesAnIdSharedByReferencedValuesToTheDeepestOne() {
        val schema = $$"""
            allOf:
              - '$ref': '#/extension/deep/a/b'
              - '$ref': '#/extension/shallow'
                .
            properties:
              field:
                '$ref': 'http://x.test/shared.json'
                .
              .
            extension:
              shallow:
                '$id': 'http://x.test/shared.json'
                title: shallow
                .
              deep:
                a:
                  b:
                    '$id': 'http://x.test/shared.json'
                    title: deep
        """.trimIndent()
        assertEquals(Resolved("deep", ""), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun resolvesAnIdSharedByADeeperAndALaterSchemaToTheDeeperOne() {
        val schema = $$"""
            properties:
              field:
                '$ref': 'http://x.test/shared.json'
                .
              .
            definitions:
              a:
                definitions:
                  b:
                    '$id': 'http://x.test/shared.json'
                    title: deep
                    .
                  .
                .
              c:
                '$id': 'http://x.test/shared.json'
                title: 'shallow later'
        """.trimIndent()
        assertEquals(Resolved("deep", ""), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun resolvesAnIdSharedByEquallyDeepValuesToTheLastOne() {
        // whichever is referenced first, `second` comes after `first` in the document
        val propertiesAndExtension = $$"""
            properties:
              field:
                '$ref': 'http://x.test/shared.json'
                .
              .
            extension:
              first:
                '$id': 'http://x.test/shared.json'
                title: first
                .
              second:
                '$id': 'http://x.test/shared.json'
                title: second
        """.trimIndent()
        val refs = listOf("#/extension/first", "#/extension/second")
        for (order in listOf(refs, refs.reversed())) {
            val schema = allOfRefs(order) + propertiesAndExtension
            assertEquals(Resolved("second", ""), resolveRefAt(schema, "/properties/field"), "refs in order $order")
        }
    }

    @Test
    fun resolvesAnIdSharedByDocumentRootsToTheLastDocument() {
        val documents = listOf("first", "second").map { name ->
            val source = $$"""
                '$id': 'http://x.test/shared.json'
                title: $$name
            """.trimIndent()
            SchemaDocument(value(source), UriReference.parse("http://x.test/$name.json"))
        }
        val schemaDocumentIndex = SchemaDocumentIndex(SchemaDocument(value("{}")), documents)

        val resolution = schemaDocumentIndex.resolveRef("http://x.test/shared.json", schemaDocumentIndex.rootBaseUri)

        assertEquals(Resolved("second", "http://x.test/second.json"), resolution.found())
    }

    @Test
    fun resolvesAUriSharedByADocumentAndADeeperIdToTheDocument() {
        val root = value($$"""
            definitions:
              a:
                definitions:
                  b:
                    '$id': 'file:///other.json'
                    title: embedded
        """.trimIndent())
        val schemaDocumentIndex = SchemaDocumentIndex(
            SchemaDocument(root, UriReference.parse("file:///root.json")),
            listOf(SchemaDocument(value("title: supplied"), UriReference.parse("file:///other.json")))
        )

        val resolution = schemaDocumentIndex.resolveRef("file:///other.json", schemaDocumentIndex.rootBaseUri)

        assertEquals(Resolved("supplied", "file:///other.json"), resolution.found())
    }

    @Test
    fun resolvesAUriSharedByADocumentAndALaterIdToTheDocument() {
        val other = value($$"""
            '$id': 'file:///root.json'
            title: other
        """.trimIndent())
        val schemaDocumentIndex = SchemaDocumentIndex(
            SchemaDocument(value("title: root"), UriReference.parse("file:///root.json")),
            listOf(SchemaDocument(other, UriReference.parse("file:///other.json")))
        )

        val resolution = schemaDocumentIndex.resolveRef("file:///root.json", schemaDocumentIndex.rootBaseUri)

        assertEquals(Resolved("root", "file:///root.json"), resolution.found())
    }

    @Test
    fun resolvesTheMetaSchemaUriToTheBuiltInOne() {
        val resolution = resolveRef("{}", "http://json-schema.org/draft-07/schema#")
        assertSame(KsonDraft7MetaSchema.schemaValue, assertIs<RefResolution.Found>(resolution).target.resolvedValue)
    }

    @Test
    fun resolvesRefsWithinARootWithTheMetaSchemaIdToThatRoot() {
        val root = value($$"""
            '$id': 'http://json-schema.org/draft-07/schema#'
            title: root
            definitions:
              mine:
                title: mine
        """.trimIndent())
        val schemaDocumentIndex = SchemaDocumentIndex(SchemaDocument(root))
        val baseUri = UriReference.parse("http://json-schema.org/draft-07/schema")

        val mine = schemaDocumentIndex.resolveRef("#/definitions/mine", baseUri)
        val self = schemaDocumentIndex.resolveRef("#", baseUri)

        assertEquals(Resolved("mine", "http://json-schema.org/draft-07/schema"), mine.found())
        assertEquals(Resolved("root", ""), self.found())
    }

    @Test
    fun resolvesTheMetaSchemaUriToADocumentSuppliedUnderIt() {
        val schemaDocumentIndex = SchemaDocumentIndex(
            SchemaDocument(value("{}")),
            listOf(SchemaDocument(value("title: custom"), UriReference.parse(KsonDraft7MetaSchema.ID)))
        )

        val resolution = schemaDocumentIndex.resolveRef(KsonDraft7MetaSchema.ID, schemaDocumentIndex.rootBaseUri)

        assertEquals(Resolved("custom", KsonDraft7MetaSchema.ID), resolution.found())
    }

    @Test
    fun resolvesTheMetaSchemaUriToADocumentWithThatId() {
        val vendored = value($$"""
            '$id': 'http://json-schema.org/draft-07/schema#'
            definitions:
              custom:
                title: custom
        """.trimIndent())
        val schemaDocumentIndex = SchemaDocumentIndex(
            SchemaDocument(value("{}")),
            listOf(SchemaDocument(vendored, UriReference.parse("file:///vendored.json")))
        )

        val resolution = schemaDocumentIndex.resolveRef(
            "http://json-schema.org/draft-07/schema#/definitions/custom",
            schemaDocumentIndex.rootBaseUri
        )

        assertEquals(Resolved("custom", "http://json-schema.org/draft-07/schema"), resolution.found())
    }

    @Test
    fun resolvesAPointerWithinTheDeepestSchemaSharingAnId() {
        // `allOf` comes after `definitions`, so its `$ref` is followed between reading `shallow` and reading `deep`
        val schema = $$"""
            definitions: {
              shallow: { '$id': 'http://x.test/shared.json' }
              wrapper: {
                definitions: {
                  deep: { '$id': 'http://x.test/shared.json', extension: { target: { '$ref': 'probe.json' } } }
                }
              }
            }
            allOf: [{ '$ref': 'http://x.test/shared.json#/extension/target' }]
        """.trimIndent()
        val root = SchemaDocument(value(schema), UriReference.parse("file:///root.json"))
        // probe.json is missing only if `target` was read as a schema
        assertEquals(
            listOf(UriReference.parse("http://x.test/probe.json")),
            SchemaDocumentIndex(root).missingDocumentUris
        )
    }

    @Test
    fun resolvesAPointerWithinTheOnlySchemaWithTheRefsUri() {
        val definitionsAndExtension = $$"""
            definitions: {
              real: { '$id': 'file:///real.json', extension: { target: { '$ref': 'probe.json' } } }
            }
            extension: {
              makesOuterASchema: { '$ref': '#/extension/outer' }
              outer: { '$id': 'http://outer.test/', lookalike: { '$id': 'real.json' } }
            }
        """.trimIndent()
        // `allOf` comes before `definitions`, so the `$ref` into real.json is followed before `real` is read
        val refs = listOf(
            "#/extension/outer/lookalike",
            "file:///real.json#/extension/target",
            "#/extension/makesOuterASchema"
        )
        for (order in listOf(refs, refs.reversed())) {
            val schema = allOfRefs(order) + definitionsAndExtension
            val root = SchemaDocument(value(schema), UriReference.parse("file:///root.json"))
            // probe.json is missing only if `target` was read as a schema
            assertEquals(
                listOf(UriReference.parse("file:///probe.json")),
                SchemaDocumentIndex(root).missingDocumentUris,
                "refs in order $order"
            )
        }
    }

    @Test
    fun doesNotResolveARefToAnIdInAKeywordBesideARef() {
        val schema = $$"""
            properties:
              field:
                '$ref': 'http://example.com/nested.json'
                .
              .
            definitions:
              holder:
                '$ref': '#/definitions/other'
                definitions:
                  nested:
                    '$id': 'http://example.com/nested.json'
                    title: nested
                    .
                  .
                .
              other:
                title: other
        """.trimIndent()
        assertEquals(Resolved(null, "", endsAtUnresolvedRef = true), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun resolvesARefToAnIdBesideARefThatIsNotAString() {
        val schema = $$"""
            properties:
              field:
                '$ref': 'http://example.com/holder/nested.json'
                .
              .
            definitions:
              holder:
                '$id': 'http://example.com/holder/'
                '$ref': 42
                definitions:
                  nested:
                    '$id': 'nested.json'
                    title: nested
        """.trimIndent()
        assertEquals(Resolved("nested", "http://example.com/holder/"), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun resolvesAPointerIntoAKeywordBesideARefUnderTheBaseUriIgnoringItsId() {
        val schema = $$"""
            '$id': 'http://example.com/root.json'
            properties:
              field:
                '$ref': '#/allOf/0/definitions/target'
                .
              .
            allOf:
              - '$id': 'http://example.com/ignored.json'
                '$ref': '#/definitions/other'
                definitions:
                  target:
                    title: target
                    .
                  .
                .
            definitions:
              other: {}
        """.trimIndent()
        assertEquals(Resolved("target", "http://example.com/root.json"), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun resolvesAPointerIntoDefsUnderTheRootsBaseUri() {
        // Draft 7 has no `$defs`, so `outer` is data, whose `$id` sets no base URI for `inner`
        val schema = $$"""
            '$id': 'http://example.com/root.json'
            properties:
              field:
                '$ref': '#/$defs/outer/$defs/inner'
                .
              .
            '$defs':
              outer:
                '$id': 'http://example.com/outer.json'
                '$defs':
                  inner:
                    title: inner
        """.trimIndent()
        assertEquals(Resolved("inner", "http://example.com/root.json"), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun ignoresAnIdOfDataAlongAPointer() {
        // only `x` is referenced, so `deep` is data: its `$id` neither sets the base URI for `x` nor identifies `deep`
        val schema = $$"""
            '$id': 'http://example.com/root.json'
            properties:
              field:
                '$ref': '#/extension/deep/x'
                .
              .
            extension:
              deep:
                '$id': 'http://example.com/deep.json'
                x:
                  title: x
        """.trimIndent()
        assertEquals(Resolved("x", "http://example.com/root.json"), resolveRefAt(schema, "/properties/field"))
        assertEquals(RefResolution.NotFound, resolveRef(schema, "http://example.com/deep.json"))
    }

    @Test
    fun resolvesIdsAndRefsAtAnyDepthInsideAReferencedSchemaUnderItsId() {
        val extension = $$"""
            extension:
              makesOuterASchema:
                '$ref': '#/extension/outer'
                .
              outer:
                '$id': 'http://x.test/outer/'
                middle:
                  inner:
                    '$id': 'inner.json'
                    title: inner
                    .
                  .
                link:
                  '$ref': '#/extension/target'
                  .
                extension:
                  target:
                    '$id': 'target.json'
                    title: target
        """.trimIndent()
        // `outer` becomes a schema after `inner` and `link` are read in the first order, and before in the second
        val refs = listOf(
            "#/extension/outer/middle/inner",
            "#/extension/outer/link",
            "#/extension/makesOuterASchema"
        )
        for (order in listOf(refs, refs.reversed())) {
            val schema = allOfRefs(order) + extension
            val inner = resolveRef(schema, "http://x.test/outer/inner.json").found()
            assertEquals(Resolved("inner", "http://x.test/outer/"), inner, "refs in order $order")
            assertEquals(RefResolution.NotFound, resolveRef(schema, "inner.json"), "refs in order $order")
            val target = resolveRef(schema, "http://x.test/outer/target.json").found()
            assertEquals(Resolved("target", "http://x.test/outer/"), target, "refs in order $order")
        }
    }

    @Test
    fun resolvesAPointerWithinASchemaWithARelativeId() {
        // `other`'s `$id` resolves against the root's once, so `a` is read under sub/other.json rather than
        // sub/sub/other.json
        val schema = $$"""
            '$id': 'http://example.com/root.json'
            properties:
              field:
                '$ref': 'sub/other.json#/definitions/a'
                .
              .
            definitions:
              other:
                '$id': 'sub/other.json'
                definitions:
                  a:
                    title: a
        """.trimIndent()
        assertEquals(Resolved("a", "http://example.com/sub/other.json"), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun resolvesAPointerWithinASchemaWithARelativeIdWithoutARootId() {
        val schema = $$"""
            properties:
              field:
                '$ref': 'sub/other.json#/definitions/a'
                .
              .
            definitions:
              other:
                '$id': 'sub/other.json'
                definitions:
                  a:
                    title: a
        """.trimIndent()
        assertEquals(Resolved("a", "sub/other.json"), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun resolvesARefUnderARelativeRootId() {
        // the ref and `other`'s `$id` both resolve against the root's `$id`, to sub/other.json
        val schema = $$"""
            '$id': 'sub/root.json'
            properties:
              field:
                '$ref': 'other.json'
                .
              .
            definitions:
              other:
                '$id': 'other.json'
                title: other
        """.trimIndent()
        assertEquals(Resolved("other", "sub/root.json"), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun resolvesARootRefBesideTheRootIdInTheRootDocument() {
        // `target` is read under the retrieval URI, which is empty here
        val schema = $$"""
            '$id': 'http://example.com/root.json'
            '$ref': '#/$defs/target'
            '$defs':
              target:
                title: target
        """.trimIndent()
        assertEquals(Resolved("target", ""), resolveRefAt(schema, ""))
    }

    @Test
    fun resolvesARefWithoutAFragmentToAnIdWithAnEmptyOne() {
        // `other.json#` identifies the same schema as `other.json`
        val schema = $$"""
            properties:
              field:
                '$ref': 'other.json'
                .
              .
            definitions:
              other:
                '$id': 'other.json#'
                title: other
        """.trimIndent()
        assertEquals(Resolved("other", ""), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun resolvesAPointerWithinASchemaWhoseIdHasAnEmptyFragment() {
        val schema = $$"""
            properties:
              field:
                '$ref': 'other.json#/definitions/target'
                .
              .
            definitions:
              other:
                '$id': 'other.json#'
                definitions:
                  target:
                    title: target
        """.trimIndent()
        assertEquals(Resolved("target", "other.json"), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun resolvesARefWithDotSegments() {
        val schema = $$"""
            '$id': 'http://example.com/schemas/root.json'
            properties:
              field:
                '$ref': '../shared/defs.json#/definitions/target'
                .
              .
            definitions:
              shared:
                '$id': 'http://example.com/shared/defs.json'
                definitions:
                  target:
                    title: target
        """.trimIndent()
        assertEquals(
            Resolved("target", "http://example.com/shared/defs.json"),
            resolveRefAt(schema, "/properties/field")
        )
    }

    @Test
    fun resolvesANetworkPathRef() {
        // the ref names a host of its own, keeping only the base's scheme
        val schema = $$"""
            '$id': 'http://example.com/root.json'
            properties:
              field:
                '$ref': '//other.example/target.json'
                .
              .
            definitions:
              target:
                '$id': 'http://other.example/target.json'
                title: target
        """.trimIndent()
        assertEquals(Resolved("target", "http://example.com/root.json"), resolveRefAt(schema, "/properties/field"))
    }

    @Test
    fun resolvesAUrnRefToAUrnIdReadUnderAnotherBase() {
        // a URN takes nothing from the base it is read under, so the ref and the `$id` name the same schema
        val schema = $$"""
            '$id': 'http://example.com/root.json'
            properties:
              field:
                '$ref': 'urn:example:target'
                .
              .
            definitions:
              nested:
                '$id': 'http://example.com/nested/nested.json'
                definitions:
                  target:
                    '$id': 'urn:example:target'
                    title: target
        """.trimIndent()
        assertEquals(
            Resolved("target", "http://example.com/nested/nested.json"),
            resolveRefAt(schema, "/properties/field")
        )
    }

    @Test
    fun refsToOnePointerLeadToTheSchemaReadThere() {
        val rootValue = value(
            $$"""
                properties: { p: { '$ref': '#/definitions/a' }, q: { '$ref': '#/definitions/a' } }
                definitions: { a: { type: string } }
            """.trimIndent()
        )
        val schemaDocumentIndex = SchemaDocumentIndex(SchemaDocument(rootValue))
        val root = assertIs<JsonObjectSchema>(schemaDocumentIndex.rootSchema)
        val propertyValues = assertIs<KsonObject>(rootValue.propertyLookup.getValue("properties")).propertyLookup
        fun refChainEndOf(property: String): JsonSchema? =
            assertIs<JsonObjectSchema>(schemaDocumentIndex.schemaOf(propertyValues.getValue(property)))
                .ref?.resolvedSchema()

        val a = root.definitions?.entries?.single { it.key.value == "a" }?.value
        assertIs<JsonObjectSchema>(a)
        assertSame(a, refChainEndOf("p"))
        assertSame(a, refChainEndOf("q"))
    }
}
