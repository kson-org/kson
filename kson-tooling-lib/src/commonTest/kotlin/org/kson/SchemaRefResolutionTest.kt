package org.kson

import org.kson.parser.Coordinates
import org.kson.tooling.KsonTooling
import kotlin.test.*

/**
 * Tests for [org.kson.tooling.KsonTooling.resolveRefAtLocation] - jump to definition within schema documents
 */
class SchemaRefResolutionTest {

    /**
     * Helper to test $ref resolution.
     *
     * [schemaWithMarkers] contains markers:
     * - <target>...</target> marks the expected target location (where the ref should resolve to)
     * - <cursor> marks where the cursor is positioned (on the $ref value)
     *
     * If schemaWithMarkers does NOT contain <target> markers,
     * the test verifies that the result is null or empty.
     */
    private fun assertRefResolution(schemaWithMarkers: String) {
        val targetStartMarker = "<target>"
        val targetEndMarker = "</target>"
        val cursorMarker = "<cursor>"

        fun createCoordinates(document: String, index: Int): Coordinates {
            val beforeIndex = document.take(index)
            val line = beforeIndex.count { it == '\n' }
            val column = index - (beforeIndex.lastIndexOf('\n') + 1)
            return Coordinates(line, column)
        }

        // Find the cursor position
        val cursorIndex = schemaWithMarkers.indexOf(cursorMarker)
        require(cursorIndex != -1) { "Schema must contain a $cursorMarker marker for cursor position" }

        val cursorCoordinates = createCoordinates(schemaWithMarkers, cursorIndex)

        // Find the expected target range
        val targetStartIdx = schemaWithMarkers.indexOf(targetStartMarker)
        val targetEndIdx = schemaWithMarkers.indexOf(targetEndMarker)

        val expectedRange = if (targetStartIdx != -1 && targetEndIdx != -1) {
            val startCoords = createCoordinates(schemaWithMarkers, targetStartIdx)
            val endCoords = createCoordinates(schemaWithMarkers, targetEndIdx)
            startCoords to endCoords
        } else {
            null
        }

        val schema = schemaWithMarkers
            .replace(targetStartMarker, "")
            .replace(targetEndMarker, "")
            .replace(cursorMarker, "")

        // Get the actual resolution result
        val locations = KsonTooling.resolveRefAtLocation(KsonTooling.parse(schema), cursorCoordinates.line, cursorCoordinates.column)

        if (expectedRange == null) {
            // No expected range means we expect empty list
            assertTrue(locations.isEmpty(),
                $$"Expected empty list when $ref should not resolve")
        } else {
            // We expect locations to match the expected range
            assertEquals(1, locations.size, "Expected exactly one location")

            val location = locations.first()
            assertEquals(expectedRange.first.line, location.startLine, "Start line mismatch")
            assertEquals(expectedRange.first.column, location.startColumn, "Start column mismatch")
            assertEquals(expectedRange.second.line, location.endLine, "End line mismatch")
            assertEquals(expectedRange.second.column, location.endColumn, "End column mismatch")
        }
    }

    @Test
    fun testResolveRef_simpleDefinition() {
        assertRefResolution($$"""
            type: object
            properties:
              user:
                '$ref': '#/$defs/User<cursor>'
                .
              .
            '$defs':
              User:
                <target>type: object
                properties:
                  name:
                    type: string</target>
        """.trimIndent())
    }

    @Test
    fun testResolveRef_jsonPointer() {
        assertRefResolution($$"""
            type: object
            properties:
              data:
                '$ref': '#/properties/user/properties/name<cursor>'
                .
              user:
                type: object
                properties:
                  name:
                    <target>type: string
                    .</target>
        """.trimIndent())
    }

    @Test
    fun testResolveRef_nestedDefinitions() {
        assertRefResolution($$"""
            type: object
            properties:
              company:
                '$ref': '#/$defs/Company<cursor>'
                .
              .
            '$defs':
              Company:
                <target>type: object
                properties:
                  name:
                    type: string
                    .
                  employees:
                    type: array
                    items:
                      '$ref': '#/$defs/Person'
                      .
                    .
                  .
                .</target>
              Person:
                type: object
                properties:
                  name:
                    type: string
        """.trimIndent())
    }

