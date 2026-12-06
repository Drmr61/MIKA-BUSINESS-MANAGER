package com.example.util

import com.example.data.local.InvoiceWithItems

/**
 * Shared labels and presentation rules for invoice preview, PDF and SMS.
 * These are display-only rules; accounting effects remain in the repository.
 */
object InvoicePresentation {

    fun isReceiptOnlySale(data: InvoiceWithItems): Boolean {
        val invoice = data.invoice
        return invoice.type == "فروش" &&
            data.items.isEmpty() &&
            data.payments.isNotEmpty() &&
            invoice.finalTotal == 0L &&
            invoice.paidAmount > 0L
    }

    fun documentTitle(data: InvoiceWithItems): String {
        if (isReceiptOnlySale(data)) return "رسید دریافت وجه از مشتری"
        return when (data.invoice.type) {
            "فروش" -> "فاکتور فروش کالا و خدمات"
            "خرید" -> "فاکتور خرید کالا و خدمات"
            "برگشت_فروش" -> "فاکتور برگشت از فروش"
            "برگشت_خرید" -> "فاکتور برگشت از خرید"
            else -> "سند مالی"
        }
    }

    fun partyLabel(invoiceType: String): String = when (invoiceType) {
        "فروش" -> "خریدار"
        "خرید" -> "فروشنده"
        "برگشت_فروش" -> "مشتری / برگشت‌دهنده"
        "برگشت_خرید" -> "تأمین‌کننده"
        else -> "طرف حساب"
    }

    fun outstandingLabel(invoiceType: String, remainingBalance: Long): String {
        if (remainingBalance == 0L) return ""
        return when (invoiceType) {
            "فروش" -> if (remainingBalance > 0L) "مانده دریافت از مشتری" else "بستانکاری مشتری"
            "خرید" -> if (remainingBalance > 0L) "مانده پرداخت به تأمین‌کننده" else "بستانکاری ما نزد تأمین‌کننده"
            "برگشت_فروش" -> if (remainingBalance > 0L) "مانده پرداخت به مشتری" else "مانده دریافت از مشتری"
            "برگشت_خرید" -> if (remainingBalance > 0L) "مانده دریافت از تأمین‌کننده" else "مانده پرداخت به تأمین‌کننده"
            else -> if (remainingBalance > 0L) "مانده بدهی" else "مانده بستانکاری"
        }
    }

    fun amountForWords(data: InvoiceWithItems): Long =
        if (isReceiptOnlySale(data)) data.invoice.paidAmount else data.invoice.finalTotal

    fun receiptOnlyDescription(data: InvoiceWithItems): String? =
        if (isReceiptOnlySale(data)) {
            "این رسید برای ثبت دریافت وجه از مشتری صادر شده و قلم فروش ندارد."
        } else null
}
