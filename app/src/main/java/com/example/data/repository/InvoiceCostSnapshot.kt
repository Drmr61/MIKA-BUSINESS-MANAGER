package com.example.data.repository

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
