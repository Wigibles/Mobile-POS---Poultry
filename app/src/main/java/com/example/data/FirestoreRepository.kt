package com.example.data

import android.content.Context
import android.util.Log
import com.example.data.local.AppDatabase
import com.example.data.local.PendingBorrowEntity
import com.example.data.local.PendingCashOutEntity
import com.example.data.local.PendingOperationalExpenseEntity
import com.example.data.local.PendingTransactionEntity
import com.example.data.local.PendingTransactionItemEntity
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.WriteBatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.IOException
import java.util.Calendar
import java.util.Date
import java.util.Locale

private const val TAG = "FirestorePOSRepo"

/** Thrown when an action needs a record's real cloud copy but it's still in the offline queue. */
class PendingSyncException : IllegalStateException(
    "This entry is still waiting to sync. Try again once it's uploaded."
)

/**
 * Cloud-synced repository backed by Firestore.
 * All read operations return Flows that emit updates in real-time across devices.
 *
 * **Offline support:** new sales, cash-outs, borrows and store expenses need a server-assigned
 * id. If the server can't be reached — no network at all, *or* a network with no working
 * internet — the record is saved to a local Room queue instead and pushed automatically later.
 * Queued records are merged into the lists below with negative ids so they show up right away.
 *
 * Reliability guarantees:
 *  - IDs are allocated atomically via a Firestore transaction (no duplicate/overwritten records).
 *  - Multi-document writes (checkout, product edits) are committed as atomic batches.
 *  - Stock changes use FieldValue.increment, so concurrent sales on two devices can't overwrite
 *    each other. Void/delete run as Firestore transactions so they can't restore stock twice.
 *  - Read and write failures are surfaced through [errors] instead of being silently swallowed.
 */
