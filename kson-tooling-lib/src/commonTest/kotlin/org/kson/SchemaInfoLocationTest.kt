package org.kson

import org.kson.tooling.KsonTooling
import kotlin.test.*

/**
 * Tests for [org.kson.tooling.KsonTooling] hover information functionality
 */
class SchemaInfoLocationTest {

    /**
     * Helper to get completions at the <caret> position in the document
     */
    private fun getInfoAtCaret(schema: String, documentWithCaret: String): String? {
        val caretMarker = "<caret>"
        val caretIndex = documentWithCaret.indexOf(caretMarker)
        require(caretIndex >= 0) { "Document must contain $caretMarker marker" }

        // Calculate line and column
        val beforeCaret = documentWithCaret.take(caretIndex)
        val line = beforeCaret.count { it == '\n' }
        val column = caretIndex - (beforeCaret.lastIndexOf('\n') + 1)

        // Remove caret marker from document
        val document = documentWithCaret.replace(caretMarker, "")

        return KsonTooling.getSchemaInfoAtLocation(KsonTooling.parse(document), KsonTooling.parse(schema), line, column)
    }

    @Test
    fun testGetSchemaInfoAtLocation_simpleStringProperty() {
        val schema = """
            {
              "type": "object",
              "properties": {
                "name": {
                  "type": "string",
                  "description": "The person's name"
                },
                "age": {
                  "type": "number",
                  "description": "The person's age"
                }
              }
            }
        """.trimIndent()

        val hoverInfo = getInfoAtCaret(schema, """
            name: <caret>John
            age: 30
        """.trimIndent())

        assertNotNull(hoverInfo)
        assertTrue(hoverInfo.contains("The person's name"))
        assertTrue(hoverInfo.contains("*Type:* `string`"))
    }

    @Test
    fun testGetSchemaInfoAtLocation_numberProperty() {
        val schema = """
            {
              "type": "object",
              "properties": {
                "name": {
                  "type": "string"
                },
                "age": {
                  "type": "number",
                  "description": "The person's age",
                  "minimum": 0,
                  "maximum": 120
                }
              }
            }
        """.trimIndent()

        val hoverInfo = getInfoAtCaret(schema, """
            name: John
            age: <caret>30
        """.trimIndent())

        assertNotNull(hoverInfo)
        assertTrue(hoverInfo.contains("The person's age"))
        assertTrue(hoverInfo.contains("*Type:* `number`"))
        assertTrue(hoverInfo.contains("*Minimum:* 0"))
        assertTrue(hoverInfo.contains("*Maximum:* 120"))
    }

    @Test
    fun testGetSchemaInfoAtLocation_withTitle() {
        val schema = """
            {
              "type": "object",
              "properties": {
                "username": {
                  "type": "string",
                  "title": "Username",
                  "description": "The user's unique identifier"
                }
              }
            }
        """.trimIndent()

        val hoverInfo = getInfoAtCaret(schema, """
            username: <caret>johndoe
        """.trimIndent())

        assertNotNull(hoverInfo)
        assertTrue(hoverInfo.contains("**Username**"))
        assertTrue(hoverInfo.contains("The user's unique identifier"))
    }

    @Test
    fun testGetSchemaInfoAtLocation_withEnum() {
        val schema = """
            {
              "type": "object",
              "properties": {
                "status": {
                  "type": "string",
                  "enum": ["active", "inactive", "pending"]
                }
              }
            }
        """.trimIndent()

        val hoverInfo = getInfoAtCaret(schema, """
            status: <caret>active
        """.trimIndent())

        assertNotNull(hoverInfo)
        assertTrue(hoverInfo.contains("*Allowed values:*"))
        assertTrue(hoverInfo.contains("`active`"))
        assertTrue(hoverInfo.contains("`inactive`"))
        assertTrue(hoverInfo.contains("`pending`"))
    }

