package org.kson

import org.kson.value.EmbedBlock
import org.kson.value.toKsonValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

class KsonCoreTestEmbedBlock : KsonCoreTest {
    /**
     * Assert that an embed object with the given [ksonTag] formats as an embed block opening with
     * [expectedTagLine], and that this embed block parses back to the value of the original embed object
     */
    private fun assertEmbedTagRoundTrips(ksonTag: String, expectedTagLine: String) {
        val embedObjectSource = "embedTag: $ksonTag\nembedContent: content"
        val embedBlockSource = assertNotNull(
            KsonCore.parseToKson(embedObjectSource).kson,
            "$embedObjectSource should format as KSON"
        )

        assertEquals("$expectedTagLine\ncontent\n%%", embedBlockSource)
        assertEquals(parseEmbedTag(embedObjectSource), parseEmbedTag(embedBlockSource))
    }

    private fun parseEmbedTag(source: String): String {
        val embedBlock = KsonCore.parseToAst(source).ast.toKsonValue()
        assertIs<EmbedBlock>(embedBlock)
        return embedBlock.embedTag.value
    }

    @Test
    fun testEmbedBlockSource() {
        assertParsesTo(
            """
                %
                    this is a raw embed
                %%
            """,
            """
                %
                    this is a raw embed
                %%
            """.trimIndent(),
            """
               |2
                     this is a raw embed
            """.trimIndent(),
            """
                "    this is a raw embed"
            """.trimIndent()
        )

        assertParsesTo(
            """
                %sql
                    select * from something
                %%
            """,
            """
                %sql
                    select * from something
                %%
            """.trimIndent(),
            """
                |2
                      select * from something
            """.trimIndent(),
            """
                "    select * from something"
            """.trimIndent()
        )


        assertParsesTo(
            """
                %sql: database
                    select * from something
                %%
            """,
            """
                %sql: database
                    select * from something
                %%
            """.trimIndent(),
            """
                |2
                      select * from something
            """.trimIndent(),
            """
                "    select * from something"
            """.trimIndent()
        )

        assertParsesTo(
            """
                %sql: ::::::::::::database::::::
                    select * from something
                %%
            """,
            """
                %sql: ::::::::::::database::::::
                    select * from something
                %%
            """.trimIndent(),
            """
                |2
                      select * from something
            """.trimIndent(),
            """
                "    select * from something"
            """.trimIndent()
        )
    }

    @Test
    fun testEmbedBlockWithAlternativeDelimiter() {
        assertParsesTo(
            """
                $
                    this is a raw embed with alternative delimiter
                $$
            """.trimIndent(),
            // note that we prefer the primary %% delimiter in our transpiler output
            """
                %
                    this is a raw embed with alternative delimiter
                %%
            """.trimIndent(),
            """
                |2
                      this is a raw embed with alternative delimiter
            """.trimIndent(),
            """
                "    this is a raw embed with alternative delimiter"
            """.trimIndent()
        )

        assertParsesTo(
            """
                $${"sql"}
                    select * from something
                $$
            """.trimIndent(),
            """
                %sql
                    select * from something
                %%
            """.trimIndent(),
            """
                |2
                      select * from something
            """.trimIndent(),
            """
                "    select * from something"
            """.trimIndent()
        )
    }

    @Test
    fun testEmbedBlockWithEscapes() {
        assertParsesTo(
            """
            %
            this is an escaped delim %\%
            whereas in this case, this is not $\$
            %%
            """.trimIndent(),
            """
            %
            this is an escaped delim %\%
            whereas in this case, this is not $\$
            %%
            """.trimIndent(),
            """
            |
              this is an escaped delim %%
              whereas in this case, this is not $\$
            """.trimIndent(),
            """
            "this is an escaped delim %%\nwhereas in this case, this is not $\\$"
            """.trimIndent()
        )

        assertParsesTo(
            """
            %
            more %\% %\% %\% than $$ should yield a $$-delimited block
            %%
            """.trimIndent(),
            """
            $
            more %% %% %% than $\$ should yield a $\$-delimited block
            $$
            """.trimIndent(),
            """
            |
              more %% %% %% than $$ should yield a $$-delimited block
            """.trimIndent(),
            """
            "more %% %% %% than $$ should yield a $$-delimited block"
            """.trimIndent()
        )
    }

