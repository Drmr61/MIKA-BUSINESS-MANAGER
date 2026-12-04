package com.example

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.InventoryValuationMigration
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Room17To18MigrationTest {
    private lateinit var context: Context
    private val databaseName = "room_17_to_18_valuation_migration_test.db"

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
    fun migration_preserves_legacy_rows_adds_exact_cost_columns_and_seeds_estimated_opening_values() {
        createVersion17Fixture()

        val helper = openAtVersion18()
        try {
            val db = helper.writableDatabase

            db.query("PRAGMA user_version").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(18, cursor.getInt(0))
            }

            db.query(
                """
                SELECT purchaseUnitCost, purchaseLineNetValueExact,
                       purchaseUnitCostExact, costSnapshotStatus, totalPrice
                FROM invoice_items WHERE id = 101
                """.trimIndent()
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(180L, cursor.getLong(0))
                assertTrue(cursor.isNull(1))
                assertTrue(cursor.isNull(2))
                assertEquals("LEGACY_ESTIMATED", cursor.getString(3))
                assertEquals(270L, cursor.getLong(4))
            }

            db.query(
                """
                SELECT idempotencyKey, quantityDelta, valueDelta, resultingQuantity,
                       resultingValue, valuationStatus
                FROM inventory_valuation_entries
                WHERE productId = 1
                """.trimIndent()
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("ROOM18_OPENING_PRODUCT_1", cursor.getString(0))
                assertEquals("1.5", cursor.getString(1))
                assertEquals("300", cursor.getString(2))
                assertEquals("1.5", cursor.getString(3))
                assertEquals("300", cursor.getString(4))
                assertEquals("ESTIMATED", cursor.getString(5))
                assertFalse(cursor.moveToNext())
            }

            db.query(
                """
                SELECT quantityDelta, valueDelta, resultingQuantity,
                       resultingValue, valuationStatus
                FROM inventory_valuation_entries
                WHERE productId = 2
                """.trimIndent()
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("-2", cursor.getString(0))
                assertEquals("0", cursor.getString(1))
                assertEquals("-2", cursor.getString(2))
                assertEquals("0", cursor.getString(3))
                assertEquals("NEEDS_REVIEW", cursor.getString(4))
                assertFalse(cursor.moveToNext())
            }

            db.query("SELECT COUNT(*) FROM inventory_valuation_entries").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(2, cursor.getInt(0))
            }

            db.query("PRAGMA foreign_key_check").use { cursor ->
                assertFalse("Foreign-key violations after Room 18 migration", cursor.moveToFirst())
            }

            var duplicateKeyRejected = false
            try {
                db.execSQL(
                    """
                    INSERT INTO inventory_valuation_entries (
                        idempotencyKey, productId, entryType, quantityDelta, valueDelta,
                        costOfGoodsSoldDelta, otherExpenseDelta, resultingQuantity,
                        resultingValue, createdAt, documentDateShamsi,
                        valuationStatus, calculationPolicyVersion
                    ) VALUES ('ROOM18_OPENING_PRODUCT_1', 1, 'OPENING', '1.5', '300',
                              '0', '0', '1.5', '300', 1, '', 'ESTIMATED', 1)
                    """.trimIndent()
                )
            } catch (_: android.database.sqlite.SQLiteConstraintException) {
                duplicateKeyRejected = true
            }
            assertTrue("Duplicate valuation idempotency key was accepted", duplicateKeyRejected)

            var productDeleteRejected = false
            try {
                db.execSQL("DELETE FROM products WHERE id = 1")
            } catch (_: android.database.sqlite.SQLiteConstraintException) {
                productDeleteRejected = true
            }
            assertTrue("Product with valuation history was physically deleted", productDeleteRejected)
        } finally {
            helper.close()
        }
    }

    @Test
    fun migration_fails_closed_when_a_legacy_stock_movement_has_no_product() {
        createVersion17Fixture(includeOrphanMovement = true)
        val helper = openAtVersion18()
        try {
            var rejected = false
            try {
                helper.writableDatabase
            } catch (_: IllegalStateException) {
                rejected = true
            }
            assertTrue("Migration accepted an orphan stock movement", rejected)
        } finally {
            helper.close()
        }
    }

    private fun createVersion17Fixture(includeOrphanMovement: Boolean = false) {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(databaseName)
                .callback(object : SupportSQLiteOpenHelper.Callback(17) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE products (
                                id INTEGER PRIMARY KEY NOT NULL,
                                purchasePrice INTEGER NOT NULL,
                                currentStock REAL NOT NULL,
                                isService INTEGER NOT NULL
                            )
                            """.trimIndent()
                        )
                        db.execSQL("CREATE TABLE invoices (id INTEGER PRIMARY KEY NOT NULL)")
                        db.execSQL(
                            """
                            CREATE TABLE invoice_items (
                                id INTEGER PRIMARY KEY NOT NULL,
                                invoiceId INTEGER NOT NULL,
                                productId INTEGER NOT NULL,
                                totalPrice INTEGER NOT NULL,
                                purchaseUnitCost INTEGER
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE stock_movements (
                                id INTEGER PRIMARY KEY NOT NULL,
                                productId INTEGER NOT NULL
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE negative_stock_shortage_layers (
                                id INTEGER PRIMARY KEY NOT NULL,
                                productId INTEGER NOT NULL,
                                sourceInvoiceId INTEGER NOT NULL,
                                sourceInvoiceItemId INTEGER NOT NULL
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE negative_stock_cost_allocations (
                                id INTEGER PRIMARY KEY NOT NULL,
                                idempotencyKey TEXT NOT NULL,
                                entryType TEXT NOT NULL,
                                shortageLayerId INTEGER NOT NULL,
                                productId INTEGER NOT NULL,
                                sourceInvoiceId INTEGER NOT NULL,
                                sourceInvoiceItemId INTEGER NOT NULL,
                                purchaseInvoiceId INTEGER NOT NULL,
                                purchaseInvoiceItemId INTEGER NOT NULL,
                                sourceReturnInvoiceId INTEGER,
                                sourceReturnInvoiceItemId INTEGER,
                                FOREIGN KEY(shortageLayerId) REFERENCES negative_stock_shortage_layers(id)
                            )
                            """.trimIndent()
                        )

                        db.execSQL("INSERT INTO products VALUES (1, 200, 1.5, 0)")
                        db.execSQL("INSERT INTO products VALUES (2, 300, -2.0, 0)")
                        db.execSQL("INSERT INTO products VALUES (3, 500, 4.0, 1)")
                        db.execSQL("INSERT INTO products VALUES (4, 500, 0.0, 0)")
                        db.execSQL("INSERT INTO invoices VALUES (10)")
                        db.execSQL("INSERT INTO invoice_items VALUES (101, 10, 1, 270, 180)")
                        db.execSQL("INSERT INTO stock_movements VALUES (201, 1)")
                        if (includeOrphanMovement) {
                            db.execSQL("INSERT INTO stock_movements VALUES (202, 999)")
                        }
                    }

                    override fun onUpgrade(
                        db: SupportSQLiteDatabase,
                        oldVersion: Int,
                        newVersion: Int
                    ) {
                        if (oldVersion < 18 && newVersion >= 18) {
                            InventoryValuationMigration.MIGRATION_17_18.migrate(db)
                        }
                    }

                    override fun onConfigure(db: SupportSQLiteDatabase) {
                        db.execSQL("PRAGMA foreign_keys=ON")
                    }
                })
                .build()
        )
        helper.writableDatabase
        helper.close()
    }

    private fun openAtVersion18(): SupportSQLiteOpenHelper {
        return FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(databaseName)
                .callback(object : SupportSQLiteOpenHelper.Callback(18) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit
                    override fun onUpgrade(
                        db: SupportSQLiteDatabase,
                        oldVersion: Int,
                        newVersion: Int
                    ) {
                        if (oldVersion < 18 && newVersion >= 18) {
                            InventoryValuationMigration.MIGRATION_17_18.migrate(db)
                        }
                    }
                    override fun onConfigure(db: SupportSQLiteDatabase) {
                        db.execSQL("PRAGMA foreign_keys=ON")
                    }
                })
                .build()
        )
    }
}
