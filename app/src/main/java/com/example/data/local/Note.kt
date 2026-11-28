package com.example.data.local

import androidx.room.Entity
import androidx.room.ColumnInfo
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "notes",
    foreignKeys = [
        ForeignKey(
            entity = Customer::class,
            parentColumns = ["id"],
            childColumns = ["customerId"],
            onDelete = ForeignKey.RESTRICT
        ),
        ForeignKey(
            entity = Invoice::class,
            parentColumns = ["id"],
            childColumns = ["invoiceId"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [
        Index(value = ["isPinned"]),
        Index(value = ["isDone"]),
        Index(value = ["dueDateShamsi"]),
        Index(value = ["customerId"]),
        Index(value = ["invoiceId"])
    ]
)
data class Note(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val title: String,
    val content: String,
    val dateShamsi: String, // تاریخ ایجاد شمسی
    val dueDateShamsi: String = "", // تاریخ سررسید یا یادآوری
    val timestamp: Long = System.currentTimeMillis(),
    val isDone: Boolean = false,
    val priority: String = "عادی", // عادی, مهم, فوری
    val isPinned: Boolean = false,
    @ColumnInfo(defaultValue = "0") val isPrivateReminder: Boolean = false, // در حالت خصوصی، متن و عنوان یادداشت در یادآوری نمایش داده نمی‌شود
    val customerId: Long? = null,
    val invoiceId: Long? = null
)
