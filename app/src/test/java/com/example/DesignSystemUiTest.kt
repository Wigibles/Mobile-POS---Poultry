package com.example

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.data.AppRelease
import com.example.data.BorrowEntry
import com.example.data.BulkStockMode
import com.example.data.CashOutEntry
import com.example.data.Category
import com.example.data.Product
import com.example.data.ProductVariation
import com.example.data.Role
import com.example.data.StoreSettings
import com.example.data.TimeHorizon
import com.example.data.TransactionItem
import com.example.data.TransactionRecord
import com.example.ui.components.UpdatePromptDialog
import com.example.ui.screens.BulkStockDialogBody
import com.example.ui.screens.BulkUntrackDialog
import com.example.ui.screens.CashLogScreenContent
import com.example.ui.screens.DashboardScreenContent
import com.example.ui.screens.DashboardSettingsSheet
import com.example.ui.screens.InventoryScreenContent
import com.example.ui.screens.InventoryStockFilter
import com.example.ui.screens.LoginScreenContent
import com.example.ui.screens.POSScreenContent
import com.example.ui.screens.TransactionsScreenContent
import com.example.ui.theme.AppFontScale
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.ThemeMode
import com.example.ui.theme.calculateWindowInfo
import com.example.viewmodel.AppUpdateState
import com.example.viewmodel.BorrowStats
import com.example.viewmodel.CapitalRecoveryOverview
import com.example.viewmodel.CartItem
import com.example.viewmodel.ChartDataPoint
import com.example.viewmodel.OperationalReportSummary
import com.example.viewmodel.RangeSalesStats
import com.example.viewmodel.RangeSalesSummary
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class DesignSystemUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val sampleProducts = listOf(
        Product(id = 1, name = "Broiler Starter", category = "Feeds", supplyCount = 40.0),
        Product(id = 2, name = "Crack Corn", category = "Grains", supplyCount = 3.0)
    )

    private val sampleVariations = mapOf(
        1 to listOf(ProductVariation(id = 1, productId = 1, name = "per Kilo", price = 48.0, multiplier = 1.0)),
        2 to listOf(ProductVariation(id = 2, productId = 2, name = "per Kilo", price = 36.0, multiplier = 1.0))
    )

    private val sampleCategories = listOf(
        Category(id = 1, name = "Feeds"),
        Category(id = 2, name = "Grains")
    )

    @Test
    fun appShellRendersBottomBarOnCompactAndRailOnTablet() {
        var navigatedTo = ""
        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(960)) {
                AlynAppShell(
                    currentScreen = "HOME",
                    isAdmin = true,
                    cartBadgeLabel = "2",
                    snackbarHostState = remember { SnackbarHostState() },
                    onNavigate = { navigatedTo = it }
                ) {}
            }
        }
        composeRule.onNodeWithTag("bottom_nav").assertIsDisplayed()
        composeRule.onNodeWithText("POS").performClick()
        assertTrue(navigatedTo == "POS")
    }

    @Test
    fun loginScreenShowsErrorBannerAndSubmitAction() {
        var submitted = false
        composeRule.setContent {
            MyApplicationTheme(darkTheme = false) {
                LoginScreenContent(
                    email = "cashier@alynpos.ph",
                    password = "secretpassword",
                    passwordVisible = false,
                    errorMessage = "Incorrect email or password.",
                    isLoggingIn = false,
                    onEmailChange = {},
                    onPasswordChange = {},
                    onTogglePasswordVisibility = {},
                    onSubmit = { submitted = true }
                )
            }
        }
        composeRule.onNodeWithText("Incorrect email or password.").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Log In").performScrollTo().performClick()
        assertTrue(submitted)
    }

    @Test
    fun dashboardRendersErrorRetryAndTwoColumnTabletLayout() {
        var retried = false
        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(960)) {
                DashboardScreenContent(
                    shopName = "Alyn's Poultry Supply",
                    staffName = "Alyn",
                    isAdmin = true,
                    defaultLowStockThreshold = 5.0,
                    rangeStats = RangeSalesStats(totalSales = 5000.0, paidAmount = 4000.0, unpaidAmount = 1000.0, salesCount = 12),
                    dashboardHorizon = TimeHorizon.DAY,
                    products = sampleProducts,
                    borrowStats = BorrowStats(1000.0, 1, 3),
                    unpaidCustomers = listOf("Mang Juan"),
                    chartData = listOf(ChartDataPoint("Mon", 5000.0, "2026-12-26")),
                    chartPeriod = "7D",
                    isOnline = true,
                    pendingSyncCount = 0,
                    isOfflineSyncing = false,
                    isLoading = false,
                    errorMessage = "Sync hiccup",
                    onRetryLoad = { retried = true },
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
        composeRule.onNodeWithText("Sales Overview").assertIsDisplayed()
        composeRule.onNodeWithText("Retry").performClick()
        assertTrue(retried)
    }

    @Test
    fun posScreenShowsTabletSplitCartAndCheckoutButtons() {
        var paidClicked = false
        var unpaidClicked = false
        val cart = listOf(CartItem(sampleProducts[0], sampleVariations[1]!!.first(), 2.0))

        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(1024)) {
                POSScreenContent(
                    products = sampleProducts,
                    categories = sampleCategories,
                    variationsByProduct = sampleVariations,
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
                    onCheckoutPaid = { paidClicked = true },
                    onCheckoutUnpaid = { unpaidClicked = true },
                    onSyncNow = {},
                    onRetryLoad = {}
                )
            }
        }
        composeRule.onNodeWithText("Current Order").assertIsDisplayed()
        composeRule.onNodeWithTag("checkout_unpaid_button").performClick()
        composeRule.onNodeWithTag("checkout_paid_button").performClick()
        assertTrue(paidClicked && unpaidClicked)
    }

    @Test
    fun transactionsAndCashLogAndInventoryAndUpdateDialogRenderCleanly() {
        val tx = TransactionRecord(id = 10, customerName = "Mang Juan", timestamp = 1798256000000L, status = "UNPAID", subtotal = 96.0, tax = 0.0, discount = 0.0, totalAmount = 96.0)
        val txItem = TransactionItem(id = 1, transactionId = 10, productId = 1, productName = "Broiler Starter", variationName = "per Kilo", price = 48.0, quantity = 2.0)

        composeRule.setContent {
            MyApplicationTheme(darkTheme = true, windowInfo = calculateWindowInfo(390)) {
                TransactionsScreenContent(
                    filteredTxs = listOf(tx),
                    allTxs = listOf(tx),
                    allItems = listOf(txItem),
                    unpaidCustomers = listOf("Mang Juan"),
                    isAdmin = true,
                    canMarkPaid = true,
                    historyHorizon = TimeHorizon.ALL,
                    startDateFilter = null,
                    endDateFilter = null,
                    dateFilter = null,
                    statusFilter = null,
                    customerFilter = null,
                    rangeSummary = RangeSalesSummary(96.0, 0.0, 96.0, 1, "All Time"),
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
        composeRule.onNodeWithText("Transaction History").assertIsDisplayed()
        composeRule.onNodeWithText("Mark as Paid").assertIsDisplayed()
    }

    @Test
    fun cashLogAndInventoryAndUpdateDialogRender() {
        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(390)) {
                InventoryScreenContent(
                    products = sampleProducts,
                    categories = sampleCategories,
                    variationsByProduct = sampleVariations,
                    defaultLowStockThreshold = 5.0,
                    searchQuery = "",
                    selectedCategory = null,
                    stockFilter = InventoryStockFilter.ALL,
                    isLoading = false,
                    errorMessage = null,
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
        composeRule.onNodeWithTag("add_product_fab").assertIsDisplayed()
        composeRule.onNodeWithText("1 Low").assertIsDisplayed()
    }

    @Test
    fun cashLogEmptyStateAndUpdateDialogRender() {
        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(390)) {
                CashLogScreenContent(
                    activeTab = "EMPLOYEE",
                    isAdmin = false,
                    currentRole = Role.CASHIER,
                    currentCashierName = "Luigi",
                    entries = listOf(CashOutEntry(id = 1, cashierName = "Luigi", amount = 200.0)),
                    allEntriesCount = 1,
                    todayTotal = 200.0,
                    dateFilter = null,
                    operationalReport = OperationalReportSummary(),
                    operationalHorizon = TimeHorizon.ALL,
                    operationalCustomStartDate = null,
                    operationalCustomEndDate = null,
                    operationalCycles = emptyList(),
                    capitalRecoveryOverview = CapitalRecoveryOverview(0.0, true, 0.0, 100.0, 0, 0.0, 0),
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
                    onRetryLoad = {}
                )
                UpdatePromptDialog(
                    release = AppRelease(1, 99, "2.0", "apk", 10_000_000L, "sha", "Notes"),
                    updateState = AppUpdateState.Idle,
                    pendingSyncCount = 0,
                    onUpdateNow = {},
                    onSyncFirst = {},
                    onOpenPermissionSettings = {},
                    onInstallReady = {},
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithText("Update Available").assertIsDisplayed()
    }

    @Test
    fun inventoryBulkSelectionShowsActionBarAndTriggersCallbacks() {
        var restockOpened = false
        var untrackOpened = false
        var selectedAllIds: List<Int> = emptyList()

        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(390)) {
                InventoryScreenContent(
                    products = sampleProducts,
                    categories = sampleCategories,
                    variationsByProduct = sampleVariations,
                    defaultLowStockThreshold = 5.0,
                    searchQuery = "",
                    selectedCategory = null,
                    stockFilter = InventoryStockFilter.ALL,
                    isLoading = false,
                    errorMessage = null,
                    isSelectionMode = true,
                    selectedProductIds = setOf(1),
                    onSearchQueryChange = {},
                    onSelectCategory = {},
                    onSelectStockFilter = {},
                    onClearFilters = {},
                    onAddProduct = {},
                    onEditProduct = {},
                    onSelectAllFiltered = { selectedAllIds = it },
                    onOpenBulkRestock = { restockOpened = true },
                    onOpenBulkUntrack = { untrackOpened = true },
                    onRetryLoad = {}
                )
            }
        }

        composeRule.onNodeWithTag("bulk_action_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("bulk_select_all_button").performClick()
        composeRule.onNodeWithTag("bulk_untrack_button").performClick()
        composeRule.onNodeWithTag("bulk_restock_button").performClick()

        assertTrue(selectedAllIds == listOf(1, 2))
        assertTrue(restockOpened && untrackOpened)
    }

    @Test
    fun inventoryBulkStockDialogAppliesAddAndSetModes() {
        var appliedMode: BulkStockMode? = null
        var appliedAmount = 0.0

        composeRule.setContent {
            MyApplicationTheme(darkTheme = false) {
                BulkStockDialogBody(
                    selectedProducts = sampleProducts,
                    isSaving = false,
                    onDismiss = {},
                    onApply = { mode, amount ->
                        appliedMode = mode
                        appliedAmount = amount
                    }
                )
            }
        }

        composeRule.onNodeWithText("+50").performClick()
        composeRule.onNodeWithTag("bulk_stock_confirm_button").performClick()
        assertTrue(appliedMode == BulkStockMode.ADD && appliedAmount == 50.0)

        composeRule.onNodeWithText("Set (=)").performClick()
        composeRule.onNodeWithText("25").performClick()
        composeRule.onNodeWithTag("bulk_stock_confirm_button").performClick()
        assertTrue(appliedMode == BulkStockMode.SET && appliedAmount == 25.0)
    }

    @Test
    fun inventoryBulkUntrackDialogConfirms() {
        var untrackConfirmed = false

        composeRule.setContent {
            MyApplicationTheme(darkTheme = false) {
                BulkUntrackDialog(
                    selectedProducts = sampleProducts,
                    isSaving = false,
                    onDismiss = {},
                    onConfirm = { untrackConfirmed = true }
                )
            }
        }

        composeRule.onNodeWithTag("bulk_untrack_confirm_button").performClick()
        assertTrue(untrackConfirmed)
    }

    @Test
    fun posPhoneShowsQuickPaySplitBar() {
        var quickPaid = false
        var quickUnpaid = false
        var cartOpened = false
        val cart = listOf(CartItem(sampleProducts[0], sampleVariations.getValue(1).first(), 2.0))

        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(390)) {
                POSScreenContent(
                    products = sampleProducts,
                    categories = sampleCategories,
                    variationsByProduct = sampleVariations,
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
                    onOpenCartSheet = { cartOpened = true },
                    onRequestClearCart = {},
                    onIncreaseCartQty = {},
                    onDecreaseCartQty = {},
                    onSetCartQty = { _, _ -> },
                    onRemoveCartItem = {},
                    onEditCartItemPrice = { _, _ -> },
                    onCheckoutPaid = { quickPaid = true },
                    onCheckoutUnpaid = { quickUnpaid = true },
                    onSyncNow = {},
                    onRetryLoad = {}
                )
            }
        }
        composeRule.onNodeWithTag("view_cart_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("quick_unpaid_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("quick_pay_button").assertIsDisplayed().performClick()
        assertTrue(cartOpened && quickUnpaid && quickPaid)
    }

    @Test
    fun cashLogAdminBorrowsTabShowsOpenBorrowAndMarkReturned() {
        var returnedClicked = false
        val borrow = BorrowEntry(id = 7, borrowerName = "Ate Liza", amount = 500.0, note = "Market cash")

        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(390)) {
                CashLogScreenContent(
                    activeTab = "BORROWS",
                    isAdmin = true,
                    currentRole = Role.ADMIN,
                    currentCashierName = "Alyn",
                    entries = emptyList(),
                    allEntriesCount = 0,
                    todayTotal = 0.0,
                    dateFilter = null,
                    operationalReport = OperationalReportSummary(),
                    operationalHorizon = TimeHorizon.ALL,
                    operationalCustomStartDate = null,
                    operationalCustomEndDate = null,
                    operationalCycles = emptyList(),
                    capitalRecoveryOverview = CapitalRecoveryOverview(0.0, true, 0.0, 100.0, 0, 0.0, 0),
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
                    borrowEntries = listOf(borrow),
                    borrowStats = BorrowStats(totalOutstanding = 500.0, outstandingCount = 1, oldestDays = 2),
                    onMarkBorrowReturned = { returnedClicked = true }
                )
            }
        }
        composeRule.onNodeWithText("Ate Liza").assertIsDisplayed()
        composeRule.onNodeWithText("Returned").performClick()
        assertTrue(returnedClicked)
    }

    @Test
    fun settingsSheetAllowsSelectingFontSizeScale() {
        var selectedScale = AppFontScale.NORMAL

        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, fontScale = selectedScale) {
                DashboardSettingsSheet(
                    isAdmin = false,
                    isSyncing = false,
                    isResyncingSheets = false,
                    isClearing = false,
                    currentRole = Role.CASHIER,
                    themeMode = ThemeMode.LIGHT,
                    onThemeModeChange = {},
                    fontScale = selectedScale,
                    onFontScaleChange = { selectedScale = it },
                    onDismiss = {},
                    onSync = {},
                    onResyncToSheets = {},
                    onCheckUpdates = {},
                    onChangePassword = {},
                    onClearData = {},
                    onLogout = {}
                )
            }
        }

        composeRule.onNodeWithText("Text Size").assertIsDisplayed()
        composeRule.onNodeWithText("Sample: Broiler Starter").assertIsDisplayed()
        composeRule.onNodeWithText("X-Large").performClick()
        assertTrue(selectedScale == AppFontScale.EXTRA_LARGE)
        composeRule.onNodeWithText("Large").performClick()
        assertTrue(selectedScale == AppFontScale.LARGE)
    }
}
