package com.example.data.repository

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Pure moving-average inventory valuation.
 *
 * Positive stock is split into cost-known and cost-unknown layers. Unknown cost is
 * never represented as a zero-cost known layer. Negative stock is kept separately
 * and provisionally valued at the last known unit cost when one exists.
 */
internal object MovingAverageCosting {

    /** Sum inventory quantities while rejecting NaN and floating-point overflow. */
    fun sumQuantities(values: Iterable<Double>): Double {
        var total = 0.0
        values.forEach { value ->
            require(value.isFinite()) { "مقدار موجودی برای جمع معتبر نیست." }
            val next = total + value
            require(next.isFinite()) { "جمع مقدار موجودی از محدوده عددی مجاز خارج شد." }
            total = next
        }
        return total
    }

    data class State(
        /** Net physical quantity: known + unknown - shortage. */
        val quantity: Double,
        /** Net value: known inventory value - provisional shortage value. */
        val inventoryValue: Long,
        /** Weighted average of cost-known positive stock only. */
        val averageUnitCost: Long,
        val lastKnownUnitCost: Long = averageUnitCost,
        /** Whether a last known unit cost is available for provisional shortages. */
        val hasKnownUnitCost: Boolean = true,
        val knownQuantity: Double = if (quantity > 0.0 && hasKnownUnitCost) quantity else 0.0,
        val unknownQuantity: Double = if (quantity > 0.0 && !hasKnownUnitCost) quantity else 0.0,
        val shortageQuantity: Double = (-quantity).coerceAtLeast(0.0),
        val knownInventoryValue: Long = inventoryValue.coerceAtLeast(0L),
        val shortageProvisionalValue: Long = if (inventoryValue < 0L) -inventoryValue else 0L
    )

    data class Result(
        val state: State,
        val recognizedCost: Long = 0L,
        val costVariance: Long = 0L,
        val recognizedCostKnown: Boolean = true,
        val costVarianceKnown: Boolean = true
    )

    fun opening(quantity: Double, unitCost: Long, costIsKnown: Boolean = true, totalCost: Long? = null): State {
        require(quantity.isFinite()) { "مقدار موجودی افتتاحیه معتبر نیست." }
        require(unitCost >= 0L) { "بهای واحد نمی‌تواند منفی باشد." }
        require(totalCost == null || (totalCost >= 0L && costIsKnown && quantity > EPS)) { "بهای کل افتتاحیه فقط برای موجودی مثبت با بهای معلوم مجاز است." }
        return when {
            quantity > EPS && costIsKnown ->
                build(knownQty = quantity, knownValue = totalCost ?: safeMoney(quantity * unitCost.toDouble()),
                    unknownQty = 0.0, shortageQty = 0.0, shortageValue = 0L,
                    lastCost = unitCost, hasLastCost = true)
            quantity > EPS ->
                build(knownQty = 0.0, knownValue = 0L, unknownQty = quantity,
                    shortageQty = 0.0, shortageValue = 0L, lastCost = unitCost,
                    hasLastCost = false)
            quantity < -EPS ->
                build(knownQty = 0.0, knownValue = 0L, unknownQty = 0.0,
                    shortageQty = -quantity,
                    shortageValue = if (costIsKnown) safeMoney(-quantity * unitCost.toDouble()) else 0L,
                    lastCost = unitCost, hasLastCost = costIsKnown)
            else -> build(0.0, 0L, 0.0, 0.0, 0L, unitCost, costIsKnown)
        }
    }

