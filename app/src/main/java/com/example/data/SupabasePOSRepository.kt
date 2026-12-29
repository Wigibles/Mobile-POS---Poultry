package com.example.data

import android.content.Context
import android.util.Log
import com.example.data.local.AppDatabase
import com.example.data.local.CachedCollectionEntity
import com.example.data.local.PendingBorrowEntity
import com.example.data.local.PendingCashOutEntity
import com.example.data.local.PendingOperationalExpenseEntity
import com.example.data.local.PendingSheetEntry
import com.example.data.local.PendingTransactionEntity
import com.example.data.local.PendingTransactionItemEntity
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Count
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.storage.storage
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.util.Date
import java.util.Locale
import java.util.UUID

private const val TAG = "SupabasePOSRepo"

/** Thrown when an action needs a record's real cloud copy but it's still in the offline queue. */
class PendingSyncException : IllegalStateException(
    "This entry is still waiting to sync. Try again once it's uploaded."
)

/**
 * Supabase-backed repository (PostgREST + Realtime + Auth).
 *
 * The public API mirrors the old FirestorePOSRepository so the ViewModel/screens barely
 * changed. Behavioural differences:
 *  - Row Level Security in Supabase enforces staff/admin roles server-side.
 *  - Multi-row writes (checkout, stock, product save, void/delete) are atomic Postgres
 *    functions, and checkout is idempotent on a client-generated UUID (offline replay safe).
 *  - Read flows are backed by a small Room cache and a Realtime subscription, with a
 *    slow polling fallback, so the app stays usable offline like it did with Firestore.
 *  - Sales are rejected when tracked stock is insufficient on an online checkout; an
 *    offline replay (the sale already happened) records it and lets stock go negative.
 */
