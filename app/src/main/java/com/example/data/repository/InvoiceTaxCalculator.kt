package com.example.data.repository

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Safely calculates a draft line amount. Invalid or overflowing user input returns null
 * so a transient edit cannot crash a Compose preview; persistence still uses the strict helper.
 */
internal fun tryCalculateInvoiceLineGrossAmount(quantity: Double, unitPrice: Long): Long? {
    if (!quantity.isFinite() || quantity < 0.0 || unitPrice < 0L) return null
    return try {
        calculateInvoiceLineGrossAmount(quantity, unitPrice)
    } catch (_: ArithmeticException) {
        null
    }
}

/** Calculates quantity × unit price exactly, truncating fractional currency units. */
internal fun calculateInvoiceLineGrossAmount(quantity: Double, unitPrice: Long): Long {
    require(quantity.isFinite() && quantity >= 0.0 && unitPrice >= 0L) {
        "مقدار و قیمت ردیف فاکتور باید معتبر و غیرمنفی باشند."
    }
    return BigDecimal.valueOf(quantity)
        .multiply(BigDecimal.valueOf(unitPrice))
        .setScale(0, RoundingMode.DOWN)
        .longValueExact()
}

/**
 * Formats the best available percentage for legacy invoices that stored only
 * the tax amount. Extra precision avoids the old one-decimal reconstruction loss.
 */
internal fun formatLegacyInvoiceTaxPercent(taxAmount: Long, taxableBase: Long): String {
    require(taxAmount >= 0L && taxableBase > 0L) {
        "مبنای محاسبه نرخ مالیات قدیمی معتبر نیست."
    }
    return BigDecimal.valueOf(taxAmount)
        .multiply(BigDecimal.valueOf(100L))
        .divide(BigDecimal.valueOf(taxableBase), 12, RoundingMode.HALF_UP)
        .stripTrailingZeros()
        .toPlainString()
}

/** Preserve an exact historical amount when the legacy rate was never edited. */
internal fun shouldPreserveLegacyInvoiceTaxAmount(
    originalTaxAmount: Long,
    originalTaxPercent: Double,
    originalTaxableBase: Long,
    currentTaxableBase: Long,
    taxRateInputUnchanged: Boolean
): Boolean = originalTaxAmount > 0L && originalTaxPercent == 0.0 &&
    originalTaxableBase > 0L && currentTaxableBase == originalTaxableBase &&
    taxRateInputUnchanged

/** Validates the arithmetic of an ordinary itemized invoice before ledger effects. */
internal fun validateInvoiceTotals(
    itemAmounts: List<Long>,
    subtotal: Long,
    discountAmount: Long,
    taxAmount: Long,
    finalTotal: Long
) {
    require(itemAmounts.all { it >= 0L }) { "مبلغ ردیف فاکتور نمی‌تواند منفی باشد." }
    require(subtotal >= 0L && discountAmount >= 0L && taxAmount >= 0L) {
        "جمع، تخفیف و مالیات فاکتور باید مقادیر غیرمنفی داشته باشند."
    }
    require(discountAmount <= subtotal) { "تخفیف فاکتور نمی‌تواند از جمع اقلام بیشتر باشد." }
    val itemTotal = itemAmounts.fold(0L, Math::addExact)
    require(itemTotal == subtotal) { "جمع اقلام فاکتور با مبلغ ثبت‌شده جمع فاکتور برابر نیست." }
    val expectedFinalTotal = Math.addExact(Math.subtractExact(subtotal, discountAmount), taxAmount)
    require(finalTotal == expectedFinalTotal) {
        "مبلغ نهایی فاکتور باید برابر جمع اقلام پس از تخفیف به‌علاوه مالیات باشد."
    }
}

/**
 * Checks that a persisted invoice line's discount does not exceed its gross amount
 * and that totalPrice is exactly gross minus discount.
 */
internal fun isInvoiceLineAmountConsistent(
    quantity: Double,
    unitPrice: Long,
    discount: Long,
    totalPrice: Long
): Boolean {
    val gross = tryCalculateInvoiceLineGrossAmount(quantity, unitPrice) ?: return false
    if (discount < 0L || discount > gross) return false
    return totalPrice == gross - discount
}

/** Validates persisted tax fields independently of the invoice UI. */
internal fun validateInvoiceTaxFields(taxAmount: Long, taxPercent: Double) {
    require(taxAmount >= 0L) { "مبلغ مالیات نمی‌تواند منفی باشد." }
    require(taxPercent.isFinite() && taxPercent in 0.0..100.0) {
        "درصد مالیات باید عددی معتبر بین ۰ تا ۱۰۰ باشد."
    }
}

/**
 * Calculates invoice tax with deterministic currency rounding.
 * Tax percentages are entered per invoice and are not tied to business defaults.
 */
internal fun calculateInvoiceTaxAmount(taxableBase: Long, taxPercent: Double): Long {
    require(taxableBase >= 0L) { "مبنای محاسبه مالیات نمی‌تواند منفی باشد." }
    require(taxPercent.isFinite() && taxPercent in 0.0..100.0) {
        "درصد مالیات باید عددی معتبر بین ۰ تا ۱۰۰ باشد."
    }
    return BigDecimal.valueOf(taxableBase)
        .multiply(BigDecimal.valueOf(taxPercent))
        .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP)
        .longValueExact()
}

/**
 * Allocates a source line discount to a partial return using exact decimal
 * arithmetic and truncation, matching the historical integer-discount rule.
 */
