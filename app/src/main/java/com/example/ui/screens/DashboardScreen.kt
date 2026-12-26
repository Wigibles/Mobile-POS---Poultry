package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.Product
import com.example.data.Role
import com.example.data.TimeHorizon
import com.example.data.shopDateFormat
import com.example.ui.theme.*
import com.example.viewmodel.BorrowStats
import com.example.viewmodel.ChartDataPoint
import com.example.viewmodel.POSViewModel
import com.example.viewmodel.RangeSalesStats
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    viewModel: POSViewModel,
    onEnterPOS: () -> Unit,
    modifier: Modifier = Modifier,
    themeMode: ThemeMode = ThemeMode.LIGHT,
    onThemeModeChange: (ThemeMode) -> Unit = {},
    fontScale: com.example.ui.theme.AppFontScale = com.example.ui.theme.AppFontScale.NORMAL,
    onFontScaleChange: (com.example.ui.theme.AppFontScale) -> Unit = {}
) {
    val rangeStats by viewModel.dashboardRangeStats.collectAsStateWithLifecycle()
    val dashboardHorizon by viewModel.dashboardHorizon.collectAsStateWithLifecycle()
    val productList by viewModel.products.collectAsStateWithLifecycle()
    val borrowStats by viewModel.borrowStats.collectAsStateWithLifecycle()
    val unpaidCustomers by viewModel.unpaidCustomers.collectAsStateWithLifecycle()
    val chartData by viewModel.salesChartData.collectAsStateWithLifecycle()
    val chartPeriod by viewModel.chartPeriod.collectAsStateWithLifecycle()
    val storeSettings by viewModel.storeSettings.collectAsStateWithLifecycle()
    val currentRole by viewModel.currentRole.collectAsStateWithLifecycle()
    val currentCashierName by viewModel.currentCashierName.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val pendingSyncCount by viewModel.pendingSyncCount.collectAsStateWithLifecycle()
    val isOfflineSyncing by viewModel.isOfflineSyncing.collectAsStateWithLifecycle()
    val isLoading by viewModel.isTransactionsLoading.collectAsStateWithLifecycle()
    val lastDataError by viewModel.lastDataError.collectAsStateWithLifecycle()
    val isClearing by viewModel.isClearingData.collectAsStateWithLifecycle()
    val isSyncing by viewModel.isSyncing.collectAsStateWithLifecycle()
    val isResyncingSheets by viewModel.isResyncingSheets.collectAsStateWithLifecycle()

    val dateOnlyFormat = remember { shopDateFormat("yyyy-MM-dd") }
    val isAdmin = currentRole == Role.ADMIN

    var showDashboardDateRangePicker by rememberSaveable { mutableStateOf(false) }
    val dashboardDateRangePickerState = rememberDateRangePickerState()

    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showClearDialog by rememberSaveable { mutableStateOf(false) }
    var showChangePassword by rememberSaveable { mutableStateOf(false) }

    DashboardScreenContent(
        shopName = storeSettings.shopName.ifBlank { "Alyn's Poultry Supply" },
        staffName = currentCashierName,
        isAdmin = isAdmin,
        defaultLowStockThreshold = storeSettings.lowStockThreshold,
        rangeStats = rangeStats,
        dashboardHorizon = dashboardHorizon,
        products = productList,
        borrowStats = borrowStats,
        unpaidCustomers = unpaidCustomers,
        chartData = chartData,
        chartPeriod = chartPeriod,
        isOnline = isOnline,
        pendingSyncCount = pendingSyncCount,
        isOfflineSyncing = isOfflineSyncing,
        isLoading = isLoading,
        errorMessage = lastDataError,
        onRetryLoad = { viewModel.retryLoadData() },
        onSyncNow = { viewModel.syncNow() },
        onHorizonChange = { viewModel.setDashboardHorizon(it) },
        onPickDateRange = { showDashboardDateRangePicker = true },
        onPeriodChange = { viewModel.setChartPeriod(it) },
        onOpenSettings = { showSettings = true },
        onEnterPOS = onEnterPOS,
        onNavigateHistory = { viewModel.navigateTo("TRANSACTIONS") },
        onNavigateExpenses = { viewModel.navigateTo("CASH_LOG") },
        onNavigateInventory = { if (isAdmin) viewModel.navigateTo("INVENTORY") else onEnterPOS() },
        modifier = modifier
    )

    if (showDashboardDateRangePicker) {
        DatePickerDialog(
            onDismissRequest = { showDashboardDateRangePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val startMillis = dashboardDateRangePickerState.selectedStartDateMillis
                        val endMillis = dashboardDateRangePickerState.selectedEndDateMillis ?: startMillis
                        if (startMillis != null) {
                            val startStr = dateOnlyFormat.format(Date(startMillis))
                            val endStr = if (endMillis != null) dateOnlyFormat.format(Date(endMillis)) else startStr
                            viewModel.setDashboardHorizon(TimeHorizon.CUSTOM, startStr, endStr)
                        }
                        showDashboardDateRangePicker = false
                    },
                    enabled = dashboardDateRangePickerState.selectedStartDateMillis != null
                ) { Text("Apply") }
            },
            dismissButton = {
                TextButton(onClick = {
                    viewModel.setDashboardHorizon(TimeHorizon.DAY, null, null)
                    showDashboardDateRangePicker = false
                }) { Text("Reset") }
            }
        ) {
            DateRangePicker(
                state = dashboardDateRangePickerState,
                title = { Text("Select Date Range", modifier = Modifier.padding(start = 24.dp, top = 16.dp)) },
                showModeToggle = false
            )
        }
    }

    if (showSettings) {
        DashboardSettingsSheet(
            isAdmin = isAdmin,
            isSyncing = isSyncing,
            isResyncingSheets = isResyncingSheets,
            isClearing = isClearing,
            currentRole = currentRole,
            themeMode = themeMode,
            onThemeModeChange = onThemeModeChange,
            fontScale = fontScale,
            onFontScaleChange = onFontScaleChange,
            onDismiss = { showSettings = false },
            onSync = {
                viewModel.syncData { total ->
                    viewModel.notifyUser("Cloud sync OK · $total total record(s) verified.")
                }
            },
            onResyncToSheets = { viewModel.resyncToSheets() },
            onCheckUpdates = {
                showSettings = false
                viewModel.checkForAppUpdate(manual = true)
            },
            onChangePassword = { showChangePassword = true },
            onClearData = { showClearDialog = true },
            onLogout = {
                viewModel.logout()
                showSettings = false
            }
        )
    }

    if (showChangePassword) {
        ChangePasswordDialog(
            onSubmit = { newPassword, onResult ->
                viewModel.changePassword(newPassword) { success, message ->
                    if (success) {
                        viewModel.notifyUser("Password updated.")
                        showChangePassword = false
                    }
                    onResult(success, message)
                }
            },
            onDismiss = { showChangePassword = false }
        )
    }

    if (showClearDialog) {
        ClearDataDialog(
            isClearing = isClearing,
            onDismiss = { showClearDialog = false },
            onConfirm = {
                viewModel.clearAllData { count ->
                    showClearDialog = false
                    showSettings = false
                    viewModel.notifyUser("$count records deleted.")
                }
            }
        )
    }
}

