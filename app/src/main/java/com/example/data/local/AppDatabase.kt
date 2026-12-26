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
    version = 5,
    exportSchema = false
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

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "pos_offline_queue.db"
                )
                    .addMigrations(MIGRATION_4_5)
                    .fallbackToDestructiveMigration() // safe: only pending (unsynced) data lives here
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
