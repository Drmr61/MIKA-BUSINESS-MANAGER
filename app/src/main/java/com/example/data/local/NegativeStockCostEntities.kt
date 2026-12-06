package com.example.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Immutable source record for a sale line that pushed a product below zero stock.
 * Quantities are stored as decimal strings to preserve fractional units exactly.
 * openQuantity is the remaining uncovered quantity, not a cached stock balance.
 */
@Entity(
    tableName = "negative_stock_shortage_layers",
    indices = [
        Index(value = ["productId", "createdAt", "sourceInvoiceId", "sourceInvoiceItemId"]),
        Index(value = ["sourceInvoiceId"]),
        Index(value = ["sourceInvoiceItemId"], unique = true)
    ]
)
data class NegativeStockShortageLayerEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val productId: Long,
    val sourceInvoiceId: Long,
    val sourceInvoiceItemId: Long,
    val createdAt: Long,
    val originalQuantity: String,
    @ColumnInfo(defaultValue = "'0'")
    val returnedQuantity: String = "0",
    val openQuantity: String,
    val provisionalUnitCost: Long
)

/**
 * Append-only costing ledger. ALLOCATION entries connect later purchase receipts
 * to earlier shortages; REVERSAL entries compensate allocations after sales returns.
 * idempotencyKey is unique so retries cannot apply the same financial adjustment twice.
 */
@Entity(
    tableName = "negative_stock_cost_allocations",
    foreignKeys = [
        ForeignKey(
            entity = NegativeStockShortageLayerEntity::class,
            parentColumns = ["id"],
            childColumns = ["shortageLayerId"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [
        Index(value = ["idempotencyKey"], unique = true),
        Index(value = ["shortageLayerId", "id"]),
        Index(value = ["purchaseInvoiceItemId"]),
        Index(value = ["sourceInvoiceId"]),
        Index(value = ["purchaseInvoiceId"]),
        Index(value = ["sourceInvoiceItemId"]),
        Index(value = ["sourceReturnInvoiceId"]),
        Index(value = ["sourceReturnInvoiceItemId"])
    ]
)
data class NegativeStockCostAllocationEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val idempotencyKey: String,
    val entryType: String,
    val shortageLayerId: Long,
    val productId: Long,
    val sourceInvoiceId: Long,
    val sourceInvoiceItemId: Long,
    val purchaseInvoiceId: Long,
    val purchaseInvoiceItemId: Long,
    val allocatedQuantity: String,
    val provisionalUnitCost: Long,
    val actualUnitCost: Long,
    val adjustmentAmount: Long,
    val createdAt: Long,
    val reversesAllocationId: Long? = null,
    val sourceReturnInvoiceId: Long? = null,
    val sourceReturnInvoiceItemId: Long? = null
)

@Dao
interface NegativeStockCostDao {
    @Query("""
        SELECT * FROM negative_stock_shortage_layers
        WHERE productId = :productId AND openQuantity != '0'
        ORDER BY createdAt ASC, sourceInvoiceId ASC, sourceInvoiceItemId ASC, id ASC
    """)
    suspend fun getOpenShortageLayers(productId: Long): List<NegativeStockShortageLayerEntity>

    @Query("SELECT * FROM negative_stock_shortage_layers WHERE sourceInvoiceItemId = :invoiceItemId LIMIT 1")
    suspend fun getShortageLayerForSourceItem(invoiceItemId: Long): NegativeStockShortageLayerEntity?

    @Query("SELECT * FROM negative_stock_shortage_layers WHERE id = :id LIMIT 1")
    suspend fun getShortageLayerById(id: Long): NegativeStockShortageLayerEntity?

    @Query("SELECT * FROM negative_stock_shortage_layers WHERE sourceInvoiceId = :invoiceId ORDER BY id ASC")
    suspend fun getShortageLayersForSourceInvoice(invoiceId: Long): List<NegativeStockShortageLayerEntity>

    @Query("SELECT * FROM negative_stock_cost_allocations WHERE sourceInvoiceId = :invoiceId ORDER BY id ASC")
    suspend fun getEntriesForSourceInvoice(invoiceId: Long): List<NegativeStockCostAllocationEntity>

    @Query("SELECT * FROM negative_stock_cost_allocations WHERE purchaseInvoiceId = :invoiceId ORDER BY id ASC")
    suspend fun getEntriesForPurchaseInvoice(invoiceId: Long): List<NegativeStockCostAllocationEntity>

    @Query("SELECT * FROM negative_stock_cost_allocations WHERE sourceReturnInvoiceId = :returnInvoiceId ORDER BY id ASC")
    suspend fun getEntriesForReturnInvoice(returnInvoiceId: Long): List<NegativeStockCostAllocationEntity>


    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertShortageLayer(layer: NegativeStockShortageLayerEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertShortageLayers(layers: List<NegativeStockShortageLayerEntity>): List<Long>

    @Query("""
        UPDATE negative_stock_shortage_layers
        SET openQuantity = :newOpenQuantity, returnedQuantity = :newReturnedQuantity
        WHERE id = :id
          AND openQuantity = :expectedOpenQuantity
          AND returnedQuantity = :expectedReturnedQuantity
    """)
    suspend fun updateReturnAndOpenQuantitiesIfUnchanged(
        id: Long,
        expectedOpenQuantity: String,
        newOpenQuantity: String,
        expectedReturnedQuantity: String,
        newReturnedQuantity: String
    ): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCostAllocation(entry: NegativeStockCostAllocationEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCostAllocations(entries: List<NegativeStockCostAllocationEntity>): List<Long>

    @Query("SELECT * FROM negative_stock_cost_allocations WHERE idempotencyKey = :key LIMIT 1")
    suspend fun getAllocationByIdempotencyKey(key: String): NegativeStockCostAllocationEntity?

    @Query("""
        SELECT * FROM negative_stock_cost_allocations
        WHERE sourceInvoiceItemId = :sourceInvoiceItemId
        ORDER BY id ASC
    """)
    suspend fun getEntriesForSourceSaleItem(sourceInvoiceItemId: Long): List<NegativeStockCostAllocationEntity>

    @Query("""
        SELECT * FROM negative_stock_cost_allocations
        WHERE purchaseInvoiceItemId = :purchaseInvoiceItemId
        ORDER BY id ASC
    """)
    suspend fun getEntriesForPurchaseItem(purchaseInvoiceItemId: Long): List<NegativeStockCostAllocationEntity>

    @Query("SELECT * FROM negative_stock_shortage_layers ORDER BY id ASC")
    suspend fun getAllShortageLayersDirect(): List<NegativeStockShortageLayerEntity>

    @Query("""
        SELECT * FROM negative_stock_shortage_layers
        WHERE openQuantity != '0'
        ORDER BY productId ASC, createdAt ASC, sourceInvoiceId ASC, sourceInvoiceItemId ASC, id ASC
    """)
    fun observeOpenShortageLayers(): Flow<List<NegativeStockShortageLayerEntity>>

    @Query("SELECT * FROM negative_stock_cost_allocations ORDER BY id ASC")
    suspend fun getAllCostAllocationsDirect(): List<NegativeStockCostAllocationEntity>

    @Query("SELECT * FROM negative_stock_cost_allocations ORDER BY id ASC")
    fun observeAllCostAllocations(): Flow<List<NegativeStockCostAllocationEntity>>
}
