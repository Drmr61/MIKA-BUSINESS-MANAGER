package com.example

import com.example.data.repository.MovingAverageCosting
import org.junit.Assert.assertEquals
import org.junit.Test

class MovingAverageCostingTest {

    @Test
    fun weightedAverageReceiptAndIssuePreserveInventoryValue() {
        val opening = MovingAverageCosting.opening(quantity = 10.0, unitCost = 100L)
        val received = MovingAverageCosting.receive(opening, quantity = 10.0, unitCost = 200L)

        assertEquals(20.0, received.state.quantity, 0.000001)
        assertEquals(3_000L, received.state.inventoryValue)
        assertEquals(150L, received.state.averageUnitCost)

        val issued = MovingAverageCosting.issue(received.state, quantity = 4.0)
        assertEquals(600L, issued.recognizedCost)
        assertEquals(16.0, issued.state.quantity, 0.000001)
        assertEquals(2_400L, issued.state.inventoryValue)
        assertEquals(150L, issued.state.averageUnitCost)
    }

    @Test
    fun partialIssuesAllocateRemainingValueProportionally() {
        // The known layer carries 11 monetary units across 3 physical units.
        // The integer average is truncated to 3, but each partial issue must be
        // allocated from the remaining carrying value, not that truncated average.
        val opening = MovingAverageCosting.opening(quantity = 1.0, unitCost = 11L)
        val state = MovingAverageCosting.receive(opening, quantity = 2.0, unitCost = 0L).state

        val first = MovingAverageCosting.issue(state, quantity = 1.0)
        val second = MovingAverageCosting.issue(first.state, quantity = 1.0)
        val third = MovingAverageCosting.issue(second.state, quantity = 1.0)

        assertEquals(4L, first.recognizedCost)
        assertEquals(4L, second.recognizedCost)
        assertEquals(3L, third.recognizedCost)
        assertEquals(11L, first.recognizedCost + second.recognizedCost + third.recognizedCost)
        assertEquals(0L, third.state.inventoryValue)
    }

    @Test
    fun issuingAllUnitsConsumesExactRemainingInventoryValueAfterRounding() {
        val first = MovingAverageCosting.opening(quantity = 1.0, unitCost = 100L)
        val mixed = MovingAverageCosting.receive(first, quantity = 1.0, unitCost = 101L)

        assertEquals(100L, mixed.state.averageUnitCost)
        assertEquals(201L, mixed.state.inventoryValue)

        val issued = MovingAverageCosting.issue(mixed.state, quantity = 2.0)
        assertEquals(201L, issued.recognizedCost)
        assertEquals(0.0, issued.state.quantity, 0.000001)
        assertEquals(0L, issued.state.inventoryValue)
    }

    @Test
    fun issueBelowZeroUsesLastKnownCostAndKeepsShortageValued() {
        val opening = MovingAverageCosting.opening(quantity = 2.0, unitCost = 100L)
        val issued = MovingAverageCosting.issue(opening, quantity = 5.0)

        assertEquals(500L, issued.recognizedCost)
        assertEquals(-3.0, issued.state.quantity, 0.000001)
        assertEquals(-300L, issued.state.inventoryValue)
        assertEquals(100L, issued.state.lastKnownUnitCost)
    }

    @Test
    fun partialReceiptAgainstNegativeStockKeepsRemainingDeficitAndReportsVariance() {
        val negative = MovingAverageCosting.issue(
            MovingAverageCosting.opening(quantity = 0.0, unitCost = 100L),
            quantity = 5.0
        ).state

        val receipt = MovingAverageCosting.receive(negative, quantity = 3.0, unitCost = 120L)

        assertEquals(-2.0, receipt.state.quantity, 0.000001)
        assertEquals(-200L, receipt.state.inventoryValue)
        assertEquals(100L, receipt.state.lastKnownUnitCost)
        assertEquals(60L, receipt.costVariance)
    }

    @Test
    fun exactReceiptAgainstNegativeStockClearsQuantityAndRecognizesVariance() {
        val negative = MovingAverageCosting.issue(
            MovingAverageCosting.opening(quantity = 0.0, unitCost = 100L),
            quantity = 5.0
        ).state

        val receipt = MovingAverageCosting.receive(negative, quantity = 5.0, unitCost = 120L)

        assertEquals(0.0, receipt.state.quantity, 0.000001)
        assertEquals(0L, receipt.state.inventoryValue)
        assertEquals(100L, receipt.costVariance)
    }

