package com.example

import com.example.data.repository.resolvePurchaseUnitCostSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InvoiceCostSnapshotTest {

    @Test
    fun returnLinePreservesUnknownSourceCostInsteadOfInventingOne() {
        assertNull(
            resolvePurchaseUnitCostSnapshot(
                isReturnLine = true,
                sourceLineCost = null,
                isExistingLine = false,
                previousLineCost = null,
                explicitlySuppliedCost = 250L
            )
        )
    }

    @Test
    fun returnLineInheritsKnownHistoricalSourceCost() {
        assertEquals(
            175L,
            resolvePurchaseUnitCostSnapshot(
                isReturnLine = true,
                sourceLineCost = 175L,
                isExistingLine = false,
                previousLineCost = 220L,
                explicitlySuppliedCost = 250L
            )
        )
    }

    @Test
    fun editingExistingLinePreservesUnknownHistoricalCost() {
        assertNull(
            resolvePurchaseUnitCostSnapshot(
                isReturnLine = false,
                sourceLineCost = null,
                isExistingLine = true,
                previousLineCost = null,
                explicitlySuppliedCost = 250L
            )
        )
    }

    @Test
    fun newLineUsesOnlyExplicitlySuppliedCostSnapshot() {
        assertEquals(
            190L,
            resolvePurchaseUnitCostSnapshot(
                isReturnLine = false,
                sourceLineCost = null,
                isExistingLine = false,
                previousLineCost = null,
                explicitlySuppliedCost = 190L
            )
        )
        assertNull(
            resolvePurchaseUnitCostSnapshot(
                isReturnLine = false,
                sourceLineCost = null,
                isExistingLine = false,
                previousLineCost = null,
                explicitlySuppliedCost = null
            )
        )
    }
}
