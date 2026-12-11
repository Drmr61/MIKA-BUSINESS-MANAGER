package com.example

import com.example.ui.viewmodel.calculateNetProfit
import com.example.ui.viewmodel.calculateCostOfGoodsSold
import com.example.ui.viewmodel.dashboardMetricsSafely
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

    @Test
    fun costOfGoodsSoldRejectsPositiveAndNegativeOverflow() {
        assertEquals(70L, calculateCostOfGoodsSold(100L, 30L))
        assertOverflow { calculateCostOfGoodsSold(Long.MAX_VALUE, Long.MIN_VALUE) }
        assertOverflow { calculateCostOfGoodsSold(Long.MIN_VALUE, Long.MAX_VALUE) }
    }

    @Test
    fun dashboardConvertsFinancialOverflowIntoVisibleErrorState() {
        val result = dashboardMetricsSafely {
            calculateNetProfit(Long.MAX_VALUE, 0L, 1L)
            throw AssertionError("Unreachable")
        }
        assertEquals("محدوده محاسبات مالی از ظرفیت عددی مجاز خارج شده است؛ اطلاعات مالی را بررسی کنید.", result.calculationError)
    }

    @Test
    fun dashboardConvertsInvalidInventoryDataIntoVisibleErrorState() {
        val result = dashboardMetricsSafely {
            throw IllegalArgumentException("invalid inventory")
        }
        assertEquals("یکی از مقادیر مالی یا موجودی نامعتبر است؛ اطلاعات ثبت‌شده را بررسی کنید.", result.calculationError)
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