    fun receive(state: State, quantity: Double, unitCost: Long, unitCostKnown: Boolean = true, totalCost: Long? = null): Result {
        requireValid(state)
        require(quantity.isFinite() && quantity > 0.0) { "مقدار ورود باید مثبت و معتبر باشد." }
        require(unitCost >= 0L) { "بهای خرید واحد نمی‌تواند منفی باشد." }
        require(totalCost == null || (totalCost >= 0L && unitCostKnown)) { "بهای کل ورود فقط برای بهای معلوم و غیرمنفی مجاز است." }
        val receiptValue = totalCost ?: if (unitCostKnown) safeMoney(quantity * unitCost.toDouble()) else 0L

        val covered = minOf(quantity, state.shortageQuantity)
        val remainingShortage = (state.shortageQuantity - covered).coerceAtLeast(0.0)
        val actualCoveredKnown = unitCostKnown
        val varianceKnown = covered <= EPS || (state.hasKnownUnitCost && actualCoveredKnown)
        val coveredValue = if (covered > EPS && unitCostKnown) proportionalCost(receiptValue, covered, quantity) else 0L
        val remainingValue = Math.subtractExact(receiptValue, coveredValue)
        val variance = if (covered > EPS && varianceKnown) {
            Math.subtractExact(coveredValue, safeMoney(covered * state.lastKnownUnitCost.toDouble()))
        } else 0L
        val remainingReceipt = (quantity - covered).coerceAtLeast(0.0)
        val shortageValue = if (remainingShortage > EPS && state.hasKnownUnitCost) {
            safeMoney(remainingShortage * state.lastKnownUnitCost.toDouble())
        } else 0L

        val knownQty = state.knownQuantity
        val knownValue = state.knownInventoryValue
        val unknownQty = state.unknownQuantity
        val nextKnownQty = if (unitCostKnown) knownQty + remainingReceipt else knownQty
        val nextKnownValue = if (unitCostKnown) {
            safeAdd(knownValue, remainingValue)
        } else knownValue
        val nextUnknownQty = if (unitCostKnown) unknownQty else unknownQty + remainingReceipt
        // Do not let a partial receipt assign its cost to the still-unresolved
        // historical shortage. A new last-known cost becomes eligible only after
        // the previous deficit has been fully cleared.
        val shortageRemains = remainingShortage > EPS
        val hasLast = if (shortageRemains) state.hasKnownUnitCost
            else state.hasKnownUnitCost || unitCostKnown
        val lastCost = if (!shortageRemains && unitCostKnown) unitCost
            else state.lastKnownUnitCost

        val next = build(nextKnownQty, nextKnownValue, nextUnknownQty,
            remainingShortage, shortageValue, lastCost, hasLast)
        return Result(next, costVariance = variance, costVarianceKnown = varianceKnown)
    }

    /**
     * Sales consume unknown-cost stock first. This conservative ordering preserves
     * known cost layers and marks COGS incomplete whenever an unknown layer is used.
     */
    fun issue(state: State, quantity: Double): Result =
        issueInternal(state, quantity, consumeUnknownFirst = true)

    /** Customer return restores the original sale cost; unknown historical cost stays unknown. */
    fun returnFromSale(
        state: State,
        quantity: Double,
        originalSaleUnitCost: Long,
        originalSaleCostKnown: Boolean = true,
        totalCost: Long? = null
    ): Result {
        require(originalSaleUnitCost >= 0L) { "بهای تاریخی فروش معتبر نیست." }
        require(totalCost == null || (totalCost >= 0L && originalSaleCostKnown)) { "بهای کل برگشت فروش فقط برای بهای تاریخی معلوم مجاز است." }
        val received = receive(state, quantity, originalSaleUnitCost, originalSaleCostKnown, totalCost)
        // A sales return reverses the original sale's cost. Keep this amount separate
        // from shortage variance, and never mark an unknown historical cost as known.
        val returnedCost = if (originalSaleCostKnown) {
            totalCost ?: safeMoney(quantity * originalSaleUnitCost.toDouble())
        } else 0L
        return received.copy(
            recognizedCost = returnedCost,
            recognizedCostKnown = originalSaleCostKnown
        )
    }

    /** Supplier returns consume known-cost stock at its current weighted average first. */
    fun returnToSupplier(state: State, quantity: Double): Result =
        issueInternal(state, quantity, consumeUnknownFirst = false)

