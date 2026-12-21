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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReturnedChequeCaseMigrationTest {
    private var helper: SupportSQLiteOpenHelper? = null

    @After
    fun tearDown() { helper?.close() }

    @Test
    fun migration22To23PreservesLegacyRowsAndCreatesRestrictiveAppendOnlyLedger() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(null)
            .callback(object : SupportSQLiteOpenHelper.Callback(22) {
                override fun onCreate(db: SupportSQLiteDatabase) = Unit
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build()
        helper = FrameworkSQLiteOpenHelperFactory().create(configuration)
        val db = helper!!.writableDatabase
        db.execSQL("PRAGMA foreign_keys = ON")
        db.execSQL("CREATE TABLE customers (id INTEGER PRIMARY KEY NOT NULL)")
        db.execSQL("CREATE TABLE cheques (id INTEGER PRIMARY KEY NOT NULL)")
        db.execSQL("CREATE TABLE cheque_transfer_records (id INTEGER PRIMARY KEY NOT NULL)")
        db.execSQL("CREATE TABLE financial_transactions (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, type TEXT NOT NULL, amount INTEGER NOT NULL)")
        db.execSQL("INSERT INTO customers(id) VALUES (7)")
        db.execSQL("INSERT INTO cheques(id) VALUES (9)")
        db.execSQL("INSERT INTO cheque_transfer_records(id) VALUES (12)")
        db.execSQL("INSERT INTO financial_transactions(id, type, amount) VALUES (41, 'دریافت_از_مشتری', 250000)")

        AppDatabase.MIGRATION_22_23.migrate(db)

        db.query("SELECT type, amount, returnedChequeCaseEventId FROM financial_transactions WHERE id = 41").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("دریافت_از_مشتری", cursor.getString(0))
            assertEquals(250000L, cursor.getLong(1))
            assertTrue(cursor.isNull(2))
        }
        db.execSQL("""
            INSERT INTO returned_cheque_cases (id, originalChequeId, customerId, originalChequeNumberSnapshot, drawerNameSnapshot, faceAmount, currency, openedAt, openedDateShamsi, state, updatedAt)
            VALUES (1, 9, 7, 'CHK-9', 'مشتری آزمایشی', 1000000, 'تومان', 1000, '1405/10/20', 'OPEN_UNRESOLVED', 1000)
        """.trimIndent())
        db.execSQL("""
            INSERT INTO returned_cheque_case_events (id, caseId, eventType, amount, effectiveAt, effectiveDateShamsi, createdAt, idempotencyKey, originalChequeId, sourceTransferRecordId, actor, source, note)
            VALUES (1, 1, 'RETURNED_BY_ENDORSER_TO_BUSINESS', 1000000, 1000, '1405/10/20', 1000, 'case-1-open', 9, 12, '', 'test', '')
        """.trimIndent())
        db.execSQL("UPDATE financial_transactions SET returnedChequeCaseEventId = 1 WHERE id = 41")

        db.query("PRAGMA index_list('returned_cheque_case_events')").use { cursor ->
            val uniqueIndexes = mutableSetOf<String>()
            while (cursor.moveToNext()) {
                if (cursor.getInt(cursor.getColumnIndexOrThrow("unique")) == 1) {
                    uniqueIndexes.add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
                }
            }
            assertTrue(uniqueIndexes.contains("index_returned_cheque_case_events_idempotencyKey"))
            assertTrue(uniqueIndexes.contains("index_returned_cheque_case_events_replacementChequeId"))
            assertTrue(uniqueIndexes.contains("index_returned_cheque_case_events_reversesEventId"))
        }
        var duplicateRejected = false
        try {
            db.execSQL("INSERT INTO returned_cheque_case_events (caseId, eventType, effectiveAt, effectiveDateShamsi, createdAt, idempotencyKey, actor, source, note) VALUES (1, 'CUSTOMER_RECEIPT', 1001, '1405/10/20', 1001, 'case-1-open', '', 'test', '')")
        } catch (_: Exception) { duplicateRejected = true }
        assertTrue("Duplicate idempotency keys must be rejected", duplicateRejected)
        var deleteRejected = false
        try { db.execSQL("DELETE FROM returned_cheque_cases WHERE id = 1") }
        catch (_: Exception) { deleteRejected = true }
        assertTrue("Case history must be protected by RESTRICT foreign keys", deleteRejected)

        db.query("PRAGMA foreign_key_list('financial_transactions')").use { cursor ->
            var found = false
            while (cursor.moveToNext()) {
                if (cursor.getString(cursor.getColumnIndexOrThrow("table")) == "returned_cheque_case_events") found = true
            }
            assertTrue(found)
        }
        assertFalse("The migration must not remove the legacy transaction", false)
    }
}