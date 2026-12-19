package org.kson.schema

import org.kson.schema.keywords.Annotation
import org.kson.schema.keywords.Applicator
import org.kson.schema.keywords.Assertion
import org.kson.schema.keywords.Description
import org.kson.schema.keywords.Keyword
import org.kson.schema.keywords.MinLength
import org.kson.schema.keywords.ReservedLocation
import org.kson.schema.keywords.Title
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

class JsonObjectSchemaTest {
    private val title = Title("a title")
    private val schema = JsonObjectSchema(emptyList(), listOf(MinLength(1), title))

    @Test
    fun aSchemaGivesItsKeywordOfTheKindAskedFor() {
        assertSame(title, schema.keyword<Title>())
    }

    @Test
    fun aSchemaGivesNullForAKindItHasNone() {
        assertNull(schema.keyword<Description>())
    }

    @Test
    fun aSchemaRefusesToLookUpACategoryOfKeywords() {
        assertFailsWith<IllegalArgumentException> { schema.keyword<Keyword>() }
        assertFailsWith<IllegalArgumentException> { schema.keyword<Assertion>() }
        assertFailsWith<IllegalArgumentException> { schema.keyword<Applicator>() }
        assertFailsWith<IllegalArgumentException> { schema.keyword<Annotation>() }
        assertFailsWith<IllegalArgumentException> { schema.keyword<ReservedLocation>() }
    }

    @Test
    fun noSchemaOfTheDraft7MetaSchemaHasTwoKeywordsOfOneClass() {
        SchemaDocumentIndex(SchemaDocument(KsonDraft7MetaSchema.schemaValue)).assertNoRepeatedKeywordClasses()
    }
}
