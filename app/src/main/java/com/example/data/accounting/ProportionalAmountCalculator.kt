package com.example.data.accounting

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Exact, non-negative proportional amount arithmetic for invoice returns.
 *
 * The previous implementation performed the ratio in Double and then truncated
 * to Long. This keeps the same DOWN policy while avoiding binary floating-point
 * drift at monetary boundaries.
 */
object ProportionalAmountCalculator {

    fun prorateAmount(amount: Long, part: BigDecimal, whole: BigDecimal): Long {
        require(amount >= 0L) { "Amount cannot be negative." }
        require(part.signum() >= 0) { "Proportional part cannot be negative." }
        require(whole.signum() > 0) { "Proportional whole must be positive." }
        require(part <= whole) { "Proportional part cannot exceed the whole." }

        return BigDecimal.valueOf(amount)
            .multiply(part)
            .divide(whole, 0, RoundingMode.DOWN)
            .longValueExact()
    }

    /**
     * Allocate only the incremental amount between two cumulative return points.
     * Using cumulative floors guarantees that split returns sum to the same amount
     * as a single return when the full source quantity/value is returned.
     */
    fun proratedDelta(
        amount: Long,
        previousPart: BigDecimal,
        currentPart: BigDecimal,
        whole: BigDecimal
    ): Long {
        require(previousPart.signum() >= 0) { "Previous part cannot be negative." }
        require(currentPart >= previousPart) { "Current cumulative part cannot be below previous part." }
        require(currentPart <= whole) { "Current cumulative part cannot exceed the whole." }
        return prorateAmount(amount, currentPart, whole) -
            prorateAmount(amount, previousPart, whole)
    }

    fun multiplyQuantityByUnitPriceDown(quantity: Double, unitPrice: Long): Long {
        require(quantity.isFinite() && quantity > 0.0) {
            "Quantity must be finite and positive."
        }
        return multiplyQuantityByUnitPriceDown(BigDecimal.valueOf(quantity), unitPrice)
    }

    fun multiplyQuantityByUnitPriceDown(quantity: BigDecimal, unitPrice: Long): Long {
        require(quantity.signum() >= 0) { "Quantity cannot be negative." }
        require(unitPrice >= 0L) { "Unit price cannot be negative." }

        return quantity
            .multiply(BigDecimal.valueOf(unitPrice))
            .setScale(0, RoundingMode.DOWN)
            .longValueExact()
    }

    fun multiplyQuantityByUnitPriceDelta(
        previousQuantity: BigDecimal,
        currentQuantity: BigDecimal,
        unitPrice: Long
    ): Long {
        require(previousQuantity.signum() >= 0) { "Previous quantity cannot be negative." }
        require(currentQuantity >= previousQuantity) {
            "Current cumulative quantity cannot be below previous quantity."
        }
        return multiplyQuantityByUnitPriceDown(currentQuantity, unitPrice) -
            multiplyQuantityByUnitPriceDown(previousQuantity, unitPrice)
    }
}
