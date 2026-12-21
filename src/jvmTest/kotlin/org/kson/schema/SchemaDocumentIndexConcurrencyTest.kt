package org.kson.schema

import org.kson.KsonCore
import org.kson.value.KsonObject
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame

/**
 * Checks that threads sharing a [SchemaDocumentIndex] share its schemas.  A parsed schema can be validated from
 * several threads at once, and a `$ref` reads its target when first followed, so they may ask for the same schema at
 * the same time.
 */
class SchemaDocumentIndexConcurrencyTest {
    private val threadCount = 8

    @Test
    fun threadsAskingForTheSchemaOfAValueAtOnceGetTheSameOne() {
        val names = (0 until 200).map { "s$it" }
        val source = "x: { ${names.joinToString(", ") { "$it: { minimum: 1 }" }} }"
        val root = assertIs<KsonObject>(assertNotNull(KsonCore.parseToAst(source).ksonValue))
        val subschemaValues = assertIs<KsonObject>(root.propertyLookup.getValue("x")).propertyLookup
        val values = names.map { subschemaValues.getValue(it) }
        val pool = Executors.newFixedThreadPool(threadCount)
        try {
            repeat(20) {
                val schemaDocumentIndex = SchemaDocumentIndex(SchemaDocument(root))
                val start = CyclicBarrier(threadCount)
                val schemasByThread = pool.invokeAll(
                    List(threadCount) { Callable { start.await(); values.map(schemaDocumentIndex::schemaOf) } }
                ).map { it.get() }

                for (schemas in schemasByThread) {
                    schemas.forEachIndexed { index, schema ->
                        assertSame(schemasByThread.first()[index], schema, "the schema of ${names[index]}")
                    }
                }
            }
        } finally {
            pool.shutdown()
        }
    }
}
