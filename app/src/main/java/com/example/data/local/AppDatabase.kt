package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        PendingTransactionEntity::class,
        PendingTransactionItemEntity::class,
        PendingCashOutEntity::class,
        PendingBorrowEntity::class,
        PendingOperationalExpenseEntity::class,
        PendingSheetEntry::class,
        CachedCollectionEntity::class
    ],
    version = 6,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun pendingTransactionDao(): PendingTransactionDao

    companion object {
        /** Adds the read-cache table; pending queue rows are untouched. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `cached_collections` (" +
                        "`cache_key` TEXT NOT NULL, " +
                        "`payload` TEXT NOT NULL, " +
                        "`updated_at` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`cache_key`))"
                )
            }
        }

        /** Adds retry tracking columns so poisoned queue rows never block later offline writes. */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val tables = listOf(
                    "pending_transactions",
                    "pending_cash_outs",
                    "pending_borrows",
                    "pending_operational_expenses",
                    "pending_sheet_entries"
                )
                for (table in tables) {
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `retry_count` INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `last_error` TEXT")
                }
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "pos_offline_queue.db"
                )
                    .addMigrations(MIGRATION_4_5, MIGRATION_5_6)
                    // Only allow destructive fallback for obsolete pre-v4 schemas.
                    // Version 4+ has explicit migrations (4->5->6) so unsynced data is preserved.
                    .fallbackToDestructiveMigrationFrom(dropAllTables = false, 1, 2, 3)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
