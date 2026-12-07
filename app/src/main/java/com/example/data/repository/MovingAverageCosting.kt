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
        val lastKnownUnitCost: Long = averageUnitCost,
        /** False means the cost is unknown, not that the goods are free. */
        val hasKnownUnitCost: Boolean = true
    )

    data class Result(
        val state: State,
        val recognizedCost: Long = 0L,
        val costVariance: Long = 0L,
        val recognizedCostKnown: Boolean = true,
        val costVarianceKnown: Boolean = true
    )

    fun opening(quantity: Double, unitCost: Long, costIsKnown: Boolean = true): State {
        require(quantity.isFinite()) { "مقدار موجودی افتتاحیه معتبر نیست." }
        require(unitCost >= 0L) { "بهای واحد نمی‌تواند منفی باشد." }
        require(quantity <= 0.0 || costIsKnown) {
            "برای موجودی افتتاحیه مثبت، تعیین بهای واقعی یا برآورد تأییدشده الزامی است."
        }
        val value = safeMoney(quantity * unitCost.toDouble())
        val average = if (quantity > 0.0) safeMoney(value.toDouble() / quantity) else unitCost
        return State(quantity, value, average, unitCost, costIsKnown)
    }

    /** Receive goods at their net landed unit cost. */
    fun receive(state: State, quantity: Double, unitCost: Long): Result {
        requireValid(state)
        require(quantity.isFinite() && quantity > 0.0) { "مقدار ورود باید مثبت و معتبر باشد." }
        require(unitCost >= 0L) { "بهای خرید واحد نمی‌تواند منفی باشد." }

        val receiptValue = safeMoney(quantity * unitCost.toDouble())
        if (state.quantity < 0.0) {
            val deficitCovered = minOf(quantity, -state.quantity)
            val provisionalCost = if (state.hasKnownUnitCost) {
                safeMoney(deficitCovered * state.lastKnownUnitCost.toDouble())
            } else 0L
            val actualCoveredCost = safeMoney(deficitCovered * unitCost.toDouble())
            val variance = if (state.hasKnownUnitCost) actualCoveredCost - provisionalCost else 0L
            val remainingReceipt = quantity - deficitCovered
            val newQuantity = state.quantity + quantity

            if (newQuantity < -1e-9) {
                // The receipt did not fully cover the shortage. Keep the remaining
                // negative quantity valued provisionally at the last known cost.
                val remainingDeficitValue = safeMoney(newQuantity * state.lastKnownUnitCost.toDouble())
                return Result(
                    State(newQuantity, remainingDeficitValue, state.lastKnownUnitCost, state.lastKnownUnitCost, state.hasKnownUnitCost),
                    costVariance = variance,
                    costVarianceKnown = state.hasKnownUnitCost
                )
            }
            if (newQuantity <= 1e-9) {
                // At zero stock, no inventory value may remain; the difference is
                // a separately recognized cost variance.
                return Result(
                    State(0.0, 0L, state.lastKnownUnitCost, unitCost, true),
                    costVariance = variance,
                    costVarianceKnown = state.hasKnownUnitCost
                )
            }

            val remainingValue = safeMoney(remainingReceipt * unitCost.toDouble())
            val average = safeMoney(remainingValue.toDouble() / newQuantity)
            return Result(
                State(newQuantity, remainingValue, average, unitCost),
                costVariance = variance,
                costVarianceKnown = state.hasKnownUnitCost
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
        val costFromShortage = if (state.hasKnownUnitCost) {
            safeMoney(shortageIssued * state.lastKnownUnitCost.toDouble())
        } else 0L
        val cost = safeAdd(costFromAvailable, costFromShortage)
        val recognizedCostKnown = shortageIssued <= 0.0 || state.hasKnownUnitCost
        val newQuantity = state.quantity - quantity

        return when {
            newQuantity < -1e-9 -> {
                val remainingNegativeValue = safeMoney(newQuantity * state.lastKnownUnitCost.toDouble())
                Result(
                    State(newQuantity, remainingNegativeValue, state.lastKnownUnitCost, state.lastKnownUnitCost, state.hasKnownUnitCost),
                    recognizedCost = cost,
                    recognizedCostKnown = recognizedCostKnown
                )
            }
            newQuantity <= 1e-9 -> Result(
                State(0.0, 0L, state.lastKnownUnitCost, state.lastKnownUnitCost, state.hasKnownUnitCost),
                recognizedCost = cost,
                recognizedCostKnown = recognizedCostKnown
            )
            else -> {
                val newValue = safeMoney(state.inventoryValue.toDouble() - costFromAvailable.toDouble())
                val average = safeMoney(newValue.toDouble() / newQuantity)
                Result(State(newQuantity, newValue, average, average, true), recognizedCost = cost, recognizedCostKnown = recognizedCostKnown)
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


    enum class EventKind {
        OPENING,
        RECEIPT,
        ISSUE,
        SALES_RETURN,
        PURCHASE_RETURN
    }

    /**
     * Immutable source event used when rebuilding one product's cost history.
     * Non-opening event quantities are positive; OPENING may be negative to
     * represent a verified negative starting stock balance.
     */
    data class Event(
        val sourceKey: String,
        val occurredAt: Long,
        val sequence: Long,
        val kind: EventKind,
        val quantity: Double,
        val unitCost: Long = 0L,
        val unitCostKnown: Boolean = true
    )

    data class AppliedEvent(
        val event: Event,
        val state: State,
        val recognizedCost: Long,
        val costVariance: Long,
        val recognizedCostKnown: Boolean,
        val costVarianceKnown: Boolean
    )

    /**
     * Replays a product's immutable cost events in deterministic chronological order.
     * Duplicate/blank source keys and misplaced opening events are rejected so a
     * malformed history cannot silently produce a plausible but incorrect balance.
     */
    fun replay(events: List<Event>): List<AppliedEvent> {
        require(events.all { it.sourceKey.isNotBlank() }) {
            "شناسه منبع رویداد بهای موجودی الزامی است."
        }
        require(events.map { it.sourceKey }.distinct().size == events.size) {
            "رویداد تکراری در دفتر بهای موجودی وجود دارد."
        }
        require(events.all {
            it.quantity.isFinite() &&
                (it.kind == EventKind.OPENING || it.quantity > 0.0)
        }) {
            "مقدار رویداد بهای موجودی معتبر نیست؛ فقط موجودی افتتاحیه می‌تواند منفی باشد."
        }

        val ordered = events.sortedWith(
            compareBy<Event> { it.occurredAt }
                .thenBy { it.sequence }
                .thenBy { it.sourceKey }
        )
        var state = State(0.0, 0L, 0L, 0L, hasKnownUnitCost = false)
        var openingSeen = false
        val applied = ArrayList<AppliedEvent>(ordered.size)

        ordered.forEachIndexed { index, event ->
            val result = when (event.kind) {
                EventKind.OPENING -> {
                    require(index == 0 && !openingSeen) {
                        "موجودی افتتاحیه باید اولین رویداد دفتر بهای کالا باشد."
                    }
                    openingSeen = true
                    Result(opening(event.quantity, event.unitCost, event.unitCostKnown))
                }
                EventKind.RECEIPT -> receive(state, event.quantity, event.unitCost)
                EventKind.ISSUE -> issue(state, event.quantity)
                EventKind.SALES_RETURN -> returnFromSale(state, event.quantity, event.unitCost)
                EventKind.PURCHASE_RETURN -> returnToSupplier(state, event.quantity)
            }
            state = result.state
            applied += AppliedEvent(event, state, result.recognizedCost, result.costVariance, result.recognizedCostKnown, result.costVarianceKnown)
        }
        return applied
    }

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
