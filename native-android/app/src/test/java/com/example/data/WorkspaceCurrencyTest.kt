package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkspaceCurrencyTest {
    @Test
    fun threeDecimalCurrencyKeepsFils() {
        assertEquals("12.500 KWD", WorkspaceCurrency.format(12500, "KWD"))
    }

    @Test
    fun twoDecimalCurrencyRoundsHalfUp() {
        assertEquals("12.35 USD", WorkspaceCurrency.format(12345, "usd"))
        assertEquals("12.35 USD", WorkspaceCurrency.format(12350, "USD"))
        assertEquals("0.01 USD", WorkspaceCurrency.format(5, "USD"))
    }

    @Test
    fun unknownCodeNormalizesToNullAndFormatsAsDefault() {
        assertNull(WorkspaceCurrency.normalize("XYZ"))
        assertEquals("1.000 KWD", WorkspaceCurrency.format(1000, "XYZ"))
        assertEquals("EUR", WorkspaceCurrency.normalize(" eur "))
    }
}
