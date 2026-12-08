package com.example

import com.example.data.repository.InventoryCostMapper
import com.example.data.repository.MovingAverageCosting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InventoryCostMapperTest {

    @Test
    fun balanceRoundTripPreservesAllCostLayersAndKnownZeroCostFlag() {
        val knownZero = MovingAverageCosting.opening(2.0, 0L, costIsKnown = true)
        val mixed = MovingAverageCosting.returnFromSale(
            knownZero, quantity = 3.0, originalSaleUnitCost = 0L,
            originalSaleCostKnown = false
        ).state
        val balance = InventoryCostMapper.toBalance(41L, mixed, updatedAt = 123L)
        val restored = InventoryCostMapper.toCostingState(balance)

        assertEquals(mixed, restored)
        assertEquals(41L, balance.productId)
        assertEquals(123L, balance.updatedAt)
        assertTrue(restored.hasKnownUnitCost)
        assertEquals(2.0, restored.knownQuantity, 0.000001)
        assertEquals(3.0, restored.unknownQuantity, 0.000001)
    }

    @Test
    fun movementRoundTripPreservesEventIdentitySignedQuantityAndResultingState() {
        val events = listOf(
            MovingAverageCosting.Event("opening", 1L, 0L,
                MovingAverageCosting.EventKind.OPENING, 5.0, 100L),
            MovingAverageCosting.Event("sale", 2L, 0L,
                MovingAverageCosting.EventKind.ISSUE, 7.0)
        )
        val applied = MovingAverageCosting.replay(events)
        val persisted = applied.mapIndexed { index, item ->
            InventoryCostMapper.toMovement(9L, item, sourceId = 100L + index, sourceLineId = 200L + index)
        }
        assertEquals(5.0, persisted[0].quantityDelta, 0.000001)
        assertEquals(-7.0, persisted[1].quantityDelta, 0.000001)
        assertEquals(events, persisted.map { InventoryCostMapper.toCostingEvent(it) })
        assertEquals(applied.map { it.state }, persisted.map {
            MovingAverageCosting.State(
                quantity = it.resultingQuantity,
                inventoryValue = it.resultingInventoryValue,
                averageUnitCost = it.averageUnitCost,
                lastKnownUnitCost = it.lastKnownUnitCost,
                hasKnownUnitCost = it.resultingHasKnownUnitCost,
                knownQuantity = it.resultingKnownQuantity,
                unknownQuantity = it.resultingUnknownQuantity,
                shortageQuantity = it.resultingShortageQuantity,
                knownInventoryValue = it.resultingKnownInventoryValue,
                shortageProvisionalValue = it.resultingShortageProvisionalValue
            )
        })
    }

    @Test(expected = IllegalArgumentException::class)
    fun movementWithSignInconsistentWithEventKindIsRejected() {
        val event = MovingAverageCosting.Event("bad", 1L, 0L,
            MovingAverageCosting.EventKind.ISSUE, 2.0)
        val applied = MovingAverageCosting.replay(listOf(event)).single()
        val movement = InventoryCostMapper.toMovement(1L, applied, sourceId = 1L)
        InventoryCostMapper.toCostingEvent(movement.copy(quantityDelta = 2.0))
    }

    @Test
    fun replayIsDeterministicForEventsWithSameTimestampAndSequence() {
        val opening = MovingAverageCosting.Event(
            "00-opening", 1L, 0L, MovingAverageCosting.EventKind.OPENING, 10.0, 100L
        )
        val receipt = MovingAverageCosting.Event(
            "a-receipt", 2L, 5L, MovingAverageCosting.EventKind.RECEIPT, 2.0, 200L
        )
        val issue = MovingAverageCosting.Event(
            "z-issue", 2L, 5L, MovingAverageCosting.EventKind.ISSUE, 3.0
        )

        val forward = MovingAverageCosting.replay(listOf(opening, receipt, issue))
        val reversed = MovingAverageCosting.replay(listOf(issue, opening, receipt))

        assertEquals(forward, reversed)
        assertEquals(listOf("00-opening", "a-receipt", "z-issue"), forward.map { it.event.sourceKey })
        assertEquals(9.0, forward.last().state.quantity, 0.000001)
        assertEquals(1_050L, forward.last().state.inventoryValue)
    }

    @Test(expected = IllegalArgumentException::class)
    fun replayRejectsDuplicateSourceKeyBeforeApplyingAnyEvent() {
        val first = MovingAverageCosting.Event(
            "invoice:12:line:3", 1L, 0L,
            MovingAverageCosting.EventKind.OPENING, 4.0, 50L
        )
        val duplicate = first.copy(occurredAt = 2L, kind = MovingAverageCosting.EventKind.RECEIPT)
        MovingAverageCosting.replay(listOf(first, duplicate))
    }

}