class FirestorePOSRepository(
    private val context: Context,
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) {
    // ── Error surface — collected by the ViewModel and shown to the user ──
    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    private fun reportListenerError(what: String, error: Throwable) {
        Log.e(TAG, "$what listener failed", error)
        _errors.tryEmit("Couldn't sync $what: ${error.message ?: "unknown error"}")
    }

    // ── Offline-support infrastructure ──
    private val localDb = AppDatabase.getInstance(context)
    private val pendingDao = localDb.pendingTransactionDao()
    val networkMonitor = NetworkMonitor.getInstance(context)
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Google Sheets sync manager — queue & flush transaction rows to Sheets. */
    val sheetSyncManager = SheetSyncManager(pendingDao, networkMonitor)

    /** How many unsynced records are waiting to be pushed. */
    private val _pendingSyncCount = MutableStateFlow(0)
    val pendingSyncCount: StateFlow<Int> = _pendingSyncCount.asStateFlow()

    /** Whether a sync of pending offline records is currently in progress. */
    private val _isOfflineSyncing = MutableStateFlow(false)
    val isOfflineSyncing: StateFlow<Boolean> = _isOfflineSyncing.asStateFlow()

    init {
        // Firestore's offline persistence caches catalog reads and queues simple writes.
        val settings = FirebaseFirestoreSettings.Builder()
            .setPersistenceEnabled(true)
            .build()
        db.firestoreSettings = settings

        // Keep the pending-count flow up to date for the UI (excludes sheet entries).
        syncScope.launch {
            pendingDao.userPendingCount().collect { _pendingSyncCount.value = it }
        }

        // Auto-sync whenever the device comes back online.
        syncScope.launch {
            networkMonitor.onReconnected.collect { connected ->
                if (connected) syncEverything()
            }
        }

        // Sync at startup, then retry periodically. The retry matters when a record was queued
        // because the network was up but had no working internet: Android sends no "reconnected"
        // event when that internet comes back, so without this the queue would wait for a restart.
        syncScope.launch {
            syncEverything()
            while (true) {
                delay(RETRY_INTERVAL_MS)
                if (networkMonitor.isOnline.value) syncEverything()
            }
        }
    }

    private suspend fun syncEverything() {
        try {
            syncPendingTransactions()
            sheetSyncManager.syncPendingSheetEntries()
        } catch (e: Exception) {
            Log.w(TAG, "Background sync failed; will retry", e)
        }
    }

    // ── Products ──
    val products: Flow<List<Product>> = callbackFlow {
        val listener = db.collection(PRODUCTS)
            .orderBy("name", Query.Direction.ASCENDING)
            .addSnapshotListener { snapshot, error ->
                if (error != null) { reportListenerError("products", error); return@addSnapshotListener }
                trySend(snapshot?.documents?.mapNotNull { it.toProduct() } ?: emptyList())
            }
        awaitClose { listener.remove() }
    }

    // ── Variations ──
    val variations: Flow<List<ProductVariation>> = callbackFlow {
        val listener = db.collection(VARIATIONS)
            .addSnapshotListener { snapshot, error ->
                if (error != null) { reportListenerError("variations", error); return@addSnapshotListener }
                trySend(snapshot?.documents?.mapNotNull { it.toVariation() } ?: emptyList())
            }
        awaitClose { listener.remove() }
    }

    // ── Categories ──
    val categories: Flow<List<Category>> = callbackFlow {
        val listener = db.collection(CATEGORIES)
            .orderBy("name", Query.Direction.ASCENDING)
            .addSnapshotListener { snapshot, error ->
                if (error != null) { reportListenerError("categories", error); return@addSnapshotListener }
                trySend(snapshot?.documents?.mapNotNull { it.toCategory() } ?: emptyList())
            }
        awaitClose { listener.remove() }
    }

    // ── Transactions ──
    // Bounded to the most recent RECENT_TRANSACTIONS_LIMIT records — a safety cap rather than
    // true pagination. Queued offline sales are merged in with negative ids.
    private val cloudTransactions: Flow<List<TransactionRecord>> = callbackFlow {
        val listener = db.collection(TRANSACTIONS)
            .orderBy("timestamp", Query.Direction.DESCENDING)
            .limit(RECENT_TRANSACTIONS_LIMIT)
            .addSnapshotListener { snapshot, error ->
                if (error != null) { reportListenerError("transactions", error); return@addSnapshotListener }
                trySend(snapshot?.documents?.mapNotNull { it.toTransaction() } ?: emptyList())
            }
        awaitClose { listener.remove() }
    }

    val transactions: Flow<List<TransactionRecord>> =
        combine(cloudTransactions, pendingDao.observePendingTransactions()) { cloud, pending ->
            (pending.map { it.toRecord() } + cloud).sortedByDescending { it.timestamp }
        }

    // ── Transaction Items ──
    // Bounded the same way as [transactions]. Ordered by id (assigned sequentially at sale
    // time, like timestamp) so this window stays aligned with the transactions window above.
    private val cloudTransactionItems: Flow<List<TransactionItem>> = callbackFlow {
        val listener = db.collection(TRANSACTION_ITEMS)
            .orderBy("id", Query.Direction.DESCENDING)
            .limit(RECENT_TRANSACTION_ITEMS_LIMIT)
            .addSnapshotListener { snapshot, error ->
                if (error != null) { reportListenerError("transaction items", error); return@addSnapshotListener }
                trySend(snapshot?.documents?.mapNotNull { it.toTransactionItem() } ?: emptyList())
            }
        awaitClose { listener.remove() }
    }

    val allTransactionItems: Flow<List<TransactionItem>> =
        combine(cloudTransactionItems, pendingDao.observePendingTransactionItems()) { cloud, pending ->
            pending.map { it.toItem() } + cloud
        }

    // ── Auth Settings (Admin/Cashier PINs) ──
    // Single doc at settings/auth. A missing doc emits defaults without writing —
    // avoids two devices racing to "create" it on first read; it's only written when
    // Admin explicitly changes a PIN.
    val authSettings: Flow<AuthSettings> = callbackFlow {
        val listener = db.collection(SETTINGS).document(AUTH_DOC)
            .addSnapshotListener { snapshot, error ->
                if (error != null) { reportListenerError("auth settings", error); return@addSnapshotListener }
                trySend(snapshot?.toAuthSettings() ?: AuthSettings())
            }
        awaitClose { listener.remove() }
    }

    // Written as one atomic doc (not two merged partial writes) since the security rule
    // requires both adminPin and cashierPin to be present on every write to this doc.
    suspend fun updatePins(adminPin: String, cashierPin: String) = withContext(Dispatchers.IO) {
        db.collection(SETTINGS).document(AUTH_DOC)
            .set(mapOf("adminPin" to adminPin, "cashierPin" to cashierPin)).await()
    }

    // ── Cash-Out Log ──
    private val cloudCashOuts: Flow<List<CashOutEntry>> = callbackFlow {
        val listener = db.collection(CASH_OUTS)
            .orderBy("timestamp", Query.Direction.DESCENDING)
            .limit(RECENT_CASH_OUTS_LIMIT)
            .addSnapshotListener { snapshot, error ->
                if (error != null) { reportListenerError("cash-out log", error); return@addSnapshotListener }
                trySend(snapshot?.documents?.mapNotNull { it.toCashOutEntry() } ?: emptyList())
            }
        awaitClose { listener.remove() }
    }

    val cashOutEntries: Flow<List<CashOutEntry>> =
        combine(cloudCashOuts, pendingDao.observePendingCashOuts()) { cloud, pending ->
            (pending.map {
                CashOutEntry(id = -it.localId.toInt(), cashierName = it.cashierName,
                    amount = it.amount, note = it.note, timestamp = it.createdAt)
            } + cloud).sortedByDescending { it.timestamp }
        }

    suspend fun addCashOutEntry(entry: CashOutEntry): Int = withContext(Dispatchers.IO) {
        val id = reserveIdsOrNull(CASH_OUTS, 1)?.first()
        if (id == null) {
            val localId = pendingDao.insertCashOut(
                PendingCashOutEntity(
                    cashierName = entry.cashierName,
                    amount = entry.amount.roundToCentavos(),
                    note = entry.note,
                    createdAt = entry.timestamp
                )
            )
            Log.i(TAG, "Queued cash-out locally (localId=$localId) — will sync when online")
            return@withContext (-localId).toInt()
        }
        db.collection(CASH_OUTS).document("$id").set(entry.copy(id = id).toMap()).await()
        id
    }

    suspend fun updateCashOutEntry(entry: CashOutEntry) = withContext(Dispatchers.IO) {
        requireSynced(entry.id)
        db.collection(CASH_OUTS).document("${entry.id}").set(entry.toMap()).await()
    }

    suspend fun deleteCashOutEntry(entry: CashOutEntry) = withContext(Dispatchers.IO) {
        if (entry.id < 0) { pendingDao.deleteCashOutById(-entry.id.toLong()); return@withContext }
        db.collection(CASH_OUTS).document("${entry.id}").delete().await()
    }

    // ── Family Borrowing Log ──
    val borrowEntries: Flow<List<BorrowEntry>> = callbackFlow {
        val listener = db.collection(BORROWS)
            .orderBy("timestamp", Query.Direction.DESCENDING)
            .limit(RECENT_BORROWS_LIMIT)
            .addSnapshotListener { snapshot, error ->
                if (error != null) { reportListenerError("borrowing log", error); return@addSnapshotListener }
                trySend(snapshot?.documents?.mapNotNull { it.toBorrowEntry() } ?: emptyList())
            }
        awaitClose { listener.remove() }
    }

    suspend fun addBorrowEntry(entry: BorrowEntry): Int = withContext(Dispatchers.IO) {
        val id = reserveIdsOrNull(BORROWS, 1)?.first()
        if (id == null) {
            val localId = pendingDao.insertBorrow(
                PendingBorrowEntity(
                    borrowerName = entry.borrowerName,
                    amount = entry.amount.roundToCentavos(),
                    note = entry.note,
                    createdAt = entry.timestamp
                )
            )
            Log.i(TAG, "Queued borrow entry locally (localId=$localId) — will sync when online")
            return@withContext (-localId).toInt()
        }
        db.collection(BORROWS).document("$id").set(entry.copy(id = id).toMap()).await()
        id
    }

    suspend fun updateBorrowEntry(entry: BorrowEntry) = withContext(Dispatchers.IO) {
        requireSynced(entry.id)
        db.collection(BORROWS).document("${entry.id}").set(entry.toMap()).await()
    }

    suspend fun markBorrowReturned(id: Int) = withContext(Dispatchers.IO) {
        requireSynced(id)
        db.collection(BORROWS).document("$id")
            .update(mapOf("returnedTimestamp" to System.currentTimeMillis())).await()
    }

    suspend fun deleteBorrowEntry(entry: BorrowEntry) = withContext(Dispatchers.IO) {
        if (entry.id < 0) { pendingDao.deleteBorrowById(-entry.id.toLong()); return@withContext }
        db.collection(BORROWS).document("${entry.id}").delete().await()
    }

    // ── Store Operational Expenses Log ──
    private val cloudOperationalExpenses: Flow<List<OperationalExpense>> = callbackFlow {
        val listener = db.collection(OPERATIONAL_EXPENSES)
            .orderBy("timestamp", Query.Direction.DESCENDING)
            .limit(RECENT_OPERATIONAL_EXPENSES_LIMIT)
            .addSnapshotListener { snapshot, error ->
                if (error != null) { reportListenerError("operational expenses", error); return@addSnapshotListener }
                trySend(snapshot?.documents?.mapNotNull { it.toOperationalExpense() } ?: emptyList())
            }
        awaitClose { listener.remove() }
    }

    val operationalExpenses: Flow<List<OperationalExpense>> =
        combine(cloudOperationalExpenses, pendingDao.observePendingOperationalExpenses()) { cloud, pending ->
            (pending.map {
                OperationalExpense(id = -it.localId.toInt(), title = it.title,
                    amount = it.amount, note = it.note, timestamp = it.createdAt)
            } + cloud).sortedByDescending { it.timestamp }
        }

    suspend fun addOperationalExpense(entry: OperationalExpense): Int = withContext(Dispatchers.IO) {
        val id = reserveIdsOrNull(OPERATIONAL_EXPENSES, 1)?.first()
        if (id == null) {
            val localId = pendingDao.insertOperationalExpense(
                PendingOperationalExpenseEntity(
                    title = entry.title,
                    amount = entry.amount.roundToCentavos(),
                    note = entry.note,
                    createdAt = entry.timestamp
                )
            )
            Log.i(TAG, "Queued operational expense locally (localId=$localId) — will sync when online")
            return@withContext (-localId).toInt()
        }
        db.collection(OPERATIONAL_EXPENSES).document("$id").set(entry.copy(id = id).toMap()).await()
        id
    }

    suspend fun updateOperationalExpense(entry: OperationalExpense) = withContext(Dispatchers.IO) {
        requireSynced(entry.id)
        db.collection(OPERATIONAL_EXPENSES).document("${entry.id}").set(entry.toMap()).await()
    }

    suspend fun deleteOperationalExpense(entry: OperationalExpense) = withContext(Dispatchers.IO) {
        if (entry.id < 0) { pendingDao.deleteOperationalExpenseById(-entry.id.toLong()); return@withContext }
        db.collection(OPERATIONAL_EXPENSES).document("${entry.id}").delete().await()
    }

    fun getVariationsForProduct(productId: Int): Flow<List<ProductVariation>> = callbackFlow {
        val listener = db.collection(VARIATIONS)
            .whereEqualTo("productId", productId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) { reportListenerError("variations", error); return@addSnapshotListener }
                trySend(snapshot?.documents?.mapNotNull { it.toVariation() } ?: emptyList())
            }
        awaitClose { listener.remove() }
    }

    fun getTransactionItems(transactionId: Int): Flow<List<TransactionItem>> {
        if (transactionId < 0) {
            return pendingDao.observePendingTransactionItems().map { items ->
                items.filter { -it.pendingTransactionLocalId.toInt() == transactionId }.map { it.toItem() }
            }
        }
        return callbackFlow {
            val listener = db.collection(TRANSACTION_ITEMS)
                .whereEqualTo("transactionId", transactionId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) { reportListenerError("transaction items", error); return@addSnapshotListener }
                    trySend(snapshot?.documents?.mapNotNull { it.toTransactionItem() } ?: emptyList())
                }
            awaitClose { listener.remove() }
        }
    }

    // ── Insert Product ── (product + variations committed atomically)
    suspend fun insertProduct(product: Product, variationsList: List<ProductVariation>): Int =
        withContext(Dispatchers.IO) {
            ensureCategoryExists(product.category)
            val productId = nextId(PRODUCTS)
            val variationIds = reserveIds(VARIATIONS, variationsList.size)

            val batch = db.batch()
            batch.set(db.collection(PRODUCTS).document("$productId"), product.copy(id = productId).toMap())
            variationsList.forEachIndexed { i, v ->
                val vId = variationIds[i]
                batch.set(
                    db.collection(VARIATIONS).document("$vId"),
                    v.copy(id = vId, productId = productId).toMap()
                )
            }
            batch.commit().await()
            productId
        }

    // ── Update Product ── (product + full variation replacement committed atomically)
    suspend fun updateProduct(product: Product, variationsList: List<ProductVariation>) =
        withContext(Dispatchers.IO) {
            ensureCategoryExists(product.category)
            val oldVars = db.collection(VARIATIONS)
                .whereEqualTo("productId", product.id).get().await()
            val variationIds = reserveIds(VARIATIONS, variationsList.size)

            val batch = db.batch()
            batch.set(db.collection(PRODUCTS).document("${product.id}"), product.toMap())
            oldVars.documents.forEach { batch.delete(it.reference) }
            variationsList.forEachIndexed { i, v ->
                val vId = variationIds[i]
                batch.set(
                    db.collection(VARIATIONS).document("$vId"),
                    v.copy(id = vId, productId = product.id).toMap()
                )
            }
            batch.commit().await()
        }

    // ── Delete Product ── (product + its variations committed atomically)
    suspend fun deleteProduct(product: Product) = withContext(Dispatchers.IO) {
        val vars = db.collection(VARIATIONS).whereEqualTo("productId", product.id).get().await()
        val batch = db.batch()
        batch.delete(db.collection(PRODUCTS).document("${product.id}"))
        vars.documents.forEach { batch.delete(it.reference) }
        batch.commit().await()
    }

    // ── Categories ──
    suspend fun insertCategory(category: Category): Boolean = withContext(Dispatchers.IO) {
        val existing = categories.first()
        if (existing.any { it.name.equals(category.name, ignoreCase = true) }) {
            return@withContext false
        }
        val nextId = nextId(CATEGORIES)
        db.collection(CATEGORIES).document("$nextId")
            .set(mapOf("id" to nextId, "name" to category.name)).await()
        true
    }

    suspend fun deleteCategory(category: Category): Boolean = withContext(Dispatchers.IO) {
        val prods = db.collection(PRODUCTS)
            .whereEqualTo("category", category.name).get().await()
        if (!prods.isEmpty) return@withContext false
        db.collection(CATEGORIES).document("${category.id}").delete().await()
        true
    }

    private suspend fun ensureCategoryExists(categoryName: String) {
        if (categoryName.isBlank()) return
        val existing = categories.first()
        if (existing.none { it.name.equals(categoryName, ignoreCase = true) }) {
            val nextId = nextId(CATEGORIES)
            db.collection(CATEGORIES).document("$nextId")
                .set(mapOf("id" to nextId, "name" to categoryName)).await()
        }
    }

    // ── Process Transaction ──
    // Records the sale. If the server answers, it's one atomic Firestore batch with
    // server-assigned IDs. If it doesn't (offline, or connected without working internet),
    // the sale goes to the local Room queue and is pushed later — it is never lost.
    suspend fun processTransaction(
        transaction: TransactionRecord,
        items: List<TransactionItem>
    ): Int = withContext(Dispatchers.IO) {
        val rounded = transaction.copy(
            subtotal = transaction.subtotal.roundToCentavos(),
            tax = transaction.tax.roundToCentavos(),
            discount = transaction.discount.roundToCentavos(),
            totalAmount = transaction.totalAmount.roundToCentavos()
        )
        val roundedItems = items.map { it.copy(price = it.price.roundToCentavos()) }

        val txId = reserveIdsOrNull(TRANSACTIONS, 1)?.first()
        val itemIds = txId?.let { reserveIdsOrNull(TRANSACTION_ITEMS, roundedItems.size) }
        if (txId == null || itemIds == null) {
            return@withContext queueTransactionOffline(rounded, roundedItems)
        }

        commitTransaction(rounded.copy(id = txId), roundedItems, itemIds)
        txId
    }

    private suspend fun queueTransactionOffline(
        tx: TransactionRecord,
        items: List<TransactionItem>
    ): Int {
        val txEntity = PendingTransactionEntity(
            customerName = tx.customerName,
            status = tx.status,
            subtotal = tx.subtotal,
            tax = tx.tax,
            discount = tx.discount,
            totalAmount = tx.totalAmount,
            createdAt = tx.timestamp
        )
        val itemEntities = items.map { item ->
            PendingTransactionItemEntity(
                pendingTransactionLocalId = 0, // filled by enqueueTransaction
                productId = item.productId,
                productName = item.productName,
                variationName = item.variationName,
                price = item.price,
                quantity = item.quantity,
                multiplier = item.multiplier
            )
        }
        val localId = pendingDao.enqueueTransaction(txEntity, itemEntities)
        Log.i(TAG, "Queued transaction locally (localId=$localId) — will sync when online")
        // No sheet row yet: it's queued once the sale has its real Firestore id (see
        // syncPendingTransactions), so the sheet never holds device-local ids that collide
        // across devices or that later status updates can't find.
        return (-localId).toInt()
    }

    /** Writes a sale + its items + stock deduction in one batch, then queues its sheet row. */
    private suspend fun commitTransaction(
        tx: TransactionRecord,
        items: List<TransactionItem>,
        itemIds: List<Int>
    ) {
        val savedItems = items.mapIndexed { i, item -> item.copy(id = itemIds[i], transactionId = tx.id) }
        val batch = db.batch()
        batch.set(db.collection(TRANSACTIONS).document("${tx.id}"), tx.toMap())
        savedItems.forEach { item ->
            batch.set(db.collection(TRANSACTION_ITEMS).document("${item.id}"), item.toMap())
        }
        applySupplyChange(batch, baseQuantities(savedItems), sign = -1.0)
        batch.commit().await()
        queueSheetRow(tx, savedItems)
    }

    /** Sends a sale to Google Sheets in the background, numbered by its place in its own day. */
    private fun queueSheetRow(tx: TransactionRecord, items: List<TransactionItem>) {
        if (sheetSyncManager.sheetWebAppUrl.isBlank()) return
        syncScope.launch {
            val payload = buildSheetPayload(tx, items, dailyOrderNumber(tx.timestamp))
            payload.put("transactionId", tx.id.toString())
            sheetSyncManager.enqueueSheetEntry(tx.id, payload)
        }
    }

    // ── Sync Pending Records ──
    // Pushes queued local records to Firestore in FIFO order. Each sale gets a fresh
    // server-assigned ID and its stock is deducted atomically. On success the local copy is
    // deleted; on failure it stays queued for the next retry.
    suspend fun syncPendingTransactions(): Int = withContext(Dispatchers.IO) {
        if (_isOfflineSyncing.value) return@withContext 0 // guard: only one sync at a time
        _isOfflineSyncing.value = true
        var synced = 0
        try {
            for (pending in pendingDao.getUnsyncedTransactions()) {
                try {
                    val pendingItems = pendingDao.getItemsForTransaction(pending.localId)
                    if (pendingItems.isEmpty()) {
                        pendingDao.deleteById(pending.localId) // orphaned — clean up
                        continue
                    }
                    val txId = nextId(TRANSACTIONS)
                    val itemIds = reserveIds(TRANSACTION_ITEMS, pendingItems.size)
                    commitTransaction(
                        pending.toRecord().copy(id = txId),
                        pendingItems.map { it.toItem() },
                        itemIds
                    )
                    pendingDao.deleteById(pending.localId)
                    synced++
                    Log.i(TAG, "Synced transaction localId=${pending.localId} → Firestore id=$txId")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to sync transaction localId=${pending.localId}; will retry later", e)
                    break // remaining records stay queued for the next attempt
                }
            }

            for (co in pendingDao.getUnsyncedCashOuts()) {
                try {
                    val id = nextId(CASH_OUTS)
                    db.collection(CASH_OUTS).document("$id").set(
                        CashOutEntry(id, co.cashierName, co.amount, co.note, co.createdAt).toMap()
                    ).await()
                    pendingDao.deleteCashOutById(co.localId)
                    synced++
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to sync cash-out localId=${co.localId}; will retry later", e)
                    break
                }
            }

            for (br in pendingDao.getUnsyncedBorrows()) {
                try {
                    val id = nextId(BORROWS)
                    db.collection(BORROWS).document("$id").set(
                        BorrowEntry(id, br.borrowerName, br.amount, br.note, br.createdAt, null).toMap()
                    ).await()
                    pendingDao.deleteBorrowById(br.localId)
                    synced++
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to sync borrow localId=${br.localId}; will retry later", e)
                    break
                }
            }

            for (oe in pendingDao.getUnsyncedOperationalExpenses()) {
                try {
                    val id = nextId(OPERATIONAL_EXPENSES)
                    db.collection(OPERATIONAL_EXPENSES).document("$id").set(
                        OperationalExpense(id, oe.title, oe.amount, oe.note, oe.createdAt).toMap()
                    ).await()
                    pendingDao.deleteOperationalExpenseById(oe.localId)
                    synced++
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to sync operational expense localId=${oe.localId}; will retry later", e)
                    break
                }
            }
        } finally {
            _isOfflineSyncing.value = false
        }
        synced
    }

    // ── Mark Transaction as Paid ──
    suspend fun markTransactionAsPaid(transactionId: Int) = withContext(Dispatchers.IO) {
        requireSynced(transactionId)
        db.collection(TRANSACTIONS).document("$transactionId")
            .update(mapOf("status" to "PAID", "settledTimestamp" to System.currentTimeMillis())).await()

        // Also update Google Sheets: find the row by transaction ID and set Status → PAID
        sheetSyncManager.enqueueStatusUpdate(transactionId, "PAID")
    }

    // ── Resync All Transactions to Google Sheets ──
    // Fetches every transaction from Firestore and sends them to the sheet.
    // The Apps Script handles duplicates (skip) and inserts at the correct
    // chronological position. Use this to recover deleted sheet rows.
    suspend fun resyncAllToSheets(): Int = withContext(Dispatchers.IO) {
        if (sheetSyncManager.sheetWebAppUrl.isBlank()) {
            Log.w(TAG, "Sheet sync disabled — cannot resync")
            return@withContext 0
        }
        try {
            val allTxs = db.collection(TRANSACTIONS)
                .orderBy("timestamp", Query.Direction.ASCENDING)
                .get()
                .await()
                .documents
                .mapNotNull { it.toTransaction() }

            Log.i(TAG, "Resyncing ${allTxs.size} transactions to Google Sheets")

            // Order number = position within the sale's OWN shop day (allTxs is already sorted).
            val orderNumbers = HashMap<Int, Int>()
            allTxs.groupBy { shopDayStart(it.timestamp) }.values.forEach { dayTxs ->
                dayTxs.forEachIndexed { i, tx -> orderNumbers[tx.id] = i + 1 }
            }

            var sent = 0
            for (tx in allTxs) {
                val items = db.collection(TRANSACTION_ITEMS)
                    .whereEqualTo("transactionId", tx.id)
                    .get()
                    .await()
                    .documents
                    .mapNotNull { it.toTransactionItem() }

                val payload = buildSheetPayload(tx, items, orderNumbers[tx.id] ?: 0)
                payload.put("transactionId", tx.id.toString())
                sheetSyncManager.enqueueSheetEntry(tx.id, payload)
                sent++
            }

            sheetSyncManager.syncPendingSheetEntries()
            Log.i(TAG, "Resync complete: $sent transactions sent to Sheets")
            sent
        } catch (e: Exception) {
            Log.e(TAG, "Resync to Sheets failed", e)
            throw e
        }
    }

    // ── Void Transaction ── (flip status to VOIDED & restore supply)
    // Runs as a Firestore transaction that re-reads the status on the server, so two devices
    // voiding the same sale at once can't restore its stock twice.
    suspend fun voidTransaction(transaction: TransactionRecord) = withContext(Dispatchers.IO) {
        requireSynced(transaction.id)
        val items = db.collection(TRANSACTION_ITEMS)
            .whereEqualTo("transactionId", transaction.id).get().await()
            .documents.mapNotNull { it.toTransactionItem() }
        val restore = baseQuantities(items)
        val txRef = db.collection(TRANSACTIONS).document("${transaction.id}")
        val productRefs = restore.keys.associateWith { db.collection(PRODUCTS).document("$it") }

        val voided = withServerTimeout {
            db.runTransaction { txn ->
                val snap = txn.get(txRef)
                if (!snap.exists() || snap.getString("status") == "VOIDED") return@runTransaction false
                val tracked = trackedProducts(txn, productRefs) // all reads before any write
                txn.update(txRef, "status", "VOIDED")
                tracked.forEach { (pId, ref) ->
                    txn.update(ref, "supplyCount", FieldValue.increment(restore.getValue(pId)))
                }
                true
            }.await()
        }
        if (voided) sheetSyncManager.enqueueStatusUpdate(transaction.id, "VOIDED")
    }

    // ── Delete Transaction ── (delete items + tx + restore supply if it was active)
    // Same transaction-based guard as void, so a concurrent void + delete can't double-restore.
    suspend fun deleteTransactionWithStockRestore(transaction: TransactionRecord) =
        withContext(Dispatchers.IO) {
            if (transaction.id < 0) {
                // Still in the offline queue — just drop it locally (items cascade).
                pendingDao.deleteById(-transaction.id.toLong())
                return@withContext
            }
            val itemDocs = db.collection(TRANSACTION_ITEMS)
                .whereEqualTo("transactionId", transaction.id).get().await().documents
            val restore = baseQuantities(itemDocs.mapNotNull { it.toTransactionItem() })
            val txRef = db.collection(TRANSACTIONS).document("${transaction.id}")
            val productRefs = restore.keys.associateWith { db.collection(PRODUCTS).document("$it") }

            withServerTimeout {
                db.runTransaction { txn ->
                    val snap = txn.get(txRef)
                    val wasActive = snap.exists() && snap.getString("status") != "VOIDED"
                    val tracked = if (wasActive) trackedProducts(txn, productRefs) else emptyMap()
                    itemDocs.forEach { txn.delete(it.reference) }
                    if (snap.exists()) txn.delete(txRef)
                    tracked.forEach { (pId, ref) ->
                        txn.update(ref, "supplyCount", FieldValue.increment(restore.getValue(pId)))
                    }
                    true
                }.await()
            }
        }

    /** Total base-unit quantity (quantity × multiplier) per real product id. */
    private fun baseQuantities(items: List<TransactionItem>): Map<Int, Double> =
        items.filter { it.productId > 0 }
            .groupBy({ it.productId }, { it.quantity * it.multiplier })
            .mapValues { (_, units) -> units.sum() }

    /** Products (inside a Firestore transaction) that exist and have stock tracking on. */
    private fun trackedProducts(
        txn: com.google.firebase.firestore.Transaction,
        refs: Map<Int, DocumentReference>
    ): Map<Int, DocumentReference> = refs.filter { (_, ref) ->
        val snap = txn.get(ref)
        snap.exists() && snap.get("supplyCount") != null
    }

    /**
     * Adds `sign × quantity` to each tracked product's supplyCount using FieldValue.increment,
     * so two devices selling the same product at once both land. Products without stock
     * tracking (supplyCount null) or that no longer exist are skipped. Stock may now go below
     * zero when more is sold than recorded — that's shown rather than silently clamped.
     */
    private suspend fun applySupplyChange(
        batch: WriteBatch,
        quantities: Map<Int, Double>,
        sign: Double
    ) {
        for ((pId, qty) in quantities) {
            val productRef = db.collection(PRODUCTS).document("$pId")
            val tracked = try {
                val snap = productRef.get().await()
                snap.exists() && snap.get("supplyCount") != null
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't check stock tracking for product $pId", e)
                false
            }
            if (tracked) batch.update(productRef, "supplyCount", FieldValue.increment(sign * qty))
        }
    }

    // ── Customer Suggestions ──
    suspend fun getUnpaidCustomerNames(): List<String> = withContext(Dispatchers.IO) {
        db.collection(TRANSACTIONS)
            .whereEqualTo("status", "UNPAID")
            .get().await()
            .documents
            .mapNotNull { it.getString("customerName") }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
    }

    // ── Clear All Data (Settings) ── (batched in chunks; Firestore caps a batch at 500 writes)
    // Every collection with an id counter must be listed here: counters are deleted too, so a
    // collection left behind would get ids restarting at 1 and overwrite its old documents.
    suspend fun clearAllData(): Int = withContext(Dispatchers.IO) {
        // First clear local pending queue so they don't sync back up
        pendingDao.clearAllPending()

        var deleted = 0
        for (col in DATA_COLLECTIONS + COUNTERS) {
            val docs = db.collection(col).get().await().documents
            docs.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { batch.delete(it.reference) }
                batch.commit().await()
                deleted += chunk.size
            }
        }
        deleted
    }

    // ── Count All Records (Settings sync) ──
    suspend fun countAllRecords(): Int = withContext(Dispatchers.IO) {
        DATA_COLLECTIONS.sumOf { db.collection(it).get().await().size() }
    }

    // ── ID Generator ──
    // Atomic allocation via a Firestore transaction so two devices can never mint the same id.
    private suspend fun nextId(collection: String): Int = reserveIds(collection, 1).first()

    /**
     * Daily order number (#N) for Google Sheets: how many sales exist on [timestamp]'s shop
     * day up to and including it. Computed after the sale is saved and keyed on timestamp,
     * so two devices selling at the same moment still get distinct, ordered numbers.
     */
    private suspend fun dailyOrderNumber(timestamp: Long): Int = try {
        db.collection(TRANSACTIONS)
            .whereGreaterThanOrEqualTo("timestamp", shopDayStart(timestamp))
            .whereLessThanOrEqualTo("timestamp", timestamp)
            .get(Source.SERVER)
            .await()
            .size()
    } catch (e: Exception) {
        Log.w(TAG, "Failed to compute daily order number: ${e.message}")
        0
    }

    // Reserves a contiguous block of [count] ids in a single atomic transaction and returns them.
    // Throws if the server can't be reached within SERVER_TIMEOUT_MS.
    private suspend fun reserveIds(collection: String, count: Int): List<Int> =
        withContext(Dispatchers.IO) {
            if (count <= 0) return@withContext emptyList()
            val counterRef = db.collection(COUNTERS).document(collection)
            val end = withServerTimeout {
                db.runTransaction { txn ->
                    val current = txn.get(counterRef).getLong("value") ?: 0L
                    val newValue = current + count
                    txn.set(counterRef, mapOf("value" to newValue))
                    newValue
                }.await()
            }
            val start = (end - count + 1).toInt()
            (start..end.toInt()).toList()
        }

    /** Like [reserveIds] but returns null when offline or the server doesn't answer. */
    private suspend fun reserveIdsOrNull(collection: String, count: Int): List<Int>? {
        if (!networkMonitor.isOnline.value) return null
        return try {
            reserveIds(collection, count)
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't reserve ids for $collection — saving offline instead", e)
            null
        }
    }

    private suspend fun <T> withServerTimeout(block: suspend () -> T): T = try {
        withTimeout(SERVER_TIMEOUT_MS) { block() }
    } catch (e: TimeoutCancellationException) {
        throw IOException("Couldn't reach the server. Check the internet connection and try again.")
    }

    private fun requireSynced(id: Int) {
        if (id < 0) throw PendingSyncException()
    }

    // ── Collection Names ──
    companion object {
        private const val PRODUCTS = "products"
        private const val VARIATIONS = "product_variations"
        private const val CATEGORIES = "categories"
        private const val TRANSACTIONS = "transactions"
        private const val TRANSACTION_ITEMS = "transaction_items"
        private const val COUNTERS = "counters"
        private const val SETTINGS = "settings"
        private const val AUTH_DOC = "auth"
        private const val CASH_OUTS = "cash_outs"
        private const val BORROWS = "borrows"
        private const val OPERATIONAL_EXPENSES = "operational_expenses"

        /** Every collection holding business records (settings/PINs deliberately excluded). */
        private val DATA_COLLECTIONS = listOf(
            TRANSACTION_ITEMS, VARIATIONS, TRANSACTIONS, PRODUCTS, CATEGORIES,
            CASH_OUTS, BORROWS, OPERATIONAL_EXPENSES
        )

        private const val SERVER_TIMEOUT_MS = 8_000L
        private const val RETRY_INTERVAL_MS = 120_000L

        private const val RECENT_TRANSACTIONS_LIMIT: Long = 3000
        private const val RECENT_TRANSACTION_ITEMS_LIMIT: Long = 10000
        private const val RECENT_CASH_OUTS_LIMIT: Long = 3000
        private const val RECENT_BORROWS_LIMIT: Long = 3000
        private const val RECENT_OPERATIONAL_EXPENSES_LIMIT: Long = 3000

        /** Start (00:00 shop time) of the shop day containing [timestamp]. */
        fun shopDayStart(timestamp: Long): Long = shopCalendar().apply {
            timeInMillis = timestamp
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        /** "1.5" for fractional kilos, "2" for whole units — never truncates. */
        fun formatQuantity(qty: Double): String =
            if (qty == Math.floor(qty)) qty.toLong().toString()
            else String.format(Locale.US, "%.3f", qty).trimEnd('0').trimEnd('.')

        // ── Google Sheets payload builder ──────────────────────────────────

        /**
         * Builds a JSON payload for the Google Apps Script web app that writes
         * one row per transaction into the connected Google Sheet.
         */
        fun buildSheetPayload(
            transaction: TransactionRecord,
            items: List<TransactionItem>,
            dailyOrderNumber: Int = 0
        ): JSONObject {
            // Created per call: SimpleDateFormat isn't thread-safe and this runs on IO threads.
            val timeFormatter = shopDateFormat("hh:mm a")
            val dateFormatter = shopDateFormat("yyyy-MM-dd")
            val itemSummary = items.joinToString(", ") { item ->
                "${formatQuantity(item.quantity)}× ${item.productName} (${item.variationName})"
            }
            val totalQty = items.sumOf { it.quantity }

            return JSONObject().apply {
                put("date", dateFormatter.format(Date(transaction.timestamp)))
                put("time", timeFormatter.format(Date(transaction.timestamp)))
                put("orderNumber", if (dailyOrderNumber > 0) "#$dailyOrderNumber" else "—")
                put("customer", transaction.customerName ?: "")
                put("status", transaction.status)
                put("items", itemSummary)
                if (totalQty == Math.floor(totalQty)) put("quantity", totalQty.toLong())
                else put("quantity", totalQty)
                put("total", transaction.totalAmount.roundToCentavos())
            }
        }
    }
}

