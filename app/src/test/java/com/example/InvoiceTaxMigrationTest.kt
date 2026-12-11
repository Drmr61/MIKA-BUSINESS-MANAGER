package com.example

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.BusinessSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class InvoiceTaxMigrationTest {

    private var helper: SupportSQLiteOpenHelper? = null

    @After
    fun tearDown() {
        helper?.close()
    }

    @Test
    fun newBusinessSettingsDoNotApplyAnyGlobalTaxRateByDefault() {
        assertEquals(0.0, BusinessSettings().taxPercent, 0.000001)
    }

    @Test
    fun migration15To16PreservesExistingInvoiceAmountsAndAddsDefaultRate() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(null)
            .callback(object : SupportSQLiteOpenHelper.Callback(15) {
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

        // Minimal pre-16 invoice table with the fields this migration must preserve.
        db.execSQL(
            """
            CREATE TABLE invoices (
                id INTEGER NOT NULL PRIMARY KEY,
                subtotal INTEGER NOT NULL,
                discountAmount INTEGER NOT NULL,
                taxAmount INTEGER NOT NULL,
                finalTotal INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            "INSERT INTO invoices (id, subtotal, discountAmount, taxAmount, finalTotal) " +
                "VALUES (7, 1000, 100, 90, 990)"
        )

        AppDatabase.MIGRATION_15_16.migrate(db)

        db.query(
            "SELECT subtotal, discountAmount, taxAmount, finalTotal, taxPercent FROM invoices WHERE id = 7"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1000L, cursor.getLong(0))
            assertEquals(100L, cursor.getLong(1))
            assertEquals(90L, cursor.getLong(2))
            assertEquals(990L, cursor.getLong(3))
            assertEquals(0.0, cursor.getDouble(4), 0.000001)
        }
    }
}
