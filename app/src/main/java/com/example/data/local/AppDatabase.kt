package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Database(
    entities = [
        Customer::class,
        Product::class,
        Invoice::class,
        InvoiceItem::class,
        StockMovement::class,
        FinancialTransaction::class,
        BankAccount::class,
        BusinessSettings::class,
        Cheque::class,
        InvoicePayment::class,
        ChequeBook::class,
        Note::class,
        Loan::class,
        LoanInstallment::class,
        AuditLog::class,
        InventoryCostBalance::class,
        InventoryCostMovement::class,
        ChequeTransferRecord::class,
        ReturnedChequeCase::class,
        ReturnedChequeCaseEvent::class
    ],
    version = 23,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun customerDao(): CustomerDao
    abstract fun productDao(): ProductDao
    abstract fun invoiceDao(): InvoiceDao
    abstract fun stockDao(): StockDao
    abstract fun transactionDao(): TransactionDao
    abstract fun accountAndSettingsDao(): AccountAndSettingsDao
    abstract fun chequeDao(): ChequeDao
    abstract fun chequeBookDao(): ChequeBookDao
    abstract fun noteDao(): NoteDao
    abstract fun loanDao(): LoanDao
    abstract fun auditLogDao(): AuditLogDao
    abstract fun inventoryCostDao(): InventoryCostDao
    abstract fun chequeTransferDao(): ChequeTransferDao
    abstract fun returnedChequeCaseDao(): ReturnedChequeCaseDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 1. Create cheques table
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `cheques` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `chequeNumber` TEXT NOT NULL,
                        `amount` INTEGER NOT NULL,
                        `bankName` TEXT NOT NULL,
                        `branchName` TEXT NOT NULL,
                        `drawerName` TEXT NOT NULL,
                        `issueDateShamsi` TEXT NOT NULL,
                        `dueDateShamsi` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `customerId` INTEGER,
                        `customerName` TEXT NOT NULL,
                        `invoiceNumber` TEXT NOT NULL,
                        `invoiceId` INTEGER,
                        `depositedBankAccountId` INTEGER,
                        `clearedDateShamsi` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `timestamp` INTEGER NOT NULL,
                        `dateShamsi` TEXT NOT NULL
                    )
                """.trimIndent())

                // 2. Create invoice_payments table
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `invoice_payments` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `invoiceId` INTEGER NOT NULL,
                        `invoiceNumber` TEXT NOT NULL,
                        `method` TEXT NOT NULL,
                        `amount` INTEGER NOT NULL,
                        `bankAccountId` INTEGER,
                        `bankAccountTitle` TEXT NOT NULL,
                        `chequeId` INTEGER,
                        `trackingNumber` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        FOREIGN KEY(`invoiceId`) REFERENCES `invoices`(`id`) ON DELETE CASCADE
                    )
                """.trimIndent())

                // 3. Create indices for performance
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cheques_chequeNumber` ON `cheques` (`chequeNumber`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cheques_dueDateShamsi` ON `cheques` (`dueDateShamsi`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cheques_status` ON `cheques` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cheques_customerId` ON `cheques` (`customerId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_invoice_payments_invoiceId` ON `invoice_payments` (`invoiceId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_invoice_payments_method` ON `invoice_payments` (`method`)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Ensure cheques table exists
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `cheques` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `chequeNumber` TEXT NOT NULL,
                        `amount` INTEGER NOT NULL,
                        `bankName` TEXT NOT NULL,
                        `branchName` TEXT NOT NULL,
                        `drawerName` TEXT NOT NULL,
                        `issueDateShamsi` TEXT NOT NULL,
                        `dueDateShamsi` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `customerId` INTEGER,
                        `customerName` TEXT NOT NULL,
                        `invoiceNumber` TEXT NOT NULL,
                        `invoiceId` INTEGER,
                        `depositedBankAccountId` INTEGER,
                        `clearedDateShamsi` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `timestamp` INTEGER NOT NULL,
                        `dateShamsi` TEXT NOT NULL
                    )
                """.trimIndent())

                // Query existing columns in cheques to add any that might be missing from an early v2
                val existingChequeColumns = mutableSetOf<String>()
                val chequeCursor = db.query("PRAGMA table_info(`cheques`)")
                try {
                    val nameIndex = chequeCursor.getColumnIndex("name")
                    while (chequeCursor.moveToNext()) {
                        if (nameIndex != -1) {
                            existingChequeColumns.add(chequeCursor.getString(nameIndex))
                        }
                    }
                } finally {
                    chequeCursor.close()
                }

                if (!existingChequeColumns.contains("issueDateShamsi")) {
                    db.execSQL("ALTER TABLE `cheques` ADD COLUMN `issueDateShamsi` TEXT NOT NULL DEFAULT ''")
                }
                if (!existingChequeColumns.contains("customerId")) {
                    db.execSQL("ALTER TABLE `cheques` ADD COLUMN `customerId` INTEGER DEFAULT NULL")
                }
                if (!existingChequeColumns.contains("customerName")) {
                    db.execSQL("ALTER TABLE `cheques` ADD COLUMN `customerName` TEXT NOT NULL DEFAULT ''")
                }
                if (!existingChequeColumns.contains("invoiceId")) {
                    db.execSQL("ALTER TABLE `cheques` ADD COLUMN `invoiceId` INTEGER DEFAULT NULL")
                }
                if (!existingChequeColumns.contains("invoiceNumber")) {
                    db.execSQL("ALTER TABLE `cheques` ADD COLUMN `invoiceNumber` TEXT NOT NULL DEFAULT ''")
                }
                if (!existingChequeColumns.contains("depositedBankAccountId")) {
                    db.execSQL("ALTER TABLE `cheques` ADD COLUMN `depositedBankAccountId` INTEGER DEFAULT NULL")
                }
                if (!existingChequeColumns.contains("clearedDateShamsi")) {
                    db.execSQL("ALTER TABLE `cheques` ADD COLUMN `clearedDateShamsi` TEXT NOT NULL DEFAULT ''")
                }
                if (!existingChequeColumns.contains("branchName")) {
                    db.execSQL("ALTER TABLE `cheques` ADD COLUMN `branchName` TEXT NOT NULL DEFAULT ''")
                }
                if (!existingChequeColumns.contains("drawerName")) {
                    db.execSQL("ALTER TABLE `cheques` ADD COLUMN `drawerName` TEXT NOT NULL DEFAULT ''")
                }
                if (!existingChequeColumns.contains("notes")) {
                    db.execSQL("ALTER TABLE `cheques` ADD COLUMN `notes` TEXT NOT NULL DEFAULT ''")
                }
                if (!existingChequeColumns.contains("timestamp")) {
                    db.execSQL("ALTER TABLE `cheques` ADD COLUMN `timestamp` INTEGER NOT NULL DEFAULT 0")
                }
                if (!existingChequeColumns.contains("dateShamsi")) {
                    db.execSQL("ALTER TABLE `cheques` ADD COLUMN `dateShamsi` TEXT NOT NULL DEFAULT ''")
                }

                // Ensure invoice_payments table exists
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `invoice_payments` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `invoiceId` INTEGER NOT NULL,
                        `invoiceNumber` TEXT NOT NULL,
                        `method` TEXT NOT NULL,
                        `amount` INTEGER NOT NULL,
                        `bankAccountId` INTEGER,
                        `bankAccountTitle` TEXT NOT NULL,
                        `chequeId` INTEGER,
                        `trackingNumber` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        FOREIGN KEY(`invoiceId`) REFERENCES `invoices`(`id`) ON DELETE CASCADE
                    )
                """.trimIndent())

                // Ensure all required indices exist
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cheques_chequeNumber` ON `cheques` (`chequeNumber`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cheques_dueDateShamsi` ON `cheques` (`dueDateShamsi`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cheques_status` ON `cheques` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cheques_customerId` ON `cheques` (`customerId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_invoice_payments_invoiceId` ON `invoice_payments` (`invoiceId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_invoice_payments_method` ON `invoice_payments` (`method`)")
            }
        }

        val MIGRATION_1_3 = object : Migration(1, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Direct jump from v1 to v3
                MIGRATION_1_2.migrate(db)
                MIGRATION_2_3.migrate(db)
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val cursor = db.query("PRAGMA table_info(`bank_accounts`)")
                val columns = mutableSetOf<String>()
                try {
                    val nameIndex = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) {
                        if (nameIndex != -1) columns.add(cursor.getString(nameIndex))
                    }
                } finally {
                    cursor.close()
                }
                if (!columns.contains("isActive")) {
                    db.execSQL("ALTER TABLE `bank_accounts` ADD COLUMN `isActive` INTEGER NOT NULL DEFAULT 1")
                }
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val cursor = db.query("PRAGMA table_info(`cheques`)")
                val columns = mutableSetOf<String>()
                try {
                    val nameIndex = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) {
                        if (nameIndex != -1) columns.add(cursor.getString(nameIndex))
                    }
                } finally {
                    cursor.close()
                }
                if (!columns.contains("type")) {
                    db.execSQL("ALTER TABLE `cheques` ADD COLUMN `type` TEXT NOT NULL DEFAULT 'دریافتی'")
                }
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cheques_type` ON `cheques` (`type`)")
            }
        }

        val MIGRATION_1_4 = object : Migration(1, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_1_3.migrate(db)
                MIGRATION_3_4.migrate(db)
            }
        }

        val MIGRATION_2_4 = object : Migration(2, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_2_3.migrate(db)
                MIGRATION_3_4.migrate(db)
            }
        }

        val MIGRATION_3_5 = object : Migration(3, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_3_4.migrate(db)
                MIGRATION_4_5.migrate(db)
            }
        }

        val MIGRATION_2_5 = object : Migration(2, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_2_4.migrate(db)
                MIGRATION_4_5.migrate(db)
            }
        }

        val MIGRATION_1_5 = object : Migration(1, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_1_4.migrate(db)
                MIGRATION_4_5.migrate(db)
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 1. Create cheque_books table
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `cheque_books` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `bankAccountId` INTEGER,
                        `bankTitle` TEXT NOT NULL,
                        `seriesNumber` TEXT NOT NULL,
                        `startNumber` INTEGER NOT NULL,
                        `endNumber` INTEGER NOT NULL,
                        `totalLeaves` INTEGER NOT NULL,
                        `usedLeaves` INTEGER NOT NULL DEFAULT 0,
                        `issueDateShamsi` TEXT NOT NULL DEFAULT '',
                        `notes` TEXT NOT NULL DEFAULT '',
                        `isActive` INTEGER NOT NULL DEFAULT 1
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cheque_books_bankAccountId` ON `cheque_books` (`bankAccountId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cheque_books_seriesNumber` ON `cheque_books` (`seriesNumber`)")

                // 2. Create notes table
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `notes` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `dateShamsi` TEXT NOT NULL,
                        `dueDateShamsi` TEXT NOT NULL DEFAULT '',
                        `timestamp` INTEGER NOT NULL DEFAULT 0,
                        `isDone` INTEGER NOT NULL DEFAULT 0,
                        `priority` TEXT NOT NULL DEFAULT 'عادی',
                        `isPinned` INTEGER NOT NULL DEFAULT 0
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_isPinned` ON `notes` (`isPinned`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_isDone` ON `notes` (`isDone`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_dueDateShamsi` ON `notes` (`dueDateShamsi`)")

                // 3. Add chequeBookId to cheques
                val chequeCursor = db.query("PRAGMA table_info(`cheques`)")
                val chequeCols = mutableSetOf<String>()
                try {
                    val nameIdx = chequeCursor.getColumnIndex("name")
                    while (chequeCursor.moveToNext()) {
                        if (nameIdx != -1) chequeCols.add(chequeCursor.getString(nameIdx))
                    }
                } finally {
                    chequeCursor.close()
                }
                if (!chequeCols.contains("chequeBookId")) {
                    db.execSQL("ALTER TABLE `cheques` ADD COLUMN `chequeBookId` INTEGER DEFAULT NULL")
                }
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cheques_chequeBookId` ON `cheques` (`chequeBookId`)")

                // 4. Add security & biometric fields to business_settings
                val settingsCursor = db.query("PRAGMA table_info(`business_settings`)")
                val settingsCols = mutableSetOf<String>()
                try {
                    val nameIdx = settingsCursor.getColumnIndex("name")
                    while (settingsCursor.moveToNext()) {
                        if (nameIdx != -1) settingsCols.add(settingsCursor.getString(nameIdx))
                    }
                } finally {
                    settingsCursor.close()
                }
                if (!settingsCols.contains("passwordHash")) {
                    db.execSQL("ALTER TABLE `business_settings` ADD COLUMN `passwordHash` TEXT NOT NULL DEFAULT ''")
                }
                if (!settingsCols.contains("isBiometricEnabled")) {
                    db.execSQL("ALTER TABLE `business_settings` ADD COLUMN `isBiometricEnabled` INTEGER NOT NULL DEFAULT 0")
                }
                if (!settingsCols.contains("isSecuritySetupCompleted")) {
                    db.execSQL("ALTER TABLE `business_settings` ADD COLUMN `isSecuritySetupCompleted` INTEGER NOT NULL DEFAULT 0")
                }
                if (!settingsCols.contains("lockTimeoutMinutes")) {
                    db.execSQL("ALTER TABLE `business_settings` ADD COLUMN `lockTimeoutMinutes` INTEGER NOT NULL DEFAULT 0")
                }
            }
        }

        val MIGRATION_4_6 = object : Migration(4, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_4_5.migrate(db)
                MIGRATION_5_6.migrate(db)
            }
        }

        val MIGRATION_3_6 = object : Migration(3, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_3_5.migrate(db)
                MIGRATION_5_6.migrate(db)
            }
        }

        val MIGRATION_2_6 = object : Migration(2, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_2_5.migrate(db)
                MIGRATION_5_6.migrate(db)
            }
        }

        val MIGRATION_1_6 = object : Migration(1, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_1_5.migrate(db)
                MIGRATION_5_6.migrate(db)
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Defensive check before adding isPrivateReminder column
                val notesCursor = db.query("PRAGMA table_info(`notes`)")
                val notesCols = mutableSetOf<String>()
                try {
                    val nameIdx = notesCursor.getColumnIndex("name")
                    while (notesCursor.moveToNext()) {
                        if (nameIdx != -1) notesCols.add(notesCursor.getString(nameIdx))
                    }
                } finally {
                    notesCursor.close()
                }
                if (!notesCols.contains("isPrivateReminder")) {
                    db.execSQL("ALTER TABLE `notes` ADD COLUMN `isPrivateReminder` INTEGER NOT NULL DEFAULT 0")
                }

                // 2. Loans table
                db.execSQL("CREATE TABLE IF NOT EXISTS `loans` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `loanName` TEXT NOT NULL, `bankName` TEXT NOT NULL, `totalAmount` INTEGER NOT NULL, `notes` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `createdDateShamsi` TEXT NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_loans_loanName` ON `loans` (`loanName`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_loans_bankName` ON `loans` (`bankName`)")

                // 3. Loan installments table
                db.execSQL("CREATE TABLE IF NOT EXISTS `loan_installments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `loanId` INTEGER NOT NULL, `dueDateShamsi` TEXT NOT NULL, `amount` INTEGER NOT NULL, `isPaid` INTEGER NOT NULL, `paidAt` INTEGER, `notes` TEXT NOT NULL, FOREIGN KEY(`loanId`) REFERENCES `loans`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_loan_installments_loanId` ON `loan_installments` (`loanId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_loan_installments_dueDateShamsi` ON `loan_installments` (`dueDateShamsi`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_loan_installments_isPaid` ON `loan_installments` (`isPaid`)")

                // 4. Audit logs table
                db.execSQL("CREATE TABLE IF NOT EXISTS `audit_logs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `action` TEXT NOT NULL, `entityType` TEXT NOT NULL, `entityId` INTEGER, `description` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, `dateShamsi` TEXT NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_audit_logs_timestamp` ON `audit_logs` (`timestamp`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_audit_logs_entityType_entityId` ON `audit_logs` (`entityType`, `entityId`)")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val cursor = db.query("PRAGMA table_info(`cheques`)")
                val columns = mutableSetOf<String>()
                try {
                    val nameIndex = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) if (nameIndex >= 0) columns.add(cursor.getString(nameIndex))
                } finally { cursor.close() }
                if (!columns.contains("transferredToName")) db.execSQL("ALTER TABLE `cheques` ADD COLUMN `transferredToName` TEXT NOT NULL DEFAULT ''")
                if (!columns.contains("transferredDateShamsi")) db.execSQL("ALTER TABLE `cheques` ADD COLUMN `transferredDateShamsi` TEXT NOT NULL DEFAULT ''")
                if (!columns.contains("transferNotes")) db.execSQL("ALTER TABLE `cheques` ADD COLUMN `transferNotes` TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val cursor = db.query("PRAGMA table_info(`financial_transactions`)")
                val columns = mutableSetOf<String>()
                try {
                    val nameIndex = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) if (nameIndex >= 0) columns.add(cursor.getString(nameIndex))
                } finally { cursor.close() }
                if (!columns.contains("invoicePaymentId")) {
                    db.execSQL("ALTER TABLE `financial_transactions` ADD COLUMN `invoicePaymentId` INTEGER")
                }
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_financial_transactions_invoicePaymentId` ON `financial_transactions` (`invoicePaymentId`)")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val cursor = db.query("PRAGMA table_info(`financial_transactions`)")
                val columns = mutableSetOf<String>()
                try {
                    val nameIndex = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) if (nameIndex >= 0) columns.add(cursor.getString(nameIndex))
                } finally { cursor.close() }
                if (!columns.contains("toBankAccountId")) {
                    db.execSQL("ALTER TABLE `financial_transactions` ADD COLUMN `toBankAccountId` INTEGER")
                }
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_financial_transactions_toBankAccountId` ON `financial_transactions` (`toBankAccountId`)")
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val cursor = db.query("PRAGMA table_info(`invoice_items`)")
                val columns = mutableSetOf<String>()
                try {
                    val nameIndex = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) if (nameIndex >= 0) columns.add(cursor.getString(nameIndex))
                } finally { cursor.close() }
                if (!columns.contains("purchaseUnitCost")) {
                    db.execSQL("ALTER TABLE `invoice_items` ADD COLUMN `purchaseUnitCost` INTEGER")
                }
            }
        }

        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val invoiceCursor = db.query("PRAGMA table_info(`invoices`)")
                val invoiceColumns = mutableSetOf<String>()
                try {
                    val nameIndex = invoiceCursor.getColumnIndex("name")
                    while (invoiceCursor.moveToNext()) if (nameIndex >= 0) invoiceColumns.add(invoiceCursor.getString(nameIndex))
                } finally { invoiceCursor.close() }
                if (!invoiceColumns.contains("sourceInvoiceId")) {
                    db.execSQL("ALTER TABLE `invoices` ADD COLUMN `sourceInvoiceId` INTEGER")
                }

                val itemCursor = db.query("PRAGMA table_info(`invoice_items`)")
                val itemColumns = mutableSetOf<String>()
                try {
                    val nameIndex = itemCursor.getColumnIndex("name")
                    while (itemCursor.moveToNext()) if (nameIndex >= 0) itemColumns.add(itemCursor.getString(nameIndex))
                } finally { itemCursor.close() }
                if (!itemColumns.contains("sourceInvoiceItemId")) {
                    db.execSQL("ALTER TABLE `invoice_items` ADD COLUMN `sourceInvoiceItemId` INTEGER")
                }
            }
        }

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val columns = mutableSetOf<String>()
                val cursor = db.query("PRAGMA table_info(`cheque_books`)")
                try {
                    val nameIndex = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) if (nameIndex >= 0) columns.add(cursor.getString(nameIndex))
                } finally {
                    cursor.close()
                }
                if (!columns.contains("voidedLeafNumbers")) {
                    db.execSQL("ALTER TABLE `cheque_books` ADD COLUMN `voidedLeafNumbers` TEXT NOT NULL DEFAULT ''")
                }
            }
        }


        /**
         * Costing schema only. Existing balances are intentionally not guessed from
         * Product.purchasePrice: legacy products may have mixed purchase prices and
         * historical sales. A controlled ledger rebuild must establish opening state
         * before this costing ledger is used by live invoice posting.
         */

        /**
         * Persist explicit known/unknown costing state. Legacy rows are marked unknown:
         * their numeric placeholders must never be mistaken for verified historical cost.
         */
        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `inventory_cost_balances` ADD COLUMN `hasKnownUnitCost` INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE `inventory_cost_movements` ADD COLUMN `unitCostKnown` INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE `inventory_cost_movements` ADD COLUMN `recognizedCostKnown` INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE `inventory_cost_movements` ADD COLUMN `costVarianceKnown` INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        /**
         * Store the exact manually selected tax percentage on each invoice.
         * Existing invoices retain their saved tax amount; their rate remains 0
         * until the user edits them, where the UI derives a legacy display rate.
         */
        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `invoices` ADD COLUMN `taxPercent` REAL NOT NULL DEFAULT 0.0"
                )
            }
        }

        /**
         * Persist every costing layer needed to reconstruct the pure engine state.
         * Legacy balances/events do not contain verified layer data, so migrate their
         * physical quantity as unknown stock (or unknown shortage) and clear legacy
         * valuation placeholders instead of promoting them to known cost.
         */
        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `inventory_cost_balances` ADD COLUMN `knownQuantity` REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE `inventory_cost_balances` ADD COLUMN `unknownQuantity` REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE `inventory_cost_balances` ADD COLUMN `shortageQuantity` REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE `inventory_cost_balances` ADD COLUMN `knownInventoryValue` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `inventory_cost_balances` ADD COLUMN `shortageProvisionalValue` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("""
                    UPDATE `inventory_cost_balances`
                    SET `knownQuantity` = 0.0,
                        `unknownQuantity` = MAX(`quantity`, 0.0),
                        `shortageQuantity` = MAX(-`quantity`, 0.0),
                        `knownInventoryValue` = 0,
                        `shortageProvisionalValue` = 0,
                        `inventoryValue` = 0,
                        `averageUnitCost` = 0,
                        `hasKnownUnitCost` = 0
                """.trimIndent())

                db.execSQL("ALTER TABLE `inventory_cost_movements` ADD COLUMN `resultingKnownQuantity` REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE `inventory_cost_movements` ADD COLUMN `resultingUnknownQuantity` REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE `inventory_cost_movements` ADD COLUMN `resultingShortageQuantity` REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE `inventory_cost_movements` ADD COLUMN `resultingKnownInventoryValue` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `inventory_cost_movements` ADD COLUMN `resultingShortageProvisionalValue` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("""
                    UPDATE `inventory_cost_movements`
                    SET `resultingKnownQuantity` = 0.0,
                        `resultingUnknownQuantity` = MAX(`resultingQuantity`, 0.0),
                        `resultingShortageQuantity` = MAX(-`resultingQuantity`, 0.0),
                        `resultingKnownInventoryValue` = 0,
                        `resultingShortageProvisionalValue` = 0,
                        `resultingInventoryValue` = 0,
                        `averageUnitCost` = 0,
                        `unitCostKnown` = 0,
                        `recognizedCostKnown` = 0,
                        `costVarianceKnown` = 0
                """.trimIndent())
            }
        }


        /**
         * A zero last-known unit cost can be a valid known cost. Persist the
         * availability flag on every movement so state can be restored exactly.
         * Historical rows default to false: their old schema cannot prove this fact.
         */
        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `inventory_cost_movements` ADD COLUMN `resultingHasKnownUnitCost` INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        /**
         * Store the recognized total cost snapshot on each invoice line.
         * Historical lines remain explicitly unknown; never infer their cost
         * from the current product purchase price during migration.
         */
        val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `invoice_items` ADD COLUMN `recognizedCost` INTEGER")
                db.execSQL(
                    "ALTER TABLE `invoice_items` ADD COLUMN `recognizedCostKnown` INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        // Legacy purchase invoices have no reliable recoverability classification.
        // Keep this nullable rather than inventing a historical tax treatment.
        val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `invoices` ADD COLUMN `purchaseTaxRecoverable` INTEGER")
            }
        }

        val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Legacy unit costs cannot reconstruct the original rounded line total.
                // Keep historical rows null rather than manufacturing a total.
                db.execSQL("ALTER TABLE `inventory_cost_movements` ADD COLUMN `totalCost` INTEGER")
            }
        }

        val MIGRATION_21_22 = object : Migration(21, 22) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `cheque_transfer_records` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `chequeId` INTEGER NOT NULL,
                        `sourceInvoiceId` INTEGER,
                        `sourceInvoicePaymentId` INTEGER,
                        `destinationType` TEXT NOT NULL,
                        `destinationInvoiceId` INTEGER,
                        `destinationInvoicePaymentId` INTEGER,
                        `destinationFinancialTransactionId` INTEGER,
                        `recipientName` TEXT NOT NULL,
                        `amount` INTEGER NOT NULL,
                        `transferredDateShamsi` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `returnedDateShamsi` TEXT NOT NULL,
                        `reversalFinancialTransactionId` INTEGER,
                        `createdAt` INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cheque_transfer_records_chequeId` ON `cheque_transfer_records` (`chequeId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cheque_transfer_records_sourceInvoicePaymentId` ON `cheque_transfer_records` (`sourceInvoicePaymentId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cheque_transfer_records_destinationInvoicePaymentId` ON `cheque_transfer_records` (`destinationInvoicePaymentId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cheque_transfer_records_destinationFinancialTransactionId` ON `cheque_transfer_records` (`destinationFinancialTransactionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cheque_transfer_records_status` ON `cheque_transfer_records` (`status`)")
            }
        }


        /**
         * Adds an append-only returned-cheque case ledger. Legacy cheque, transfer,
         * customer, and transaction rows are intentionally left untouched.
         */
        val MIGRATION_22_23 = object : Migration(22, 23) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `returned_cheque_cases` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `originalChequeId` INTEGER NOT NULL,
                        `customerId` INTEGER NOT NULL,
                        `originalChequeNumberSnapshot` TEXT NOT NULL,
                        `drawerNameSnapshot` TEXT NOT NULL,
                        `faceAmount` INTEGER NOT NULL,
                        `currency` TEXT NOT NULL,
                        `openedAt` INTEGER NOT NULL,
                        `openedDateShamsi` TEXT NOT NULL,
                        `state` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        FOREIGN KEY(`originalChequeId`) REFERENCES `cheques`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT,
                        FOREIGN KEY(`customerId`) REFERENCES `customers`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT
                    )
                """.trimIndent())
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_returned_cheque_cases_originalChequeId` ON `returned_cheque_cases` (`originalChequeId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_returned_cheque_cases_customerId` ON `returned_cheque_cases` (`customerId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_returned_cheque_cases_state` ON `returned_cheque_cases` (`state`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_returned_cheque_cases_updatedAt` ON `returned_cheque_cases` (`updatedAt`)")

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `returned_cheque_case_events` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `caseId` INTEGER NOT NULL,
                        `eventType` TEXT NOT NULL,
                        `amount` INTEGER,
                        `effectiveAt` INTEGER NOT NULL,
                        `effectiveDateShamsi` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `idempotencyKey` TEXT NOT NULL,
                        `originalChequeId` INTEGER,
                        `replacementChequeId` INTEGER,
                        `sourceTransferRecordId` INTEGER,
                        `reversesEventId` INTEGER,
                        `actor` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `note` TEXT NOT NULL,
                        FOREIGN KEY(`caseId`) REFERENCES `returned_cheque_cases`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT,
                        FOREIGN KEY(`originalChequeId`) REFERENCES `cheques`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT,
                        FOREIGN KEY(`replacementChequeId`) REFERENCES `cheques`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT,
                        FOREIGN KEY(`sourceTransferRecordId`) REFERENCES `cheque_transfer_records`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT,
                        FOREIGN KEY(`reversesEventId`) REFERENCES `returned_cheque_case_events`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_returned_cheque_case_events_caseId_effectiveAt_id` ON `returned_cheque_case_events` (`caseId`, `effectiveAt`, `id`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_returned_cheque_case_events_idempotencyKey` ON `returned_cheque_case_events` (`idempotencyKey`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_returned_cheque_case_events_replacementChequeId` ON `returned_cheque_case_events` (`replacementChequeId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_returned_cheque_case_events_reversesEventId` ON `returned_cheque_case_events` (`reversesEventId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_returned_cheque_case_events_eventType` ON `returned_cheque_case_events` (`eventType`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_returned_cheque_case_events_originalChequeId` ON `returned_cheque_case_events` (`originalChequeId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_returned_cheque_case_events_sourceTransferRecordId` ON `returned_cheque_case_events` (`sourceTransferRecordId`)")

                db.execSQL("ALTER TABLE `financial_transactions` ADD COLUMN `returnedChequeCaseEventId` INTEGER REFERENCES `returned_cheque_case_events`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_financial_transactions_returnedChequeCaseEventId` ON `financial_transactions` (`returnedChequeCaseEventId`)")
            }
        }
        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `inventory_cost_balances` (
                        `productId` INTEGER NOT NULL,
                        `quantity` REAL NOT NULL,
                        `inventoryValue` INTEGER NOT NULL,
                        `averageUnitCost` INTEGER NOT NULL,
                        `lastKnownUnitCost` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`productId`)
                    )
                """.trimIndent())
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `inventory_cost_movements` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `productId` INTEGER NOT NULL,
                        `sourceKey` TEXT NOT NULL,
                        `sourceType` TEXT NOT NULL,
                        `sourceId` INTEGER NOT NULL,
                        `sourceLineId` INTEGER NOT NULL,
                        `occurredAt` INTEGER NOT NULL,
                        `sequence` INTEGER NOT NULL,
                        `quantityDelta` REAL NOT NULL,
                        `unitCost` INTEGER NOT NULL,
                        `recognizedCost` INTEGER NOT NULL,
                        `costVariance` INTEGER NOT NULL,
                        `resultingQuantity` REAL NOT NULL,
                        `resultingInventoryValue` INTEGER NOT NULL,
                        `averageUnitCost` INTEGER NOT NULL,
                        `lastKnownUnitCost` INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_cost_movements_productId_occurredAt_sequence` ON `inventory_cost_movements` (`productId`, `occurredAt`, `sequence`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_inventory_cost_movements_productId_sourceKey` ON `inventory_cost_movements` (`productId`, `sourceKey`)")
            }
        }

        val MIGRATION_2_8 = object : Migration(2, 8) {
            override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_2_6.migrate(db); MIGRATION_6_7.migrate(db); MIGRATION_7_8.migrate(db) }
        }
        val MIGRATION_3_8 = object : Migration(3, 8) {
            override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_3_6.migrate(db); MIGRATION_6_7.migrate(db); MIGRATION_7_8.migrate(db) }
        }
        val MIGRATION_6_8 = object : Migration(6, 8) {
            override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_6_7.migrate(db); MIGRATION_7_8.migrate(db) }
        }
        val MIGRATION_5_8 = object : Migration(5, 8) {
            override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_5_6.migrate(db); MIGRATION_6_7.migrate(db); MIGRATION_7_8.migrate(db) }
        }
        val MIGRATION_4_8 = object : Migration(4, 8) {
            override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_4_6.migrate(db); MIGRATION_6_7.migrate(db); MIGRATION_7_8.migrate(db) }
        }
        val MIGRATION_1_8 = object : Migration(1, 8) {
            override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_1_6.migrate(db); MIGRATION_6_7.migrate(db); MIGRATION_7_8.migrate(db) }
        }

        val MIGRATION_5_7 = object : Migration(5, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_5_6.migrate(db)
                MIGRATION_6_7.migrate(db)
            }
        }

        val MIGRATION_4_7 = object : Migration(4, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_4_6.migrate(db)
                MIGRATION_6_7.migrate(db)
            }
        }

        val MIGRATION_1_7 = object : Migration(1, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_1_6.migrate(db)
                MIGRATION_6_7.migrate(db)
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "business_manager_pro.db"
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_1_3,
                        MIGRATION_3_4,
                        MIGRATION_2_4,
                        MIGRATION_1_4,
                        MIGRATION_4_5,
                        MIGRATION_3_5,
                        MIGRATION_2_5,
                        MIGRATION_1_5,
                        MIGRATION_5_6,
                        MIGRATION_4_6,
                        MIGRATION_3_6,
                        MIGRATION_2_6,
                        MIGRATION_1_6,
                        MIGRATION_6_7,
                        MIGRATION_5_7,
                        MIGRATION_4_7,
                        MIGRATION_1_7,
                        MIGRATION_7_8,
                        MIGRATION_6_8,
                        MIGRATION_2_8,
                        MIGRATION_3_8,
                        MIGRATION_5_8,
                        MIGRATION_4_8,
                        MIGRATION_1_8,
                        MIGRATION_8_9,
                        MIGRATION_9_10,
                        MIGRATION_10_11,
                        MIGRATION_11_12,
                        MIGRATION_12_13,
                        MIGRATION_13_14,
                        MIGRATION_14_15,
                        MIGRATION_15_16,
                        MIGRATION_16_17,
                        MIGRATION_17_18,
                        MIGRATION_18_19,
                        MIGRATION_19_20,
                        MIGRATION_20_21,
                        MIGRATION_21_22,
                        MIGRATION_22_23
                    )
                    .addCallback(DatabaseCallback())
                    .build()
                INSTANCE = instance
                instance
            }
        }

        private class DatabaseCallback : RoomDatabase.Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                INSTANCE?.let { database ->
                    CoroutineScope(Dispatchers.IO).launch {
                        val dao = database.accountAndSettingsDao()
                        // Start with a clean business profile. Never seed demo customers,
                        // products, fabricated contact details, or fictitious account balances.
                        dao.insertOrUpdateSettings(
                            BusinessSettings(
                                id = 1,
                                businessName = "مدیریت کسب‌وکار من",
                                ownerName = "",
                                phoneNumber = "",
                                mobileNumber = "",
                                address = "",
                                nationalId = "",
                                taxPercent = 0.0,
                                currency = "تومان",
                                invoiceFooterNote = ""
                            )
                        )
                        dao.insertAccount(
                            BankAccount(
                                title = "صندوق نقدی",
                                type = "صندوق",
                                currentBalance = 0L,
                                isActive = true
                            )
                        )
                    }
                }
            }
        }
    }
}
