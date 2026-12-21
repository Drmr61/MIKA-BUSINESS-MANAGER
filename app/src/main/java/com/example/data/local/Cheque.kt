package com.example.data.local

import androidx.room.Entity
import androidx.room.ColumnInfo
import androidx.room.Index
import androidx.room.PrimaryKey

object ChequeStatus {
    const val PENDING = "در_انتظار_وصول"
    const val CLEARED = "وصول_شده"
    const val BOUNCED = "برگشتی"
    const val REFUNDED = "مسترد_شده"
    const val TRANSFERRED = "خرج_شده"
    const val VOIDED = "باطل_شده"

    /** Only transitions with fully-defined accounting effects are allowed. */
    fun canTransition(from: String, to: String): Boolean = when (from) {
        PENDING -> to == CLEARED || to == BOUNCED || to == REFUNDED || to == VOIDED || to == TRANSFERRED
        CLEARED -> to == BOUNCED || to == REFUNDED || to == VOIDED
        BOUNCED, REFUNDED, TRANSFERRED, VOIDED -> false
        else -> false
    }
}

object ChequeType {
    const val RECEIVABLE = "دریافتی" // چک‌های دریافتی از مشتریان
    const val PAYABLE = "پرداختی"    // چک‌های صادره/پرداختی خودمان به تأمین‌کنندگان
}

@Entity(
    tableName = "cheques",
    indices = [
        Index(value = ["chequeNumber"]),
        Index(value = ["dueDateShamsi"]),
        Index(value = ["status"]),
        Index(value = ["customerId"]),
        Index(value = ["type"]),
        Index(value = ["chequeBookId"])
    ]
)
data class Cheque(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val chequeNumber: String, // شماره چک / شناسه صیادی
    val amount: Long, // مبلغ چک
    val bankName: String, // نام بانک صادرکننده
    val branchName: String = "", // نام یا کد شعبه
    val drawerName: String = "", // نام صاحب یا صادرکننده چک
    val issueDateShamsi: String = "", // تاریخ صدور شمسی
    val dueDateShamsi: String, // تاریخ سررسید شمسی (مثلاً ۱۴۰۳/۰۹/۱۵)
    val status: String = ChequeStatus.PENDING, // در_انتظار_وصول, وصول_شده, برگشتی, مسترد_شده, باطل_شده, خرج_شده
    val type: String = ChequeType.RECEIVABLE, // دریافتی (از مشتری) یا پرداختی (به تأمین‌کننده)
    val customerId: Long? = null, // طرف حساب واگذارکننده یا دریافت‌کننده (مشتری یا تأمین‌کننده)
    val customerName: String = "",
    val invoiceNumber: String = "", // شماره فاکتور مربوطه در صورت وجود
    val invoiceId: Long? = null,
    val depositedBankAccountId: Long? = null, // حسابی که چک به آن واریز/وصول شده یا حسابی که چک از آن صادر شده
    val clearedDateShamsi: String = "", // تاریخ وصول چک
    val notes: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    val dateShamsi: String = "", // تاریخ دریافت / ثبت چک
    val chequeBookId: Long? = null, // شناسه دسته‌چک صادرشده در صورت وجود
    @ColumnInfo(defaultValue = "''") val transferredToName: String = "", // شخصی که چک به او واگذار شده است
    @ColumnInfo(defaultValue = "''") val transferredDateShamsi: String = "", // تاریخ واگذاری شمسی
    @ColumnInfo(defaultValue = "''") val transferNotes: String = "" // توضیحات واگذاری
)

