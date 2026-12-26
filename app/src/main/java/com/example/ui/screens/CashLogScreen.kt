package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.BorrowEntry
import com.example.data.CashOutEntry
import com.example.data.OperationalExpense
import com.example.data.Role
import com.example.data.TimeHorizon
import com.example.data.shopDateFormat
import com.example.ui.theme.*
import com.example.viewmodel.BorrowStats
import com.example.viewmodel.CapitalRecoveryOverview
import com.example.viewmodel.OperationalCycleSummary
import com.example.viewmodel.OperationalDailySummary
import com.example.viewmodel.OperationalReportSummary
import com.example.viewmodel.POSViewModel
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CashLogScreen(viewModel: POSViewModel, modifier: Modifier = Modifier) {
    var activeTab by rememberSaveable { mutableStateOf("EMPLOYEE") } // EMPLOYEE, BORROWS, OPERATIONAL

    val entries by viewModel.filteredCashOutEntries.collectAsStateWithLifecycle()
    val allEntries by viewModel.cashOutEntries.collectAsStateWithLifecycle()
    val todayTotal by viewModel.todayExpenseTotal.collectAsStateWithLifecycle()
    val dateFilter by viewModel.cashLogDateFilter.collectAsStateWithLifecycle()
    val isSavingExpense by viewModel.isSavingCashOut.collectAsStateWithLifecycle()

    val borrowEntries by viewModel.borrowEntries.collectAsStateWithLifecycle()
    val borrowStats by viewModel.borrowStats.collectAsStateWithLifecycle()
    val isSavingBorrow by viewModel.isSavingBorrow.collectAsStateWithLifecycle()

    val operationalReport by viewModel.operationalReport.collectAsStateWithLifecycle()
    val operationalHorizon by viewModel.operationalHorizon.collectAsStateWithLifecycle()
    val operationalCustomStartDate by viewModel.operationalCustomStartDate.collectAsStateWithLifecycle()
    val operationalCustomEndDate by viewModel.operationalCustomEndDate.collectAsStateWithLifecycle()
    val isSavingOperational by viewModel.isSavingOperationalExpense.collectAsStateWithLifecycle()
    val operationalCycles by viewModel.operationalCycles.collectAsStateWithLifecycle()
    val capitalRecoveryOverview by viewModel.capitalRecoveryOverview.collectAsStateWithLifecycle()

    val currentRole by viewModel.currentRole.collectAsStateWithLifecycle()
    val currentCashierName by viewModel.currentCashierName.collectAsStateWithLifecycle()
    val isLoading by viewModel.isCashLogLoading.collectAsStateWithLifecycle()
    val lastDataError by viewModel.lastDataError.collectAsStateWithLifecycle()

    val isAdmin = currentRole == Role.ADMIN
    val dateOnlyFormat = remember { shopDateFormat("yyyy-MM-dd") }

    val availableDates = remember(allEntries) {
        allEntries.map { dateOnlyFormat.format(Date(it.timestamp)) }.distinct().sortedDescending()
    }

    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    val datePickerState = rememberDatePickerState(selectableDates = object : SelectableDates {
        override fun isSelectableDate(utcTimeMillis: Long): Boolean =
            availableDates.contains(dateOnlyFormat.format(Date(utcTimeMillis)))
        override fun isSelectableYear(year: Int): Boolean = true
    })

    var showOperationalDateRangePicker by rememberSaveable { mutableStateOf(false) }
    val operationalDateRangePickerState = rememberDateRangePickerState()

    var showEntryForm by rememberSaveable { mutableStateOf(false) }
    var editingEntry by remember { mutableStateOf<CashOutEntry?>(null) }
    var entryToDelete by remember { mutableStateOf<CashOutEntry?>(null) }

    var showBorrowForm by rememberSaveable { mutableStateOf(false) }
    var editingBorrow by remember { mutableStateOf<BorrowEntry?>(null) }
    var borrowToDelete by remember { mutableStateOf<BorrowEntry?>(null) }

    var showOperationalForm by rememberSaveable { mutableStateOf(false) }
    var editingOperationalEntry by remember { mutableStateOf<OperationalExpense?>(null) }
    var operationalEntryToDelete by remember { mutableStateOf<OperationalExpense?>(null) }

    // Ensure a cashier never lands on admin-only tabs.
    LaunchedEffect(isAdmin) { if (!isAdmin) activeTab = "EMPLOYEE" }

    CashLogScreenContent(
        activeTab = activeTab,
        isAdmin = isAdmin,
        currentRole = currentRole,
        currentCashierName = currentCashierName,
        entries = entries,
        allEntriesCount = allEntries.size,
        todayTotal = todayTotal,
        dateFilter = dateFilter,
        operationalReport = operationalReport,
        operationalHorizon = operationalHorizon,
        operationalCustomStartDate = operationalCustomStartDate,
        operationalCustomEndDate = operationalCustomEndDate,
        operationalCycles = operationalCycles,
        capitalRecoveryOverview = capitalRecoveryOverview,
        isLoading = isLoading,
        errorMessage = lastDataError,
        onSelectTab = { activeTab = it },
        onOpenDatePicker = { showDatePicker = true },
        onClearDateFilter = { viewModel.setCashLogDateFilter(null) },
        onAddCashOut = { editingEntry = null; showEntryForm = true },
        onEditCashOut = { editingEntry = it; showEntryForm = true },
        onDeleteCashOut = { entryToDelete = it },
        onSelectOperationalHorizon = { viewModel.setOperationalFilter(it) },
        onOpenOperationalDateRange = { showOperationalDateRangePicker = true },
        onAddOperationalExpense = { editingOperationalEntry = null; showOperationalForm = true },
        onEditOperationalExpense = { editingOperationalEntry = it; showOperationalForm = true },
        onDeleteOperationalExpense = { operationalEntryToDelete = it },
        onRetryLoad = { viewModel.retryLoadData() },
        borrowEntries = borrowEntries,
        borrowStats = borrowStats,
        onAddBorrow = { editingBorrow = null; showBorrowForm = true },
        onEditBorrow = { editingBorrow = it; showBorrowForm = true },
        onMarkBorrowReturned = { viewModel.markBorrowReturned(it) },
        onDeleteBorrow = { borrowToDelete = it },
        modifier = modifier
    )

    if (showDatePicker) {
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    val selectedMillis = datePickerState.selectedDateMillis
                    viewModel.setCashLogDateFilter(if (selectedMillis != null) dateOnlyFormat.format(Date(selectedMillis)) else null)
                    showDatePicker = false
                }) { Text("Apply") }
            },
            dismissButton = {
                TextButton(onClick = {
                    viewModel.setCashLogDateFilter(null)
                    showDatePicker = false
                }) { Text("Clear") }
            }
        ) {
            DatePicker(state = datePickerState, title = { Text("Select Date", modifier = Modifier.padding(start = 24.dp, top = 16.dp)) })
        }
    }

    if (showOperationalDateRangePicker) {
        DatePickerDialog(
            onDismissRequest = { showOperationalDateRangePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val startMillis = operationalDateRangePickerState.selectedStartDateMillis
                        val endMillis = operationalDateRangePickerState.selectedEndDateMillis ?: startMillis
                        if (startMillis != null) {
                            val startStr = dateOnlyFormat.format(Date(startMillis))
                            val endStr = if (endMillis != null) dateOnlyFormat.format(Date(endMillis)) else startStr
                            viewModel.setOperationalFilter(TimeHorizon.CUSTOM, startStr, endStr)
                        } else {
                            viewModel.setOperationalFilter(TimeHorizon.ALL)
                        }
                        showOperationalDateRangePicker = false
                    },
                    enabled = operationalDateRangePickerState.selectedStartDateMillis != null
                ) { Text("Apply") }
            },
            dismissButton = {
                TextButton(onClick = {
                    viewModel.setOperationalFilter(TimeHorizon.ALL)
                    showOperationalDateRangePicker = false
                }) { Text("Clear") }
            }
        ) {
            DateRangePicker(
                state = operationalDateRangePickerState,
                title = { Text("Select Date Range", modifier = Modifier.padding(start = 24.dp, top = 16.dp)) },
                showModeToggle = false
            )
        }
    }

    if (showEntryForm) {
        CashOutEntryFormDialog(
            entry = editingEntry,
            defaultCashierName = if (currentRole == Role.CASHIER) currentCashierName ?: "" else "",
            lockCashierName = currentRole == Role.CASHIER,
            isSaving = isSavingExpense,
            onDismiss = { showEntryForm = false },
            onSave = { cashierName, amount, note ->
                val target = editingEntry
                if (target == null) {
                    viewModel.addCashOutEntry(cashierName, amount, note) { showEntryForm = false }
                } else {
                    viewModel.updateCashOutEntry(target.copy(cashierName = cashierName), amount, note) { showEntryForm = false }
                }
            }
        )
    }

    val toDelete = entryToDelete
    if (toDelete != null) {
        AlertDialog(
            onDismissRequest = { entryToDelete = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.large,
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(32.dp)) },
            title = { Text("Delete Expense?", style = MaterialTheme.typography.titleLarge) },
            text = { Text("This will permanently delete this employee expense entry. This cannot be undone.") },
            confirmButton = {
                Button(
                    onClick = { viewModel.deleteCashOutEntry(toDelete); entryToDelete = null },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { entryToDelete = null }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showBorrowForm) {
        BorrowEntryFormDialog(
            entry = editingBorrow,
            isSaving = isSavingBorrow,
            onDismiss = { showBorrowForm = false },
            onSave = { borrowerName, amount, note ->
                val target = editingBorrow
                if (target == null) {
                    viewModel.addBorrowEntry(borrowerName, amount, note) { showBorrowForm = false }
                } else {
                    viewModel.updateBorrowEntry(target.copy(borrowerName = borrowerName), amount, note) { showBorrowForm = false }
                }
            }
        )
    }

    val bToDelete = borrowToDelete
    if (bToDelete != null) {
        AlertDialog(
            onDismissRequest = { borrowToDelete = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.large,
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(32.dp)) },
            title = { Text("Delete Borrow Entry?", style = MaterialTheme.typography.titleLarge) },
            text = { Text("Permanently remove this borrow record for ${bToDelete.borrowerName}?") },
            confirmButton = {
                Button(
                    onClick = { viewModel.deleteBorrowEntry(bToDelete); borrowToDelete = null },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { borrowToDelete = null }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showOperationalForm) {
        OperationalExpenseFormDialog(
            entry = editingOperationalEntry,
            isSaving = isSavingOperational,
            onDismiss = { showOperationalForm = false },
            onSave = { title, amount, note, timestamp ->
                val target = editingOperationalEntry
                if (target == null) {
                    viewModel.addOperationalExpense(title, amount, note, timestamp) { showOperationalForm = false }
                } else {
                    viewModel.updateOperationalExpense(target, title, amount, note, timestamp) { showOperationalForm = false }
                }
            }
        )
    }

    val opToDelete = operationalEntryToDelete
    if (opToDelete != null) {
        AlertDialog(
            onDismissRequest = { operationalEntryToDelete = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.large,
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(32.dp)) },
            title = { Text("Delete Store Expense?", style = MaterialTheme.typography.titleLarge) },
            text = { Text("This will permanently delete this store operational expense entry.") },
            confirmButton = {
                Button(
                    onClick = { viewModel.deleteOperationalExpense(opToDelete); operationalEntryToDelete = null },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { operationalEntryToDelete = null }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
fun CashLogScreenContent(
    activeTab: String,
    isAdmin: Boolean,
    currentRole: Role?,
    currentCashierName: String?,
    entries: List<CashOutEntry>,
    allEntriesCount: Int,
    todayTotal: Double,
    dateFilter: String?,
    operationalReport: OperationalReportSummary,
    operationalHorizon: TimeHorizon,
    operationalCustomStartDate: String?,
    operationalCustomEndDate: String?,
    operationalCycles: List<OperationalCycleSummary>,
    capitalRecoveryOverview: CapitalRecoveryOverview,
    isLoading: Boolean,
    errorMessage: String?,
    onSelectTab: (String) -> Unit,
    onOpenDatePicker: () -> Unit,
    onClearDateFilter: () -> Unit,
    onAddCashOut: () -> Unit,
    onEditCashOut: (CashOutEntry) -> Unit,
    onDeleteCashOut: (CashOutEntry) -> Unit,
    onSelectOperationalHorizon: (TimeHorizon) -> Unit,
    onOpenOperationalDateRange: () -> Unit,
    onAddOperationalExpense: () -> Unit,
    onEditOperationalExpense: (OperationalExpense) -> Unit,
    onDeleteOperationalExpense: (OperationalExpense) -> Unit,
    onRetryLoad: () -> Unit,
    modifier: Modifier = Modifier,
    borrowEntries: List<BorrowEntry> = emptyList(),
    borrowStats: BorrowStats = BorrowStats(),
    onAddBorrow: () -> Unit = {},
    onEditBorrow: (BorrowEntry) -> Unit = {},
    onMarkBorrowReturned: (BorrowEntry) -> Unit = {},
    onDeleteBorrow: (BorrowEntry) -> Unit = {}
) {
    val currencyFormatter = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    val sdf = remember { shopDateFormat("MMM dd, yyyy · h:mm a") }
    val dateOnlyFormat = remember { shopDateFormat("yyyy-MM-dd") }
    val shortDateFmt = remember { shopDateFormat("MMM dd") }
    val windowInfo = AlynTheme.windowInfo
    val shellBottomPadding = LocalShellBottomPadding.current

    var showPeriodBreakdown by rememberSaveable { mutableStateOf(false) }
    var showAllCycles by rememberSaveable { mutableStateOf(false) }
    var showReturnedBorrows by rememberSaveable { mutableStateOf(false) }

    fun canModify(entry: CashOutEntry) =
        isAdmin || (currentRole == Role.CASHIER && entry.cashierName == currentCashierName)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Header
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = windowInfo.horizontalPadding)
                    .padding(top = 12.dp, bottom = 6.dp)
            ) {
                Text(
                    text = "Expenses & Operations",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = when (activeTab) {
                        "BORROWS" -> "Family borrows & return tracking"
                        "OPERATIONAL" -> "Expenses, cash-outs & profit tracking"
                        else -> "Cashier till withdrawals & daily wages"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (isAdmin) {
                val tabKeys = listOf("EMPLOYEE", "BORROWS", "OPERATIONAL")
                val tabLabels = listOf(
                    "Employee",
                    if (borrowStats.outstandingCount > 0) "Borrows (${borrowStats.outstandingCount})" else "Borrows",
                    "Operations"
                )
                AlynSegmentedTabs(
                    labels = tabLabels,
                    selectedIndex = tabKeys.indexOf(activeTab).coerceAtLeast(0),
                    onSelect = { idx -> onSelectTab(tabKeys[idx]) },
                    modifier = Modifier.padding(horizontal = windowInfo.horizontalPadding, vertical = 6.dp)
                )
            }

            if (errorMessage != null && (allEntriesCount > 0 || operationalCycles.isNotEmpty() || borrowEntries.isNotEmpty())) {
                AlynErrorBanner(
                    message = errorMessage,
                    onRetry = onRetryLoad,
                    modifier = Modifier
                        .padding(horizontal = windowInfo.horizontalPadding)
                        .padding(bottom = 6.dp)
                )
            }

            when (activeTab) {
                "EMPLOYEE" -> {
                    // Hero Stat — Today's Employee Expenses (AAA contrast)
                    val alynColors = AlynTheme.colors
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = windowInfo.horizontalPadding, vertical = 6.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
                        shape = MaterialTheme.shapes.extraLarge,
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Brush.linearGradient(listOf(alynColors.heroGradientStart, alynColors.heroGradientEnd)))
                                .padding(20.dp)
                        ) {
                            Text(
                                text = "Today's Employee Expenses",
                                style = MaterialTheme.typography.labelLarge,
                                color = alynColors.onHeroMuted
                            )
                            Spacer(Modifier.height(6.dp))
                            AnimatedCounterText(
                                value = todayTotal,
                                format = { formatPeso(currencyFormatter, it) },
                                style = MaterialTheme.typography.displaySmall,
                                color = alynColors.onHero
                            )
                        }
                    }

                    // Date Filter Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = windowInfo.horizontalPadding, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val labelStr = if (dateFilter != null) {
                            try { shortDateFmt.format(dateOnlyFormat.parse(dateFilter) ?: Date()) }
                            catch (_: Exception) { dateFilter }
                        } else "All Dates"
                        FilterChip(
                            selected = dateFilter != null,
                            onClick = onOpenDatePicker,
                            label = { Text(labelStr, style = MaterialTheme.typography.labelMedium) },
                            leadingIcon = { Icon(Icons.Default.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                containerColor = MaterialTheme.colorScheme.surface,
                                labelColor = MaterialTheme.colorScheme.onSurface
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = dateFilter != null,
                                borderColor = MaterialTheme.colorScheme.outlineVariant,
                                selectedBorderColor = Color.Transparent
                            )
                        )
                        if (dateFilter != null) {
                            Spacer(Modifier.width(8.dp))
                            TextButton(
                                onClick = onClearDateFilter,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Clear", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }

                    // Employee Expenses States
                    val listBottom = shellBottomPadding + 92.dp
                    when {
                        isLoading && allEntriesCount == 0 -> {
                            AlynLoadingState(
                                message = "Loading employee expenses…",
                                cardCount = 3,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        errorMessage != null && allEntriesCount == 0 -> {
                            AlynErrorState(
                                title = "Couldn't load expenses",
                                message = errorMessage,
                                onRetry = onRetryLoad,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        entries.isEmpty() -> {
                            AlynEmptyState(
                                icon = Icons.Default.AccountBalanceWallet,
                                title = if (dateFilter != null) "No expenses on this date" else "No employee expenses logged",
                                subtitle = if (dateFilter != null) {
                                    "Clear the date filter to view all entries."
                                } else {
                                    "Log daily cashier payouts or till withdrawals here."
                                },
                                actionLabel = if (dateFilter != null) "Clear filter" else "Log Expense",
                                onAction = if (dateFilter != null) onClearDateFilter else onAddCashOut,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        windowInfo.isMediumOrLarger -> {
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(minSize = 300.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = windowInfo.horizontalPadding),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(top = 6.dp, bottom = listBottom)
                            ) {
                                items(
                                    items = entries,
                                    key = { it.id },
                                    contentType = { "cash_out_card" }
                                ) { entry ->
                                    CashOutEntryCard(
                                        entry = entry,
                                        currencyFormatter = currencyFormatter,
                                        dateFormatter = sdf,
                                        canModify = canModify(entry),
                                        onEdit = { onEditCashOut(entry) },
                                        onDelete = { onDeleteCashOut(entry) }
                                    )
                                }
                            }
                        }
                        else -> {
                            LazyColumn(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = windowInfo.horizontalPadding),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(top = 6.dp, bottom = listBottom)
                            ) {
                                items(
                                    items = entries,
                                    key = { it.id },
                                    contentType = { "cash_out_card" }
                                ) { entry ->
                                    CashOutEntryCard(
                                        entry = entry,
                                        currencyFormatter = currencyFormatter,
                                        dateFormatter = sdf,
                                        canModify = canModify(entry),
                                        onEdit = { onEditCashOut(entry) },
                                        onDelete = { onDeleteCashOut(entry) }
                                    )
                                }
                            }
                        }
                    }
                }

                "BORROWS" -> {
                    val alynColors = AlynTheme.colors
                    val openBorrows = remember(borrowEntries) { borrowEntries.filter { it.returnedTimestamp == null } }
                    val returnedBorrows = remember(borrowEntries) { borrowEntries.filter { it.returnedTimestamp != null } }
                    val visibleBorrows = if (showReturnedBorrows) borrowEntries else openBorrows

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = windowInfo.horizontalPadding, vertical = 6.dp),
                        colors = CardDefaults.cardColors(containerColor = alynColors.borrowContainer),
                        shape = MaterialTheme.shapes.extraLarge,
                        border = BorderStroke(1.dp, alynColors.borrow.copy(alpha = 0.25f))
                    ) {
                        Column(modifier = Modifier.padding(20.dp)) {
                            Text(
                                text = "Outstanding Family Borrows",
                                style = MaterialTheme.typography.labelLarge,
                                color = alynColors.onBorrowContainer
                            )
                            Spacer(Modifier.height(6.dp))
                            AnimatedCounterText(
                                value = borrowStats.totalOutstanding,
                                format = { formatPeso(currencyFormatter, it) },
                                style = MaterialTheme.typography.displaySmall,
                                color = alynColors.borrow
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "${borrowStats.outstandingCount} open · oldest ${borrowStats.oldestDays}d · ${returnedBorrows.size} returned",
                                style = MaterialTheme.typography.bodySmall,
                                color = alynColors.onBorrowContainer.copy(alpha = 0.85f)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = windowInfo.horizontalPadding, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = !showReturnedBorrows,
                            onClick = { showReturnedBorrows = false },
                            label = { Text("Open (${openBorrows.size})") }
                        )
                        FilterChip(
                            selected = showReturnedBorrows,
                            onClick = { showReturnedBorrows = true },
                            label = { Text("All (${borrowEntries.size})") }
                        )
                    }

                    if (visibleBorrows.isEmpty()) {
                        AlynEmptyState(
                            icon = Icons.Default.People,
                            title = if (showReturnedBorrows) "No borrow records yet" else "No open borrows",
                            subtitle = "Track family cash borrows separately from shop expenses.",
                            actionLabel = "Log Borrow",
                            onAction = onAddBorrow,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = windowInfo.horizontalPadding),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(top = 6.dp, bottom = shellBottomPadding + 92.dp)
                        ) {
                            items(
                                items = visibleBorrows,
                                key = { "borrow_${it.id}" },
                                contentType = { "borrow_card" }
                            ) { borrow ->
                                BorrowEntryCard(
                                    entry = borrow,
                                    currencyFormatter = currencyFormatter,
                                    dateFormatter = sdf,
                                    onMarkReturned = { onMarkBorrowReturned(borrow) },
                                    onEdit = { onEditBorrow(borrow) },
                                    onDelete = { onDeleteBorrow(borrow) }
                                )
                            }
                        }
                    }
                }

                else -> {
                    // ── STORE OPERATIONAL TAB (Admin Only) ──
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = windowInfo.horizontalPadding),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        contentPadding = PaddingValues(top = 8.dp, bottom = shellBottomPadding + 100.dp)
                    ) {
                        item(key = "cap_hero", contentType = "cap_hero") {
                            CapitalRecoveryHeroCard(
                                overview = capitalRecoveryOverview,
                                currencyFormatter = currencyFormatter
                            )
                        }

                        item(key = "period_toggle", contentType = "period_toggle") {
                            Surface(
                                onClick = { showPeriodBreakdown = !showPeriodBreakdown },
                                color = MaterialTheme.colorScheme.surface,
                                shape = MaterialTheme.shapes.medium,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Default.CalendarMonth,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            text = if (showPeriodBreakdown) "Hide period breakdown"
                                            else "View by period (day / week / month)",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    Icon(
                                        imageVector = if (showPeriodBreakdown) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }

                        if (showPeriodBreakdown) {
                            item(key = "op_filter_bar", contentType = "op_filter_bar") {
                                OperationalDateFilterBar(
                                    selectedHorizon = operationalHorizon,
                                    customStartDate = operationalCustomStartDate,
                                    customEndDate = operationalCustomEndDate,
                                    dateOnlyFormat = dateOnlyFormat,
                                    onSelectHorizon = onSelectOperationalHorizon,
                                    onPickCustomRange = onOpenOperationalDateRange,
                                    onClearFilter = { onSelectOperationalHorizon(TimeHorizon.ALL) }
                                )
                            }

                            if (windowInfo.isExpanded) {
                                item(key = "op_period_tablet", contentType = "op_period_tablet") {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Box(Modifier.weight(1.1f)) {
                                            OperationalHeroCard(
                                                report = operationalReport,
                                                currencyFormatter = currencyFormatter
                                            )
                                        }
                                        Box(Modifier.weight(0.9f)) {
                                            OperationalSummaryTiles(
                                                report = operationalReport,
                                                currencyFormatter = currencyFormatter
                                            )
                                        }
                                    }
                                }
                            } else {
                                item(key = "op_hero", contentType = "op_hero") {
                                    OperationalHeroCard(
                                        report = operationalReport,
                                        currencyFormatter = currencyFormatter
                                    )
                                }
                                item(key = "op_tiles", contentType = "op_tiles") {
                                    OperationalSummaryTiles(
                                        report = operationalReport,
                                        currencyFormatter = currencyFormatter
                                    )
                                }
                            }
                        }

                        item(key = "cycles_header", contentType = "section_header") {
                            AlynSectionHeader(
                                title = "Purchase Breakdown",
                                badgeText = "${operationalCycles.size} ${if (operationalCycles.size == 1) "purchase" else "purchases"}"
                            )
                        }

                        if (operationalCycles.isEmpty()) {
                            item(key = "cycles_empty", contentType = "empty_card") {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                    shape = MaterialTheme.shapes.medium,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(20.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Inventory2,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                            modifier = Modifier.size(36.dp)
                                        )
                                        Spacer(Modifier.height(8.dp))
                                        Text(
                                            text = "No capital cycles logged yet",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        } else {
                            val visibleCycles = if (showAllCycles) operationalCycles else operationalCycles.take(5)
                            items(
                                items = visibleCycles,
                                key = { "cycle_${it.expense.id}" },
                                contentType = { "capital_cycle_card" }
                            ) { cycle ->
                                CapitalCycleCard(
                                    cycle = cycle,
                                    currencyFormatter = currencyFormatter,
                                    dateFormatter = sdf,
                                    onEdit = { onEditOperationalExpense(cycle.expense) },
                                    onDelete = { onDeleteOperationalExpense(cycle.expense) }
                                )
                            }
                            if (!showAllCycles && operationalCycles.size > 5) {
                                item(key = "show_all_cycles", contentType = "action_row") {
                                    TextButton(
                                        onClick = { showAllCycles = true },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                    ) {
                                        Text("Show all ${operationalCycles.size} purchases")
                                    }
                                }
                            }
                        }

                        item(key = "daily_ledger_header", contentType = "section_header") {
                            AlynSectionHeader(
                                title = "Daily Operations Ledger",
                                badgeText = "${operationalReport.dailySummaries.size} ${if (operationalReport.dailySummaries.size == 1) "day" else "days"}"
                            )
                        }

                        item(key = "daily_ledger_table", contentType = "daily_ledger_table") {
                            OperationalDailyTable(
                                dailySummaries = operationalReport.dailySummaries,
                                currencyFormatter = currencyFormatter,
                                onEditExpense = onEditOperationalExpense,
                                onDeleteExpense = onDeleteOperationalExpense
                            )
                        }

                        item(key = "store_expenses_header", contentType = "section_header") {
                            AlynSectionHeader(
                                title = "Store Operational Expenses",
                                actionLabel = "Add Expense",
                                onAction = onAddOperationalExpense
                            )
                        }

                        if (operationalReport.filteredStoreExpenses.isEmpty()) {
                            item(key = "store_expenses_empty", contentType = "empty_card") {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                    shape = MaterialTheme.shapes.medium,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.LocalShipping,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                            modifier = Modifier.size(40.dp)
                                        )
                                        Spacer(Modifier.height(8.dp))
                                        Text(
                                            text = "No store expenses logged in this date range",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Spacer(Modifier.height(12.dp))
                                        Button(
                                            onClick = onAddOperationalExpense,
                                            shape = MaterialTheme.shapes.small,
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Log Store Expense")
                                        }
                                    }
                                }
                            }
                        } else {
                            items(
                                items = operationalReport.filteredStoreExpenses,
                                key = { "opexp_${it.id}" },
                                contentType = { "op_expense_card" }
                            ) { exp ->
                                OperationalExpenseItemCard(
                                    expense = exp,
                                    currencyFormatter = currencyFormatter,
                                    dateFormatter = sdf,
                                    onEdit = { onEditOperationalExpense(exp) },
                                    onDelete = { onDeleteOperationalExpense(exp) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Compact corner M3 FloatingActionButton (matches Inventory, avoids obscuring headings)
        FloatingActionButton(
            onClick = {
                when (activeTab) {
                    "BORROWS" -> onAddBorrow()
                    "OPERATIONAL" -> onAddOperationalExpense()
                    else -> onAddCashOut()
                }
            },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = shellBottomPadding + 16.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = when (activeTab) {
                    "BORROWS" -> "Add Borrow"
                    "OPERATIONAL" -> "Add Store Expense"
                    else -> "Add Cash-Out"
                }
            )
        }
    }
}

@Composable
private fun BorrowEntryCard(
    entry: BorrowEntry,
    currencyFormatter: NumberFormat,
    dateFormatter: SimpleDateFormat,
    onMarkReturned: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val alynColors = AlynTheme.colors
    val isReturned = entry.returnedTimestamp != null
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Surface(
                        modifier = Modifier.size(36.dp),
                        shape = CircleShape,
                        color = alynColors.borrowContainer
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.People, contentDescription = null, tint = alynColors.borrow, modifier = Modifier.size(18.dp))
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(entry.borrowerName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(dateFormatter.format(Date(entry.timestamp)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = formatPeso(currencyFormatter, entry.amount),
                        style = MaterialTheme.typography.titleMedium.tabularNumbers().copy(fontWeight = FontWeight.Black),
                        color = if (isReturned) alynColors.paid else alynColors.borrow
                    )
                    StatusPill(
                        text = if (isReturned) "RETURNED" else "OPEN",
                        color = if (isReturned) alynColors.paid else alynColors.borrow,
                        containerColor = if (isReturned) alynColors.paidContainer else alynColors.borrowContainer,
                        showDot = false
                    )
                }
            }

            if (!entry.note.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.extraSmall) {
                    Text(
                        text = entry.note,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            if (entry.returnedTimestamp != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Returned: ${dateFormatter.format(Date(entry.returnedTimestamp))}",
                    style = MaterialTheme.typography.labelSmall,
                    color = alynColors.paid
                )
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (!isReturned) {
                    TextButton(
                        onClick = onMarkReturned,
                        colors = ButtonDefaults.textButtonColors(contentColor = alynColors.paid),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Returned")
                    }
                }
                TextButton(onClick = onEdit, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Edit")
                }
                TextButton(
                    onClick = onDelete,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Delete")
                }
            }
        }
    }
}

@Composable
private fun BorrowEntryFormDialog(
    entry: BorrowEntry?,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (borrowerName: String, amount: Double, note: String?) -> Unit
) {
    var borrowerName by remember { mutableStateOf(entry?.borrowerName ?: "") }
    var amountText by remember { mutableStateOf(entry?.amount?.let(::formatDraftAmount) ?: "") }
    var note by remember { mutableStateOf(entry?.note ?: "") }

    val amount = amountText.toDoubleOrNull()
    val canSave = !isSaving && borrowerName.isNotBlank() && amount != null && amount > 0.0

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        containerColor = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.extraLarge,
        icon = { Icon(Icons.Default.People, contentDescription = null, tint = AlynTheme.colors.borrow, modifier = Modifier.size(32.dp)) },
        title = { Text(if (entry == null) "Log Family Borrow" else "Edit Borrow Entry", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(
                modifier = Modifier
                    .imePadding()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = borrowerName,
                    onValueChange = { borrowerName = it },
                    label = { Text("Borrower Name *") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = sanitizeDecimalInput(it) },
                    label = { Text("Amount (₱) *") },
                    prefix = { Text("₱ ", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Note (optional)") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(borrowerName.trim(), amount ?: 0.0, note.trim().ifBlank { null }) },
                enabled = canSave,
                modifier = Modifier.heightIn(min = 48.dp)
            ) { Text(if (isSaving) "Saving…" else "Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun CapitalRecoveryHeroCard(
    overview: CapitalRecoveryOverview,
    currencyFormatter: NumberFormat
) {
    val alynColors = AlynTheme.colors
    val isProfit = overview.isOverallProfitable
    val hasCycles = overview.totalCycles > 0

    val badgeFg = when {
        !hasCycles -> MaterialTheme.colorScheme.onSurfaceVariant
        isProfit -> alynColors.paid
        else -> alynColors.unpaid
    }
    val badgeBg = when {
        !hasCycles -> MaterialTheme.colorScheme.surfaceContainer
        isProfit -> alynColors.paidContainer
        else -> alynColors.unpaidContainer
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.extraLarge,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPill(
                    text = when {
                        !hasCycles -> "NO PURCHASES"
                        isProfit -> "IN PROFIT"
                        else -> "EARNING BACK"
                    },
                    color = badgeFg,
                    containerColor = badgeBg
                )
                Text(
                    text = "All Time",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(14.dp))

            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Profit So Far",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (!hasCycles) "₱0.00"
                    else "${if (overview.totalNetProfit > 0) "+" else ""}${formatPeso(currencyFormatter, overview.totalNetProfit)}",
                    style = MaterialTheme.typography.headlineMedium.tabularNumbers().copy(fontWeight = FontWeight.Black),
                    color = if (!hasCycles) MaterialTheme.colorScheme.onSurface else badgeFg
                )
            }

            if (hasCycles) {
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(
                    progress = { (overview.activeCycleRecoveryRate / 100.0).toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
                    color = if (overview.activeCycleOutstanding == 0.0) alynColors.paid else alynColors.borrow,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
                Spacer(Modifier.height(8.dp))

                val rateStr = String.format(Locale.US, "%.1f", overview.activeCycleRecoveryRate)
                val activeSubLine = if (overview.activeCycleOutstanding > 0.0) {
                    "Current batch: $rateStr% covered · ${formatPeso(currencyFormatter, overview.activeCycleOutstanding)} left"
                } else {
                    "Current batch: $rateStr% covered · Cost recovered"
                }
                Text(
                    text = activeSubLine,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (overview.activeCycleOutstanding == 0.0) alynColors.paid else MaterialTheme.colorScheme.onSurface
                )

                if (overview.historicalUnrecoveredCount > 0) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "${overview.historicalUnrecoveredCount} past ${if (overview.historicalUnrecoveredCount == 1) "purchase" else "purchases"} didn't fully pay back (–${formatPeso(currencyFormatter, overview.historicalUnrecoveredTotal)} total)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun OperationalHeroCard(
    report: OperationalReportSummary,
    currencyFormatter: NumberFormat
) {
    val alynColors = AlynTheme.colors
    val isProfit = report.isProfitable
    val accentFg = if (isProfit) alynColors.paid else alynColors.unpaid
    val accentBg = if (isProfit) alynColors.paidContainer else alynColors.unpaidContainer
    val onAccent = if (isProfit) alynColors.onPaid else alynColors.onUnpaid

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.extraLarge,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPill(
                    text = if (isProfit) "PROFIT (PERIOD)" else "RECOVERING (PERIOD)",
                    color = accentFg,
                    containerColor = accentBg
                )
                Text(
                    text = report.rangeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(14.dp))

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = accentBg.copy(alpha = 0.65f),
                shape = MaterialTheme.shapes.medium
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isProfit) "Profit (${report.rangeLabel})" else "To Break-Even (${report.rangeLabel})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = formatPeso(currencyFormatter, if (isProfit) report.netProfit else report.remainingToBreakEven),
                            style = MaterialTheme.typography.headlineSmall.tabularNumbers().copy(fontWeight = FontWeight.Black),
                            color = accentFg
                        )
                    }
                    Surface(color = accentFg, shape = CircleShape) {
                        Text(
                            text = if (isProfit) "+${String.format(Locale.US, "%.1f", report.profitMargin)}%"
                            else "${report.recoveryRate.toInt()}% rec.",
                            style = MaterialTheme.typography.labelSmall.tabularNumbers().copy(fontWeight = FontWeight.Bold),
                            color = onAccent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            LinearProgressIndicator(
                progress = { (report.recoveryRate / 100.0).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(CircleShape),
                color = if (isProfit) alynColors.paid else MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )

            Spacer(Modifier.height(8.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = "Sales: ${formatPeso(currencyFormatter, report.totalSales)}",
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Expenses: ${formatPeso(currencyFormatter, report.totalExpenses)}",
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun OperationalSummaryTiles(
    report: OperationalReportSummary,
    currencyFormatter: NumberFormat
) {
    val alynColors = AlynTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OperationalMiniTile(
                label = "Gross Sales (${report.totalOrders})",
                value = formatPeso(currencyFormatter, report.totalSales),
                valueColor = alynColors.paid,
                containerColor = alynColors.paidContainer.copy(alpha = 0.65f),
                modifier = Modifier.weight(1f)
            )
            OperationalMiniTile(
                label = "Total Expenses",
                value = formatPeso(currencyFormatter, report.totalExpenses),
                valueColor = MaterialTheme.colorScheme.onSurface,
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.weight(1f)
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OperationalMiniTile(
                label = "Store Expenses",
                value = formatPeso(currencyFormatter, report.totalStoreExpenses),
                valueColor = MaterialTheme.colorScheme.primary,
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                modifier = Modifier.weight(1f)
            )
            OperationalMiniTile(
                label = "Employee Logs",
                value = formatPeso(currencyFormatter, report.totalEmployeeExpenses),
                valueColor = alynColors.warningText,
                containerColor = alynColors.warningContainer.copy(alpha = 0.7f),
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun OperationalMiniTile(
    label: String,
    value: String,
    valueColor: Color,
    containerColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = containerColor,
        shape = MaterialTheme.shapes.small
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun OperationalDateFilterBar(
    selectedHorizon: TimeHorizon,
    customStartDate: String?,
    customEndDate: String?,
    dateOnlyFormat: SimpleDateFormat,
    onSelectHorizon: (TimeHorizon) -> Unit,
    onPickCustomRange: () -> Unit,
    onClearFilter: () -> Unit
) {
    val displayFmt = remember { shopDateFormat("MMM d") }
    val isCustom = selectedHorizon == TimeHorizon.CUSTOM && customStartDate != null

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        listOf(
            TimeHorizon.ALL to "All Time",
            TimeHorizon.DAY to "Today",
            TimeHorizon.WEEK to "7D",
            TimeHorizon.THIRTY_DAYS to "30D",
            TimeHorizon.MTD to "MTD"
        ).forEach { (horizon, label) ->
            val isSelected = selectedHorizon == horizon && !isCustom
            FilterChip(
                selected = isSelected,
                onClick = { onSelectHorizon(horizon) },
                label = { Text(label, style = MaterialTheme.typography.labelMedium) }
            )
        }

        val customLabel = if (isCustom && !customStartDate.isNullOrBlank()) {
            val s = try { displayFmt.format(dateOnlyFormat.parse(customStartDate) ?: Date()) } catch (_: Exception) { customStartDate }
            val e = if (!customEndDate.isNullOrBlank() && customEndDate != customStartDate) {
                try { displayFmt.format(dateOnlyFormat.parse(customEndDate) ?: Date()) } catch (_: Exception) { customEndDate }
            } else null
            if (e != null) "$s – $e" else s
        } else "Range"

        FilterChip(
            selected = isCustom,
            onClick = onPickCustomRange,
            leadingIcon = { Icon(Icons.Default.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp)) },
            label = { Text(customLabel, style = MaterialTheme.typography.labelMedium) }
        )

        if (isCustom) {
            TextButton(onClick = onClearFilter, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Clear", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun OperationalDailyTable(
    dailySummaries: List<OperationalDailySummary>,
    currencyFormatter: NumberFormat,
    onEditExpense: (OperationalExpense) -> Unit,
    onDeleteExpense: (OperationalExpense) -> Unit
) {
    val isWide = AlynTheme.windowInfo.isMediumOrLarger
    if (dailySummaries.isEmpty()) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No operations or sales logged in this period.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (isWide) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Date", modifier = Modifier.weight(1.3f), style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold))
                    Text("Store", modifier = Modifier.weight(1.1f), style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), textAlign = TextAlign.End)
                    Text("Emp", modifier = Modifier.weight(1.0f), style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), textAlign = TextAlign.End)
                    Text("Sales", modifier = Modifier.weight(1.2f), style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), textAlign = TextAlign.End)
                    Text("Net P/L", modifier = Modifier.weight(1.3f), style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), textAlign = TextAlign.End)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }

            dailySummaries.forEachIndexed { index, summary ->
                OperationalDailyTableRow(
                    summary = summary,
                    currencyFormatter = currencyFormatter,
                    isWide = isWide,
                    isEven = index % 2 == 0,
                    onEditExpense = onEditExpense,
                    onDeleteExpense = onDeleteExpense
                )
                if (index < dailySummaries.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                }
            }
        }
    }
}

@Composable
private fun OperationalDailyTableRow(
    summary: OperationalDailySummary,
    currencyFormatter: NumberFormat,
    isWide: Boolean,
    isEven: Boolean,
    onEditExpense: (OperationalExpense) -> Unit,
    onDeleteExpense: (OperationalExpense) -> Unit
) {
    var expanded by rememberSaveable(summary.dateString) { mutableStateOf(false) }
    val alynColors = AlynTheme.colors
    val isProfit = summary.isProfitable

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isEven) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerLow)
            .semantics {
                stateDescription = if (expanded) "Expanded" else "Collapsed"
            }
            .clickable(onClickLabel = if (expanded) "Collapse day breakdown" else "Expand day breakdown") {
                expanded = !expanded
            }
    ) {
        if (isWide) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1.3f)) {
                    Text(
                        text = summary.displayDate,
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = summary.status,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = if (isProfit) alynColors.paid else alynColors.unpaid
                        )
                        Icon(
                            imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Text(
                    text = if (summary.storeExpense > 0) formatCompactPeso(currencyFormatter, summary.storeExpense) else "—",
                    modifier = Modifier.weight(1.1f),
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = if (summary.storeExpense > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = if (summary.employeeExpense > 0) formatCompactPeso(currencyFormatter, summary.employeeExpense) else "—",
                    modifier = Modifier.weight(1.0f),
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = if (summary.employeeExpense > 0) alynColors.warningText else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Column(modifier = Modifier.weight(1.2f), horizontalAlignment = Alignment.End) {
                    Text(
                        text = formatCompactPeso(currencyFormatter, summary.sales),
                        style = MaterialTheme.typography.bodySmall.tabularNumbers().copy(fontWeight = FontWeight.Bold),
                        color = if (summary.sales > 0) alynColors.paid else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (summary.orderCount > 0) {
                        Text(
                            text = "${summary.orderCount} ord",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Text(
                    text = "${if (summary.netProfit >= 0) "+" else ""}${formatCompactPeso(currencyFormatter, summary.netProfit)}",
                    modifier = Modifier.weight(1.3f),
                    style = MaterialTheme.typography.bodySmall.tabularNumbers().copy(fontWeight = FontWeight.Black),
                    color = if (isProfit) alynColors.paid else alynColors.unpaid,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else {
            // Font-scale-safe 2-row compact phone ledger layout (no 5-column numeric collisions at 1.5x–2.0x text scale)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = summary.displayDate,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        StatusPill(
                            text = summary.status,
                            color = if (isProfit) alynColors.paid else alynColors.unpaid,
                            containerColor = if (isProfit) alynColors.paidContainer else alynColors.unpaidContainer,
                            showDot = false
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "${if (summary.netProfit >= 0) "+" else ""}${formatCompactPeso(currencyFormatter, summary.netProfit)}",
                            style = MaterialTheme.typography.titleSmall.tabularNumbers().copy(fontWeight = FontWeight.Black),
                            color = if (isProfit) alynColors.paid else alynColors.unpaid
                        )
                        Icon(
                            imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Sales ${formatCompactPeso(currencyFormatter, summary.sales)} (${summary.orderCount})",
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = alynColors.paid
                    )
                    Text(
                        text = "Store ${if (summary.storeExpense > 0) formatCompactPeso(currencyFormatter, summary.storeExpense) else "—"} · Emp ${if (summary.employeeExpense > 0) formatCompactPeso(currencyFormatter, summary.employeeExpense) else "—"}",
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(),
            exit = shrinkVertically()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Breakdown for ${summary.displayDate}",
                    style = MaterialTheme.typography.labelLarge
                )

                if (summary.storeExpenses.isNotEmpty()) {
                    Text(
                        text = "Store Expenses (${summary.storeExpenses.size})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    summary.storeExpenses.forEach { exp ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(exp.title, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold))
                                if (!exp.note.isNullOrBlank()) {
                                    Text("Note: ${exp.note}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "-${formatPeso(currencyFormatter, exp.amount)}",
                                    style = MaterialTheme.typography.bodySmall.tabularNumbers().copy(fontWeight = FontWeight.Bold),
                                    color = alynColors.unpaid
                                )
                                IconButton(onClick = { onEditExpense(exp) }, modifier = Modifier.size(48.dp)) {
                                    Icon(Icons.Default.Edit, contentDescription = "Edit expense", modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { onDeleteExpense(exp) }, modifier = Modifier.size(48.dp)) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete expense", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }

                if (summary.employeeExpenses.isNotEmpty()) {
                    Text(
                        text = "Employee Wages & Cash-Outs (${summary.employeeExpenses.size})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    summary.employeeExpenses.forEach { cash ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = cash.cashierName.ifBlank { "Employee Cash Out" },
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold)
                                )
                                if (!cash.note.isNullOrBlank()) {
                                    Text("Note: ${cash.note}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Text(
                                text = "-${formatPeso(currencyFormatter, cash.amount)}",
                                style = MaterialTheme.typography.bodySmall.tabularNumbers().copy(fontWeight = FontWeight.Bold),
                                color = alynColors.warningText
                            )
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Gross Sales (${summary.orderCount} orders)", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold))
                    Text(
                        text = "+${formatPeso(currencyFormatter, summary.sales)}",
                        style = MaterialTheme.typography.bodySmall.tabularNumbers().copy(fontWeight = FontWeight.Bold),
                        color = alynColors.paid
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = if (summary.netProfit >= 0) "Daily Net Profit" else "Daily Net Deficit",
                        style = MaterialTheme.typography.titleSmall,
                        color = if (isProfit) alynColors.paid else alynColors.unpaid
                    )
                    Text(
                        text = "${if (summary.netProfit >= 0) "+" else ""}${formatPeso(currencyFormatter, summary.netProfit)}",
                        style = MaterialTheme.typography.titleSmall.tabularNumbers().copy(fontWeight = FontWeight.Black),
                        color = if (isProfit) alynColors.paid else alynColors.unpaid
                    )
                }
            }
        }
    }
}

@Composable
private fun OperationalExpenseItemCard(
    expense: OperationalExpense,
    currencyFormatter: NumberFormat,
    dateFormatter: SimpleDateFormat,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        modifier = Modifier.size(38.dp),
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.LocalShipping, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(18.dp))
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(expense.title, style = MaterialTheme.typography.titleSmall)
                        Text(dateFormatter.format(Date(expense.timestamp)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(
                    text = formatPeso(currencyFormatter, expense.amount),
                    style = MaterialTheme.typography.titleMedium.tabularNumbers().copy(fontWeight = FontWeight.Black),
                    color = AlynTheme.colors.unpaid
                )
            }

            if (!expense.note.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.extraSmall) {
                    Text(
                        text = "Note: ${expense.note}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onEdit, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Edit")
                }
                TextButton(
                    onClick = onDelete,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Delete")
                }
            }
        }
    }
}

@Composable
private fun CapitalCycleCard(
    cycle: OperationalCycleSummary,
    currencyFormatter: NumberFormat,
    dateFormatter: SimpleDateFormat,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val alynColors = AlynTheme.colors
    val isRecovered = cycle.netBalance >= 0.0
    val progressFraction = (cycle.recoveryRate / 100.0).toFloat().coerceIn(0f, 1f)

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        modifier = Modifier.size(38.dp),
                        shape = MaterialTheme.shapes.small,
                        color = if (cycle.isActive) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = when {
                                    cycle.isActive -> Icons.Default.Autorenew
                                    cycle.isQueued -> Icons.Default.Schedule
                                    else -> Icons.Default.Inventory2
                                },
                                contentDescription = null,
                                tint = if (cycle.isActive) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(cycle.expense.title, style = MaterialTheme.typography.titleSmall)
                        Text(dateFormatter.format(Date(cycle.expense.timestamp)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (cycle.isActive) {
                        StatusPill(
                            text = "ONGOING",
                            color = alynColors.borrow,
                            containerColor = alynColors.borrowContainer,
                            showDot = false
                        )
                    }
                    if (cycle.isQueued) {
                        StatusPill(
                            text = "QUEUED",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            showDot = false
                        )
                    } else {
                        StatusPill(
                            text = if (isRecovered) "RECOVERED" else "DEFICIT",
                            color = if (isRecovered) alynColors.paid else alynColors.unpaid,
                            containerColor = if (isRecovered) alynColors.paidContainer else alynColors.unpaidContainer,
                            showDot = false
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("Paid Sales (${cycle.periodOrderCount})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(formatPeso(currencyFormatter, cycle.periodSalesTotal), style = MaterialTheme.typography.titleSmall.tabularNumbers())
                }
                Column {
                    Text("Emp Wages", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(formatPeso(currencyFormatter, cycle.periodEmployeeExpenses), style = MaterialTheme.typography.titleSmall.tabularNumbers())
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("Total Cost", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(formatPeso(currencyFormatter, cycle.totalPeriodCost), style = MaterialTheme.typography.titleSmall.tabularNumbers(), color = alynColors.unpaid)
                }
            }

            LinearProgressIndicator(
                progress = { if (cycle.isQueued) 0f else progressFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape),
                color = if (isRecovered) alynColors.paid else alynColors.borrow,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (cycle.isQueued) "0.0% covered · Waiting in queue"
                    else "${String.format(Locale.US, "%.1f", cycle.recoveryRate)}% covered",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (cycle.isQueued) "Target: " else if (isRecovered) "Net Profit: " else "Deficit: ",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = (if (cycle.netBalance > 0 && !cycle.isQueued) "+" else "") +
                            formatPeso(currencyFormatter, if (cycle.isQueued) -cycle.netBalance else cycle.netBalance),
                        style = MaterialTheme.typography.titleSmall.tabularNumbers().copy(fontWeight = FontWeight.Black),
                        color = when {
                            cycle.isQueued -> MaterialTheme.colorScheme.onSurfaceVariant
                            isRecovered -> alynColors.paid
                            else -> alynColors.unpaid
                        }
                    )
                }
            }

            if (!cycle.expense.note.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.extraSmall) {
                    Text(
                        text = "Note: ${cycle.expense.note}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onEdit, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Edit")
                }
                TextButton(
                    onClick = onDelete,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Delete")
                }
            }
        }
    }
}

@Composable
private fun CashOutEntryCard(
    entry: CashOutEntry,
    currencyFormatter: NumberFormat,
    dateFormatter: SimpleDateFormat,
    canModify: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Surface(
                        modifier = Modifier.size(34.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Person, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(18.dp))
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = entry.cashierName.ifBlank { "Employee Expense" },
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = dateFormatter.format(Date(entry.timestamp)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    text = formatPeso(currencyFormatter, entry.amount),
                    style = MaterialTheme.typography.titleMedium.tabularNumbers().copy(fontWeight = FontWeight.Black),
                    color = AlynTheme.colors.unpaid
                )
            }

            if (!entry.note.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.extraSmall) {
                    Text(
                        text = entry.note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            if (canModify) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onEdit, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Edit")
                    }
                    TextButton(
                        onClick = onDelete,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Delete")
                    }
                }
            }
        }
    }
}

@Composable
private fun CashOutEntryFormDialog(
    entry: CashOutEntry?,
    defaultCashierName: String,
    lockCashierName: Boolean,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (cashierName: String, amount: Double, note: String?) -> Unit
) {
    var cashierName by remember { mutableStateOf(entry?.cashierName ?: defaultCashierName) }
    var amountText by remember { mutableStateOf(entry?.amount?.let(::formatDraftAmount) ?: "") }
    var note by remember { mutableStateOf(entry?.note ?: "") }

    val amount = amountText.toDoubleOrNull()
    val canSave = !isSaving && amount != null && amount > 0.0

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        containerColor = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.extraLarge,
        icon = { Icon(Icons.Default.AccountBalanceWallet, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp)) },
        title = { Text(if (entry == null) "Log Employee Expense" else "Edit Employee Expense", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(
                modifier = Modifier
                    .imePadding()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = cashierName,
                    onValueChange = { cashierName = it },
                    label = { Text("Employee Name (optional)") },
                    placeholder = { Text("e.g. Staff / Cashier name") },
                    singleLine = true,
                    enabled = !lockCashierName,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Quick:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    listOf(100.0, 200.0).forEach { quickAmt ->
                        FilterChip(
                            selected = amount == quickAmt,
                            onClick = { amountText = quickAmt.toLong().toString() },
                            label = { Text("₱${quickAmt.toLong()}", style = MaterialTheme.typography.labelLarge) }
                        )
                    }
                }

                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = sanitizeDecimalInput(it) },
                    label = { Text("Amount (₱)") },
                    prefix = { Text("₱ ", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Note (optional)") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(cashierName.trim(), amount ?: 0.0, note.trim().ifBlank { null }) },
                enabled = canSave,
                modifier = Modifier.heightIn(min = 48.dp)
            ) { Text(if (isSaving) "Saving…" else "Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Cancel")
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OperationalExpenseFormDialog(
    entry: OperationalExpense?,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (title: String, amount: Double, note: String?, timestamp: Long) -> Unit
) {
    var title by remember { mutableStateOf(entry?.title ?: "") }
    var amountText by remember { mutableStateOf(entry?.amount?.let(::formatDraftAmount) ?: "") }
    var note by remember { mutableStateOf(entry?.note ?: "") }
    var expenseTimestamp by remember { mutableLongStateOf(entry?.timestamp ?: System.currentTimeMillis()) }
    var showDatePicker by remember { mutableStateOf(false) }

    val displayDateFormat = remember { shopDateFormat("MMM d, yyyy") }
    val datePickerState = rememberDatePickerState(initialSelectedDateMillis = expenseTimestamp)

    val amount = amountText.toDoubleOrNull()
    val canSave = !isSaving && title.isNotBlank() && amount != null && amount > 0.0

    if (showDatePicker) {
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let { expenseTimestamp = it }
                    showDatePicker = false
                }) { Text("Apply") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("Cancel") }
            }
        ) {
            DatePicker(
                state = datePickerState,
                title = { Text("Select Expense Date", modifier = Modifier.padding(start = 24.dp, top = 16.dp)) }
            )
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        containerColor = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.extraLarge,
        icon = { Icon(Icons.Default.LocalShipping, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp)) },
        title = { Text(if (entry == null) "Log Store Expense" else "Edit Store Expense", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(
                modifier = Modifier
                    .imePadding()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Expense Title") },
                    placeholder = { Text("e.g. Feeds Delivery, Supplies") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = sanitizeDecimalInput(it) },
                    label = { Text("Amount (₱)") },
                    prefix = { Text("₱ ", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) },
                    placeholder = { Text("e.g. 10000") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Note / Supplier (optional)") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                )

                Surface(
                    onClick = { showDatePicker = true },
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.CalendarMonth, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text("Expense Date", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(displayDateFormat.format(Date(expenseTimestamp)), style = MaterialTheme.typography.titleSmall)
                            }
                        }
                        Text("Change", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(title.trim(), amount ?: 0.0, note.trim().ifBlank { null }, expenseTimestamp) },
                enabled = canSave,
                modifier = Modifier.heightIn(min = 48.dp)
            ) { Text(if (isSaving) "Saving…" else "Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Cancel")
            }
        }
    )
}

private fun formatDraftAmount(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

private val PreviewCashEntries = listOf(
    CashOutEntry(id = 1, cashierName = "Luigi", amount = 200.0, note = "Daily allowance", timestamp = 1798256000000L),
    CashOutEntry(id = 2, cashierName = "Maria", amount = 100.0, note = "Lunch / fare", timestamp = 1798242000000L)
)

private val PreviewOpExpense = OperationalExpense(
    id = 1,
    title = "B-Meg Feeds Delivery (25 sacks)",
    amount = 18500.0,
    note = "Supplier: North Poultry Dist.",
    timestamp = 1798170000000L
)

@Preview(name = "Cash Log — Employee Light", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun CashLogEmployeeLightPreview() {
    MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(390)) {
        CashLogScreenContent(
            activeTab = "EMPLOYEE",
            isAdmin = true,
            currentRole = Role.ADMIN,
            currentCashierName = "Alyn",
            entries = PreviewCashEntries,
            allEntriesCount = 2,
            todayTotal = 300.0,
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
    }
}

@Preview(name = "Cash Log — Operational Dark", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun CashLogOperationalDarkPreview() {
    MyApplicationTheme(darkTheme = true, windowInfo = calculateWindowInfo(390)) {
        CashLogScreenContent(
            activeTab = "OPERATIONAL",
            isAdmin = true,
            currentRole = Role.ADMIN,
            currentCashierName = "Alyn",
            entries = PreviewCashEntries,
            allEntriesCount = 2,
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
                filteredStoreExpenses = listOf(PreviewOpExpense)
            ),
            operationalHorizon = TimeHorizon.ALL,
            operationalCustomStartDate = null,
            operationalCustomEndDate = null,
            operationalCycles = listOf(
                OperationalCycleSummary(
                    expense = PreviewOpExpense,
                    periodStartTimestamp = 1798170000000L,
                    periodEndTimestamp = null,
                    periodSalesTotal = 24200.0,
                    periodOrderCount = 32,
                    periodEmployeeExpenses = 300.0,
                    totalPeriodCost = 18800.0,
                    netBalance = 5400.0,
                    recoveryRate = 128.7,
                    isActive = true
                )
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
            onRetryLoad = {}
        )
    }
}