    @Test
    fun testEmbedBlockWithRunsOfDelimiters() {
        assertParsesTo(
            """
            %
            a %\%\% b
            %%
            """.trimIndent(),
            """
            $
            a %%% b
            $$
            """.trimIndent(),
            """
            |
              a %%% b
            """.trimIndent(),
            """
            "a %%% b"
            """.trimIndent()
        )

        assertParsesTo(
            """
            $
            a $\$\$\$ b
            $$
            """.trimIndent(),
            """
            %
            a $$$$ b
            %%
            """.trimIndent(),
            """
            |
              a $$$$ b
            """.trimIndent(),
            """
            "a $$$$ b"
            """.trimIndent()
        )
    }

    @Test
    fun testEmbedBlockWithAlternativeDelimiterAndEscapes() {
        assertParsesTo(
            """
            $
            these double $\$ dollars are %%%% embedded but escaped
            $$
            """.trimIndent(),
            """
            $
            these double $\$ dollars are %%%% embedded but escaped
            $$
            """.trimIndent(),
            """
            |
              these double $$ dollars are %%%% embedded but escaped
            """.trimIndent(),
            """
            "these double $$ dollars are %%%% embedded but escaped"
            """.trimIndent()
        )
    }

    @Test
    fun testEmbedBlockEndingInSlash() {
        assertParsesTo(
            """
                %
                %\%%
            """.trimIndent(),
            """
                %
                %\
                %%
            """.trimIndent(),
            """
                |
                  %\
            """.trimIndent(),
            """
                "%\\"
            """.trimIndent()
        )
    }

    @Test
    fun testEmbedBlockTagsRetainment() {
        val compileSettings = KsonCoreTest.CompileSettings(
            yamlSettings = CompileTarget.Yaml(retainEmbedTags = true),
            jsonSettings = Json(retainEmbedTags = true)
        )
        assertParsesTo(
            """
                %
                content%%
            """.trimIndent(),
            """
                %
                content
                %%
            """.trimIndent(),
            """
                embedTag: ""
                embedContent: |
                  content
            """.trimIndent(),
            """
                {
                  "embedTag": "",
                  "embedContent": "content"
                }
            """.trimIndent(), compileSettings = compileSettings
        )

        assertParsesTo(
            """
                %sql
                content%%
            """.trimIndent(),
            """
                %sql
                content
                %%
            """.trimIndent(),
            """
                embedTag: "sql"
                embedContent: |
                  content
            """.trimIndent(),
            """
                {
                  "embedTag": "sql",
                  "embedContent": "content"
                }
            """.trimIndent(), compileSettings = compileSettings
        )

        assertParsesTo(
            """
                %:meta
                content%%
            """.trimIndent(),
            """
                %:meta
                content
                %%
            """.trimIndent(),
            """
                embedTag: ":meta"
                embedContent: |
                  content
            """.trimIndent(),
            """
                {
                  "embedTag": ":meta",
                  "embedContent": "content"
                }
            """.trimIndent(), compileSettings = compileSettings
        )

        assertParsesTo(
            """
                %sql: "server=10.0.1.174;uid=root;database=company"
                content%%
            """.trimIndent(),
            """
                %sql: "server=10.0.1.174;uid=root;database=company"
                content
                %%
            """.trimIndent(),
            """
                embedTag: "sql: \"server=10.0.1.174;uid=root;database=company\""
                embedContent: |
                  content
            """.trimIndent(),
            """
                {
                  "embedTag": "sql: \"server=10.0.1.174;uid=root;database=company\"",
                  "embedContent": "content"
                }
            """.trimIndent(), compileSettings = compileSettings
        )
    }