class SupabasePOSRepository(
    context: Context,
    private val supabase: SupabaseClient = SupabaseClientProvider.getInstance()
) {
    // ── Error surface — collected by the ViewModel and shown to the user ──
    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    private fun reportListenerError(what: String, error: Throwable) {
        Log.e(TAG, "$what refresh failed", error)
        _errors.tryEmit("Couldn't sync $what: ${error.message ?: "unknown error"}")
    }

    // ── Local state / sync infrastructure ──
    private val appContext = context.applicationContext
    private val localDb = AppDatabase.getInstance(appContext)
    private val pendingDao = localDb.pendingTransactionDao()
    val networkMonitor: NetworkMonitor = NetworkMonitor.getInstance(appContext)
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Google Sheets sync manager — queue & flush transaction rows to Sheets. */
    val sheetSyncManager = SheetSyncManager(pendingDao, networkMonitor) {
        PendingSyncWorker.schedule(appContext)
    }

    /** Downloads, SHA-256-verifies, and launches Android installer for in-app APK updates. */
    val appUpdateManager = AppUpdateManager(appContext)

    /** Supabase Auth (email/password) + cached staff profile/role. */
    val authManager = SupabaseAuthManager(appContext, supabase)

    private val _pendingSyncCount = MutableStateFlow(0)
    val pendingSyncCount: StateFlow<Int> = _pendingSyncCount.asStateFlow()

    private val _isOfflineSyncing = MutableStateFlow(false)
    val isOfflineSyncing: StateFlow<Boolean> = _isOfflineSyncing.asStateFlow()

    /** Tracks which cached/remote tables have completed at least one read (cache or network). */
    private val _loadedTables = MutableStateFlow<Set<String>>(emptySet())
    val loadedTables: StateFlow<Set<String>> = _loadedTables.asStateFlow()

    /** Most recent recoverable read error when no cached snapshot is available. */
    private val _lastDataError = MutableStateFlow<String?>(null)
    val lastDataError: StateFlow<String?> = _lastDataError.asStateFlow()

    /** Clears the error banner and asks all active table flows to re-fetch from Supabase. */
    fun retryRefresh() {
        _lastDataError.value = null
        notifyDataChanged()
        if (networkMonitor.isOnline.value && authManager.state.value is AuthState.SignedIn) {
            syncScope.launch { syncEverything() }
        }
    }

    fun clearDataError() {
        _lastDataError.value = null
    }

    /** Serialises offline queue flushes and the destructive clear operation. */
    private val syncMutex = Mutex()
    /** Serialises the whole background pass (queue flush + Sheets flush). */
    private val syncAllMutex = Mutex()

    /** A logical "something changed" signal; active flows re-read their table when it fires. */
    private val refreshSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private fun notifyDataChanged() {
        refreshSignal.tryEmit(Unit)
    }

    /** Stable per-install id mixed into deterministic ids for queued records. */
    private val installId: String by lazy {
        val prefs = appContext.getSharedPreferences("pos_install", Context.MODE_PRIVATE)
        prefs.getString("install_id", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("install_id", it).apply()
        }
    }

    init {
        // Live count of records that still need to be pushed to Supabase.
        syncScope.launch {
            pendingDao.userPendingCount().collect { _pendingSyncCount.value = it }
        }
        syncScope.launch {
            if (hasRetryablePendingWork()) {
                PendingSyncWorker.schedule(appContext)
            }
        }

        // On reconnect: refresh cached views and flush the queue.
        syncScope.launch {
            networkMonitor.onReconnected.collect { connected ->
                if (connected) {
                    notifyDataChanged()
                    syncEverything()
                }
            }
        }

        // Sync when a staff member signs in and at startup / periodically. The period
        // matters when the network is up but has no working internet: Android emits no
        // reconnected event in that case.
        syncScope.launch {
            authManager.state.collect { state ->
                if (state is AuthState.SignedIn) {
                    notifyDataChanged()
                    syncEverything()
                } else if (state is AuthState.SignedOut) {
                    _loadedTables.value = emptySet()
                    _lastDataError.value = null
                }
            }
        }
        syncScope.launch {
            while (true) {
                delay(RETRY_INTERVAL_MS)
                if (networkMonitor.isOnline.value && authManager.state.value is AuthState.SignedIn) {
                    syncEverything()
                }
            }
        }
    }

    private suspend fun syncEverything() {
        syncAllMutex.withLock {
            try {
                syncPendingTransactions()
                sheetSyncManager.syncPendingSheetEntries()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Background sync failed; will retry", e)
            }
        }
    }

    /** Manual "Sync now" — same single-flight path as the background sync, retrying quarantined rows too. */
    suspend fun syncAllNow(): Int = withContext(Dispatchers.IO) {
        syncAllMutex.withLock {
            val records = syncPendingTransactions(includeQuarantined = true)
            val sheet = sheetSyncManager.syncPendingSheetEntries(includeQuarantined = true)
            records + sheet
        }
    }

    suspend fun hasRetryablePendingWork(): Boolean = withContext(Dispatchers.IO) {
        pendingDao.retryablePendingCount(MAX_AUTO_RETRIES) > 0
    }

    // ── Cached + realtime table flows ───────────────────────────────────────

    /**
     * Emits the last cached list immediately, then fresh data from Supabase whenever:
     *  - a Realtime postgres_changes event arrives for [table],
     *  - a local mutation fires [refreshSignal],
     *  - the device reconnects, or
     *  - the slow polling fallback ticks.
     *
     * On a first load failure with no cache, surfaces one user-facing message. Once we
     * have any data, transient network failures are logged only (the cache stays on screen).
     */
    private fun <T> cachedTableFlow(
        cacheKey: String,
        table: String,
        label: String,
        listSerializer: KSerializer<List<T>>,
        load: suspend () -> List<T>
    ): Flow<List<T>> = channelFlow {
        val key = "$CACHE_VERSION:$cacheKey"
        var hasData = false

        pendingDao.getCachedCollection(key)?.let { cached ->
            runCatching { appJson.decodeFromString(listSerializer, cached.payload) }
                .onSuccess { rows ->
                    hasData = true
                    _loadedTables.value = _loadedTables.value + cacheKey
                    trySend(rows)
                }
                .onFailure { Log.w(TAG, "Ignoring unreadable cache for $cacheKey", it) }
        }

        val requests = MutableSharedFlow<Unit>(
            extraBufferCapacity = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST
        )
        var lastReportedError: String? = null

        suspend fun refresh() {
            try {
                val fresh = load()
                hasData = true
                lastReportedError = null
                _loadedTables.value = _loadedTables.value + cacheKey
                _lastDataError.value = null
                // Emit immediately so the UI updates before JSON encoding + Room disk write finish.
                trySend(fresh)
                val entry = CachedCollectionEntity(
                    cacheKey = key,
                    payload = appJson.encodeToString(listSerializer, fresh)
                )
                pendingDao.putCachedCollection(entry)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't refresh $cacheKey", e)
                if (!hasData && lastReportedError != e.message) {
                    lastReportedError = e.message
                    _lastDataError.value = "Couldn't load $label. Check your connection and try again."
                    reportListenerError(label, e)
                }
            }
        }

        val channel = supabase.channel("rt-$cacheKey-${UUID.randomUUID()}")
        try {
            val changes = channel.postgresChangeFlow<PostgresAction>("public") {
                this.table = table
            }
            // UNDISPATCHED: register the Realtime callback before subscribe() below.
            launch(start = CoroutineStart.UNDISPATCHED) {
                changes.collect { requests.tryEmit(Unit) }
            }
            launch { refreshSignal.collect { requests.tryEmit(Unit) } }
            launch {
                while (isActive) {
                    delay(POLL_INTERVAL_MS)
                    requests.tryEmit(Unit)
                }
            }
            launch {
                try {
                    channel.subscribe()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Realtime is an optimisation; the initial load / polling fallback still works.
                    Log.w(TAG, "Realtime subscribe failed for $table", e)
                }
            }

            refresh()
            requests.collect {
                refresh()
            }
        } finally {
            withContext(NonCancellable) {
                runCatching { channel.unsubscribe() }
            }
        }
    }.shareIn(
        scope = syncScope,
        // Keep one shared upstream (1 Room decode, 1 fetch, 1 Realtime channel, 1 poll loop)
        // across all collectors; release replay memory 10s after the UI stops observing.
        started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 10_000L, replayExpirationMillis = 0L),
        replay = 1
    )

    // ── Products ──
    private suspend fun loadProducts(): List<Product> = fetchPages(Int.MAX_VALUE) { from, to ->
        supabase.from(PRODUCTS).select {
            order("name", Order.ASCENDING)
            order("id", Order.ASCENDING)
            range(from, to)
        }.decodeList<Product>()
    }.sortedWith(compareBy<Product> { it.sortOrder }.thenBy { it.name.lowercase(Locale.ROOT) }.thenBy { it.id })

    val products: Flow<List<Product>> = cachedTableFlow(
        cacheKey = "products",
        table = PRODUCTS,
        label = "products",
        listSerializer = ListSerializer(Product.serializer())
    ) { loadProducts() }

    private suspend fun loadVariations(): List<ProductVariation> = fetchPages(Int.MAX_VALUE) { from, to ->
        supabase.from(VARIATIONS).select {
            order("product_id", Order.ASCENDING)
            order("id", Order.ASCENDING)
            range(from, to)
        }.decodeList()
    }

    val variations: Flow<List<ProductVariation>> = cachedTableFlow(
        cacheKey = "variations",
        table = VARIATIONS,
        label = "variations",
        listSerializer = ListSerializer(ProductVariation.serializer())
    ) { loadVariations() }

    private suspend fun loadCategories(): List<Category> = fetchPages(Int.MAX_VALUE) { from, to ->
        supabase.from(CATEGORIES).select {
            order("name", Order.ASCENDING)
            order("id", Order.ASCENDING)
            range(from, to)
        }.decodeList<Category>()
    }.sortedWith(compareBy<Category> { it.sortOrder }.thenBy { it.name.lowercase(Locale.ROOT) }.thenBy { it.id })

    val categories: Flow<List<Category>> = cachedTableFlow(
        cacheKey = "categories",
        table = CATEGORIES,
        label = "categories",
        listSerializer = ListSerializer(Category.serializer())
    ) { loadCategories() }

    // ── Remote POS Store Settings (single row, id = 1) ──
    val storeSettings: Flow<StoreSettings> = cachedTableFlow(
        cacheKey = "store_settings",
        table = STORE_SETTINGS,
        label = "store settings",
        listSerializer = ListSerializer(StoreSettings.serializer())
    ) {
        try {
            val row = supabase.from(STORE_SETTINGS).select {
                filter { eq("id", 1) }
            }.decodeSingleOrNull<StoreSettings>()
            listOf(row ?: StoreSettings())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Gracefully fall back to defaults if Phase 2 SQL migration is not applied yet.
            Log.w(TAG, "Using default store settings (remote table unavailable)", e)
            listOf(StoreSettings())
        }
    }.map { it.firstOrNull() ?: StoreSettings() }

    // ── In-App APK Releases ──
    val latestReleaseChanges: Flow<Unit> = channelFlow {
        val channel = supabase.channel("app-releases-${UUID.randomUUID()}")
        try {
            val changes = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
                table = APP_RELEASES
            }
            launch(start = CoroutineStart.UNDISPATCHED) {
                changes.collect { trySend(Unit) }
            }
            launch {
                try {
                    channel.subscribe()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Realtime subscribe failed for $APP_RELEASES", e)
                }
            }
            awaitClose {}
        } finally {
            withContext(NonCancellable) {
                runCatching { channel.unsubscribe() }
            }
        }
    }.shareIn(
        scope = syncScope,
        started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 10_000L),
        replay = 0
    )

    suspend fun fetchLatestAppRelease(): AppRelease? = withContext(Dispatchers.IO) {
        try {
            supabase.postgrest.rpc("latest_app_release").decodeAsOrNull<AppRelease>()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not check latest app release", e)
            null
        }
    }

    suspend fun createSignedReleaseUrl(storagePath: String): String = withContext(Dispatchers.IO) {
        supabase.storage.from(APP_RELEASES_BUCKET).createSignedUrl(
            path = storagePath,
            expiresIn = 180.seconds
        )
    }

    /**
     * Uploads a compressed JPEG product photo to the public-read `product-images` bucket
     * and returns its permanent public URL so every cashier phone and the owner web portal
     * displays the exact same picture.
     */
    suspend fun uploadProductImage(jpegBytes: ByteArray): String = withContext(Dispatchers.IO) {
        val objectPath = "products/${UUID.randomUUID()}.jpg"
        val bucket = supabase.storage.from(PRODUCT_IMAGES_BUCKET)
        bucket.upload(path = objectPath, data = jpegBytes) {
            upsert = false
            contentType = io.ktor.http.ContentType.Image.JPEG
        }
        bucket.publicUrl(objectPath)
    }

    // ── Transactions ──
    // Bounded to the most recent RECENT_TRANSACTIONS_LIMIT records (same cap as before);
    // queued offline sales are merged in with negative ids.
    private suspend fun loadCloudTransactions(): List<TransactionRecord> =
        fetchPages(RECENT_TRANSACTIONS_LIMIT) { from, to ->
            supabase.from(TRANSACTIONS).select {
                order("timestamp", Order.DESCENDING)
                order("id", Order.DESCENDING)
                range(from, to)
            }.decodeList()
        }

    private val cloudTransactions: Flow<List<TransactionRecord>> = cachedTableFlow(
        cacheKey = "transactions",
        table = TRANSACTIONS,
        label = "transactions",
        listSerializer = ListSerializer(TransactionRecord.serializer())
    ) { loadCloudTransactions() }

    val transactions: Flow<List<TransactionRecord>> =
        combine(cloudTransactions, pendingDao.observePendingTransactions()) { cloud, pending ->
            (pending.map { it.toRecord() } + cloud).sortedByDescending { it.timestamp }
        }

    private suspend fun loadCloudTransactionItems(): List<TransactionItem> =
        fetchPages(RECENT_TRANSACTION_ITEMS_LIMIT) { from, to ->
            supabase.from(TRANSACTION_ITEMS).select {
                order("id", Order.DESCENDING)
                range(from, to)
            }.decodeList()
        }

    private val cloudTransactionItems: Flow<List<TransactionItem>> = cachedTableFlow(
        cacheKey = "transaction_items",
        table = TRANSACTION_ITEMS,
        label = "transaction items",
        listSerializer = ListSerializer(TransactionItem.serializer())
    ) { loadCloudTransactionItems() }

    val allTransactionItems: Flow<List<TransactionItem>> =
        combine(cloudTransactionItems, pendingDao.observePendingTransactionItems()) { cloud, pending ->
            pending.map { it.toItem() } + cloud
        }

    // ── Cash-Out Log ──
    private suspend fun loadCashOuts(): List<CashOutEntry> =
        fetchPages(RECENT_CASH_OUTS_LIMIT) { from, to ->
            supabase.from(CASH_OUTS).select {
                order("timestamp", Order.DESCENDING)
                order("id", Order.DESCENDING)
                range(from, to)
            }.decodeList()
        }

    private val cloudCashOuts: Flow<List<CashOutEntry>> = cachedTableFlow(
        cacheKey = "cash_outs",
        table = CASH_OUTS,
        label = "cash-out log",
        listSerializer = ListSerializer(CashOutEntry.serializer())
    ) { loadCashOuts() }

    val cashOutEntries: Flow<List<CashOutEntry>> =
        combine(cloudCashOuts, pendingDao.observePendingCashOuts()) { cloud, pending ->
            (pending.map { it.toEntry() } + cloud).sortedByDescending { it.timestamp }
        }

    suspend fun addCashOutEntry(entry: CashOutEntry): Int = withContext(Dispatchers.IO) {
        if (networkMonitor.isOnline.value) {
            try {
                val inserted = supabase.from(CASH_OUTS).insert(
                    CashOutInsert(
                        clientUuid = UUID.randomUUID().toString(),
                        cashierName = entry.cashierName,
                        amount = entry.amount.roundToCentavos(),
                        note = entry.note,
                        timestamp = entry.timestamp
                    )
                ) {
                    defaultToNull = false
                    select()
                }.decodeSingle<CashOutEntry>()
                notifyDataChanged()
                return@withContext inserted.id
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isConnectivityError(e)) throw e
                Log.w(TAG, "Cash-out insert hit a network error; queueing locally", e)
            }
        }
        val localId = pendingDao.insertCashOut(
            PendingCashOutEntity(
                cashierName = entry.cashierName,
                amount = entry.amount.roundToCentavos(),
                note = entry.note,
                createdAt = entry.timestamp
            )
        )
        PendingSyncWorker.schedule(appContext)
        (-localId).toInt()
    }

    suspend fun updateCashOutEntry(entry: CashOutEntry) = withContext(Dispatchers.IO) {
        requireSynced(entry.id)
        supabase.from(CASH_OUTS).update({
            set("cashier_name", entry.cashierName)
            set("amount", entry.amount.roundToCentavos())
            set("note", entry.note)
            set("timestamp", entry.timestamp)
        }) {
            filter { eq("id", entry.id) }
        }
        notifyDataChanged()
    }

    suspend fun deleteCashOutEntry(entry: CashOutEntry) = withContext(Dispatchers.IO) {
        if (entry.id < 0) {
            pendingDao.deleteCashOutById(-entry.id.toLong())
            return@withContext
        }
        supabase.from(CASH_OUTS).delete { filter { eq("id", entry.id) } }
        notifyDataChanged()
    }

    // ── Family Borrowing Log ──
    private suspend fun loadBorrows(): List<BorrowEntry> =
        fetchPages(RECENT_BORROWS_LIMIT) { from, to ->
            supabase.from(BORROWS).select {
                order("timestamp", Order.DESCENDING)
                order("id", Order.DESCENDING)
                range(from, to)
            }.decodeList()
        }

    private val cloudBorrows: Flow<List<BorrowEntry>> = cachedTableFlow(
        cacheKey = "borrows",
        table = BORROWS,
        label = "borrowing log",
        listSerializer = ListSerializer(BorrowEntry.serializer())
    ) { loadBorrows() }

    val borrowEntries: Flow<List<BorrowEntry>> =
        combine(cloudBorrows, pendingDao.observePendingBorrows()) { cloud, pending ->
            (pending.map { it.toEntry() } + cloud).sortedByDescending { it.timestamp }
        }

    suspend fun addBorrowEntry(entry: BorrowEntry): Int = withContext(Dispatchers.IO) {
        if (networkMonitor.isOnline.value) {
            try {
                val inserted = supabase.from(BORROWS).insert(
                    BorrowInsert(
                        clientUuid = UUID.randomUUID().toString(),
                        borrowerName = entry.borrowerName,
                        amount = entry.amount.roundToCentavos(),
                        note = entry.note,
                        timestamp = entry.timestamp
                    )
                ) {
                    defaultToNull = false
                    select()
                }.decodeSingle<BorrowEntry>()
                notifyDataChanged()
                return@withContext inserted.id
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isConnectivityError(e)) throw e
                Log.w(TAG, "Borrow insert hit a network error; queueing locally", e)
            }
        }
        val localId = pendingDao.insertBorrow(
            PendingBorrowEntity(
                borrowerName = entry.borrowerName,
                amount = entry.amount.roundToCentavos(),
                note = entry.note,
                createdAt = entry.timestamp
            )
        )
        PendingSyncWorker.schedule(appContext)
        (-localId).toInt()
    }

    suspend fun updateBorrowEntry(entry: BorrowEntry) = withContext(Dispatchers.IO) {
        requireSynced(entry.id)
        supabase.from(BORROWS).update({
            set("borrower_name", entry.borrowerName)
            set("amount", entry.amount.roundToCentavos())
            set("note", entry.note)
            set("timestamp", entry.timestamp)
            set("returned_timestamp", entry.returnedTimestamp)
        }) {
            filter { eq("id", entry.id) }
        }
        notifyDataChanged()
    }

    suspend fun markBorrowReturned(id: Int) = withContext(Dispatchers.IO) {
        requireSynced(id)
        supabase.from(BORROWS).update({
            set("returned_timestamp", System.currentTimeMillis())
        }) {
            filter { eq("id", id) }
        }
        notifyDataChanged()
    }

    suspend fun deleteBorrowEntry(entry: BorrowEntry) = withContext(Dispatchers.IO) {
        if (entry.id < 0) {
            pendingDao.deleteBorrowById(-entry.id.toLong())
            return@withContext
        }
        supabase.from(BORROWS).delete { filter { eq("id", entry.id) } }
        notifyDataChanged()
    }

    // ── Store Operational Expenses Log ──
    private suspend fun loadOperationalExpenses(): List<OperationalExpense> =
        fetchPages(RECENT_OPERATIONAL_EXPENSES_LIMIT) { from, to ->
            supabase.from(OPERATIONAL_EXPENSES).select {
                order("timestamp", Order.DESCENDING)
                order("id", Order.DESCENDING)
                range(from, to)
            }.decodeList()
        }

    private val cloudOperationalExpenses: Flow<List<OperationalExpense>> = cachedTableFlow(
        cacheKey = "operational_expenses",
        table = OPERATIONAL_EXPENSES,
        label = "operational expenses",
        listSerializer = ListSerializer(OperationalExpense.serializer())
    ) { loadOperationalExpenses() }

    val operationalExpenses: Flow<List<OperationalExpense>> =
        combine(cloudOperationalExpenses, pendingDao.observePendingOperationalExpenses()) { cloud, pending ->
            (pending.map { it.toEntry() } + cloud).sortedByDescending { it.timestamp }
        }

    suspend fun addOperationalExpense(entry: OperationalExpense): Int = withContext(Dispatchers.IO) {
        if (networkMonitor.isOnline.value) {
            try {
                val inserted = supabase.from(OPERATIONAL_EXPENSES).insert(
                    OperationalExpenseInsert(
                        clientUuid = UUID.randomUUID().toString(),
                        title = entry.title,
                        amount = entry.amount.roundToCentavos(),
                        note = entry.note,
                        timestamp = entry.timestamp
                    )
                ) {
                    defaultToNull = false
                    select()
                }.decodeSingle<OperationalExpense>()
                notifyDataChanged()
                return@withContext inserted.id
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isConnectivityError(e)) throw e
                Log.w(TAG, "Operational expense insert hit a network error; queueing locally", e)
            }
        }
        val localId = pendingDao.insertOperationalExpense(
            PendingOperationalExpenseEntity(
                title = entry.title,
                amount = entry.amount.roundToCentavos(),
                note = entry.note,
                createdAt = entry.timestamp
            )
        )
        PendingSyncWorker.schedule(appContext)
        (-localId).toInt()
    }

    suspend fun updateOperationalExpense(entry: OperationalExpense) = withContext(Dispatchers.IO) {
        requireSynced(entry.id)
        supabase.from(OPERATIONAL_EXPENSES).update({
            set("title", entry.title)
            set("amount", entry.amount.roundToCentavos())
            set("note", entry.note)
            set("timestamp", entry.timestamp)
        }) {
            filter { eq("id", entry.id) }
        }
        notifyDataChanged()
    }

    suspend fun deleteOperationalExpense(entry: OperationalExpense) = withContext(Dispatchers.IO) {
        if (entry.id < 0) {
            pendingDao.deleteOperationalExpenseById(-entry.id.toLong())
            return@withContext
        }
        supabase.from(OPERATIONAL_EXPENSES).delete { filter { eq("id", entry.id) } }
        notifyDataChanged()
    }

    // ── Products / categories (atomic RPCs) ─────────────────────────────────
    suspend fun insertProduct(product: Product, variationsList: List<ProductVariation>): Int =
        withContext(Dispatchers.IO) {
            val row = supabase.postgrest.rpc(
                "create_product",
                CreateProductArgs(
                    name = product.name,
                    category = product.category,
                    supplyCount = product.supplyCount,
                    imageUri = product.imageUri,
                    variations = variationsList.map { it.toVariationArg() }
                )
            ).decodeSingle<ProductIdRow>()
            notifyDataChanged()
            row.productId
        }

    /**
     * Replaces the product and its variations atomically. [originalSupplyCount] is the
     * stock value shown when the edit form was opened; the database applies the *delta*
     * between it and [product]'s supplyCount to the live stock so concurrent sales are
     * not overwritten. Pass null when stock tracking was off (or for an untouched new value).
     */
    suspend fun updateProduct(
        product: Product,
        variationsList: List<ProductVariation>,
        originalSupplyCount: Double? = null
    ) = withContext(Dispatchers.IO) {
        supabase.postgrest.rpc(
            "update_product",
            UpdateProductArgs(
                id = product.id,
                name = product.name,
                category = product.category,
                imageUri = product.imageUri,
                originalSupplyCount = originalSupplyCount,
                newSupplyCount = product.supplyCount,
                variations = variationsList.map { it.toVariationArg() }
            )
        )
        notifyDataChanged()
    }

    suspend fun deleteProduct(product: Product) = withContext(Dispatchers.IO) {
        supabase.from(PRODUCTS).delete { filter { eq("id", product.id) } }
        notifyDataChanged()
    }

    /**
     * Atomically restocks (ADD), sets an exact supply count (SET), or marks selected
     * products as untracked (UNTRACK) via the admin-only Postgres RPC.
     */
    suspend fun bulkUpdateProductStock(
        productIds: List<Int>,
        mode: BulkStockMode,
        amount: Double? = null
    ): Int = withContext(Dispatchers.IO) {
        val uniqueIds = productIds.distinct()
        require(uniqueIds.isNotEmpty()) { "Select at least one product." }
        val updated = supabase.postgrest.rpc(
            "bulk_update_product_stock",
            BulkUpdateStockArgs(
                productIds = uniqueIds,
                mode = mode.name,
                amount = if (mode == BulkStockMode.UNTRACK) null else amount
            )
        ).decodeAs<Int>()
        notifyDataChanged()
        updated
    }

    suspend fun insertCategory(category: Category): Boolean = withContext(Dispatchers.IO) {
        val row = supabase.postgrest.rpc(
            "create_category",
            CategoryNameArg(name = category.name)
        ).decodeSingle<CreatedRow>()
        if (row.created) notifyDataChanged()
        row.created
    }

    suspend fun deleteCategory(category: Category): Boolean = withContext(Dispatchers.IO) {
        val row = supabase.postgrest.rpc(
            "delete_category",
            CategoryIdArg(categoryId = category.id)
        ).decodeSingle<DeletedRow>()
        if (row.deleted) notifyDataChanged()
        row.deleted
    }

    // ── Process Transaction ─────────────────────────────────────────────────
    suspend fun processTransaction(
        transaction: TransactionRecord,
        items: List<TransactionItem>,
        enforceStock: Boolean = true
    ): Int = withContext(Dispatchers.IO) {
        val rounded = transaction.copy(
            subtotal = transaction.subtotal.roundToCentavos(),
            tax = transaction.tax.roundToCentavos(),
            discount = transaction.discount.roundToCentavos(),
            totalAmount = transaction.totalAmount.roundToCentavos()
        )
        val roundedItems = items.map { it.copy(price = it.price.roundToCentavos()) }
        val clientUuid = UUID.randomUUID().toString()

        if (networkMonitor.isOnline.value) {
            try {
                val saleId = callRecordSale(
                    clientUuid = clientUuid,
                    transaction = rounded,
                    items = roundedItems,
                    enforceStock = enforceStock
                )
                onSaleCommitted(saleId, rounded, roundedItems)
                return@withContext saleId
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isConnectivityError(e)) throw e
                Log.w(TAG, "Sale save hit a network error; queueing locally", e)
            }
        }
        queueTransactionOffline(rounded, roundedItems)
    }

    private suspend fun callRecordSale(
        clientUuid: String,
        transaction: TransactionRecord,
        items: List<TransactionItem>,
        enforceStock: Boolean
    ): Int = supabase.postgrest.rpc(
        "record_sale",
        RecordSaleArgs(
            clientUuid = clientUuid,
            customerName = transaction.customerName,
            timestamp = transaction.timestamp,
            status = transaction.status,
            subtotal = transaction.subtotal,
            tax = transaction.tax,
            discount = transaction.discount,
            totalAmount = transaction.totalAmount,
            items = items.map {
                SaleItemArg(
                    productId = it.productId,
                    productName = it.productName,
                    variationName = it.variationName,
                    price = it.price,
                    quantity = it.quantity,
                    multiplier = it.multiplier
                )
            },
            enforceStock = enforceStock
        )
    ).decodeSingle<SaleIdRow>().saleId

    /** Called after the RPC succeeded: queue the Sheet row and wake the cached flows. */
    private fun onSaleCommitted(
        saleId: Int,
        transaction: TransactionRecord,
        items: List<TransactionItem>
    ) {
        val savedTx = transaction.copy(id = saleId)
        val savedItems = items.map { it.copy(transactionId = saleId) }
        queueSheetRow(savedTx, savedItems)
        notifyDataChanged()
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
                pendingTransactionLocalId = 0,
                productId = item.productId,
                productName = item.productName,
                variationName = item.variationName,
                price = item.price,
                quantity = item.quantity,
                multiplier = item.multiplier
            )
        }
        val localId = pendingDao.enqueueTransaction(txEntity, itemEntities)
        PendingSyncWorker.schedule(appContext)
        Log.i(TAG, "Queued transaction locally (localId=$localId) — will sync when online")
        return (-localId).toInt()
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

    // ── Offline queue flush (single-flight + idempotent + poison-pill safe) ──
    suspend fun syncPendingTransactions(includeQuarantined: Boolean = false): Int =
        withContext(Dispatchers.IO) {
            if (authManager.state.value !is AuthState.SignedIn) return@withContext 0
            if (!syncMutex.tryLock()) return@withContext 0
            _isOfflineSyncing.value = true
            var synced = 0
            try {
                for (pending in pendingDao.getUnsyncedTransactions()) {
                    if (!includeQuarantined && pending.retryCount >= MAX_AUTO_RETRIES) continue
                    try {
                        val pendingItems = pendingDao.getItemsForTransaction(pending.localId)
                        if (pendingItems.isEmpty()) {
                            pendingDao.deleteById(pending.localId) // orphaned — clean up
                            continue
                        }
                        val items = pendingItems.map { it.toItem() }
                        val clientUuid = UUID.nameUUIDFromBytes(
                            "pending:sale:${installId}:${pending.localId}:${pending.createdAt}".toByteArray()
                        ).toString()
                        val saleId = callRecordSale(
                            clientUuid = clientUuid,
                            transaction = pending.toRecord(),
                            items = items,
                            enforceStock = false // the sale already happened offline; never lose it
                        )
                        onSaleCommitted(saleId, pending.toRecord(), items)
                        pendingDao.deleteById(pending.localId)
                        synced++
                        Log.i(TAG, "Synced transaction localId=${pending.localId} → Supabase id=$saleId")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val shouldPauseBatch = handleSyncFailure(
                            label = "sale #${pending.localId}",
                            error = e,
                            previousRetries = pending.retryCount
                        ) { msg -> pendingDao.recordTransactionFailure(pending.localId, msg) }
                        if (shouldPauseBatch) break
                    }
                }

                for (co in pendingDao.getUnsyncedCashOuts()) {
                    if (!includeQuarantined && co.retryCount >= MAX_AUTO_RETRIES) continue
                    try {
                        supabase.from(CASH_OUTS).upsert(
                            CashOutInsert(
                                clientUuid = pendingClientUuid("cash_out", co.localId, co.createdAt),
                                cashierName = co.cashierName,
                                amount = co.amount,
                                note = co.note,
                                timestamp = co.createdAt
                            )
                        ) {
                            onConflict = "client_uuid"
                            ignoreDuplicates = true
                            defaultToNull = false
                        }
                        pendingDao.deleteCashOutById(co.localId)
                        synced++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val shouldPauseBatch = handleSyncFailure(
                            label = "cash-out #${co.localId}",
                            error = e,
                            previousRetries = co.retryCount
                        ) { msg -> pendingDao.recordCashOutFailure(co.localId, msg) }
                        if (shouldPauseBatch) break
                    }
                }

                for (br in pendingDao.getUnsyncedBorrows()) {
                    if (!includeQuarantined && br.retryCount >= MAX_AUTO_RETRIES) continue
                    try {
                        supabase.from(BORROWS).upsert(
                            BorrowInsert(
                                clientUuid = pendingClientUuid("borrow", br.localId, br.createdAt),
                                borrowerName = br.borrowerName,
                                amount = br.amount,
                                note = br.note,
                                timestamp = br.createdAt
                            )
                        ) {
                            onConflict = "client_uuid"
                            ignoreDuplicates = true
                            defaultToNull = false
                        }
                        pendingDao.deleteBorrowById(br.localId)
                        synced++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val shouldPauseBatch = handleSyncFailure(
                            label = "borrow #${br.localId}",
                            error = e,
                            previousRetries = br.retryCount
                        ) { msg -> pendingDao.recordBorrowFailure(br.localId, msg) }
                        if (shouldPauseBatch) break
                    }
                }

                for (oe in pendingDao.getUnsyncedOperationalExpenses()) {
                    if (!includeQuarantined && oe.retryCount >= MAX_AUTO_RETRIES) continue
                    try {
                        supabase.from(OPERATIONAL_EXPENSES).upsert(
                            OperationalExpenseInsert(
                                clientUuid = pendingClientUuid("operational_expense", oe.localId, oe.createdAt),
                                title = oe.title,
                                amount = oe.amount,
                                note = oe.note,
                                timestamp = oe.createdAt
                            )
                        ) {
                            onConflict = "client_uuid"
                            ignoreDuplicates = true
                            defaultToNull = false
                        }
                        pendingDao.deleteOperationalExpenseById(oe.localId)
                        synced++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val shouldPauseBatch = handleSyncFailure(
                            label = "expense #${oe.localId}",
                            error = e,
                            previousRetries = oe.retryCount
                        ) { msg -> pendingDao.recordOperationalExpenseFailure(oe.localId, msg) }
                        if (shouldPauseBatch) break
                    }
                }

                if (synced > 0) notifyDataChanged()
            } finally {
                _isOfflineSyncing.value = false
                syncMutex.unlock()
            }
            synced
        }

    /**
     * Records a queue failure and decides whether to pause the batch (`true`) or continue
     * past a bad row (`false`) so later offline entries never get blocked forever.
     */
    private suspend fun handleSyncFailure(
        label: String,
        error: Throwable,
        previousRetries: Int,
        recordFailure: suspend (String?) -> Unit
    ): Boolean {
        if (isConnectivityError(error)) {
            Log.w(TAG, "Network drop while syncing $label; pausing batch without incrementing retries", error)
            return true
        }
        val restStatus = (error as? RestException)?.statusCode
        if (restStatus == 401 || restStatus == 403 || restStatus == 429 || (restStatus != null && restStatus >= 500)) {
            Log.w(TAG, "Temporary server/auth error ($restStatus) while syncing $label; pausing batch", error)
            return true
        }
        val message = (error.message ?: error.javaClass.simpleName).take(240)
        recordFailure(message)
        val attempt = previousRetries + 1
        val isPermanentClientError = restStatus == 400 || restStatus == 404 || restStatus == 409 || restStatus == 422
        if (isPermanentClientError || attempt >= MAX_AUTO_RETRIES) {
            Log.e(TAG, "Quarantining $label after attempt $attempt ($message); continuing queue", error)
            _errors.tryEmit("Offline $label needs attention: $message")
        } else {
            Log.e(TAG, "Failed to sync $label (attempt $attempt/$MAX_AUTO_RETRIES); continuing queue", error)
        }
        return false
    }

    private fun pendingClientUuid(scope: String, localId: Long, createdAt: Long): String =
        UUID.nameUUIDFromBytes("pending:$scope:$installId:$localId:$createdAt".toByteArray()).toString()

    // ── Mark paid / void / delete ───────────────────────────────────────────
    suspend fun markTransactionAsPaid(transactionId: Int) = withContext(Dispatchers.IO) {
        requireSynced(transactionId)
        supabase.postgrest.rpc("mark_transaction_paid", TransactionIdArg(transactionId))
        sheetSyncManager.enqueueStatusUpdate(transactionId, "PAID")
        notifyDataChanged()
    }

    suspend fun voidTransaction(transaction: TransactionRecord) = withContext(Dispatchers.IO) {
        requireSynced(transaction.id)
        supabase.postgrest.rpc("void_transaction", TransactionIdArg(transaction.id))
        sheetSyncManager.enqueueStatusUpdate(transaction.id, "VOIDED")
        notifyDataChanged()
    }

    suspend fun deleteTransactionWithStockRestore(transaction: TransactionRecord) =
        withContext(Dispatchers.IO) {
            if (transaction.id < 0) {
                // Still in the offline queue — just drop it locally (items cascade).
                pendingDao.deleteById(-transaction.id.toLong())
                return@withContext
            }
            supabase.postgrest.rpc("delete_transaction", TransactionIdArg(transaction.id))
            notifyDataChanged()
        }

    // ── Customer suggestions ────────────────────────────────────────────────
    suspend fun getUnpaidCustomerNames(): List<String> = withContext(Dispatchers.IO) {
        val rows = fetchPages<CustomerNameRow>(Int.MAX_VALUE) { from, to ->
            supabase.from(TRANSACTIONS).select(Columns.list("customer_name")) {
                filter {
                    neq("status", "VOIDED")
                    neq("customer_name", "")
                }
                order("id", Order.ASCENDING)
                range(from, to)
            }.decodeList()
        }
        // Group case-insensitively & trimmed, keeping the most recent capitalization
        // (rows are ordered ascending by id, so later entries overwrite earlier ones).
        val byKey = LinkedHashMap<String, String>()
        for (row in rows) {
            val clean = row.customerName?.trim().orEmpty()
            if (clean.isEmpty()) continue
            byKey[clean.lowercase(Locale.ROOT)] = clean
        }
        byKey.values.sortedBy { it.lowercase(Locale.ROOT) }
    }

    // ── Admin settings ──────────────────────────────────────────────────────
    suspend fun clearAllData(): Int = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val deleted = supabase.postgrest.rpc("clear_all_business_data")
                .decodeSingle<ClearDeletedRow>().deleted
            pendingDao.clearAllPending()
            pendingDao.clearCachedCollections()
            notifyDataChanged()
            deleted.toInt()
        }
    }

    suspend fun countAllRecords(): Int = withContext(Dispatchers.IO) {
        supabase.postgrest.rpc("count_all_records").decodeSingle<TotalRow>().total.toInt()
    }

    // ── Google Sheets: full resync (recovery) ───────────────────────────────
    suspend fun resyncAllToSheets(): Int = withContext(Dispatchers.IO) {
        if (sheetSyncManager.sheetWebAppUrl.isBlank()) {
            Log.w(TAG, "Sheet sync disabled — cannot resync")
            return@withContext 0
        }
        try {
            val allTxs = fetchPages<TransactionRecord>(Int.MAX_VALUE) { from, to ->
                supabase.from(TRANSACTIONS).select {
                    order("timestamp", Order.ASCENDING)
                    order("id", Order.ASCENDING)
                    range(from, to)
                }.decodeList()
            }
            val allItems = fetchPages<TransactionItem>(Int.MAX_VALUE) { from, to ->
                supabase.from(TRANSACTION_ITEMS).select {
                    order("id", Order.ASCENDING)
                    range(from, to)
                }.decodeList()
            }.groupBy { it.transactionId }

            val orderNumbers = HashMap<Int, Int>()
            allTxs.groupBy { shopDayStart(it.timestamp) }.values.forEach { dayTxs ->
                dayTxs.forEachIndexed { i, tx -> orderNumbers[tx.id] = i + 1 }
            }

            Log.i(TAG, "Resyncing ${allTxs.size} transactions to Google Sheets")
            for (tx in allTxs) {
                val payload = buildSheetPayload(tx, allItems[tx.id].orEmpty(), orderNumbers[tx.id] ?: 0)
                payload.put("transactionId", tx.id.toString())
                sheetSyncManager.enqueueSheetEntry(tx.id, payload)
            }
            sheetSyncManager.syncPendingSheetEntries()
            allTxs.size
        } catch (e: Exception) {
            Log.e(TAG, "Resync to Sheets failed", e)
            throw e
        }
    }

    // ── Helpers ─────────────────────────────────────────────────────────────
    private fun requireSynced(id: Int) {
        if (id < 0) throw PendingSyncException()
    }

    /**
     * Daily order number (#N) for Google Sheets: how many sales exist on
     * [timestamp]'s shop day up to and including it.
     */
    private suspend fun dailyOrderNumber(timestamp: Long): Int = try {
        val start = shopDayStart(timestamp)
        val result = supabase.from(TRANSACTIONS).select(Columns.list("id")) {
            filter {
                gte("timestamp", start)
                lte("timestamp", timestamp)
            }
            count(Count.EXACT)
            limit(1)
        }
        result.countOrNull()?.toInt() ?: 0
    } catch (e: Exception) {
        Log.w(TAG, "Failed to compute daily order number: ${e.message}")
        0
    }

    /**
     * Reads every page of a PostgREST query. Supabase caps an individual response at
     * `max_rows` (1000 by default), so a single .select() is NOT enough for the 3,000
     * transaction window or full exports.
     */
    private suspend fun <T> fetchPages(
        maxRows: Int,
        pageSize: Int = PAGE_SIZE,
        fetch: suspend (from: Long, to: Long) -> List<T>
    ): List<T> {
        val all = ArrayList<T>()
        var from = 0L
        while (all.size < maxRows) {
            val want = minOf(pageSize, maxRows - all.size)
            val page = fetch(from, from + want - 1)
            all.addAll(page)
            if (page.size < want) break
            from += want
        }
        return all
    }

    private fun isConnectivityError(e: Throwable): Boolean {
        var t: Throwable? = e
        while (t != null) {
            if (t is IOException) return true
            val name = t.javaClass.simpleName
            if (name.contains("Timeout") || name.contains("Connect")) return true
            t = t.cause
        }
        return false
    }

    companion object {
        private const val PRODUCTS = "products"
        private const val VARIATIONS = "product_variations"
        private const val CATEGORIES = "categories"
        private const val TRANSACTIONS = "transactions"
        private const val TRANSACTION_ITEMS = "transaction_items"
        private const val CASH_OUTS = "cash_outs"
        private const val BORROWS = "borrows"
        private const val OPERATIONAL_EXPENSES = "operational_expenses"
        private const val STORE_SETTINGS = "store_settings"
        private const val APP_RELEASES = "app_releases"
        private const val APP_RELEASES_BUCKET = "app-releases"
private const val PRODUCT_IMAGES_BUCKET = "product-images"

        private const val CACHE_VERSION = "v1"
        private const val PAGE_SIZE = 1000
        private const val MAX_AUTO_RETRIES = 5
        private const val RETRY_INTERVAL_MS = 120_000L
        private const val POLL_INTERVAL_MS = 60_000L

        private const val RECENT_TRANSACTIONS_LIMIT = 3000
        private const val RECENT_TRANSACTION_ITEMS_LIMIT = 10_000
        private const val RECENT_CASH_OUTS_LIMIT = 3000
        private const val RECENT_BORROWS_LIMIT = 3000
        private const val RECENT_OPERATIONAL_EXPENSES_LIMIT = 3000

        private val appJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        /** Start (00:00 shop time) of the shop day containing [timestamp]. */
        fun shopDayStart(timestamp: Long): Long = shopCalendar().apply {
            timeInMillis = timestamp
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis

        /** "1.5" for fractional kilos, "2" for whole units — never truncates. */
        fun formatQuantity(qty: Double): String =
            if (qty == Math.floor(qty)) qty.toLong().toString()
            else String.format(Locale.US, "%.3f", qty).trimEnd('0').trimEnd('.')

        // ── Google Sheets payload builder ──────────────────────────────────
        fun buildSheetPayload(
            transaction: TransactionRecord,
            items: List<TransactionItem>,
            dailyOrderNumber: Int = 0
        ): org.json.JSONObject {
            val timeFormatter = shopDateFormat("hh:mm a")
            val dateFormatter = shopDateFormat("yyyy-MM-dd")
            val itemSummary = items.joinToString(", ") { item ->
                "${formatQuantity(item.quantity)}× ${item.productName} (${item.variationName})"
            }
            val totalQty = items.sumOf { it.quantity }

            return org.json.JSONObject().apply {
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

    // ── DTOs for RPC / insert payloads (PostgREST maps these to SQL parameter names) ──

    @Serializable
    private data class SaleItemArg(
        @SerialName("product_id") val productId: Int,
        @SerialName("product_name") val productName: String,
        @SerialName("variation_name") val variationName: String,
        val price: Double,
        val quantity: Double,
        val multiplier: Double
    )

    @Serializable
    private data class RecordSaleArgs(
        @SerialName("p_client_uuid") val clientUuid: String,
        @SerialName("p_customer_name") val customerName: String?,
        @SerialName("p_timestamp") val timestamp: Long,
        @SerialName("p_status") val status: String,
        @SerialName("p_subtotal") val subtotal: Double,
        @SerialName("p_tax") val tax: Double,
        @SerialName("p_discount") val discount: Double,
        @SerialName("p_total_amount") val totalAmount: Double,
        @SerialName("p_items") val items: List<SaleItemArg>,
        @SerialName("p_enforce_stock") val enforceStock: Boolean
    )

    @Serializable
    private data class SaleIdRow(@SerialName("sale_id") val saleId: Int)

    @Serializable
    private data class TransactionIdArg(@SerialName("p_transaction_id") val transactionId: Int)

    @Serializable
    private data class VariationArg(val name: String, val price: Double, val multiplier: Double)

    @Serializable
    private data class CreateProductArgs(
        @SerialName("p_name") val name: String,
        @SerialName("p_category") val category: String,
        @SerialName("p_supply_count") val supplyCount: Double?,
        @SerialName("p_image_uri") val imageUri: String?,
        @SerialName("p_variations") val variations: List<VariationArg>
    )

    @Serializable
    private data class UpdateProductArgs(
        @SerialName("p_id") val id: Int,
        @SerialName("p_name") val name: String,
        @SerialName("p_category") val category: String,
        @SerialName("p_image_uri") val imageUri: String?,
        @SerialName("p_original_supply_count") val originalSupplyCount: Double?,
        @SerialName("p_new_supply_count") val newSupplyCount: Double?,
        @SerialName("p_variations") val variations: List<VariationArg>
    )

    @Serializable
    private data class BulkUpdateStockArgs(
        @SerialName("p_product_ids") val productIds: List<Int>,
        @SerialName("p_mode") val mode: String,
        @SerialName("p_amount") val amount: Double?
    )

    @Serializable
    private data class ProductIdRow(@SerialName("product_id") val productId: Int)

    @Serializable
    private data class CategoryNameArg(@SerialName("p_name") val name: String)

    @Serializable
    private data class CategoryIdArg(@SerialName("p_category_id") val categoryId: Int)

    @Serializable
    private data class CreatedRow(val created: Boolean)

    @Serializable
    private data class DeletedRow(val deleted: Boolean)

    @Serializable
    private data class ClearDeletedRow(val deleted: Long)

    @Serializable
    private data class TotalRow(val total: Long)

    @Serializable
    private data class CustomerNameRow(@SerialName("customer_name") val customerName: String? = null)

    @Serializable
    private data class CashOutInsert(
        @SerialName("client_uuid") val clientUuid: String,
        @SerialName("cashier_name") val cashierName: String,
        val amount: Double,
        val note: String?,
        val timestamp: Long
    )

    @Serializable
    private data class BorrowInsert(
        @SerialName("client_uuid") val clientUuid: String,
        @SerialName("borrower_name") val borrowerName: String,
        val amount: Double,
        val note: String?,
        val timestamp: Long
    )

    @Serializable
    private data class OperationalExpenseInsert(
        @SerialName("client_uuid") val clientUuid: String,
        val title: String,
        val amount: Double,
        val note: String?,
        val timestamp: Long
    )

    private fun ProductVariation.toVariationArg() = VariationArg(name, price, multiplier)
}

// ── Pending (Room) → Domain mappers ── negative ids mark records still in the offline queue.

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

private fun PendingCashOutEntity.toEntry() = CashOutEntry(
    id = -localId.toInt(),
    cashierName = cashierName,
    amount = amount,
    note = note,
    timestamp = createdAt
)

private fun PendingBorrowEntity.toEntry() = BorrowEntry(
    id = -localId.toInt(),
    borrowerName = borrowerName,
    amount = amount,
    note = note,
    timestamp = createdAt,
    returnedTimestamp = null
)

private fun PendingOperationalExpenseEntity.toEntry() = OperationalExpense(
    id = -localId.toInt(),
    title = title,
    amount = amount,
    note = note,
    timestamp = createdAt
)
