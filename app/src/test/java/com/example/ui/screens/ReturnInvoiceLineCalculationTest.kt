package com.example.ui.screens

import com.example.data.local.InvoiceItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.math.BigDecimal

class ReturnInvoiceLineCalculationTest {

    @Test
    fun split_returns_recover_all_line_discount_and_gross_rounding() {
        val source = InvoiceItem(
            productId = 1L,
            quantity = 3.0,
            unitPrice = 10L,
            discount = 1L,
            totalPrice = 29L
        )

        val first = calculateReturnInvoiceLineAmounts(source, BigDecimal.ZERO, 1.0)
        val second = calculateReturnInvoiceLineAmounts(source, BigDecimal.ONE, 1.0)
        val final = calculateReturnInvoiceLineAmounts(source, BigDecimal("2"), 1.0)

        assertNotNull(first)
        assertNotNull(second)
        assertNotNull(final)
        assertEquals(0L, first!!.first)
        assertEquals(10L, first.second)
        assertEquals(0L, second!!.first)
        assertEquals(10L, second.second)
        assertEquals(1L, final!!.first)
        assertEquals(9L, final.second)
        assertEquals(1L, first.first + second.first + final.first)
        assertEquals(source.totalPrice, first.second + second.second + final.second)
    }

    @Test
    fun fractional_quantity_returns_allocate_the_final_remainder() {
        val source = InvoiceItem(
            productId = 2L,
            quantity = 0.3,
            unitPrice = 10L,
            discount = 1L,
            totalPrice = 2L
        )

        val first = calculateReturnInvoiceLineAmounts(source, BigDecimal.ZERO, 0.1)
        val second = calculateReturnInvoiceLineAmounts(source, BigDecimal("0.1"), 0.1)
        val final = calculateReturnInvoiceLineAmounts(source, BigDecimal("0.2"), 0.1)

        assertNotNull(first)
        assertNotNull(second)
        assertNotNull(final)
        assertEquals(0L, first!!.first)
        assertEquals(1L, first.second)
        assertEquals(0L, second!!.first)
        assertEquals(1L, second.second)
        assertEquals(1L, final!!.first)
        assertEquals(0L, final.second)
        assertEquals(source.totalPrice, first.second + second.second + final.second)
        assertEquals(source.discount, first.first + second.first + final.first)
    }

    @Test
    fun refuses_a_return_that_exceeds_the_remaining_source_quantity() {
        val source = InvoiceItem(
            productId = 3L,
            quantity = 1.0,
            unitPrice = 100L,
            discount = 0L,
            totalPrice = 100L
        )

        assertNull(
            calculateReturnInvoiceLineAmounts(source, BigDecimal("0.75"), 0.3)
        )
    }
}
