package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "audit_logs", indices = [Index(value = ["timestamp"]), Index(value = ["entityType", "entityId"])])
data class AuditLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val action: String,
    val entityType: String,
    val entityId: Long? = null,
    val description: String,
    val timestamp: Long = System.currentTimeMillis(),
    val dateShamsi: String
)