    @Test
    fun testEmbedBlockFromObject() {
        val compileSettings = KsonCoreTest.CompileSettings(
            yamlSettings = CompileTarget.Yaml(retainEmbedTags = true),
            jsonSettings = Json(retainEmbedTags = true)
        )

        assertParsesTo(
            """
               embedBlock:
                 "embedTag": ""
                 "embedContent": "content\n"
            """.trimIndent(),
            """
                embedBlock: %
                  content
                  
                  %%
            """.trimIndent(),
            """
                embedBlock:
                  embedTag: ""
                  embedContent: |
                    content
                    
            """.trimIndent(),
            """
                {
                  "embedBlock": {
                    "embedTag": "",
                    "embedContent": "content\n"
                  }
                }
            """.trimIndent(), compileSettings = compileSettings
        )

        assertParsesTo(
            """
               embedBlock:
                 "embedContent": "content\n"
                 "unrelatedKey": "is not an embed block"
            """.trimIndent(),
            """
                embedBlock:
                  embedContent: 'content\n'
                  unrelatedKey: 'is not an embed block'
            """.trimIndent(),
            """
                embedBlock:
                  embedContent: "content\n"
                  unrelatedKey: "is not an embed block"
            """.trimIndent(),
            """
                {
                  "embedBlock": {
                    "embedContent": "content\n",
                    "unrelatedKey": "is not an embed block"
                  }
                }
            """.trimIndent(), compileSettings = compileSettings
        )
    }

    /**
     * Embed object keys are matched on their value, so any spelling of `embedTag` and `embedContent` decodes as an
     * embed block, just as it would from the equivalent JSON
     */
    @Test
    fun testEmbedBlockFromObjectWithEscapedKeys() {
        val compileSettings = KsonCoreTest.CompileSettings(
            yamlSettings = CompileTarget.Yaml(retainEmbedTags = true),
            jsonSettings = Json(retainEmbedTags = true)
        )

        assertParsesTo(
            """
               embedBlock:
                 "embed\u0054ag": sql
                 'embed\u0043ontent': content
            """.trimIndent(),
            """
                embedBlock: %sql
                  content
                  %%
            """.trimIndent(),
            """
                embedBlock:
                  embedTag: "sql"
                  embedContent: |
                    content
            """.trimIndent(),
            """
                {
                  "embedBlock": {
                    "embedTag": "sql",
                    "embedContent": "content"
                  }
                }
            """.trimIndent(), compileSettings = compileSettings
        )
    }

    /**
     * Embed blocks must have both `embedContent` and `embedTag` properties, not just `embedContent`
     */
    @Test
    fun testEmbedContentWithoutTagNotDecodedAsEmbedBlock() {
        val compileSettings = KsonCoreTest.CompileSettings(
            yamlSettings = CompileTarget.Yaml(retainEmbedTags = true),
            jsonSettings = Json(retainEmbedTags = true)
        )

        assertParsesTo(
            """
               embedBlock:
                 "embedContent": "content\n"
            """.trimIndent(),
            """
                embedBlock:
                  embedContent: 'content\n'
            """.trimIndent(),
            """
                embedBlock:
                  embedContent: "content\n"
            """.trimIndent(),
            """
                {
                  "embedBlock": {
                    "embedContent": "content\n"
                  }
                }
            """.trimIndent(), compileSettings = compileSettings
        )
    }

    @Test
    fun testEmbedBlockFromObjectWithoutStrings(){
        val compileSettings = KsonCoreTest.CompileSettings(
            yamlSettings = CompileTarget.Yaml(retainEmbedTags = true),
            jsonSettings = Json(retainEmbedTags = true)
        )

        assertParsesTo(
            """
               embedBlock:
                 "embedContent": {not: content}
                 "unrelatedKey": "is not an embed block"
            """.trimIndent(),
            """
                embedBlock:
                  embedContent:
                    not: content
                    .
                  unrelatedKey: 'is not an embed block'
            """.trimIndent(),
            """
                embedBlock:
                  embedContent:
                    not: content
                  unrelatedKey: "is not an embed block"
            """.trimIndent(),
            """
                {
                  "embedBlock": {
                    "embedContent": {
                      "not": "content"
                    },
                    "unrelatedKey": "is not an embed block"
                  }
                }
            """.trimIndent(), compileSettings = compileSettings
        )
    }