// ── Pending (Room) → Entity Mappers ── negative ids mark records still in the offline queue.

private fun PendingTransactionEntity.toRecord() = TransactionRecord(
    id = -localId.toInt(),
    customerName = customerName,
    timestamp = createdAt,
    status = status,
    subtotal = subtotal,
    tax = tax,
    discount = discount,
    totalAmount = totalAmount
)

private fun PendingTransactionItemEntity.toItem() = TransactionItem(
    id = -localId.toInt(),
    transactionId = -pendingTransactionLocalId.toInt(),
    productId = productId,
    productName = productName,
    variationName = variationName,
    price = price,
    quantity = quantity,
    multiplier = multiplier
)

// ── Firestore Document → Entity Mappers ──

private fun com.google.firebase.firestore.DocumentSnapshot.toProduct(): Product? {
    return try {
        Product(
            id = getLong("id")?.toInt() ?: return null,
            name = getString("name") ?: "",
            category = getString("category") ?: "",
            supplyCount = getDouble("supplyCount") ?: getLong("supplyCount")?.toDouble(),
            imageUri = getString("imageUri")
        )
    } catch (e: Exception) {
        Log.w(TAG, "Skipping malformed product ${id}", e); null
    }
}

private fun Product.toMap(): Map<String, Any?> = mapOf(
    "id" to id, "name" to name, "category" to category, "supplyCount" to supplyCount, "imageUri" to imageUri
)