@Composable
fun DashboardScreenContent(
    shopName: String,
    staffName: String?,
    isAdmin: Boolean,
    defaultLowStockThreshold: Double,
    rangeStats: RangeSalesStats,
    dashboardHorizon: TimeHorizon,
    products: List<Product>,
    borrowStats: BorrowStats,
    unpaidCustomers: List<String>,
    chartData: List<ChartDataPoint>,
    chartPeriod: String,
    isOnline: Boolean,
    pendingSyncCount: Int,
    isOfflineSyncing: Boolean,
    isLoading: Boolean,
    errorMessage: String?,
    onRetryLoad: () -> Unit,
    onSyncNow: () -> Unit,
    onHorizonChange: (TimeHorizon) -> Unit,
    onPickDateRange: () -> Unit,
    onPeriodChange: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onEnterPOS: () -> Unit,
    onNavigateHistory: () -> Unit,
    onNavigateExpenses: () -> Unit,
    onNavigateInventory: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currencyFormatter = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    val spacing = AlynTheme.spacing
    val windowInfo = AlynTheme.windowInfo
    val shellBottomPadding = LocalShellBottomPadding.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = windowInfo.horizontalPadding, vertical = spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.md)
    ) {
        DashboardHeader(
            shopName = shopName,
            staffName = staffName,
            isAdmin = isAdmin,
            onEnterPOS = onEnterPOS,
            onSettingsClick = onOpenSettings
        )

        AlynSyncBanner(
            isOnline = isOnline,
            pendingCount = pendingSyncCount,
            isSyncing = isOfflineSyncing,
            onSyncNow = onSyncNow
        )

        if (errorMessage != null) {
            AlynErrorBanner(message = errorMessage, onRetry = onRetryLoad)
        }

        if (isLoading && products.isEmpty() && rangeStats.salesCount == 0) {
            AlynLoadingState(message = "Loading dashboard snapshot…", cardCount = 4)
        } else if (windowInfo.isExpanded) {
            // Adaptive Tablet Two-Column Dashboard
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.lg),
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(spacing.md)
                ) {
                    HeroSalesCard(
                        rangeLabel = rangeStats.rangeLabel,
                        totalSales = rangeStats.totalSales,
                        paidAmount = rangeStats.paidAmount,
                        unpaidAmount = rangeStats.unpaidAmount,
                        formatter = currencyFormatter,
                        selectedHorizon = dashboardHorizon,
                        onHorizonChange = onHorizonChange,
                        onPickDate = onPickDateRange
                    )

                    DashboardKpiGrid(
                        rangeStats = rangeStats,
                        borrowStats = borrowStats,
                        isAdmin = isAdmin,
                        currencyFormatter = currencyFormatter,
                        onOpenTransactions = onNavigateHistory,
                        onOpenExpenses = onNavigateExpenses
                    )

                    if (unpaidCustomers.isNotEmpty()) {
                        UnpaidCustomersBanner(
                            unpaidCustomers = unpaidCustomers,
                            onClick = onNavigateHistory
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1.1f),
                    verticalArrangement = Arrangement.spacedBy(spacing.md)
                ) {
                    ModernSalesChart(
                        chartData = chartData,
                        chartPeriod = chartPeriod,
                        onPeriodChange = onPeriodChange,
                        onViewAll = onNavigateHistory
                    )

                    DashboardProductsSection(
                        products = products,
                        defaultLowStockThreshold = defaultLowStockThreshold,
                        isAdmin = isAdmin,
                        onProductClick = if (isAdmin) onNavigateInventory else onEnterPOS,
                        onViewAll = onNavigateInventory
                    )
                }
            }
        } else {
            // Compact & Medium Single-Column Dashboard
            HeroSalesCard(
                rangeLabel = rangeStats.rangeLabel,
                totalSales = rangeStats.totalSales,
                paidAmount = rangeStats.paidAmount,
                unpaidAmount = rangeStats.unpaidAmount,
                formatter = currencyFormatter,
                selectedHorizon = dashboardHorizon,
                onHorizonChange = onHorizonChange,
                onPickDate = onPickDateRange
            )

            DashboardKpiGrid(
                rangeStats = rangeStats,
                borrowStats = borrowStats,
                isAdmin = isAdmin,
                currencyFormatter = currencyFormatter,
                onOpenTransactions = onNavigateHistory,
                onOpenExpenses = onNavigateExpenses
            )

            if (unpaidCustomers.isNotEmpty()) {
                UnpaidCustomersBanner(
                    unpaidCustomers = unpaidCustomers,
                    onClick = onNavigateHistory
                )
            }

            DashboardProductsSection(
                products = products,
                defaultLowStockThreshold = defaultLowStockThreshold,
                isAdmin = isAdmin,
                onProductClick = if (isAdmin) onNavigateInventory else onEnterPOS,
                onViewAll = onNavigateInventory
            )

            ModernSalesChart(
                chartData = chartData,
                chartPeriod = chartPeriod,
                onPeriodChange = onPeriodChange,
                onViewAll = onNavigateHistory
            )
        }

        Spacer(Modifier.height(shellBottomPadding + spacing.md))
    }
}