    @Test
    fun testEmbedContentWithUnrelatedKeyNotDecodedAsEmbedBlock() {
        val compileSettings = KsonCoreTest.CompileSettings(
            yamlSettings = CompileTarget.Yaml(retainEmbedTags = true),
            jsonSettings = Json(retainEmbedTags = true)
        )

        // An object with "embedContent" and a non-embed key should remain an object, not decode as an embed block
        assertParsesTo(
            """
               wrapper:
                 "embedContent": "content"
                 "other": "value"
            """.trimIndent(),
            """
                wrapper:
                  embedContent: content
                  other: value
            """.trimIndent(),
            """
                wrapper:
                  embedContent: content
                  other: value
            """.trimIndent(),
            """
                {
                  "wrapper": {
                    "embedContent": "content",
                    "other": "value"
                  }
                }
            """.trimIndent(), compileSettings = compileSettings
        )
    }

    @Test
    fun testEmbedBlockTagWithValidEscapes() {
        val compileSettings = KsonCoreTest.CompileSettings(
            yamlSettings = CompileTarget.Yaml(retainEmbedTags = true),
            jsonSettings = Json(retainEmbedTags = true)
        )

        // Tag with \t escape carries through to outputs with the escape intact
        assertParsesTo(
            """
                %my\ttag
                content%%
            """.trimIndent(),
            """
                %my\ttag
                content
                %%
            """.trimIndent(),
            """
                embedTag: "my\ttag"
                embedContent: |
                  content
            """.trimIndent(),
            """
                {
                  "embedTag": "my\ttag",
                  "embedContent": "content"
                }
            """.trimIndent(), compileSettings = compileSettings
        )

        // Tag with unicode escape carries through to outputs with the escape intact
        assertParsesTo(
            """
                %\u0041tag
                content%%
            """.trimIndent(),
            """
                %\u0041tag
                content
                %%
            """.trimIndent(),
            """
                embedTag: "\u0041tag"
                embedContent: |
                  content
            """.trimIndent(),
            """
                {
                  "embedTag": "\u0041tag",
                  "embedContent": "content"
                }
            """.trimIndent(), compileSettings = compileSettings
        )

        // Tag with escaped backslash carries through to outputs with the escape intact
        assertParsesTo(
            """
                %path\\to
                content%%
            """.trimIndent(),
            """
                %path\\to
                content
                %%
            """.trimIndent(),
            """
                embedTag: "path\\to"
                embedContent: |
                  content
            """.trimIndent(),
            """
                {
                  "embedTag": "path\\to",
                  "embedContent": "content"
                }
            """.trimIndent(), compileSettings = compileSettings
        )
    }

    @Test
    fun testEmbedBlockTagWithMetadataAndEscapes() {
        val compileSettings = KsonCoreTest.CompileSettings(
            yamlSettings = CompileTarget.Yaml(retainEmbedTags = true),
            jsonSettings = Json(retainEmbedTags = true)
        )

        // Tag with metadata containing escapes — the full raw tag text including
        // the metadata portion is preserved, with backslashes and quotes intact
        assertParsesTo(
            """
                %sql: "conn\tstring"
                content%%
            """.trimIndent(),
            """
                %sql: "conn\tstring"
                content
                %%
            """.trimIndent(),
            """
                embedTag: "sql: \"conn\tstring\""
                embedContent: |
                  content
            """.trimIndent(),
            """
                {
                  "embedTag": "sql: \"conn\tstring\"",
                  "embedContent": "content"
                }
            """.trimIndent(), compileSettings = compileSettings
        )
    }

