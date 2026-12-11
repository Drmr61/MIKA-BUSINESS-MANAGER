package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object ChequeTransferStatus {
    const val ACTIVE = "فعال"
    const val RETURNED_TO_BUSINESS = "عودت_به_شرکت"
    const val BANK_BOUNCED = "برگشت_بانکی"
}

object ChequeTransferDestination {
    const val PURCHASE_INVOICE = "فاکتور_خرید"
    const val EXPENSE = "هزینه"
    const val MANUAL = "واگذاری_مستقل"
}

/**
 * Accounting link for one endorsement/spend event.
 *
 * This table deliberately has no cascading foreign keys: transfer history must
 * survive edits/imports of legacy invoices and transactions. Nullable links are
 * retained for manual transfers and legacy records that cannot be resolved safely.
 */
@Entity(
    tableName = "cheque_transfer_records",
    indices = [
        Index(value = ["chequeId"]),
        Index(value = ["sourceInvoicePaymentId"]),
        Index(value = ["destinationInvoicePaymentId"]),
        Index(value = ["destinationFinancialTransactionId"]),
        Index(value = ["status"])
    ]
)
data class ChequeTransferRecord(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val chequeId: Long,
    val sourceInvoiceId: Long? = null,
    val sourceInvoicePaymentId: Long? = null,
    val destinationType: String,
    val destinationInvoiceId: Long? = null,
    val destinationInvoicePaymentId: Long? = null,
    val destinationFinancialTransactionId: Long? = null,
    val recipientName: String,
    val amount: Long,
    val transferredDateShamsi: String,
    val notes: String = "",
    val status: String = ChequeTransferStatus.ACTIVE,
    val returnedDateShamsi: String = "",
    val reversalFinancialTransactionId: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
)
