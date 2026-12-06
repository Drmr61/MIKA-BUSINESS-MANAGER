package com.example.data.accounting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.math.BigDecimal

class NegativeStockFifoAllocatorTest {

    private fun layer(
        id: Long,
        itemId: Long,
        at: Long,
        qty: String,
        provisionalCost: Long = 100L
    ) = NegativeStockFifoAllocator.ShortageLayer(
        id = id,
        productId = 7L,
        sourceInvoiceId = 100L + id,
        sourceInvoiceItemId = itemId,
        createdAt = at,
        openQuantity = BigDecimal(qty),
        provisionalUnitCost = provisionalCost
    )

    private fun receipt(
        qty: String,
        actualCost: Long,
        at: Long = 100L
    ) = NegativeStockFifoAllocator.PurchaseReceipt(
        invoiceId = 500L,
        invoiceItemId = 501L,
        productId = 7L,
        createdAt = at,
        quantity = BigDecimal(qty),
        actualUnitCost = actualCost
    )

    @Test
    fun receipt_is_allocated_fifo_and_only_for_covered_quantity() {
        val result = NegativeStockFifoAllocator.allocate(
            productId = 7L,
            layers = listOf(
                layer(2L, 20L, 20L, "3"),
                layer(1L, 10L, 10L, "2")
            ),
            receipt = receipt("4", 150L)
        )

        assertEquals(listOf(1L, 2L), result.allocations.map { it.shortageLayerId })
        assertEquals(listOf("2", "2"), result.allocations.map { it.quantity.toPlainString() })
        assertEquals(100L, result.allocations[0].adjustmentAmount)
        assertEquals(100L, result.allocations[1].adjustmentAmount)
        assertEquals("0", result.remainingOpenQuantities[1L]!!.toPlainString())
        assertEquals("1", result.remainingOpenQuantities[2L]!!.toPlainString())
        assertEquals("0", result.unallocatedReceiptQuantity.toPlainString())
    }

    @Test
    fun receipt_exceeding_shortage_returns_surplus_to_positive_inventory() {
        val result = NegativeStockFifoAllocator.allocate(
            7L,
            listOf(layer(1L, 10L, 10L, "3")),
            receipt("5", 120L)
        )

        assertEquals("3", result.allocations.single().quantity.toPlainString())
        assertEquals("2", result.unallocatedReceiptQuantity.toPlainString())
    }

    @Test
    fun partial_receipt_keeps_remaining_shortage_open() {
        val result = NegativeStockFifoAllocator.allocate(
            7L,
            listOf(layer(1L, 10L, 10L, "5")),
            receipt("2", 150L)
        )

        assertEquals("3", result.remainingOpenQuantities[1L]!!.toPlainString())
        assertEquals("0", result.unallocatedReceiptQuantity.toPlainString())
    }

    @Test
    fun receipt_does_not_cover_shortage_created_after_receipt() {
        val result = NegativeStockFifoAllocator.allocate(
            7L,
            listOf(layer(1L, 10L, 200L, "2")),
            receipt("2", 150L, at = 100L)
        )

        assertEquals(0, result.allocations.size)
        assertEquals("2", result.remainingOpenQuantities[1L]!!.toPlainString())
        assertEquals("2", result.unallocatedReceiptQuantity.toPlainString())
    }

    @Test
    fun cheaper_purchase_produces_negative_cost_adjustment() {
        val result = NegativeStockFifoAllocator.allocate(
            7L,
            listOf(layer(1L, 10L, 10L, "2", provisionalCost = 150L)),
            receipt("2", 100L)
        )

        assertEquals(-100L, result.allocations.single().adjustmentAmount)
    }

    @Test
    fun fractional_quantity_uses_decimal_arithmetic_and_half_up_money_rounding() {
        val result = NegativeStockFifoAllocator.allocate(
            7L,
            listOf(layer(1L, 10L, 10L, "0.5", provisionalCost = 100L)),
            receipt("0.5", 101L)
        )

        assertEquals(1L, result.allocations.single().adjustmentAmount)
        assertEquals("0", result.unallocatedReceiptQuantity.toPlainString())
    }

    @Test
    fun equal_timestamps_use_persisted_invoice_order_to_resolve_event_sequence() {
        val result = NegativeStockFifoAllocator.allocate(
            7L,
            listOf(
                layer(1L, 10L, 100L, "2").copy(sourceInvoiceId = 40L),
                layer(2L, 20L, 100L, "3").copy(sourceInvoiceId = 60L)
            ),
            receipt("4", 150L, at = 100L).copy(invoiceId = 50L)
        )

        // Invoice 40 predates purchase invoice 50; invoice 60 does not.
        assertEquals(listOf(1L), result.allocations.map { it.shortageLayerId })
        assertEquals("2", result.allocations.single().quantity.toPlainString())
        assertEquals("3", result.remainingOpenQuantities[2L]!!.toPlainString())
        assertEquals("2", result.unallocatedReceiptQuantity.toPlainString())
    }

    @Test
    fun rejects_duplicate_layer_ids() {
        assertThrows(IllegalArgumentException::class.java) {
            NegativeStockFifoAllocator.allocate(
                7L,
                listOf(
                    layer(1L, 10L, 10L, "1"),
                    layer(1L, 11L, 11L, "1")
                ),
                receipt("2", 100L)
            )
        }
    }