    @Test
    fun testEmbedBlockTagFromObjectWithEscapes() {
        val compileSettings = KsonCoreTest.CompileSettings(
            yamlSettings = CompileTarget.Yaml(retainEmbedTags = true),
            jsonSettings = Json(retainEmbedTags = true)
        )

        // Verify bijection: object with embedTag containing escapes roundtrips through embed block form
        assertParsesTo(
            """
               embedBlock:
                 "embedTag": "my\ttag"
                 "embedContent": "content"
            """.trimIndent(),
            """
                embedBlock: %my\ttag
                  content
                  %%
            """.trimIndent(),
            """
                embedBlock:
                  embedTag: "my\ttag"
                  embedContent: |
                    content
            """.trimIndent(),
            """
                {
                  "embedBlock": {
                    "embedTag": "my\ttag",
                    "embedContent": "content"
                  }
                }
            """.trimIndent(), compileSettings = compileSettings
        )
    }

    @Test
    fun testEmbedBlockTagFromObjectWithUnquotedTag() {
        val compileSettings = KsonCoreTest.CompileSettings(
            yamlSettings = CompileTarget.Yaml(retainEmbedTags = true),
            jsonSettings = Json(retainEmbedTags = true)
        )

        // Verify that an object with an unquoted embedTag value decodes as an embed block
        assertParsesTo(
            """
                embedBlock:
                  embedTag: sql
                  "embedContent": "content"
            """.trimIndent(),
            """
                embedBlock: %sql
                  content
                  %%
            """.trimIndent(),
            """
                embedBlock:
                  embedTag: "sql"
                  embedContent: |
                    content
            """.trimIndent(),
            """
                {
                  "embedBlock": {
                    "embedTag": "sql",
                    "embedContent": "content"
                  }
                }
            """.trimIndent(), compileSettings = compileSettings
        )
    }

    @Test
    fun testEmbedBlockFromObjectWithLiteralNewlineInTag() {
        val compileSettings = KsonCoreTest.CompileSettings(
            yamlSettings = CompileTarget.Yaml(retainEmbedTags = true),
            jsonSettings = Json(retainEmbedTags = true)
        )

        assertParsesTo(
            """
                embedBlock:
                  embedTag: "line1
                line2"
                  embedContent: content""".trimIndent(),
            """
                embedBlock: %line1\nline2
                  content
                  %%""".trimIndent(),
            """
                embedBlock:
                  embedTag: "line1\nline2"
                  embedContent: |
                    content
            """.trimIndent(),
            """
                {
                  "embedBlock": {
                    "embedTag": "line1\nline2",
                    "embedContent": "content"
                  }
                }
            """.trimIndent(), compileSettings = compileSettings
        )
    }

    /**
     * Verifies the embed tag syntax rule that raw whitespace separating an embed block's open delimiter from its tag
     * is not part of the tag, while escaped whitespace is
     */
    @Test
    fun testEmbedBlockTagExcludesSeparatingWhitespace() {
        val compileSettings = KsonCoreTest.CompileSettings(
            yamlSettings = CompileTarget.Yaml(retainEmbedTags = true),
            jsonSettings = Json(retainEmbedTags = true)
        )

        assertParsesTo(
            "% \t sql\ncontent%%",
            """
                %sql
                content
                %%
            """.trimIndent(),
            """
                embedTag: "sql"
                embedContent: |
                  content
            """.trimIndent(),
            """
                {
                  "embedTag": "sql",
                  "embedContent": "content"
                }
            """.trimIndent(), compileSettings = compileSettings
        )

        assertParsesTo(
            """
                %\u0020sql
                content%%
            """.trimIndent(),
            """
                %\u0020sql
                content
                %%
            """.trimIndent(),
            """
                embedTag: "\u0020sql"
                embedContent: |
                  content
            """.trimIndent(),
            """
                {
                  "embedTag": "\u0020sql",
                  "embedContent": "content"
                }
            """.trimIndent(), compileSettings = compileSettings
        )
    }

    /**
     * Raw whitespace separating an embed block's open delimiter from its tag is not part of the tag, so a tag's
     * leading whitespace must be rendered escaped to survive a round trip
     */
    @Test
    fun testEmbedBlockTagWithLeadingWhitespaceRoundTrips() {
        assertEmbedTagRoundTrips("'  sql'", """%\u0020\u0020sql""")
        assertEmbedTagRoundTrips("""'\tsql'""", """%\tsql""")
        assertEmbedTagRoundTrips("' '", """%\u0020""")
    }

