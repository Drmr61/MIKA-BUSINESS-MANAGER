package com.example.data.accounting

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Pure BigDecimal calculations for the Room inventory valuation journal.
 *
 * Quantity and money remain decimal values throughout the calculation. The
 * journal's exact line value is authoritative; scale-limited unit costs are
 * used only when a proportional allocation is required.
 */
object InventoryValuationCalculator {
    const val VALUE_SCALE = 12
    private val ZERO = BigDecimal.ZERO

    data class State(
        val quantity: BigDecimal,
        val value: BigDecimal
    )

    data class Posting(
        val quantityDelta: BigDecimal,
        val valueDelta: BigDecimal,
        val costOfGoodsSoldDelta: BigDecimal,
        val otherExpenseDelta: BigDecimal,
        val resultingQuantity: BigDecimal,
        val resultingValue: BigDecimal
    )

    data class FifoCoverage(
        val quantity: BigDecimal,
        val provisionalUnitCost: BigDecimal
    )

    data class FifoAdjustment(
        val quantity: BigDecimal,
        val actualCost: BigDecimal,
        val provisionalCost: BigDecimal,
        val costOfGoodsSoldDelta: BigDecimal
    )

    data class PurchaseReceiptResult(
        val posting: Posting,
        val fifoAdjustments: List<FifoAdjustment>
    )

    fun sale(
        state: State,
        soldQuantity: BigDecimal,
        provisionalUnitCost: BigDecimal
    ): Posting {
        require(soldQuantity.signum() > 0) { "Sold quantity must be positive." }
        require(state.value.signum() >= 0 && provisionalUnitCost.signum() >= 0) {
            "Inventory value and provisional cost cannot be negative."
        }
        require(state.quantity.signum() >= 0 || state.value.signum() == 0) {
            "Negative physical stock cannot carry a positive inventory asset value."
        }

        val availableStock = state.quantity.max(ZERO)
        val quantityIssuedFromAsset = soldQuantity.min(availableStock)
        val assetCost = when {
            quantityIssuedFromAsset.signum() == 0 -> ZERO
            quantityIssuedFromAsset.compareTo(availableStock) == 0 -> state.value
            else -> state.value.multiply(quantityIssuedFromAsset)
                .divide(availableStock, VALUE_SCALE, RoundingMode.HALF_EVEN)
        }
        val shortageQuantity = soldQuantity.subtract(quantityIssuedFromAsset)
        val provisionalShortageCost = shortageQuantity.multiply(provisionalUnitCost)
        val cogs = assetCost.add(provisionalShortageCost)
        val resultingValue = state.value.subtract(assetCost)
        require(resultingValue.signum() >= 0) {
            "Sale issue would make inventory asset value negative."
        }

        return Posting(
            quantityDelta = soldQuantity.negate(),
            valueDelta = assetCost.negate(),
            costOfGoodsSoldDelta = cogs,
            otherExpenseDelta = ZERO,
            resultingQuantity = state.quantity.subtract(soldQuantity),
            resultingValue = resultingValue
        )
    }

    /**
     * Posts a purchase receipt after the existing FIFO allocator has identified
     * the exact portions that cover earlier negative-stock layers.
     *
     * The purchase line's exact net value is split cumulatively between covered
     * shortage quantity (cost adjustment) and remaining positive stock (asset).
     * The final covered allocation receives the rounding residue so the complete
     * receipt always reconciles to the source line's exact net value.
     */
    fun purchaseReceipt(
        state: State,
        receiptQuantity: BigDecimal,
        exactLineNetValue: BigDecimal,
        fifoCoverage: List<FifoCoverage>
    ): PurchaseReceiptResult {
        require(receiptQuantity.signum() > 0) { "Receipt quantity must be positive." }
        require(exactLineNetValue.signum() >= 0 && state.value.signum() >= 0) {
            "Purchase line value and inventory asset value cannot be negative."
        }
        require(state.quantity.signum() >= 0 || state.value.signum() == 0) {
            "Negative physical stock cannot carry a positive inventory asset value."
        }
        require(fifoCoverage.all {
            it.quantity.signum() > 0 && it.provisionalUnitCost.signum() >= 0
        }) { "FIFO coverage quantities and provisional costs must be valid." }

        val totalCovered = fifoCoverage.fold(ZERO) { total, row -> total.add(row.quantity) }
        require(totalCovered <= receiptQuantity) {
            "FIFO coverage cannot exceed the purchase receipt quantity."
        }
        val expectedCoverage = if (state.quantity.signum() < 0) {
            receiptQuantity.min(state.quantity.negate())
        } else ZERO
        require(totalCovered.compareTo(expectedCoverage) == 0) {
            "FIFO coverage does not reconcile with the negative physical stock balance."
        }

        var cumulativeCovered = ZERO
        var cumulativeActualCost = ZERO
        val adjustments = fifoCoverage.map { coverage ->
            val previousCost = cumulativeActualCost
            cumulativeCovered = cumulativeCovered.add(coverage.quantity)
            cumulativeActualCost = if (cumulativeCovered.compareTo(receiptQuantity) == 0) {
                exactLineNetValue
            } else {
                exactLineNetValue.multiply(cumulativeCovered)
                    .divide(receiptQuantity, VALUE_SCALE, RoundingMode.HALF_EVEN)
            }
            val actualCost = cumulativeActualCost.subtract(previousCost)
            val provisionalCost = coverage.quantity.multiply(coverage.provisionalUnitCost)
            FifoAdjustment(
                quantity = coverage.quantity,
                actualCost = actualCost,
                provisionalCost = provisionalCost,
                costOfGoodsSoldDelta = actualCost.subtract(provisionalCost)
            )
        }

        val remainingAssetValue = exactLineNetValue.subtract(cumulativeActualCost)
        require(remainingAssetValue.signum() >= 0) {
            "Allocated FIFO cost exceeds the purchase line's exact net value."
        }
        val resultingValue = state.value.add(remainingAssetValue)
        return PurchaseReceiptResult(
            posting = Posting(
                quantityDelta = receiptQuantity,
                valueDelta = remainingAssetValue,
                costOfGoodsSoldDelta = ZERO,
                otherExpenseDelta = ZERO,
                resultingQuantity = state.quantity.add(receiptQuantity),
                resultingValue = resultingValue
            ),
            fifoAdjustments = adjustments
        )
    }