private fun com.google.firebase.firestore.DocumentSnapshot.toVariation(): ProductVariation? {
    return try {
        ProductVariation(
            id = getLong("id")?.toInt() ?: return null,
            productId = getLong("productId")?.toInt() ?: 0,
            name = getString("name") ?: "",
            price = getDouble("price") ?: 0.0,
            multiplier = getDouble("multiplier") ?: 1.0
        )
    } catch (e: Exception) {
        Log.w(TAG, "Skipping malformed variation ${id}", e); null
    }
}

private fun ProductVariation.toMap(): Map<String, Any?> = mapOf(
    "id" to id, "productId" to productId, "name" to name,
    "price" to price, "multiplier" to multiplier
)

private fun com.google.firebase.firestore.DocumentSnapshot.toCategory(): Category? {
    return try {
        Category(
            id = getLong("id")?.toInt() ?: return null,
            name = getString("name") ?: ""
        )
    } catch (e: Exception) {
        Log.w(TAG, "Skipping malformed category ${id}", e); null
    }
}

private fun com.google.firebase.firestore.DocumentSnapshot.toTransaction(): TransactionRecord? {
    return try {
        TransactionRecord(
            id = getLong("id")?.toInt() ?: return null,
            customerName = getString("customerName"),
            timestamp = getLong("timestamp") ?: System.currentTimeMillis(),
            status = getString("status") ?: "PAID",
            subtotal = getDouble("subtotal") ?: 0.0,
            tax = getDouble("tax") ?: 0.0,
            discount = getDouble("discount") ?: 0.0,
            totalAmount = getDouble("totalAmount") ?: 0.0,
            settledTimestamp = getLong("settledTimestamp")
        )
    } catch (e: Exception) {
        Log.w(TAG, "Skipping malformed transaction ${id}", e); null
    }
}

