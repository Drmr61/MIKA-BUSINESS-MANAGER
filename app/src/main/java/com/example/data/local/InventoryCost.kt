package com.example.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Current weighted-average inventory cost state for one stock-tracked product.
 * Monetary values are stored in the app's smallest currency unit (Long).
 */
@Entity(tableName = "inventory_cost_balances")
data class InventoryCostBalance(
    @PrimaryKey
    val productId: Long,
    val quantity: Double,
    val inventoryValue: Long,
    val averageUnitCost: Long,
    val lastKnownUnitCost: Long,
    @ColumnInfo(defaultValue = "0")
    val hasKnownUnitCost: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis(),
    // Persist the engine's separate layers; net quantity/value alone cannot
    // reconstruct unknown stock and provisional negative-stock valuation.
    @ColumnInfo(defaultValue = "0.0")
    val knownQuantity: Double = 0.0,
    @ColumnInfo(defaultValue = "0.0")
    val unknownQuantity: Double = 0.0,
    @ColumnInfo(defaultValue = "0.0")
    val shortageQuantity: Double = 0.0,
    @ColumnInfo(defaultValue = "0")
    val knownInventoryValue: Long = 0L,
    @ColumnInfo(defaultValue = "0")
    val shortageProvisionalValue: Long = 0L
)

/**
 * Auditable, replayable cost event. sourceKey makes applying the same source twice
 * detectable and prevents duplicate costing during invoice edits or restore.
 */
@Entity(
    tableName = "inventory_cost_movements",
    indices = [
        Index(value = ["productId", "occurredAt", "sequence"]),
        Index(value = ["productId", "sourceKey"], unique = true)
    ]
)
data class InventoryCostMovement(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val productId: Long,
    val sourceKey: String,
    val sourceType: String,
    val sourceId: Long,
    val sourceLineId: Long = 0L,
    val occurredAt: Long,
    val sequence: Long = 0L,
    val quantityDelta: Double,
    val unitCost: Long,
    val recognizedCost: Long,
    val costVariance: Long,
    @ColumnInfo(defaultValue = "0")
    val unitCostKnown: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val recognizedCostKnown: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val costVarianceKnown: Boolean = false,
    val resultingQuantity: Double,
    val resultingInventoryValue: Long,
    val averageUnitCost: Long,
    val lastKnownUnitCost: Long,
    @ColumnInfo(defaultValue = "0.0")
    val resultingKnownQuantity: Double = 0.0,
    @ColumnInfo(defaultValue = "0.0")
    val resultingUnknownQuantity: Double = 0.0,
    @ColumnInfo(defaultValue = "0.0")
    val resultingShortageQuantity: Double = 0.0,
    @ColumnInfo(defaultValue = "0")
    val resultingKnownInventoryValue: Long = 0L,
    @ColumnInfo(defaultValue = "0")
    val resultingShortageProvisionalValue: Long = 0L,
    @ColumnInfo(defaultValue = "0")
    val resultingHasKnownUnitCost: Boolean = false,
    /** Exact source total for incoming events; null for legacy/unit-only movements. */
    val totalCost: Long? = null
)
