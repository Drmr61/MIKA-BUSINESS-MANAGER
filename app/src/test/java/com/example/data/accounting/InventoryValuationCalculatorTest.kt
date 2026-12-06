package com.example.data.accounting

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class InventoryValuationCalculatorTest {
    private fun d(value: String) = BigDecimal(value)

    // BigDecimal.equals compares scale as well as numeric value. These tests
    // specify accounting amounts, so compare their numeric value explicitly.
    private fun assertDecimalEquals(expected: BigDecimal, actual: BigDecimal) {
        assertEquals(0, expected.compareTo(actual))
    }

    @Test
    fun sale_consumes_positive_inventory_at_its_moving_average_value() {
        val result = InventoryValuationCalculator.sale(
            state = InventoryValuationCalculator.State(d("5"), d("50")),
            soldQuantity = d("2"),
            provisionalUnitCost = d("10")
        )
        assertDecimalEquals(d("-2"), result.quantityDelta)
        assertDecimalEquals(d("-20"), result.valueDelta)
        assertDecimalEquals(d("20"), result.costOfGoodsSoldDelta)
        assertDecimalEquals(d("3"), result.resultingQuantity)
        assertDecimalEquals(d("30"), result.resultingValue)
    }

    @Test
    fun sale_crossing_zero_separates_asset_cost_from_provisional_shortage_cost() {
        val result = InventoryValuationCalculator.sale(
            state = InventoryValuationCalculator.State(d("1"), d("12")),
            soldQuantity = d("2.5"),
            provisionalUnitCost = d("10")
        )
        assertDecimalEquals(d("-12"), result.valueDelta)
        assertDecimalEquals(d("27"), result.costOfGoodsSoldDelta)
        assertDecimalEquals(d("-1.5"), result.resultingQuantity)
        assertDecimalEquals(d("0"), result.resultingValue)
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
        assertDecimalEquals(d("3"), result.posting.resultingQuantity)
        assertDecimalEquals(d("90"), result.posting.valueDelta)
        assertDecimalEquals(d("90"), result.posting.resultingValue)
        assertDecimalEquals(d("40"), result.fifoAdjustments.single().costOfGoodsSoldDelta)
        assertDecimalEquals(d("60"), result.fifoAdjustments.single().actualCost)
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
        assertDecimalEquals(d("33.333333333333"), adjustments[0].actualCost)
        assertDecimalEquals(d("33.333333333334"), adjustments[1].actualCost)
        assertDecimalEquals(d("33.333333333333"), result.posting.valueDelta)
        assertDecimalEquals(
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
        assertDecimalEquals(d("-1"), result.quantityDelta)
        assertDecimalEquals(d("-40"), result.valueDelta)
        assertDecimalEquals(d("4"), result.resultingQuantity)
        assertDecimalEquals(d("160"), result.resultingValue)
        assertDecimalEquals(d("0"), result.costOfGoodsSoldDelta)
    }

    @Test
    fun manual_write_off_posts_inventory_credit_and_non_cash_expense() {
        val result = InventoryValuationCalculator.manualAdjustment(
            state = InventoryValuationCalculator.State(d("3"), d("90")),
            quantityDelta = d("-1"),
            unitCost = d("30"),
            isWriteOff = true
        )
        assertDecimalEquals(d("-30"), result.valueDelta)
        assertDecimalEquals(d("30"), result.otherExpenseDelta)
        assertDecimalEquals(d("0"), result.costOfGoodsSoldDelta)
        assertDecimalEquals(d("2"), result.resultingQuantity)
        assertDecimalEquals(d("60"), result.resultingValue)
    }

    @Test
    fun unclassified_manual_outflow_is_not_silently_recorded_as_expense_or_cogs() {
        val result = InventoryValuationCalculator.manualAdjustment(
            state = InventoryValuationCalculator.State(d("3"), d("90")),
            quantityDelta = d("-1"),
            unitCost = d("30"),
            isWriteOff = false
        )
        assertDecimalEquals(d("-30"), result.valueDelta)
        assertDecimalEquals(d("0"), result.otherExpenseDelta)
        assertDecimalEquals(d("0"), result.costOfGoodsSoldDelta)
    }

    @Test
    fun sales_return_reverses_cogs_but_only_adds_the_positive_stock_portion_to_assets() {
        val result = InventoryValuationCalculator.salesReturn(
            state = InventoryValuationCalculator.State(d("-2"), d("0")),
            returnedQuantity = d("3"),
            inventoryAssetIncrease = d("10"),
            baseCostOfGoodsSoldReversal = d("30")
        )
        assertDecimalEquals(d("3"), result.quantityDelta)
        assertDecimalEquals(d("10"), result.valueDelta)
        assertDecimalEquals(d("-30"), result.costOfGoodsSoldDelta)
        assertDecimalEquals(d("1"), result.resultingQuantity)
        assertDecimalEquals(d("10"), result.resultingValue)
    }

    @Test
    fun purchase_return_records_a_sub_unit_zero_stock_rounding_variance() {
        val result = InventoryValuationCalculator.purchaseReturn(
            state = InventoryValuationCalculator.State(d("1"), d("100.2")),
            returnedQuantity = d("1"),
            historicalReturnedCost = d("100")
        )
        assertDecimalEquals(d("-100.2"), result.valueDelta)
        assertDecimalEquals(d("0.2"), result.otherExpenseDelta)
        assertDecimalEquals(d("0"), result.resultingQuantity)
        assertDecimalEquals(d("0"), result.resultingValue)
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