@Composable
private fun DashboardHeader(
    shopName: String,
    staffName: String?,
    isAdmin: Boolean,
    onEnterPOS: () -> Unit,
    onSettingsClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AlynBrandMark(size = 42.dp, iconSize = 21.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = shopName,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val roleTag = if (isAdmin) "Owner / Admin" else "Cashier"
            val sub = if (!staffName.isNullOrBlank()) "$staffName · $roleTag" else roleTag
            Text(
                text = sub,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (AlynTheme.windowInfo.isMediumOrLarger) {
            Button(
                onClick = onEnterPOS,
                shape = CircleShape,
                modifier = Modifier.height(48.dp)
            ) {
                Icon(Icons.Default.PointOfSale, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Open POS", style = MaterialTheme.typography.labelLarge)
            }
        }

        Surface(
            onClick = onSettingsClick,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.size(48.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = "Settings",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(21.dp)
                )
            }
        }
    }
}

@Composable
private fun HeroSalesCard(
    rangeLabel: String,
    totalSales: Double,
    paidAmount: Double,
    unpaidAmount: Double,
    formatter: NumberFormat,
    selectedHorizon: TimeHorizon,
    onHorizonChange: (TimeHorizon) -> Unit,
    onPickDate: () -> Unit
) {
    val alynColors = AlynTheme.colors

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        colors = listOf(alynColors.heroGradientStart, alynColors.heroGradientEnd)
                    )
                )
                .padding(20.dp)
        ) {
            Column {
                // Time Horizon Presets Row — strict ≥48dp targets + TalkBack selectableGroup semantics
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .background(alynColors.heroTrackSurface)
                        .selectableGroup()
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(
                        TimeHorizon.DAY to "Day",
                        TimeHorizon.WEEK to "Week",
                        TimeHorizon.THIRTY_DAYS to "30D",
                        TimeHorizon.MTD to "MTD"
                    ).forEach { (horizon, label) ->
                        val isSelected = selectedHorizon == horizon
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(MaterialTheme.shapes.extraSmall)
                                .background(
                                    if (isSelected) MaterialTheme.colorScheme.surface else Color.Transparent
                                )
                                .selectable(
                                    selected = isSelected,
                                    role = SemanticsRole.Tab,
                                    onClick = { onHorizonChange(horizon) }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = if (isSelected) MaterialTheme.colorScheme.primary else alynColors.onHero
                            )
                        }
                    }

                    val isCustom = selectedHorizon == TimeHorizon.CUSTOM
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(MaterialTheme.shapes.extraSmall)
                            .background(
                                if (isCustom) MaterialTheme.colorScheme.surface else Color.Transparent
                            )
                            .clickable(onClickLabel = "Select custom date range", onClick = onPickDate),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.CalendarMonth,
                            contentDescription = "Select custom date range",
                            tint = if (isCustom) MaterialTheme.colorScheme.primary else alynColors.onHero,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(alynColors.chartPeak)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = rangeLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = alynColors.onHeroMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(Modifier.height(6.dp))

                AnimatedCounterText(
                    value = totalSales,
                    format = { formatPeso(formatter, it) },
                    style = MaterialTheme.typography.displaySmall,
                    color = alynColors.onHero
                )

                Spacer(Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HeroMetricChip(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Default.Payments,
                        label = "Paid",
                        amount = paidAmount,
                        formatter = formatter
                    )
                    HeroMetricChip(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Default.CreditCard,
                        label = "Unpaid (Utang)",
                        amount = unpaidAmount,
                        formatter = formatter
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroMetricChip(
    icon: ImageVector,
    label: String,
    amount: Double,
    formatter: NumberFormat,
    modifier: Modifier = Modifier
) {
    val alynColors = AlynTheme.colors
    Surface(
        color = alynColors.heroChipSurface,
        shape = MaterialTheme.shapes.small,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = alynColors.onHero,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = alynColors.onHeroMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = formatPeso(formatter, amount),
                    style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                    color = alynColors.onHero,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun DashboardKpiGrid(
    rangeStats: RangeSalesStats,
    borrowStats: BorrowStats,
    isAdmin: Boolean,
    currencyFormatter: NumberFormat,
    onOpenTransactions: () -> Unit,
    onOpenExpenses: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val alynColors = AlynTheme.colors

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            DashboardKpiTile(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                icon = Icons.AutoMirrored.Filled.ReceiptLong,
                iconContainerColor = colors.surfaceContainer,
                iconTint = colors.onSurface,
                value = rangeStats.salesCount.toDouble(),
                format = { it.toInt().toString() },
                label = "Transactions",
                subtitle = rangeStats.rangeLabel,
                onClick = onOpenTransactions
            )
            DashboardKpiTile(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                icon = Icons.Default.AccountBalanceWallet,
                iconContainerColor = colors.surfaceContainer,
                iconTint = colors.onSurface,
                value = rangeStats.expenseTotal,
                format = { formatPeso(currencyFormatter, it) },
                label = "Expenses",
                subtitle = rangeStats.rangeLabel,
                onClick = onOpenExpenses
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            DashboardKpiTile(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                icon = Icons.Default.People,
                iconContainerColor = colors.surfaceContainer,
                iconTint = colors.onSurface,
                value = borrowStats.totalOutstanding,
                format = { formatPeso(currencyFormatter, it) },
                label = "Borrows",
                subtitle = if (borrowStats.outstandingCount > 0) {
                    "All open (${borrowStats.outstandingCount}) · oldest ${borrowStats.oldestDays}d"
                } else {
                    "All-time · none open"
                },
                onClick = if (isAdmin) onOpenExpenses else null
            )
            DashboardKpiTile(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                icon = Icons.AutoMirrored.Filled.TrendingUp,
                iconContainerColor = colors.surfaceContainer,
                iconTint = colors.onSurface,
                value = rangeStats.netAmount,
                format = { formatPeso(currencyFormatter, it) },
                label = "Net Income",
                subtitle = "Sales minus expenses",
                valueColor = if (rangeStats.netAmount >= 0) colors.onSurface else alynColors.unpaid,
                onClick = onOpenTransactions
            )
        }
    }
}

@Composable
private fun DashboardKpiTile(
    icon: ImageVector,
    iconContainerColor: Color,
    iconTint: Color,
    value: Double,
    format: (Double) -> String,
    label: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    labelColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: (() -> Unit)? = null
) {
    val cardMod = if (onClick != null) modifier.pressScale(onClick = onClick) else modifier

    Card(
        modifier = cardMod,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Surface(
                modifier = Modifier.size(38.dp),
                shape = CircleShape,
                color = iconContainerColor
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            AnimatedCounterText(
                value = value,
                format = format,
                style = MaterialTheme.typography.headlineSmall,
                color = valueColor
            )

            Spacer(Modifier.height(2.dp))

            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = labelColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun UnpaidCustomersBanner(
    unpaidCustomers: List<String>,
    onClick: () -> Unit
) {
    val alynColors = AlynTheme.colors

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, alynColors.unpaid.copy(alpha = 0.25f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier.size(42.dp),
                shape = CircleShape,
                color = alynColors.unpaidContainer
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.PersonOff,
                        contentDescription = null,
                        tint = alynColors.unpaid,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${unpaidCustomers.size} customer${if (unpaidCustomers.size != 1) "s" else ""} with unpaid balances",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = unpaidCustomers.take(4).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DashboardProductsSection(
    products: List<Product>,
    defaultLowStockThreshold: Double,
    isAdmin: Boolean,
    onProductClick: () -> Unit,
    onViewAll: () -> Unit
) {
    val featuredProducts = remember(products) { products.take(20) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AlynSectionHeader(
            title = "Products",
            badgeText = if (products.isNotEmpty()) "${products.size}" else null,
            actionLabel = if (isAdmin) "View all" else null,
            onAction = if (isAdmin) onViewAll else null
        )

        if (featuredProducts.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Text(
                    text = "No products in catalog yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp)
                )
            }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(
                    items = featuredProducts,
                    key = { it.id },
                    contentType = { "product_snapshot_card" }
                ) { product ->
                    ProductSnapshotCard(
                        product = product,
                        defaultLowStockThreshold = defaultLowStockThreshold,
                        onClick = onProductClick
                    )
                }
            }
        }
    }
}

@Composable
private fun ProductSnapshotCard(
    product: Product,
    defaultLowStockThreshold: Double,
    onClick: () -> Unit
) {
    val alynColors = AlynTheme.colors
    val threshold = product.lowStockThreshold ?: defaultLowStockThreshold
    val supply = product.supplyCount

    Card(
        modifier = Modifier
            .width(156.dp)
            .pressScale(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                AlynProductThumbnail(
                    name = product.name,
                    category = product.category,
                    imageUri = product.imageUri,
                    modifier = Modifier.size(46.dp),
                    iconSize = 22.dp
                )

                if (supply != null) {
                    val (label, fg, bg) = when {
                        supply <= 0.0 -> Triple("Out", alynColors.unpaid, alynColors.unpaidContainer)
                        supply <= threshold -> Triple("Low", alynColors.warningText, alynColors.warningContainer)
                        else -> Triple(
                            if (supply == supply.toLong().toDouble()) "${supply.toLong()}" else String.format(Locale.US, "%.1f", supply),
                            MaterialTheme.colorScheme.onSurfaceVariant,
                            MaterialTheme.colorScheme.surfaceContainer
                        )
                    }
                    StatusPill(text = label, color = fg, containerColor = bg, showDot = false, fontSize = 10.sp)
                }
            }

            Spacer(Modifier.height(10.dp))

            Text(
                text = product.name,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = product.category,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private val PreviewDashboardProducts = listOf(
    Product(id = 1, name = "Broiler Starter Crumble", category = "Feeds", supplyCount = 42.0),
    Product(id = 2, name = "B12 Vit Capsules", category = "Capsule", supplyCount = 3.0),
    Product(id = 3, name = "Crack Corn", category = "3kl", supplyCount = 0.0)
)

private val PreviewChartData = listOf(
    ChartDataPoint("Mon", 3200.0, "2026-12-20"),
    ChartDataPoint("Tue", 4850.0, "2026-12-21"),
    ChartDataPoint("Wed", 2900.0, "2026-12-22"),
    ChartDataPoint("Thu", 6120.0, "2026-12-23"),
    ChartDataPoint("Fri", 5400.0, "2026-12-24"),
    ChartDataPoint("Sat", 7890.0, "2026-12-25"),
    ChartDataPoint("Sun", 4350.0, "2026-12-26")
)

@Preview(name = "Dashboard — Phone Light", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun DashboardLightPreview() {
    MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(390)) {
        DashboardScreenContent(
            shopName = "Alyn's Poultry Supply",
            staffName = "Alyn",
            isAdmin = true,
            defaultLowStockThreshold = 5.0,
            rangeStats = RangeSalesStats(
                horizon = TimeHorizon.DAY,
                rangeLabel = "Today",
                totalSales = 12450.0,
                paidAmount = 10950.0,
                unpaidAmount = 1500.0,
                salesCount = 24,
                expenseTotal = 400.0,
                netAmount = 12050.0
            ),
            dashboardHorizon = TimeHorizon.DAY,
            products = PreviewDashboardProducts,
            borrowStats = BorrowStats(totalOutstanding = 2500.0, outstandingCount = 2, oldestDays = 11),
            unpaidCustomers = listOf("Mang Juan", "Kuya Tony", "Aling Rosa"),
            chartData = PreviewChartData,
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

@Preview(name = "Dashboard — Phone Dark", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun DashboardDarkPreview() {
    MyApplicationTheme(darkTheme = true, windowInfo = calculateWindowInfo(390)) {
        DashboardScreenContent(
            shopName = "Alyn's Poultry Supply",
            staffName = "Luigi",
            isAdmin = false,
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
            products = PreviewDashboardProducts,
            borrowStats = BorrowStats(totalOutstanding = 1000.0, outstandingCount = 1, oldestDays = 4),
            unpaidCustomers = listOf("Mang Juan"),
            chartData = PreviewChartData,
            chartPeriod = "7D",
            isOnline = false,
            pendingSyncCount = 2,
            isOfflineSyncing = false,
            isLoading = false,
            errorMessage = "Couldn't reach Supabase.",
            onRetryLoad = {},
            onSyncNow = {},
            onHorizonChange = {},
            onPickDateRange = {},
            onPeriodChange = {},
            onOpenSettings = {},
            onEnterPOS = {},
            onNavigateHistory = {},
            onNavigateInventory = {},
            onNavigateExpenses = {}
        )
    }
}

@Preview(name = "Dashboard — Tablet Two-Column", showBackground = true, widthDp = 960, heightDp = 640)
@Composable
private fun DashboardTabletPreview() {
    MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(960)) {
        DashboardScreenContent(
            shopName = "Alyn's Poultry Supply",
            staffName = "Alyn",
            isAdmin = true,
            defaultLowStockThreshold = 5.0,
            rangeStats = RangeSalesStats(
                horizon = TimeHorizon.DAY,
                rangeLabel = "Today",
                totalSales = 18920.0,
                paidAmount = 16920.0,
                unpaidAmount = 2000.0,
                salesCount = 31,
                expenseTotal = 600.0,
                netAmount = 18320.0
            ),
            dashboardHorizon = TimeHorizon.DAY,
            products = PreviewDashboardProducts,
            borrowStats = BorrowStats(totalOutstanding = 2500.0, outstandingCount = 2, oldestDays = 11),
            unpaidCustomers = listOf("Mang Juan", "Kuya Tony"),
            chartData = PreviewChartData,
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