    /**
     * An embed block's open delimiter is its first `%`, so a tag may itself begin with `%`: `%%sql` is tagged `%sql`
     */
    @Test
    fun testEmbedBlockTagStartingWithDelimiterRoundTrips() {
        assertEmbedTagRoundTrips("'%sql'", "%%sql")
        assertEmbedTagRoundTrips("'%'", "%%")
        assertEmbedTagRoundTrips("'%%'", "%%%")
    }

    @Test
    fun testEmbedBlockTagWithLiteralTabInJsonObjectRendering() {
        val compileSettings = KsonCoreTest.CompileSettings(
            yamlSettings = CompileTarget.Yaml(retainEmbedTags = true),
            jsonSettings = Json(retainEmbedTags = true)
        )

        assertParsesTo(
            "%my\ttag\ncontent%%",
            """
                %my\ttag
                content
                %%
            """.trimIndent(),
            """
                  embedTag: "my\ttag"
                  embedContent: |
                    content
            """.trimIndent(),
            """
                {
                  "embedTag": "my\ttag",
                  "embedContent": "content"
                }
            """.trimIndent(), compileSettings = compileSettings
        )
    }

    @Test
    fun testEmbedBlockFromObjectWithDelimiterSequenceInTag() {
        val compileSettings = KsonCoreTest.CompileSettings(
            yamlSettings = CompileTarget.Yaml(retainEmbedTags = true),
            jsonSettings = Json(retainEmbedTags = true)
        )

        assertParsesTo(
            """
               embedBlock:
                 "embedTag": "has %% embed $$ delims"
                 "embedContent": "content"
            """.trimIndent(),
            """
                embedBlock: %has %% embed $$ delims
                  content
                  %%
            """.trimIndent(),
            """
                embedBlock:
                  embedTag: "has %% embed $$ delims"
                  embedContent: |
                    content
            """.trimIndent(),
            """
                {
                  "embedBlock": {
                    "embedTag": "has %% embed $$ delims",
                    "embedContent": "content"
                  }
                }
            """.trimIndent(), compileSettings = compileSettings
        )

        // alternate delimter
        assertParsesTo(
            """
               embedBlock:
                 "embedTag": "has %% embed $$ delims"
                 "embedContent": "content with %% to force dollar-delimiters"
            """.trimIndent(),
            $$"""
                embedBlock: $has %% embed $$ delims
                  content with %% to force dollar-delimiters
                  $$
            """.trimIndent(),
            """
                embedBlock:
                  embedTag: "has %% embed $$ delims"
                  embedContent: |
                    content with %% to force dollar-delimiters
            """.trimIndent(),
            """
                {
                  "embedBlock": {
                    "embedTag": "has %% embed $$ delims",
                    "embedContent": "content with %% to force dollar-delimiters"
                  }
                }
            """.trimIndent(), compileSettings = compileSettings
        )

        // tag is entirely a delimiter sequence
        assertParsesTo(
            """
               embedBlock:
                 "embedTag": "%%"
                 "embedContent": "content"
            """.trimIndent(),
            """
                embedBlock: %%%
                  content
                  %%
            """.trimIndent(),
            """
                embedBlock:
                  embedTag: "%%"
                  embedContent: |
                    content
            """.trimIndent(),
            """
                {
                  "embedBlock": {
                    "embedTag": "%%",
                    "embedContent": "content"
                  }
                }
            """.trimIndent(), compileSettings = compileSettings
        )

        // tag ends with a delimiter sequence
        assertParsesTo(
            """
               embedBlock:
                 "embedTag": "tag%%"
                 "embedContent": "content"
            """.trimIndent(),
            """
                embedBlock: %tag%%
                  content
                  %%
            """.trimIndent(),
            """
                embedBlock:
                  embedTag: "tag%%"
                  embedContent: |
                    content
            """.trimIndent(),
            """
                {
                  "embedBlock": {
                    "embedTag": "tag%%",
                    "embedContent": "content"
                  }
                }
            """.trimIndent(), compileSettings = compileSettings
        )

        // both delimiters in both tag and content, requiring escaping
        assertParsesTo(
            """
               embedBlock:
                 "embedTag": "%%$$"
                 "embedContent": "has %% and $$"
            """.trimIndent(),
            $$"""
                embedBlock: %%%$$
                  has %\% and $$
                  %%
            """.trimIndent(),
            """
                embedBlock:
                  embedTag: "%%$$"
                  embedContent: |
                    has %% and $$
            """.trimIndent(),
            """
                {
                  "embedBlock": {
                    "embedTag": "%%$$",
                    "embedContent": "has %% and $$"
                  }
                }
            """.trimIndent(), compileSettings = compileSettings
        )
    }

