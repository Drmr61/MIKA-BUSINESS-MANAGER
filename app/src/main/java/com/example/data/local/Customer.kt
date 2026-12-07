package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "customers")
data class Customer(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val code: String = "",
    val name: String = "",
    val phone: String = "",
    val altPhone: String = "",
    val address: String = "",
    val type: String = "مشتری", // مشتری, تأمین‌کننده, هر دو
    val creditLimit: Long = 0L,
    val currentBalance: Long = 0L, // مثبت: بدهکار به ما (طلب ما)، منفی: بستانکار از ما (بدهی ما)
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis()
)
