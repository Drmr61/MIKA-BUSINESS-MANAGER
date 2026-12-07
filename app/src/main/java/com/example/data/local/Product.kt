package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "products")
data class Product(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val code: String = "",
    val barcode: String = "",
    val name: String = "",
    val category: String = "عمومی",
    val unit: String = "عدد", // عدد, کیلوگرم, بسته, کارتن, متر, لیتر, خدمت
    val purchasePrice: Long = 0L,
    val salePrice: Long = 0L,
    val currentStock: Double = 0.0,
    val minStockAlert: Double = 5.0,
    val isService: Boolean = false,
    val description: String = ""
) {
    val isLowStock: Boolean
        get() = !isService && currentStock <= minStockAlert
}
