package com.example

import com.example.ui.viewmodel.calculateNetProfit
import com.example.ui.viewmodel.calculateCostOfGoodsSold
import com.example.ui.viewmodel.dashboardMetricsSafely
import com.example.ui.viewmodel.sumFinancialAmounts
import com.example.ui.viewmodel.calculateNetSalesAndPurchases
import com.example.ui.viewmodel.calculateInvoiceGrossProfits
import com.example.data.local.Invoice
import com.example.data.local.InvoiceItem
import org.junit.Assert.assertEquals
import org.junit.Test

class FinancialAggregationTest {
    @Test
    fun financialSumsAcceptValuesWithinLongRange() {
        assertEquals(30L, sumFinancialAmounts(listOf(10L, 20L)))
    }

    @Test
    fun financialSumsRejectPositiveAndNegativeOverflow() {
        assertOverflow { sumFinancialAmounts(listOf(Long.MAX_VALUE, 1L)) }
        assertOverflow { sumFinancialAmounts(listOf(Long.MIN_VALUE, -1L)) }
    }

    @Test
    fun netProfitRejectsPositiveAndNegativeOverflow() {
        assertOverflow { calculateNetProfit(Long.MAX_VALUE, 0L, 1L) }
        assertOverflow { calculateNetProfit(Long.MIN_VALUE, 1L, 0L) }
    }

    @Test
    fun costOfGoodsSoldRejectsPositiveAndNegativeOverflow() {
        assertEquals(70L, calculateCostOfGoodsSold(100L, 30L))
        assertOverflow { calculateCostOfGoodsSold(Long.MAX_VALUE, Long.MIN_VALUE) }
        assertOverflow { calculateCostOfGoodsSold(Long.MIN_VALUE, Long.MAX_VALUE) }
    }

    @Test
    fun dashboardConvertsFinancialOverflowIntoVisibleErrorState() {
        val result = dashboardMetricsSafely {
            calculateNetProfit(Long.MAX_VALUE, 0L, 1L)
            throw AssertionError("Unreachable")
        }
        assertEquals("محدوده محاسبات مالی از ظرفیت عددی مجاز خارج شده است؛ اطلاعات مالی را بررسی کنید.", result.calculationError)
    }

    @Test
    fun dashboardConvertsInvalidInventoryDataIntoVisibleErrorState() {
        val result = dashboardMetricsSafely {
            throw IllegalArgumentException("invalid inventory")
        }
        assertEquals("یکی از مقادیر مالی یا موجودی نامعتبر است؛ اطلاعات ثبت‌شده را بررسی کنید.", result.calculationError)
    }


    @Test
    fun receiptOnlyLegacySalesDoNotInflateRevenueOrGrossProfit() {
        val receiptOnly = Invoice(
            id = 1L,
            invoiceNumber = "RECEIPT-ONLY",
            type = "فروش",
            subtotal = 0L,
            finalTotal = 500L,
            status = "قطعی"
        )
        val sale = Invoice(
            id = 2L,
            invoiceNumber = "ITEMIZED-SALE",
            type = "فروش",
            subtotal = 100L,
            finalTotal = 100L,
            status = "قطعی"
        )
        val saleReturn = Invoice(
            id = 3L,
            invoiceNumber = "ITEMIZED-RETURN",
            type = "برگشت_فروش",
            subtotal = 20L,
            finalTotal = 20L,
            status = "قطعی",
            sourceInvoiceId = 2L
        )
        val items = listOf(
            InvoiceItem(
                invoiceId = 2L,
                quantity = 1.0,
                totalPrice = 100L,
                recognizedCost = 40L,
                recognizedCostKnown = true
            ),
            InvoiceItem(
                invoiceId = 3L,
                quantity = 0.2,
                totalPrice = 20L,
                recognizedCost = 8L,
                recognizedCostKnown = true
            )
        )

        assertEquals(80L to 0L, calculateNetSalesAndPurchases(
            listOf(receiptOnly, sale, saleReturn), items
        ))
        val profits = calculateInvoiceGrossProfits(
            listOf(receiptOnly, sale, saleReturn), items
        )
        assertEquals(setOf(2L, 3L), profits.map { it.invoiceId }.toSet())
        assertEquals(60L, profits.single { it.invoiceId == 2L }.grossProfit)
        assertEquals(-12L, profits.single { it.invoiceId == 3L }.grossProfit)
    }

    @Test
    fun legacyUnitCostFallbackPreservesIntegerPrecisionAboveDoubleRange() {
        val amount = 9_007_199_254_740_999L
        val invoice = Invoice(
            id = 4L,
            invoiceNumber = "LEGACY-LARGE-COST",
            type = "فروش",
            subtotal = amount,
            finalTotal = amount,
            status = "قطعی"
        )
        val item = InvoiceItem(
            invoiceId = 4L,
            quantity = 1.0,
            totalPrice = amount,
            purchaseUnitCost = 9_007_199_254_740_993L,
            recognizedCostKnown = false
        )

        val profit = calculateInvoiceGrossProfits(listOf(invoice), listOf(item)).single()
        assertEquals(6L, profit.grossProfit)
        assertEquals(9_007_199_254_740_993L, profit.costOfGoodsSold)
    }

    private fun assertOverflow(block: () -> Unit) {
        try {
            block()
            throw AssertionError("Expected arithmetic overflow to be rejected")
        } catch (_: ArithmeticException) {
            // Expected: financial totals must never wrap around.
        }
    }
}
