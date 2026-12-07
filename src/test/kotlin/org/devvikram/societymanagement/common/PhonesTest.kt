package org.devvikram.societymanagement.common

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PhonesTest {
    @Test
    fun `an Indian mobile is kept as its 10 digits however it is typed`() {
        listOf("9876543210", " 98765 43210 ", "98765-43210", "+91 98765 43210", "+919876543210", "919876543210", "09876543210")
            .forEach { assertEquals("9876543210", Phones.normalize(it), it) }
        assertEquals("6000000001", Phones.normalize("6000000001"))
    }

    @Test
    fun `numbers that can't be an Indian mobile are refused`() {
        // 11 digits (a typo), too short, starts with 0-5, spreadsheet notation, blank.
        listOf("99221254587", "12", "98765", "5876543210", "0123456789", "9.87654321E+09", " ", "")
            .forEach { assertNull(Phones.normalize(it), it) }
        assertNull(Phones.normalize(null))
    }

    @Test
    fun `a number from another country keeps its plus and code`() {
        assertEquals("+14155550123", Phones.normalize("+1 (415) 555-0123"))
        assertNull(Phones.normalize("+123"))
    }

    @Test
    fun `require explains, lookup falls back to the text as typed`() {
        val error = assertThrows<IllegalArgumentException> { Phones.require("99221254587") }
        assertEquals(Phones.MESSAGE, error.message)
        assertEquals("9876543210", Phones.forLookup("+91 98765 43210"))
        assertEquals("99221254587", Phones.forLookup(" 99221254587 "))
    }
}