    private fun issueInternal(state: State, quantity: Double, consumeUnknownFirst: Boolean): Result {
        requireValid(state)
        require(quantity.isFinite() && quantity > 0.0) { "مقدار خروج باید مثبت و معتبر باشد." }

        var remaining = quantity
        var knownQty = state.knownQuantity
        var knownValue = state.knownInventoryValue
        var unknownQty = state.unknownQuantity
        var recognized = 0L
        var unknownConsumed = 0.0

        fun consumeKnown() {
            if (remaining <= EPS || knownQty <= EPS) return
            val take = minOf(remaining, knownQty)
            // Allocate the remaining carrying value proportionally to the exact
            // remaining known quantity. Using the truncated integer average here
            // can push an excessive residual into the final sale line.
            val cost = if (take >= knownQty - EPS) knownValue
                else proportionalCost(knownValue, take, knownQty)
            recognized = safeAdd(recognized, cost)
            knownQty = (knownQty - take).coerceAtLeast(0.0)
            knownValue = (knownValue - cost).coerceAtLeast(0L)
            remaining -= take
        }
        fun consumeUnknown() {
            if (remaining <= EPS || unknownQty <= EPS) return
            val take = minOf(remaining, unknownQty)
            unknownQty = (unknownQty - take).coerceAtLeast(0.0)
            unknownConsumed += take
            remaining -= take
        }

        if (consumeUnknownFirst) {
            consumeUnknown()
            consumeKnown()
        } else {
            consumeKnown()
            consumeUnknown()
        }

        val shortageAdded = remaining.coerceAtLeast(0.0)
        val shortageQty = state.shortageQuantity + shortageAdded
        val shortageValue = if (state.hasKnownUnitCost) {
            safeMoney(shortageQty * state.lastKnownUnitCost.toDouble())
        } else 0L
        val recognizedKnown = unknownConsumed <= EPS &&
            (shortageAdded <= EPS || state.hasKnownUnitCost)
        val shortageCost = if (shortageAdded > EPS && state.hasKnownUnitCost) {
            safeMoney(shortageAdded * state.lastKnownUnitCost.toDouble())
        } else 0L
        recognized = safeAdd(recognized, shortageCost)

        val next = build(knownQty, knownValue, unknownQty, shortageQty,
            shortageValue, state.lastKnownUnitCost, state.hasKnownUnitCost)
        return Result(next, recognizedCost = recognized, recognizedCostKnown = recognizedKnown)
    }

    enum class EventKind { OPENING, RECEIPT, ISSUE, SALES_RETURN, PURCHASE_RETURN }

    data class Event(
        val sourceKey: String,
        val occurredAt: Long,
        val sequence: Long,
        val kind: EventKind,
        val quantity: Double,
        val unitCost: Long = 0L,
        val unitCostKnown: Boolean = true,
        val totalCost: Long? = null
    )

    data class AppliedEvent(
        val event: Event,
        val state: State,
        val recognizedCost: Long,
        val costVariance: Long,
        val recognizedCostKnown: Boolean,
        val costVarianceKnown: Boolean
    )

    fun replay(events: List<Event>): List<AppliedEvent> {
        require(events.all { it.sourceKey.isNotBlank() }) {
            "شناسه منبع رویداد بهای موجودی الزامی است."
        }
        require(events.map { it.sourceKey }.distinct().size == events.size) {
            "رویداد تکراری در دفتر بهای موجودی وجود دارد."
        }
        require(events.all { it.quantity.isFinite() &&
            (it.kind == EventKind.OPENING || it.quantity > 0.0) }) {
            "مقدار رویداد بهای موجودی معتبر نیست؛ فقط موجودی افتتاحیه می‌تواند منفی باشد."
        }

        require(events.all { event -> event.totalCost == null || (event.totalCost >= 0L && event.unitCostKnown && event.kind in setOf(EventKind.OPENING, EventKind.RECEIPT, EventKind.SALES_RETURN) && (event.kind != EventKind.OPENING || event.quantity > EPS)) }) { "بهای کل رویداد با نوع یا وضعیت بهای آن سازگار نیست." }

        val ordered = events.sortedWith(compareBy<Event> { it.occurredAt }
            .thenBy { it.sequence }.thenBy { it.sourceKey })
        var state = opening(0.0, 0L, costIsKnown = false)
        var openingSeen = false
        val applied = ArrayList<AppliedEvent>(ordered.size)

        ordered.forEachIndexed { index, event ->
            val result = when (event.kind) {
                EventKind.OPENING -> {
                    require(index == 0 && !openingSeen) {
                        "موجودی افتتاحیه باید اولین رویداد دفتر بهای کالا باشد."
                    }
                    openingSeen = true
                    Result(opening(event.quantity, event.unitCost, event.unitCostKnown, event.totalCost))
                }
                EventKind.RECEIPT -> receive(state, event.quantity, event.unitCost, event.unitCostKnown, event.totalCost)
                EventKind.ISSUE -> issue(state, event.quantity)
                EventKind.SALES_RETURN -> returnFromSale(
                    state, event.quantity, event.unitCost, event.unitCostKnown, event.totalCost
                )
                EventKind.PURCHASE_RETURN -> returnToSupplier(state, event.quantity)
            }
            state = result.state
            applied += AppliedEvent(event, state, result.recognizedCost, result.costVariance,
                result.recognizedCostKnown, result.costVarianceKnown)
        }
        return applied
    }

