package org.kson.ast

import org.kson.CompileTarget
import org.kson.KsonCore
import org.kson.stdlibx.exceptions.ShouldNotHappenException
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AstNodeErrorTest {
    /**
     * We only support rendering error-free ASTs, so [AstNodeError] throws a [ShouldNotHappenException] to fail
     * early and loudly so we're likely to catch bugs that try to render them at development time rather than later.
     */
    @Test
    fun testErrorNodesRefuseToRender() {
        val parseResult = KsonCore.parseToAst("key: value extra: {")
        assertTrue(parseResult.hasErrors())
        assertIs<KsonRootImpl>(parseResult.ast, "the root should be valid since the error is deeper in the AST")

        assertFailsWith<ShouldNotHappenException> {
            parseResult.ast.toSource(AstNode.Indent(), CompileTarget.Kson())
        }
    }
}
