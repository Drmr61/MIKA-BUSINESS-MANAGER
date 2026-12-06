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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Room19To20MigrationTest {
    private lateinit var context: Context
    private val databaseName = "room_19_to_20_invoice_item_history_test.db"

    @Before
    fun setUp() { context = ApplicationProvider.getApplicationContext(); context.deleteDatabase(databaseName) }
    @After
    fun tearDown() { context.deleteDatabase(databaseName) }

    @Test
    fun migration_marks_existing_invoice_items_current_and_adds_lookup_index() {
        val v19 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(databaseName)
                .callback(object : SupportSQLiteOpenHelper.Callback(19) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("""
                            CREATE TABLE invoice_items (
                                id INTEGER PRIMARY KEY NOT NULL,
                                invoiceId INTEGER NOT NULL,
                                productId INTEGER NOT NULL
                            )
                        """.trimIndent())
                        db.execSQL("CREATE INDEX index_invoice_items_invoiceId ON invoice_items(invoiceId)")
                        db.execSQL("INSERT INTO invoice_items(id, invoiceId, productId) VALUES (7, 3, 11)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                    override fun onConfigure(db: SupportSQLiteDatabase) { db.execSQL("PRAGMA foreign_keys=ON") }
                }).build()
        )
        v19.writableDatabase
        v19.close()

        val v20 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(databaseName)
                .callback(object : SupportSQLiteOpenHelper.Callback(20) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        if (oldVersion < 20 && newVersion >= 20) AppDatabase.MIGRATION_19_20.migrate(db)
                    }
                    override fun onConfigure(db: SupportSQLiteDatabase) { db.execSQL("PRAGMA foreign_keys=ON") }
                }).build()
        )
        try {
            val db = v20.writableDatabase
            db.query("PRAGMA user_version").use { cursor -> assertTrue(cursor.moveToFirst()); assertEquals(20, cursor.getInt(0)) }
            db.query("SELECT id, invoiceId, productId, isCurrent FROM invoice_items WHERE id = 7").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(7, cursor.getLong(0))
                assertEquals(3, cursor.getLong(1))
                assertEquals(11, cursor.getLong(2))
                assertEquals(1, cursor.getInt(3))
            }
            var compositeIndexFound = false
            db.query("PRAGMA index_list('invoice_items')").use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getString(1) == "index_invoice_items_invoiceId_isCurrent") compositeIndexFound = true
                }
            }
            assertTrue(compositeIndexFound)
            db.query("PRAGMA foreign_key_check").use { cursor -> assertFalse(cursor.moveToFirst()) }
        } finally { v20.close() }
    }
}