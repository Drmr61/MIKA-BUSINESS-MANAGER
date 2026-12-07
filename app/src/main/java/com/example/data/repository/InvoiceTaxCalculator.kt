package com.example.data.repository

import java.math.BigDecimal
import java.math.RoundingMode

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
