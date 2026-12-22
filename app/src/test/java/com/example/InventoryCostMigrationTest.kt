package com.example

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class InventoryCostMigrationTest {

    private var helper: SupportSQLiteOpenHelper? = null

    @After
    fun tearDown() {
        helper?.close()
    }


    @Test
    fun migration16To17PersistsLayersAndDoesNotPromoteLegacyCostPlaceholders() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(null)
            .callback(object : SupportSQLiteOpenHelper.Callback(13) {
                override fun onCreate(db: SupportSQLiteDatabase) = Unit
                override fun onUpgrade(
                    db: SupportSQLiteDatabase,
                    oldVersion: Int,
                    newVersion: Int
                ) = Unit
            })
            .build()
        helper = FrameworkSQLiteOpenHelperFactory().create(configuration)
        val db = helper!!.writableDatabase

        AppDatabase.MIGRATION_13_14.migrate(db)
        AppDatabase.MIGRATION_14_15.migrate(db)
        db.execSQL(
            """
            INSERT INTO inventory_cost_balances
                (productId, quantity, inventoryValue, averageUnitCost, lastKnownUnitCost,
                 hasKnownUnitCost, updatedAt)
            VALUES (41, 7.5, 900, 120, 125, 0, 123456)
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO inventory_cost_movements
                (id, productId, sourceKey, sourceType, sourceId, sourceLineId,
                 occurredAt, sequence, quantityDelta, unitCost, recognizedCost,
                 costVariance, unitCostKnown, recognizedCostKnown, costVarianceKnown,
                 resultingQuantity, resultingInventoryValue, averageUnitCost, lastKnownUnitCost)
            VALUES (9, 41, 'legacy-source', 'legacy', 8, 3,
                    123400, 2, 7.5, 120, 900, 0, 0, 0, 0, 7.5, 900, 120, 125)
            """.trimIndent()
        )

        AppDatabase.MIGRATION_16_17.migrate(db)
        AppDatabase.MIGRATION_17_18.migrate(db)

        db.query(
            """
            SELECT quantity, inventoryValue, averageUnitCost, hasKnownUnitCost,
                   knownQuantity, unknownQuantity, shortageQuantity,
                   knownInventoryValue, shortageProvisionalValue
            FROM inventory_cost_balances WHERE productId = 41
            """.trimIndent()
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(7.5, cursor.getDouble(0), 0.000001)
            assertEquals(0L, cursor.getLong(1))
            assertEquals(0L, cursor.getLong(2))
            assertEquals(0, cursor.getInt(3))
            assertEquals(0.0, cursor.getDouble(4), 0.000001)
            assertEquals(7.5, cursor.getDouble(5), 0.000001)
            assertEquals(0.0, cursor.getDouble(6), 0.000001)
            assertEquals(0L, cursor.getLong(7))
            assertEquals(0L, cursor.getLong(8))
        }

        db.query(
            """
            SELECT resultingQuantity, resultingInventoryValue, averageUnitCost,
                   resultingKnownQuantity, resultingUnknownQuantity,
                   resultingShortageQuantity, resultingKnownInventoryValue,
                   resultingShortageProvisionalValue, unitCostKnown,
                   recognizedCostKnown, costVarianceKnown, resultingHasKnownUnitCost
            FROM inventory_cost_movements WHERE id = 9
            """.trimIndent()
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(7.5, cursor.getDouble(0), 0.000001)
            assertEquals(0L, cursor.getLong(1))
            assertEquals(0L, cursor.getLong(2))
            assertEquals(0.0, cursor.getDouble(3), 0.000001)
            assertEquals(7.5, cursor.getDouble(4), 0.000001)
            assertEquals(0.0, cursor.getDouble(5), 0.000001)
            assertEquals(0L, cursor.getLong(6))
            assertEquals(0L, cursor.getLong(7))
            assertEquals(0, cursor.getInt(8))
            assertEquals(0, cursor.getInt(9))
            assertEquals(0, cursor.getInt(10))
            // Legacy movements cannot prove whether the last known unit cost was available.
            assertEquals(0, cursor.getInt(11))
        }
    }

    @Test
    fun migration13To15PreservesLegacyRowsAndMarksTheirCostStatusUnknown() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(null)
            .callback(object : SupportSQLiteOpenHelper.Callback(13) {
                override fun onCreate(db: SupportSQLiteDatabase) = Unit
                override fun onUpgrade(
                    db: SupportSQLiteDatabase,
                    oldVersion: Int,
                    newVersion: Int
                ) = Unit
            })
            .build()
        helper = FrameworkSQLiteOpenHelperFactory().create(configuration)
        val db = helper!!.writableDatabase

        // Reproduce the costing tables as they existed at schema version 14.
        AppDatabase.MIGRATION_13_14.migrate(db)
        db.execSQL(
            """
            INSERT INTO inventory_cost_balances
                (productId, quantity, inventoryValue, averageUnitCost, lastKnownUnitCost, updatedAt)
            VALUES (41, 7.5, 900, 120, 125, 123456)
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO inventory_cost_movements
                (id, productId, sourceKey, sourceType, sourceId, sourceLineId,
                 occurredAt, sequence, quantityDelta, unitCost, recognizedCost,
                 costVariance, resultingQuantity, resultingInventoryValue,
                 averageUnitCost, lastKnownUnitCost)
            VALUES (9, 41, 'legacy-source', 'legacy', 8, 3,
                    123400, 2, 7.5, 120, 0, 0, 7.5, 900, 120, 125)
            """.trimIndent()
        )

        AppDatabase.MIGRATION_14_15.migrate(db)

        db.query(
            """
            SELECT quantity, inventoryValue, averageUnitCost, lastKnownUnitCost,
                   hasKnownUnitCost
            FROM inventory_cost_balances WHERE productId = 41
            """.trimIndent()
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(7.5, cursor.getDouble(0), 0.000001)
            assertEquals(900L, cursor.getLong(1))
            assertEquals(120L, cursor.getLong(2))
            assertEquals(125L, cursor.getLong(3))
            // Legacy numeric values are retained, but are not promoted to verified costs.
            assertEquals(0, cursor.getInt(4))
        }

        db.query(
            """
            SELECT unitCostKnown, recognizedCostKnown, costVarianceKnown
            FROM inventory_cost_movements WHERE id = 9
            """.trimIndent()
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
            assertEquals(0, cursor.getInt(1))
            assertEquals(0, cursor.getInt(2))
        }
    }

    @Test
    fun migration19To20_preservesInvoicesAndLeavesLegacyTaxTreatmentUnknown() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(null)
            .callback(object : SupportSQLiteOpenHelper.Callback(19) {
                override fun onCreate(db: SupportSQLiteDatabase) = Unit
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build()
        helper = FrameworkSQLiteOpenHelperFactory().create(configuration)
        val db = helper!!.writableDatabase
        db.execSQL("CREATE TABLE invoices (id INTEGER PRIMARY KEY NOT NULL, invoiceNumber TEXT NOT NULL, taxAmount INTEGER NOT NULL)")
        db.execSQL("INSERT INTO invoices (id, invoiceNumber, taxAmount) VALUES (7, 'OLD-PURCHASE', 1250)")
        AppDatabase.MIGRATION_19_20.migrate(db)
        db.query("SELECT invoiceNumber, taxAmount, purchaseTaxRecoverable FROM invoices WHERE id = 7").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("OLD-PURCHASE", cursor.getString(0))
            assertEquals(1250L, cursor.getLong(1))
            assertTrue(cursor.isNull(2))
        }
    }

    @Test
    fun migration20To21AddsNullableExactTotalAndLeavesLegacyMovementUnknown() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(null)
            .callback(object : SupportSQLiteOpenHelper.Callback(20) {
                override fun onCreate(db: SupportSQLiteDatabase) = Unit
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build()
        helper = FrameworkSQLiteOpenHelperFactory().create(configuration)
        val db = helper!!.writableDatabase
        db.execSQL("""
            CREATE TABLE inventory_cost_movements (
                id INTEGER PRIMARY KEY NOT NULL,
                productId INTEGER NOT NULL,
                sourceKey TEXT NOT NULL
            )
        """.trimIndent())
        db.execSQL("INSERT INTO inventory_cost_movements (id, productId, sourceKey) VALUES (1, 5, 'legacy')")
        AppDatabase.MIGRATION_20_21.migrate(db)
        db.query("SELECT totalCost FROM inventory_cost_movements WHERE id = 1").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue(cursor.isNull(0))
        }
    }

}
