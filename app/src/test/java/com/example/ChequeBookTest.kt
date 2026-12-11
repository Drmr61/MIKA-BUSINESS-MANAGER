package com.example

import com.example.data.local.ChequeBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChequeBookTest {
    private fun book(start: Long = 1000L, end: Long = 1005L) = ChequeBook(
        bankTitle = "بانک نمونه",
        seriesNumber = "SERIES-1",
        startNumber = start,
        endNumber = end,
        totalLeaves = (end - start + 1).toInt()
    )

    @Test
    fun suggestsLowestAvailableNumberWhenLeavesWereUsedOutOfOrder() {
        assertEquals(1000L, book().nextAvailableLeaf(setOf(1002L, 1004L), emptySet()))
    }

    @Test
    fun skipsBothIssuedAndVoidedLeaves() {
        assertEquals(
            1003L,
            book().nextAvailableLeaf(setOf(1000L, 1002L), setOf(1001L))
        )
    }

    @Test
    fun returnsNullWhenEveryLeafIsIssuedOrVoided() {
        assertNull(
            book().nextAvailableLeaf(
                issuedLeafNumbers = setOf(1000L, 1002L, 1004L),
                voidedLeafNumbers = setOf(1001L, 1003L, 1005L)
            )
        )
    }

    @Test
    fun ignoresNumbersOutsideThisBookRange() {
        assertEquals(
            1000L,
            book().nextAvailableLeaf(setOf(999L, 1006L), emptySet())
        )
    }

    @Test
    fun rejectsInvalidNumberRanges() {
        assertNull(book(start = 1005L, end = 1000L).nextAvailableLeaf(emptySet(), emptySet()))
    }
}
