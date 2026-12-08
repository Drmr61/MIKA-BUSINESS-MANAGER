package com.example

import com.example.data.repository.allocateCumulativeReturnCost
import com.example.data.repository.resolvePurchaseUnitCostSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class InvoiceCostSnapshotTest {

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
}
