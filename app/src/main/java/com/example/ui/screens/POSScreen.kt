package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.Category
import com.example.data.Product
import com.example.data.ProductVariation
import com.example.data.Role
import com.example.data.StoreSettings
import com.example.ui.theme.*
import com.example.viewmodel.CartItem
import com.example.viewmodel.POSViewModel
import java.text.NumberFormat
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun POSScreen(
    viewModel: POSViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val products by viewModel.posProducts.collectAsStateWithLifecycle()
    val categories by viewModel.posCategories.collectAsStateWithLifecycle()
    val storeSettings by viewModel.storeSettings.collectAsStateWithLifecycle()
    val currentRole by viewModel.currentRole.collectAsStateWithLifecycle()
    val currentCashierName by viewModel.currentCashierName.collectAsStateWithLifecycle()
    val variations by viewModel.variations.collectAsStateWithLifecycle()
    val cartItems by viewModel.cartItems.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val customerSuggestions by viewModel.customerSuggestions.collectAsStateWithLifecycle()
    val isProcessing by viewModel.isProcessingTransaction.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val pendingSyncCount by viewModel.pendingSyncCount.collectAsStateWithLifecycle()
    val isOfflineSyncing by viewModel.isOfflineSyncing.collectAsStateWithLifecycle()
    val isCatalogLoading by viewModel.isCatalogLoading.collectAsStateWithLifecycle()
    val lastDataError by viewModel.lastDataError.collectAsStateWithLifecycle()

    val allowCustomPrices = currentRole == Role.ADMIN || storeSettings.allowCustomPrices
    val enforceStock = storeSettings.stockEnforcementMode != "WARN"

    // Configuration-safe UI state
    var isListView by rememberSaveable { mutableStateOf(false) }
    var showCartSheet by rememberSaveable { mutableStateOf(false) }
    var showClearCartConfirm by rememberSaveable { mutableStateOf(false) }
    val cartSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // Variant picker bottom sheet
    var variantSheetProductId by rememberSaveable { mutableStateOf<Int?>(null) }
    val variantSheetProduct = remember(products, variantSheetProductId) {
        variantSheetProductId?.let { id -> products.firstOrNull { it.id == id } }
    }
    val variantSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // Confirmation dialog (PAID or UNPAID) — drafts survive rotation
    var showConfirmationDialog by rememberSaveable { mutableStateOf(false) }
    var confirmationStatus by rememberSaveable { mutableStateOf("PAID") }
    var customerNameInput by rememberSaveable { mutableStateOf("") }
    var cashTenderedInput by rememberSaveable { mutableStateOf("") }
    var showCustomerDropdown by rememberSaveable { mutableStateOf(false) }

    // Transaction completed popup
    var showConfirmedDialog by remember { mutableStateOf(false) }
    var confirmedStatus by remember { mutableStateOf("PAID") }
    var confirmedCustomer by remember { mutableStateOf("") }
    var confirmedTotal by remember { mutableDoubleStateOf(0.0) }
    var confirmedCashReceived by remember { mutableStateOf<Double?>(null) }
    var confirmedChange by remember { mutableStateOf<Double?>(null) }
    var confirmedTimestamp by remember { mutableLongStateOf(0L) }
    var confirmedCartItems by remember { mutableStateOf<List<CartItem>>(emptyList()) }

    val currencyFormatter = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    val variationsByProduct = remember(variations) { variations.groupBy { it.productId } }
    val stockInfoByProduct = remember(products, cartItems, storeSettings.lowStockThreshold) {
        computeStockInfoMap(products, cartItems, storeSettings.lowStockThreshold)
    }

    fun onProductTapped(product: Product) {
        val productVars = variationsByProduct[product.id].orEmpty()
        if (productVars.isEmpty()) {
            viewModel.notifyUser("No price variants set for ${product.name}.")
            return
        }
        val info = stockInfoByProduct[product.id]
        if (productVars.size == 1) {
            val variation = productVars.first()
            val remaining = info?.remainingStock
            if (remaining != null && remaining < variation.multiplier) {
                if (enforceStock) {
                    val label = if (remaining <= 0.0) "out of stock" else "only ${fmtQty(remaining)} left"
                    viewModel.notifyUser("${product.name} is $label.")
                    return
                } else {
                    viewModel.notifyUser("Added ${product.name} — stock is low/out.")
                }
            }
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            viewModel.addToCart(product, variation, 1.0)
        } else {
            variantSheetProductId = product.id
        }
    }

    fun openCheckout(status: String) {
        if (cartItems.isEmpty() || isProcessing) return
        showCartSheet = false
        confirmationStatus = status
        customerNameInput = ""
        cashTenderedInput = ""
        showCustomerDropdown = false
        if (status == "UNPAID") {
            viewModel.loadCustomerSuggestions()
        }
        showConfirmationDialog = true
    }

    fun handleIncreaseCartQty(item: CartItem) {
        val productStock = stockInfoByProduct[item.product.id]
        val maxAllowedQty = productStock?.remainingStock?.let { rem ->
            (rem + (item.quantity * item.variation.multiplier)) / item.variation.multiplier
        }
        val canIncrease = !enforceStock || maxAllowedQty == null || (item.quantity + 1.0) <= maxAllowedQty + 1e-6
        if (!canIncrease) {
            viewModel.notifyUser("Not enough stock left for ${item.product.name}.")
        } else {
            viewModel.updateCartItemQuantity(item, item.quantity + 1.0)
        }
    }

    fun handleSetCartQty(item: CartItem, newQty: Double) {
        val productStock = stockInfoByProduct[item.product.id]
        val maxAllowedQty = productStock?.remainingStock?.let { rem ->
            (rem + (item.quantity * item.variation.multiplier)) / item.variation.multiplier
        }
        if (enforceStock && maxAllowedQty != null && newQty > maxAllowedQty + 1e-6) {
            viewModel.notifyUser("Max available for ${item.product.name}: ${fmtQty(maxAllowedQty.coerceAtLeast(0.0))}")
        } else {
            viewModel.updateCartItemQuantity(item, newQty)
        }
    }

    POSScreenContent(
        products = products,
        categories = categories,
        variationsByProduct = variationsByProduct,
        cartItems = cartItems,
        storeSettings = storeSettings,
        staffName = currentCashierName,
        searchQuery = searchQuery,
        selectedCategory = selectedCategory,
        isListView = isListView,
        allowCustomPrices = allowCustomPrices,
        enforceStock = enforceStock,
        isProcessing = isProcessing,
        isOnline = isOnline,
        pendingSyncCount = pendingSyncCount,
        isOfflineSyncing = isOfflineSyncing,
        isLoading = isCatalogLoading,
        errorMessage = lastDataError,
        onToggleViewMode = { isListView = !isListView },
        onOpenHistory = { viewModel.navigateTo("TRANSACTIONS") },
        onSearchQueryChange = { viewModel.updateSearchQuery(it) },
        onSelectCategory = { viewModel.selectCategory(it) },
        onClearFilters = {
            viewModel.updateSearchQuery("")
            viewModel.selectCategory(null)
        },
        onProductTapped = ::onProductTapped,
        onOpenCartSheet = { showCartSheet = true },
        onRequestClearCart = { showClearCartConfirm = true },
        onIncreaseCartQty = ::handleIncreaseCartQty,
        onDecreaseCartQty = { item ->
            val next = item.quantity - 1.0
            if (next <= 0.0) viewModel.removeCartItem(item)
            else viewModel.updateCartItemQuantity(item, next)
        },
        onSetCartQty = ::handleSetCartQty,
        onRemoveCartItem = { viewModel.removeCartItem(it) },
        onEditCartItemPrice = { item, newPrice -> viewModel.updateCartItemPrice(item, newPrice) },
        onCheckoutPaid = { openCheckout("PAID") },
        onCheckoutUnpaid = { openCheckout("UNPAID") },
        onSyncNow = { viewModel.syncNow() },
        onRetryLoad = { viewModel.retryLoadData() },
        precomputedStockInfo = stockInfoByProduct,
        modifier = modifier
    )

    // ── Cart Modal Bottom Sheet (Compact & Medium Screens) ──
    if (showCartSheet && !AlynTheme.windowInfo.isExpanded) {
        ModalBottomSheet(
            onDismissRequest = { showCartSheet = false },
            sheetState = cartSheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            POSCartPanelContent(
                cartItems = cartItems,
                stockInfoByProduct = stockInfoByProduct,
                allowCustomPrices = allowCustomPrices,
                enforceStock = enforceStock,
                isProcessing = isProcessing,
                currencyFormatter = currencyFormatter,
                showCloseButton = true,
                onClose = { showCartSheet = false },
                onRequestClearCart = { showClearCartConfirm = true },
                onIncreaseQty = ::handleIncreaseCartQty,
                onDecreaseQty = { item ->
                    val next = item.quantity - 1.0
                    if (next <= 0.0) viewModel.removeCartItem(item)
                    else viewModel.updateCartItemQuantity(item, next)
                },
                onSetQty = ::handleSetCartQty,
                onRemoveItem = { viewModel.removeCartItem(it) },
                onEditPrice = { item, newPrice -> viewModel.updateCartItemPrice(item, newPrice) },
                onCheckoutPaid = { openCheckout("PAID") },
                onCheckoutUnpaid = { openCheckout("UNPAID") },
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 16.dp)
            )
        }
    }

    // Clear cart confirmation
    if (showClearCartConfirm) {
        val cartCount = cartItems.sumOf { it.quantity }
        AlertDialog(
            onDismissRequest = { showClearCartConfirm = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.large,
            title = { Text("Clear current order?", style = MaterialTheme.typography.titleLarge) },
            text = {
                Text(
                    "Remove all ${fmtQty(cartCount)} item(s) from the cart.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.clearCart()
                        showClearCartConfirm = false
                        showCartSheet = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Clear Cart") }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearCartConfirm = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Cancel") }
            }
        )
    }

    // ── Variant & Fractional Quantity Picker Sheet ──
    if (variantSheetProduct != null) {
        val productVars = variationsByProduct[variantSheetProduct.id].orEmpty()
        val stockInfo = stockInfoByProduct[variantSheetProduct.id] ?: ProductStockInfo(
            level = StockLevel.UNTRACKED,
            remainingStock = null,
            threshold = storeSettings.lowStockThreshold,
            inCartUnits = 0.0,
            inCartBaseUnits = 0.0
        )

        POSVariantPickerSheet(
            product = variantSheetProduct,
            productVars = productVars,
            stockInfo = stockInfo,
            allowCustomPrices = allowCustomPrices,
            enforceStock = enforceStock,
            currencyFormatter = currencyFormatter,
            sheetState = variantSheetState,
            onDismiss = { variantSheetProductId = null },
            onAddToCart = { variation, qty, customPrice ->
                viewModel.addToCart(variantSheetProduct, variation, qty, customPrice)
                variantSheetProductId = null
            }
        )
    }

    // ── Transaction Confirmation Dialog (PAID + Cash Calc / UNPAID Utang) ──
    if (showConfirmationDialog) {
        val finalTotal = remember(cartItems) { cartItems.sumOf { it.lineTotal } }
        POSCheckoutConfirmationDialog(
            confirmationStatus = confirmationStatus,
            finalTotal = finalTotal,
            customerNameInput = customerNameInput,
            cashTenderedInput = cashTenderedInput,
            showCustomerDropdown = showCustomerDropdown,
            customerSuggestions = customerSuggestions,
            isProcessing = isProcessing,
            currencyFormatter = currencyFormatter,
            onCustomerNameChange = {
                customerNameInput = it
                showCustomerDropdown = it.isNotEmpty()
            },
            onSelectSuggestion = { suggestion ->
                customerNameInput = suggestion
                showCustomerDropdown = false
            },
            onCashTenderedChange = { cashTenderedInput = it },
            onDismiss = { showConfirmationDialog = false },
            onConfirm = { parsedCash ->
                val itemsSnapshot = cartItems.toList()
                val statusSnapshot = confirmationStatus
                val customerSnapshot = customerNameInput.trim()
                val cashSnapshot = parsedCash
                val changeSnapshot = if (parsedCash != null) (parsedCash - finalTotal).coerceAtLeast(0.0) else null
                val timestampSnapshot = System.currentTimeMillis()

                viewModel.finalizeTransaction(statusSnapshot, customerSnapshot.ifBlank { null }) {
                    showConfirmationDialog = false
                    confirmedStatus = statusSnapshot
                    confirmedCustomer = customerSnapshot
                    confirmedTotal = finalTotal
                    confirmedCashReceived = cashSnapshot
                    confirmedChange = changeSnapshot
                    confirmedTimestamp = timestampSnapshot
                    confirmedCartItems = itemsSnapshot
                    cashTenderedInput = ""
                    showConfirmedDialog = true
                }
            }
        )
    }

    // ── Transaction Confirmed Popup ──
    if (showConfirmedDialog) {
        POSCheckoutConfirmedDialog(
            confirmedStatus = confirmedStatus,
            confirmedCustomer = confirmedCustomer,
            confirmedTotal = confirmedTotal,
            confirmedCashReceived = confirmedCashReceived,
            confirmedChange = confirmedChange,
            confirmedCartItems = confirmedCartItems,
            currencyFormatter = currencyFormatter,
            onPrintReceipt = {
                generateReceiptPdf(
                    context = context,
                    storeSettings = storeSettings,
                    status = confirmedStatus,
                    customer = confirmedCustomer,
                    items = confirmedCartItems,
                    total = confirmedTotal,
                    cashReceived = confirmedCashReceived,
                    change = confirmedChange,
                    timestampMs = confirmedTimestamp,
                    onError = { viewModel.notifyUser(it) }
                )
            },
            onDismiss = { showConfirmedDialog = false }
        )
    }
}

