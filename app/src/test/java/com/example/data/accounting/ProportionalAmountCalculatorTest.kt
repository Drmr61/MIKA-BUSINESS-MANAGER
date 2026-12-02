package com.example.data.accounting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.math.BigDecimal

class ProportionalAmountCalculatorTest {

    @Test
    fun prorates_fractional_quantity_without_binary_floating_point_drift() {
        assertEquals(
            33L,
            ProportionalAmountCalculator.prorateAmount(
                amount = 100L,
                part = BigDecimal.valueOf(1.0),
                whole = BigDecimal.valueOf(3.0)
            )
        )
        assertEquals(
            33L,
            ProportionalAmountCalculator.multiplyQuantityByUnitPriceDown(
                quantity = 1.0 / 3.0,
                unitPrice = 100L
            )
        )
    }

    @Test
    fun preserves_down_rounding_for_fractional_money() {
        assertEquals(
            3L,
            ProportionalAmountCalculator.prorateAmount(
                amount = 10L,
                part = BigDecimal("0.3"),
                whole = BigDecimal.ONE
            )
        )
        assertEquals(
            30L,
            ProportionalAmountCalculator.multiplyQuantityByUnitPriceDown(
                quantity = 0.3,
                unitPrice = 100L
            )
        )
    }

    @Test
    fun handles_large_long_amounts_without_intermediate_overflow() {
        assertEquals(
            Long.MAX_VALUE,
            ProportionalAmountCalculator.prorateAmount(
                amount = Long.MAX_VALUE,
                part = BigDecimal.ONE,
                whole = BigDecimal.ONE
            )
        )
    }

    @Test
    fun rejects_invalid_proportions_and_amounts() {
        assertThrows(IllegalArgumentException::class.java) {
            ProportionalAmountCalculator.prorateAmount(-1L, BigDecimal.ONE, BigDecimal.ONE)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProportionalAmountCalculator.prorateAmount(1L, BigDecimal("1.1"), BigDecimal.ONE)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProportionalAmountCalculator.prorateAmount(1L, BigDecimal.ONE, BigDecimal.ZERO)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProportionalAmountCalculator.multiplyQuantityByUnitPriceDown(Double.NaN, 10L)
        }
    }

    @Test
    fun detects_long_overflow_in_quantity_times_price() {
        assertThrows(ArithmeticException::class.java) {
            ProportionalAmountCalculator.multiplyQuantityByUnitPriceDown(2.0, Long.MAX_VALUE)
        }
    }
}
