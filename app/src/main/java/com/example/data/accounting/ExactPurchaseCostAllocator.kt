package com.example.data.accounting

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Deterministically allocates a purchase invoice-level discount without losing
 * fractional monetary value when a line quantity does not divide its net value.
 *
 * The exact net line value is the accounting source of truth. The per-unit cost
 * is a scale-limited snapshot for unit-cost calculations and display; multiplying
 * it back by quantity is not guaranteed to reproduce the exact line value.
 *
 * This pure allocator is intentionally separate from Room persistence. It must
 * be connected to the Room 18 exact-cost fields and inventory valuation ledger
 * only after the migration and ledger reconciliation tests are in place.
 */
object ExactPurchaseCostAllocator {

    const val VALUE_SCALE: Int = 12
    private const val DIVISION_GUARD_SCALE: Int = 24

    data class PurchaseLine(
        val lineId: Long,
        val grossLineValue: Long,
        val quantity: BigDecimal
    )

    data class AllocatedLine(
        val lineId: Long,
        val grossLineValueExact: BigDecimal,
        val allocatedInvoiceDiscountExact: BigDecimal,
        val netLineValueExact: BigDecimal,
        val quantityExact: BigDecimal,
        val unitCostExact: BigDecimal
    )

    /**
     * Allocates the invoice discount proportionally by gross line value.
     *
     * Each proportional share is initially truncated to VALUE_SCALE. Remaining
     * smallest-scale units are assigned by largest fractional remainder; equal
     * remainders are resolved by input order. This guarantees deterministic
     * allocation and an exact sum equal to the invoice discount at VALUE_SCALE.
     */
    fun allocate(
        lines: List<PurchaseLine>,
        invoiceDiscount: Long
    ): List<AllocatedLine> {
        if (lines.isEmpty()) return emptyList()

        require(invoiceDiscount >= 0L) {
            "Invoice discount cannot be negative."
        }
        require(lines.all { it.lineId >= 0L }) {
            "Purchase line identifiers cannot be negative."
        }
        require(lines.all { it.grossLineValue >= 0L }) {
            "Purchase line values cannot be negative."
        }
        require(lines.all { it.quantity.signum() > 0 }) {
            "Purchase line quantities must be positive."
        }

        val totalGrossValue = lines.fold(BigDecimal.ZERO) { total, line ->
            total.add(BigDecimal.valueOf(line.grossLineValue))
        }
        val discount = BigDecimal.valueOf(invoiceDiscount)

        require(discount.compareTo(totalGrossValue) <= 0) {
            "Invoice discount cannot exceed the sum of purchase line values."
        }

        if (totalGrossValue.signum() == 0) {
            return lines.map { line ->
                AllocatedLine(
                    lineId = line.lineId,
                    grossLineValueExact = BigDecimal.ZERO.setScale(VALUE_SCALE),
                    allocatedInvoiceDiscountExact = BigDecimal.ZERO.setScale(VALUE_SCALE),
                    netLineValueExact = BigDecimal.ZERO.setScale(VALUE_SCALE),
                    quantityExact = line.quantity,
                    unitCostExact = BigDecimal.ZERO.setScale(VALUE_SCALE)
                )
            }
        }

        val rawDiscountShares = lines.map { line ->
            discount
                .multiply(BigDecimal.valueOf(line.grossLineValue))
                .divide(totalGrossValue, DIVISION_GUARD_SCALE, RoundingMode.HALF_EVEN)
        }
        val allocatedShares = rawDiscountShares.map { share ->
            share.setScale(VALUE_SCALE, RoundingMode.DOWN)
        }.toMutableList()

        val alreadyAllocated = allocatedShares.fold(BigDecimal.ZERO, BigDecimal::add)
        val unallocated = discount.subtract(alreadyAllocated)
            .setScale(VALUE_SCALE, RoundingMode.UNNECESSARY)
        val scaleUnit = BigDecimal.ONE.movePointLeft(VALUE_SCALE)
        val remainingUnits = unallocated.movePointRight(VALUE_SCALE).longValueExact()

        require(remainingUnits >= 0L && remainingUnits <= lines.size.toLong()) {
            "Invoice discount allocation remainder is outside the expected precision range."
        }

        val largestRemainderOrder = lines.indices.sortedWith(
            compareByDescending<Int> { index ->
                rawDiscountShares[index].subtract(allocatedShares[index])
            }.thenBy { it }
        )
        for (rank in 0 until remainingUnits.toInt()) {
            val index = largestRemainderOrder[rank]
            allocatedShares[index] = allocatedShares[index].add(scaleUnit)
        }

        val allocatedTotal = allocatedShares.fold(BigDecimal.ZERO, BigDecimal::add)
        require(allocatedTotal.compareTo(discount) == 0) {
            "Allocated invoice discount does not reconcile to the invoice header."
        }

        return lines.mapIndexed { index, line ->
            val grossValue = BigDecimal.valueOf(line.grossLineValue)
                .setScale(VALUE_SCALE)
            val allocatedDiscount = allocatedShares[index]
            val netLineValue = grossValue.subtract(allocatedDiscount)
            require(netLineValue.signum() >= 0) {
                "Allocated discount made a purchase line value negative."
            }
            val unitCost = netLineValue.divide(
                line.quantity,
                VALUE_SCALE,
                RoundingMode.HALF_EVEN
            )
            AllocatedLine(
                lineId = line.lineId,
                grossLineValueExact = grossValue,
                allocatedInvoiceDiscountExact = allocatedDiscount,
                netLineValueExact = netLineValue,
                quantityExact = line.quantity,
                unitCostExact = unitCost
            )
        }
    }

    /** Stable plain-decimal serialization for future Room/backup fields. */
    fun canonicalString(value: BigDecimal): String =
        value.stripTrailingZeros().toPlainString()
}