    fun salesReturn(
        state: State,
        returnedQuantity: BigDecimal,
        inventoryAssetIncrease: BigDecimal,
        baseCostOfGoodsSoldReversal: BigDecimal
    ): Posting {
        require(returnedQuantity.signum() > 0 &&
            inventoryAssetIncrease.signum() >= 0 &&
            baseCostOfGoodsSoldReversal.signum() >= 0
        ) { "Sales return quantity and cost amounts must be valid." }
        val resultingValue = state.value.add(inventoryAssetIncrease)
        require(resultingValue.signum() >= 0) {
            "Sales return cannot create a negative inventory asset value."
        }
        return Posting(
            quantityDelta = returnedQuantity,
            valueDelta = inventoryAssetIncrease,
            costOfGoodsSoldDelta = baseCostOfGoodsSoldReversal.negate(),
            otherExpenseDelta = ZERO,
            resultingQuantity = state.quantity.add(returnedQuantity),
            resultingValue = resultingValue
        )
    }

    fun purchaseReturn(
        state: State,
        returnedQuantity: BigDecimal,
        historicalReturnedCost: BigDecimal
    ): Posting {
        require(returnedQuantity.signum() > 0 && historicalReturnedCost.signum() >= 0) {
            "Purchase return quantity and historical cost must be valid."
        }
        require(state.quantity.signum() >= 0 && returnedQuantity <= state.quantity) {
            "Purchase return cannot exceed positive physical stock."
        }
        val rawResultingValue = state.value.subtract(historicalReturnedCost)
        require(rawResultingValue.signum() >= 0) {
            "Purchase return would make inventory asset value negative."
        }
        val resultingQuantity = state.quantity.subtract(returnedQuantity)
        val closesAllStock = resultingQuantity.signum() == 0
        if (closesAllStock) {
            require(rawResultingValue.setScale(0, RoundingMode.HALF_UP).signum() == 0) {
                "A zero-quantity inventory balance cannot retain a material residual asset value."
            }
        }
        // The legacy moving-average workflow accepts only a sub-unit rounding
        // residue when stock reaches zero. Keep the journal balanced by removing
        // the full remaining asset and recording that residue as a rounding loss.
        val valueDelta = if (closesAllStock) state.value.negate() else historicalReturnedCost.negate()
        val roundingVariance = if (closesAllStock) rawResultingValue else ZERO
        return Posting(
            quantityDelta = returnedQuantity.negate(),
            valueDelta = valueDelta,
            costOfGoodsSoldDelta = ZERO,
            otherExpenseDelta = roundingVariance,
            resultingQuantity = resultingQuantity,
            resultingValue = if (closesAllStock) ZERO else rawResultingValue
        )
    }

    /**
     * A manual outflow is not silently classified as COGS. Only an explicit
     * write-off records an operating expense; an unclassified outflow reduces the
     * inventory asset and must be marked NEEDS_REVIEW by the posting layer.
     */
    fun manualAdjustment(
        state: State,
        quantityDelta: BigDecimal,
        unitCost: BigDecimal,
        isWriteOff: Boolean
    ): Posting {
        require(quantityDelta.signum() != 0 && unitCost.signum() >= 0) {
            "Manual stock adjustment and unit cost must be valid."
        }
        require(state.quantity.signum() >= 0 && state.value.signum() >= 0) {
            "Manual stock adjustment requires a non-negative inventory state."
        }

        if (quantityDelta.signum() > 0) {
            val valueIncrease = quantityDelta.multiply(unitCost)
            return Posting(
                quantityDelta = quantityDelta,
                valueDelta = valueIncrease,
                costOfGoodsSoldDelta = ZERO,
                otherExpenseDelta = ZERO,
                resultingQuantity = state.quantity.add(quantityDelta),
                resultingValue = state.value.add(valueIncrease)
            )
        }

        val outflowQuantity = quantityDelta.negate()
        require(outflowQuantity <= state.quantity) {
            "Manual stock outflow cannot exceed positive physical stock."
        }
        val removedValue = when {
            outflowQuantity.compareTo(state.quantity) == 0 -> state.value
            state.quantity.signum() == 0 -> ZERO
            else -> state.value.multiply(outflowQuantity)
                .divide(state.quantity, VALUE_SCALE, RoundingMode.HALF_EVEN)
        }
        return Posting(
            quantityDelta = quantityDelta,
            valueDelta = removedValue.negate(),
            costOfGoodsSoldDelta = ZERO,
            otherExpenseDelta = if (isWriteOff) removedValue else ZERO,
            resultingQuantity = state.quantity.subtract(outflowQuantity),
            resultingValue = state.value.subtract(removedValue)
        )
    }

    fun canonical(value: BigDecimal): String {
        val normalized = value.stripTrailingZeros()
        return if (normalized.compareTo(ZERO) == 0) "0" else normalized.toPlainString()
    }
}
