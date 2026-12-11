package com.example

import com.example.util.CurrencyFormatter
import org.junit.Assert.assertEquals\nimport org.junit.Assert.assertTrue
import org.junit.Test

class CurrencyFormatterTest {

    @Test
    fun convertsLongMinimumValueWithoutOverflow() {
        val words = CurrencyFormatter.numberToPersianWords(Long.MIN_VALUE)
        assertTrue(words.startsWith("منفی نه کوینتیلیون"))
        assertTrue(words.endsWith(" تومان"))
    }

    @Test
    fun convertsLongMaximumValueWithoutMissingMagnitudeNames() {
        val words = CurrencyFormatter.numberToPersianWords(Long.MAX_VALUE)
        assertTrue(words.startsWith("نه کوینتیلیون"))
        assertTrue(words.endsWith(" تومان"))
    }

    @Test
    fun convertsZeroAndNegativeOrdinaryAmounts() {
        assertTrue(CurrencyFormatter.numberToPersianWords(0L).startsWith("صفر"))
        assertTrue(CurrencyFormatter.numberToPersianWords(-1250000L).startsWith("منفی یک میلیون و دویست و پنجاه هزار"))
    }
}
