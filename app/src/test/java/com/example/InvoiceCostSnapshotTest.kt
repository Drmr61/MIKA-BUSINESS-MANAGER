package com.example

import com.example.data.repository.allocateCumulativeReturnCost
import com.example.data.repository.allocatePurchaseInvoiceCosts
import com.example.data.repository.resolvePurchaseUnitCostSnapshot
import com.example.data.repository.totalCostFromUnitSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class InvoiceCostSnapshotTest {

    @Test
    fun unitCostSnapshotMultipliesLargeIntegerAmountsExactly() {
        assertEquals(
            9_007_199_254_740_993L,
            totalCostFromUnitSnapshot(9_007_199_254_740_993L, 1.0)
        )
        assertEquals(9_007_199_254_740_996L, totalCostFromUnitSnapshot(3L, 3_002_399_751_580_332.0))
    }

    @Test
    fun unitCostSnapshotRejectsLongOverflow() {
        assertThrows(ArithmeticException::class.java) {
            totalCostFromUnitSnapshot(Long.MAX_VALUE, 2.0)
        }
    }

    @Test
    fun returnLinePreservesUnknownSourceCostInsteadOfInventingOne() {
        assertNull(resolvePurchaseUnitCostSnapshot(true, null, false, null, 250L))
    }

    @Test
    fun returnLineInheritsKnownHistoricalSourceCost() {
        assertEquals(175L, resolvePurchaseUnitCostSnapshot(true, 175L, false, 220L, 250L))
    }

    @Test
    fun editingExistingLinePreservesUnknownHistoricalCost() {
        assertNull(resolvePurchaseUnitCostSnapshot(false, null, true, null, 250L))
    }

    @Test
    fun newLineUsesOnlyExplicitlySuppliedCostSnapshot() {
        assertEquals(190L, resolvePurchaseUnitCostSnapshot(false, null, false, null, 190L))
        assertNull(resolvePurchaseUnitCostSnapshot(false, null, false, null, null))
    }

    @Test
    fun cumulativePartialReturnsAllocateExactHistoricalCostDespiteRounding() {
        val first = allocateCumulativeReturnCost(10L, 3.0, 0.0, 1.0)
        val second = allocateCumulativeReturnCost(10L, 3.0, 1.0, 1.0)
        val final = allocateCumulativeReturnCost(10L, 3.0, 2.0, 1.0)
        assertEquals(3L, first)
        assertEquals(4L, second)
        assertEquals(3L, final)
        assertEquals(10L, first + second + final)
    }

    @Test
    fun finalPartialReturnAbsorbsRoundingRemainderExactly() {
        val first = allocateCumulativeReturnCost(1L, 3.0, 0.0, 1.0)
        val second = allocateCumulativeReturnCost(1L, 3.0, 1.0, 1.0)
        val final = allocateCumulativeReturnCost(1L, 3.0, 2.0, 1.0)
        assertEquals(0L, first)
        assertEquals(1L, second)
        assertEquals(0L, final)
        assertEquals(1L, first + second + final)
    }

    @Test
    fun singleFullReturnReceivesEntireOriginalCost() {
        assertEquals(101L, allocateCumulativeReturnCost(101L, 7.0, 0.0, 7.0))
    }

    @Test
    fun decimalQuantityAccumulationDoesNotCreateFalseOverReturn() {
        val first = allocateCumulativeReturnCost(100L, 1.0, 0.0, 0.1)
        val second = allocateCumulativeReturnCost(100L, 1.0, 0.1 + 0.2, 0.7)
        assertEquals(10L, first)
        assertEquals(70L, second)
    }

    @Test
    fun cumulativeReturnCostRejectsQuantityBeyondOriginalLine() {
        assertThrows(IllegalArgumentException::class.java) {
            allocateCumulativeReturnCost(100L, 2.0, 1.5, 0.6)
        }
    }

    @Test
    fun cumulativeReturnCostRejectsInvalidOrNegativeInputs() {
        assertThrows(IllegalArgumentException::class.java) {
            allocateCumulativeReturnCost(-1L, 2.0, 0.0, 1.0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            allocateCumulativeReturnCost(100L, 0.0, 0.0, 1.0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            allocateCumulativeReturnCost(100L, 2.0, Double.NaN, 1.0)
        }
    }

    @Test
    fun purchaseCostAllocationDistributesInvoiceDiscountAndNonRecoverableTaxExactly() {
        val result = allocatePurchaseInvoiceCosts(
            lineAmountsAfterLineDiscount = listOf(100L, 200L, 300L),
            invoiceDiscountAmount = 100L,
            taxAmount = 50L,
            purchaseTaxRecoverable = false
        )
        assertEquals(listOf(17L, 33L, 50L), result.invoiceDiscountByLine)
        assertEquals(listOf(8L, 17L, 25L), result.nonRecoverableTaxByLine)
        assertEquals(listOf(91L, 184L, 275L), result.lineCosts)
        assertEquals(550L, result.totalCost)
    }

    @Test
    fun recoverablePurchaseTaxIsExcludedFromInventoryCost() {
        val result = allocatePurchaseInvoiceCosts(
            lineAmountsAfterLineDiscount = listOf(100L, 200L),
            invoiceDiscountAmount = 30L,
            taxAmount = 27L,
            purchaseTaxRecoverable = true
        )
        assertEquals(listOf(10L, 20L), result.invoiceDiscountByLine)
        assertEquals(listOf(0L, 0L), result.nonRecoverableTaxByLine)
        assertEquals(listOf(90L, 180L), result.lineCosts)
        assertEquals(270L, result.totalCost)
    }

    @Test
    fun largestRemainderUsesStableLineOrderForEqualFractions() {
        val result = allocatePurchaseInvoiceCosts(
            lineAmountsAfterLineDiscount = listOf(1L, 1L, 1L),
            invoiceDiscountAmount = 2L,
            taxAmount = 0L,
            purchaseTaxRecoverable = null
        )
        assertEquals(listOf(1L, 1L, 0L), result.invoiceDiscountByLine)
        assertEquals(listOf(0L, 0L, 1L), result.lineCosts)
    }

    @Test
    fun purchaseCostAllocationPreservesPrecisionForAmountsAboveDoubleIntegerRange() {
        val result = allocatePurchaseInvoiceCosts(
            lineAmountsAfterLineDiscount = listOf(9_007_199_254_740_993L, 7L),
            invoiceDiscountAmount = 1L,
            taxAmount = 0L,
            purchaseTaxRecoverable = null
        )
        assertEquals(listOf(1L, 0L), result.invoiceDiscountByLine)
        assertEquals(9_007_199_254_740_999L, result.totalCost)
    }

    @Test
    fun purchaseCostAllocationRejectsUnknownTaxPolicyAndExcessDiscount() {
        assertThrows(IllegalArgumentException::class.java) {
            allocatePurchaseInvoiceCosts(listOf(100L), 0L, 10L, null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            allocatePurchaseInvoiceCosts(listOf(100L), 101L, 0L, null)
        }
    }

}