    @Test
    fun testGetSchemaInfoAtLocation_withPattern() {
        val schema = """
            {
              "type": "object",
              "properties": {
                "email": {
                  "type": "string",
                  "pattern": "^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}$"
                }
              }
            }
        """.trimIndent()

        val hoverInfo = getInfoAtCaret(schema, """
            email: '<caret>user@example.com'
        """.trimIndent())

        assertNotNull(hoverInfo, "Expected hover info but got null")
        assertTrue(hoverInfo.contains("*Pattern:*"))
    }

    @Test
    fun testGetSchemaInfoAtLocation_nestedObject() {
        val schema = """
            {
              "type": "object",
              "properties": {
                "person": {
                  "type": "object",
                  "properties": {
                    "name": {
                      "type": "string",
                      "description": "Person's name"
                    },
                    "age": {
                      "type": "number",
                      "description": "Person's age"
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val hoverInfo = getInfoAtCaret(schema, """
            person:
              name: <caret>Alice
              age: 25
        """.trimIndent())

        assertNotNull(hoverInfo)
        assertTrue(hoverInfo.contains("Person's name"))
        assertTrue(hoverInfo.contains("*Type:* `string`"))
    }

    @Test
    fun testGetSchemaInfoAtLocation_arrayItems() {
        val schema = """
            {
              "type": "object",
              "properties": {
                "tags": {
                  "type": "array",
                  "items": {
                    "type": "string",
                    "description": "A tag value",
                    "minLength": 2,
                    "maxLength": 50
                  }
                }
              }
            }
        """.trimIndent()

        val hoverInfo = getInfoAtCaret(schema, """
            tags:
              - <caret>kotlin
              - multiplatform
              - json
        """.trimIndent())

        assertNotNull(hoverInfo)
        assertTrue(hoverInfo.contains("A tag value"))
        assertTrue(hoverInfo.contains("*Type:* `string`"))
        assertTrue(hoverInfo.contains("*Min length:* 2"))
        assertTrue(hoverInfo.contains("*Max length:* 50"))
    }

    @Test
    fun testGetSchemaInfoAtLocation_withDefault() {
        val schema = """
            {
              "type": "object",
              "properties": {
                "timeout": {
                  "type": "number",
                  "description": "Request timeout in milliseconds",
                  "default": 3000
                }
              }
            }
        """.trimIndent()

        val hoverInfo = getInfoAtCaret(schema, """
            timeout: <caret>5000
        """.trimIndent())

        assertNotNull(hoverInfo)
        assertTrue(hoverInfo.contains("Request timeout in milliseconds"))
        assertTrue(hoverInfo.contains("*Default:* `3000`"))
    }

    @Test
    fun testGetSchemaInfoAtLocation_stringLengthConstraints() {
        val schema = """
            {
              "type": "object",
              "properties": {
                "password": {
                  "type": "string",
                  "minLength": 8,
                  "maxLength": 32
                }
              }
            }
        """.trimIndent()

        val hoverInfo = getInfoAtCaret(schema, """
            password: <caret>secret123
        """.trimIndent())

        assertNotNull(hoverInfo)
        assertTrue(hoverInfo.contains("*Min length:* 8"))
        assertTrue(hoverInfo.contains("*Max length:* 32"))
    }

    @Test
    fun testGetSchemaInfoAtLocation_arrayConstraints() {
        val schema = """
            {
              "type": "object",
              "properties": {
                "items": {
                  "type": "array",
                  "minItems": 1,
                  "maxItems": 10,
                  "items": {
                    "type": "string"
                  }
                }
              }
            }
        """.trimIndent()

        val hoverInfo = getInfoAtCaret(schema, """
            items:
              - <caret>first
              - second
        """.trimIndent())

        assertNotNull(hoverInfo)
        assertTrue(hoverInfo.contains("*Type:* `string`"))
    }

    @Test
    fun testGetSchemaInfoAtLocation_noSchemaForProperty() {
        val schema = """
            {
              "type": "object",
              "properties": {}
            }
        """.trimIndent()

        val hoverInfo = getInfoAtCaret(schema, """
            undefinedProp: <caret>value
        """.trimIndent())

        // Should return empty string when no schema matches
        assertEquals("", hoverInfo)
    }

    @Test
    fun testGetSchemaInfoAtLocation_additionalProperties() {
        val schema = """
            {
              "type": "object",
              "additionalProperties": {
                "type": "string",
                "description": "Any additional string field"
              }
            }
        """.trimIndent()

        val hoverInfo = getInfoAtCaret(schema, """
            customField: <caret>customValue
        """.trimIndent())

        assertNotNull(hoverInfo)
        assertTrue(hoverInfo.contains("Any additional string field"))
        assertTrue(hoverInfo.contains("*Type:* `string`"))
    }

    @Test
    fun testGetSchemaInfoAtLocation_unionType() {
        val schema = """
            {
              "type": "object",
              "properties": {
                "value": {
                  "type": ["string", "number"],
                  "description": "Can be either string or number"
                }
              }
            }
        """.trimIndent()

        val hoverInfo = getInfoAtCaret(schema, """
            value: <caret>123
        """.trimIndent())

        assertNotNull(hoverInfo)
        assertTrue(hoverInfo.contains("Can be either string or number"))
        assertTrue(hoverInfo.contains("*Type:* `string | number`"))
    }

    @Test
    fun testGetSchemaInfoAtLocation_deeplyNestedArray() {
        val schema = """
            {
              "type": "object",
              "properties": {
                "matrix": {
                  "type": "array",
                  "items": {
                    "type": "array",
                    "items": {
                      "type": "number",
                      "description": "Matrix cell value"
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val hoverInfo = getInfoAtCaret(schema, """
            matrix:
              -
                - <caret>1
                - 2
              -
                - 3
                - 4
        """.trimIndent())

        assertNotNull(hoverInfo)
        assertTrue(hoverInfo.contains("Matrix cell value"))
        assertTrue(hoverInfo.contains("*Type:* `number`"))
    }

    @Test
    fun testGetSchemaInfoAtLocation_invalidDocument() {
        val schema = """
            {
              "type": "object"
            }
        """.trimIndent()

        // Error-tolerant parsing + AST-based navigation means we can still
        // navigate broken documents. The cursor is inside the root object,
        // so schema info for the object type is returned.
        val hoverInfo = getInfoAtCaret(schema, """
            {inva<caret>lid kson
        """.trimIndent())

        assertNotNull(hoverInfo)
        assertTrue(hoverInfo.contains("object"))
    }

    @Test
    fun testGetSchemaInfoAtLocation_patternProperties() {
        val schema = """
            {
              "type": "object",
              "patternProperties": {
                "^field_": {
                  "type": "string",
                  "description": "A field matching the pattern"
                }
              }
            }
        """.trimIndent()

        val hoverInfo = getInfoAtCaret(schema, """
            field_1: <caret>value1
            field_2: value2
        """.trimIndent())

        assertNotNull(hoverInfo)
        assertTrue(hoverInfo.contains("A field matching the pattern"))
        assertTrue(hoverInfo.contains("*Type:* `string`"))
    }

    @Test
    fun testGetSchemaInfoAtLocation_refDefinition() {
        // Simplified test for $ref resolution
        val schema = """
            {
              "type": "object",
              "properties": {
                "items": {
                  "type": "array",
                  "items": {
                    "${'$'}ref": "#/${'$'}defs/Item"
                  }
                }
              },
              "${'$'}defs": {
                "Item": {
                  "type": "object",
                  "properties": {
                    "name": {
                      "type": "string",
                      "description": "Item name from ref"
                    }
                  }
                }
              }
            }
        """.trimIndent()

        // This should resolve the $ref to #/$defs/Item and show the name field schema
        val hoverInfo = getInfoAtCaret(schema, """
            items:
              - name: <caret>foo
        """.trimIndent())

        assertNotNull(hoverInfo, "Expected hover info for name field. Got null")
        assertTrue(hoverInfo.contains("Item name from ref"), "Expected description from resolved ref. Got: $hoverInfo")
        assertTrue(hoverInfo.contains("*Type:* `string`"), "Expected type from resolved ref. Got: $hoverInfo")
    }

    @Test
    fun testGetSchemaInfoAtLocation_belowARefThatNeverResolves() {
        // The keywords beside a `$ref` that loops are still read, so `x` shows its own description, not the
        // looping schema's
        val schema = $$"""
            {
              "type": "object",
              "properties": { "p": { "$ref": "#/$defs/loop" } },
              "$defs": {
                "loop": {
                  "$ref": "#/$defs/loop",
                  "description": "The looping schema",
                  "properties": { "x": { "description": "The x property" } }
                }
              }
            }
        """.trimIndent()

        assertEquals("The x property\n\n", getInfoAtCaret(schema, "p:\n  <caret>x: 1"))
    }

    @Test
    fun testGetSchemaInfoAtLocation_anyOf_combinedInfo() {
        // When multiple anyOf branches are valid, their info should be combined
        val schema = """
            {
              "type": "object",
              "properties": {
                "value": {
                  "anyOf": [
                    {
                      "type": "string",
                      "description": "String value representation",
                      "minLength": 1
                    },
                    {
                      "type": "string",
                      "description": "String value with pattern",
                      "pattern": "^[A-Z]+"
                    }
                  ],
                  "description": "Object description",
                }
              }
            }
        """.trimIndent()

        // Both anyOf branches accept strings, so both should be valid
        val hoverInfo = getInfoAtCaret(schema, """
            value: <caret>TEST
        """.trimIndent())

        assertNotNull(hoverInfo, "Expected hover info for value field")

        assertTrue(hoverInfo.contains("Object description"), "Expected object description. Got: $hoverInfo")

        // Should contain info from both branches, separated
        assertTrue(hoverInfo.contains("String value representation"), "Expected first branch description. Got: $hoverInfo")
        assertTrue(hoverInfo.contains("String value with pattern"), "Expected second branch description. Got: $hoverInfo")

        // Should have separator between the two
        assertTrue(hoverInfo.contains("---"), "Expected separator between branches. Got: $hoverInfo")
    }

    @Test
    fun testGetSchemaInfoAtLocation_ifThenShowsMatchingBranch() {
        // Hover should show the specific $ref from the matching if/then branch
        val schema = """
            {
                "${'$'}defs": {
                    "ConfigA": { "type": "object", "title": "Config A", "description": "Settings for A" },
                    "ConfigB": { "type": "object", "title": "Config B", "description": "Settings for B" }
                },
                "type": "object",
                "properties": { "kind": { "type": "string" } },
                "allOf": [
                    { "if": { "properties": { "kind": { "const": "a" } } }, "then": { "properties": { "config": { "${'$'}ref": "#/${'$'}defs/ConfigA" } } } },
                    { "if": { "properties": { "kind": { "const": "b" } } }, "then": { "properties": { "config": { "${'$'}ref": "#/${'$'}defs/ConfigB" } } } }
                ]
            }
        """

        val hoverInfo = getInfoAtCaret(schema, """
            { "kind": "a", "<caret>config": {} }
        """.trimIndent())

        assertNotNull(hoverInfo)
        assertTrue(hoverInfo.contains("Config A"), "Should show matching branch title, got: $hoverInfo")
        assertFalse(hoverInfo.contains("Config B"), "Should NOT show non-matching branch, got: $hoverInfo")
    }

    @Test
    fun testGetSchemaInfoAtLocation_ifThenShowsMatchingBranchInBrokenDocument() {
        val schema = """
            {
                "${'$'}defs": {
                    "ConfigA": { "type": "object", "title": "Config A", "description": "Settings for A" },
                    "ConfigB": { "type": "object", "title": "Config B", "description": "Settings for B" }
                },
                "type": "object",
                "properties": { "kind": { "type": "string" } },
                "allOf": [
                    { "if": { "properties": { "kind": { "const": "a" } } }, "then": { "properties": { "config": { "${'$'}ref": "#/${'$'}defs/ConfigA" } } } },
                    { "if": { "properties": { "kind": { "const": "b" } } }, "then": { "properties": { "config": { "${'$'}ref": "#/${'$'}defs/ConfigB" } } } }
                ]
            }
        """

        // The document has a parse error (missing value after "other":)
        // so ksonValue is null, but narrowing converts the AST error-tolerantly
        // and recovers "kind": "a" for if/then evaluation.
        val hoverInfo = getInfoAtCaret(schema, """
            { "kind": "a", "other": , "<caret>config": {} }
        """.trimIndent())
        assertNotNull(hoverInfo, "Hover should work in broken documents via partial AST")
        assertTrue(hoverInfo.contains("Config A"), "Should show matching branch, got: $hoverInfo")
        assertFalse(hoverInfo.contains("Config B"), "Should NOT show non-matching branch, got: $hoverInfo")
    }

    @Test
    fun testGetSchemaInfoAtLocation_itemAfterListElementInErrorNarrowsByItself() {
        val schema = """
            {
                "type": "object",
                "properties": {
                    "items": {
                        "type": "array",
                        "items": {
                            "anyOf": [
                                { "type": "object", "properties": { "kind": { "const": "a" }, "alpha": { "type": "string", "description": "Alpha setting" } } },
                                { "type": "object", "properties": { "kind": { "const": "b" }, "beta": { "type": "string", "description": "Beta setting" } } }
                            ]
                        }
                    }
                }
            }
        """

        // The element in error keeps its index in the caret's pointer, so the caret's item narrows by
        // its own `kind: b`, not by the `kind: c` item that dropping the broken element would shift there
        val hoverInfo = getInfoAtCaret(schema, """
            {
              "items": [
                { "kind": "a" },
                ,
                { "kind": "b", "<caret>beta": "x" },
                { "kind": "c" }
              ]
            }
        """.trimIndent())

        assertNotNull(hoverInfo)
        assertTrue(hoverInfo.contains("Beta setting"), "Should show beta's description, got: $hoverInfo")
    }

    /** `N`'s `allOf` leads back to `N` through its directory-style `$id`. */
    @Test
    fun testGetSchemaInfoAtLocation_refCycleThroughADirectoryId() {
        val schema = $$"""
            '$id': 'http://x/root/'
            allOf:
              - '$ref': 'sub/'
                .
            properties:
              note:
                description: N
                .
              .
            definitions:
              N:
                '$id': 'sub/'
                allOf:
                  - '$ref': 'http://x/root/sub/'
        """.trimIndent()

        assertEquals("N", getInfoAtCaret(schema, "<caret>note: 1")?.trim())
    }

    /** A description for each property, so an answer shows which property the caret resolved to */
    private val describedPropertiesSchema = """
        {
          "properties": {
            "a": { "description": "The a property" },
            "b": { "description": "The b property" },
            "o": { "description": "The o property" }
          }
        }
    """.trimIndent()

    @Test
    fun testGetSchemaInfoAtLocation_nothingOffAToken() {
        // Hover describes the token at the caret, and whitespace, a comment, a comma or a closer's end holds none
        for ((placement, documentWithCaret) in listOf(
            "on the blank line after a comma" to "{\n  \"a\": \"x\",\n  <caret>\n  \"b\": \"y\"\n}",
            "right after a comma" to "{ \"a\": \"x\",<caret> \"b\": \"y\" }",
            "at a comma spaced from its value" to "{ \"a\": \"x\" <caret>, \"b\": \"y\" }",
            "in whitespace between tokens" to "{ \"a\": \"x\",   <caret>   \"b\": \"y\" }",
            "inside a comment" to "{ \"a\": \"x\", # a <caret>note\n  \"b\": \"y\" }",
            "right after a closer" to "{ \"o\": {}<caret>, \"b\": \"y\" }"
        )) {
            assertNull(getInfoAtCaret(describedPropertiesSchema, documentWithCaret), placement)
        }
    }

    @Test
    fun testGetSchemaInfoAtLocation_onAToken() {
        for ((placement, documentWithCaret) in listOf(
            "on a key" to "{ \"<caret>a\": \"x\", \"b\": \"y\" }",
            "on a scalar" to "{ \"a\": \"<caret>x\", \"b\": \"y\" }",
            "touching a quoted scalar's end" to "{ \"a\": \"x\"<caret>, \"b\": \"y\" }",
            "touching an unquoted scalar's end" to "{ a: xyz<caret>, b: y }"
        )) {
            assertEquals("The a property\n\n", getInfoAtCaret(describedPropertiesSchema, documentWithCaret), placement)
        }
    }

    private val punctuationSchema = """
    {
      "description": "The document",
      "properties": {
        "": { "description": "The empty key" },
        "name": { "description": "The name" },
        "tags": { "description": "The tags", "items": { "description": "A tag" } },
        "obj": { "description": "The obj object", "properties": { "b": { "description": "The b property" } } }
      }
    }
    """.trimIndent()

    @Test
    fun testGetSchemaInfoAtLocation_atPunctuation() {
        for ((placement, documentWithCaret, expected) in listOf(
            Triple("touching a colon", "name<caret>: x", "The name"),
            Triple("right after a colon", "name:<caret> x", "The name"),
            Triple("before a key's open quote", "<caret>\"name\": x", "The name"),
            Triple("before a key's close quote", "\"name<caret>\": x", "The name"),
            Triple("after a stray empty string", "{ \"\"<caret> }", "The empty key"),
            Triple("inside an empty key", "\"<caret>\": x", "The empty key"),
            Triple("on an opening bracket", "tags: <caret>[red]", "The tags"),
            Triple("just inside an opening bracket", "tags: [<caret> red]", "The tags"),
            Triple("just inside an opening brace", "obj: {<caret> b: x}", "The obj object"),
            Triple("on the root's opening brace", "<caret>{name: x}", "The document"),
            Triple("on a list dash", "tags:\n  <caret>- red", "The tags"),
            Triple("right after a list dash", "tags:\n  -<caret> red", "The tags"),
            Triple("on a closer touching an item", "tags: [red<caret>]", "A tag"),
            Triple("on a closer touching a quoted item", "tags: ['red'<caret>]", "A tag"),
            Triple("on a brace touching a quoted value", "{name: 'x'<caret>}", "The name"),
            Triple("between two closers", "{obj: {b: x}<caret>}", null),
            Triple("on a closer after whitespace", "tags: [red <caret>]", "The tags"),
            Triple("on a closer after a comma", "tags: [red, <caret>]", "The tags"),
            Triple("on a brace after whitespace", "obj: {b: x <caret>}", "The obj object"),
            Triple("on an angle closer touching an item", "tags: <- red - blue<caret>>", "A tag"),
            Triple("on an end-dot touching a value", "obj:\n  b: x<caret>.\nname: y", "The b property"),
            Triple("right after an end-dot", "obj:\n  b: x.<caret>\nname: y", null),
            Triple("on an end-dash touching an item", "tags:\n  - red\n  - blue<caret>=\nname: y", "A tag"),
            Triple("right after an end-dash", "tags:\n  - red\n  - blue=<caret>\nname: y", null),
            Triple("on an embed's opening delimiter", "name: <caret>%sql\nselect 1\n%%", "The name")
        )) {
            assertEquals(expected?.let { "$it\n\n" }, getInfoAtCaret(punctuationSchema, documentWithCaret), placement)
        }
    }
}
