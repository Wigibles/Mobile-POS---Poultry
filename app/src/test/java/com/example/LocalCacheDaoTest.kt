package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.CachedCollectionEntity
import com.example.data.local.PendingTransactionEntity
import com.example.data.local.PendingTransactionItemEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Validates the Room v6 schema, retry tracking, and the read-cache DAO against SQLite. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalCacheDaoTest {

    @Test
    fun cachedCollectionRoundTripsAndClears() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.pendingTransactionDao()
            assertNull(dao.getCachedCollection("v1:products"))

            dao.putCachedCollection(CachedCollectionEntity("v1:products", "[{\"id\":1}]", 111L))
            assertEquals("[{\"id\":1}]", dao.getCachedCollection("v1:products")?.payload)
            assertEquals(111L, dao.getCachedCollection("v1:products")?.updatedAt)

            // REPLACE on the same key (a newer snapshot).
            dao.putCachedCollection(CachedCollectionEntity("v1:products", "[]", 222L))
            assertEquals("[]", dao.getCachedCollection("v1:products")?.payload)

            dao.clearCachedCollections()
            assertNull(dao.getCachedCollection("v1:products"))
        } finally {
            db.close()
        }
    }

    @Test
    fun pendingFailureTrackingCountsAndSeparatesRetryableRows() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.pendingTransactionDao()
            val id = dao.enqueueTransaction(
                PendingTransactionEntity(
                    customerName = "Test",
                    status = "UNPAID",
                    subtotal = 100.0,
                    tax = 0.0,
                    discount = 0.0,
                    totalAmount = 100.0,
                    createdAt = 1000L
                ),
                listOf(
                    PendingTransactionItemEntity(
                        pendingTransactionLocalId = 0,
                        productId = 1,
                        productName = "Feed",
                        variationName = "1kg",
                        price = 100.0,
                        quantity = 1.0,
                        multiplier = 1.0
                    )
                )
            )

            assertEquals(1, dao.retryablePendingCount(maxRetries = 5))
            repeat(5) {
                dao.recordTransactionFailure(id, "HTTP 422 invalid row")
            }

            val row = dao.getUnsyncedTransactions().single()
            assertEquals(5, row.retryCount)
            assertEquals("HTTP 422 invalid row", row.lastError)
            assertEquals(0, dao.retryablePendingCount(maxRetries = 5))
        } finally {
            db.close()
        }
    }

    @Test
    fun migration5To6AddsRetryColumnsWithoutDroppingRows() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_5_6_test.db"
        context.deleteDatabase(dbName)
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(5) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE `pending_transactions` (`localId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `customer_name` TEXT, `status` TEXT NOT NULL, `subtotal` REAL NOT NULL, `tax` REAL NOT NULL, `discount` REAL NOT NULL, `total_amount` REAL NOT NULL, `created_at` INTEGER NOT NULL, `synced_at` INTEGER)")
                        db.execSQL("CREATE TABLE `pending_cash_outs` (`localId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `cashier_name` TEXT NOT NULL, `amount` REAL NOT NULL, `note` TEXT, `created_at` INTEGER NOT NULL, `synced_at` INTEGER)")
                        db.execSQL("CREATE TABLE `pending_borrows` (`localId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `borrower_name` TEXT NOT NULL, `amount` REAL NOT NULL, `note` TEXT, `created_at` INTEGER NOT NULL, `synced_at` INTEGER)")
                        db.execSQL("CREATE TABLE `pending_operational_expenses` (`localId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `amount` REAL NOT NULL, `note` TEXT, `created_at` INTEGER NOT NULL, `synced_at` INTEGER)")
                        db.execSQL("CREATE TABLE `pending_sheet_entries` (`localId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `transaction_id` INTEGER NOT NULL, `payload_json` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `synced_at` INTEGER)")
                        db.execSQL("INSERT INTO `pending_transactions` VALUES (1, 'Maria', 'UNPAID', 50.0, 0.0, 0.0, 50.0, 1234, NULL)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val sqlite = helper.writableDatabase
        AppDatabase.MIGRATION_5_6.migrate(sqlite)
        sqlite.query("SELECT `customer_name`, `retry_count`, `last_error` FROM `pending_transactions`").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Maria", cursor.getString(0))
            assertEquals(0, cursor.getInt(1))
            assertTrue(cursor.isNull(2))
        }
        sqlite.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun appDatabaseSingletonBuildsWithoutMigrationConflict() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = AppDatabase.getInstance(context)
        assertEquals(6, db.openHelper.writableDatabase.version)
    }
}
