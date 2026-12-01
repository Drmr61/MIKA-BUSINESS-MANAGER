package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "financial_transactions",
    indices = [
        Index(value = ["timestamp"]),
        Index(value = ["customerId"]),
        Index(value = ["bankAccountId"]),
        Index(value = ["toBankAccountId"]),
        Index(value = ["invoicePaymentId"]),
        Index(value = ["reversalOfTransactionId"], unique = true)
    ]
)
data class FinancialTransaction(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val type: String, // دریافت_از_مشتری, پرداخت_به_تأمین_کننده, هزینه, درآمد_متفرقه, انتقال_حساب, تسویه_فاکتور
    val amount: Long,
    val customerId: Long? = null,
    val customerName: String = "",
    val bankAccountId: Long? = null,
    val bankAccountName: String = "",
    val category: String = "", // اجاره, حقوق, قبوض, حمل و نقل, تبلیغات, متفرقه
    val paymentMethod: String = "نقدی", // نقدی, کارتخوان, انتقال بانکی, چک، چک دریافتی، غیرنقدی
    val referenceInvoiceNumber: String = "",
    val trackingNumber: String = "",
    val description: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    val dateShamsi: String = "",
    // Exact source payment row; null for legacy or non-invoice transactions.
    val invoicePaymentId: Long? = null,
    // Destination account for a single-row inter-account transfer; null for other transactions.
    val toBankAccountId: Long? = null,
    // Points from a reversal event to the immutable original financial transaction.
    val reversalOfTransactionId: Long? = null
)
