package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface InventoryValuationDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entry: InventoryValuationEntry): Long

    @Query("SELECT * FROM inventory_valuation_entries WHERE idempotencyKey = :key LIMIT 1")
    suspend fun findByIdempotencyKey(key: String): InventoryValuationEntry?

    @Query("SELECT * FROM inventory_valuation_entries WHERE id = :id LIMIT 1")
    suspend fun getByIdDirect(id: Long): InventoryValuationEntry?

    @Query("SELECT * FROM inventory_valuation_entries WHERE productId = :productId ORDER BY id ASC")
    fun observeForProduct(productId: Long): Flow<List<InventoryValuationEntry>>

    @Query("SELECT * FROM inventory_valuation_entries WHERE productId = :productId ORDER BY id ASC")
    suspend fun getForProductDirect(productId: Long): List<InventoryValuationEntry>

    @Query("SELECT * FROM inventory_valuation_entries WHERE productId = :productId ORDER BY id DESC LIMIT 1")
    suspend fun getLatestForProductDirect(productId: Long): InventoryValuationEntry?

    @Query("SELECT * FROM inventory_valuation_entries WHERE sourceInvoiceId = :invoiceId ORDER BY id ASC")
    suspend fun getForSourceInvoiceDirect(invoiceId: Long): List<InventoryValuationEntry>

    @Query("SELECT * FROM inventory_valuation_entries WHERE sourceAllocationId = :allocationId LIMIT 1")
    suspend fun getForSourceAllocationDirect(allocationId: Long): InventoryValuationEntry?

    @Query("SELECT * FROM inventory_valuation_entries ORDER BY id ASC")
    suspend fun getAllDirect(): List<InventoryValuationEntry>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(entries: List<InventoryValuationEntry>)
}
