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

    fun multiplyQuantityByUnitPriceDown(quantity: Double, unitPrice: Long): Long {
        require(quantity.isFinite() && quantity > 0.0) {
            "Quantity must be finite and positive."
        }
        require(unitPrice >= 0L) { "Unit price cannot be negative." }

        return BigDecimal.valueOf(quantity)
            .multiply(BigDecimal.valueOf(unitPrice))
            .setScale(0, RoundingMode.DOWN)
            .longValueExact()
    }
}
