package com.example

import com.example.ui.viewmodel.calculateNetProfit
import com.example.ui.viewmodel.sumFinancialAmounts
import org.junit.Assert.assertEquals
import org.junit.Test

class FinancialAggregationTest {
    @Test
    fun financialSumsAcceptValuesWithinLongRange() {
        assertEquals(30L, sumFinancialAmounts(listOf(10L, 20L)))
    }

    @Test
    fun financialSumsRejectPositiveAndNegativeOverflow() {
        assertOverflow { sumFinancialAmounts(listOf(Long.MAX_VALUE, 1L)) }
        assertOverflow { sumFinancialAmounts(listOf(Long.MIN_VALUE, -1L)) }
    }

    @Test
    fun netProfitRejectsPositiveAndNegativeOverflow() {
        assertOverflow { calculateNetProfit(Long.MAX_VALUE, 0L, 1L) }
        assertOverflow { calculateNetProfit(Long.MIN_VALUE, 1L, 0L) }
    }

    private fun assertOverflow(block: () -> Unit) {
        try {
            block()
            throw AssertionError("Expected arithmetic overflow to be rejected")
        } catch (_: ArithmeticException) {
            // Expected: financial totals must never wrap around.
        }
    }
}
