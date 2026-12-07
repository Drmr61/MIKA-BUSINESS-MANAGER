package com.example.data.local

import androidx.room.Entity
import androidx.room.ColumnInfo
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "notes",
    indices = [
        Index(value = ["isPinned"]),
        Index(value = ["isDone"]),
        Index(value = ["dueDateShamsi"])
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
    @ColumnInfo(defaultValue = "0") val isPrivateReminder: Boolean = false // در حالت خصوصی، متن و عنوان یادداشت در یادآوری نمایش داده نمی‌شود
)