    @Test
    fun rejects_non_finite_legacy_quantities() {
        assertThrows(IllegalArgumentException::class.java) {
            NegativeStockFifoAllocator.quantity(Double.NaN)
        }
        assertThrows(IllegalArgumentException::class.java) {
            NegativeStockFifoAllocator.quantity(Double.POSITIVE_INFINITY)
        }
    }

    @Test
    fun repeated_partial_receipts_carry_rounding_remainder_per_shortage_layer() {
        val first = NegativeStockFifoAllocator.allocate(
            productId = 7L,
            layers = listOf(layer(1L, 10L, 10L, "5")),
            receipt = receipt("2.5", 101L, at = 100L)
        )
        assertEquals(3L, first.allocations.single().adjustmentAmount)
        assertEquals("2.5", first.remainingOpenQuantities[1L]!!.toPlainString())

        val second = NegativeStockFifoAllocator.allocate(
            productId = 7L,
            layers = listOf(
                layer(1L, 10L, 10L, "2.5").copy(
                    priorNetExactAdjustment = BigDecimal("2.5"),
                    priorNetPostedAdjustment = BigDecimal("3")
                )
            ),
            receipt = receipt("2.5", 101L, at = 200L)
        )
        assertEquals(2L, second.allocations.single().adjustmentAmount)
        assertEquals(
            5L,
            first.allocations.sumOf { it.adjustmentAmount } +
                second.allocations.sumOf { it.adjustmentAmount }
        )
        assertEquals(
            5L,
            NegativeStockFifoAllocator.adjustmentDeltaToReachRoundedTotal(
                exactNetAfterChange = BigDecimal("5.0"),
                postedNetBeforeChange = BigDecimal.ZERO
            )
        )
    }

    @Test
    fun partial_return_reversal_carries_rounding_remainder_across_allocations() {
        // Two separate 2.5-unit receipts each have an exact 2.5-unit cost delta.
        // The cumulative layer adjustment is 5, not 3 + 3 = 6.
        val firstAdjustment = 3L
        val secondAdjustment = 2L
        val postedBeforeReturn = BigDecimal.valueOf(firstAdjustment + secondAdjustment)
        val exactBeforeReturn = BigDecimal("5.0")

        // Return one unit from the latest receipt: exact remaining delta is 4.
        val firstReversal = NegativeStockFifoAllocator.adjustmentDeltaToReachRoundedTotal(
            exactNetAfterChange = exactBeforeReturn.subtract(BigDecimal("1.0")),
            postedNetBeforeChange = postedBeforeReturn
        )
        assertEquals(-1L, firstReversal)
        val postedAfterFirstReturn = postedBeforeReturn.add(BigDecimal.valueOf(firstReversal))

        // Return another 1.5 units from that same receipt: remaining delta is 2.5,
        // which rounds to 3; the second reversal therefore contributes -1.
        val secondReversal = NegativeStockFifoAllocator.adjustmentDeltaToReachRoundedTotal(
            exactNetAfterChange = BigDecimal("2.5"),
            postedNetBeforeChange = postedAfterFirstReturn
        )
        assertEquals(-1L, secondReversal)
        val postedAfterSecondReturn = postedAfterFirstReturn.add(BigDecimal.valueOf(secondReversal))
        assertEquals(BigDecimal("3"), postedAfterSecondReturn)

        // Returning the remaining 2.5 units removes the final adjustment exactly.
        val finalReversal = NegativeStockFifoAllocator.adjustmentDeltaToReachRoundedTotal(
            exactNetAfterChange = BigDecimal.ZERO,
            postedNetBeforeChange = postedAfterSecondReturn
        )
        assertEquals(-3L, finalReversal)
        assertEquals(
            BigDecimal.ZERO,
            postedAfterSecondReturn.add(BigDecimal.valueOf(finalReversal))
        )
    }

    @Test
    fun cumulative_rounding_is_symmetric_for_cheaper_purchase_receipts() {
        val first = NegativeStockFifoAllocator.allocate(
            productId = 7L,
            layers = listOf(layer(1L, 10L, 10L, "5", provisionalCost = 101L)),
            receipt = receipt("2.5", 100L, at = 100L)
        )
        val second = NegativeStockFifoAllocator.allocate(
            productId = 7L,
            layers = listOf(
                layer(1L, 10L, 10L, "2.5", provisionalCost = 101L).copy(
                    priorNetExactAdjustment = BigDecimal("-2.5"),
                    priorNetPostedAdjustment = BigDecimal("-3")
                )
            ),
            receipt = receipt("2.5", 100L, at = 200L)
        )
        assertEquals(-3L, first.allocations.single().adjustmentAmount)
        assertEquals(-2L, second.allocations.single().adjustmentAmount)
        assertEquals(-5L, first.allocations.single().adjustmentAmount + second.allocations.single().adjustmentAmount)
    }



    @Test
    fun one_purchase_receipt_keeps_rounding_carries_independent_per_shortage_layer() {
        val result = NegativeStockFifoAllocator.allocate(
            productId = 7L,
            layers = listOf(
                layer(1L, 10L, 10L, "0.5", provisionalCost = 100L),
                layer(2L, 20L, 20L, "0.5", provisionalCost = 100L)
            ),
            receipt = receipt("1", 101L, at = 100L)
        )

        assertEquals(listOf(1L, 2L), result.allocations.map { it.shortageLayerId })
        assertEquals(listOf(1L, 1L), result.allocations.map { it.adjustmentAmount })
        assertEquals("0", result.unallocatedReceiptQuantity.toPlainString())
    }


}
