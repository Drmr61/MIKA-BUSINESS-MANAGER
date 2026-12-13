package com.example

import com.example.data.repository.calculateInvoiceTaxAmount
import com.example.data.repository.prorateInvoiceTaxAmount
import com.example.data.repository.allocateCumulativeInvoiceReturnTaxAmount
import com.example.data.repository.validateInvoiceTaxFields
import com.example.data.repository.validateInvoiceTotals
import com.example.data.repository.sumInvoicePaymentAmounts
import com.example.data.repository.sumInvoiceAmounts
import com.example.data.repository.prorateInvoiceLineDiscount
import com.example.data.repository.calculateInvoiceLineGrossAmount
import com.example.data.repository.tryCalculateInvoiceLineGrossAmount
import com.example.data.repository.isInvoiceLineAmountConsistent
import com.example.data.repository.prorateInvoiceReturnDiscount
import com.example.data.repository.formatLegacyInvoiceTaxPercent
import com.example.data.repository.shouldPreserveLegacyInvoiceTaxAmount
import com.example.data.repository.calculateInvoiceDraftTotals
import com.example.data.repository.InvoiceDraftTotals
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
    fun persistedTaxFieldsRejectNegativeAmountsAndInvalidPercentages() {
        validateInvoiceTaxFields(0L, 0.0)
        validateInvoiceTaxFields(100L, 100.0)
        // A legacy invoice may retain a positive amount while its migrated rate is zero.
        validateInvoiceTaxFields(25L, 0.0)
        assertThrows(IllegalArgumentException::class.java) {
            validateInvoiceTaxFields(-1L, 10.0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateInvoiceTaxFields(1L, -0.01)
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateInvoiceTaxFields(1L, 100.01)
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateInvoiceTaxFields(1L, Double.NaN)
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateInvoiceTaxFields(1L, Double.POSITIVE_INFINITY)
        }
    }

    @Test
    fun legacyTaxPercentageKeepsEnoughPrecisionForLargeInvoices() {
        val inferred = formatLegacyInvoiceTaxPercent(12_345L, 1_000_000L)
        assertEquals("1.2345", inferred)
        assertEquals(12_345L, calculateInvoiceTaxAmount(1_000_000L, inferred.toDouble()))
    }

    @Test
    fun unchangedLegacyTaxAmountIsPreservedOnlyForTheOriginalTaxableBase() {
        assertEquals(true, shouldPreserveLegacyInvoiceTaxAmount(
            originalTaxAmount = 12_345L,
            originalTaxPercent = 0.0,
            originalTaxableBase = 1_000_000L,
            currentTaxableBase = 1_000_000L,
            taxRateInputUnchanged = true
        ))
        assertEquals(false, shouldPreserveLegacyInvoiceTaxAmount(
            originalTaxAmount = 12_345L,
            originalTaxPercent = 0.0,
            originalTaxableBase = 1_000_000L,
            currentTaxableBase = 900_000L,
            taxRateInputUnchanged = true
        ))
        assertEquals(false, shouldPreserveLegacyInvoiceTaxAmount(
            originalTaxAmount = 12_345L,
            originalTaxPercent = 0.0,
            originalTaxableBase = 1_000_000L,
            currentTaxableBase = 1_000_000L,
            taxRateInputUnchanged = false
        ))
    }

    @Test
    fun invoiceMonetarySumRejectsLongOverflow() {
        assertEquals(300L, sumInvoiceAmounts(listOf(100L, 200L)))
        assertThrows(ArithmeticException::class.java) {
            sumInvoiceAmounts(listOf(Long.MAX_VALUE, 1L))
        }
    }

    @Test
    fun invoicePaymentSumRejectsLongOverflow() {
        assertEquals(300L, sumInvoicePaymentAmounts(listOf(100L, 200L)))
        assertThrows(ArithmeticException::class.java) {
            sumInvoicePaymentAmounts(listOf(Long.MAX_VALUE, 1L))
        }
    }

    @Test
    fun ordinaryInvoiceTotalsMustMatchItemsDiscountAndTax() {
        validateInvoiceTotals(
            itemAmounts = listOf(60_000L, 40_000L),
            subtotal = 100_000L,
            discountAmount = 5_000L,
            taxAmount = 9_500L,
            finalTotal = 104_500L
        )
        assertThrows(IllegalArgumentException::class.java) {
            validateInvoiceTotals(listOf(60_000L, 40_000L), 99_999L, 0L, 0L, 99_999L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateInvoiceTotals(listOf(60_000L, 40_000L), 100_000L, 100_001L, 0L, 0L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateInvoiceTotals(listOf(60_000L, 40_000L), 100_000L, 0L, 10_000L, 100_000L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateInvoiceTotals(listOf(-1L), 0L, 0L, 0L, 0L)
        }
        assertThrows(ArithmeticException::class.java) {
            validateInvoiceTotals(listOf(Long.MAX_VALUE, 1L), Long.MAX_VALUE, 0L, 0L, Long.MAX_VALUE)
        }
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

    @Test
    fun returnDiscountAllocationUsesExactDecimalArithmeticAndTruncation() {
        assertEquals(3L, prorateInvoiceLineDiscount(10L, 1.0, 3.0))
        assertEquals(33L, prorateInvoiceReturnDiscount(100L, 1L, 3L))
        assertEquals(9_223_372_036_854_775_806L,
            prorateInvoiceReturnDiscount(Long.MAX_VALUE, Long.MAX_VALUE - 1L, Long.MAX_VALUE))
        assertThrows(IllegalArgumentException::class.java) {
            prorateInvoiceLineDiscount(10L, 4.0, 3.0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            prorateInvoiceReturnDiscount(10L, 11L, 10L)
        }
    }

    @Test
    fun draftInvoiceLineGrossReturnsNullForInvalidOrOverflowingInput() {
        assertEquals(1L, tryCalculateInvoiceLineGrossAmount(0.1, 10L))
        assertEquals(null, tryCalculateInvoiceLineGrossAmount(Double.NaN, 10L))
        assertEquals(null, tryCalculateInvoiceLineGrossAmount(-1.0, 10L))
        assertEquals(null, tryCalculateInvoiceLineGrossAmount(1.0, -1L))
        assertEquals(null, tryCalculateInvoiceLineGrossAmount(2.0, Long.MAX_VALUE))
    }

    @Test
    fun invoiceLineDiscountMustNotExceedGrossAndStoredTotalMustMatch() {
        assertEquals(true, isInvoiceLineAmountConsistent(2.0, 100L, 50L, 150L))
        assertEquals(true, isInvoiceLineAmountConsistent(1.0, Long.MAX_VALUE, 0L, Long.MAX_VALUE))
        assertEquals(false, isInvoiceLineAmountConsistent(1.0, 100L, 101L, 0L))
        assertEquals(false, isInvoiceLineAmountConsistent(1.0, 100L, -1L, 101L))
        assertEquals(false, isInvoiceLineAmountConsistent(1.0, 100L, 20L, 90L))
        assertEquals(false, isInvoiceLineAmountConsistent(2.0, Long.MAX_VALUE, 0L, 0L))
    }

    @Test
    fun invoiceLineGrossUsesExactDecimalArithmeticAndRejectsOverflow() {
        assertEquals(1L, calculateInvoiceLineGrossAmount(0.1, 10L))
        assertEquals(123L, calculateInvoiceLineGrossAmount(1.239, 100L))
        assertEquals(Long.MAX_VALUE, calculateInvoiceLineGrossAmount(1.0, Long.MAX_VALUE))
        assertEquals(0L, calculateInvoiceLineGrossAmount(0.0, Long.MAX_VALUE))
        assertThrows(ArithmeticException::class.java) {
            calculateInvoiceLineGrossAmount(2.0, Long.MAX_VALUE)
        }
        assertThrows(IllegalArgumentException::class.java) {
            calculateInvoiceLineGrossAmount(Double.NaN, 10L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            calculateInvoiceLineGrossAmount(-1.0, 10L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            calculateInvoiceLineGrossAmount(1.0, -1L)
        }
    }

    @Test
    fun cumulativeReturnTaxAllocationDistributesRoundingWithoutExceedingSourceTax() {
        // Tax 1 on a base of 3: independent rounding would incorrectly allocate 0 + 0 + 0.
        val first = allocateCumulativeInvoiceReturnTaxAmount(1L, 0L, 1L, 3L, 0L)
        val second = allocateCumulativeInvoiceReturnTaxAmount(1L, 1L, 1L, 3L, first)
        val third = allocateCumulativeInvoiceReturnTaxAmount(1L, 2L, 1L, 3L, first + second)
        assertEquals(0L, first)
        assertEquals(1L, second)
        assertEquals(0L, third)
        assertEquals(1L, first + second + third)

        // Existing legacy allocations already above source tax must not allocate more.
        assertEquals(0L, allocateCumulativeInvoiceReturnTaxAmount(2L, 2L, 1L, 3L, 3L))
    }


    @Test
    fun invoiceDraftTotalsUseExactArithmeticAndRejectInvalidAmounts() {
        assertEquals(InvoiceDraftTotals(300L, 250L, 275L, 100L, 175L),
            calculateInvoiceDraftTotals(listOf(100L, 200L), 50L, 25L, listOf(40L, 60L)))
        assertThrows(ArithmeticException::class.java) {
            calculateInvoiceDraftTotals(listOf(Long.MAX_VALUE, 1L), 0L, 0L, emptyList())
        }
        assertThrows(ArithmeticException::class.java) {
            calculateInvoiceDraftTotals(listOf(Long.MAX_VALUE), 0L, 1L, emptyList())
        }
        assertThrows(ArithmeticException::class.java) {
            calculateInvoiceDraftTotals(listOf(10L), 0L, 0L, listOf(Long.MAX_VALUE, 1L))
        }
        assertThrows(IllegalArgumentException::class.java) {
            calculateInvoiceDraftTotals(listOf(10L), 11L, 0L, emptyList())
        }
        assertThrows(IllegalArgumentException::class.java) {
            calculateInvoiceDraftTotals(listOf(-1L), 0L, 0L, emptyList())
        }
    }

}
