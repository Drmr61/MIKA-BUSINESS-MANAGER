package com.example.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.math.BigDecimal

/**
 * Room 17 -> 18 cutover.
 *
 * Legacy inventory is imported as ESTIMATED opening value, never represented
 * as historically exact COGS. The preflight deliberately fails closed when
 * existing stock/FIFO history contains orphaned references.
 */
object InventoryValuationMigration {

    /**
     * Room 20 -> 21: index the invoice foreign key used by valuation history.
     * This is an additive schema-only change; no financial rows are rewritten.
     */
    val MIGRATION_20_21 = object : Migration(20, 21) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_inventory_valuation_entries_sourceInvoiceId` " +
                    "ON `inventory_valuation_entries` (`sourceInvoiceId`)"
            )
        }
    }

    /**
     * Room 18 -> 19: one original valuation event may be reversed by several
     * independent partial-return events. Keep the self-reference indexed, but
     * remove its uniqueness constraint; idempotency remains enforced per event.
     */
    val MIGRATION_18_19 = object : Migration(18, 19) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "DROP INDEX IF EXISTS `index_inventory_valuation_entries_reversesEntryId`"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_inventory_valuation_entries_reversesEntryId` " +
                    "ON `inventory_valuation_entries` (`reversesEntryId`)"
            )
        }
    }

    val MIGRATION_17_18 = object : Migration(17, 18) {
        override fun migrate(db: SupportSQLiteDatabase) {
            assertNoRows(
                db,
                """
                SELECT COUNT(*)
                FROM stock_movements sm
                LEFT JOIN products p ON p.id = sm.productId
                WHERE p.id IS NULL
                """.trimIndent(),
                "Room 18 migration stopped: stock movement references a missing product."
            )

            assertNoRows(
                db,
                """
                SELECT COUNT(*)
                FROM negative_stock_shortage_layers l
                LEFT JOIN products p ON p.id = l.productId
                LEFT JOIN invoices i ON i.id = l.sourceInvoiceId
                LEFT JOIN invoice_items ii ON ii.id = l.sourceInvoiceItemId
                WHERE p.id IS NULL
                   OR i.id IS NULL
                   OR ii.id IS NULL
                   OR ii.invoiceId != l.sourceInvoiceId
                   OR ii.productId != l.productId
                """.trimIndent(),
                "Room 18 migration stopped: a FIFO shortage layer has an invalid source link."
            )

            assertNoRows(
                db,
                """
                SELECT COUNT(*)
                FROM negative_stock_cost_allocations a
                LEFT JOIN negative_stock_shortage_layers l ON l.id = a.shortageLayerId
                LEFT JOIN products p ON p.id = a.productId
                LEFT JOIN invoices si ON si.id = a.sourceInvoiceId
                LEFT JOIN invoice_items sii ON sii.id = a.sourceInvoiceItemId
                LEFT JOIN invoices pi ON pi.id = a.purchaseInvoiceId
                LEFT JOIN invoice_items pii ON pii.id = a.purchaseInvoiceItemId
                LEFT JOIN invoices sri ON sri.id = a.sourceReturnInvoiceId
                LEFT JOIN invoice_items srri ON srri.id = a.sourceReturnInvoiceItemId
                WHERE l.id IS NULL
                   OR p.id IS NULL
                   OR si.id IS NULL
                   OR sii.id IS NULL
                   OR sii.invoiceId != a.sourceInvoiceId
                   OR sii.productId != a.productId
                   OR pi.id IS NULL
                   OR pii.id IS NULL
                   OR pii.invoiceId != a.purchaseInvoiceId
                   OR pii.productId != a.productId
                   OR (a.sourceReturnInvoiceId IS NOT NULL AND sri.id IS NULL)
                   OR (a.sourceReturnInvoiceItemId IS NOT NULL AND srri.id IS NULL)
                   OR (a.sourceReturnInvoiceId IS NOT NULL AND srri.invoiceId != a.sourceReturnInvoiceId)
                """.trimIndent(),
                "Room 18 migration stopped: a FIFO cost allocation has an invalid source link."
            )

            db.execSQL(
                "ALTER TABLE `invoice_items` ADD COLUMN `purchaseLineNetValueExact` TEXT"
            )
            db.execSQL(
                "ALTER TABLE `invoice_items` ADD COLUMN `purchaseUnitCostExact` TEXT"
            )
            db.execSQL(
                """
                ALTER TABLE `invoice_items`
                ADD COLUMN `costSnapshotStatus` TEXT NOT NULL DEFAULT 'LEGACY_ESTIMATED'
                """.trimIndent()
            )

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `inventory_valuation_entries` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `idempotencyKey` TEXT NOT NULL,
                    `productId` INTEGER NOT NULL,
                    `stockMovementId` INTEGER,
                    `sourceInvoiceId` INTEGER,
                    `sourceInvoiceItemId` INTEGER,
                    `sourceAllocationId` INTEGER,
                    `entryType` TEXT NOT NULL,
                    `quantityDelta` TEXT NOT NULL,
                    `valueDelta` TEXT NOT NULL,
                    `costOfGoodsSoldDelta` TEXT NOT NULL,
                    `otherExpenseDelta` TEXT NOT NULL,
                    `resultingQuantity` TEXT NOT NULL,
                    `resultingValue` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `documentDateShamsi` TEXT NOT NULL,
                    `reversesEntryId` INTEGER,
                    `valuationStatus` TEXT NOT NULL,
                    `calculationPolicyVersion` INTEGER NOT NULL,
                    FOREIGN KEY(`productId`) REFERENCES `products`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT,
                    FOREIGN KEY(`stockMovementId`) REFERENCES `stock_movements`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT,
                    FOREIGN KEY(`sourceInvoiceId`) REFERENCES `invoices`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT,
                    FOREIGN KEY(`sourceInvoiceItemId`) REFERENCES `invoice_items`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT,
                    FOREIGN KEY(`sourceAllocationId`) REFERENCES `negative_stock_cost_allocations`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT,
                    FOREIGN KEY(`reversesEntryId`) REFERENCES `inventory_valuation_entries`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_inventory_valuation_entries_idempotencyKey` ON `inventory_valuation_entries` (`idempotencyKey`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_inventory_valuation_entries_productId_id` ON `inventory_valuation_entries` (`productId`, `id`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_inventory_valuation_entries_sourceInvoiceItemId_id` ON `inventory_valuation_entries` (`sourceInvoiceItemId`, `id`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_inventory_valuation_entries_stockMovementId` ON `inventory_valuation_entries` (`stockMovementId`)"
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_inventory_valuation_entries_sourceAllocationId` ON `inventory_valuation_entries` (`sourceAllocationId`)"
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_inventory_valuation_entries_reversesEntryId` ON `inventory_valuation_entries` (`reversesEntryId`)"
            )

            seedEstimatedOpeningEntries(db)
        }

        private fun assertNoRows(
            db: SupportSQLiteDatabase,
            sql: String,
            message: String
        ) {
            db.query(sql).use { cursor ->
                check(cursor.moveToFirst() && cursor.getLong(0) == 0L) { message }
            }
        }

        private fun seedEstimatedOpeningEntries(db: SupportSQLiteDatabase) {
            val createdAt = System.currentTimeMillis()
            db.query(
                """
                SELECT id, currentStock, purchasePrice
                FROM products
                WHERE isService = 0 AND currentStock != 0
                ORDER BY id ASC
                """.trimIndent()
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val productId = cursor.getLong(0)
                    val stock = cursor.getDouble(1)
                    val purchasePrice = cursor.getLong(2)
                    require(stock.isFinite()) {
                        "Room 18 migration stopped: product $productId has a non-finite stock quantity."
                    }

                    val quantity = BigDecimal.valueOf(stock).stripTrailingZeros()
                    val isValuablePositiveStock = quantity.signum() > 0 && purchasePrice >= 0L
                    val value = if (isValuablePositiveStock) {
                        quantity.multiply(BigDecimal.valueOf(purchasePrice.toLong()))
                    } else {
                        BigDecimal.ZERO
                    }.stripTrailingZeros()

                    val status = if (isValuablePositiveStock) "ESTIMATED" else "NEEDS_REVIEW"
                    val quantityText = canonical(quantity)
                    val valueText = canonical(value)

                    db.execSQL(
                        """
                        INSERT INTO inventory_valuation_entries (
                            idempotencyKey, productId, entryType, quantityDelta,
                            valueDelta, costOfGoodsSoldDelta, otherExpenseDelta,
                            resultingQuantity, resultingValue, createdAt,
                            documentDateShamsi, valuationStatus, calculationPolicyVersion
                        ) VALUES (?, ?, 'OPENING', ?, ?, '0', '0', ?, ?, ?, '', ?, 1)
                        """.trimIndent(),
                        arrayOf(
                            "ROOM18_OPENING_PRODUCT_$productId",
                            productId,
                            quantityText,
                            valueText,
                            quantityText,
                            valueText,
                            createdAt,
                            status
                        )
                    )
                }
            }
        }

        private fun canonical(value: BigDecimal): String {
            val normalized = value.stripTrailingZeros()
            return if (normalized.compareTo(BigDecimal.ZERO) == 0) "0" else normalized.toPlainString()
        }
    }
}
