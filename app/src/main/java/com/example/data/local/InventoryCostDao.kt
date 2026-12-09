package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface InventoryCostDao {
    @Query("SELECT * FROM inventory_cost_balances ORDER BY productId ASC")
    fun observeAllBalances(): Flow<List<InventoryCostBalance>>

    @Query("SELECT * FROM inventory_cost_balances WHERE productId = :productId")
    suspend fun getBalance(productId: Long): InventoryCostBalance?

    @Query("SELECT * FROM inventory_cost_balances ORDER BY productId ASC")
    suspend fun getAllBalances(): List<InventoryCostBalance>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBalance(balance: InventoryCostBalance)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBalances(balances: List<InventoryCostBalance>)

    @Query("DELETE FROM inventory_cost_balances WHERE productId = :productId")
    suspend fun deleteBalance(productId: Long)

    @Query("SELECT * FROM inventory_cost_movements WHERE productId = :productId ORDER BY occurredAt ASC, sequence ASC, id ASC")
    suspend fun getMovementsForProduct(productId: Long): List<InventoryCostMovement>

    @Query("SELECT * FROM inventory_cost_movements ORDER BY productId ASC, occurredAt ASC, sequence ASC, id ASC")
    suspend fun getAllMovements(): List<InventoryCostMovement>

    @Query("SELECT * FROM inventory_cost_movements WHERE productId = :productId AND sourceKey = :sourceKey LIMIT 1")
    suspend fun getMovementBySource(productId: Long, sourceKey: String): InventoryCostMovement?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertMovement(movement: InventoryCostMovement): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertMovements(movements: List<InventoryCostMovement>)

    @Query("DELETE FROM inventory_cost_movements WHERE productId = :productId AND sourceKey = :sourceKey")
    suspend fun deleteMovementBySource(productId: Long, sourceKey: String)

    @Query("DELETE FROM inventory_cost_movements WHERE productId = :productId")
    suspend fun deleteMovementsForProduct(productId: Long)
}
