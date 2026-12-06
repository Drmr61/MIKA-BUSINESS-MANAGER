package com.example

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Exercises the real SQLite upgrade callback from schema version 15 to 17.
 * This deliberately tests the two production migration objects in sequence,
 * rather than opening an in-memory Room database already created at version 17.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Room15To17MigrationTest {
    private lateinit var context: Context
    private val databaseName = "room_15_to_17_migration_test.db"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(databaseName)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(databaseName)
    }

    @Test
    fun upgrade_15_to_17_preserves_transactions_and_creates_fifo_and_reversal_constraints() {
        val legacyHelper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(databaseName)
                .callback(object : SupportSQLiteOpenHelper.Callback(15) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        createVersion15FinancialTransactions(db)
                        db.execSQL(
                            """
                            INSERT INTO financial_transactions (
                                id, type, amount, customerName, bankAccountName,
                                category, paymentMethod, referenceInvoiceNumber,
                                trackingNumber, description, timestamp, dateShamsi
                            ) VALUES
                                (101, 'دریافت_از_مشتری', 125000, 'مشتری قدیمی', 'صندوق',
                                 'دریافت', 'نقدی', 'SALE-101', '', 'تراکنش قدیمی اول', 1001, '1405/09/01'),
                                (102, 'پرداخت_به_تأمین‌کننده', 75000, 'تأمین‌کننده قدیمی', 'بانک',
                                 'پرداخت', 'انتقال', 'BUY-102', 'TR-102', 'تراکنش قدیمی دوم', 1002, '1405/09/02'),
                                (103, 'پرداخت_به_تأمین‌کننده', 50000, 'تأمین‌کننده دوم', 'بانک',
                                 'پرداخت', 'انتقال', 'BUY-103', 'TR-103', 'تراکنش قدیمی سوم', 1003, '1405/09/03')
                            """.trimIndent()
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        legacyHelper.writableDatabase
        legacyHelper.close()

        val upgradedHelper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(databaseName)
                .callback(object : SupportSQLiteOpenHelper.Callback(17) {
                    override fun onConfigure(db: SupportSQLiteDatabase) {
                        db.execSQL("PRAGMA foreign_keys=ON")
                    }

                    override fun onCreate(db: SupportSQLiteDatabase) = Unit

                    override fun onUpgrade(
                        db: SupportSQLiteDatabase,
                        oldVersion: Int,
                        newVersion: Int
                    ) {
                        if (oldVersion < 16 && newVersion >= 16) {
                            AppDatabase.MIGRATION_15_16.migrate(db)
                        }
                        if (oldVersion < 17 && newVersion >= 17) {
                            AppDatabase.MIGRATION_16_17.migrate(db)
                        }
                    }
                })
                .build()
        )

        try {
            val db = upgradedHelper.writableDatabase

            db.query("PRAGMA user_version").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(17, cursor.getInt(0))
            }

            val transactionColumns = mutableSetOf<String>()
            db.query("PRAGMA table_info(financial_transactions)").use { cursor ->
                val nameIndex = cursor.getColumnIndexOrThrow("name")
                while (cursor.moveToNext()) transactionColumns += cursor.getString(nameIndex)
            }
            assertTrue(transactionColumns.contains("reversalOfTransactionId"))

            db.query(
                """
                SELECT id, type, amount, customerName, bankAccountName, referenceInvoiceNumber
                FROM financial_transactions ORDER BY id
                """.trimIndent()
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(101L, cursor.getLong(0))
                assertEquals("دریافت_از_مشتری", cursor.getString(1))
                assertEquals(125000L, cursor.getLong(2))
                assertEquals("مشتری قدیمی", cursor.getString(3))
                assertEquals("صندوق", cursor.getString(4))
                assertEquals("SALE-101", cursor.getString(5))
                assertTrue(cursor.moveToNext())
                assertEquals(102L, cursor.getLong(0))
                assertEquals("پرداخت_به_تأمین‌کننده", cursor.getString(1))
                assertEquals(75000L, cursor.getLong(2))
                assertEquals("تأمین‌کننده قدیمی", cursor.getString(3))
                assertEquals("بانک", cursor.getString(4))
                assertEquals("BUY-102", cursor.getString(5))
                assertTrue(cursor.moveToNext())
                assertEquals(103L, cursor.getLong(0))
                assertEquals(50000L, cursor.getLong(2))
                assertEquals("تأمین‌کننده دوم", cursor.getString(3))
                assertEquals("BUY-103", cursor.getString(5))
                assertFalse(cursor.moveToNext())
            }

            val createdTables = mutableSetOf<String>()
            db.query(
                "SELECT name FROM sqlite_master WHERE type = 'table'"
            ).use { cursor ->
                while (cursor.moveToNext()) createdTables += cursor.getString(0)
            }
            assertTrue(createdTables.contains("negative_stock_shortage_layers"))
            assertTrue(createdTables.contains("negative_stock_cost_allocations"))

            val reversalIndexFound = db.query(
                "PRAGMA index_list(financial_transactions)"
            ).use { cursor ->
                val nameIndex = cursor.getColumnIndexOrThrow("name")
                val uniqueIndex = cursor.getColumnIndexOrThrow("unique")
                var found = false
                while (cursor.moveToNext()) {
                    if (
                        cursor.getString(nameIndex) ==
                        "index_financial_transactions_reversalOfTransactionId"
                    ) {
                        found = cursor.getInt(uniqueIndex) == 1
                    }
                }
                found
            }
            assertTrue(reversalIndexFound)

            // NULL reversal references remain valid for all legacy transactions.
            db.query(
                "SELECT COUNT(*) FROM financial_transactions WHERE reversalOfTransactionId IS NOT NULL"
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }

            // The new FIFO allocation table must enforce its declared parent relation.
            db.execSQL(
                """
                INSERT INTO negative_stock_shortage_layers (
                    id, productId, sourceInvoiceId, sourceInvoiceItemId, createdAt,
                    originalQuantity, returnedQuantity, openQuantity, provisionalUnitCost
                ) VALUES (1, 7, 201, 301, 2001, '2', '0', '2', 100)
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT INTO negative_stock_cost_allocations (
                    idempotencyKey, entryType, shortageLayerId, productId,
                    sourceInvoiceId, sourceInvoiceItemId, purchaseInvoiceId,
                    purchaseInvoiceItemId, allocatedQuantity, provisionalUnitCost,
                    actualUnitCost, adjustmentAmount, createdAt
                ) VALUES ('migration-test-1', 'ALLOCATION', 1, 7, 201, 301, 202, 302,
                          '1', 100, 110, 10, 2002)
                """.trimIndent()
            )
            db.query("PRAGMA foreign_key_check").use { cursor ->
                assertFalse("Foreign-key violations found after migration", cursor.moveToFirst())
            }

            // The idempotency key must reject a duplicate allocation even when
            // every other allocation field is valid.
            var duplicateAllocationRejected = false
            try {
                db.execSQL(
                    """
                    INSERT INTO negative_stock_cost_allocations (
                        idempotencyKey, entryType, shortageLayerId, productId,
                        sourceInvoiceId, sourceInvoiceItemId, purchaseInvoiceId,
                        purchaseInvoiceItemId, allocatedQuantity, provisionalUnitCost,
                        actualUnitCost, adjustmentAmount, createdAt
                    ) VALUES ('migration-test-1', 'ALLOCATION', 1, 7, 201, 301, 202, 302,
                              '1', 100, 110, 10, 2003)
                    """.trimIndent()
                )
            } catch (_: android.database.sqlite.SQLiteConstraintException) {
                duplicateAllocationRejected = true
            }
            assertTrue("Duplicate FIFO idempotency key was accepted", duplicateAllocationRejected)

            // Multiple legacy NULL reversal references are allowed, but the
            // same non-NULL original transaction may be reversed only once.
            db.execSQL(
                "UPDATE financial_transactions SET reversalOfTransactionId = 101 WHERE id = 102"
            )
            var duplicateReversalRejected = false
            try {
                db.execSQL(
                    "UPDATE financial_transactions SET reversalOfTransactionId = 101 WHERE id = 103"
                )
            } catch (_: android.database.sqlite.SQLiteConstraintException) {
                duplicateReversalRejected = true
            }
            assertTrue("Duplicate financial transaction reversal was accepted", duplicateReversalRejected)
        } finally {
            upgradedHelper.close()
        }
    }

    private fun createVersion15FinancialTransactions(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE financial_transactions (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                type TEXT NOT NULL,
                amount INTEGER NOT NULL,
                customerId INTEGER,
                customerName TEXT NOT NULL,
                bankAccountId INTEGER,
                bankAccountName TEXT NOT NULL,
                category TEXT NOT NULL,
                paymentMethod TEXT NOT NULL,
                referenceInvoiceNumber TEXT NOT NULL,
                trackingNumber TEXT NOT NULL,
                description TEXT NOT NULL,
                timestamp INTEGER NOT NULL,
                dateShamsi TEXT NOT NULL,
                invoicePaymentId INTEGER,
                toBankAccountId INTEGER
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX index_financial_transactions_timestamp ON financial_transactions(timestamp)"
        )
        db.execSQL(
            "CREATE INDEX index_financial_transactions_customerId ON financial_transactions(customerId)"
        )
        db.execSQL(
            "CREATE INDEX index_financial_transactions_bankAccountId ON financial_transactions(bankAccountId)"
        )
        db.execSQL(
            "CREATE INDEX index_financial_transactions_toBankAccountId ON financial_transactions(toBankAccountId)"
        )
        db.execSQL(
            "CREATE INDEX index_financial_transactions_invoicePaymentId ON financial_transactions(invoicePaymentId)"
        )
    }
}
