package com.example

import com.example.data.local.InventoryCostBalance
import com.example.data.local.Product
import com.example.ui.viewmodel.calculateInventoryValuation
import org.junit.Assert.assertEquals
import org.junit.Test

class InventoryValuationTest {

    @Test
    fun dashboardUsesCostLedgerAndReportsUnknownLegacyStock() {
        val products = listOf(
            Product(id = 1L, name = "Known", purchasePrice = 9_999L, currentStock = 2.0),
            Product(id = 2L, name = "Unknown layer", purchasePrice = 7_777L, currentStock = 3.0),
            Product(id = 3L, name = "Known shortage", currentStock = -1.0),
            Product(id = 4L, name = "Legacy without ledger", purchasePrice = 5_555L, currentStock = 4.0),
            Product(id = 5L, name = "Service", purchasePrice = 8_888L, currentStock = 10.0, isService = true)
        )
        val balances = listOf(
            InventoryCostBalance(
                productId = 1L, quantity = 2.0, inventoryValue = 250L,
                averageUnitCost = 125L, lastKnownUnitCost = 125L,
                hasKnownUnitCost = true, knownQuantity = 2.0,
                knownInventoryValue = 250L
            ),
            InventoryCostBalance(
                productId = 2L, quantity = 3.0, inventoryValue = 0L,
                averageUnitCost = 0L, lastKnownUnitCost = 0L,
                hasKnownUnitCost = false, unknownQuantity = 3.0
            ),
            InventoryCostBalance(
                productId = 3L, quantity = -1.0, inventoryValue = -40L,
                averageUnitCost = 0L, lastKnownUnitCost = 40L,
                hasKnownUnitCost = true, shortageQuantity = 1.0,
                shortageProvisionalValue = 40L
            ),
            // Orphaned ledger rows and service records must not affect stock valuation.
            InventoryCostBalance(
                productId = 999L, quantity = 100.0, inventoryValue = 900_000L,
                averageUnitCost = 9_000L, lastKnownUnitCost = 9_000L
            )
        )

        val result = calculateInventoryValuation(products, balances)

        assertEquals(210L, result.netBookValue)
        assertEquals(2, result.unknownCostProductCount)
    }

    @Test
    fun zeroStockWithoutCostLedgerIsNotReportedAsUnknownInventory() {
        val result = calculateInventoryValuation(
            products = listOf(Product(id = 10L, currentStock = 0.0)),
            balances = emptyList()
        )

        assertEquals(0L, result.netBookValue)
        assertEquals(0, result.unknownCostProductCount)
    }
}