private fun TransactionRecord.toMap(): Map<String, Any?> = mapOf(
    "id" to id, "customerName" to customerName, "timestamp" to timestamp,
    "status" to status, "subtotal" to subtotal, "tax" to tax,
    "discount" to discount, "totalAmount" to totalAmount,
    "settledTimestamp" to settledTimestamp
)

private fun com.google.firebase.firestore.DocumentSnapshot.toTransactionItem(): TransactionItem? {
    return try {
        TransactionItem(
            id = getLong("id")?.toInt() ?: return null,
            transactionId = getLong("transactionId")?.toInt() ?: 0,
            productId = getLong("productId")?.toInt() ?: 0,
            productName = getString("productName") ?: "",
            variationName = getString("variationName") ?: "",
            price = getDouble("price") ?: 0.0,
            quantity = getDouble("quantity") ?: 0.0,
            multiplier = getDouble("multiplier") ?: 1.0
        )
    } catch (e: Exception) {
        Log.w(TAG, "Skipping malformed transaction item ${id}", e); null
    }
}

private fun TransactionItem.toMap(): Map<String, Any?> = mapOf(
    "id" to id, "transactionId" to transactionId, "productId" to productId,
    "productName" to productName, "variationName" to variationName,
    "price" to price, "quantity" to quantity, "multiplier" to multiplier
)

