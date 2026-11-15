package com.example.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface AuditLogDao {
    @Query("SELECT * FROM audit_logs ORDER BY timestamp DESC LIMIT 1000") fun observeRecent(): Flow<List<AuditLog>>
    @Query("SELECT * FROM audit_logs ORDER BY timestamp ASC") suspend fun getAllDirect(): List<AuditLog>
    @Insert suspend fun insert(item: AuditLog): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertAll(items: List<AuditLog>)
}
