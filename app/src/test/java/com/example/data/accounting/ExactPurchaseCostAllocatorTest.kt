package com.example.data.accounting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class ExactPurchaseCostAllocatorTest {

    private fun line(
        id: Long,
        grossValue: Long,
        quantity: String
    ) = ExactPurchaseCostAllocator.PurchaseLine(
        lineId = id,
        grossLineValue = grossValue,
        quantity = BigDecimal(quantity)
    )

    @Test
    fun invoice_discount_is_distributed_deterministically_and_exact_line_values_reconcile() {
        val lines = listOf(
            line(11L, 100L, "3"),
            line(12L, 100L, "3"),
            line(13L, 100L, "3")
        )

        val result = ExactPurchaseCostAllocator.allocate(lines, invoiceDiscount = 1L)

        assertEquals(
            listOf(
                "0.333333333334",
                "0.333333333333",
                "0.333333333333"
            ),
            result.map { ExactPurchaseCostAllocator.canonicalString(it.allocatedInvoiceDiscountExact) }
        )
        val totalDiscount = result.fold(BigDecimal.ZERO) { total, item ->
            total.add(item.allocatedInvoiceDiscountExact)
        }
        val totalNetValue = result.fold(BigDecimal.ZERO) { total, item ->
            total.add(item.netLineValueExact)
        }
        assertEquals(0, totalDiscount.compareTo(BigDecimal.ONE))
        assertEquals(0, totalNetValue.compareTo(BigDecimal("299")))
    }

    @Test
    fun exact_line_value_is_preserved_when_quantity_does_not_divide_evenly() {
        val result = ExactPurchaseCostAllocator.allocate(
            lines = listOf(line(21L, 100L, "3")),
            invoiceDiscount = 0L
        ).single()

        assertEquals(0, result.netLineValueExact.compareTo(BigDecimal("100")))
        assertEquals(
            "33.333333333333",
            ExactPurchaseCostAllocator.canonicalString(result.unitCostExact)
        )

        // The rounded unit-cost snapshot is not the accounting source of truth.
        // The exact line value is retained separately and must not be reconstructed
        // by multiplying the scale-limited unit cost back by the quantity.
        val reconstructed = result.unitCostExact.multiply(result.quantityExact)
        assertTrue(reconstructed.compareTo(result.netLineValueExact) != 0)
    }

    @Test
    fun fractional_quantity_keeps_exact_net_line_value() {
        val result = ExactPurchaseCostAllocator.allocate(
            lines = listOf(line(31L, 100L, "0.3")),
            invoiceDiscount = 0L
        ).single()

        assertEquals(0, result.netLineValueExact.compareTo(BigDecimal("100")))
        assertEquals(
            "333.333333333333",
            ExactPurchaseCostAllocator.canonicalString(result.unitCostExact)
        )
    }

    @Test
    fun largest_remainder_ties_are_resolved_by_stable_line_id() {
        val lines = listOf(
            line(3L, 100L, "1"),
            line(1L, 100L, "1"),
            line(2L, 100L, "1")
        )

        val first = ExactPurchaseCostAllocator.allocate(lines, invoiceDiscount = 1L)
        val second = ExactPurchaseCostAllocator.allocate(lines, invoiceDiscount = 1L)

        assertEquals(
            first.map { ExactPurchaseCostAllocator.canonicalString(it.allocatedInvoiceDiscountExact) },
            second.map { ExactPurchaseCostAllocator.canonicalString(it.allocatedInvoiceDiscountExact) }
        )
        assertEquals(
            "0.333333333333",
            ExactPurchaseCostAllocator.canonicalString(first.first().allocatedInvoiceDiscountExact)
        )
        assertEquals(listOf(3L, 1L, 2L), first.map { it.lineId })
        assertEquals(
            "0.333333333334",
            ExactPurchaseCostAllocator.canonicalString(first[1].allocatedInvoiceDiscountExact)
        )

        val reordered = ExactPurchaseCostAllocator.allocate(lines.reversed(), invoiceDiscount = 1L)
        val firstById = first.associate { it.lineId to ExactPurchaseCostAllocator.canonicalString(it.allocatedInvoiceDiscountExact) }
        val reorderedById = reordered.associate { it.lineId to ExactPurchaseCostAllocator.canonicalString(it.allocatedInvoiceDiscountExact) }
        assertEquals(firstById, reorderedById)
    }

    @Test
    fun zero_value_lines_are_supported_when_invoice_discount_is_zero() {
        val result = ExactPurchaseCostAllocator.allocate(
            lines = listOf(line(41L, 0L, "2"), line(42L, 0L, "0.5")),
            invoiceDiscount = 0L
        )

        assertEquals(2, result.size)
        assertTrue(result.all { it.netLineValueExact.signum() == 0 })
        assertTrue(result.all { it.unitCostExact.signum() == 0 })
    }

    @Test
    fun empty_invoice_accepts_only_zero_discount() {
        assertTrue(
            ExactPurchaseCostAllocator.allocate(emptyList(), invoiceDiscount = 0L).isEmpty()
        )
        assertThrows(IllegalArgumentException::class.java) {
            ExactPurchaseCostAllocator.allocate(emptyList(), invoiceDiscount = 100L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExactPurchaseCostAllocator.allocate(emptyList(), invoiceDiscount = -1L)
        }
    }

    @Test
    fun very_large_values_use_exact_remainders_without_long_overflow() {
        val max = Long.MAX_VALUE
        val result = ExactPurchaseCostAllocator.allocate(
            lines = listOf(
                line(81L, max, "1"),
                line(82L, max - 1L, "1"),
                line(83L, 1L, "1")
            ),
            invoiceDiscount = max
        )

        val discountTotal = result.fold(BigDecimal.ZERO) { total, item ->
            total.add(item.allocatedInvoiceDiscountExact)
        }
        val netTotal = result.fold(BigDecimal.ZERO) { total, item ->
            total.add(item.netLineValueExact)
        }
        assertEquals(0, discountTotal.compareTo(BigDecimal.valueOf(max)))
        assertEquals(
            0,
            netTotal.compareTo(
                BigDecimal.valueOf(max).multiply(BigDecimal.valueOf(2L))
                    .subtract(BigDecimal.valueOf(max))
            )
        )
    }

    @Test
    fun rejects_discount_larger_than_total_line_value() {
        assertThrows(IllegalArgumentException::class.java) {
            ExactPurchaseCostAllocator.allocate(
                lines = listOf(line(51L, 100L, "1")),
                invoiceDiscount = 101L
            )
        }
    }

    @Test
    fun rejects_negative_discount_and_negative_line_value() {
        assertThrows(IllegalArgumentException::class.java) {
            ExactPurchaseCostAllocator.allocate(
                lines = listOf(line(61L, 100L, "1")),
                invoiceDiscount = -1L
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExactPurchaseCostAllocator.allocate(
                lines = listOf(line(62L, -1L, "1")),
                invoiceDiscount = 0L
            )
        }
    }


    @Test
    fun rejects_duplicate_line_ids() {
        assertThrows(IllegalArgumentException::class.java) {
            ExactPurchaseCostAllocator.allocate(
                lines = listOf(line(91L, 50L, "1"), line(91L, 50L, "1")),
                invoiceDiscount = 1L
            )
        }
    }

    @Test
    fun rejects_zero_or_negative_quantity() {
        assertThrows(IllegalArgumentException::class.java) {
            ExactPurchaseCostAllocator.allocate(
                lines = listOf(line(71L, 100L, "0")),
                invoiceDiscount = 0L
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExactPurchaseCostAllocator.allocate(
                lines = listOf(line(72L, 100L, "-0.5")),
                invoiceDiscount = 0L
            )
        }
    }
}