    @Test
    fun testResolveRef_refToRef() {
        assertRefResolution($$"""
            type: object
            properties:
              data:
                '$ref': '#/$defs/Alias<cursor>'
                .
              .
            '$defs':
              Alias:
                <target>'$ref': '#/$defs/Target'
                .</target>
              Target:
                type: string
        """.trimIndent())
    }

    @Test
    fun testResolveRef_invalidRef() {
        // Ref points to non-existent definition
        assertRefResolution($$"""
            type: object
            properties:
              data:
                '$ref': '#/$defs/NonExistent<cursor>'
                .
              .
            '$defs':
              Other:
                type: string
        """.trimIndent())
    }

    @Test
    fun testResolveRef_externalRef() {
        // External refs (not starting with #) should not resolve
        assertRefResolution($$"""
            type: object
            properties:
              data:
                '$ref': './external.schema.kson#/$defs/User<cursor>'
        """.trimIndent())
    }

    @Test
    fun testResolveRef_cursorNotOnRef() {
        // Cursor on a property that is not a $ref
        assertRefResolution("""
            type: object
            properties:
              name:
                type: string<cursor>
        """.trimIndent())
    }

    @Test
    fun testResolveRef_cursorBetweenRefValueAndCloser() {
        // Cursor touching the value's close quote is on the value, though a `}` follows
        assertRefResolution($$"""
            {
              "properties": { "user": {"$ref": "#/$defs/User"<cursor>} },
              "$defs": {
                "User": <target>{
                  "type": "object"
                }</target>
              }
            }
        """.trimIndent())
    }

    @Test
    fun testResolveRef_cursorBeforeRefKeyCloseQuote() {
        // Cursor before the key's close quote is on the "$ref" key, not its value, so nothing resolves
        assertRefResolution($$"""
            type: object
            properties:
              user:
                '$ref<cursor>': '#/$defs/User'
                .
              .
            '$defs':
              User:
                type: object
                .
        """.trimIndent())
    }

    @Test
    fun testResolveRef_cursorWithinRefKey() {
        // Cursor inside the "$ref" key is on the key, not its value, so nothing resolves
        assertRefResolution($$"""
            type: object
            properties:
              user:
                '$r<cursor>ef': '#/$defs/User'
                .
              .
            '$defs':
              User:
                type: object
                .
        """.trimIndent())
    }

    @Test
    fun testResolveRef_cursorAtRefKeyOpenQuote() {
        // Cursor at the "$ref" key's open quote is on the key, not its value, so nothing resolves
        assertRefResolution($$"""
            type: object
            properties:
              user:
                <cursor>'$ref': '#/$defs/User'
                .
              .
            '$defs':
              User:
                type: object
                .
        """.trimIndent())
    }

    @Test
    fun testResolveRef_cursorBetweenRefKeyAndValue() {
        // Cursor at the colon or the space after it is on neither the key nor the value, so nothing resolves
        assertRefResolution($$"""
            type: object
            properties:
              user:
                '$ref'<cursor>: '#/$defs/User'
                .
              .
            '$defs':
              User:
                type: object
                .
        """.trimIndent())
        assertRefResolution($$"""
            type: object
            properties:
              user:
                '$ref':<cursor> '#/$defs/User'
                .
              .
            '$defs':
              User:
                type: object
                .
        """.trimIndent())
        // At the value's open quote the caret isn't on the value yet: the open quote's node is the object
        assertRefResolution($$"""
            type: object
            properties:
              user:
                '$ref': <cursor>'#/$defs/User'
                .
              .
            '$defs':
              User:
                type: object
                .
        """.trimIndent())
    }

    @Test
    fun testResolveRef_cursorAfterTheRefValue() {
        // touching the value's close quote is on the value; whitespace past it is on no token
        assertRefResolution("""
            {
              "properties": {
                "user": { "${'$'}ref": "#/${'$'}defs/User"<cursor> }
              },
              "${'$'}defs": {
                "User": <target>{
                  "type": "object"
                }</target>
              }
            }
        """.trimIndent())
        assertRefResolution("""
            {
              "properties": {
                "user": { "${'$'}ref": "#/${'$'}defs/User" <cursor> }
              },
              "${'$'}defs": {
                "User": {
                  "type": "object"
                }
              }
            }
        """.trimIndent())
    }