/**
 * Pure hoisted POS content supporting:
 * - Compact/Medium phones: full-width adaptive catalog + thumb-zone split View Cart / Quick Pay bar.
 * - Expanded tablets (>=840dp): live side-by-side two-pane layout (Catalog left + Current Order right).
 */
@Composable
fun POSScreenContent(
    products: List<Product>,
    categories: List<Category>,
    variationsByProduct: Map<Int, List<ProductVariation>>,
    cartItems: List<CartItem>,
    storeSettings: StoreSettings,
    staffName: String?,
    searchQuery: String,
    selectedCategory: String?,
    isListView: Boolean,
    allowCustomPrices: Boolean,
    enforceStock: Boolean,
    isProcessing: Boolean,
    isOnline: Boolean,
    pendingSyncCount: Int,
    isOfflineSyncing: Boolean,
    isLoading: Boolean,
    errorMessage: String?,
    onToggleViewMode: () -> Unit,
    onOpenHistory: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSelectCategory: (String?) -> Unit,
    onClearFilters: () -> Unit,
    onProductTapped: (Product) -> Unit,
    onOpenCartSheet: () -> Unit,
    onRequestClearCart: () -> Unit,
    onIncreaseCartQty: (CartItem) -> Unit,
    onDecreaseCartQty: (CartItem) -> Unit,
    onSetCartQty: (CartItem, Double) -> Unit,
    onRemoveCartItem: (CartItem) -> Unit,
    onEditCartItemPrice: (CartItem, Double?) -> Unit,
    onCheckoutPaid: () -> Unit,
    onCheckoutUnpaid: () -> Unit,
    onSyncNow: () -> Unit,
    onRetryLoad: () -> Unit,
    modifier: Modifier = Modifier,
    precomputedStockInfo: Map<Int, ProductStockInfo>? = null
) {
    val currencyFormatter = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    val windowInfo = AlynTheme.windowInfo
    val shellBottomPadding = LocalShellBottomPadding.current
    val isTwoPane = windowInfo.isExpanded

    val filteredProducts = remember(products, searchQuery, selectedCategory) {
        products.filter { product ->
            val matchesCategory = selectedCategory == null || product.category.equals(selectedCategory, ignoreCase = true)
            val matchesSearch = searchQuery.isBlank() ||
                product.name.contains(searchQuery, ignoreCase = true) ||
                product.category.contains(searchQuery, ignoreCase = true)
            matchesCategory && matchesSearch
        }
    }

    val stockInfoByProduct = precomputedStockInfo ?: remember(products, cartItems, storeSettings.lowStockThreshold) {
        computeStockInfoMap(products, cartItems, storeSettings.lowStockThreshold)
    }

    val cartCount = remember(cartItems) { cartItems.sumOf { it.quantity } }
    val cartTotal = remember(cartItems) { cartItems.sumOf { it.lineTotal } }
    val hasActiveFilter = searchQuery.isNotBlank() || selectedCategory != null

    val catalogPane: @Composable (Modifier) -> Unit = { paneModifier ->
        Box(
            modifier = paneModifier
                .background(MaterialTheme.colorScheme.background)
                .imePadding()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // ── HEADER (48dp touch targets) ──
                // ── CLEAN BORDERLESS HEADER (Reference Style) ──
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = windowInfo.horizontalPadding)
                        .padding(top = 12.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = storeSettings.shopName.ifBlank { "Alyn's Poultry Supply" },
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (!staffName.isNullOrBlank()) "Selling · $staffName" else "Tap an item to add",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Clean History icon button (48dp)
                    Surface(
                        onClick = onOpenHistory,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.History,
                                contentDescription = "Transaction History",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }
                }

                // Live owner announcement banner (subtle neutral note)
                if (storeSettings.posBannerMessage.isNotBlank()) {
                    Surface(
                        color = AlynTheme.colors.accentContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = windowInfo.horizontalPadding)
                            .padding(bottom = 6.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Campaign,
                                contentDescription = null,
                                tint = AlynTheme.colors.accentText,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = storeSettings.posBannerMessage,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = AlynTheme.colors.onAccentContainer
                            )
                        }
                    }
                }

                // Offline / sync banner
                if (!isOnline || pendingSyncCount > 0) {
                    AlynSyncBanner(
                        isOnline = isOnline,
                        pendingCount = pendingSyncCount,
                        isSyncing = isOfflineSyncing,
                        onSyncNow = onSyncNow,
                        modifier = Modifier
                            .padding(horizontal = windowInfo.horizontalPadding)
                            .padding(bottom = 6.dp)
                    )
                }

                if (errorMessage != null && products.isNotEmpty()) {
                    AlynErrorBanner(
                        message = errorMessage,
                        onRetry = onRetryLoad,
                        modifier = Modifier
                            .padding(horizontal = windowInfo.horizontalPadding)
                            .padding(bottom = 6.dp)
                    )
                }

                // ── SEARCH BAR + CIRCULAR DARK VIEW/FILTER BUTTON (Reference Screen 1) ──
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = windowInfo.horizontalPadding, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        placeholder = {
                            Text(
                                "Search product…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { onSearchQueryChange("") },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Clear search",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = CircleShape,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                        ),
                        singleLine = true
                    )

                    Surface(
                        onClick = onToggleViewMode,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(52.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isListView) Icons.Default.GridView else Icons.AutoMirrored.Filled.ViewList,
                                contentDescription = if (isListView) "Switch to grid view" else "Switch to list view",
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }

                // ── CIRCULAR CATEGORY PICKER ROW (Reference Screen 1 — easy for older cashiers) ──
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(horizontal = windowInfo.horizontalPadding)
                ) {
                    item(key = "cat_all", contentType = "category_circle") {
                        POSCategoryCircle(
                            label = "All",
                            icon = Icons.Default.Storefront,
                            selected = selectedCategory == null,
                            onClick = { onSelectCategory(null) }
                        )
                    }
                    items(
                        items = categories,
                        key = { it.id },
                        contentType = { "category_circle" }
                    ) { cat ->
                        val selected = selectedCategory.equals(cat.name, ignoreCase = true)
                        POSCategoryCircle(
                            label = cat.name,
                            icon = resolveCategoryIcon(cat.name),
                            selected = selected,
                            onClick = { onSelectCategory(if (selected) null else cat.name) }
                        )
                    }
                }

                // ── CATALOG STATES: Loading / Error / Empty / Success ──
                val listBottomPadding = shellBottomPadding + if (!isTwoPane && cartItems.isNotEmpty()) 156.dp else 16.dp
                when {
                    isLoading && products.isEmpty() -> {
                        AlynLoadingState(
                            message = "Loading product catalog…",
                            cardCount = 4,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    errorMessage != null && products.isEmpty() -> {
                        AlynErrorState(
                            title = "Couldn't load catalog",
                            message = errorMessage,
                            onRetry = onRetryLoad,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    filteredProducts.isEmpty() -> {
                        AlynEmptyState(
                            icon = if (hasActiveFilter) Icons.Default.SearchOff else Icons.Default.Inventory2,
                            title = if (hasActiveFilter) "No matching products" else "No products available",
                            subtitle = if (hasActiveFilter) {
                                "Try a different search keyword or reset your filters."
                            } else {
                                "Add or enable products in Inventory or the Owner Web Portal."
                            },
                            actionLabel = if (hasActiveFilter) "Clear filters" else null,
                            onAction = if (hasActiveFilter) onClearFilters else null,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    isListView -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(horizontal = windowInfo.horizontalPadding),
                            contentPadding = PaddingValues(top = 4.dp, bottom = listBottomPadding),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(
                                items = filteredProducts,
                                key = { it.id },
                                contentType = { "pos_list_row" }
                            ) { product ->
                                val productVars = variationsByProduct[product.id].orEmpty()
                                val stockInfo = stockInfoByProduct[product.id] ?: ProductStockInfo(
                                    StockLevel.UNTRACKED, null, storeSettings.lowStockThreshold, 0.0, 0.0
                                )
                                POSProductListRow(
                                    product = product,
                                    variations = productVars,
                                    stockInfo = stockInfo,
                                    enforceStock = enforceStock,
                                    currencyFormatter = currencyFormatter,
                                    onTap = { onProductTapped(product) }
                                )
                            }
                        }
                    }
                    else -> {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 156.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(horizontal = windowInfo.horizontalPadding - 4.dp),
                            contentPadding = PaddingValues(top = 4.dp, bottom = listBottomPadding),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(
                                items = filteredProducts,
                                key = { it.id },
                                contentType = { "pos_grid_card" }
                            ) { product ->
                                val productVars = variationsByProduct[product.id].orEmpty()
                                val stockInfo = stockInfoByProduct[product.id] ?: ProductStockInfo(
                                    StockLevel.UNTRACKED, null, storeSettings.lowStockThreshold, 0.0, 0.0
                                )
                                POSProductCard(
                                    product = product,
                                    variations = productVars,
                                    stockInfo = stockInfo,
                                    enforceStock = enforceStock,
                                    currencyFormatter = currencyFormatter,
                                    onTap = { onProductTapped(product) }
                                )
                            }
                        }
                    }
                }
            }

            // ── CLEAR SENIOR-FRIENDLY CHECKOUT DOCK (View Cart + Unpaid + Pay Cash) ──
            if (!isTwoPane) {
                AnimatedVisibility(
                    visible = cartItems.isNotEmpty(),
                    enter = slideInVertically(initialOffsetY = { it }, animationSpec = tween(220)) + fadeIn(tween(180)),
                    exit = slideOutVertically(targetOffsetY = { it }, animationSpec = tween(160)) + fadeOut(tween(140)),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = shellBottomPadding + 10.dp)
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shadowElevation = 6.dp
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // Top row: unmistakable "View Cart" button + bold Total
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    onClick = onOpenCartSheet,
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("view_cart_button")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ShoppingCart,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "View Cart",
                                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1
                                            )
                                            Text(
                                                text = if (cartItems.all { it.quantity == 1.0 }) {
                                                    "${cartItems.size} item${if (cartItems.size == 1) "" else "s"}"
                                                } else {
                                                    "${cartItems.size} item${if (cartItems.size == 1) "" else "s"} · ${fmtQty(cartCount)} qty"
                                                },
                                                style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                AccentPesoText(
                                    amount = cartTotal,
                                    formatter = currencyFormatter,
                                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                    numeralColor = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            // Bottom row: Unpaid (Utang) & Pay Cash side-by-side (zero hidden steps)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onCheckoutUnpaid,
                                    enabled = !isProcessing,
                                    shape = CircleShape,
                                    border = BorderStroke(1.2.dp, AlynTheme.colors.unpaid.copy(alpha = 0.7f)),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = MaterialTheme.colorScheme.surface,
                                        contentColor = AlynTheme.colors.unpaid
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("quick_unpaid_button")
                                ) {
                                    Text(
                                        text = "Unpaid",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                        maxLines = 1
                                    )
                                }

                                Button(
                                    onClick = onCheckoutPaid,
                                    enabled = !isProcessing,
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    modifier = Modifier
                                        .weight(1.45f)
                                        .heightIn(min = 48.dp)
                                        .testTag("quick_pay_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ShoppingBag,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "Pay Cash",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (isTwoPane) {
        // ── ADAPTIVE TABLET TWO-PANE POS WORKSPACE ──
        Row(modifier = modifier.fillMaxSize()) {
            catalogPane(Modifier.weight(1.45f).fillMaxHeight())
            VerticalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Surface(
                modifier = Modifier
                    .weight(0.95f)
                    .widthIn(min = 320.dp, max = 440.dp)
                    .fillMaxHeight(),
                color = MaterialTheme.colorScheme.surface
            ) {
                POSCartPanelContent(
                    cartItems = cartItems,
                    stockInfoByProduct = stockInfoByProduct,
                    allowCustomPrices = allowCustomPrices,
                    enforceStock = enforceStock,
                    isProcessing = isProcessing,
                    currencyFormatter = currencyFormatter,
                    showCloseButton = false,
                    onClose = {},
                    onRequestClearCart = onRequestClearCart,
                    onIncreaseQty = onIncreaseCartQty,
                    onDecreaseQty = onDecreaseCartQty,
                    onSetQty = onSetCartQty,
                    onRemoveItem = onRemoveCartItem,
                    onEditPrice = onEditCartItemPrice,
                    onCheckoutPaid = onCheckoutPaid,
                    onCheckoutUnpaid = onCheckoutUnpaid,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp)
                        .padding(bottom = shellBottomPadding)
                )
            }
        }
    } else {
        catalogPane(modifier.fillMaxSize())
    }
}

@Composable
private fun POSCategoryCircle(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .widthIn(min = 56.dp, max = 72.dp)
            .clickable(onClick = onClick)
    ) {
        Surface(
            modifier = Modifier.size(54.dp),
            shape = CircleShape,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
            border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = if (selected) 2.dp else 0.dp
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            ),
            color = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun POSProductCard(
    product: Product,
    variations: List<ProductVariation>,
    stockInfo: ProductStockInfo,
    enforceStock: Boolean,
    currencyFormatter: NumberFormat,
    onTap: () -> Unit
) {
    val hasPhoto = !product.imageUri.isNullOrBlank()
    val priceDisplay = remember(variations) {
        when {
            variations.isEmpty() -> null
            variations.size == 1 -> variations.first().price
            else -> variations.minOf { it.price }
        }
    }
    val hasRange = variations.size > 1 && variations.minOf { it.price } != variations.maxOf { it.price }

    val isOutBlocked = stockInfo.level == StockLevel.OUT && enforceStock && variations.size == 1
    val isInCart = stockInfo.inCartUnits > 0.0

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                if (isOutBlocked) {
                    disabled()
                    stateDescription = "Out of stock"
                } else if (isInCart) {
                    stateDescription = "${fmtQty(stockInfo.inCartUnits)} in cart"
                }
            }
            .pressScale(enabled = !isOutBlocked, onClick = onTap),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        shape = MaterialTheme.shapes.large,
        elevation = CardDefaults.cardElevation(defaultElevation = if (isOutBlocked) 0.dp else 1.dp),
        border = if (isInCart) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Big clean photo frame (real product photo pops just like the reference!)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(116.dp)
            ) {
                AlynProductThumbnail(
                    name = product.name,
                    category = product.category,
                    imageUri = product.imageUri,
                    shape = MaterialTheme.shapes.medium,
                    iconSize = 38.dp,
                    modifier = Modifier.fillMaxSize()
                )

                // Tiny muted red/amber badge ONLY when Low or Out (zero clutter on healthy items)
                if (stockInfo.level == StockLevel.LOW || stockInfo.level == StockLevel.OUT) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 6.dp)
                            .clip(CircleShape)
                            .background(
                                if (stockInfo.level == StockLevel.OUT) AlynTheme.colors.unpaid
                                else AlynTheme.colors.warningText
                            )
                            .padding(horizontal = 10.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = stockInfo.badgeText,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                            color = MaterialTheme.colorScheme.onError
                        )
                    }
                } else if (!hasPhoto && stockInfo.level != StockLevel.UNTRACKED) {
                    // Subtle stock count pill in top-left only when tracked
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f))
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = stockInfo.badgeText,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium, fontSize = 10.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Top-right soft-green in-cart count bubble
                androidx.compose.animation.AnimatedVisibility(
                    visible = isInCart,
                    enter = scaleIn(tween(150)) + fadeIn(tween(150)),
                    exit = scaleOut(tween(120)) + fadeOut(tween(120)),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 26.dp, minHeight = 26.dp)
                            .clip(CircleShape)
                            .background(AlynTheme.colors.accent)
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = fmtQty(stockInfo.inCartUnits),
                            style = MaterialTheme.typography.labelSmall.tabularNumbers().copy(fontWeight = FontWeight.Bold, fontSize = 11.sp),
                            color = AlynTheme.colors.onAccent
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            Text(
                text = product.name,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, lineHeight = 19.sp),
                color = if (isOutBlocked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp)
            )

            val subtitle = when {
                variations.size > 1 -> "${variations.size} sizes · ${product.category}"
                variations.size == 1 -> variations.first().name
                else -> product.category
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp)
            )

            Spacer(Modifier.height(6.dp))

            if (priceDisplay != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (hasRange) {
                        Text(
                            text = "from ",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    AccentPesoText(
                        amount = priceDisplay,
                        formatter = currencyFormatter,
                        compact = true,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        numeralColor = if (isOutBlocked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                    )
                }
            } else {
                Text(
                    text = "—",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun POSProductListRow(
    product: Product,
    variations: List<ProductVariation>,
    stockInfo: ProductStockInfo,
    enforceStock: Boolean,
    currencyFormatter: NumberFormat,
    onTap: () -> Unit
) {
    val priceDisplay = remember(variations) {
        when {
            variations.isEmpty() -> null
            variations.size == 1 -> variations.first().price
            else -> variations.minOf { it.price }
        }
    }

    val isOutBlocked = stockInfo.level == StockLevel.OUT && enforceStock && variations.size == 1
    val isInCart = stockInfo.inCartUnits > 0.0

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                if (isOutBlocked) {
                    disabled()
                    stateDescription = "Out of stock"
                } else if (isInCart) {
                    stateDescription = "${fmtQty(stockInfo.inCartUnits)} in cart"
                }
            }
            .pressScale(pressedScale = 0.985f, enabled = !isOutBlocked, onClick = onTap),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        shape = MaterialTheme.shapes.large,
        elevation = CardDefaults.cardElevation(defaultElevation = if (isOutBlocked) 0.dp else 1.dp),
        border = if (isInCart) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 76.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.size(56.dp)) {
                AlynProductThumbnail(
                    name = product.name,
                    category = product.category,
                    imageUri = product.imageUri,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxSize(),
                    iconSize = 26.dp
                )
                if (isInCart) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .defaultMinSize(minWidth = 22.dp, minHeight = 22.dp)
                            .clip(CircleShape)
                            .background(AlynTheme.colors.accent)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = fmtQty(stockInfo.inCartUnits),
                            style = MaterialTheme.typography.labelSmall.tabularNumbers().copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                            color = AlynTheme.colors.onAccent
                        )
                    }
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = product.name,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = if (isOutBlocked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                val sub = when {
                    variations.size > 1 -> "${variations.size} sizes"
                    variations.size == 1 -> variations.first().name
                    else -> product.category
                }
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (stockInfo.level == StockLevel.LOW || stockInfo.level == StockLevel.OUT) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = stockInfo.badgeText,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                        color = stockBadgeForeground(stockInfo.level)
                    )
                }
            }

            Spacer(Modifier.width(8.dp))

            if (priceDisplay != null) {
                AccentPesoText(
                    amount = priceDisplay,
                    formatter = currencyFormatter,
                    compact = true,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    numeralColor = if (isOutBlocked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                )
            } else {
                Text("—", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Spacer(Modifier.width(10.dp))

            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(
                        if (isOutBlocked) MaterialTheme.colorScheme.surfaceContainerHigh
                        else MaterialTheme.colorScheme.primary
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (variations.size > 1) Icons.Default.Tune else Icons.Default.Add,
                    contentDescription = null,
                    tint = if (isOutBlocked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

private val PreviewPosProducts = listOf(
    Product(id = 1, name = "Broiler Starter Crumble", category = "Feeds", supplyCount = 48.0),
    Product(id = 2, name = "Crack Corn", category = "Grains", supplyCount = 3.5),
    Product(id = 3, name = "B12 Vit Capsules", category = "Medicine", supplyCount = 0.0),
    Product(id = 4, name = "Plastic Drinker 1 Gal", category = "Accessories", supplyCount = null)
)

private val PreviewPosVariations = mapOf(
    1 to listOf(
        ProductVariation(id = 1, productId = 1, name = "per Kilo", price = 48.0, multiplier = 1.0),
        ProductVariation(id = 2, productId = 1, name = "50kg Sack", price = 2250.0, multiplier = 50.0)
    ),
    2 to listOf(ProductVariation(id = 3, productId = 2, name = "per Kilo", price = 36.0, multiplier = 1.0)),
    3 to listOf(ProductVariation(id = 4, productId = 3, name = "per Capsule", price = 15.0, multiplier = 1.0)),
    4 to listOf(ProductVariation(id = 5, productId = 4, name = "per Piece", price = 120.0, multiplier = 1.0))
)

private val PreviewPosCategories = listOf(
    Category(id = 1, name = "Feeds"),
    Category(id = 2, name = "Grains"),
    Category(id = 3, name = "Medicine"),
    Category(id = 4, name = "Accessories")
)

private val PreviewPosCart = listOf(
    CartItem(PreviewPosProducts[0], PreviewPosVariations.getValue(1).first(), 2.5),
    CartItem(PreviewPosProducts[3], PreviewPosVariations.getValue(4).first(), 1.0)
)

@Preview(name = "POS — Phone Light", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun POSScreenPhoneLightPreview() {
    MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(390)) {
        POSScreenContent(
            products = PreviewPosProducts,
            categories = PreviewPosCategories,
            variationsByProduct = PreviewPosVariations,
            cartItems = PreviewPosCart,
            storeSettings = StoreSettings(posBannerMessage = "Promo: ₱50 off on 50kg sacks today!"),
            staffName = "Luigi",
            searchQuery = "",
            selectedCategory = null,
            isListView = false,
            allowCustomPrices = true,
            enforceStock = true,
            isProcessing = false,
            isOnline = true,
            pendingSyncCount = 0,
            isOfflineSyncing = false,
            isLoading = false,
            errorMessage = null,
            onToggleViewMode = {},
            onOpenHistory = {},
            onSearchQueryChange = {},
            onSelectCategory = {},
            onClearFilters = {},
            onProductTapped = {},
            onOpenCartSheet = {},
            onRequestClearCart = {},
            onIncreaseCartQty = {},
            onDecreaseCartQty = {},
            onSetCartQty = { _, _ -> },
            onRemoveCartItem = {},
            onEditCartItemPrice = { _, _ -> },
            onCheckoutPaid = {},
            onCheckoutUnpaid = {},
            onSyncNow = {},
            onRetryLoad = {}
        )
    }
}

@Preview(name = "POS — Phone Dark", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun POSScreenPhoneDarkPreview() {
    MyApplicationTheme(darkTheme = true, windowInfo = calculateWindowInfo(390)) {
        POSScreenContent(
            products = PreviewPosProducts,
            categories = PreviewPosCategories,
            variationsByProduct = PreviewPosVariations,
            cartItems = PreviewPosCart,
            storeSettings = StoreSettings(),
            staffName = "Luigi",
            searchQuery = "",
            selectedCategory = null,
            isListView = true,
            allowCustomPrices = true,
            enforceStock = true,
            isProcessing = false,
            isOnline = true,
            pendingSyncCount = 0,
            isOfflineSyncing = false,
            isLoading = false,
            errorMessage = null,
            onToggleViewMode = {},
            onOpenHistory = {},
            onSearchQueryChange = {},
            onSelectCategory = {},
            onClearFilters = {},
            onProductTapped = {},
            onOpenCartSheet = {},
            onRequestClearCart = {},
            onIncreaseCartQty = {},
            onDecreaseCartQty = {},
            onSetCartQty = { _, _ -> },
            onRemoveCartItem = {},
            onEditCartItemPrice = { _, _ -> },
            onCheckoutPaid = {},
            onCheckoutUnpaid = {},
            onSyncNow = {},
            onRetryLoad = {}
        )
    }
}

@Preview(name = "POS — Tablet Split-Pane", showBackground = true, widthDp = 1024, heightDp = 680)
@Composable
private fun POSScreenTabletSplitPreview() {
    MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(1024)) {
        POSScreenContent(
            products = PreviewPosProducts,
            categories = PreviewPosCategories,
            variationsByProduct = PreviewPosVariations,
            cartItems = PreviewPosCart,
            storeSettings = StoreSettings(),
            staffName = "Alyn",
            searchQuery = "",
            selectedCategory = null,
            isListView = false,
            allowCustomPrices = true,
            enforceStock = true,
            isProcessing = false,
            isOnline = true,
            pendingSyncCount = 0,
            isOfflineSyncing = false,
            isLoading = false,
            errorMessage = null,
            onToggleViewMode = {},
            onOpenHistory = {},
            onSearchQueryChange = {},
            onSelectCategory = {},
            onClearFilters = {},
            onProductTapped = {},
            onOpenCartSheet = {},
            onRequestClearCart = {},
            onIncreaseCartQty = {},
            onDecreaseCartQty = {},
            onSetCartQty = { _, _ -> },
            onRemoveCartItem = {},
            onEditCartItemPrice = { _, _ -> },
            onCheckoutPaid = {},
            onCheckoutUnpaid = {},
            onSyncNow = {},
            onRetryLoad = {}
        )
    }
}
