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


    @Test
    fun movementPersistenceRoundTripPreservesCostRecognitionAndVarianceMetadata() {
        val events = listOf(
            MovingAverageCosting.Event(
                "opening", 1L, 0L, MovingAverageCosting.EventKind.OPENING, 2.0, 100L
            ),
            MovingAverageCosting.Event(
                "issue", 2L, 0L, MovingAverageCosting.EventKind.ISSUE, 4.0
            ),
            MovingAverageCosting.Event(
                "receipt", 3L, 0L, MovingAverageCosting.EventKind.RECEIPT, 3.0, 120L
            ),
            MovingAverageCosting.Event(
                "sales-return", 4L, 0L, MovingAverageCosting.EventKind.SALES_RETURN, 1.0, 90L
            ),
            MovingAverageCosting.Event(
                "purchase-return", 5L, 0L, MovingAverageCosting.EventKind.PURCHASE_RETURN, 1.0
            )
        )
        val applied = MovingAverageCosting.replay(events)
        val persisted = applied.mapIndexed { index, item ->
            InventoryCostMapper.toMovement(
                productId = 77L,
                applied = item,
                sourceId = 1_000L + index,
                sourceLineId = 2_000L + index
            )
        }

        assertEquals(events, persisted.map(InventoryCostMapper::toCostingEvent))
        assertEquals(applied, MovingAverageCosting.replay(persisted.map(InventoryCostMapper::toCostingEvent)))
        assertEquals(listOf(0L, 400L, 0L, 90L, 105L), persisted.map { it.recognizedCost })
        assertEquals(listOf(true, true, true, true, true), persisted.map { it.recognizedCostKnown })
        assertEquals(listOf(0L, 0L, 40L, 0L, 0L), persisted.map { it.costVariance })
        assertEquals(listOf(true, true, true, true, true), persisted.map { it.costVarianceKnown })
        assertEquals(listOf(1_000L, 1_001L, 1_002L, 1_003L, 1_004L), persisted.map { it.sourceId })
        assertEquals(listOf(2_000L, 2_001L, 2_002L, 2_003L, 2_004L), persisted.map { it.sourceLineId })
        assertEquals(applied.map { it.state.quantity }, persisted.map { it.resultingQuantity })
        assertEquals(applied.map { it.state.inventoryValue }, persisted.map { it.resultingInventoryValue })
        assertEquals(applied.map { it.state.knownQuantity }, persisted.map { it.resultingKnownQuantity })
        assertEquals(applied.map { it.state.unknownQuantity }, persisted.map { it.resultingUnknownQuantity })
        assertEquals(applied.map { it.state.shortageQuantity }, persisted.map { it.resultingShortageQuantity })
        assertEquals(applied.map { it.state.knownInventoryValue }, persisted.map { it.resultingKnownInventoryValue })
        assertEquals(applied.map { it.state.shortageProvisionalValue }, persisted.map { it.resultingShortageProvisionalValue })
        assertEquals(applied.map { it.state.hasKnownUnitCost }, persisted.map { it.resultingHasKnownUnitCost })
    }

    @Test
    fun exactTotalCostSurvivesMovementRoundTrip() {
        val event = MovingAverageCosting.Event(
            "fractional-receipt", 1L, 0L,
            MovingAverageCosting.EventKind.RECEIPT, 0.3, 333L,
            unitCostKnown = true, totalCost = 100L
        )
        val applied = MovingAverageCosting.replay(listOf(event)).single()
        val movement = InventoryCostMapper.toMovement(7L, applied, sourceId = 8L)
        assertEquals(100L, movement.totalCost)
        assertEquals(event, InventoryCostMapper.toCostingEvent(movement))
    }

}