private fun com.google.firebase.firestore.DocumentSnapshot.toCashOutEntry(): CashOutEntry? {
    return try {
        CashOutEntry(
            id = getLong("id")?.toInt() ?: return null,
            cashierName = getString("cashierName") ?: "",
            amount = getDouble("amount") ?: 0.0,
            note = getString("note"),
            timestamp = getLong("timestamp") ?: System.currentTimeMillis()
        )
    } catch (e: Exception) {
        Log.w(TAG, "Skipping malformed cash-out entry ${id}", e); null
    }
}

private fun CashOutEntry.toMap(): Map<String, Any?> = mapOf(
    "id" to id, "cashierName" to cashierName, "amount" to amount,
    "note" to note, "timestamp" to timestamp
)

private fun com.google.firebase.firestore.DocumentSnapshot.toBorrowEntry(): BorrowEntry? {
    return try {
        BorrowEntry(
            id = getLong("id")?.toInt() ?: return null,
            borrowerName = getString("borrowerName") ?: "",
            amount = getDouble("amount") ?: 0.0,
            note = getString("note"),
            timestamp = getLong("timestamp") ?: System.currentTimeMillis(),
            returnedTimestamp = getLong("returnedTimestamp")
        )
    } catch (e: Exception) {
        Log.w(TAG, "Skipping malformed borrow entry ${id}", e); null
    }
}

