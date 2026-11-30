package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

object PaymentMethod {
    const val CASH = "نقدی"
    const val POS = "کارتخوان"
    const val TRANSFER = "حواله_بانکی"
    const val CHEQUE = "چک"
    const val RECEIVED_CHEQUE = "چک_دریافتی"
    // Used only for non-cash accounting events such as inventory write-offs; not an invoice payment option.
    const val NON_CASH = "غیرنقدی"
}

@Entity(
    tableName = "invoice_payments",
    foreignKeys = [
        ForeignKey(
            entity = Invoice::class,
            parentColumns = ["id"],
            childColumns = ["invoiceId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["invoiceId"]),
        Index(value = ["method"])
    ]
)
data class InvoicePayment(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val invoiceId: Long = 0,
    val invoiceNumber: String = "",
    val method: String, // نقدی, کارتخوان, حواله_بانکی, چک
    val amount: Long,
    val bankAccountId: Long? = null,
    val bankAccountTitle: String = "",
    val chequeId: Long? = null,
    val trackingNumber: String = "", // شماره پیگیری حواله / کارتخوان یا شماره چک
    val notes: String = ""
)
