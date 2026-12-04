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

        val firstValue = requireNotNull(first)
        val secondValue = requireNotNull(second)
        val finalValue = requireNotNull(final)
        assertEquals(0L, firstValue.first)
        assertEquals(10L, firstValue.second)
        assertEquals(0L, secondValue.first)
        assertEquals(10L, secondValue.second)
        assertEquals(1L, finalValue.first)
        assertEquals(9L, finalValue.second)
        assertEquals(1L, firstValue.first + secondValue.first + finalValue.first)
        assertEquals(source.totalPrice, firstValue.second + secondValue.second + finalValue.second)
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

        val firstValue = requireNotNull(first)
        val secondValue = requireNotNull(second)
        val finalValue = requireNotNull(final)
        assertEquals(0L, firstValue.first)
        assertEquals(1L, firstValue.second)
        assertEquals(0L, secondValue.first)
        assertEquals(1L, secondValue.second)
        assertEquals(1L, finalValue.first)
        assertEquals(0L, finalValue.second)
        assertEquals(source.totalPrice, firstValue.second + secondValue.second + finalValue.second)
        assertEquals(source.discount, firstValue.first + secondValue.first + finalValue.first)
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
