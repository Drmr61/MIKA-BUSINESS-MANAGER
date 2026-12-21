package com.example

import com.example.util.CurrencyFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CurrencyFormatterTest {

    @Test
    fun formatsLoanAmountAndKeepsCursorAtEnd() {
        val (formatted, cursor) = CurrencyFormatter.formatInputWithCursor("1234", 4)

        assertEquals("۱.۲۳۴", formatted)
        assertEquals(formatted.length, cursor)
    }

    @Test
    fun formatsLoanAmountAndKeepsCursorInMiddle() {
        val (formatted, cursor) = CurrencyFormatter.formatInputWithCursor("12934", 2)

        assertEquals("۱۲.۹۳۴", formatted)
        assertEquals(2, cursor)
    }

    @Test
    fun formatsPersianLoanAmountDigitsAndPreservesCursor() {
        val (formatted, cursor) = CurrencyFormatter.formatInputWithCursor("۱۲۳۴۵۶۷", 4)

        assertEquals("۱.۲۳۴.۵۶۷", formatted)
        assertEquals(5, cursor)
    }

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
