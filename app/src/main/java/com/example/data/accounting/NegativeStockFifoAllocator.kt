package com.example.data.accounting

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Pure FIFO allocator for purchase receipts that arrive after a sale created
 * negative stock. It intentionally does not write to Room or mutate invoices.
 *
 * Quantities use BigDecimal internally so fractional units are not lost.
 * Monetary adjustments are rounded cumulatively per shortage layer using HALF_UP,
 * preventing repeated partial receipts from accumulating rounding drift.
 */
object NegativeStockFifoAllocator {

    data class ShortageLayer(
        val id: Long,
        val productId: Long,
        val sourceInvoiceId: Long,
        val sourceInvoiceItemId: Long,
        val createdAt: Long,
        val openQuantity: BigDecimal,
        val provisionalUnitCost: Long,
        /** Exact net cost adjustment already posted for this shortage layer, before rounding. */
        val priorNetExactAdjustment: BigDecimal = BigDecimal.ZERO,
        /** Integer ledger total already posted for this shortage layer, including reversals. */
        val priorNetPostedAdjustment: BigDecimal = BigDecimal.ZERO
    )

    data class PurchaseReceipt(
        val invoiceId: Long,
        val invoiceItemId: Long,
        val productId: Long,
        val createdAt: Long,
        val quantity: BigDecimal,
        val actualUnitCost: Long
    )

    data class Allocation(
        val shortageLayerId: Long,
        val sourceInvoiceId: Long,
        val sourceInvoiceItemId: Long,
        val purchaseInvoiceId: Long,
        val purchaseInvoiceItemId: Long,
        val quantity: BigDecimal,
        val provisionalUnitCost: Long,
        val actualUnitCost: Long,
        /** Positive means cost increased and profit must decrease. */
        val adjustmentAmount: Long
    )

    data class Result(
        val allocations: List<Allocation>,
        val remainingOpenQuantities: Map<Long, BigDecimal>,
        val unallocatedReceiptQuantity: BigDecimal
    )

    /**
     * Returns the incremental ledger amount required to make the posted cumulative
     * adjustment equal HALF_UP(rounding) of the exact net adjustment after a change.
     * postedNetBeforeChange is the sum of all ALLOCATION and REVERSAL entries for
     * the shortage layer. This also repairs legacy rounding drift on the next event.
     */
    fun adjustmentDeltaToReachRoundedTotal(
        exactNetAfterChange: BigDecimal,
        postedNetBeforeChange: BigDecimal
    ): Long {
        val roundedTarget = exactNetAfterChange.setScale(0, RoundingMode.HALF_UP)
        return roundedTarget.subtract(postedNetBeforeChange).longValueExact()
    }

    fun allocate(
        productId: Long,
        layers: List<ShortageLayer>,
        receipt: PurchaseReceipt
    ): Result {
        require(productId > 0L && receipt.productId == productId) {
            "Product identifiers must match and be positive."
        }
        require(receipt.invoiceId > 0L && receipt.invoiceItemId > 0L) {
            "Purchase invoice identifiers must be positive."
        }
        require(receipt.quantity.signum() > 0) { "Receipt quantity must be positive." }
        require(receipt.actualUnitCost >= 0L) { "Actual unit cost cannot be negative." }
        require(layers.map { it.id }.distinct().size == layers.size) {
            "Shortage layer identifiers must be unique."
        }
        require(layers.all {
            it.id > 0L &&
                it.productId == productId &&
                it.sourceInvoiceId > 0L &&
                it.sourceInvoiceItemId > 0L &&
                it.openQuantity.signum() >= 0 &&
                it.provisionalUnitCost >= 0L
        }) { "Shortage layer data is invalid." }

        // Timestamp alone is not a sufficient event order: two invoices can be
        // finalized in the same millisecond. Auto-generated invoice/item IDs provide
        // a deterministic tie-breaker that follows persisted creation order.
        val ordered = layers.sortedWith(
            compareBy<ShortageLayer> { it.createdAt }
                .thenBy { it.sourceInvoiceId }
                .thenBy { it.sourceInvoiceItemId }
                .thenBy { it.id }
        )

        var remainingReceipt = receipt.quantity
        val allocations = mutableListOf<Allocation>()
        val remaining = linkedMapOf<Long, BigDecimal>()

        for (layer in ordered) {
            val open = layer.openQuantity.stripTrailingZeros()
            if (open.signum() == 0) {
                remaining[layer.id] = BigDecimal.ZERO
                continue
            }
            // Compare the complete persisted event key. Equal timestamps are valid
            // when the shortage invoice was created before the purchase invoice.
            val eventOrder = compareValues(layer.createdAt, receipt.createdAt)
                .takeIf { it != 0 }
                ?: compareValues(layer.sourceInvoiceId, receipt.invoiceId).takeIf { it != 0 }
                ?: compareValues(layer.sourceInvoiceItemId, receipt.invoiceItemId)
            if (eventOrder >= 0 || remainingReceipt.signum() == 0) {
                remaining[layer.id] = open
                continue
            }

            val allocated = open.min(remainingReceipt).stripTrailingZeros()
            var priorExactAdjustment = layer.priorNetExactAdjustment
            var priorPostedAdjustment = layer.priorNetPostedAdjustment
            val unitDifference = BigDecimal.valueOf(receipt.actualUnitCost)
                .subtract(BigDecimal.valueOf(layer.provisionalUnitCost))
            val exactAdjustmentAfterAllocation = priorExactAdjustment.add(
                unitDifference.multiply(allocated)
            )
            val adjustment = adjustmentDeltaToReachRoundedTotal(
                exactNetAfterChange = exactAdjustmentAfterAllocation,
                postedNetBeforeChange = priorPostedAdjustment
            )
            priorExactAdjustment = exactAdjustmentAfterAllocation
            priorPostedAdjustment = priorPostedAdjustment.add(BigDecimal.valueOf(adjustment))

            allocations += Allocation(
                shortageLayerId = layer.id,
                sourceInvoiceId = layer.sourceInvoiceId,
                sourceInvoiceItemId = layer.sourceInvoiceItemId,
                purchaseInvoiceId = receipt.invoiceId,
                purchaseInvoiceItemId = receipt.invoiceItemId,
                quantity = allocated,
                provisionalUnitCost = layer.provisionalUnitCost,
                actualUnitCost = receipt.actualUnitCost,
                adjustmentAmount = adjustment
            )
            remainingReceipt = remainingReceipt.subtract(allocated)
            remaining[layer.id] = open.subtract(allocated).stripTrailingZeros()
        }

        // Preserve zero entries for all layers, including those sorted after the
        // final allocation, and return the receipt quantity that remains in stock.
        ordered.forEach { remaining.putIfAbsent(it.id, it.openQuantity.stripTrailingZeros()) }

        return Result(
            allocations = allocations,
            remainingOpenQuantities = remaining,
            unallocatedReceiptQuantity = remainingReceipt.stripTrailingZeros()
        )
    }

    /** Converts legacy Double quantities only after rejecting NaN and infinity. */
    fun quantity(value: Double): BigDecimal {
        require(value.isFinite() && value >= 0.0) {
            "Quantity must be finite and non-negative."
        }
        return BigDecimal.valueOf(value).stripTrailingZeros()
    }
}
