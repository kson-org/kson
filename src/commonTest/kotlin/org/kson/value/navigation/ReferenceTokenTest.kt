package org.kson.value.navigation

import org.kson.value.navigation.json_pointer.ReferenceToken
import kotlin.test.Test
import kotlin.test.assertEquals

class ReferenceTokenTest {

    @Test
    fun `arrayIndex reads 0 and digits without a leading zero`() {
        assertEquals(0, ReferenceToken("0").arrayIndex)
        assertEquals(1, ReferenceToken("1").arrayIndex)
        assertEquals(10, ReferenceToken("10").arrayIndex)
        assertEquals(Int.MAX_VALUE, ReferenceToken("${Int.MAX_VALUE}").arrayIndex)
    }

    @Test
    fun `arrayIndex reads no index from other tokens`() {
        val arabicIndicDigitOne = Char(0x0661).toString()
        val names = listOf("01", "00", "+1", "-0", "-1", "-", "", "1.0", "${Int.MAX_VALUE + 1L}", arabicIndicDigitOne)
        assertEquals(names.associateWith { null }, names.associateWith { ReferenceToken(it).arrayIndex })
    }
}
