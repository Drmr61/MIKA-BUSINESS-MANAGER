package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Append-only inventory asset and cost-of-sales valuation journal.
 *
 * Monetary and quantity values are canonical BigDecimal strings. This entity
 * intentionally does not use Double or Long for valuation arithmetic.
 */
@Entity(
    tableName = "inventory_valuation_entries",
    foreignKeys = [
        ForeignKey(
            entity = Product::class,
            parentColumns = ["id"],
            childColumns = ["productId"],
            onDelete = ForeignKey.RESTRICT
        ),
        ForeignKey(
            entity = StockMovement::class,
            parentColumns = ["id"],
            childColumns = ["stockMovementId"],
            onDelete = ForeignKey.RESTRICT
        ),
        ForeignKey(
            entity = Invoice::class,
            parentColumns = ["id"],
            childColumns = ["sourceInvoiceId"],
            onDelete = ForeignKey.RESTRICT
        ),
        ForeignKey(
            entity = InvoiceItem::class,
            parentColumns = ["id"],
            childColumns = ["sourceInvoiceItemId"],
            onDelete = ForeignKey.RESTRICT
        ),
        ForeignKey(
            entity = NegativeStockCostAllocationEntity::class,
            parentColumns = ["id"],
            childColumns = ["sourceAllocationId"],
            onDelete = ForeignKey.RESTRICT
        ),
        ForeignKey(
            entity = InventoryValuationEntry::class,
            parentColumns = ["id"],
            childColumns = ["reversesEntryId"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [
        Index(value = ["idempotencyKey"], unique = true),
        Index(value = ["productId", "id"]),
        Index(value = ["sourceInvoiceItemId", "id"]),
        Index(value = ["sourceInvoiceId"]),
        Index(value = ["stockMovementId"]),
        Index(value = ["sourceAllocationId"], unique = true),
        Index(value = ["reversesEntryId"])
    ]
)
data class InventoryValuationEntry(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val idempotencyKey: String,
    val productId: Long,
    val stockMovementId: Long? = null,
    val sourceInvoiceId: Long? = null,
    val sourceInvoiceItemId: Long? = null,
    val sourceAllocationId: Long? = null,
    val entryType: String,
    val quantityDelta: String,
    val valueDelta: String,
    val costOfGoodsSoldDelta: String,
    val otherExpenseDelta: String,
    val resultingQuantity: String,
    val resultingValue: String,
    val createdAt: Long,
    val documentDateShamsi: String = "",
    val reversesEntryId: Long? = null,
    val valuationStatus: String,
    val calculationPolicyVersion: Int = 1
)