    private fun build(
        knownQty: Double,
        knownValue: Long,
        unknownQty: Double,
        shortageQty: Double,
        shortageValue: Long,
        lastCost: Long,
        hasLastCost: Boolean
    ): State {
        require(knownQty.isFinite() && unknownQty.isFinite() && shortageQty.isFinite()) {
            "مقدار لایه‌های بهای موجودی از محدوده عددی معتبر خارج است."
        }
        require(knownQty >= -EPS && unknownQty >= -EPS && shortageQty >= -EPS)
        require(knownValue >= 0L && shortageValue >= 0L && lastCost >= 0L)
        val kq = knownQty.coerceAtLeast(0.0)
        val uq = unknownQty.coerceAtLeast(0.0)
        val sq = shortageQty.coerceAtLeast(0.0)
        val value = Math.subtractExact(knownValue, shortageValue)
        val netQty = kq + uq - sq
        require(netQty.isFinite()) {
            "موجودی خالص کالا از محدوده عددی معتبر خارج است."
        }
        val average = if (kq > EPS) safeMoney(knownValue.toDouble() / kq) else 0L
        return State(netQty, value, average, lastCost, hasLastCost,
            kq, uq, sq, knownValue, shortageValue)
    }

    private fun requireValid(state: State) {
        require(state.quantity.isFinite() && state.knownQuantity.isFinite() &&
            state.unknownQuantity.isFinite() && state.shortageQuantity.isFinite()) {
            "موجودی کالا معتبر نیست."
        }
        require(state.knownQuantity >= -EPS && state.unknownQuantity >= -EPS &&
            state.shortageQuantity >= -EPS && state.knownInventoryValue >= 0L &&
            state.shortageProvisionalValue >= 0L && state.averageUnitCost >= 0L &&
            state.lastKnownUnitCost >= 0L) { "اطلاعات بهای موجودی معتبر نیست." }

        // Validate the persisted layers against their derived net state before
        // applying another event. This prevents a stale/corrupt balance from
        // silently contaminating every subsequent costing calculation.
        val expectedQuantity = state.knownQuantity + state.unknownQuantity - state.shortageQuantity
        require(expectedQuantity.isFinite() &&
            kotlin.math.abs(state.quantity - expectedQuantity) <=
            EPS * maxOf(1.0, kotlin.math.abs(expectedQuantity))) {
            "مقدار خالص موجودی با لایه‌های معلوم، نامعلوم و کسری سازگار نیست."
        }

        val expectedInventoryValue = Math.subtractExact(
            state.knownInventoryValue, state.shortageProvisionalValue
        )
        require(state.inventoryValue == expectedInventoryValue) {
            "ارزش خالص موجودی با ارزش لایه‌ها و کسری سازگار نیست."
        }

        val expectedAverage = if (state.knownQuantity > EPS) {
            val average = state.knownInventoryValue.toDouble() / state.knownQuantity
            require(average.isFinite() && average < Long.MAX_VALUE.toDouble()) {
                "میانگین بهای موجودی از محدوده عددی معتبر خارج است."
            }
            average.toLong()
        } else 0L
        require(state.averageUnitCost == expectedAverage) {
            "میانگین بهای واحد با ارزش و مقدار موجودی دارای بهای معلوم سازگار نیست."
        }

        val expectedShortageValue = if (state.hasKnownUnitCost && state.shortageQuantity > EPS) {
            safeMoney(state.shortageQuantity * state.lastKnownUnitCost.toDouble())
        } else 0L
        require(state.shortageProvisionalValue == expectedShortageValue) {
            "ارزش موقت کسری با آخرین بهای معتبر کالا سازگار نیست."
        }
    }

    private fun proportionalCost(remainingValue: Long, quantity: Double, remainingQuantity: Double): Long {
        require(remainingValue >= 0L && quantity.isFinite() && remainingQuantity.isFinite() &&
            quantity >= 0.0 && remainingQuantity > 0.0 && quantity <= remainingQuantity + EPS
        ) { "مبنای تخصیص بهای موجودی معتبر نیست." }
        if (quantity >= remainingQuantity - EPS) return remainingValue
        return BigDecimal.valueOf(remainingValue)
            .multiply(BigDecimal.valueOf(quantity))
            .divide(BigDecimal.valueOf(remainingQuantity), 0, RoundingMode.HALF_UP)
            .longValueExact()
            .coerceIn(0L, remainingValue)
    }

    private fun safeAdd(left: Long, right: Long): Long = Math.addExact(left, right)
    private fun safeMoney(value: Double): Long {
        require(value.isFinite() && value >= 0.0 && value < Long.MAX_VALUE.toDouble()) {
            "محاسبه بهای موجودی از محدوده عددی معتبر خارج است."
        }
        return value.toLong()
    }

    private const val EPS = 1e-9
}
