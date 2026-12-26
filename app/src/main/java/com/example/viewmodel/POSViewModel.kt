package com.example.viewmodel

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.data.*
import com.example.data.roundToCentavos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.*

@Immutable
sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data class Downloading(val progress: Float) : AppUpdateState
    data class ReadyToInstall(val file: File) : AppUpdateState
    data class NeedsPermission(val file: File) : AppUpdateState
    data class Error(val message: String) : AppUpdateState
}

@Immutable
data class CartItem(
    val product: Product,
    val variation: ProductVariation,
    val quantity: Double,
    val customPrice: Double? = null
) {
    val unitPrice: Double get() = customPrice ?: variation.price
    val lineTotal: Double get() = unitPrice * quantity
}

class POSViewModel(
    private val repository: SupabasePOSRepository
) : ViewModel() {

    // ── User-facing messages (errors + confirmations) surfaced to the UI as a snackbar/toast ──
    private val _userMessages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val userMessages: SharedFlow<String> = _userMessages.asSharedFlow()

    private fun report(message: String) { _userMessages.tryEmit(message) }

    /** Public snackbar notification channel used by UI screens instead of unstyled Toasts. */
    fun notifyUser(message: String) { report(message) }

    // ── Remote POS Settings & In-App APK Updates ──
    // Declared above init {} so eager collectors cannot observe uninitialized fields on SignedIn.
    val storeSettings: StateFlow<StoreSettings> = repository.storeSettings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = StoreSettings()
    )

    private val _availableRelease = MutableStateFlow<AppRelease?>(null)
    val availableRelease: StateFlow<AppRelease?> = _availableRelease.asStateFlow()

    private val _showUpdateDialog = MutableStateFlow(false)
    val showUpdateDialog: StateFlow<Boolean> = _showUpdateDialog.asStateFlow()

    private val _updateState = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val updateState: StateFlow<AppUpdateState> = _updateState.asStateFlow()

    private var dismissedVersionCode: Int? = null

    init {
        // Forward repository read/sync errors so silent data loss becomes visible.
        viewModelScope.launch { repository.errors.collect { report(it) } }
        // Clean up any leftover installer APKs from previous updates.
        repository.appUpdateManager.cleanOldApks()
        // Auto-check for updates on sign-in and whenever a new release row is published.
        viewModelScope.launch {
            var checkedForSession = false
            repository.authManager.state.collect { state ->
                if (state is AuthState.SignedIn) {
                    if (!checkedForSession && repository.networkMonitor.isOnline.value) {
                        checkedForSession = true
                        checkForAppUpdate(manual = false)
                    }
                } else {
                    checkedForSession = false
                }
            }
        }
        viewModelScope.launch {
            repository.latestReleaseChanges.collect {
                if (repository.authManager.state.value is AuthState.SignedIn && repository.networkMonitor.isOnline.value) {
                    checkForAppUpdate(manual = false)
                }
            }
        }
    }

    fun checkForAppUpdate(manual: Boolean = false) {
        if (_updateState.value is AppUpdateState.Downloading) return
        viewModelScope.launch {
            if (manual) {
                _updateState.value = AppUpdateState.Checking
            }
            val latest = repository.fetchLatestAppRelease()
            if (latest != null && latest.versionCode > BuildConfig.VERSION_CODE) {
                _availableRelease.value = latest
                val isMandatory = latest.isMandatory || BuildConfig.VERSION_CODE < latest.minSupportedVersionCode
                if (manual || isMandatory || dismissedVersionCode != latest.versionCode) {
                    _updateState.value = AppUpdateState.Idle
                    _showUpdateDialog.value = true
                }
            } else {
                _updateState.value = AppUpdateState.Idle
                if (manual) {
                    report("You're on the latest version (v${BuildConfig.VERSION_NAME}, build ${BuildConfig.VERSION_CODE}).")
                }
            }
        }
    }

    fun startAppUpdate() {
        val release = _availableRelease.value ?: return
        if (_updateState.value is AppUpdateState.Downloading) return
        if (pendingSyncCount.value > 0) {
            report("Please sync your pending records before updating.")
            return
        }
        viewModelScope.launch {
            _updateState.value = AppUpdateState.Downloading(0f)
            try {
                val signedUrl = repository.createSignedReleaseUrl(release.storagePath)
                val apkFile = repository.appUpdateManager.downloadAndVerify(signedUrl, release) { progress ->
                    _updateState.value = AppUpdateState.Downloading(progress)
                }
                if (repository.appUpdateManager.canRequestPackageInstalls()) {
                    _updateState.value = AppUpdateState.ReadyToInstall(apkFile)
                    repository.appUpdateManager.launchInstaller(apkFile)
                } else {
                    _updateState.value = AppUpdateState.NeedsPermission(apkFile)
                }
            } catch (e: Exception) {
                _updateState.value = AppUpdateState.Error(
                    e.message ?: "Failed to download update. Please try again."
                )
            }
        }
    }

    fun installDownloadedApk() {
        val file = when (val st = _updateState.value) {
            is AppUpdateState.ReadyToInstall -> st.file
            is AppUpdateState.NeedsPermission -> st.file
            else -> return
        }
        if (pendingSyncCount.value > 0) {
            report("Please sync your pending records before installing.")
            return
        }
        if (!repository.appUpdateManager.canRequestPackageInstalls()) {
            _updateState.value = AppUpdateState.NeedsPermission(file)
            openInstallPermissionSettings()
            return
        }
        try {
            _updateState.value = AppUpdateState.ReadyToInstall(file)
            repository.appUpdateManager.launchInstaller(file)
        } catch (e: Exception) {
            _updateState.value = AppUpdateState.Error(
                e.message ?: "Could not open installer."
            )
        }
    }

    fun openInstallPermissionSettings() {
        try {
            repository.appUpdateManager.createInstallPermissionIntent()
        } catch (_: Exception) {
            report("Open Android Settings → Apps → Special app access → Install unknown apps.")
        }
    }

    fun getInstallPermissionIntent() = repository.appUpdateManager.createInstallPermissionIntent()

    fun dismissUpdateDialog() {
        val release = _availableRelease.value
        val isMandatory = release != null && (release.isMandatory || BuildConfig.VERSION_CODE < release.minSupportedVersionCode)
        if (!isMandatory && _updateState.value !is AppUpdateState.Downloading) {
            dismissedVersionCode = release?.versionCode
            _showUpdateDialog.value = false
        }
    }

    // ── Offline / sync state exposed to the UI ──
    val isOnline: StateFlow<Boolean> = repository.networkMonitor.isOnline
    val pendingSyncCount: StateFlow<Int> = repository.pendingSyncCount
    val isOfflineSyncing: StateFlow<Boolean> = repository.isOfflineSyncing
    val lastDataError: StateFlow<String?> = repository.lastDataError

    val isCatalogLoading: StateFlow<Boolean> = combine(
        repository.loadedTables,
        repository.lastDataError
    ) { tables, error ->
        "products" !in tables && error == null
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val isTransactionsLoading: StateFlow<Boolean> = combine(
        repository.loadedTables,
        repository.lastDataError
    ) { tables, error ->
        "transactions" !in tables && error == null
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val isCashLogLoading: StateFlow<Boolean> = combine(
        repository.loadedTables,
        repository.lastDataError
    ) { tables, error ->
        "cash_outs" !in tables && error == null
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun retryLoadData() = repository.retryRefresh()

    fun clearDataError() = repository.clearDataError()

    /** Manually trigger a sync of all pending offline records (sales, cash-outs, borrows). */
    fun syncNow() {
        viewModelScope.launch {
            try {
                val total = repository.syncAllNow()
                if (total > 0) report("$total pending record(s) synced to cloud.")
            } catch (e: Exception) {
                report("Sync failed: ${e.message ?: ""}".trim())
            }
        }
    }

    /** Re-send ALL Supabase transactions to Google Sheets (recovery). */
    fun resyncToSheets() {
        if (_isResyncingSheets.value) return // guard: prevent double-tap
        _isResyncingSheets.value = true
        viewModelScope.launch {
            try {
                report("Resyncing all transactions to Google Sheets…")
                val count = repository.resyncAllToSheets()
                report("$count transaction(s) sent to Sheets.")
            } catch (e: Exception) {
                report("Sheets resync failed: ${e.message ?: ""}".trim())
            } finally {
                _isResyncingSheets.value = false
            }
        }
    }

    // ── Processing guards — prevent duplicate submissions ──
    private val _isResyncingSheets = MutableStateFlow(false)
    val isResyncingSheets: StateFlow<Boolean> = _isResyncingSheets.asStateFlow()

    private val _isProcessingTransaction = MutableStateFlow(false)
    val isProcessingTransaction: StateFlow<Boolean> = _isProcessingTransaction.asStateFlow()

    private val _isSavingProduct = MutableStateFlow(false)
    val isSavingProduct: StateFlow<Boolean> = _isSavingProduct.asStateFlow()

    private val _isBulkUpdatingStock = MutableStateFlow(false)
    val isBulkUpdatingStock: StateFlow<Boolean> = _isBulkUpdatingStock.asStateFlow()

    private val _isSavingCashOut = MutableStateFlow(false)
    val isSavingCashOut: StateFlow<Boolean> = _isSavingCashOut.asStateFlow()

    private val _isSavingBorrow = MutableStateFlow(false)
    val isSavingBorrow: StateFlow<Boolean> = _isSavingBorrow.asStateFlow()

    private val _isSavingOperationalExpense = MutableStateFlow(false)
    val isSavingOperationalExpense: StateFlow<Boolean> = _isSavingOperationalExpense.asStateFlow()

    // UI State Flows from Repository
    val products = repository.products.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    /** POS-visible products only (hidden items remain in Admin Inventory). */
    val posProducts = repository.products.map { list ->
        list.filter { it.isActive }
            .sortedWith(compareBy<Product> { it.sortOrder }.thenBy { it.name.lowercase(Locale.ROOT) }.thenBy { it.id })
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val categories = combine(repository.categories, repository.products) { cats, prods ->
        val usedCategoryNames = prods.mapTo(HashSet(prods.size)) { it.category }
        cats.filter { it.name in usedCategoryNames }
            .sortedWith(compareBy<Category> { it.sortOrder }.thenBy { it.name.lowercase(Locale.ROOT) })
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    /** POS-visible categories only, sorted by web-configured sort_order. */
    val posCategories = combine(repository.categories, posProducts) { cats, prods ->
        val usedCategoryNames = prods.mapTo(HashSet(prods.size)) { it.category }
        cats.filter { it.isActive && it.name in usedCategoryNames }
            .sortedWith(compareBy<Category> { it.sortOrder }.thenBy { it.name.lowercase(Locale.ROOT) })
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val variations = repository.variations.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val transactions = repository.transactions.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val allTransactionItems = repository.allTransactionItems.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val cashOutEntries = repository.cashOutEntries.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val borrowEntries = repository.borrowEntries.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val operationalExpenses = repository.operationalExpenses.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    // ── Auth / Session (Supabase Auth email + password; role comes from public.profiles) ──
    val authState: StateFlow<AuthState> = repository.authManager.state

    val currentRole: StateFlow<Role?> = authState.map { (it as? AuthState.SignedIn)?.role }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    val currentCashierName: StateFlow<String?> = authState.map { (it as? AuthState.SignedIn)?.displayName }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    /**
     * Signs in with the account created in Supabase Auth. The role is decided by the
     * server-side profiles row and enforced there by RLS; the app does not choose it.
     */
    fun login(identifier: String, password: String, onResult: (Boolean, String?) -> Unit) {
        viewModelScope.launch {
            try {
                repository.authManager.signIn(identifier, password)
                navigateTo("HOME")
                onResult(true, null)
            } catch (e: Exception) {
                onResult(false, friendlyAuthError(e))
            }
        }
    }

    fun logout() {
        viewModelScope.launch {
            repository.authManager.signOut()
            // Clear transient UI state so it doesn't leak into whoever logs in next on this device.
            _cartItems.value = emptyList()
            _editingProduct.value = null
            clearHistoryFilters()
            _cashLogDateFilter.value = null
            _operationalHorizon.value = TimeHorizon.ALL
            _operationalCustomStartDate.value = null
            _operationalCustomEndDate.value = null
        }
    }

    /** Change the signed-in account's own password (min 8 chars; enforced by Supabase too). */
    fun changePassword(newPassword: String, onResult: (Boolean, String?) -> Unit) {
        viewModelScope.launch {
            try {
                repository.authManager.changePassword(newPassword)
                onResult(true, null)
            } catch (e: Exception) {
                onResult(false, e.message ?: "Couldn't change password. Try again.")
            }
        }
    }

    private fun friendlyAuthError(e: Exception): String {
        val raw = e.message.orEmpty()
        return when {
            raw.contains("Invalid login credentials", ignoreCase = true) ->
                "Incorrect username/email or password."
            raw.contains("User is banned", ignoreCase = true) ->
                "This account has been disabled by the store owner."
            raw.contains("Email not confirmed", ignoreCase = true) ->
                "Email not confirmed. Ask the owner to confirm the account in Supabase."
            raw.contains("Invalid API key", ignoreCase = true) ->
                "Supabase isn't configured correctly (invalid API key)."
            e is IOException || raw.contains("timeout", ignoreCase = true) ||
                raw.contains("unable to resolve host", ignoreCase = true) ||
                raw.contains("Failed to connect", ignoreCase = true) ->
                "Couldn't reach Supabase. Check your internet connection and try again."
            raw.isBlank() -> "Sign-in failed. Try again."
            else -> raw
        }
    }

    // Active Shopping Cart State
    private val _cartItems = MutableStateFlow<List<CartItem>>(emptyList())
    val cartItems: StateFlow<List<CartItem>> = _cartItems.asStateFlow()

    // POS Screen Filtering & Searching
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedCategory = MutableStateFlow<String?>(null)
    val selectedCategory: StateFlow<String?> = _selectedCategory.asStateFlow()

    // Screen navigation flow
    private val _currentScreen = MutableStateFlow("HOME")
    val currentScreen: StateFlow<String> = _currentScreen.asStateFlow()

    // Selected product for variation selection overlay
    private val _selectedProductForVariations = MutableStateFlow<Product?>(null)
    val selectedProductForVariations: StateFlow<Product?> = _selectedProductForVariations.asStateFlow()

    // Filter states for Transaction History
    private val _historyHorizon = MutableStateFlow(TimeHorizon.ALL)
    val historyHorizon: StateFlow<TimeHorizon> = _historyHorizon.asStateFlow()

    private val _historyStartDateFilter = MutableStateFlow<String?>(null) // Format: "yyyy-MM-dd" or null
    val historyStartDateFilter: StateFlow<String?> = _historyStartDateFilter.asStateFlow()

    private val _historyEndDateFilter = MutableStateFlow<String?>(null) // Format: "yyyy-MM-dd" or null
    val historyEndDateFilter: StateFlow<String?> = _historyEndDateFilter.asStateFlow()

    val historyDateFilter: StateFlow<String?> = _historyStartDateFilter.asStateFlow()

    private val _historyStatusFilter = MutableStateFlow<String?>(null) // "PAID", "UNPAID", or null
    val historyStatusFilter: StateFlow<String?> = _historyStatusFilter.asStateFlow()

    private val _historyCustomerFilter = MutableStateFlow<String?>(null) // Customer name or null
    val historyCustomerFilter: StateFlow<String?> = _historyCustomerFilter.asStateFlow()

    // Filter state for the Cash Log
    private val _cashLogDateFilter = MutableStateFlow<String?>(null) // Format: "yyyy-MM-dd" or null
    val cashLogDateFilter: StateFlow<String?> = _cashLogDateFilter.asStateFlow()

    fun setCashLogDateFilter(date: String?) { _cashLogDateFilter.value = date }

    // Dashboard Time Horizon state
    private val _dashboardHorizon = MutableStateFlow(TimeHorizon.DAY)
    val dashboardHorizon: StateFlow<TimeHorizon> = _dashboardHorizon.asStateFlow()

    private val _customDashboardStartDate = MutableStateFlow<String?>(null)
    val customDashboardStartDate: StateFlow<String?> = _customDashboardStartDate.asStateFlow()

    private val _customDashboardEndDate = MutableStateFlow<String?>(null)
    val customDashboardEndDate: StateFlow<String?> = _customDashboardEndDate.asStateFlow()

    val customDashboardDate: StateFlow<String?> = _customDashboardStartDate.asStateFlow()

    fun setDashboardHorizon(horizon: TimeHorizon, startDate: String? = null, endDate: String? = null) {
        _dashboardHorizon.value = horizon
        _customDashboardStartDate.value = startDate
        _customDashboardEndDate.value = endDate ?: startDate
        when (horizon) {
            TimeHorizon.DAY -> _chartPeriod.value = "DAY"
            TimeHorizon.WEEK -> _chartPeriod.value = "7D"
            TimeHorizon.THIRTY_DAYS -> _chartPeriod.value = "30D"
            TimeHorizon.MTD -> _chartPeriod.value = "MTD"
            else -> {}
        }
    }

    // Store Operational Time Horizon & Date Filter state
    private val _operationalHorizon = MutableStateFlow(TimeHorizon.ALL)
    val operationalHorizon: StateFlow<TimeHorizon> = _operationalHorizon.asStateFlow()

    private val _operationalCustomStartDate = MutableStateFlow<String?>(null)
    val operationalCustomStartDate: StateFlow<String?> = _operationalCustomStartDate.asStateFlow()

    private val _operationalCustomEndDate = MutableStateFlow<String?>(null)
    val operationalCustomEndDate: StateFlow<String?> = _operationalCustomEndDate.asStateFlow()

    fun setOperationalFilter(horizon: TimeHorizon, startDate: String? = null, endDate: String? = null) {
        _operationalHorizon.value = horizon
        _operationalCustomStartDate.value = startDate
        _operationalCustomEndDate.value = endDate ?: startDate
    }

    // Product form state (for adding/editing products)
    private val _editingProduct = MutableStateFlow<Product?>(null)
    val editingProduct: StateFlow<Product?> = _editingProduct.asStateFlow()

    // Search and filtering implementation
    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun selectCategory(category: String?) {
        _selectedCategory.value = category
    }

    fun navigateTo(screen: String) {
        _currentScreen.value = screen
    }

    fun selectProductForVariations(product: Product?) {
        _selectedProductForVariations.value = product
    }

    // Cart Management (atomic MutableStateFlow.update)
    fun addToCart(
        product: Product,
        variation: ProductVariation,
        quantity: Double,
        customPrice: Double? = null
    ) {
        _cartItems.update { current ->
            val index = current.indexOfFirst {
                it.product.id == product.id && it.variation.id == variation.id && it.customPrice == customPrice
            }
            if (index != -1) {
                current.toMutableList().apply {
                    this[index] = this[index].copy(quantity = this[index].quantity + quantity)
                }
            } else {
                current + CartItem(product, variation, quantity, customPrice)
            }
        }
    }

    fun updateCartItemQuantity(item: CartItem, newQuantity: Double) {
        if (newQuantity <= 0.0) {
            removeCartItem(item)
            return
        }
        _cartItems.update { current ->
            val index = current.indexOfFirst { it == item }
            if (index == -1) current
            else current.toMutableList().apply { this[index] = this[index].copy(quantity = newQuantity) }
        }
    }

    fun updateCartItemPrice(item: CartItem, newPrice: Double?) {
        _cartItems.update { current ->
            val index = current.indexOfFirst { it == item }
            if (index == -1) current
            else current.toMutableList().apply { this[index] = this[index].copy(customPrice = newPrice) }
        }
    }

    fun removeCartItem(item: CartItem) {
        _cartItems.update { current -> current.filterNot { it == item } }
    }

    fun updateCartQuantity(product: Product, variation: ProductVariation, quantity: Double) {
        if (quantity <= 0.0) {
            removeFromCart(product, variation)
            return
        }
        _cartItems.update { current ->
            val index = current.indexOfFirst { it.product.id == product.id && it.variation.id == variation.id }
            if (index == -1) current
            else current.toMutableList().apply { this[index] = this[index].copy(quantity = quantity) }
        }
    }

    fun removeFromCart(product: Product, variation: ProductVariation) {
        _cartItems.update { current ->
            current.filterNot { it.product.id == product.id && it.variation.id == variation.id }
        }
    }

    fun clearCart() {
        _cartItems.update { emptyList() }
    }

    // Process payment and finalize transaction
    fun finalizeTransaction(status: String, customerName: String?, onSuccess: () -> Unit) {
        if (_isProcessingTransaction.value) return // guard: prevent double-tap
        _isProcessingTransaction.value = true
        viewModelScope.launch {
            try {
                val items = _cartItems.value
                if (items.isEmpty()) return@launch

                val subtotal = items.sumOf { it.lineTotal }.roundToCentavos()
                val tax = 0.0
                val discount = 0.0
                val total = subtotal.roundToCentavos()

                val record = TransactionRecord(
                    customerName = if (status == "UNPAID") customerName else null,
                    status = status,
                    subtotal = subtotal,
                    tax = tax,
                    discount = discount,
                    totalAmount = total
                )

                val transactionItems = items.map { cartItem ->
                    TransactionItem(
                        transactionId = 0, // will be replaced in repository
                        productId = cartItem.product.id,
                        productName = cartItem.product.name,
                        variationName = if (cartItem.customPrice != null) "${cartItem.variation.name} (Custom)" else cartItem.variation.name,
                        price = cartItem.unitPrice.roundToCentavos(),
                        quantity = cartItem.quantity,
                        multiplier = cartItem.variation.multiplier
                    )
                }

                val enforceStock = storeSettings.value.stockEnforcementMode != "WARN"
                repository.processTransaction(record, transactionItems, enforceStock = enforceStock)
                clearCart()
                onSuccess()
            } catch (e: Exception) {
                report("Failed to save sale — nothing was recorded. ${e.message ?: ""}".trim())
            } finally {
                _isProcessingTransaction.value = false
            }
        }
    }

    // Product Management
    fun uploadProductImage(
        jpegBytes: ByteArray,
        onResult: (publicUrl: String?, errorMessage: String?) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val url = repository.uploadProductImage(jpegBytes)
                onResult(url, null)
            } catch (e: Exception) {
                onResult(null, e.message ?: "Upload failed")
            }
        }
    }

    fun saveProduct(
        id: Int,
        name: String,
        category: String,
        supplyCount: Double? = null,
        originalSupplyCount: Double? = null,
        imageUri: String? = null,
        variationsList: List<ProductVariation>,
        onSuccess: () -> Unit
    ) {
        if (_isSavingProduct.value) return // guard: prevent double-tap
        _isSavingProduct.value = true
        viewModelScope.launch {
            try {
                val product = Product(
                    id = id,
                    name = name,
                    category = category,
                    supplyCount = supplyCount,
                    imageUri = imageUri
                )
                if (id == 0) {
                    repository.insertProduct(product, variationsList)
                } else {
                    // Pass the stock shown when the form opened so the database can apply
                    // the delta instead of overwriting sales made while the form was open.
                    repository.updateProduct(product, variationsList, originalSupplyCount)
                }
                onSuccess()
            } catch (e: Exception) {
                report("Failed to save product. ${e.message ?: ""}".trim())
            } finally {
                _isSavingProduct.value = false
            }
        }
    }

    fun deleteProduct(product: Product) {
        viewModelScope.launch {
            try {
                repository.deleteProduct(product)
            } catch (e: Exception) {
                report("Failed to delete product. ${e.message ?: ""}".trim())
            }
        }
    }

    fun bulkUpdateProductStock(
        productIds: List<Int>,
        mode: BulkStockMode,
        amount: Double? = null,
        onSuccess: (updatedCount: Int) -> Unit
    ) {
        if (_isBulkUpdatingStock.value || productIds.isEmpty()) return
        _isBulkUpdatingStock.value = true
        viewModelScope.launch {
            try {
                val updated = repository.bulkUpdateProductStock(productIds, mode, amount)
                onSuccess(updated)
            } catch (e: Exception) {
                val raw = e.message.orEmpty()
                val msg = when {
                    raw.contains("bulk_update_product_stock", ignoreCase = true) ->
                        "Bulk stock database update is not installed yet. Run the latest Supabase SQL migration first."
                    raw.contains("not_authorized", ignoreCase = true) ->
                        "Only admins can bulk-update inventory stock."
                    else -> "Failed to update stock. $raw".trim()
                }
                report(msg)
            } finally {
                _isBulkUpdatingStock.value = false
            }
        }
    }

    fun startEditingProduct(product: Product?) {
        _editingProduct.value = product
    }

    // Category Management
    fun addCategory(name: String) {
        viewModelScope.launch {
            try {
                repository.insertCategory(Category(name = name))
            } catch (e: Exception) {
                report("Failed to add category. ${e.message ?: ""}".trim())
            }
        }
    }

    fun deleteCategory(category: Category, onBlocked: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                val deleted = repository.deleteCategory(category)
                if (!deleted) {
                    onBlocked()
                }
            } catch (e: Exception) {
                report("Failed to delete category. ${e.message ?: ""}".trim())
            }
        }
    }

    // Mark an unpaid transaction as paid
    fun markTransactionAsPaid(transactionId: Int) {
        viewModelScope.launch {
            try {
                repository.markTransactionAsPaid(transactionId)
            } catch (e: Exception) {
                report("Failed to mark as paid. ${e.message ?: ""}".trim())
            }
        }
    }

    // Void a transaction and restore stock
    fun voidTransaction(transaction: TransactionRecord) {
        viewModelScope.launch {
            try {
                repository.voidTransaction(transaction)
            } catch (e: Exception) {
                report("Failed to void transaction. ${e.message ?: ""}".trim())
            }
        }
    }

    // Delete transaction WITH stock restoration
    fun deleteTransactionWithStockRestore(transaction: TransactionRecord) {
        viewModelScope.launch {
            try {
                repository.deleteTransactionWithStockRestore(transaction)
            } catch (e: Exception) {
                report("Failed to delete transaction. ${e.message ?: ""}".trim())
            }
        }
    }

    fun deleteTransaction(transaction: TransactionRecord) {
        deleteTransactionWithStockRestore(transaction)
    }

    // Get customer name suggestions for autocomplete
    private val _customerSuggestions = MutableStateFlow<List<String>>(emptyList())
    val customerSuggestions: StateFlow<List<String>> = _customerSuggestions.asStateFlow()

    fun loadCustomerSuggestions() {
        viewModelScope.launch {
            try {
                _customerSuggestions.value = repository.getUnpaidCustomerNames()
            } catch (e: Exception) {
                report("Couldn't load customer suggestions. ${e.message ?: ""}".trim())
            }
        }
    }

    // ── Cash-Out Log ──
    fun addCashOutEntry(cashierName: String, amount: Double, note: String?, onSuccess: () -> Unit) {
        if (_isSavingCashOut.value) return
        _isSavingCashOut.value = true
        viewModelScope.launch {
            try {
                repository.addCashOutEntry(
                    CashOutEntry(cashierName = cashierName, amount = amount, note = note)
                )
                onSuccess()
            } catch (e: Exception) {
                report("Failed to log cash out. ${e.message ?: ""}".trim())
            } finally {
                _isSavingCashOut.value = false
            }
        }
    }

    fun updateCashOutEntry(entry: CashOutEntry, newAmount: Double, newNote: String?, onSuccess: () -> Unit) {
        if (_isSavingCashOut.value) return
        _isSavingCashOut.value = true
        viewModelScope.launch {
            try {
                repository.updateCashOutEntry(entry.copy(amount = newAmount, note = newNote))
                onSuccess()
            } catch (e: Exception) {
                report("Failed to update cash-out entry. ${e.message ?: ""}".trim())
            } finally {
                _isSavingCashOut.value = false
            }
        }
    }

    fun deleteCashOutEntry(entry: CashOutEntry) {
        viewModelScope.launch {
            try {
                repository.deleteCashOutEntry(entry)
            } catch (e: Exception) {
                report("Failed to delete cash-out entry. ${e.message ?: ""}".trim())
            }
        }
    }

    // ── Family Borrowing Log ──
    fun addBorrowEntry(borrowerName: String, amount: Double, note: String?, onSuccess: () -> Unit) {
        if (_isSavingBorrow.value) return
        _isSavingBorrow.value = true
        viewModelScope.launch {
            try {
                repository.addBorrowEntry(
                    BorrowEntry(borrowerName = borrowerName, amount = amount, note = note)
                )
                onSuccess()
            } catch (e: Exception) {
                report("Failed to log borrow. ${e.message ?: ""}".trim())
            } finally {
                _isSavingBorrow.value = false
            }
        }
    }

    fun updateBorrowEntry(entry: BorrowEntry, newAmount: Double, newNote: String?, onSuccess: () -> Unit) {
        if (_isSavingBorrow.value) return
        _isSavingBorrow.value = true
        viewModelScope.launch {
            try {
                repository.updateBorrowEntry(entry.copy(amount = newAmount, note = newNote))
                onSuccess()
            } catch (e: Exception) {
                report("Failed to update borrow entry. ${e.message ?: ""}".trim())
            } finally {
                _isSavingBorrow.value = false
            }
        }
    }

    fun markBorrowReturned(entry: BorrowEntry) {
        viewModelScope.launch {
            try {
                repository.markBorrowReturned(entry.id)
            } catch (e: Exception) {
                report("Failed to mark borrow as returned. ${e.message ?: ""}".trim())
            }
        }
    }

    fun deleteBorrowEntry(entry: BorrowEntry) {
        viewModelScope.launch {
            try {
                repository.deleteBorrowEntry(entry)
            } catch (e: Exception) {
                report("Failed to delete borrow entry. ${e.message ?: ""}".trim())
            }
        }
    }

    // ── Store Operational Expenses Log & Delivery Cycles ──
    fun addOperationalExpense(title: String, amount: Double, note: String?, timestamp: Long = System.currentTimeMillis(), onSuccess: () -> Unit) {
        if (_isSavingOperationalExpense.value) return
        _isSavingOperationalExpense.value = true
        viewModelScope.launch {
            try {
                repository.addOperationalExpense(
                    OperationalExpense(title = title, amount = amount, note = note, timestamp = timestamp)
                )
                onSuccess()
            } catch (e: Exception) {
                report("Failed to log operational expense. ${e.message ?: ""}".trim())
            } finally {
                _isSavingOperationalExpense.value = false
            }
        }
    }

    fun updateOperationalExpense(entry: OperationalExpense, newTitle: String, newAmount: Double, newNote: String?, newTimestamp: Long = entry.timestamp, onSuccess: () -> Unit) {
        if (_isSavingOperationalExpense.value) return
        _isSavingOperationalExpense.value = true
        viewModelScope.launch {
            try {
                repository.updateOperationalExpense(
                    entry.copy(title = newTitle, amount = newAmount, note = newNote, timestamp = newTimestamp)
                )
                onSuccess()
            } catch (e: Exception) {
                report("Failed to update operational expense. ${e.message ?: ""}".trim())
            } finally {
                _isSavingOperationalExpense.value = false
            }
        }
    }

    fun deleteOperationalExpense(entry: OperationalExpense) {
        viewModelScope.launch {
            try {
                repository.deleteOperationalExpense(entry)
            } catch (e: Exception) {
                report("Failed to delete operational expense. ${e.message ?: ""}".trim())
            }
        }
    }

    // ── Settings: Clear all Supabase business data ──
    private val _isClearingData = MutableStateFlow(false)
    val isClearingData: StateFlow<Boolean> = _isClearingData.asStateFlow()

    fun clearAllData(onResult: (deletedCount: Int) -> Unit) {
        if (_isClearingData.value) return
        _isClearingData.value = true
        viewModelScope.launch {
            try {
                val count = repository.clearAllData()
                onResult(count)
            } catch (e: Exception) {
                report("Failed to clear data. ${e.message ?: ""}".trim())
            } finally {
                _isClearingData.value = false
            }
        }
    }

    // ── Settings: Sync data (health check) ──
    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    fun syncData(onResult: (totalRecords: Int) -> Unit) {
        if (_isSyncing.value) return
        _isSyncing.value = true
        viewModelScope.launch {
            try {
                val total = repository.countAllRecords()
                onResult(total)
            } catch (e: Exception) {
                report("Sync check failed. ${e.message ?: ""}".trim())
            } finally {
                _isSyncing.value = false
            }
        }
    }

    // Transaction History Filter Actions
    fun setHistoryHorizon(horizon: TimeHorizon) {
        _historyHorizon.value = horizon
        if (horizon != TimeHorizon.CUSTOM) {
            _historyStartDateFilter.value = null
            _historyEndDateFilter.value = null
        }
    }

    fun setHistoryFilters(
        startDate: String?,
        endDate: String? = null,
        status: String? = null,
        customer: String? = null,
        horizon: TimeHorizon? = null
    ) {
        _historyStartDateFilter.value = startDate
        _historyEndDateFilter.value = endDate ?: startDate
        _historyStatusFilter.value = status
        _historyCustomerFilter.value = customer
        if (horizon != null) {
            _historyHorizon.value = horizon
        } else if (startDate != null) {
            _historyHorizon.value = TimeHorizon.CUSTOM
        }
    }

    fun clearHistoryFilters() {
        _historyHorizon.value = TimeHorizon.ALL
        _historyStartDateFilter.value = null
        _historyEndDateFilter.value = null
        _historyStatusFilter.value = null
        _historyCustomerFilter.value = null
    }

    // Dashboard Calculations & State Selectors (Dynamic)
    val dashboardStats = transactions.map { txList ->
        val sdf = shopDateFormat("yyyy-MM-dd")
        val reusableDate = Date()
        val todayStr = sdf.format(reusableDate)

        var totalSalesToday = 0.0
        var paidToday = 0.0
        var unpaidToday = 0.0
        var salesCount = 0
        for (tx in txList) {
            if (tx.status == "VOIDED") continue
            reusableDate.time = tx.timestamp
            if (sdf.format(reusableDate) != todayStr) continue
            totalSalesToday += tx.totalAmount
            if (tx.status == "PAID") paidToday += tx.totalAmount
            else if (tx.status == "UNPAID") unpaidToday += tx.totalAmount
            salesCount++
        }
        val avgTicketSize = if (salesCount > 0) totalSalesToday / salesCount else 0.0

        DashboardStats(
            totalSalesToday = totalSalesToday,
            paidToday = paidToday,
            unpaidToday = unpaidToday,
            salesCount = salesCount,
            avgTicketSize = avgTicketSize
        )
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DashboardStats()
    )

    // Dynamic Dashboard Stats reacting to selected TimeHorizon and date range
    val dashboardRangeStats = combine(
        transactions,
        cashOutEntries,
        _dashboardHorizon,
        _customDashboardStartDate,
        _customDashboardEndDate
    ) { txList, expenseList, horizon, startDate, endDate ->
        val boundary = getTimeHorizonBoundary(horizon, startDate, endDate)
        val isAll = horizon == TimeHorizon.ALL
        val start = boundary.startTimestamp
        val end = boundary.endTimestamp

        var totalSales = 0.0
        var paid = 0.0
        var unpaid = 0.0
        var count = 0
        for (tx in txList) {
            if (tx.status == "VOIDED") continue
            if (!isAll && tx.timestamp !in start..end) continue
            totalSales += tx.totalAmount
            if (tx.status == "PAID") paid += tx.totalAmount
            else if (tx.status == "UNPAID") unpaid += tx.totalAmount
            count++
        }

        var expenses = 0.0
        for (entry in expenseList) {
            if (isAll || entry.timestamp in start..end) {
                expenses += entry.amount
            }
        }

        RangeSalesStats(
            horizon = horizon,
            rangeLabel = boundary.displayLabel,
            totalSales = totalSales,
            paidAmount = paid,
            unpaidAmount = unpaid,
            salesCount = count,
            expenseTotal = expenses,
            netAmount = totalSales - expenses
        )
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = RangeSalesStats()
    )

    // Today's total employee expenses
    val todayExpenseTotal = cashOutEntries.map { entries ->
        val sdf = shopDateFormat("yyyy-MM-dd")
        val reusableDate = Date()
        val todayStr = sdf.format(reusableDate)
        var total = 0.0
        for (entry in entries) {
            reusableDate.time = entry.timestamp
            if (sdf.format(reusableDate) == todayStr) {
                total += entry.amount
            }
        }
        total
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = 0.0
    )

    // Outstanding-borrow summary
    val borrowStats = borrowEntries.map { entries ->
        val outstanding = entries.filter { it.returnedTimestamp == null }
        BorrowStats(
            totalOutstanding = outstanding.sumOf { it.amount },
            outstandingCount = outstanding.size,
            oldestDays = outstanding.maxOfOrNull {
                ((System.currentTimeMillis() - it.timestamp) / (1000 * 60 * 60 * 24)).toInt()
            } ?: 0
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = BorrowStats()
    )

    // Chart period filter
    private val _chartPeriod = MutableStateFlow("7D")
    val chartPeriod: StateFlow<String> = _chartPeriod.asStateFlow()

    fun setChartPeriod(period: String) { 
        _chartPeriod.value = period
        when (period) {
            "DAY", "1D" -> _dashboardHorizon.value = TimeHorizon.DAY
            "7D", "WEEK" -> _dashboardHorizon.value = TimeHorizon.WEEK
            "30D" -> _dashboardHorizon.value = TimeHorizon.THIRTY_DAYS
            "MTD", "1M" -> _dashboardHorizon.value = TimeHorizon.MTD
            else -> {}
        }
    }

    // Chart data — reacts to period filter for weekly / monthly / yearly views
    // Aggregates transactions in a single pass on Dispatchers.Default to avoid O(buckets * N) formatting.
    val salesChartData = combine(transactions, _chartPeriod) { txList, period ->
        val sdf = shopDateFormat("yyyy-MM-dd")
        val cal = shopCalendar()
        val nowMs = System.currentTimeMillis()
        val reusableDate = Date(nowMs)
        val items = ArrayList<ChartDataPoint>(32)

        when (period) {
            "DAY", "1D" -> {
                val todayStr = sdf.format(reusableDate)
                val hourFmt = shopDateFormat("h a")
                val hourSlots = intArrayOf(6, 8, 10, 12, 14, 16, 18, 20)
                val slotTotals = DoubleArray(hourSlots.size)
                for (tx in txList) {
                    if (tx.status == "VOIDED") continue
                    reusableDate.time = tx.timestamp
                    if (sdf.format(reusableDate) != todayStr) continue
                    cal.timeInMillis = tx.timestamp
                    val th = cal.get(Calendar.HOUR_OF_DAY)
                    val slotIdx = when {
                        th < 8 -> 0
                        th >= 20 -> hourSlots.lastIndex
                        else -> (th - 6) / 2
                    }
                    slotTotals[slotIdx] += tx.totalAmount
                }
                for (i in hourSlots.indices) {
                    cal.timeInMillis = nowMs
                    cal.set(Calendar.HOUR_OF_DAY, hourSlots[i])
                    items.add(ChartDataPoint(hourFmt.format(cal.time), slotTotals[i], todayStr))
                }
            }
            "7D" -> {
                val dayFmt = shopDateFormat("EEE")
                val totalsByDay = HashMap<String, Double>()
                for (tx in txList) {
                    if (tx.status == "VOIDED") continue
                    reusableDate.time = tx.timestamp
                    val key = sdf.format(reusableDate)
                    totalsByDay[key] = (totalsByDay[key] ?: 0.0) + tx.totalAmount
                }
                for (i in 6 downTo 0) {
                    cal.timeInMillis = nowMs
                    cal.add(Calendar.DAY_OF_YEAR, -i)
                    val dateStr = sdf.format(cal.time)
                    items.add(ChartDataPoint(dayFmt.format(cal.time), totalsByDay[dateStr] ?: 0.0, dateStr))
                }
            }
            "30D" -> {
                val dayNumFmt = shopDateFormat("d")
                val totalsByDay = HashMap<String, Double>()
                for (tx in txList) {
                    if (tx.status == "VOIDED") continue
                    reusableDate.time = tx.timestamp
                    val key = sdf.format(reusableDate)
                    totalsByDay[key] = (totalsByDay[key] ?: 0.0) + tx.totalAmount
                }
                for (i in 29 downTo 0) {
                    cal.timeInMillis = nowMs
                    cal.add(Calendar.DAY_OF_YEAR, -i)
                    val dateStr = sdf.format(cal.time)
                    items.add(ChartDataPoint(dayNumFmt.format(cal.time), totalsByDay[dateStr] ?: 0.0, dateStr))
                }
            }
            "MTD", "1M" -> {
                val totalsByDay = HashMap<String, Double>()
                for (tx in txList) {
                    if (tx.status == "VOIDED") continue
                    reusableDate.time = tx.timestamp
                    val key = sdf.format(reusableDate)
                    totalsByDay[key] = (totalsByDay[key] ?: 0.0) + tx.totalAmount
                }
                cal.timeInMillis = nowMs
                val currentDay = cal.get(Calendar.DAY_OF_MONTH)
                for (d in 1..currentDay) {
                    cal.timeInMillis = nowMs
                    cal.set(Calendar.DAY_OF_MONTH, d)
                    val dateStr = sdf.format(cal.time)
                    items.add(ChartDataPoint("$d", totalsByDay[dateStr] ?: 0.0, dateStr))
                }
            }
            "1Y" -> {
                val monthNames = arrayOf("Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec")
                cal.timeInMillis = nowMs
                val thisYear = cal.get(Calendar.YEAR)
                val monthTotals = DoubleArray(12)
                for (tx in txList) {
                    if (tx.status == "VOIDED") continue
                    cal.timeInMillis = tx.timestamp
                    if (cal.get(Calendar.YEAR) == thisYear) {
                        monthTotals[cal.get(Calendar.MONTH)] += tx.totalAmount
                    }
                }
                for (m in 0..11) {
                    cal.set(thisYear, m, 1)
                    items.add(ChartDataPoint(monthNames[m], monthTotals[m], sdf.format(cal.time)))
                }
            }
        }
        items
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    // Grouped criteria to cleanly combine with transaction flows without exceeding combine arity limits
    private val _historyFilterCriteria = combine(
        _historyHorizon,
        _historyStartDateFilter,
        _historyEndDateFilter,
        _historyStatusFilter,
        _historyCustomerFilter
    ) { horizon, startDate, endDate, status, customer ->
        HistoryFilterCriteria(horizon, startDate, endDate, status, customer)
    }

    // Filtered transaction history
    val filteredTransactions = combine(
        transactions,
        _historyFilterCriteria
    ) { txList, criteria ->
        val boundary = getTimeHorizonBoundary(criteria.horizon, criteria.startDate, criteria.endDate)
        txList.filter { tx ->
            val matchRange = criteria.horizon == TimeHorizon.ALL || (tx.timestamp in boundary.startTimestamp..boundary.endTimestamp)
            val matchStatus = criteria.status == null || tx.status.equals(criteria.status, ignoreCase = true)
            val matchCustomer = criteria.customer == null || (tx.customerName != null && tx.customerName.contains(criteria.customer, ignoreCase = true))
            matchRange && matchStatus && matchCustomer
        }
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    // Range summary for the currently filtered transactions (total sales, paid, unpaid, order count)
    val historyRangeSummary = combine(
        filteredTransactions,
        _historyFilterCriteria
    ) { txList, criteria ->
        var totalSales = 0.0
        var paidAmount = 0.0
        var unpaidAmount = 0.0
        var count = 0
        for (tx in txList) {
            if (tx.status == "VOIDED") continue
            totalSales += tx.totalAmount
            if (tx.status == "PAID") paidAmount += tx.totalAmount
            else if (tx.status == "UNPAID") unpaidAmount += tx.totalAmount
            count++
        }
        val boundary = getTimeHorizonBoundary(criteria.horizon, criteria.startDate, criteria.endDate)
        RangeSalesSummary(
            totalSales = totalSales,
            paidAmount = paidAmount,
            unpaidAmount = unpaidAmount,
            count = count,
            rangeLabel = boundary.displayLabel
        )
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = RangeSalesSummary()
    )

    // Filtered cash-out log
    val filteredCashOutEntries = combine(cashOutEntries, _cashLogDateFilter) { entries, date ->
        if (date == null) entries
        else {
            val sdf = shopDateFormat("yyyy-MM-dd")
            val reusableDate = Date()
            entries.filter {
                reusableDate.time = it.timestamp
                sdf.format(reusableDate) == date
            }
        }
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    // Unique customer list for unpaid tracking (case-insensitive, trimmed, latest capitalization)
    val unpaidCustomers = transactions.map { txList ->
        val byKey = LinkedHashMap<String, Pair<Long, String>>()
        for (tx in txList) {
            if (tx.status == "UNPAID" && !tx.customerName.isNullOrBlank()) {
                val clean = tx.customerName.trim()
                val key = clean.lowercase(Locale.ROOT)
                val existing = byKey[key]
                if (existing == null || tx.timestamp >= existing.first) {
                    byKey[key] = tx.timestamp to clean
                }
            }
        }
        byKey.values.map { it.second }.sortedBy { it.lowercase(Locale.ROOT) }
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    // Dynamic Store Operational Cycles:
    // Computes capital-recovery cycles per OperationalExpense using FIFO sequential tracking:
    // Expenses are fulfilled in the order they are logged, so an expense continues tracking until
    // 100% covered, and subsequent expenses queue until previous expenses are fulfilled.
    val operationalCycles: StateFlow<List<OperationalCycleSummary>> = combine(
        operationalExpenses,
        transactions,
        cashOutEntries
    ) { opList, txList, cashList ->
        computeOperationalCyclesFifo(opList, txList, cashList)
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    // Capital Recovery Aggregate Rollup:
    // Provides headline metrics across all capital-recovery cycles, distinguishing
    // the single ongoing cycle from closed historical cycles.
    val capitalRecoveryOverview: StateFlow<CapitalRecoveryOverview> = operationalCycles.map { cycles ->
        var netProfit = 0.0
        var activeCycle: OperationalCycleSummary? = null
        var closedDeficitCount = 0
        var closedDeficitTotal = 0.0
        for (cycle in cycles) {
            netProfit += cycle.netBalance
            if (cycle.isActive && activeCycle == null) activeCycle = cycle
            else if (!cycle.isActive && cycle.netBalance < 0.0 && !cycle.isQueued) {
                closedDeficitCount++
                closedDeficitTotal += -cycle.netBalance
            }
        }
        netProfit = netProfit.roundToCentavos()

        CapitalRecoveryOverview(
            totalNetProfit = netProfit,
            isOverallProfitable = netProfit >= 0.0,
            activeCycleOutstanding = activeCycle?.let { if (it.netBalance < 0.0) -it.netBalance else 0.0 }?.roundToCentavos() ?: 0.0,
            activeCycleRecoveryRate = activeCycle?.recoveryRate ?: 100.0,
            historicalUnrecoveredCount = closedDeficitCount,
            historicalUnrecoveredTotal = closedDeficitTotal.roundToCentavos(),
            totalCycles = cycles.size
        )
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = CapitalRecoveryOverview(0.0, true, 0.0, 100.0, 0, 0.0, 0)
    )

    // ── Continuous Store Operational P&L Tracker ──
    // Does NOT reset cycles when a store expense is logged. Aggregates all store expenses, employee expenses,
    // and sales within the selected date horizon/custom range, broken down daily and summarized.
    private val operationalFilterCriteria: Flow<OperationalFilterCriteria> = combine(
        _operationalHorizon,
        _operationalCustomStartDate,
        _operationalCustomEndDate
    ) { horizon, start, end ->
        OperationalFilterCriteria(horizon, start, end)
    }

    val operationalReport: StateFlow<OperationalReportSummary> = combine(
        operationalExpenses,
        transactions,
        cashOutEntries,
        operationalFilterCriteria
    ) { opList, txList, cashList, criteria ->
        val boundary = getTimeHorizonBoundary(criteria.horizon, criteria.startDate, criteria.endDate)
        val start = boundary.startTimestamp
        val end = boundary.endTimestamp
        val rangeLabel = boundary.displayLabel

        val sdfDateKey = shopDateFormat("yyyy-MM-dd")
        val sdfDisplayDate = shopDateFormat("MMM d, yyyy")
        val reusableDate = Date()

        val txByDay = HashMap<String, MutableList<TransactionRecord>>()
        val opByDay = HashMap<String, MutableList<OperationalExpense>>()
        val cashByDay = HashMap<String, MutableList<CashOutEntry>>()
        val periodOpExpenses = ArrayList<OperationalExpense>()
        val activeDates = HashSet<String>()

        var totalSales = 0.0
        var totalOrders = 0
        for (tx in txList) {
            if (tx.status == "VOIDED" || tx.timestamp !in start..end) continue
            totalSales += tx.totalAmount
            totalOrders++
            reusableDate.time = tx.timestamp
            val key = sdfDateKey.format(reusableDate)
            activeDates.add(key)
            txByDay.getOrPut(key) { ArrayList() }.add(tx)
        }

        var totalStoreExpenses = 0.0
        for (op in opList) {
            if (op.timestamp !in start..end) continue
            periodOpExpenses.add(op)
            totalStoreExpenses += op.amount
            reusableDate.time = op.timestamp
            val key = sdfDateKey.format(reusableDate)
            activeDates.add(key)
            opByDay.getOrPut(key) { ArrayList() }.add(op)
        }

        var totalEmployeeExpenses = 0.0
        for (cash in cashList) {
            if (cash.timestamp !in start..end) continue
            totalEmployeeExpenses += cash.amount
            reusableDate.time = cash.timestamp
            val key = sdfDateKey.format(reusableDate)
            activeDates.add(key)
            cashByDay.getOrPut(key) { ArrayList() }.add(cash)
        }

        if (criteria.horizon == TimeHorizon.DAY) {
            reusableDate.time = System.currentTimeMillis()
            activeDates.add(sdfDateKey.format(reusableDate))
        }

        totalSales = totalSales.roundToCentavos()
        totalStoreExpenses = totalStoreExpenses.roundToCentavos()
        totalEmployeeExpenses = totalEmployeeExpenses.roundToCentavos()
        val totalExpenses = (totalStoreExpenses + totalEmployeeExpenses).roundToCentavos()
        val netProfit = (totalSales - totalExpenses).roundToCentavos()
        val isProfitable = netProfit >= 0.0
        val profitMargin = if (totalSales > 0) ((netProfit / totalSales) * 100.0).roundToCentavos() else 0.0
        val recoveryRate = if (totalExpenses > 0) ((totalSales / totalExpenses) * 100.0).roundToCentavos() else 100.0

        val dailyList = activeDates.sortedDescending().map { dateKey ->
            val dayTxs = txByDay[dateKey].orEmpty()
            val dayOp = opByDay[dateKey].orEmpty()
            val dayCash = cashByDay[dateKey].orEmpty()

            val daySales = dayTxs.sumOf { it.totalAmount }.roundToCentavos()
            val dayStoreExp = dayOp.sumOf { it.amount }.roundToCentavos()
            val dayEmpExp = dayCash.sumOf { it.amount }.roundToCentavos()
            val dayTotalExp = (dayStoreExp + dayEmpExp).roundToCentavos()
            val dayNet = (daySales - dayTotalExp).roundToCentavos()

            val sampleTimestamp = dayTxs.firstOrNull()?.timestamp
                ?: dayOp.firstOrNull()?.timestamp
                ?: dayCash.firstOrNull()?.timestamp
                ?: try { sdfDateKey.parse(dateKey)?.time } catch (_: Exception) { null }
                ?: System.currentTimeMillis()

            reusableDate.time = sampleTimestamp
            val displayDate = sdfDisplayDate.format(reusableDate)

            OperationalDailySummary(
                dateString = dateKey,
                displayDate = displayDate,
                timestamp = sampleTimestamp,
                storeExpense = dayStoreExp,
                employeeExpense = dayEmpExp,
                totalExpense = dayTotalExp,
                sales = daySales,
                netProfit = dayNet,
                isProfitable = dayNet >= 0.0,
                orderCount = dayTxs.size,
                storeExpenses = dayOp.sortedByDescending { it.timestamp },
                employeeExpenses = dayCash.sortedByDescending { it.timestamp }
            )
        }

        OperationalReportSummary(
            rangeLabel = rangeLabel,
            totalSales = totalSales,
            totalStoreExpenses = totalStoreExpenses,
            totalEmployeeExpenses = totalEmployeeExpenses,
            totalExpenses = totalExpenses,
            netProfit = netProfit,
            isProfitable = isProfitable,
            profitMargin = profitMargin,
            recoveryRate = recoveryRate,
            totalOrders = totalOrders,
            dailySummaries = dailyList,
            filteredStoreExpenses = periodOpExpenses.sortedByDescending { it.timestamp }
        )
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = OperationalReportSummary()
    )
}

data class OperationalFilterCriteria(
    val horizon: TimeHorizon = TimeHorizon.ALL,
    val startDate: String? = null,
    val endDate: String? = null
)

// Collection-holding lazy-feed models omit @Immutable so Strong Skipping uses O(1) ===
// instead of recursive O(N) .equals() on every recomposition pass.
data class OperationalDailySummary(
    val dateString: String,
    val displayDate: String,
    val timestamp: Long,
    val storeExpense: Double,
    val employeeExpense: Double,
    val totalExpense: Double,
    val sales: Double,
    val netProfit: Double,
    val isProfitable: Boolean,
    val orderCount: Int,
    val storeExpenses: List<OperationalExpense>,
    val employeeExpenses: List<CashOutEntry>
) {
    val status: String get() = when {
        netProfit > 0.0 -> "Profit"
        netProfit == 0.0 && (sales > 0 || totalExpense > 0) -> "Break-Even"
        sales == 0.0 && totalExpense == 0.0 -> "No Activity"
        else -> "Deficit"
    }
}

data class OperationalReportSummary(
    val rangeLabel: String = "All Time",
    val totalSales: Double = 0.0,
    val totalStoreExpenses: Double = 0.0,
    val totalEmployeeExpenses: Double = 0.0,
    val totalExpenses: Double = 0.0,
    val netProfit: Double = 0.0,
    val isProfitable: Boolean = true,
    val profitMargin: Double = 0.0,
    val recoveryRate: Double = 100.0,
    val totalOrders: Int = 0,
    val dailySummaries: List<OperationalDailySummary> = emptyList(),
    val filteredStoreExpenses: List<OperationalExpense> = emptyList()
) {
    val remainingToBreakEven: Double get() = if (netProfit < 0) kotlin.math.abs(netProfit).roundToCentavos() else 0.0
}

@Immutable
data class OperationalCycleSummary(
    val expense: OperationalExpense,
    val periodStartTimestamp: Long,
    val periodEndTimestamp: Long?,
    val periodSalesTotal: Double,
    val periodOrderCount: Int,
    val periodEmployeeExpenses: Double,
    val totalPeriodCost: Double,
    val netBalance: Double,
    val recoveryRate: Double,
    val isActive: Boolean,
    val isQueued: Boolean = false
) {
    val storeExpense: Double get() = expense.amount
    val grossProfit: Double get() = (periodSalesTotal - storeExpense).roundToCentavos()
    val netGain: Double get() = netBalance
    val isProfitable: Boolean get() = netGain >= 0.0
    val profitMargin: Double get() = if (periodSalesTotal > 0) ((netGain / periodSalesTotal) * 100.0).roundToCentavos() else 0.0
}

@Immutable
data class CapitalRecoveryOverview(
    val totalNetProfit: Double,          // sum of netBalance across ALL cycles (closed + active) — the headline number
    val isOverallProfitable: Boolean,    // totalNetProfit >= 0.0 — drives the headline color/status
    val activeCycleOutstanding: Double,  // deficit of the current/ongoing cycle ONLY, 0.0 if it's already recovered or there is none
    val activeCycleRecoveryRate: Double, // recoveryRate of the current/ongoing cycle, 100.0 if none
    val historicalUnrecoveredCount: Int, // count of CLOSED cycles that ended in deficit — informational, not "pending"
    val historicalUnrecoveredTotal: Double, // sum of those closed deficits — a fixed, final number, framed as sunk cost
    val totalCycles: Int
)

private data class HistoryFilterCriteria(
    val horizon: TimeHorizon = TimeHorizon.ALL,
    val startDate: String? = null,
    val endDate: String? = null,
    val status: String? = null,
    val customer: String? = null
)

@Immutable
data class RangeSalesStats(
    val horizon: TimeHorizon = TimeHorizon.DAY,
    val rangeLabel: String = "Today",
    val totalSales: Double = 0.0,
    val paidAmount: Double = 0.0,
    val unpaidAmount: Double = 0.0,
    val salesCount: Int = 0,
    val expenseTotal: Double = 0.0,
    val netAmount: Double = 0.0
)

@Immutable
data class RangeSalesSummary(
    val totalSales: Double = 0.0,
    val paidAmount: Double = 0.0,
    val unpaidAmount: Double = 0.0,
    val count: Int = 0,
    val rangeLabel: String = ""
)

@Immutable
data class DashboardStats(
    val totalSalesToday: Double = 0.0,
    val paidToday: Double = 0.0,
    val unpaidToday: Double = 0.0,
    val salesCount: Int = 0,
    val avgTicketSize: Double = 0.0
)

@Immutable
data class ChartDataPoint(
    val label: String,
    val amount: Double,
    val dateString: String
)

@Immutable
data class BorrowStats(
    val totalOutstanding: Double = 0.0,
    val outstandingCount: Int = 0,
    val oldestDays: Int = 0
)

class POSViewModelFactory(
    private val repository: SupabasePOSRepository
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(POSViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return POSViewModel(repository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}

private sealed class FifoEvent(val timestamp: Long, val priority: Int) : Comparable<FifoEvent> {
    override fun compareTo(other: FifoEvent): Int {
        val cmp = this.timestamp.compareTo(other.timestamp)
        if (cmp != 0) return cmp
        return this.priority.compareTo(other.priority)
    }
    class Wage(timestamp: Long, val amount: Double) : FifoEvent(timestamp, priority = 1)
    class Sale(timestamp: Long, val amount: Double) : FifoEvent(timestamp, priority = 2)
}

/**
 * Computes capital-recovery cycles per OperationalExpense using FIFO sequential tracking:
 * - Expenses are fulfilled in the order they are logged.
 * - Sales continue tracking against the active expense until it reaches 100% recovery.
 * - Once fully recovered, subsequent sales overflow to the next queued expense.
 * - Employee wages during an expense's active period are attributed to that expense.
 */
fun computeOperationalCyclesFifo(
    operationalExpenses: List<OperationalExpense>,
    transactions: List<TransactionRecord>,
    cashOutEntries: List<CashOutEntry>
): List<OperationalCycleSummary> {
    if (operationalExpenses.isEmpty()) return emptyList()

    val sortedOps = operationalExpenses.sortedWith(compareBy({ it.timestamp }, { it.id }))
    val n = sortedOps.size

    val paidTxs = transactions.filter { it.status == "PAID" }
        .sortedBy { it.settledTimestamp ?: it.timestamp }

    val events = mutableListOf<FifoEvent>()
    for (co in cashOutEntries) {
        if (co.amount > 0) {
            events.add(FifoEvent.Wage(co.timestamp, co.amount))
        }
    }
    for (tx in paidTxs) {
        if (tx.totalAmount > 0) {
            val time = tx.settledTimestamp ?: tx.timestamp
            events.add(FifoEvent.Sale(time, tx.totalAmount))
        }
    }
    events.sort()

    class CycleTracker(
        val expense: OperationalExpense,
        var salesTotal: Double = 0.0,
        var orderCount: Int = 0,
        var empExpenses: Double = 0.0,
        var isRecovered: Boolean = false,
        var recoveredTimestamp: Long? = null
    ) {
        val totalCost: Double
            get() = (expense.amount + empExpenses).roundToCentavos()
    }

    val trackers = sortedOps.map { CycleTracker(it) }

    for (event in events) {
        val t = event.timestamp
        val existingTrackers = trackers.filter { it.expense.timestamp <= t }
        if (existingTrackers.isEmpty()) continue

        when (event) {
            is FifoEvent.Wage -> {
                val target = existingTrackers.firstOrNull { !it.isRecovered } ?: existingTrackers.last()
                target.empExpenses = (target.empExpenses + event.amount).roundToCentavos()
                if (target.salesTotal < target.totalCost) {
                    target.isRecovered = false
                }
            }
            is FifoEvent.Sale -> {
                var remaining = event.amount
                while (remaining > 0.0001) {
                    val target = existingTrackers.firstOrNull { !it.isRecovered }
                    if (target != null) {
                        val needed = maxOf(0.0, (target.totalCost - target.salesTotal).roundToCentavos())
                        if (needed <= 0.0001) {
                            target.isRecovered = true
                            target.recoveredTimestamp = t
                            continue
                        }
                        if (remaining < needed) {
                            target.salesTotal = (target.salesTotal + remaining).roundToCentavos()
                            target.orderCount += 1
                            remaining = 0.0
                        } else {
                            target.salesTotal = (target.salesTotal + needed).roundToCentavos()
                            target.orderCount += 1
                            target.isRecovered = true
                            target.recoveredTimestamp = t
                            remaining = (remaining - needed).roundToCentavos()
                        }
                    } else {
                        val latest = existingTrackers.last()
                        latest.salesTotal = (latest.salesTotal + remaining).roundToCentavos()
                        latest.orderCount += 1
                        remaining = 0.0
                    }
                }
            }
        }
    }

    val activeIndex = trackers.indexOfFirst { !it.isRecovered }.let { if (it == -1) n - 1 else it }

    val summaries = mutableListOf<OperationalCycleSummary>()
    for (i in 0 until n) {
        val tr = trackers[i]
        val totalCost = tr.totalCost
        val net = (tr.salesTotal - totalCost).roundToCentavos()
        val recoveryRate = if (totalCost > 0) ((tr.salesTotal / totalCost) * 100.0).roundToCentavos() else 100.0
        val isActive = (i == activeIndex)
        val isQueued = (i > activeIndex && tr.salesTotal == 0.0)

        val endTime = if (tr.isRecovered && i + 1 < n) {
            tr.recoveredTimestamp ?: sortedOps[i + 1].timestamp
        } else {
            null
        }

        summaries.add(
            OperationalCycleSummary(
                expense = tr.expense,
                periodStartTimestamp = tr.expense.timestamp,
                periodEndTimestamp = endTime,
                periodSalesTotal = tr.salesTotal,
                periodOrderCount = tr.orderCount,
                periodEmployeeExpenses = tr.empExpenses,
                totalPeriodCost = totalCost,
                netBalance = net,
                recoveryRate = recoveryRate,
                isActive = isActive,
                isQueued = isQueued
            )
        )
    }

    return summaries.reversed()
}