private fun BorrowEntry.toMap(): Map<String, Any?> = mapOf(
    "id" to id, "borrowerName" to borrowerName, "amount" to amount,
    "note" to note, "timestamp" to timestamp, "returnedTimestamp" to returnedTimestamp
)

private fun com.google.firebase.firestore.DocumentSnapshot.toOperationalExpense(): OperationalExpense? {
    return try {
        OperationalExpense(
            id = getLong("id")?.toInt() ?: return null,
            title = getString("title") ?: "",
            amount = getDouble("amount") ?: 0.0,
            note = getString("note"),
            timestamp = getLong("timestamp") ?: System.currentTimeMillis()
        )
    } catch (e: Exception) {
        Log.w(TAG, "Skipping malformed operational expense ${id}", e); null
    }
}

private fun OperationalExpense.toMap(): Map<String, Any?> = mapOf(
    "id" to id, "title" to title, "amount" to amount,
    "note" to note, "timestamp" to timestamp
)

private fun com.google.firebase.firestore.DocumentSnapshot.toAuthSettings(): AuthSettings {
    if (!exists()) return AuthSettings()
    val defaults = AuthSettings()
    return AuthSettings(
        adminPin = getString("adminPin") ?: defaults.adminPin,
        cashierPin = getString("cashierPin") ?: defaults.cashierPin
    )
}