    @Test
    fun receiptAboveNegativeStockStartsNewPositiveInventoryAtActualCost() {
        val negative = MovingAverageCosting.issue(
            MovingAverageCosting.opening(quantity = 0.0, unitCost = 100L),
            quantity = 5.0
        ).state

        val receipt = MovingAverageCosting.receive(negative, quantity = 8.0, unitCost = 120L)

        assertEquals(3.0, receipt.state.quantity, 0.000001)
        assertEquals(360L, receipt.state.inventoryValue)
        assertEquals(120L, receipt.state.averageUnitCost)
        assertEquals(100L, receipt.costVariance)
    }

    @Test
    fun salesReturnUsesOriginalSaleCostRatherThanCurrentPurchaseCost() {
        val current = MovingAverageCosting.opening(quantity = 5.0, unitCost = 180L)
        val returned = MovingAverageCosting.returnFromSale(current, quantity = 2.0, originalSaleUnitCost = 120L)

        assertEquals(7.0, returned.state.quantity, 0.000001)
        assertEquals(1_140L, returned.state.inventoryValue)
        assertEquals(162L, returned.state.averageUnitCost)
    }

    @Test
    fun purchaseReturnIssuesAtCurrentMovingAverage() {
        val current = MovingAverageCosting.opening(quantity = 10.0, unitCost = 150L)
        val returned = MovingAverageCosting.returnToSupplier(current, quantity = 2.0)

        assertEquals(300L, returned.recognizedCost)
        assertEquals(8.0, returned.state.quantity, 0.000001)
        assertEquals(1_200L, returned.state.inventoryValue)
        assertEquals(150L, returned.state.averageUnitCost)
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidNegativeReceiptQuantityIsRejected() {
        MovingAverageCosting.receive(
            MovingAverageCosting.opening(quantity = 2.0, unitCost = 100L),
            quantity = -1.0,
            unitCost = 100L
        )
    }

    @Test
    fun replaySortsEventsAndPreservesOriginalSaleCostForReturns() {
        val replayed = MovingAverageCosting.replay(
            listOf(
                MovingAverageCosting.Event("sale", 30L, 0L, MovingAverageCosting.EventKind.ISSUE, 2.0),
                MovingAverageCosting.Event("purchase", 20L, 0L, MovingAverageCosting.EventKind.RECEIPT, 4.0, 200L),
                MovingAverageCosting.Event("opening", 10L, 0L, MovingAverageCosting.EventKind.OPENING, 4.0, 100L),
                MovingAverageCosting.Event("sale-return", 40L, 0L, MovingAverageCosting.EventKind.SALES_RETURN, 1.0, 100L)
            )
        )

        assertEquals(4, replayed.size)
        assertEquals("opening", replayed[0].event.sourceKey)
        assertEquals("purchase", replayed[1].event.sourceKey)
        assertEquals("sale", replayed[2].event.sourceKey)
        assertEquals(300L, replayed[2].recognizedCost)
        assertEquals("sale-return", replayed[3].event.sourceKey)
        assertEquals(1_000L, replayed[3].state.inventoryValue)
        assertEquals(7.0, replayed[3].state.quantity, 0.000001)
    }

    @Test
    fun unknownOpeningCostDoesNotPretendNegativeStockHasZeroCost() {
        val unknownOpening = MovingAverageCosting.opening(
            quantity = 0.0,
            unitCost = 0L,
            costIsKnown = false
        )
        val issue = MovingAverageCosting.issue(unknownOpening, quantity = 3.0)

        assertEquals(-3.0, issue.state.quantity, 0.000001)
        assertEquals(0L, issue.recognizedCost)
        assertEquals(false, issue.recognizedCostKnown)
        assertEquals(false, issue.state.hasKnownUnitCost)

        val receipt = MovingAverageCosting.receive(issue.state, quantity = 1.0, unitCost = 120L)
        assertEquals(-2.0, receipt.state.quantity, 0.000001)
        assertEquals(false, receipt.costVarianceKnown)
        assertEquals(false, receipt.state.hasKnownUnitCost)
    }

    @Test
    fun receiptThatClearsUnknownDeficitEstablishesKnownCostForNewSurplus() {
        val unknown = MovingAverageCosting.opening(0.0, 0L, costIsKnown = false)
        val deficit = MovingAverageCosting.issue(unknown, 2.0).state
        val receipt = MovingAverageCosting.receive(deficit, 3.0, 150L)

        assertEquals(1.0, receipt.state.quantity, 0.000001)
        assertEquals(150L, receipt.state.inventoryValue)
        assertEquals(150L, receipt.state.averageUnitCost)
        assertEquals(true, receipt.state.hasKnownUnitCost)
        assertEquals(false, receipt.costVarianceKnown)
    }


    @Test
    fun replayWithoutOpeningCostMarksEarlyNegativeIssueAsUnknown() {
        val replayed = MovingAverageCosting.replay(
            listOf(
                MovingAverageCosting.Event(
                    "sale-before-opening",
                    10L,
                    0L,
                    MovingAverageCosting.EventKind.ISSUE,
                    2.0
                ),
                MovingAverageCosting.Event(
                    "later-receipt",
                    20L,
                    0L,
                    MovingAverageCosting.EventKind.RECEIPT,
                    1.0,
                    150L
                )
            )
        )

        assertEquals(-2.0, replayed[0].state.quantity, 0.000001)
        assertEquals(false, replayed[0].recognizedCostKnown)
        assertEquals(false, replayed[0].state.hasKnownUnitCost)
        assertEquals(-1.0, replayed[1].state.quantity, 0.000001)
        assertEquals(false, replayed[1].costVarianceKnown)
        assertEquals(false, replayed[1].state.hasKnownUnitCost)
    }


    @Test
    fun replayAcceptsNegativeOpeningBalanceAndKeepsItsCostStatus() {
        val replayed = MovingAverageCosting.replay(
            listOf(
                MovingAverageCosting.Event(
                    "negative-opening",
                    1L,
                    0L,
                    MovingAverageCosting.EventKind.OPENING,
                    -4.0,
                    125L,
                    unitCostKnown = true
                ),
                MovingAverageCosting.Event(
                    "later-receipt",
                    2L,
                    0L,
                    MovingAverageCosting.EventKind.RECEIPT,
                    2.0,
                    150L
                )
            )
        )

        assertEquals(-4.0, replayed[0].state.quantity, 0.000001)
        assertEquals(-500L, replayed[0].state.inventoryValue)
        assertEquals(true, replayed[0].state.hasKnownUnitCost)
        assertEquals(-2.0, replayed[1].state.quantity, 0.000001)
        assertEquals(-250L, replayed[1].state.inventoryValue)
        assertEquals(50L, replayed[1].costVariance)
        assertEquals(true, replayed[1].costVarianceKnown)
    }

    @Test(expected = IllegalArgumentException::class)
    fun replayRejectsNegativeQuantityForNonOpeningEvents() {
        MovingAverageCosting.replay(
            listOf(
                MovingAverageCosting.Event(
                    "invalid-sale",
                    1L,
                    0L,
                    MovingAverageCosting.EventKind.ISSUE,
                    -2.0
                )
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun replayRejectsDuplicateSourceKeys() {
        val event = MovingAverageCosting.Event(
            "duplicate", 1L, 0L, MovingAverageCosting.EventKind.OPENING, 1.0, 100L
        )
        MovingAverageCosting.replay(listOf(event, event.copy(occurredAt = 2L)))
    }


    @Test
    fun unknownCostSalesReturnRemainsInSeparateUnknownLayer() {
        val known = MovingAverageCosting.opening(5.0, 100L)
        val returned = MovingAverageCosting.returnFromSale(
            known, quantity = 2.0, originalSaleUnitCost = 0L,
            originalSaleCostKnown = false
        )
        assertEquals(7.0, returned.state.quantity, 0.000001)
        assertEquals(5.0, returned.state.knownQuantity, 0.000001)
        assertEquals(2.0, returned.state.unknownQuantity, 0.000001)
        assertEquals(500L, returned.state.inventoryValue)
        assertEquals(100L, returned.state.averageUnitCost)
    }

    @Test
    fun salesConsumeUnknownLayerBeforeKnownLayerAndMarkCostIncomplete() {
        val known = MovingAverageCosting.opening(5.0, 100L)
        val mixed = MovingAverageCosting.returnFromSale(known, 2.0, 0L, false).state
        val sale = MovingAverageCosting.issue(mixed, 3.0)
        assertEquals(4.0, sale.state.knownQuantity, 0.000001)
        assertEquals(0.0, sale.state.unknownQuantity, 0.000001)
        assertEquals(100L, sale.recognizedCost)
        assertEquals(false, sale.recognizedCostKnown)
        assertEquals(400L, sale.state.inventoryValue)
    }

    @Test
    fun unknownHistoricalSalesReturnReplayDoesNotCreateZeroCostKnownStock() {
        val replayed = MovingAverageCosting.replay(listOf(
            MovingAverageCosting.Event("opening", 1L, 0L,
                MovingAverageCosting.EventKind.OPENING, 4.0, 100L),
            MovingAverageCosting.Event("historical-return", 2L, 0L,
                MovingAverageCosting.EventKind.SALES_RETURN, 2.0, 0L, false)
        ))
        val state = replayed.last().state
        assertEquals(4.0, state.knownQuantity, 0.000001)
        assertEquals(2.0, state.unknownQuantity, 0.000001)
        assertEquals(400L, state.inventoryValue)
        assertEquals(100L, state.averageUnitCost)
    }

    @Test
    fun knownReceiptCoversUnknownShortageWithoutInventingVariance() {
        val shortage = MovingAverageCosting.issue(
            MovingAverageCosting.opening(0.0, 0L, false), 3.0
        ).state
        val receipt = MovingAverageCosting.receive(shortage, 4.0, 150L)
        assertEquals(1.0, receipt.state.knownQuantity, 0.000001)
        assertEquals(0.0, receipt.state.unknownQuantity, 0.000001)
        assertEquals(150L, receipt.state.inventoryValue)
        assertEquals(false, receipt.costVarianceKnown)
    }

    @Test
    fun supplierReturnConsumesKnownWeightedAverageBeforeUnknownLayer() {
        val known = MovingAverageCosting.opening(5.0, 100L)
        val mixed = MovingAverageCosting.returnFromSale(known, 2.0, 0L, false).state
        val returned = MovingAverageCosting.returnToSupplier(mixed, 2.0)
        assertEquals(3.0, returned.state.knownQuantity, 0.000001)
        assertEquals(2.0, returned.state.unknownQuantity, 0.000001)
        assertEquals(200L, returned.recognizedCost)
        assertEquals(true, returned.recognizedCostKnown)
    }


    @Test
    fun salesReturnReportsReversedHistoricalCost() {
        val stock = MovingAverageCosting.opening(5.0, 180L)
        val returned = MovingAverageCosting.returnFromSale(
            stock, quantity = 2.0, originalSaleUnitCost = 120L
        )
        assertEquals(240L, returned.recognizedCost)
        assertEquals(true, returned.recognizedCostKnown)
        assertEquals(1_140L, returned.state.inventoryValue)
    }

    @Test
    fun unknownHistoricalSalesReturnMarksReversedCostUnknown() {
        val stock = MovingAverageCosting.opening(5.0, 180L)
        val returned = MovingAverageCosting.returnFromSale(
            stock, quantity = 2.0, originalSaleUnitCost = 0L,
            originalSaleCostKnown = false
        )
        assertEquals(0L, returned.recognizedCost)
        assertEquals(false, returned.recognizedCostKnown)
        assertEquals(5.0, returned.state.knownQuantity, 0.000001)
        assertEquals(2.0, returned.state.unknownQuantity, 0.000001)
    }


    @Test(expected = IllegalArgumentException::class)
    fun receiptRejectsQuantityLayerOverflow() {
        val opening = MovingAverageCosting.opening(
            quantity = Double.MAX_VALUE,
            unitCost = 0L
        )
        MovingAverageCosting.receive(
            opening,
            quantity = Double.MAX_VALUE,
            unitCost = 0L
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun moneyConversionRejectsDoubleRepresentationOfLongOverflow() {
        // Long.MAX_VALUE rounds to 2^63 as a Double; accepting it would silently
        // saturate Double.toLong() instead of preserving the exact monetary value.
        MovingAverageCosting.opening(quantity = 1.0, unitCost = Long.MAX_VALUE)
    }

    @Test
    fun exactReceiptTotalCostIsPreservedAcrossFractionalIssues() {
        val received = MovingAverageCosting.receive(
            MovingAverageCosting.opening(0.0, 0L, costIsKnown = false),
            quantity = 0.3,
            unitCost = 333L,
            totalCost = 100L
        )
        val first = MovingAverageCosting.issue(received.state, 0.1)
        val second = MovingAverageCosting.issue(first.state, 0.2)

        assertEquals(33L, first.recognizedCost)
        assertEquals(67L, second.recognizedCost)
        assertEquals(100L, first.recognizedCost + second.recognizedCost)
        assertEquals(0L, second.state.inventoryValue)
        assertEquals(0.0, second.state.quantity, 0.000001)
    }

    @Test
    fun inventoryQuantitySumsRejectNonFiniteValuesAndOverflow() {
        assertEquals(3.5, MovingAverageCosting.sumQuantities(listOf(1.25, 2.25)), 0.0)
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            MovingAverageCosting.sumQuantities(listOf(Double.MAX_VALUE, Double.MAX_VALUE))
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            MovingAverageCosting.sumQuantities(listOf(Double.NaN))
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            MovingAverageCosting.sumQuantities(listOf(Double.POSITIVE_INFINITY))
        }
    }

}
