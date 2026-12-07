package com.example.data.repository

/**
 * Pure moving-average inventory valuation rules.
 *
 * Quantities may be fractional. Monetary values are stored in the app's smallest
 * currency unit (Long); intermediate calculations use Double and are range-checked.
 *
 * Negative stock is provisionally valued at the last known average cost. When a
 * later receipt covers that deficit, the difference between the receipt's actual
 * cost and the provisional cost is returned as a cost variance instead of being
 * silently folded into zero-quantity inventory.
 */
internal object MovingAverageCosting {

    data class State(
        val quantity: Double,
        val inventoryValue: Long,
        val averageUnitCost: Long,
        val lastKnownUnitCost: Long = averageUnitCost
    )

    data class Result(
        val state: State,
        val recognizedCost: Long = 0L,
        val costVariance: Long = 0L
    )

    fun opening(quantity: Double, unitCost: Long): State {
        require(quantity.isFinite()) { "مقدار موجودی افتتاحیه معتبر نیست." }
        require(unitCost >= 0L) { "بهای واحد نمی‌تواند منفی باشد." }
        val value = safeMoney(quantity * unitCost.toDouble())
        val average = if (quantity > 0.0) safeMoney(value.toDouble() / quantity) else unitCost
        return State(quantity, value, average, unitCost)
    }

    /** Receive goods at their net landed unit cost. */
    fun receive(state: State, quantity: Double, unitCost: Long): Result {
        requireValid(state)
        require(quantity.isFinite() && quantity > 0.0) { "مقدار ورود باید مثبت و معتبر باشد." }
        require(unitCost >= 0L) { "بهای خرید واحد نمی‌تواند منفی باشد." }

        val receiptValue = safeMoney(quantity * unitCost.toDouble())
        if (state.quantity < 0.0) {
            val deficitCovered = minOf(quantity, -state.quantity)
            val provisionalCost = safeMoney(deficitCovered * state.lastKnownUnitCost.toDouble())
            val actualCoveredCost = safeMoney(deficitCovered * unitCost.toDouble())
            val variance = actualCoveredCost - provisionalCost
            val remainingReceipt = quantity - deficitCovered
            val newQuantity = state.quantity + quantity

            if (newQuantity < -1e-9) {
                // The receipt did not fully cover the shortage. Keep the remaining
                // negative quantity valued provisionally at the last known cost.
                val remainingDeficitValue = safeMoney(newQuantity * state.lastKnownUnitCost.toDouble())
                return Result(
                    State(newQuantity, remainingDeficitValue, state.lastKnownUnitCost, state.lastKnownUnitCost),
                    costVariance = variance
                )
            }
            if (newQuantity <= 1e-9) {
                // At zero stock, no inventory value may remain; the difference is
                // a separately recognized cost variance.
                return Result(
                    State(0.0, 0L, state.lastKnownUnitCost, unitCost),
                    costVariance = variance
                )
            }

            val remainingValue = safeMoney(remainingReceipt * unitCost.toDouble())
            val average = safeMoney(remainingValue.toDouble() / newQuantity)
            return Result(
                State(newQuantity, remainingValue, average, unitCost),
                costVariance = variance
            )
        }

        val newQuantity = state.quantity + quantity
        val newValue = safeMoney(state.inventoryValue.toDouble() + receiptValue.toDouble())
        val average = if (newQuantity > 0.0) safeMoney(newValue.toDouble() / newQuantity) else unitCost
        return Result(State(newQuantity, newValue, average, average))
    }

    /** Issue goods at the current moving average, including a provisional cost for negative stock. */
    fun issue(state: State, quantity: Double): Result {
        requireValid(state)
        require(quantity.isFinite() && quantity > 0.0) { "مقدار خروج باید مثبت و معتبر باشد." }
        val availableQuantity = state.quantity.coerceAtLeast(0.0)
        val issuedFromAvailable = minOf(quantity, availableQuantity)
        val shortageIssued = (quantity - issuedFromAvailable).coerceAtLeast(0.0)
        val costFromAvailable = when {
            issuedFromAvailable <= 0.0 -> 0L
            issuedFromAvailable >= availableQuantity - 1e-9 -> state.inventoryValue
            else -> safeMoney(issuedFromAvailable * state.averageUnitCost.toDouble())
        }
        val costFromShortage = safeMoney(shortageIssued * state.lastKnownUnitCost.toDouble())
        val cost = safeAdd(costFromAvailable, costFromShortage)
        val newQuantity = state.quantity - quantity

        return when {
            newQuantity < -1e-9 -> {
                val remainingNegativeValue = safeMoney(newQuantity * state.lastKnownUnitCost.toDouble())
                Result(
                    State(newQuantity, remainingNegativeValue, state.lastKnownUnitCost, state.lastKnownUnitCost),
                    recognizedCost = cost
                )
            }
            newQuantity <= 1e-9 -> Result(
                State(0.0, 0L, state.lastKnownUnitCost, state.lastKnownUnitCost),
                recognizedCost = cost
            )
            else -> {
                val newValue = safeMoney(state.inventoryValue.toDouble() - costFromAvailable.toDouble())
                val average = safeMoney(newValue.toDouble() / newQuantity)
                Result(State(newQuantity, newValue, average, average), recognizedCost = cost)
            }
        }
    }

    /** Return goods from a customer at the original sale's recorded unit cost. */
    fun returnFromSale(state: State, quantity: Double, originalSaleUnitCost: Long): Result {
        require(originalSaleUnitCost >= 0L) { "بهای تاریخی فروش معتبر نیست." }
        return receive(state, quantity, originalSaleUnitCost)
    }

    /** Return purchased goods to a supplier at the current moving-average cost. */
    fun returnToSupplier(state: State, quantity: Double): Result = issue(state, quantity)

    private fun requireValid(state: State) {
        require(state.quantity.isFinite()) { "موجودی کالا معتبر نیست." }
        require(state.averageUnitCost >= 0L && state.lastKnownUnitCost >= 0L) {
            "بهای میانگین موجودی نمی‌تواند منفی باشد."
        }
    }

    private fun safeAdd(left: Long, right: Long): Long = Math.addExact(left, right)

    private fun safeMoney(value: Double): Long {
        require(value.isFinite() && value >= Long.MIN_VALUE.toDouble() && value <= Long.MAX_VALUE.toDouble()) {
            "محاسبه بهای موجودی از محدوده عددی معتبر خارج است."
        }
        return value.toLong()
    }
}
