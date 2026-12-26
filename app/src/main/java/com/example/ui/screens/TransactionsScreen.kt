package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.Role
import com.example.data.SupabasePOSRepository.Companion.formatQuantity
import com.example.data.TimeHorizon
import com.example.data.TransactionItem
import com.example.data.TransactionRecord
import com.example.data.shopDateFormat
import com.example.ui.theme.*
import com.example.viewmodel.POSViewModel
import com.example.viewmodel.RangeSalesSummary
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val StringSetSaver = Saver<Set<String>, ArrayList<String>>(
    save = { ArrayList(it) },
    restore = { it.toSet() }
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionsScreen(
    viewModel: POSViewModel,
    modifier: Modifier = Modifier
) {
    val filteredTxs by viewModel.filteredTransactions.collectAsStateWithLifecycle()
    val allTxs by viewModel.transactions.collectAsStateWithLifecycle()
    val allItems by viewModel.allTransactionItems.collectAsStateWithLifecycle()
    val unpaidCustomers by viewModel.unpaidCustomers.collectAsStateWithLifecycle()
    val currentRole by viewModel.currentRole.collectAsStateWithLifecycle()
    val storeSettings by viewModel.storeSettings.collectAsStateWithLifecycle()
    val startDateFilter by viewModel.historyStartDateFilter.collectAsStateWithLifecycle()
    val endDateFilter by viewModel.historyEndDateFilter.collectAsStateWithLifecycle()
    val dateFilter by viewModel.historyDateFilter.collectAsStateWithLifecycle()
    val statusFilter by viewModel.historyStatusFilter.collectAsStateWithLifecycle()
    val customerFilter by viewModel.historyCustomerFilter.collectAsStateWithLifecycle()
    val historyHorizon by viewModel.historyHorizon.collectAsStateWithLifecycle()
    val rangeSummary by viewModel.historyRangeSummary.collectAsStateWithLifecycle()
    val isLoading by viewModel.isTransactionsLoading.collectAsStateWithLifecycle()
    val lastDataError by viewModel.lastDataError.collectAsStateWithLifecycle()

    val isAdmin = currentRole == Role.ADMIN
    val canMarkPaid = isAdmin || storeSettings.allowCashierMarkPaid
    val dateOnlyFormat = remember { shopDateFormat("yyyy-MM-dd") }

    var sortOrder by rememberSaveable { mutableStateOf("newest") }
    var showDateRangePicker by rememberSaveable { mutableStateOf(false) }
    val dateRangePickerState = rememberDateRangePickerState()

    var showCustomerProfile by rememberSaveable { mutableStateOf(false) }
    var selectedCustomerProfile by rememberSaveable { mutableStateOf<String?>(null) }

    TransactionsScreenContent(
        filteredTxs = filteredTxs,
        allTxs = allTxs,
        allItems = allItems,
        unpaidCustomers = unpaidCustomers,
        isAdmin = isAdmin,
        canMarkPaid = canMarkPaid,
        historyHorizon = historyHorizon,
        startDateFilter = startDateFilter,
        endDateFilter = endDateFilter,
        dateFilter = dateFilter,
        statusFilter = statusFilter,
        customerFilter = customerFilter,
        rangeSummary = rangeSummary,
        sortOrder = sortOrder,
        isLoading = isLoading,
        errorMessage = lastDataError,
        onSortOrderChange = { sortOrder = it },
        onHorizonChange = { viewModel.setHistoryHorizon(it) },
        onOpenDateRangePicker = { showDateRangePicker = true },
        onStatusFilterChange = { status ->
            viewModel.setHistoryFilters(startDateFilter, endDateFilter, status, customerFilter)
        },
        onCustomerFilterChange = { customer ->
            viewModel.setHistoryFilters(startDateFilter, endDateFilter, statusFilter, customer)
        },
        onClearFilters = { viewModel.clearHistoryFilters() },
        onOpenCustomersDialog = { preselected ->
            selectedCustomerProfile = preselected
            showCustomerProfile = true
        },
        onMarkPaid = { viewModel.markTransactionAsPaid(it) },
        onVoid = { viewModel.voidTransaction(it) },
        onDelete = { viewModel.deleteTransactionWithStockRestore(it) },
        onRetryLoad = { viewModel.retryLoadData() },
        modifier = modifier
    )

    // ── Date Range Picker Dialog ──
    if (showDateRangePicker) {
        DatePickerDialog(
            onDismissRequest = { showDateRangePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val startMillis = dateRangePickerState.selectedStartDateMillis
                        val endMillis = dateRangePickerState.selectedEndDateMillis ?: startMillis
                        if (startMillis != null) {
                            val startStr = dateOnlyFormat.format(Date(startMillis))
                            val endStr = if (endMillis != null) dateOnlyFormat.format(Date(endMillis)) else startStr
                            viewModel.setHistoryFilters(startStr, endStr, statusFilter, customerFilter, TimeHorizon.CUSTOM)
                        } else {
                            viewModel.setHistoryFilters(null, null, statusFilter, customerFilter, TimeHorizon.ALL)
                        }
                        showDateRangePicker = false
                    },
                    enabled = dateRangePickerState.selectedStartDateMillis != null
                ) { Text("Apply") }
            },
            dismissButton = {
                TextButton(onClick = {
                    viewModel.setHistoryFilters(null, null, statusFilter, customerFilter, TimeHorizon.ALL)
                    showDateRangePicker = false
                }) { Text("Clear") }
            }
        ) {
            DateRangePicker(
                state = dateRangePickerState,
                title = { Text("Select Date Range", modifier = Modifier.padding(start = 24.dp, top = 16.dp)) },
                showModeToggle = false
            )
        }
    }

    // ── Customer Unpaid & Settled Ledger Dialog ──
    if (showCustomerProfile) {
        CustomerUtangDialog(
            allTxs = allTxs,
            allItems = allItems,
            unpaidCustomers = unpaidCustomers,
            initialSelectedCustomer = selectedCustomerProfile,
            canMarkPaid = canMarkPaid,
            onMarkPaid = { viewModel.markTransactionAsPaid(it) },
            onDismiss = {
                showCustomerProfile = false
                selectedCustomerProfile = null
            }
        )
    }
}

