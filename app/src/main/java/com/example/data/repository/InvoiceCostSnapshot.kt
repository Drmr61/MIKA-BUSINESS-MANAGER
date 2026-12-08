package com.example.data.repository

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Resolves a line's historical unit-cost snapshot without inventing a value.
 *
 * A return must inherit the source line's cost status exactly (including null).
 * Editing a line must preserve its previously stored cost status.
 * Only a genuinely new line may use an explicitly supplied snapshot.
 */
internal fun resolvePurchaseUnitCostSnapshot(
    isReturnLine: Boolean,
    sourceLineCost: Long?,
    isExistingLine: Boolean,
    previousLineCost: Long?,
    explicitlySuppliedCost: Long?
): Long? = when {
    isReturnLine -> sourceLineCost
    isExistingLine -> previousLineCost
    else -> explicitlySuppliedCost
}

/**
 * Allocates a source invoice line's historical total cost across cumulative
 * partial returns. Each return receives the difference between the rounded
 * cumulative allocation before and after that return. Consequently, the sum
 * of all returns is exactly the original cost, independent of return order
 * or the number of partial returns; the final return absorbs any rounding
 * remainder.
 *
 * The caller must pass the quantity returned on other finalized return
 * invoices (excluding the return currently being saved or edited).
 */
internal fun allocateCumulativeReturnCost(
    originalTotalCost: Long,
    originalQuantity: Double,
    previouslyReturnedQuantity: Double,
    thisReturnQuantity: Double
): Long {
    require(originalTotalCost >= 0L) { "بهای تاریخی ردیف نمی‌تواند منفی باشد." }
    require(originalQuantity.isFinite() && originalQuantity > 0.0) {
        "مقدار ردیف اصلی برای تخصیص بهای برگشت معتبر نیست."
    }
    require(previouslyReturnedQuantity.isFinite() && previouslyReturnedQuantity >= 0.0) {
        "مقدار برگشت‌های قبلی معتبر نیست."
    }
    require(thisReturnQuantity.isFinite() && thisReturnQuantity > 0.0) {
        "مقدار برگشت فعلی باید مثبت و معتبر باشد."
    }

    val epsilon = 1e-9 * maxOf(1.0, originalQuantity)
    require(previouslyReturnedQuantity <= originalQuantity + epsilon) {
        "مقدار برگشت‌های قبلی از مقدار ردیف اصلی بیشتر است."
    }
    val normalizedPrevious = minOf(previouslyReturnedQuantity, originalQuantity)
    val cumulativeRaw = normalizedPrevious + thisReturnQuantity
    require(cumulativeRaw.isFinite() && cumulativeRaw <= originalQuantity + epsilon) {
        "مجموع مقدار برگشتی از مقدار ردیف اصلی بیشتر است."
    }
    val cumulative = minOf(cumulativeRaw, originalQuantity)

    val original = BigDecimal.valueOf(originalQuantity)
    val previous = BigDecimal.valueOf(normalizedPrevious)
    val currentCumulative = BigDecimal.valueOf(cumulative)

    fun roundedAllocation(quantity: BigDecimal): Long =
        BigDecimal.valueOf(originalTotalCost)
            .multiply(quantity)
            .divide(original, 0, RoundingMode.HALF_UP)
            .longValueExact()

    val before = roundedAllocation(previous)
    val after = if (cumulative >= originalQuantity - epsilon) {
        originalTotalCost
    } else {
        roundedAllocation(currentCumulative)
    }
    return Math.subtractExact(after, before)
}
