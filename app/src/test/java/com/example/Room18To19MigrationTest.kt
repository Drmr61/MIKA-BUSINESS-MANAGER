package com.example

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.InventoryValuationMigration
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
class Room18To19MigrationTest {
    private lateinit var context: Context
    private val databaseName = "room_18_to_19_partial_reversal_test.db"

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
    fun migration_allows_multiple_partial_reversals_without_losing_existing_journal_rows() {
        val v18 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(databaseName)
                .callback(object : SupportSQLiteOpenHelper.Callback(18) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE inventory_valuation_entries (
                                id INTEGER PRIMARY KEY NOT NULL,
                                reversesEntryId INTEGER,
                                FOREIGN KEY(reversesEntryId)
                                    REFERENCES inventory_valuation_entries(id)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "CREATE UNIQUE INDEX index_inventory_valuation_entries_reversesEntryId " +
                                "ON inventory_valuation_entries(reversesEntryId)"
                        )
                        db.execSQL("INSERT INTO inventory_valuation_entries(id, reversesEntryId) VALUES (1, NULL)")
                    }

                    override fun onUpgrade(
                        db: SupportSQLiteDatabase,
                        oldVersion: Int,
                        newVersion: Int
                    ) = Unit

                    override fun onConfigure(db: SupportSQLiteDatabase) {
                        db.execSQL("PRAGMA foreign_keys=ON")
                    }
                })
                .build()
        )
        v18.writableDatabase
        v18.close()

        val v19 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(databaseName)
                .callback(object : SupportSQLiteOpenHelper.Callback(19) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit

                    override fun onUpgrade(
                        db: SupportSQLiteDatabase,
                        oldVersion: Int,
                        newVersion: Int
                    ) {
                        if (oldVersion < 19 && newVersion >= 19) {
                            InventoryValuationMigration.MIGRATION_18_19.migrate(db)
                        }
                    }

                    override fun onConfigure(db: SupportSQLiteDatabase) {
                        db.execSQL("PRAGMA foreign_keys=ON")
                    }
                })
                .build()
        )

        try {
            val db = v19.writableDatabase
            db.query("PRAGMA user_version").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(19, cursor.getInt(0))
            }

            var uniqueFlag = -1
            db.query("PRAGMA index_list('inventory_valuation_entries')").use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getString(1) == "index_inventory_valuation_entries_reversesEntryId") {
                        uniqueFlag = cursor.getInt(2)
                    }
                }
            }
            assertEquals("Reversal lookup index must be non-unique", 0, uniqueFlag)

            db.execSQL("INSERT INTO inventory_valuation_entries(id, reversesEntryId) VALUES (2, 1)")
            db.execSQL("INSERT INTO inventory_valuation_entries(id, reversesEntryId) VALUES (3, 1)")

            db.query(
                "SELECT COUNT(*) FROM inventory_valuation_entries WHERE reversesEntryId = 1"
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(2, cursor.getInt(0))
            }
            db.query("SELECT COUNT(*) FROM inventory_valuation_entries").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(3, cursor.getInt(0))
            }
            db.query("PRAGMA foreign_key_check").use { cursor ->
                assertFalse("Foreign-key violations after Room 19 migration", cursor.moveToFirst())
            }
        } finally {
            v19.close()
        }
    }
}
