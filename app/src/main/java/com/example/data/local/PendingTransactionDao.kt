package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface PendingTransactionDao {

    // ── Write ──

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTransaction(tx: PendingTransactionEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertItems(items: List<PendingTransactionItemEntity>)

    @Transaction
    suspend fun enqueueTransaction(
        tx: PendingTransactionEntity,
        items: List<PendingTransactionItemEntity>
    ): Long {
        val localId = insertTransaction(tx)
        insertItems(items.map { it.copy(pendingTransactionLocalId = localId) })
        return localId
    }

    // ── Read (for sync) ──

    /** All unsynced transactions, oldest first. */
    @Query("SELECT * FROM pending_transactions WHERE synced_at IS NULL ORDER BY created_at ASC")
    suspend fun getUnsyncedTransactions(): List<PendingTransactionEntity>

    /** Items for a single pending transaction. */
    @Query("SELECT * FROM pending_transaction_items WHERE pending_tx_local_id = :localId")
    suspend fun getItemsForTransaction(localId: Long): List<PendingTransactionItemEntity>

    // ── Mark synced ──

    @Query("UPDATE pending_transactions SET synced_at = :syncedAt WHERE localId = :localId")
    suspend fun markSynced(localId: Long, syncedAt: Long = System.currentTimeMillis())

    /** Delete a successfully-synced transaction and its items (CASCADE handles items). */
    @Query("DELETE FROM pending_transactions WHERE localId = :localId")
    suspend fun deleteById(localId: Long)

    @Query("UPDATE pending_transactions SET retry_count = retry_count + 1, last_error = :error WHERE localId = :localId")
    suspend fun recordTransactionFailure(localId: Long, error: String?)

    // ── UI queries ──

    /** Live count of pending transactions so the UI can show a "syncing…" badge. */
    @Query("SELECT COUNT(*) FROM pending_transactions WHERE synced_at IS NULL")
    fun pendingCount(): Flow<Int>

    // Live views of queued records, merged into the Supabase lists so offline entries are
    // visible right away instead of looking like they failed (and getting re-entered).
    @Query("SELECT * FROM pending_transactions WHERE synced_at IS NULL")
    fun observePendingTransactions(): Flow<List<PendingTransactionEntity>>

    @Query("""
        SELECT i.* FROM pending_transaction_items i
        JOIN pending_transactions t ON t.localId = i.pending_tx_local_id
        WHERE t.synced_at IS NULL
    """)
    fun observePendingTransactionItems(): Flow<List<PendingTransactionItemEntity>>

    @Query("SELECT * FROM pending_cash_outs WHERE synced_at IS NULL")
    fun observePendingCashOuts(): Flow<List<PendingCashOutEntity>>

    @Query("SELECT * FROM pending_borrows WHERE synced_at IS NULL")
    fun observePendingBorrows(): Flow<List<PendingBorrowEntity>>

    @Query("SELECT * FROM pending_operational_expenses WHERE synced_at IS NULL")
    fun observePendingOperationalExpenses(): Flow<List<PendingOperationalExpenseEntity>>

    // ── Housekeeping ──

    /** Delete synced transactions older than [beforeMillis] to keep the table lean. */
    @Query("DELETE FROM pending_transactions WHERE synced_at IS NOT NULL AND synced_at < :beforeMillis")
    suspend fun deleteOldSynced(beforeMillis: Long)

    // ── Cash-Out entries ──

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCashOut(entry: PendingCashOutEntity): Long

    @Query("SELECT * FROM pending_cash_outs WHERE synced_at IS NULL ORDER BY created_at ASC")
    suspend fun getUnsyncedCashOuts(): List<PendingCashOutEntity>

    @Query("DELETE FROM pending_cash_outs WHERE localId = :localId")
    suspend fun deleteCashOutById(localId: Long)

    @Query("UPDATE pending_cash_outs SET retry_count = retry_count + 1, last_error = :error WHERE localId = :localId")
    suspend fun recordCashOutFailure(localId: Long, error: String?)

    @Query("SELECT COUNT(*) FROM pending_cash_outs WHERE synced_at IS NULL")
    fun pendingCashOutCount(): Flow<Int>

    // ── Borrow entries ──

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBorrow(entry: PendingBorrowEntity): Long

    @Query("SELECT * FROM pending_borrows WHERE synced_at IS NULL ORDER BY created_at ASC")
    suspend fun getUnsyncedBorrows(): List<PendingBorrowEntity>

    @Query("DELETE FROM pending_borrows WHERE localId = :localId")
    suspend fun deleteBorrowById(localId: Long)

    @Query("UPDATE pending_borrows SET retry_count = retry_count + 1, last_error = :error WHERE localId = :localId")
    suspend fun recordBorrowFailure(localId: Long, error: String?)

    @Query("SELECT COUNT(*) FROM pending_borrows WHERE synced_at IS NULL")
    fun pendingBorrowCount(): Flow<Int>

    // ── Operational Expense entries ──

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOperationalExpense(entry: PendingOperationalExpenseEntity): Long

    @Query("SELECT * FROM pending_operational_expenses WHERE synced_at IS NULL ORDER BY created_at ASC")
    suspend fun getUnsyncedOperationalExpenses(): List<PendingOperationalExpenseEntity>

    @Query("DELETE FROM pending_operational_expenses WHERE localId = :localId")
    suspend fun deleteOperationalExpenseById(localId: Long)

    @Query("UPDATE pending_operational_expenses SET retry_count = retry_count + 1, last_error = :error WHERE localId = :localId")
    suspend fun recordOperationalExpenseFailure(localId: Long, error: String?)

    @Query("SELECT COUNT(*) FROM pending_operational_expenses WHERE synced_at IS NULL")
    fun pendingOperationalExpenseCount(): Flow<Int>

    // ── Combined pending count (all types) for the UI badge ──

    @Query("""
        SELECT (
            (SELECT COUNT(*) FROM pending_transactions WHERE synced_at IS NULL) +
            (SELECT COUNT(*) FROM pending_cash_outs     WHERE synced_at IS NULL) +
            (SELECT COUNT(*) FROM pending_borrows       WHERE synced_at IS NULL) +
            (SELECT COUNT(*) FROM pending_operational_expenses WHERE synced_at IS NULL) +
            (SELECT COUNT(*) FROM pending_sheet_entries WHERE synced_at IS NULL)
        )
    """)
    fun totalPendingCount(): Flow<Int>

    /** User-visible pending count — excludes sheet entries (secondary sync). */
    @Query("""
        SELECT (
            (SELECT COUNT(*) FROM pending_transactions WHERE synced_at IS NULL) +
            (SELECT COUNT(*) FROM pending_cash_outs     WHERE synced_at IS NULL) +
            (SELECT COUNT(*) FROM pending_borrows       WHERE synced_at IS NULL) +
            (SELECT COUNT(*) FROM pending_operational_expenses WHERE synced_at IS NULL)
        )
    """)
    fun userPendingCount(): Flow<Int>

    /** One-shot count of unsynced rows still under the auto-retry cap. */
    @Query("""
        SELECT (
            (SELECT COUNT(*) FROM pending_transactions WHERE synced_at IS NULL AND retry_count < :maxRetries) +
            (SELECT COUNT(*) FROM pending_cash_outs     WHERE synced_at IS NULL AND retry_count < :maxRetries) +
            (SELECT COUNT(*) FROM pending_borrows       WHERE synced_at IS NULL AND retry_count < :maxRetries) +
            (SELECT COUNT(*) FROM pending_operational_expenses WHERE synced_at IS NULL AND retry_count < :maxRetries) +
            (SELECT COUNT(*) FROM pending_sheet_entries WHERE synced_at IS NULL AND retry_count < :maxRetries)
        )
    """)
    suspend fun retryablePendingCount(maxRetries: Int): Int

    // ── Google Sheets Sync ──

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSheetEntry(entry: PendingSheetEntry): Long

    @Query("SELECT * FROM pending_sheet_entries WHERE synced_at IS NULL ORDER BY created_at ASC")
    suspend fun getUnsyncedSheetEntries(): List<PendingSheetEntry>

    @Query("DELETE FROM pending_sheet_entries WHERE localId = :localId")
    suspend fun deleteSheetEntryById(localId: Long)

    @Query("UPDATE pending_sheet_entries SET retry_count = retry_count + 1, last_error = :error WHERE localId = :localId")
    suspend fun recordSheetEntryFailure(localId: Long, error: String?)

    @Transaction
    suspend fun clearAllPending() {
        deleteAllPendingTransactions()
        deleteAllPendingCashOuts()
        deleteAllPendingBorrows()
        deleteAllPendingOperationalExpenses()
        deleteAllPendingSheetEntries()
    }

    @Query("DELETE FROM pending_transactions")
    suspend fun deleteAllPendingTransactions()

    @Query("DELETE FROM pending_cash_outs")
    suspend fun deleteAllPendingCashOuts()

    @Query("DELETE FROM pending_borrows")
    suspend fun deleteAllPendingBorrows()

    @Query("DELETE FROM pending_operational_expenses")
    suspend fun deleteAllPendingOperationalExpenses()

    @Query("DELETE FROM pending_sheet_entries")
    suspend fun deleteAllPendingSheetEntries()

    // ── Offline read cache (see CachedCollectionEntity) ──

    @Query("SELECT * FROM cached_collections WHERE cache_key = :key")
    suspend fun getCachedCollection(key: String): CachedCollectionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putCachedCollection(entry: CachedCollectionEntity)

    @Query("DELETE FROM cached_collections")
    suspend fun clearCachedCollections()
}