    @Test
    fun testEmbeddedEmbedBlockFromObject() {
        val compileSettings = KsonCoreTest.CompileSettings(
            yamlSettings = CompileTarget.Yaml(retainEmbedTags = true),
            jsonSettings = Json(retainEmbedTags = true)
        )

        assertParsesTo(
            """
               embedBlock:
                 "embedTag": ""
                 "embedContent": "embeddedEmbed: %\nEMBED CONTENT\n%%\n"
            """.trimIndent(),
            """
                embedBlock: $
                  embeddedEmbed: %
                  EMBED CONTENT
                  %%
                  
                  $$
            """.trimIndent(),
            """
                embedBlock:
                  embedTag: ""
                  embedContent: |
                    embeddedEmbed: %
                    EMBED CONTENT
                    %%
                    
            """.trimIndent(),
            """
                {
                  "embedBlock": {
                    "embedTag": "",
                    "embedContent": "embeddedEmbed: %\nEMBED CONTENT\n%%\n"
                  }
                }
            """.trimIndent(), compileSettings = compileSettings
        )

        assertParsesTo(
            """
               embedBlock:
                 "embedTag": ""
                 "embedContent": "embeddedEmbed: $\nEMBED WITH %\\% CONTENT\n$$\n"
            """.trimIndent(),
            """
                embedBlock: %
                  embeddedEmbed: $
                  EMBED WITH %\\% CONTENT
                  $$
                  
                  %%
            """.trimIndent(),
            """
                embedBlock:
                  embedTag: ""
                  embedContent: |
                    embeddedEmbed: ${'$'}
                    EMBED WITH %\% CONTENT
                    ${'$'}${'$'}
                    
            """.trimIndent(),
            """
                {
                  "embedBlock": {
                    "embedTag": "",
                    "embedContent": "embeddedEmbed: ${'$'}\nEMBED WITH %\\% CONTENT\n${'$'}${'$'}\n"
                  }
                }
            """.trimIndent(), compileSettings = compileSettings
        )
    }
    @Test
    fun testEmbedBlockTrailingNewlineStripping() {
        // %% on own line with no trailing newline — content has no trailing \n
        assertParsesTo(
            """
                %
                hello
                %%
            """.trimIndent(),
            """
                %
                hello
                %%
            """.trimIndent(),
            """
                |
                  hello
            """.trimIndent(),
            """
                "hello"
            """.trimIndent()
        )

        // %% on own line with indented blank line — content preserves trailing \n
        assertParsesTo(
            """
                    %
                    hello
                    
                    %%
                    """.trimIndent(),
            """
                    %
                    hello
                    
                    %%""".trimIndent(),
            """
                    |
                      hello
                      
                    """.trimIndent(),
            """
                "hello\n"
            """.trimIndent()
        )

        // inline %% — content has no trailing \n (unchanged behavior)
        assertParsesTo(
            """
                %
                hello%%
            """.trimIndent(),
            """
                %
                hello
                %%
            """.trimIndent(),
            """
                |
                  hello
            """.trimIndent(),
            """
                "hello"
            """.trimIndent()
        )
    }