@Composable
fun TransactionsScreenContent(
    filteredTxs: List<TransactionRecord>,
    allTxs: List<TransactionRecord>,
    allItems: List<TransactionItem>,
    unpaidCustomers: List<String>,
    isAdmin: Boolean,
    canMarkPaid: Boolean,
    historyHorizon: TimeHorizon,
    startDateFilter: String?,
    endDateFilter: String?,
    dateFilter: String?,
    statusFilter: String?,
    customerFilter: String?,
    rangeSummary: RangeSalesSummary,
    sortOrder: String,
    isLoading: Boolean,
    errorMessage: String?,
    onSortOrderChange: (String) -> Unit,
    onHorizonChange: (TimeHorizon) -> Unit,
    onOpenDateRangePicker: () -> Unit,
    onStatusFilterChange: (String?) -> Unit,
    onCustomerFilterChange: (String?) -> Unit,
    onClearFilters: () -> Unit,
    onOpenCustomersDialog: (String?) -> Unit,
    onMarkPaid: (Int) -> Unit,
    onVoid: (TransactionRecord) -> Unit,
    onDelete: (TransactionRecord) -> Unit,
    onRetryLoad: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currencyFormatter = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    val sdf = remember { shopDateFormat("MMM dd, yyyy · h:mm a") }
    val dateOnlyFormat = remember { shopDateFormat("yyyy-MM-dd") }
    val headerDateFormat = remember { shopDateFormat("MMMM dd, yyyy") }
    val shortDateFmt = remember { shopDateFormat("MMM d") }
    val windowInfo = AlynTheme.windowInfo
    val shellBottomPadding = LocalShellBottomPadding.current

    var collapsedDates by rememberSaveable(stateSaver = StringSetSaver) { mutableStateOf(emptySet()) }
    val nowMs = remember(filteredTxs) { System.currentTimeMillis() }

    // Pre-group items and unpaid customer records once — avoids O(N*M) work inside lazy items.
    val itemsByTxId = remember(allItems) { allItems.groupBy { it.transactionId } }
    val unpaidByCustomer = remember(allTxs) {
        allTxs.filter { it.status == "UNPAID" && !it.customerName.isNullOrBlank() }
            .groupBy { it.customerName.orEmpty().trim().lowercase(Locale.ROOT) }
    }

    val displayedTxs = remember(filteredTxs, sortOrder) {
        when (sortOrder) {
            "oldest" -> filteredTxs.sortedBy { it.timestamp }
            "highest" -> filteredTxs.sortedByDescending { it.totalAmount }
            "overdue" -> filteredTxs.sortedByDescending { it.timestamp }.sortedBy { if (it.status == "UNPAID") 0 else 1 }
            else -> filteredTxs.sortedByDescending { it.timestamp }
        }
    }

    val groupedTransactionList = remember(displayedTxs, sortOrder, collapsedDates) {
        val grouped = displayedTxs.groupBy { dateOnlyFormat.format(Date(it.timestamp)) }
        val result = mutableListOf<TransactionListItem>()
        val sortedDates = when (sortOrder) {
            "oldest" -> grouped.keys.sorted()
            else -> grouped.keys.sortedDescending()
        }
        for (date in sortedDates) {
            val dayTxs = grouped[date] ?: continue
            val headerDate = try { dateOnlyFormat.parse(date) } catch (_: Exception) { Date() } ?: Date()
            val isCollapsed = collapsedDates.contains(date)
            val dayTotal = dayTxs.filter { it.status != "VOIDED" }.sumOf { it.totalAmount }

            result.add(
                TransactionListItem.DateHeader(
                    dateKey = date,
                    formattedDate = headerDateFormat.format(headerDate),
                    orderCount = dayTxs.size,
                    dayTotal = dayTotal,
                    isCollapsed = isCollapsed
                )
            )

            if (!isCollapsed) {
                val chronologicalDayTxs = dayTxs.sortedBy { it.timestamp }
                val txOrderMap = chronologicalDayTxs.mapIndexed { index, tx -> tx.id to (index + 1) }.toMap()
                val sortedDayTxs = when (sortOrder) {
                    "oldest" -> dayTxs.sortedBy { it.timestamp }
                    "highest" -> dayTxs.sortedByDescending { it.totalAmount }
                    "overdue" -> dayTxs.sortedByDescending { it.timestamp }.sortedBy { if (it.status == "UNPAID") 0 else 1 }
                    else -> dayTxs.sortedByDescending { it.timestamp }
                }
                sortedDayTxs.forEach { tx ->
                    result.add(TransactionListItem.TransactionEntry(tx, txOrderMap[tx.id] ?: 1))
                }
            }
        }
        result
    }

    val hasActiveFilters = dateFilter != null || statusFilter != null || customerFilter != null || historyHorizon != TimeHorizon.ALL

    val feedContent: @Composable (Modifier) -> Unit = { listMod ->
        when {
            isLoading && allTxs.isEmpty() -> {
                AlynLoadingState(
                    message = "Loading transaction history…",
                    cardCount = 4,
                    modifier = listMod
                )
            }
            errorMessage != null && allTxs.isEmpty() -> {
                AlynErrorState(
                    title = "Couldn't load transactions",
                    message = errorMessage,
                    onRetry = onRetryLoad,
                    modifier = listMod
                )
            }
            groupedTransactionList.isEmpty() -> {
                AlynEmptyState(
                    icon = Icons.Default.Receipt,
                    title = "No records found",
                    subtitle = if (hasActiveFilters) {
                        "Try adjusting your filters or date range to see more results."
                    } else {
                        "Sales recorded in POS Mode will appear here."
                    },
                    actionLabel = if (hasActiveFilters) "Reset filters" else null,
                    onAction = if (hasActiveFilters) onClearFilters else null,
                    modifier = listMod
                )
            }
            else -> {
                LazyColumn(
                    modifier = listMod.padding(horizontal = windowInfo.horizontalPadding),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(top = 6.dp, bottom = shellBottomPadding + 24.dp)
                ) {
                    items(
                        items = groupedTransactionList,
                        key = { item ->
                            when (item) {
                                is TransactionListItem.DateHeader -> "hdr_${item.dateKey}"
                                is TransactionListItem.TransactionEntry -> "tx_${item.transaction.id}"
                            }
                        },
                        contentType = { item ->
                            when (item) {
                                is TransactionListItem.DateHeader -> "date_header"
                                is TransactionListItem.TransactionEntry -> "transaction_card"
                            }
                        }
                    ) { listItem ->
                        when (listItem) {
                            is TransactionListItem.DateHeader -> {
                                DateHeaderRow(
                                    date = listItem.formattedDate,
                                    orderCount = listItem.orderCount,
                                    dayTotalSales = listItem.dayTotal,
                                    currencyFormatter = currencyFormatter,
                                    isCollapsed = listItem.isCollapsed,
                                    onToggleCollapse = {
                                        collapsedDates = if (collapsedDates.contains(listItem.dateKey)) {
                                            collapsedDates - listItem.dateKey
                                        } else {
                                            collapsedDates + listItem.dateKey
                                        }
                                    }
                                )
                            }
                            is TransactionListItem.TransactionEntry -> {
                                val tx = listItem.transaction
                                TransactionCardItem(
                                    transaction = tx,
                                    items = itemsByTxId[tx.id].orEmpty(),
                                    dailyNumber = listItem.dailyNumber,
                                    nowMs = nowMs,
                                    currencyFormatter = currencyFormatter,
                                    dateFormatter = sdf,
                                    isAdmin = isAdmin,
                                    canMarkPaid = canMarkPaid,
                                    onMarkPaid = { onMarkPaid(tx.id) },
                                    onVoid = { onVoid(tx) },
                                    onDelete = { onDelete(tx) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Screen header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = windowInfo.horizontalPadding, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Transaction History",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "${rangeSummary.count} order${if (rangeSummary.count == 1) "" else "s"} · ${rangeSummary.rangeLabel.ifBlank { "All Time" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (!windowInfo.isExpanded) {
                val hasUnpaid = unpaidCustomers.isNotEmpty()
                FilledTonalButton(
                    onClick = { onOpenCustomersDialog(null) },
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (hasUnpaid) AlynTheme.colors.unpaidContainer else MaterialTheme.colorScheme.surfaceContainer,
                        contentColor = if (hasUnpaid) AlynTheme.colors.unpaid else MaterialTheme.colorScheme.onSurface
                    ),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Default.PersonSearch, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (hasUnpaid) "Utang (${unpaidCustomers.size})" else "Customers",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }

        if (errorMessage != null && allTxs.isNotEmpty()) {
            AlynErrorBanner(
                message = errorMessage,
                onRetry = onRetryLoad,
                modifier = Modifier
                    .padding(horizontal = windowInfo.horizontalPadding)
                    .padding(bottom = 6.dp)
            )
        }

        // ── Time Horizon Presets Row (bounded 6-item horizontalScroll Row instead of LazyRow) ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = windowInfo.horizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                TimeHorizon.ALL to "All Dates",
                TimeHorizon.DAY to "Day",
                TimeHorizon.WEEK to "Week",
                TimeHorizon.THIRTY_DAYS to "30D",
                TimeHorizon.MTD to "MTD"
            ).forEach { (horizon, label) ->
                val isSelected = historyHorizon == horizon && dateFilter == null
                FilterChip(
                    selected = isSelected,
                    onClick = { onHorizonChange(horizon) },
                    label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        containerColor = MaterialTheme.colorScheme.surface,
                        labelColor = MaterialTheme.colorScheme.onSurface
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = isSelected,
                        borderColor = MaterialTheme.colorScheme.outlineVariant,
                        selectedBorderColor = Color.Transparent
                    )
                )
            }

            val isCustom = historyHorizon == TimeHorizon.CUSTOM && startDateFilter != null
            val rangeChipLabel = if (isCustom && !startDateFilter.isNullOrBlank()) {
                val s = try { shortDateFmt.format(dateOnlyFormat.parse(startDateFilter) ?: Date()) } catch (_: Exception) { startDateFilter }
                val e = if (!endDateFilter.isNullOrBlank() && endDateFilter != startDateFilter) {
                    try { shortDateFmt.format(dateOnlyFormat.parse(endDateFilter) ?: Date()) } catch (_: Exception) { endDateFilter }
                } else null
                if (e != null) "$s – $e" else s
            } else "Date Range"

            FilterChip(
                selected = isCustom,
                onClick = onOpenDateRangePicker,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.CalendarMonth,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                label = { Text(rangeChipLabel, style = MaterialTheme.typography.labelMedium) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    containerColor = MaterialTheme.colorScheme.surface,
                    labelColor = MaterialTheme.colorScheme.onSurface
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = isCustom,
                    borderColor = MaterialTheme.colorScheme.outlineVariant,
                    selectedBorderColor = Color.Transparent
                )
            )
        }

        if (windowInfo.isExpanded) {
            // ── ADAPTIVE TABLET TWO-PANE LAYOUT ──
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(top = 8.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(0.85f)
                        .widthIn(min = 300.dp, max = 380.dp)
                        .fillMaxHeight()
                        .padding(start = windowInfo.horizontalPadding, end = 12.dp, bottom = shellBottomPadding + 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    RangeSalesSummaryCard(
                        rangeSummary = rangeSummary,
                        currencyFormatter = currencyFormatter
                    )

                    AlynSectionHeader(
                        title = "Unpaid Customers",
                        badgeText = "${unpaidCustomers.size}"
                    )

                    if (unpaidCustomers.isEmpty()) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            shape = MaterialTheme.shapes.medium,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Text(
                                text = "All customer accounts are settled.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(
                                items = unpaidCustomers,
                                key = { "side_cust_$it" },
                                contentType = { "side_customer_row" }
                            ) { customer ->
                                val custTxs = unpaidByCustomer[customer.trim().lowercase(Locale.ROOT)].orEmpty()
                                val debt = custTxs.sumOf { it.totalAmount }
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .pressScale(onClick = { onOpenCustomersDialog(customer) }),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                    shape = MaterialTheme.shapes.small,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(customer, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${custTxs.size} unpaid", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Text(
                                            text = formatPeso(currencyFormatter, debt),
                                            style = MaterialTheme.typography.titleSmall.tabularNumbers().copy(fontWeight = FontWeight.Black),
                                            color = AlynTheme.colors.unpaid
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                VerticalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

                Column(
                    modifier = Modifier
                        .weight(1.35f)
                        .fillMaxHeight()
                ) {
                    SecondaryFilterSortBar(
                        statusFilter = statusFilter,
                        customerFilter = customerFilter,
                        sortOrder = sortOrder,
                        hasActiveFilters = hasActiveFilters,
                        onStatusFilterChange = onStatusFilterChange,
                        onClearCustomerFilter = { onCustomerFilterChange(null) },
                        onSortOrderChange = onSortOrderChange,
                        onClearFilters = onClearFilters,
                        modifier = Modifier.padding(horizontal = windowInfo.horizontalPadding)
                    )
                    feedContent(Modifier.fillMaxWidth().weight(1f))
                }
            }
        } else {
            // ── COMPACT / MEDIUM SINGLE-COLUMN LAYOUT ──
            RangeSalesSummaryCard(
                rangeSummary = rangeSummary,
                currencyFormatter = currencyFormatter,
                modifier = Modifier.padding(horizontal = windowInfo.horizontalPadding, vertical = 6.dp)
            )

            SecondaryFilterSortBar(
                statusFilter = statusFilter,
                customerFilter = customerFilter,
                sortOrder = sortOrder,
                hasActiveFilters = hasActiveFilters,
                onStatusFilterChange = onStatusFilterChange,
                onClearCustomerFilter = { onCustomerFilterChange(null) },
                onSortOrderChange = onSortOrderChange,
                onClearFilters = onClearFilters,
                modifier = Modifier.padding(horizontal = windowInfo.horizontalPadding)
            )

            feedContent(Modifier.fillMaxWidth().weight(1f))
        }
    }
}

@Composable
private fun RangeSalesSummaryCard(
    rangeSummary: RangeSalesSummary,
    currencyFormatter: NumberFormat,
    modifier: Modifier = Modifier
) {
    val alynColors = AlynTheme.colors
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(4.dp, 16.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = rangeSummary.rangeLabel.ifBlank { "All Records" },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "${rangeSummary.count} order${if (rangeSummary.count != 1) "s" else ""}",
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Column {
                    Text(
                        text = "Total Sales",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = formatPeso(currencyFormatter, rangeSummary.totalSales),
                        style = MaterialTheme.typography.headlineSmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(horizontalAlignment = Alignment.End) {
                        Text("Paid", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = formatPeso(currencyFormatter, rangeSummary.paidAmount),
                            style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                            color = alynColors.paid
                        )
                    }
                    if (rangeSummary.unpaidAmount > 0.0) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Unpaid", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = formatPeso(currencyFormatter, rangeSummary.unpaidAmount),
                                style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                                color = alynColors.unpaid
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SecondaryFilterSortBar(
    statusFilter: String?,
    customerFilter: String?,
    sortOrder: String,
    hasActiveFilters: Boolean,
    onStatusFilterChange: (String?) -> Unit,
    onClearCustomerFilter: () -> Unit,
    onSortOrderChange: (String) -> Unit,
    onClearFilters: () -> Unit,
    modifier: Modifier = Modifier
) {
    val alynColors = AlynTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Bounded 3–4 static chips: standard Row + horizontalScroll instead of LazyRow.
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(null to "All Status", "PAID" to "Paid", "UNPAID" to "Unpaid").forEach { (key, label) ->
                val selected = statusFilter == key
                val selectedBg = when (key) {
                    "PAID" -> alynColors.paid
                    "UNPAID" -> alynColors.unpaid
                    else -> MaterialTheme.colorScheme.primary
                }
                val selectedFg = when (key) {
                    "PAID" -> alynColors.onPaid
                    "UNPAID" -> alynColors.onUnpaid
                    else -> MaterialTheme.colorScheme.onPrimary
                }
                FilterChip(
                    selected = selected,
                    onClick = { onStatusFilterChange(if (selected) null else key) },
                    label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = selectedBg,
                        selectedLabelColor = selectedFg,
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        labelColor = MaterialTheme.colorScheme.onSurface
                    ),
                    border = null
                )
            }

            if (customerFilter != null) {
                FilterChip(
                    selected = true,
                    onClick = onClearCustomerFilter,
                    label = { Text("Customer: $customerFilter ✕", maxLines = 1) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    border = null
                )
            }
        }

        Spacer(Modifier.width(6.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            var showSortMenu by remember { mutableStateOf(false) }
            val sortLabel = when (sortOrder) {
                "oldest" -> "Oldest"
                "highest" -> "Amount"
                "overdue" -> "Overdue"
                else -> "Newest"
            }
            Box {
                FilterChip(
                    selected = sortOrder != "newest",
                    onClick = { showSortMenu = true },
                    leadingIcon = { Icon(Icons.Default.SwapVert, null, Modifier.size(16.dp)) },
                    label = { Text(sortLabel, style = MaterialTheme.typography.labelMedium) }
                )
                DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                    listOf(
                        "newest" to "Newest first",
                        "oldest" to "Oldest first",
                        "highest" to "Highest amount",
                        "overdue" to "Overdue first"
                    ).forEach { (key, label) ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = label,
                                    fontWeight = if (sortOrder == key) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            leadingIcon = {
                                if (sortOrder == key) {
                                    Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                } else {
                                    Spacer(Modifier.size(18.dp))
                                }
                            },
                            onClick = {
                                onSortOrderChange(key)
                                showSortMenu = false
                            }
                        )
                    }
                }
            }

            if (hasActiveFilters) {
                TextButton(
                    onClick = onClearFilters,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Clear", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun CustomerUtangDialog(
    allTxs: List<TransactionRecord>,
    allItems: List<TransactionItem>,
    unpaidCustomers: List<String>,
    initialSelectedCustomer: String?,
    canMarkPaid: Boolean,
    onMarkPaid: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val currencyFormatter = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    val sdf = remember { shopDateFormat("MMM dd, yyyy · h:mm a") }
    val dateOnlyFormat = remember { shopDateFormat("yyyy-MM-dd") }
    val alynColors = AlynTheme.colors

    var customerSearchQuery by rememberSaveable { mutableStateOf("") }
    var selectedCustomer by rememberSaveable(initialSelectedCustomer) { mutableStateOf(initialSelectedCustomer) }
    var ledgerTabIndex by rememberSaveable(selectedCustomer) { mutableIntStateOf(0) } // 0 = Unpaid, 1 = Paid

    val nowMs = remember(allTxs) { System.currentTimeMillis() }
    val itemsByTxId = remember(allItems) { allItems.groupBy { it.transactionId } }
    // Group named customers case-insensitively & trimmed (matching the owner web portal).
    val allByCustomer = remember(allTxs) {
        allTxs.filter { !it.customerName.isNullOrBlank() && it.status != "VOIDED" }
            .groupBy { it.customerName.orEmpty().trim().lowercase(Locale.ROOT) }
    }
    val unpaidByCustomer = remember(allByCustomer) {
        allByCustomer.mapValues { (_, list) -> list.filter { it.status == "UNPAID" } }
    }
    val displayNameByKey = remember(allByCustomer, unpaidCustomers) {
        val map = LinkedHashMap<String, String>()
        for (name in unpaidCustomers) {
            val clean = name.trim()
            if (clean.isNotEmpty()) map[clean.lowercase(Locale.ROOT)] = clean
        }
        for ((key, txs) in allByCustomer) {
            val latest = txs.maxByOrNull { it.timestamp }?.customerName?.trim()
            if (!latest.isNullOrEmpty()) map[key] = latest
        }
        map
    }
    val allKnownCustomerKeys = remember(displayNameByKey, unpaidByCustomer) {
        displayNameByKey.keys.sortedWith(
            compareByDescending<String> { unpaidByCustomer[it].orEmpty().sumOf { tx -> tx.totalAmount } }
                .thenBy { displayNameByKey[it].orEmpty().lowercase(Locale.ROOT) }
        )
    }
    val searchResults = remember(allKnownCustomerKeys, displayNameByKey, customerSearchQuery) {
        if (customerSearchQuery.isBlank()) allKnownCustomerKeys
        else allKnownCustomerKeys.filter { key ->
            displayNameByKey[key].orEmpty().contains(customerSearchQuery, ignoreCase = true)
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .fillMaxHeight(0.84f)
                .imePadding(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        if (selectedCustomer != null) {
                            IconButton(
                                onClick = { selectedCustomer = null; customerSearchQuery = "" },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to customers")
                            }
                        } else {
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            text = selectedCustomer ?: "Customer Utang Ledger",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    // Close always dismisses the dialog cleanly (distinct from Back arrow).
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close dialog")
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                val currentCustomer = selectedCustomer
                if (currentCustomer == null) {
                    OutlinedTextField(
                        value = customerSearchQuery,
                        onValueChange = { customerSearchQuery = it },
                        placeholder = { Text("Search customer…") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        trailingIcon = {
                            if (customerSearchQuery.isNotEmpty()) {
                                IconButton(onClick = { customerSearchQuery = "" }, modifier = Modifier.size(48.dp)) {
                                    Icon(Icons.Default.Close, contentDescription = "Clear search")
                                }
                            }
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        shape = MaterialTheme.shapes.small
                    )

                    if (searchResults.isEmpty()) {
                        AlynEmptyState(
                            icon = Icons.Default.PersonSearch,
                            title = "No customers found",
                            subtitle = "No customer accounts match your search.",
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(
                                items = searchResults,
                                key = { "dlg_cust_$it" },
                                contentType = { "dialog_customer_row" }
                            ) { customerKey ->
                                val customerLabel = displayNameByKey[customerKey] ?: customerKey
                                val customerUnpaid = unpaidByCustomer[customerKey].orEmpty()
                                val customerPaidCount = allByCustomer[customerKey].orEmpty().count { it.status == "PAID" }
                                val totalDebt = customerUnpaid.sumOf { it.totalAmount }
                                val oldest = customerUnpaid.maxOfOrNull {
                                    ((nowMs - it.timestamp) / (1000 * 60 * 60 * 24)).toInt()
                                } ?: 0

                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .pressScale(onClick = { selectedCustomer = customerLabel }),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                                    shape = MaterialTheme.shapes.small,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(customerLabel, style = MaterialTheme.typography.titleSmall)
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                text = if (customerUnpaid.isNotEmpty()) {
                                                    "${customerUnpaid.size} unpaid (oldest ${oldest}d) · $customerPaidCount paid"
                                                } else {
                                                    "Settled · $customerPaidCount paid"
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Text(
                                            text = if (totalDebt > 0.0) formatPeso(currencyFormatter, totalDebt) else "Settled",
                                            style = MaterialTheme.typography.titleMedium.tabularNumbers().copy(fontWeight = FontWeight.Black),
                                            color = if (totalDebt > 0.0) alynColors.unpaid else alynColors.paid
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val currentCustomerKey = currentCustomer.trim().lowercase(Locale.ROOT)
                    val customerAll = allByCustomer[currentCustomerKey].orEmpty()
                    val customerUnpaid = remember(customerAll) { customerAll.filter { it.status == "UNPAID" } }
                    val customerPaid = remember(customerAll) { customerAll.filter { it.status == "PAID" } }
                    val totalDebt = customerUnpaid.sumOf { it.totalAmount }
                    val totalSettled = customerPaid.sumOf { it.totalAmount }
                    val oldest = customerUnpaid.maxOfOrNull {
                        ((nowMs - it.timestamp) / (1000 * 60 * 60 * 24)).toInt()
                    } ?: 0

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        color = if (totalDebt > 0.0) alynColors.unpaidContainer else alynColors.paidContainer,
                        shape = MaterialTheme.shapes.small
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = formatPeso(currencyFormatter, totalDebt),
                                    style = MaterialTheme.typography.titleMedium.tabularNumbers().copy(fontWeight = FontWeight.Black),
                                    color = if (totalDebt > 0.0) alynColors.unpaid else alynColors.paid
                                )
                                Text(
                                    "Unpaid Balance",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (totalDebt > 0.0) alynColors.onUnpaidContainer else alynColors.onPaidContainer
                                )
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = formatPeso(currencyFormatter, totalSettled),
                                    style = MaterialTheme.typography.titleMedium.tabularNumbers().copy(fontWeight = FontWeight.Black),
                                    color = alynColors.paid
                                )
                                Text(
                                    "Total Paid",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (totalDebt > 0.0) alynColors.onUnpaidContainer else alynColors.onPaidContainer
                                )
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = if (customerUnpaid.isNotEmpty()) "${oldest}d" else "—",
                                    style = MaterialTheme.typography.titleMedium.tabularNumbers().copy(fontWeight = FontWeight.Black),
                                    color = if (oldest > 30) alynColors.unpaid else alynColors.onUnpaidContainer
                                )
                                Text(
                                    "Oldest",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (totalDebt > 0.0) alynColors.onUnpaidContainer else alynColors.onPaidContainer
                                )
                            }
                        }
                    }

                    AlynSegmentedTabs(
                        labels = listOf("Unpaid (${customerUnpaid.size})", "Paid (${customerPaid.size})"),
                        selectedIndex = ledgerTabIndex,
                        onSelect = { ledgerTabIndex = it },
                        modifier = Modifier
                            .padding(horizontal = 16.dp)
                            .padding(bottom = 10.dp)
                    )

                    val activeList = if (ledgerTabIndex == 0) customerUnpaid else customerPaid
                    val activeListWithDaily = remember(activeList) {
                        val byDate = activeList.groupBy { dateOnlyFormat.format(Date(it.timestamp)) }
                        val sorted = mutableListOf<Pair<TransactionRecord, Int>>()
                        byDate.keys.sortedDescending().forEach { date ->
                            val dayTxs = (byDate[date] ?: emptyList()).sortedBy { it.timestamp }
                            dayTxs.forEachIndexed { index, tx -> sorted.add(tx to index + 1) }
                        }
                        sorted
                    }

                    if (activeListWithDaily.isEmpty()) {
                        AlynEmptyState(
                            icon = Icons.Default.CheckCircle,
                            title = if (ledgerTabIndex == 0) "No unpaid orders" else "No paid history yet",
                            subtitle = if (ledgerTabIndex == 0) "This customer has no outstanding balance."
                            else "Settled orders for this customer will appear here.",
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 16.dp),
                            contentPadding = PaddingValues(bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(
                                items = activeListWithDaily,
                                key = { (tx, _) -> "cust_tx_${tx.id}" },
                                contentType = { "dialog_tx_card" }
                            ) { (tx, dailyNum) ->
                                val txItems = itemsByTxId[tx.id].orEmpty()
                                val isRowUnpaid = tx.status == "UNPAID"
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                                    shape = MaterialTheme.shapes.small,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text("Order #$dailyNum", style = MaterialTheme.typography.titleSmall)
                                            Text(
                                                text = formatPeso(currencyFormatter, tx.totalAmount),
                                                style = MaterialTheme.typography.titleSmall.tabularNumbers().copy(fontWeight = FontWeight.Black),
                                                color = if (isRowUnpaid) alynColors.unpaid else alynColors.paid
                                            )
                                        }
                                        Spacer(Modifier.height(2.dp))
                                        val days = ((nowMs - tx.timestamp) / (1000 * 60 * 60 * 24)).toInt()
                                        val ageLabel = when (days) {
                                            0 -> "Today"
                                            1 -> "Yesterday"
                                            else -> "${days}d ago"
                                        }
                                        Text(
                                            text = if (isRowUnpaid) {
                                                "Taken: ${sdf.format(Date(tx.timestamp))} · $ageLabel"
                                            } else {
                                                val settled = tx.settledTimestamp?.let { sdf.format(Date(it)) }
                                                if (settled != null) "Taken: ${sdf.format(Date(tx.timestamp))}\nPaid: $settled"
                                                else "Paid: ${sdf.format(Date(tx.timestamp))}"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (txItems.isNotEmpty()) {
                                            Spacer(Modifier.height(6.dp))
                                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                            Spacer(Modifier.height(6.dp))
                                            txItems.forEach { item ->
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Text(
                                                        text = "${item.productName} — ${item.variationName}",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        modifier = Modifier.weight(1f),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = "× ${formatQuantity(item.quantity)}",
                                                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        }
                                        if (isRowUnpaid && canMarkPaid) {
                                            Spacer(Modifier.height(8.dp))
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                                FilledTonalButton(
                                                    onClick = { onMarkPaid(tx.id) },
                                                    colors = ButtonDefaults.filledTonalButtonColors(
                                                        containerColor = alynColors.paidContainer,
                                                        contentColor = alynColors.paid
                                                    ),
                                                    shape = MaterialTheme.shapes.small,
                                                    modifier = Modifier.heightIn(min = 48.dp)
                                                ) {
                                                    Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text("Mark Paid")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TransactionCardItem(
    transaction: TransactionRecord,
    items: List<TransactionItem>,
    dailyNumber: Int = 0,
    nowMs: Long = System.currentTimeMillis(),
    currencyFormatter: NumberFormat,
    dateFormatter: SimpleDateFormat,
    isAdmin: Boolean,
    canMarkPaid: Boolean = true,
    onMarkPaid: () -> Unit,
    onVoid: () -> Unit,
    onDelete: () -> Unit
) {
    var expanded by rememberSaveable(transaction.id) { mutableStateOf(false) }
    var showVoidConfirm by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val alynColors = AlynTheme.colors
    val isVoided = transaction.status == "VOIDED"
    val isUnpaid = transaction.status == "UNPAID"
    val isPaid = transaction.status == "PAID"

    val daysAgo = ((nowMs - transaction.timestamp) / (1000 * 60 * 60 * 24)).toInt()
    val isOverdue = isUnpaid && daysAgo > 30

    val statusColor = when {
        isVoided -> MaterialTheme.colorScheme.onSurfaceVariant
        isUnpaid -> alynColors.unpaid
        else -> alynColors.paid
    }
    val statusContainer = when {
        isVoided -> MaterialTheme.colorScheme.surfaceContainer
        isUnpaid -> alynColors.unpaidContainer
        else -> alynColors.paidContainer
    }

    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "chevronRotation"
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                stateDescription = if (expanded) "Expanded" else "Collapsed"
            }
            .clickable(onClickLabel = if (expanded) "Collapse order details" else "Expand order details") {
                expanded = !expanded
            },
        colors = CardDefaults.cardColors(
            containerColor = if (isVoided) {
                MaterialTheme.colorScheme.surfaceContainerLow
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        shape = MaterialTheme.shapes.medium,
        elevation = CardDefaults.cardElevation(defaultElevation = if (isVoided) 0.dp else 1.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (isOverdue) alynColors.unpaid.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(
            modifier = Modifier
                .padding(16.dp)
                .animateContentSize(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioLowBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                )
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = when {
                            isVoided -> Icons.Default.Cancel
                            isPaid -> Icons.Default.CheckCircle
                            else -> Icons.Default.Pending
                        },
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (dailyNumber > 0) "Order #$dailyNumber" else "Order #${transaction.id}",
                        style = MaterialTheme.typography.titleSmall,
                        color = if (isVoided) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                    )
                }

                StatusPill(
                    text = if (transaction.id < 0) "${transaction.status} · QUEUED" else transaction.status,
                    color = statusColor,
                    containerColor = statusContainer
                )
            }

            Spacer(Modifier.height(8.dp))

            if (isUnpaid && !transaction.customerName.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraSmall,
                    color = alynColors.unpaidContainer.copy(alpha = 0.65f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Person, contentDescription = null, tint = alynColors.unpaid, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Customer: ${transaction.customerName}",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                            color = alynColors.onUnpaidContainer
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            if (isPaid && transaction.settledTimestamp != null && transaction.customerName != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraSmall,
                    color = alynColors.paidContainer.copy(alpha = 0.65f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = alynColors.paid, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Settled: ${dateFormatter.format(Date(transaction.settledTimestamp))}",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = alynColors.onPaidContainer
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            if (!expanded && items.isNotEmpty()) {
                val preview = items.take(2).joinToString(", ") {
                    "${formatQuantity(it.quantity)}× ${it.productName}"
                }
                val suffix = if (items.size > 2) " +${items.size - 2} more" else ""
                Text(
                    text = preview + suffix,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                ) {
                    Text(
                        text = buildString {
                            append(dateFormatter.format(Date(transaction.timestamp)))
                            if (isUnpaid) {
                                val ageText = when (daysAgo) {
                                    0 -> "Today"
                                    1 -> "Yesterday"
                                    else -> "${daysAgo}d ago"
                                }
                                append(" · $ageText")
                                if (isOverdue) append(" · Overdue")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontWeight = if (isOverdue) FontWeight.Bold else FontWeight.Normal
                        ),
                        color = if (isOverdue) alynColors.unpaid else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Text(
                    text = formatPeso(currencyFormatter, transaction.totalAmount),
                    style = MaterialTheme.typography.titleMedium.tabularNumbers().copy(
                        fontWeight = FontWeight.Black,
                        textDecoration = if (isVoided) TextDecoration.LineThrough else TextDecoration.None
                    ),
                    color = when {
                        isVoided -> MaterialTheme.colorScheme.onSurfaceVariant
                        isUnpaid -> alynColors.unpaid
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                )
            }

            // Quick settle action visible without expanding (≥48dp height)
            if (isUnpaid && !expanded && canMarkPaid) {
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    FilledTonalButton(
                        onClick = onMarkPaid,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = alynColors.paidContainer,
                            contentColor = alynColors.paid
                        ),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Mark as Paid", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Items Breakdown",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))

                    items.forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.productName, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "${item.variationName} × ${formatQuantity(item.quantity)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = formatPeso(currencyFormatter, item.price * item.quantity),
                                style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isUnpaid && canMarkPaid) {
                            TextButton(
                                onClick = onMarkPaid,
                                colors = ButtonDefaults.textButtonColors(contentColor = alynColors.paid),
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Mark Paid")
                            }
                        }
                        if (!isVoided && isAdmin) {
                            TextButton(
                                onClick = { showVoidConfirm = true },
                                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Void")
                            }
                        }
                        if (isAdmin) {
                            TextButton(
                                onClick = { showDeleteConfirm = true },
                                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Delete")
                            }
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer { rotationZ = chevronRotation }
                )
            }
        }
    }

    if (showVoidConfirm) {
        AlertDialog(
            onDismissRequest = { showVoidConfirm = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.large,
            title = { Text("Void Transaction?") },
            text = { Text("This marks the transaction as VOIDED and restores tracked stock. This cannot be undone.") },
            confirmButton = {
                Button(
                    onClick = { onVoid(); showVoidConfirm = false },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Void Transaction") }
            },
            dismissButton = {
                TextButton(onClick = { showVoidConfirm = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.large,
            title = { Text("Delete Transaction?") },
            text = {
                Text(
                    if (isVoided) "This will permanently delete this voided transaction."
                    else "This will restore stock and permanently delete this transaction."
                )
            },
            confirmButton = {
                Button(
                    onClick = { onDelete(); showDeleteConfirm = false },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Immutable
private sealed interface TransactionListItem {
    @Immutable
    data class DateHeader(
        val dateKey: String,
        val formattedDate: String,
        val orderCount: Int,
        val dayTotal: Double,
        val isCollapsed: Boolean
    ) : TransactionListItem

    @Immutable
    data class TransactionEntry(val transaction: TransactionRecord, val dailyNumber: Int) : TransactionListItem
}

@Composable
private fun DateHeaderRow(
    date: String,
    orderCount: Int,
    dayTotalSales: Double,
    currencyFormatter: NumberFormat,
    isCollapsed: Boolean,
    onToggleCollapse: () -> Unit
) {
    Surface(
        onClick = onToggleCollapse,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .heightIn(min = 48.dp)
            .semantics {
                stateDescription = if (isCollapsed) "Collapsed" else "Expanded"
            }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = Icons.Default.CalendarMonth,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = date,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
                    shape = MaterialTheme.shapes.extraSmall
                ) {
                    Text(
                        text = "$orderCount",
                        style = MaterialTheme.typography.labelSmall.tabularNumbers().copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = formatPeso(currencyFormatter, dayTotalSales),
                    style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = if (isCollapsed) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

private val PreviewTxs = listOf(
    TransactionRecord(id = 102, customerName = "Mang Juan", timestamp = 1798256000000L, status = "UNPAID", subtotal = 480.0, tax = 0.0, discount = 0.0, totalAmount = 480.0),
    TransactionRecord(id = 101, customerName = null, timestamp = 1798252000000L, status = "PAID", subtotal = 2250.0, tax = 0.0, discount = 0.0, totalAmount = 2250.0)
)

private val PreviewTxItems = listOf(
    TransactionItem(id = 1, transactionId = 102, productId = 1, productName = "Broiler Starter", variationName = "per Kilo", price = 48.0, quantity = 10.0),
    TransactionItem(id = 2, transactionId = 101, productId = 1, productName = "Broiler Starter", variationName = "50kg Sack", price = 2250.0, quantity = 1.0)
)

@Preview(name = "Transactions — Phone Light", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun TransactionsLightPreview() {
    MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(390)) {
        TransactionsScreenContent(
            filteredTxs = PreviewTxs,
            allTxs = PreviewTxs,
            allItems = PreviewTxItems,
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

@Preview(name = "Transactions — Tablet Two-Pane", showBackground = true, widthDp = 960, heightDp = 640)
@Composable
private fun TransactionsTabletPreview() {
    MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(960)) {
        TransactionsScreenContent(
            filteredTxs = PreviewTxs,
            allTxs = PreviewTxs,
            allItems = PreviewTxItems,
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
