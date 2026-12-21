package org.kson.schema.readers

import org.kson.KsonCore
import org.kson.schema.JsonBooleanSchema
import org.kson.schema.RefResolution
import org.kson.schema.SchemaLookup
import org.kson.schema.SchemaResolution
import org.kson.schema.keywords.Not
import org.kson.value.KsonObject
import org.kson.value.navigation.json_pointer.ReferenceToken
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

class KeywordReaderTest {
    private fun value(schema: String) = assertNotNull(KsonCore.parseToAst(schema).ksonValue)

    @Test
    fun aReaderCanReadASubschemaOnlyAtAPathItDeclares() {
        val undeclared = KeywordReader { reading ->
            listOfNotNull(reading.jsonSchema(listOf(ReferenceToken("not")))?.let(::Not))
        }
        val schema = value("not: {}") as KsonObject
        val trueAtEveryPath = object : SchemaLookup {
            override fun subschema(path: List<ReferenceToken>) = JsonBooleanSchema(true)
            override fun schemaNamedBy(ref: String) = SchemaResolution.Failed(RefResolution.NotFound)
        }
        val reading = SchemaReading(schema.propertyLookup, trueAtEveryPath, declaredPaths = emptySet(), ref = null)

        assertFailsWith<IllegalStateException> { undeclared.read(reading) }
    }
}
