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
class ChequeTransferMigrationTest {
    private var helper: SupportSQLiteOpenHelper? = null

    @After
    fun tearDown() {
        helper?.close()
    }

    @Test
    fun migration21To22CreatesTransferLedgerWithoutChangingLegacyChequeRows() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(null)
            .callback(object : SupportSQLiteOpenHelper.Callback(21) {
                override fun onCreate(db: SupportSQLiteDatabase) = Unit
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        helper = FrameworkSQLiteOpenHelperFactory().create(configuration)
        val db = helper!!.writableDatabase

        db.execSQL("""
            CREATE TABLE cheques (
                id INTEGER PRIMARY KEY NOT NULL,
                chequeNumber TEXT NOT NULL,
                amount INTEGER NOT NULL,
                status TEXT NOT NULL
            )
        """.trimIndent())
        db.execSQL("INSERT INTO cheques (id, chequeNumber, amount, status) VALUES (9, 'OLD-009', 750000, 'خرج_شده')")

        AppDatabase.MIGRATION_21_22.migrate(db)

        db.query("SELECT chequeNumber, amount, status FROM cheques WHERE id = 9").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("OLD-009", cursor.getString(0))
            assertEquals(750000L, cursor.getLong(1))
            assertEquals("خرج_شده", cursor.getString(2))
        }

        db.execSQL("""
            INSERT INTO cheque_transfer_records (
                chequeId, sourceInvoiceId, sourceInvoicePaymentId, destinationType,
                destinationInvoiceId, destinationInvoicePaymentId,
                destinationFinancialTransactionId, recipientName, amount,
                transferredDateShamsi, notes, status, returnedDateShamsi,
                reversalFinancialTransactionId, createdAt
            ) VALUES (9, 3, 11, 'فاکتور_خرید', 7, 18, NULL, 'تأمین‌کننده', 750000,
                      '1405/10/20', 'تست مهاجرت', 'فعال', '', NULL, 123456)
        """.trimIndent())

        db.query("""
            SELECT chequeId, sourceInvoiceId, sourceInvoicePaymentId, destinationType,
                   destinationInvoiceId, destinationInvoicePaymentId, recipientName,
                   amount, status
            FROM cheque_transfer_records WHERE chequeId = 9
        """.trimIndent()).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(9L, cursor.getLong(0))
            assertEquals(3L, cursor.getLong(1))
            assertEquals(11L, cursor.getLong(2))
            assertEquals("فاکتور_خرید", cursor.getString(3))
            assertEquals(7L, cursor.getLong(4))
            assertEquals(18L, cursor.getLong(5))
            assertEquals("تأمین‌کننده", cursor.getString(6))
            assertEquals(750000L, cursor.getLong(7))
            assertEquals("فعال", cursor.getString(8))
        }

        db.query("PRAGMA index_list('cheque_transfer_records')").use { cursor ->
            val names = mutableSetOf<String>()
            while (cursor.moveToNext()) names.add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
            assertTrue(names.contains("index_cheque_transfer_records_chequeId"))
            assertTrue(names.contains("index_cheque_transfer_records_sourceInvoicePaymentId"))
            assertTrue(names.contains("index_cheque_transfer_records_destinationInvoicePaymentId"))
            assertTrue(names.contains("index_cheque_transfer_records_destinationFinancialTransactionId"))
            assertTrue(names.contains("index_cheque_transfer_records_status"))
        }
    }
}