internal fun prorateInvoiceLineDiscount(
    sourceDiscountAmount: Long,
    returnedQuantity: Double,
    sourceQuantity: Double
): Long {
    require(sourceDiscountAmount >= 0L && returnedQuantity.isFinite() &&
        sourceQuantity.isFinite() && returnedQuantity >= 0.0 && sourceQuantity > 0.0 &&
        returnedQuantity <= sourceQuantity
    ) { "مبنای تخصیص تخفیف ردیف برگشت معتبر نیست." }
    return BigDecimal.valueOf(sourceDiscountAmount)
        .multiply(BigDecimal.valueOf(returnedQuantity))
        .divide(BigDecimal.valueOf(sourceQuantity), 0, RoundingMode.DOWN)
        .longValueExact()
}

/**
 * Allocates a source invoice discount to a partial return without floating-point
 * precision loss. The result is truncated exactly as in the original rule.
 */
internal fun prorateInvoiceReturnDiscount(
    sourceDiscountAmount: Long,
    returnedSubtotal: Long,
    sourceSubtotal: Long
): Long {
    require(sourceDiscountAmount >= 0L && returnedSubtotal >= 0L &&
        sourceSubtotal > 0L && returnedSubtotal <= sourceSubtotal
    ) { "مبنای تخصیص تخفیف فاکتور برگشت معتبر نیست." }
    return BigDecimal.valueOf(sourceDiscountAmount)
        .multiply(BigDecimal.valueOf(returnedSubtotal))
        .divide(BigDecimal.valueOf(sourceSubtotal), 0, RoundingMode.DOWN)
        .longValueExact()
}

/** Allocates the source invoice's tax proportionally to a return, with stable rounding. */
internal fun prorateInvoiceTaxAmount(
    sourceTaxAmount: Long,
    returnedTaxableBase: Long,
    sourceTaxableBase: Long
): Long {
    require(sourceTaxAmount >= 0L && returnedTaxableBase >= 0L && sourceTaxableBase > 0L)
    return BigDecimal.valueOf(sourceTaxAmount)
        .multiply(BigDecimal.valueOf(returnedTaxableBase))
        .divide(BigDecimal.valueOf(sourceTaxableBase), 0, RoundingMode.HALF_UP)
        .longValueExact()
}


/**
 * Allocates only the incremental tax due for this return, based on the cumulative
 * taxable value already returned from the source invoice. This avoids independent
 * per-return rounding from refunding more or less than the source invoice tax.
 */
internal fun allocateCumulativeInvoiceReturnTaxAmount(
    sourceTaxAmount: Long,
    priorReturnedTaxableBase: Long,
    currentReturnedTaxableBase: Long,
    sourceTaxableBase: Long,
    priorAllocatedTaxAmount: Long
): Long {
    require(sourceTaxAmount >= 0L)
    require(priorReturnedTaxableBase >= 0L && currentReturnedTaxableBase >= 0L)
    require(sourceTaxableBase > 0L && priorAllocatedTaxAmount >= 0L)

    val cumulativeReturnedBase = BigDecimal.valueOf(priorReturnedTaxableBase)
        .add(BigDecimal.valueOf(currentReturnedTaxableBase))
        .min(BigDecimal.valueOf(sourceTaxableBase))
        .longValueExact()
    val cumulativeTarget = prorateInvoiceTaxAmount(
        sourceTaxAmount = sourceTaxAmount,
        returnedTaxableBase = cumulativeReturnedBase,
        sourceTaxableBase = sourceTaxableBase
    )
    val remainingSourceTax = (sourceTaxAmount - priorAllocatedTaxAmount).coerceAtLeast(0L)
    return (cumulativeTarget - priorAllocatedTaxAmount)
        .coerceIn(0L, remainingSourceTax)
}
/** Adds monetary amounts without allowing signed-Long overflow. */
internal fun sumInvoiceAmounts(amounts: Iterable<Long>): Long =
    amounts.fold(0L, Math::addExact)

/** Adds invoice payment rows without allowing signed-Long overflow. */
internal fun sumInvoicePaymentAmounts(amounts: Iterable<Long>): Long =
    sumInvoiceAmounts(amounts)



/** Exact aggregate values used by the invoice draft preview and validation. */
internal data class InvoiceDraftTotals(
    val subtotal: Long,
    val afterDiscount: Long,
    val finalTotal: Long,
    val totalPaid: Long,
    val remainingBalance: Long
)

/** Computes draft totals with checked arithmetic; invalid values and overflow are rejected. */
internal fun calculateInvoiceDraftTotals(
    itemAmounts: Iterable<Long>,
    discountAmount: Long,
    taxAmount: Long,
    paymentAmounts: Iterable<Long>
): InvoiceDraftTotals {
    require(discountAmount >= 0L && taxAmount >= 0L) { "تخفیف و مالیات فاکتور باید غیرمنفی باشند." }
    val rows = itemAmounts.toList()
    require(rows.all { it >= 0L }) { "مبلغ ردیف فاکتور نمی‌تواند منفی باشد." }
    val subtotal = sumInvoiceAmounts(rows)
    require(discountAmount <= subtotal) { "تخفیف فاکتور نمی‌تواند از جمع اقلام بیشتر باشد." }
    val afterDiscount = Math.subtractExact(subtotal, discountAmount)
    val finalTotal = Math.addExact(afterDiscount, taxAmount)
    val totalPaid = sumInvoicePaymentAmounts(paymentAmounts)
    require(totalPaid >= 0L) { "مجموع پرداخت‌ها نمی‌تواند منفی باشد." }
    val remainingBalance = Math.subtractExact(finalTotal, totalPaid).coerceAtLeast(0L)
    return InvoiceDraftTotals(subtotal, afterDiscount, finalTotal, totalPaid, remainingBalance)
}
