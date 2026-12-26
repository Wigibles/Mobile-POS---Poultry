package com.example

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.example.data.BorrowEntry
import com.example.data.CashOutEntry
import com.example.data.Category
import com.example.data.OperationalExpense
import com.example.data.Product
import com.example.data.ProductVariation
import com.example.data.Role
import com.example.data.StoreSettings
import com.example.data.TimeHorizon
import com.example.data.TransactionItem
import com.example.data.TransactionRecord
import com.example.ui.screens.CashLogScreenContent
import com.example.ui.screens.DashboardScreenContent
import com.example.ui.screens.InventoryScreenContent
import com.example.ui.screens.InventoryStockFilter
import com.example.ui.screens.LoginScreenContent
import com.example.ui.screens.POSCartPanelContent
import com.example.ui.screens.POSScreenContent
import com.example.ui.screens.ProductStockInfo
import com.example.ui.screens.StockLevel
import com.example.ui.screens.TransactionsScreenContent
import com.example.ui.theme.AppFontScale
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.calculateWindowInfo
import com.example.viewmodel.BorrowStats
import com.example.viewmodel.CapitalRecoveryOverview
import com.example.viewmodel.CartItem
import com.example.viewmodel.ChartDataPoint
import com.example.viewmodel.OperationalCycleSummary
import com.example.viewmodel.OperationalDailySummary
import com.example.viewmodel.OperationalReportSummary
import com.example.viewmodel.RangeSalesStats
import com.example.viewmodel.RangeSalesSummary
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class RoborazziScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val products = listOf(
        Product(id = 1, name = "Broiler Starter Crumble", category = "Feeds", supplyCount = 48.0),
        Product(id = 2, name = "Crack Corn", category = "Grains", supplyCount = 3.0),
        Product(id = 3, name = "B12 Vit Capsules", category = "Medicine", supplyCount = 0.0),
        Product(id = 4, name = "Bexan XP Injectable", category = "Injectable", supplyCount = 14.0),
        Product(id = 5, name = "Plastic Drinker 1 Gal", category = "Accessories", supplyCount = null)
    )

    private val variations = mapOf(
        1 to listOf(
            ProductVariation(id = 1, productId = 1, name = "per Kilo", price = 48.0, multiplier = 1.0),
            ProductVariation(id = 2, productId = 1, name = "50kg Sack", price = 2250.0, multiplier = 50.0)
        ),
        2 to listOf(ProductVariation(id = 3, productId = 2, name = "per Kilo", price = 36.0)),
        3 to listOf(ProductVariation(id = 4, productId = 3, name = "per Capsule", price = 15.0)),
        4 to listOf(ProductVariation(id = 5, productId = 4, name = "per Bottle", price = 210.0)),
        5 to listOf(ProductVariation(id = 6, productId = 5, name = "per Piece", price = 120.0))
    )

    private val categories = listOf(
        Category(id = 1, name = "Feeds"),
        Category(id = 2, name = "Grains"),
        Category(id = 3, name = "Medicine"),
        Category(id = 4, name = "Injectable"),
        Category(id = 5, name = "Accessories")
    )

    private val chartData = listOf(
        ChartDataPoint("Mon", 3200.0, "2026-12-20"),
        ChartDataPoint("Tue", 4850.0, "2026-12-21"),
        ChartDataPoint("Wed", 2900.0, "2026-12-22"),
        ChartDataPoint("Thu", 6120.0, "2026-12-23"),
        ChartDataPoint("Fri", 5400.0, "2026-12-24"),
        ChartDataPoint("Sat", 7890.0, "2026-12-25"),
        ChartDataPoint("Sun", 4350.0, "2026-12-26")
    )

    @Test
    fun captureLoginPhoneLight() {
        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, reducedMotion = true) {
                LoginScreenContent(
                    email = "cashier@alynpos.ph",
                    password = "password123",
                    passwordVisible = false,
                    errorMessage = null,
                    isLoggingIn = false,
                    onEmailChange = {},
                    onPasswordChange = {},
                    onTogglePasswordVisibility = {},
                    onSubmit = {}
                )
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun captureDashboardPhoneLight() {
        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(411), reducedMotion = true) {
                DashboardScreenContent(
                    shopName = "Alyn's Poultry Supply",
                    staffName = "Alyn",
                    isAdmin = true,
                    defaultLowStockThreshold = 5.0,
                    rangeStats = RangeSalesStats(
                        horizon = TimeHorizon.DAY,
                        rangeLabel = "Today (Dec 26)",
                        totalSales = 12450.0,
                        paidAmount = 10950.0,
                        unpaidAmount = 1500.0,
                        salesCount = 24,
                        expenseTotal = 400.0,
                        netAmount = 12050.0
                    ),
                    dashboardHorizon = TimeHorizon.DAY,
                    products = products,
                    borrowStats = BorrowStats(2500.0, 2, 11),
                    unpaidCustomers = listOf("Mang Juan", "Kuya Tony", "Aling Rosa"),
                    chartData = chartData,
                    chartPeriod = "7D",
                    isOnline = true,
                    pendingSyncCount = 0,
                    isOfflineSyncing = false,
                    isLoading = false,
                    errorMessage = null,
                    onRetryLoad = {},
                    onSyncNow = {},
                    onHorizonChange = {},
                    onPickDateRange = {},
                    onPeriodChange = {},
                    onOpenSettings = {},
                    onEnterPOS = {},
                    onNavigateHistory = {},
                    onNavigateExpenses = {},
                    onNavigateInventory = {}
                )
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun captureDashboardPhoneDark() {
        composeRule.setContent {
            MyApplicationTheme(darkTheme = true, windowInfo = calculateWindowInfo(411), reducedMotion = true) {
                DashboardScreenContent(
                    shopName = "Alyn's Poultry Supply",
                    staffName = "Alyn",
                    isAdmin = true,
                    defaultLowStockThreshold = 5.0,
                    rangeStats = RangeSalesStats(
                        horizon = TimeHorizon.WEEK,
                        rangeLabel = "Last 7 Days",
                        totalSales = 34710.0,
                        paidAmount = 31210.0,
                        unpaidAmount = 3500.0,
                        salesCount = 68,
                        expenseTotal = 1400.0,
                        netAmount = 33310.0
                    ),
                    dashboardHorizon = TimeHorizon.WEEK,
                    products = products,
                    borrowStats = BorrowStats(1000.0, 1, 4),
                    unpaidCustomers = listOf("Mang Juan"),
                    chartData = chartData,
                    chartPeriod = "7D",
                    isOnline = true,
                    pendingSyncCount = 0,
                    isOfflineSyncing = false,
                    isLoading = false,
                    errorMessage = null,
                    onRetryLoad = {},
                    onSyncNow = {},
                    onHorizonChange = {},
                    onPickDateRange = {},
                    onPeriodChange = {},
                    onOpenSettings = {},
                    onEnterPOS = {},
                    onNavigateHistory = {},
                    onNavigateExpenses = {},
                    onNavigateInventory = {}
                )
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun capturePosPhoneLight() {
        val cart = listOf(
            CartItem(products[0], variations.getValue(1).first(), 2.5),
            CartItem(products[4], variations.getValue(5).first(), 1.0)
        )
        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(411), reducedMotion = true) {
                POSScreenContent(
                    products = products,
                    categories = categories,
                    variationsByProduct = variations,
                    cartItems = cart,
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
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun capturePosCurrentOrderLight() {
        val cart = listOf(
            CartItem(products[0], variations.getValue(1).first(), 2.5),
            CartItem(products[4], variations.getValue(5).first(), 1.0)
        )
        val currencyFormatter = java.text.NumberFormat.getCurrencyInstance(java.util.Locale.forLanguageTag("en-PH"))
        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(411), reducedMotion = true) {
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.surface) {
                    POSCartPanelContent(
                        cartItems = cart,
                        stockInfoByProduct = mapOf(
                            1 to ProductStockInfo(StockLevel.IN_STOCK, 45.5, 5.0, 2.5, 48.0),
                            5 to ProductStockInfo(StockLevel.UNTRACKED, null, 5.0, 1.0, 0.0)
                        ),
                        allowCustomPrices = true,
                        enforceStock = true,
                        isProcessing = false,
                        currencyFormatter = currencyFormatter,
                        showCloseButton = true,
                        onClose = {},
                        onRequestClearCart = {},
                        onIncreaseQty = {},
                        onDecreaseQty = {},
                        onSetQty = { _, _ -> },
                        onRemoveItem = {},
                        onEditPrice = { _, _ -> },
                        onCheckoutPaid = {},
                        onCheckoutUnpaid = {},
                        modifier = androidx.compose.ui.Modifier.padding(20.dp)
                    )
                }
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun captureTransactionsPhoneLight() {
        val txs = listOf(
            TransactionRecord(id = 102, customerName = "Mang Juan", timestamp = 1798256000000L, status = "UNPAID", subtotal = 480.0, tax = 0.0, discount = 0.0, totalAmount = 480.0),
            TransactionRecord(id = 101, customerName = null, timestamp = 1798252000000L, status = "PAID", subtotal = 2250.0, tax = 0.0, discount = 0.0, totalAmount = 2250.0)
        )
        val items = listOf(
            TransactionItem(id = 1, transactionId = 102, productId = 1, productName = "Broiler Starter", variationName = "per Kilo", price = 48.0, quantity = 10.0),
            TransactionItem(id = 2, transactionId = 101, productId = 1, productName = "Broiler Starter", variationName = "50kg Sack", price = 2250.0, quantity = 1.0)
        )
        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(411), reducedMotion = true) {
                TransactionsScreenContent(
                    filteredTxs = txs,
                    allTxs = txs,
                    allItems = items,
                    unpaidCustomers = listOf("Mang Juan"),
                    isAdmin = true,
                    canMarkPaid = true,
                    historyHorizon = TimeHorizon.ALL,
                    startDateFilter = null,
                    endDateFilter = null,
                    dateFilter = null,
                    statusFilter = null,
                    customerFilter = null,
                    rangeSummary = RangeSalesSummary(2730.0, 2250.0, 480.0, 2, "All Time"),
                    sortOrder = "newest",
                    isLoading = false,
                    errorMessage = null,
                    onSortOrderChange = {},
                    onHorizonChange = {},
                    onOpenDateRangePicker = {},
                    onStatusFilterChange = {},
                    onCustomerFilterChange = {},
                    onClearFilters = {},
                    onOpenCustomersDialog = {},
                    onMarkPaid = {},
                    onVoid = {},
                    onDelete = {},
                    onRetryLoad = {}
                )
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun captureInventoryBulkPhoneLight() {
        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(411), reducedMotion = true) {
                InventoryScreenContent(
                    products = products,
                    categories = categories,
                    variationsByProduct = variations,
                    defaultLowStockThreshold = 5.0,
                    searchQuery = "",
                    selectedCategory = null,
                    stockFilter = InventoryStockFilter.ALL,
                    isLoading = false,
                    errorMessage = null,
                    isSelectionMode = true,
                    selectedProductIds = setOf(1, 3),
                    onSearchQueryChange = {},
                    onSelectCategory = {},
                    onSelectStockFilter = {},
                    onClearFilters = {},
                    onAddProduct = {},
                    onEditProduct = {},
                    onRetryLoad = {}
                )
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun captureCashLogOperationalAndBorrowsLight() {
        val opExp = OperationalExpense(id = 1, title = "B-Meg Feeds Delivery (25 sacks)", amount = 18500.0, note = "North Poultry Dist.", timestamp = 1798170000000L)
        val daily = OperationalDailySummary(
            dateString = "2026-12-26",
            displayDate = "Dec 26, 2026",
            timestamp = 1798256000000L,
            storeExpense = 18500.0,
            employeeExpense = 300.0,
            totalExpense = 18800.0,
            sales = 24200.0,
            netProfit = 5400.0,
            isProfitable = true,
            orderCount = 32,
            storeExpenses = listOf(opExp),
            employeeExpenses = listOf(CashOutEntry(id = 1, cashierName = "Luigi", amount = 300.0))
        )
        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(411), reducedMotion = true) {
                CashLogScreenContent(
                    activeTab = "OPERATIONAL",
                    isAdmin = true,
                    currentRole = Role.ADMIN,
                    currentCashierName = "Alyn",
                    entries = emptyList(),
                    allEntriesCount = 1,
                    todayTotal = 300.0,
                    dateFilter = null,
                    operationalReport = OperationalReportSummary(
                        rangeLabel = "All Time",
                        totalSales = 24200.0,
                        totalStoreExpenses = 18500.0,
                        totalEmployeeExpenses = 300.0,
                        totalExpenses = 18800.0,
                        netProfit = 5400.0,
                        isProfitable = true,
                        profitMargin = 22.3,
                        recoveryRate = 128.7,
                        totalOrders = 32,
                        dailySummaries = listOf(daily),
                        filteredStoreExpenses = listOf(opExp)
                    ),
                    operationalHorizon = TimeHorizon.ALL,
                    operationalCustomStartDate = null,
                    operationalCustomEndDate = null,
                    operationalCycles = listOf(
                        OperationalCycleSummary(opExp, 1798170000000L, null, 24200.0, 32, 300.0, 18800.0, 5400.0, 128.7, true)
                    ),
                    capitalRecoveryOverview = CapitalRecoveryOverview(5400.0, true, 0.0, 128.7, 0, 0.0, 1),
                    isLoading = false,
                    errorMessage = null,
                    onSelectTab = {},
                    onOpenDatePicker = {},
                    onClearDateFilter = {},
                    onAddCashOut = {},
                    onEditCashOut = {},
                    onDeleteCashOut = {},
                    onSelectOperationalHorizon = {},
                    onOpenOperationalDateRange = {},
                    onAddOperationalExpense = {},
                    onEditOperationalExpense = {},
                    onDeleteOperationalExpense = {},
                    onRetryLoad = {},
                    borrowEntries = listOf(BorrowEntry(id = 1, borrowerName = "Ate Liza", amount = 500.0)),
                    borrowStats = BorrowStats(500.0, 1, 3)
                )
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun capturePosPhoneExtraLargeText() {
        val cart = listOf(
            CartItem(products[0], variations.getValue(1).first(), 2.5),
            CartItem(products[4], variations.getValue(5).first(), 1.0)
        )
        composeRule.setContent {
            MyApplicationTheme(
                darkTheme = false,
                fontScale = AppFontScale.EXTRA_LARGE,
                windowInfo = calculateWindowInfo(411),
                reducedMotion = true
            ) {
                POSScreenContent(
                    products = products,
                    categories = categories,
                    variationsByProduct = variations,
                    cartItems = cart,
                    storeSettings = StoreSettings(),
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
        composeRule.onRoot().captureRoboImage()
    }
}
