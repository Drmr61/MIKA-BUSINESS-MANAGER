package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "stock_movements",
    indices = [
        Index(value = ["productId"]),
        Index(value = ["timestamp"])
    ]
)
data class StockMovement(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val productId: Long,
    val productName: String,
    val type: String, // ورود_خرید, خروج_فروش, برگشت_خرید, برگشت_فروش, ورود_دستی, خروج_دستی, ضایعات, اصلاح_موجودی, اصلاح_بهای_افتتاحیه
    val quantity: Double, // مقدار تغییر یافته (مثبت برای ورود، منفی برای خروج)
    val previousStock: Double,
    val newStock: Double,
    val unitPrice: Long = 0L,
    // Exact weighted-average cost snapshots used to reverse invoice stock effects safely.
    // Null means the movement predates this costing model and cannot be reversed automatically.
    val previousPurchaseUnitCost: Long? = null,
    val newPurchaseUnitCost: Long? = null,
    val referenceInvoiceNumber: String = "",
    val reason: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    val dateShamsi: String = ""
)
