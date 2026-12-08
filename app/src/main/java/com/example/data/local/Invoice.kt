package com.example.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "invoices",
    indices = [
        Index(value = ["invoiceNumber"], unique = true),
        Index(value = ["customerId"]),
        Index(value = ["timestamp"])
    ]
)
data class Invoice(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val invoiceNumber: String, // شماره فاکتور یکتا
    val type: String = "فروش", // فروش, خرید, برگشت_فروش, برگشت_خرید
    val customerId: Long = 0,
    val customerName: String = "",
    val dateShamsi: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    val dueDateShamsi: String = "", // تاریخ سررسید تسویه
    val subtotal: Long = 0L, // جمع اقلام
    val discountAmount: Long = 0L, // مبلغ تخفیف کل
    val taxAmount: Long = 0L, // مبلغ مالیات همین فاکتور
    @ColumnInfo(defaultValue = "0.0")
    val taxPercent: Double = 0.0, // نرخ مالیات ثبت‌شده برای همین فاکتور؛ مستقل از تنظیمات پیش‌فرض
    val purchaseTaxRecoverable: Boolean? = null, // null یعنی وضعیت مالیاتی خرید هنوز مشخص نشده است
    val finalTotal: Long = 0L, // مبلغ نهایی قابل پرداخت
    val paidAmount: Long = 0L, // مبلغ پرداخت شده
    val remainingBalance: Long = 0L, // مانده بدهی / بستانکاری فاکتور
    val paymentMethod: String = "نقدی", // نقدی, کارتخوان, واریز بانکی, نسیه/اعتباری
    val bankAccountId: Long? = null,
    val status: String = "قطعی", // پیش‌نویس, قطعی, باطل شده
    val notes: String = "",
    val sourceInvoiceId: Long? = null // فاکتور فروش اصلی برای برگشت فروش
)

@Entity(
    tableName = "invoice_items",
    foreignKeys = [
        ForeignKey(
            entity = Invoice::class,
            parentColumns = ["id"],
            childColumns = ["invoiceId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["invoiceId"])]
)
data class InvoiceItem(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val invoiceId: Long = 0,
    val productId: Long = 0,
    val productName: String = "",
    val unit: String = "عدد",
    val quantity: Double = 1.0,
    val unitPrice: Long = 0L,
    val discount: Long = 0L,
    val totalPrice: Long = 0L, // quantity * unitPrice - discount
    val purchaseUnitCost: Long? = null, // بهای خرید هر واحد در زمان ثبت ردیف فاکتور
    val sourceInvoiceItemId: Long? = null, // ردیف فاکتور فروش اصلی برای برگشت فروش
    val recognizedCost: Long? = null, // کل بهای تمام‌شده شناسایی‌شده ردیف در زمان قطعی‌شدن فروش
    @ColumnInfo(defaultValue = "0")
    val recognizedCostKnown: Boolean = false // عدد صفر بدون این پرچم به معنی بهای قطعی نیست
)
