package com.example.data.accounting

import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

/**
 * Deterministically allocates a purchase invoice-level discount without losing
 * fractional monetary value when a line quantity does not divide its net value.
 *
 * The exact net line value is the accounting source of truth. The per-unit cost
 * is a scale-limited snapshot for unit-cost calculations and display; multiplying
 * it back by quantity is not guaranteed to reproduce the exact line value.
 *
 * The allocator is persisted by finalized purchase invoices in the Room exact-cost
 * snapshot fields. The separate inventory valuation journal integration remains a
 * later stage; this allocator is the source of exact per-line acquisition values.
 */
object ExactPurchaseCostAllocator {

    const val VALUE_SCALE: Int = 12
    private val SCALE_FACTOR: BigInteger = BigInteger.TEN.pow(VALUE_SCALE)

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
     * Shares are calculated as exact integer rational values at VALUE_SCALE.
     * Remaining smallest-scale units are assigned by exact largest remainder;
     * equal remainders are resolved by ascending stable line ID. Duplicate line IDs are rejected. This avoids ranking errors
     * caused by finite-precision decimal division for very large invoice values.
     */
    fun allocate(
        lines: List<PurchaseLine>,
        invoiceDiscount: Long
    ): List<AllocatedLine> {
        require(invoiceDiscount >= 0L) {
            "Invoice discount cannot be negative."
        }
        if (lines.isEmpty()) {
            require(invoiceDiscount == 0L) {
                "An empty purchase invoice cannot have an allocated discount."
            }
            return emptyList()
        }

        require(lines.all { it.lineId >= 0L }) {
            "Purchase line identifiers cannot be negative."
        }
        require(lines.map { it.lineId }.toSet().size == lines.size) {
            "Purchase line identifiers must be unique."
        }
        require(lines.all { it.grossLineValue >= 0L }) {
            "Purchase line values cannot be negative."
        }
        require(lines.all { it.quantity.signum() > 0 }) {
            "Purchase line quantities must be positive."
        }

        val totalGrossValue = lines.fold(BigInteger.ZERO) { total, line ->
            total.add(BigInteger.valueOf(line.grossLineValue))
        }
        val discount = BigInteger.valueOf(invoiceDiscount)

        require(discount <= totalGrossValue) {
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

        val discountUnits = discount.multiply(SCALE_FACTOR)
        val divisionResults = lines.map { line ->
            discountUnits
                .multiply(BigInteger.valueOf(line.grossLineValue))
                .divideAndRemainder(totalGrossValue)
        }
        val allocatedUnits = divisionResults.map { it[0] }.toMutableList()
        val allocatedUnitTotal = allocatedUnits.fold(BigInteger.ZERO, BigInteger::add)
        val remainingUnits = discountUnits.subtract(allocatedUnitTotal)

        require(
            remainingUnits.signum() >= 0 &&
                remainingUnits < BigInteger.valueOf(lines.size.toLong())
        ) {
            "Invoice discount allocation remainder is outside the expected precision range."
        }

        val largestRemainderOrder = lines.indices.sortedWith(
            compareByDescending<Int> { index -> divisionResults[index][1] }
                .thenBy { index -> lines[index].lineId }
        )
        for (rank in 0 until remainingUnits.toInt()) {
            val index = largestRemainderOrder[rank]
            allocatedUnits[index] = allocatedUnits[index].add(BigInteger.ONE)
        }

        val allocatedTotal = allocatedUnits.fold(BigInteger.ZERO, BigInteger::add)
        require(allocatedTotal == discountUnits) {
            "Allocated invoice discount does not reconcile to the invoice header."
        }

        return lines.mapIndexed { index, line ->
            val grossValue = BigDecimal.valueOf(line.grossLineValue)
                .setScale(VALUE_SCALE)
            val allocatedDiscount = BigDecimal(allocatedUnits[index], VALUE_SCALE)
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
