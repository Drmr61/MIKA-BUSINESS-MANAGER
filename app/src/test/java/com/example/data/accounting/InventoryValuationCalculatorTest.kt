package com.example.data.accounting

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class InventoryValuationCalculatorTest {
    private fun d(value: String) = BigDecimal(value)

    @Test
    fun sale_consumes_positive_inventory_at_its_moving_average_value() {
        val result = InventoryValuationCalculator.sale(
            state = InventoryValuationCalculator.State(d("5"), d("50")),
            soldQuantity = d("2"),
            provisionalUnitCost = d("10")
        )
        assertEquals(d("-2"), result.quantityDelta)
        assertEquals(d("-20"), result.valueDelta)
        assertEquals(d("20"), result.costOfGoodsSoldDelta)
        assertEquals(d("3"), result.resultingQuantity)
        assertEquals(d("30"), result.resultingValue)
    }

    @Test
    fun sale_crossing_zero_separates_asset_cost_from_provisional_shortage_cost() {
        val result = InventoryValuationCalculator.sale(
            state = InventoryValuationCalculator.State(d("1"), d("12")),
            soldQuantity = d("2.5"),
            provisionalUnitCost = d("10")
        )
        assertEquals(d("-12"), result.valueDelta)
        assertEquals(d("27"), result.costOfGoodsSoldDelta)
        assertEquals(d("-1.5"), result.resultingQuantity)
        assertEquals(d("0"), result.resultingValue)
    }

    @Test
    fun purchase_receipt_splits_exact_cost_between_fifo_shortage_and_remaining_asset() {
        val result = InventoryValuationCalculator.purchaseReceipt(
            state = InventoryValuationCalculator.State(d("-2"), d("0")),
            receiptQuantity = d("5"),
            exactLineNetValue = d("150"),
            fifoCoverage = listOf(
                InventoryValuationCalculator.FifoCoverage(d("2"), d("10"))
            )
        )
        assertEquals(d("3"), result.posting.resultingQuantity)
        assertEquals(d("90"), result.posting.valueDelta)
        assertEquals(d("90"), result.posting.resultingValue)
        assertEquals(d("40"), result.fifoAdjustments.single().costOfGoodsSoldDelta)
        assertEquals(d("60"), result.fifoAdjustments.single().actualCost)
    }

    @Test
    fun purchase_receipt_allocates_fractional_cost_residue_cumulatively() {
        val result = InventoryValuationCalculator.purchaseReceipt(
            state = InventoryValuationCalculator.State(d("-2"), d("0")),
            receiptQuantity = d("3"),
            exactLineNetValue = d("100"),
            fifoCoverage = listOf(
                InventoryValuationCalculator.FifoCoverage(d("1"), d("10")),
                InventoryValuationCalculator.FifoCoverage(d("1"), d("10"))
            )
        )
        val adjustments = result.fifoAdjustments
        assertEquals(d("33.333333333333"), adjustments[0].actualCost)
        assertEquals(d("33.333333333334"), adjustments[1].actualCost)
        assertEquals(d("33.333333333333"), result.posting.valueDelta)
        assertEquals(
            d("100"),
            adjustments.fold(result.posting.valueDelta) { total, row -> total.add(row.actualCost) }
        )
    }

    @Test
    fun purchase_return_reduces_inventory_at_the_historical_source_cost() {
        val result = InventoryValuationCalculator.purchaseReturn(
            state = InventoryValuationCalculator.State(d("5"), d("200")),
            returnedQuantity = d("1"),
            historicalReturnedCost = d("40")
        )
        assertEquals(d("-1"), result.quantityDelta)
        assertEquals(d("-40"), result.valueDelta)
        assertEquals(d("4"), result.resultingQuantity)
        assertEquals(d("160"), result.resultingValue)
        assertEquals(d("0"), result.costOfGoodsSoldDelta)
    }

    @Test
    fun manual_write_off_posts_inventory_credit_and_non_cash_expense() {
        val result = InventoryValuationCalculator.manualAdjustment(
            state = InventoryValuationCalculator.State(d("3"), d("90")),
            quantityDelta = d("-1"),
            unitCost = d("30"),
            isWriteOff = true
        )
        assertEquals(d("-30"), result.valueDelta)
        assertEquals(d("30"), result.otherExpenseDelta)
        assertEquals(d("0"), result.costOfGoodsSoldDelta)
        assertEquals(d("2"), result.resultingQuantity)
        assertEquals(d("60"), result.resultingValue)
    }

    @Test
    fun unclassified_manual_outflow_is_not_silently_recorded_as_expense_or_cogs() {
        val result = InventoryValuationCalculator.manualAdjustment(
            state = InventoryValuationCalculator.State(d("3"), d("90")),
            quantityDelta = d("-1"),
            unitCost = d("30"),
            isWriteOff = false
        )
        assertEquals(d("-30"), result.valueDelta)
        assertEquals(d("0"), result.otherExpenseDelta)
        assertEquals(d("0"), result.costOfGoodsSoldDelta)
    }

    @Test
    fun sales_return_reverses_cogs_but_only_adds_the_positive_stock_portion_to_assets() {
        val result = InventoryValuationCalculator.salesReturn(
            state = InventoryValuationCalculator.State(d("-2"), d("0")),
            returnedQuantity = d("3"),
            inventoryAssetIncrease = d("10"),
            baseCostOfGoodsSoldReversal = d("30")
        )
        assertEquals(d("3"), result.quantityDelta)
        assertEquals(d("10"), result.valueDelta)
        assertEquals(d("-30"), result.costOfGoodsSoldDelta)
        assertEquals(d("1"), result.resultingQuantity)
        assertEquals(d("10"), result.resultingValue)
    }

    @Test
    fun purchase_return_records_a_sub_unit_zero_stock_rounding_variance() {
        val result = InventoryValuationCalculator.purchaseReturn(
            state = InventoryValuationCalculator.State(d("1"), d("100.2")),
            returnedQuantity = d("1"),
            historicalReturnedCost = d("100")
        )
        assertEquals(d("-100.2"), result.valueDelta)
        assertEquals(d("0.2"), result.otherExpenseDelta)
        assertEquals(d("0"), result.resultingQuantity)
        assertEquals(d("0"), result.resultingValue)
    }

    @Test
    fun rejects_fifo_coverage_that_does_not_match_negative_stock() {
        assertThrows(IllegalArgumentException::class.java) {
            InventoryValuationCalculator.purchaseReceipt(
                state = InventoryValuationCalculator.State(d("-2"), d("0")),
                receiptQuantity = d("5"),
                exactLineNetValue = d("150"),
                fifoCoverage = listOf(
                    InventoryValuationCalculator.FifoCoverage(d("1"), d("10"))
                )
            )
        }
    }

    @Test
    fun rejects_manual_outflow_that_would_make_stock_negative() {
        assertThrows(IllegalArgumentException::class.java) {
            InventoryValuationCalculator.manualAdjustment(
                state = InventoryValuationCalculator.State(d("1"), d("20")),
                quantityDelta = d("-2"),
                unitCost = d("20"),
                isWriteOff = false
            )
        }
    }
}
