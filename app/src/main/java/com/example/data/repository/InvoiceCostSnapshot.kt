package com.example.data.repository

import java.math.BigDecimal
import java.math.BigInteger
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
 * Converts a historical unit-cost snapshot and quantity to an exact integer
 * line cost. The rounding rule matches the existing inventory-costing path:
 * fractional minor units are truncated toward zero. Overflow is rejected.
 */
internal fun totalCostFromUnitSnapshot(unitCost: Long, quantity: Double): Long {
    require(unitCost >= 0L && quantity.isFinite() && quantity > 0.0) {
        "بهای واحد یا مقدار تاریخی برای محاسبه بهای کل معتبر نیست."
    }
    return BigDecimal.valueOf(unitCost)
        .multiply(BigDecimal.valueOf(quantity))
        .setScale(0, RoundingMode.DOWN)
        .longValueExact()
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


/**
 * Deterministic allocation of invoice-level discount and non-recoverable purchase
 * tax to invoice lines. Monetary values use integer minor currency units.
 */
internal data class PurchaseInvoiceCostAllocation(
    val invoiceDiscountByLine: List<Long>,
    val nonRecoverableTaxByLine: List<Long>,
    val lineCosts: List<Long>
) {
    val totalCost: Long
        get() = lineCosts.fold(0L) { total, lineCost -> Math.addExact(total, lineCost) }
}

/**
 * Allocates invoice-level discount first, proportionally to each line's amount
 * after its own line discount. Non-recoverable tax is then allocated over the
 * remaining taxable bases. Recoverable tax is deliberately excluded from stock
 * cost. Largest-remainder allocation guarantees each allocation sums exactly
 * to its source amount, with stable line-order tie breaking.
 */
internal fun allocatePurchaseInvoiceCosts(
    lineAmountsAfterLineDiscount: List<Long>,
    invoiceDiscountAmount: Long,
    taxAmount: Long,
    purchaseTaxRecoverable: Boolean?
): PurchaseInvoiceCostAllocation {
    require(lineAmountsAfterLineDiscount.isNotEmpty()) {
        "برای تخصیص بهای خرید حداقل یک ردیف لازم است."
    }
    require(lineAmountsAfterLineDiscount.all { it >= 0L }) {
        "مبلغ خالص هر ردیف خرید نمی‌تواند منفی باشد."
    }
    require(invoiceDiscountAmount >= 0L && taxAmount >= 0L) {
        "تخفیف و مالیات فاکتور خرید نمی‌توانند منفی باشند."
    }
    if (taxAmount > 0L) {
        require(purchaseTaxRecoverable != null) {
            "وضعیت قابل استرداد بودن مالیات خرید باید مشخص شود."
        }
    }

    val subtotal = lineAmountsAfterLineDiscount.fold(0L) { total, lineAmount ->
        Math.addExact(total, lineAmount)
    }
    require(invoiceDiscountAmount <= subtotal) {
        "تخفیف کل فاکتور خرید از جمع خالص اقلام بیشتر است."
    }

    val discountAllocation = allocateLargestRemainder(
        amount = invoiceDiscountAmount,
        weights = lineAmountsAfterLineDiscount
    )
    val afterDiscount = lineAmountsAfterLineDiscount.mapIndexed { index, amount ->
        Math.subtractExact(amount, discountAllocation[index])
    }
    val nonRecoverableTax = if (purchaseTaxRecoverable == false && taxAmount > 0L) {
        allocateLargestRemainder(taxAmount, afterDiscount)
    } else {
        List(lineAmountsAfterLineDiscount.size) { 0L }
    }
    val lineCosts = afterDiscount.mapIndexed { index, amount ->
        Math.addExact(amount, nonRecoverableTax[index])
    }

    return PurchaseInvoiceCostAllocation(
        invoiceDiscountByLine = discountAllocation,
        nonRecoverableTaxByLine = nonRecoverableTax,
        lineCosts = lineCosts
    )
}

/** Exact integer apportionment; no floating-point arithmetic is used. */
private fun allocateLargestRemainder(amount: Long, weights: List<Long>): List<Long> {
    require(amount >= 0L && weights.all { it >= 0L })
    if (amount == 0L) return List(weights.size) { 0L }

    val totalWeight = weights.fold(BigInteger.ZERO) { sum, weight ->
        sum.add(BigInteger.valueOf(weight))
    }
    require(totalWeight.signum() > 0) {
        "برای تخصیص مبلغ، حداقل یک ردیف با مبلغ مثبت لازم است."
    }

    val amountBig = BigInteger.valueOf(amount)
    val shares = LongArray(weights.size)
    val remainders = ArrayList<BigInteger>(weights.size)
    var allocated = 0L

    weights.forEachIndexed { index, weight ->
        val numerator = amountBig.multiply(BigInteger.valueOf(weight))
        val division = numerator.divideAndRemainder(totalWeight)
        val floorShare = division[0].longValueExact()
        shares[index] = floorShare
        allocated = Math.addExact(allocated, floorShare)
        remainders += division[1]
    }

    val remainderUnits = Math.subtractExact(amount, allocated)
    require(remainderUnits <= weights.size.toLong()) {
        "باقی‌مانده تخصیص مبلغ از حد معتبر خارج است."
    }
    val priority = weights.indices.sortedWith { left, right ->
        val byRemainder = remainders[right].compareTo(remainders[left])
        if (byRemainder != 0) byRemainder else left.compareTo(right)
    }
    repeat(remainderUnits.toInt()) { offset ->
        val index = priority[offset]
        shares[index] = Math.addExact(shares[index], 1L)
    }
    return shares.toList()
}
