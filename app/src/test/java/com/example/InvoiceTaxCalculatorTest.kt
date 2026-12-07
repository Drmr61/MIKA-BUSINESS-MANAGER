package com.example

import com.example.data.repository.calculateInvoiceTaxAmount
import com.example.data.repository.prorateInvoiceTaxAmount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class InvoiceTaxCalculatorTest {

    @Test
    fun appliesManualPercentageWithHalfUpCurrencyRounding() {
        assertEquals(11L, calculateInvoiceTaxAmount(105L, 10.0))
        assertEquals(16L, calculateInvoiceTaxAmount(100L, 15.5))
    }

    @Test
    fun zeroPercentAndZeroBaseProduceZeroTax() {
        assertEquals(0L, calculateInvoiceTaxAmount(1000L, 0.0))
        assertEquals(0L, calculateInvoiceTaxAmount(0L, 20.0))
    }

    @Test
    fun rejectsInvalidRatesAndNegativeTaxableBase() {
        assertThrows(IllegalArgumentException::class.java) {
            calculateInvoiceTaxAmount(100L, -0.1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            calculateInvoiceTaxAmount(100L, 100.1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            calculateInvoiceTaxAmount(100L, Double.NaN)
        }
        assertThrows(IllegalArgumentException::class.java) {
            calculateInvoiceTaxAmount(-1L, 10.0)
        }
    }

    @Test
    fun returnTaxIsAllocatedProportionallyWithStableRounding() {
        assertEquals(25L, prorateInvoiceTaxAmount(100L, 250L, 1000L))
        // 100 * 125 / 800 = 15.625, rounded half-up to 16.
        assertEquals(16L, prorateInvoiceTaxAmount(100L, 125L, 800L))
    }
}