    @Test
    fun testResolveRef_definitions() {
        // Test with "definitions" (older JSON Schema draft) instead of "$defs"
        assertRefResolution($$"""
            type: object
            properties:
              item:
                '$ref': '#/definitions/Item<cursor>'
                .
              .
            definitions:
              Item:
                <target>type: object
                properties:
                  id:
                    type: number</target>
        """.trimIndent())
    }

    @Test
    fun testResolveRef_rootRef() {
        // Ref to root schema
        assertRefResolution($$"""
            <target>type: object
            properties:
              recursive:
                '$ref': '#<cursor>'
                .
              .
            .</target>
        """.trimIndent())
    }

    @Test
    fun testResolveRef_withSchemaId() {
        // Schema with $id should still resolve internal refs correctly
        assertRefResolution($$"""
            '$id': 'https://example.com/my-schema'
            type: object
            properties:
              data:
                '$ref': '#/$defs/Data<cursor>'
                .
              .
            '$defs':
              Data:
                <target>type: string
                .</target>
        """.trimIndent())
    }

    @Test
    fun testResolveRef_relativeToSchemaId() {
        // `other.json` resolves against the root's $id to the $id of `Other`
        assertRefResolution($$"""
            '$id': 'https://example.com/root.json'
            properties:
              data:
                '$ref': 'other.json<cursor>'
                .
              .
            definitions:
              Other:
                <target>'$id': 'other.json'
                type: string</target>
        """.trimIndent())
    }

    @Test
    fun testResolveRef_withNonUriSchemaId() {
        // Schema with a non-URI $id (e.g. a filename) should still resolve refs
        assertRefResolution($$"""
            '$id': 'pubmed.schema.kson'
            type: object
            properties:
              query:
                '$ref': '#/$defs/Data<cursor>'
                .
              .
            '$defs':
              Data:
                <target>type: string
                .</target>
        """.trimIndent())
    }

    @Test
    fun testResolveRef_underARelativeRootId() {
        // the ref and `other`'s `$id` both resolve against the root's `$id`, to sub/other.json
        assertRefResolution($$"""
            '$id': 'sub/root.json'
            properties:
              x:
                '$ref': 'other.json<cursor>'
                .
              .
            definitions:
              other:
                <target>'$id': 'other.json'
                type: string
                .</target>
        """.trimIndent())
    }

    @Test
    fun testResolveRef_rootRefBesideARelativeRootId() {
        assertRefResolution($$"""
            '$id': 'sub/root.json'
            '$ref': '#/definitions/target<cursor>'
            definitions:
              target:
                <target>type: string
                .</target>
        """.trimIndent())
    }

    @Test
    fun testResolveRef_underANestedId() {
        // `p`'s ref resolves against `a`'s `$id`, to nested/b.json, rather than against the root's, to b.json
        assertRefResolution($$"""
            '$id': 'http://example.com/root.json'
            properties:
              a:
                '$id': 'http://example.com/nested/a.json'
                properties:
                  p:
                    '$ref': 'b.json<cursor>'
                    .
                  .
                definitions:
                  b:
                    <target>'$id': 'b.json'
                    type: string
                    .</target>
                  .
                .
              .
            definitions:
              b:
                '$id': 'b.json'
                type: number
        """.trimIndent())
    }

    @Test
    fun testResolveRef_withinASchemaWithTheMetaSchemaId() {
        // the schema's own `$id` outranks the built-in Draft 7 meta-schema's
        assertRefResolution($$"""
            '$id': 'http://json-schema.org/draft-07/schema#'
            properties:
              count:
                '$ref': '#/definitions/nonNegativeInteger<cursor>'
                .
              .
            definitions:
              nonNegativeInteger:
                <target>type: integer
                minimum: 0
                .</target>
        """.trimIndent())
    }

    @Test
    fun testResolveRef_afterListElementInError() {
        // The element in error keeps its index in the cursor's pointer, so the cursor's ref resolves
        // to `y`, not to the `z` that dropping the broken element would shift into its place
        assertRefResolution($$"""
            anyOf: [
              { '$ref': '#/$defs/x' },
              ,
              { '$ref': '#/$defs/y<cursor>' },
              { '$ref': '#/$defs/z' }
            ]
            '$defs': {
              x: { type: string },
              y: <target>{
                type: number
              }</target>,
              z: { type: boolean }
            }
        """.trimIndent())
    }
}
