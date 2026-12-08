package com.example.data.repository

import com.example.data.local.InventoryCostBalance
import com.example.data.local.InventoryCostMovement

/**
 * Explicit boundary between the pure costing engine and its Room representation.
 * This mapper deliberately does not infer cost-known status from a zero amount.
 */
internal object InventoryCostMapper {

    fun toBalance(
        productId: Long,
        state: MovingAverageCosting.State,
        updatedAt: Long = System.currentTimeMillis()
    ): InventoryCostBalance = InventoryCostBalance(
        productId = productId,
        quantity = state.quantity,
        inventoryValue = state.inventoryValue,
        averageUnitCost = state.averageUnitCost,
        lastKnownUnitCost = state.lastKnownUnitCost,
        hasKnownUnitCost = state.hasKnownUnitCost,
        updatedAt = updatedAt,
        knownQuantity = state.knownQuantity,
        unknownQuantity = state.unknownQuantity,
        shortageQuantity = state.shortageQuantity,
        knownInventoryValue = state.knownInventoryValue,
        shortageProvisionalValue = state.shortageProvisionalValue
    )

    fun toCostingState(balance: InventoryCostBalance): MovingAverageCosting.State =
        MovingAverageCosting.State(
            quantity = balance.quantity,
            inventoryValue = balance.inventoryValue,
            averageUnitCost = balance.averageUnitCost,
            lastKnownUnitCost = balance.lastKnownUnitCost,
            hasKnownUnitCost = balance.hasKnownUnitCost,
            knownQuantity = balance.knownQuantity,
            unknownQuantity = balance.unknownQuantity,
            shortageQuantity = balance.shortageQuantity,
            knownInventoryValue = balance.knownInventoryValue,
            shortageProvisionalValue = balance.shortageProvisionalValue
        )

    fun toMovement(
        productId: Long,
        applied: MovingAverageCosting.AppliedEvent,
        sourceId: Long,
        sourceLineId: Long = 0L
    ): InventoryCostMovement {
        val event = applied.event
        val signedQuantity = when (event.kind) {
            MovingAverageCosting.EventKind.OPENING -> event.quantity
            MovingAverageCosting.EventKind.RECEIPT,
            MovingAverageCosting.EventKind.SALES_RETURN -> event.quantity
            MovingAverageCosting.EventKind.ISSUE,
            MovingAverageCosting.EventKind.PURCHASE_RETURN -> -event.quantity
        }
        val state = applied.state
        return InventoryCostMovement(
            productId = productId,
            sourceKey = event.sourceKey,
            sourceType = event.kind.name,
            sourceId = sourceId,
            sourceLineId = sourceLineId,
            occurredAt = event.occurredAt,
            sequence = event.sequence,
            quantityDelta = signedQuantity,
            unitCost = event.unitCost,
            recognizedCost = applied.recognizedCost,
            costVariance = applied.costVariance,
            unitCostKnown = event.unitCostKnown,
            recognizedCostKnown = applied.recognizedCostKnown,
            costVarianceKnown = applied.costVarianceKnown,
            resultingQuantity = state.quantity,
            resultingInventoryValue = state.inventoryValue,
            averageUnitCost = state.averageUnitCost,
            lastKnownUnitCost = state.lastKnownUnitCost,
            resultingKnownQuantity = state.knownQuantity,
            resultingUnknownQuantity = state.unknownQuantity,
            resultingShortageQuantity = state.shortageQuantity,
            resultingKnownInventoryValue = state.knownInventoryValue,
            resultingShortageProvisionalValue = state.shortageProvisionalValue,
            resultingHasKnownUnitCost = state.hasKnownUnitCost,
            totalCost = event.totalCost
        )
    }

    fun toCostingEvent(movement: InventoryCostMovement): MovingAverageCosting.Event {
        val kind = runCatching {
            MovingAverageCosting.EventKind.valueOf(movement.sourceType)
        }.getOrElse {
            throw IllegalArgumentException("نوع رویداد بهای موجودی شناخته‌شده نیست: ${movement.sourceType}")
        }
        val delta = movement.quantityDelta
        val validSign = when (kind) {
            MovingAverageCosting.EventKind.OPENING -> true
            MovingAverageCosting.EventKind.RECEIPT,
            MovingAverageCosting.EventKind.SALES_RETURN -> delta > 0.0
            MovingAverageCosting.EventKind.ISSUE,
            MovingAverageCosting.EventKind.PURCHASE_RETURN -> delta < 0.0
        }
        require(delta.isFinite() && validSign &&
            (kind == MovingAverageCosting.EventKind.OPENING || delta != 0.0)) {
            "علامت یا مقدار حرکت با نوع رویداد بهای موجودی سازگار نیست."
        }
        return MovingAverageCosting.Event(
            sourceKey = movement.sourceKey,
            occurredAt = movement.occurredAt,
            sequence = movement.sequence,
            kind = kind,
            quantity = if (kind == MovingAverageCosting.EventKind.OPENING) delta else kotlin.math.abs(delta),
            unitCost = movement.unitCost,
            unitCostKnown = movement.unitCostKnown,
            totalCost = movement.totalCost
        )
    }
}