    @Test
    fun testEmbedBlockTrailingSpaces() {
        val compileSettings = KsonCoreTest.CompileSettings(
            yamlSettings = CompileTarget.Yaml(retainEmbedTags = true),
            jsonSettings = Json(retainEmbedTags = true)
        )

        // The key fix: a string of spaces is representable and roundtrips correctly
        assertParsesTo(
            """
               embedBlock:
                 "embedTag": ""
                 "embedContent": "    "
            """.trimIndent(),
            "embedBlock: %\n      \n  %%",
            "embedBlock:\n  embedTag: \"\"\n  embedContent: |4\n        ",
            """
                {
                  "embedBlock": {
                    "embedTag": "",
                    "embedContent": "    "
                  }
                }
            """.trimIndent(), compileSettings = compileSettings
        )
    }

    @Test
    fun testEmbedBlockCloseDelimDefinesMinIndent() {
        // %% line defining minimum indent (less indent than content)
        assertParsesTo(
            "%\n      hello\n  %%",
            "%\n    hello\n%%",
            "|2\n      hello",
            """
                "    hello"
            """.trimIndent()
        )
    }

    @Test
    fun testEmbedBlockEdgeCases() {
        // Empty content with inline %%
        assertParsesTo(
            "%\n%%",
            "%\n\n%%",
            "|\n  ",
            """
                ""
            """.trimIndent()
        )

        // Content = "\n" — needs two blank content lines (one real, one stripped by %% on own line)
        assertParsesTo(
            "  %\n  \n  \n  %%",
            "%\n\n\n%%",
            "|\n  \n  ",
            """
                "\n"
            """.trimIndent()
        )
    }

    @Test
    fun testEmbedBlockBlankLinesDoNotDefineMinIndent() {
        // this markdown paragraph break is an empty line: it should not make the min indent zero
        assertParsesTo(
            "%markdown\n  # Heading\n\n  some text\n  %%",
            "%markdown\n# Heading\n\nsome text\n%%",
            "|\n  # Heading\n  \n  some text",
            """
                "# Heading\n\nsome text"
            """.trimIndent()
        )

        // a blank line holding fewer spaces than the minimum is treated the same as an empty one
        assertParsesTo(
            "%markdown\n    # Heading\n  \n    some text\n    %%",
            "%markdown\n# Heading\n\nsome text\n%%",
            "|\n  # Heading\n  \n  some text",
            """
                "# Heading\n\nsome text"
            """.trimIndent()
        )

        // a blank line holding more spaces than the minimum keeps the extra spaces: they are part of the content
        assertParsesTo(
            "%markdown\n  # Heading\n     \n  some text\n  %%",
            "%markdown\n# Heading\n   \nsome text\n%%",
            "|\n  # Heading\n     \n  some text",
            """
                "# Heading\n   \nsome text"
            """.trimIndent()
        )
    }

    @Test
    fun testEmbedBlockCloseDelimDefinesMinIndentDespiteBlankLines() {
        // the closing delimiter's line still sets the minimum when blank lines are present
        assertParsesTo(
            "%\n      hello\n\n  %%",
            "%\n    hello\n\n%%",
            "|2\n      hello\n  ",
            """
                "    hello\n"
            """.trimIndent()
        )
    }

    @Test
    fun testEmbedBlockBlankLineTrimmedByEditorKeepsValue() {
        // Editors routinely trim trailing whitespace, turning an indented blank line into an empty
        // one.  From an embed block's perspective as embedded content, blanking the whole line should
        // be equivalent to blanking the line inside the embed block's content (that's what the editor
        // has been configured to do: trim excess whitespace in content)
        val expectedKson = "block: %\n  first\n  \n  second\n  %%"
        val expectedYaml = "block: |\n    first\n    \n    second"
        val expectedJson = """
            {
              "block": "first\n\nsecond"
            }
        """.trimIndent()

        // blank line indented to the minimum, as the formatter writes it before an editor trims it
        assertParsesTo("block: %\n  first\n  \n  second\n  %%", expectedKson, expectedYaml, expectedJson)
        // the same document after an editor trims the blank line should yield the same value when parsed
        assertParsesTo("block: %\n  first\n\n  second\n  %%", expectedKson, expectedYaml, expectedJson)
    }
}
