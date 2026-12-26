package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.data.Product
import com.example.data.ProductVariation
import com.example.ui.theme.*
import com.example.viewmodel.CartItem
import java.text.NumberFormat
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun POSVariantPickerSheet(
    product: Product,
    productVars: List<ProductVariation>,
    stockInfo: ProductStockInfo,
    allowCustomPrices: Boolean,
    enforceStock: Boolean,
    currencyFormatter: NumberFormat,
    sheetState: SheetState,
    onDismiss: () -> Unit,
    onAddToCart: (ProductVariation, Double, Double?) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var selectedVarId by rememberSaveable(product.id) { mutableIntStateOf(productVars.firstOrNull()?.id ?: 0) }
    val selectedVar = productVars.firstOrNull { it.id == selectedVarId } ?: productVars.firstOrNull()

    var qtyInput by rememberSaveable(product.id) { mutableStateOf("1") }
    var isCustomPriceEnabled by rememberSaveable(product.id, selectedVar?.id) { mutableStateOf(false) }
    var customPriceInput by rememberSaveable(product.id, selectedVar?.id) { mutableStateOf("") }

    val parsedQty = qtyInput.toDoubleOrNull()?.takeIf { it > 0.0 } ?: 0.0
    val requiredBaseUnits = parsedQty * (selectedVar?.multiplier ?: 1.0)
    val remainingStock = stockInfo.remainingStock
    val exceedsStock = remainingStock != null && requiredBaseUnits > remainingStock + 1e-6

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = null,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        val alynColors = AlynTheme.colors
        val activeUnitPricePreview = if (isCustomPriceEnabled) {
            customPriceInput.toDoubleOrNull() ?: (selectedVar?.price ?: 0.0)
        } else {
            selectedVar?.price ?: 0.0
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
        ) {
            // ── Curved-Bottom Dark Hero showcasing actual product photo (Reference Screen 2) ──
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        color = alynColors.heroGradientStart,
                        shape = RoundedCornerShape(
                            topStart = 28.dp,
                            topEnd = 28.dp,
                            bottomStart = 44.dp,
                            bottomEnd = 44.dp
                        )
                    )
                    .padding(horizontal = 20.dp, vertical = 16.dp)
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(48.dp)
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = alynColors.onHero)
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = product.name,
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                        color = alynColors.onHero,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 40.dp)
                    )
                    Spacer(Modifier.height(4.dp))
                    val stockNote = if (stockInfo.level != StockLevel.UNTRACKED) {
                        "${product.category} · ${stockInfo.badgeText}"
                    } else product.category
                    Text(
                        text = stockNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = alynColors.onHeroMuted
                    )

                    Spacer(Modifier.height(14.dp))

                    AlynProductThumbnail(
                        name = product.name,
                        category = product.category,
                        imageUri = product.imageUri,
                        shape = RoundedCornerShape(22.dp),
                        iconSize = 48.dp,
                        containerColor = alynColors.heroChipSurface,
                        iconTint = alynColors.onHero,
                        modifier = Modifier.size(128.dp)
                    )

                    Spacer(Modifier.height(14.dp))

                    AccentPesoText(
                        amount = activeUnitPricePreview,
                        formatter = currencyFormatter,
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                        numeralColor = alynColors.onHero,
                        pesoColor = alynColors.accent
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp)
            ) {
                Text(
                    text = "Choose Size / Package",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(8.dp))

            // Variation options
            productVars.forEach { variation ->
                val isSelected = selectedVar?.id == variation.id
                Surface(
                    onClick = {
                        selectedVarId = variation.id
                        qtyInput = "1"
                        isCustomPriceEnabled = false
                        customPriceInput = ""
                    },
                    shape = MaterialTheme.shapes.small,
                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                    border = if (isSelected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .heightIn(min = 52.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = variation.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                            )
                            if (variation.multiplier != 1.0 && product.supplyCount != null) {
                                Text(
                                    text = "Deducts ${fmtQty(variation.multiplier)} stock / unit",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.88f)
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = formatPeso(currencyFormatter, variation.price),
                                style = MaterialTheme.typography.titleSmall.tabularNumbers().copy(fontWeight = FontWeight.Black),
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary
                            )
                            if (isSelected) {
                                Spacer(Modifier.width(8.dp))
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Custom price override (owner-controlled for cashiers)
            val defaultPrice = selectedVar?.price ?: 0.0
            if (allowCustomPrices) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    color = if (isCustomPriceEnabled) MaterialTheme.colorScheme.surface
                    else MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(
                        1.dp,
                        if (isCustomPriceEnabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                        else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = null,
                                    tint = if (isCustomPriceEnabled) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Custom / Manual Price",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (isCustomPriceEnabled) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Switch(
                                checked = isCustomPriceEnabled,
                                onCheckedChange = { checked ->
                                    isCustomPriceEnabled = checked
                                    if (checked && customPriceInput.isBlank()) {
                                        customPriceInput = fmtQty(defaultPrice)
                                    }
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                                    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    uncheckedBorderColor = MaterialTheme.colorScheme.outline
                                )
                            )
                        }

                        if (isCustomPriceEnabled) {
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = customPriceInput,
                                onValueChange = { customPriceInput = sanitizeDecimalInput(it) },
                                label = { Text("Manual Unit Price (₱)") },
                                placeholder = { Text(fmtQty(defaultPrice)) },
                                prefix = {
                                    Text(
                                        "₱ ",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                textStyle = MaterialTheme.typography.titleMedium.tabularNumbers(),
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Standard catalog price: ${formatPeso(currencyFormatter, defaultPrice)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Clean soft-green pill quantity bar with +/- circles
            Surface(
                shape = CircleShape,
                color = alynColors.heroGradientStart,
                contentColor = alynColors.onHero,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Quantity",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = alynColors.onHero
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            onClick = {
                                val current = qtyInput.toDoubleOrNull() ?: 1.0
                                val step = if (current <= 1.0 && current > 0.5) 0.5 else 1.0
                                qtyInput = fmtQty((current - step).coerceAtLeast(0.5))
                            },
                            enabled = parsedQty > 0.5,
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.Remove, contentDescription = "Decrease quantity", modifier = Modifier.size(20.dp))
                            }
                        }

                        Text(
                            text = qtyInput.ifBlank { "0" },
                            style = MaterialTheme.typography.titleMedium.tabularNumbers().copy(fontWeight = FontWeight.Bold),
                            color = alynColors.onHero,
                            modifier = Modifier.widthIn(min = 32.dp),
                            textAlign = TextAlign.Center
                        )

                        Surface(
                            onClick = {
                                val current = qtyInput.toDoubleOrNull() ?: 0.0
                                qtyInput = fmtQty(current + 1.0)
                            },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.Add, contentDescription = "Increase quantity", modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Quick decimal / bulk quantity typing & presets
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                QUICK_QTY_PRESETS.forEach { preset ->
                    FilterChip(
                        selected = abs(parsedQty - preset) < 0.001,
                        onClick = { qtyInput = fmtQty(preset) },
                        label = { Text(fmtQty(preset), style = MaterialTheme.typography.labelMedium) }
                    )
                }
            }

            OutlinedTextField(
                value = qtyInput,
                onValueChange = { qtyInput = sanitizeDecimalInput(it) },
                label = { Text("Or type exact quantity (e.g. 2.5)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                textStyle = MaterialTheme.typography.titleMedium.tabularNumbers(),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
            )

            if (remainingStock != null && requiredBaseUnits > remainingStock + 1e-6) {
                Spacer(Modifier.height(8.dp))
                val warnBg = if (enforceStock) AlynTheme.colors.unpaidContainer else AlynTheme.colors.warningContainer
                val warnFg = if (enforceStock) AlynTheme.colors.unpaid else AlynTheme.colors.warningText
                Surface(
                    color = warnBg,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = warnFg, modifier = Modifier.size(18.dp))
                        Text(
                            text = if (enforceStock) {
                                "Insufficient stock: needs ${fmtQty(requiredBaseUnits)}, only ${fmtQty(remainingStock.coerceAtLeast(0.0))} available."
                            } else {
                                "Low/out stock warning: needs ${fmtQty(requiredBaseUnits)}, ${fmtQty(remainingStock.coerceAtLeast(0.0))} left (allowed)."
                            },
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            color = warnFg
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            val activeUnitPrice = if (isCustomPriceEnabled) {
                customPriceInput.toDoubleOrNull() ?: defaultPrice
            } else {
                selectedVar?.price ?: 0.0
            }
            val totalComputed = activeUnitPrice * parsedQty
            val canAdd = selectedVar != null && parsedQty > 0.0 && (!enforceStock || !exceedsStock)

            Button(
                onClick = {
                    selectedVar?.let { v ->
                        val parsedCustom = if (isCustomPriceEnabled && allowCustomPrices) {
                            customPriceInput.toDoubleOrNull()
                        } else null
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onAddToCart(v, parsedQty, parsedCustom)
                    }
                },
                enabled = canAdd,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
            ) {
                Icon(Icons.Default.AddShoppingCart, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (parsedQty > 0.0) {
                        "Add to Order · ${formatPeso(currencyFormatter, totalComputed)}"
                    } else {
                        "Enter quantity"
                    },
                    style = MaterialTheme.typography.titleMedium.tabularNumbers()
                )
            }

            Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
internal fun POSCheckoutConfirmationDialog(
    confirmationStatus: String,
    finalTotal: Double,
    customerNameInput: String,
    cashTenderedInput: String,
    showCustomerDropdown: Boolean,
    customerSuggestions: List<String>,
    isProcessing: Boolean,
    currencyFormatter: NumberFormat,
    onCustomerNameChange: (String) -> Unit,
    onSelectSuggestion: (String) -> Unit,
    onCashTenderedChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (parsedCash: Double?) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val isPaid = confirmationStatus == "PAID"
    val statusColor = if (isPaid) AlynTheme.colors.paid else AlynTheme.colors.unpaid
    val statusContainer = if (isPaid) AlynTheme.colors.paidContainer else AlynTheme.colors.unpaidContainer
    val onStatusColor = if (isPaid) AlynTheme.colors.onPaid else AlynTheme.colors.onUnpaid
    val parsedCash = cashTenderedInput.toDoubleOrNull()
    val changeAmount = if (isPaid && parsedCash != null) parsedCash - finalTotal else null
    val isCashShort = isPaid && parsedCash != null && parsedCash < finalTotal - 0.005

    var customerError by remember(confirmationStatus) { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = { if (!isProcessing) onDismiss() }) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 460.dp)
                .imePadding(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    modifier = Modifier.size(60.dp),
                    shape = CircleShape,
                    color = statusContainer
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isPaid) Icons.Default.Payments else Icons.Default.AccountBalanceWallet,
                            contentDescription = null,
                            tint = statusColor,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = if (isPaid) "Log Paid Sale" else "Log Unpaid Tab",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (isPaid) "Optionally enter cash received to compute change."
                    else "Tracked under this customer's Utang ledger until settled.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(14.dp))

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Total Due",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = formatPeso(currencyFormatter, finalTotal),
                            style = MaterialTheme.typography.titleLarge.tabularNumbers(),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                if (isPaid) {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = "Cash Received (optional)",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = cashTenderedInput,
                        onValueChange = { onCashTenderedChange(sanitizeDecimalInput(it)) },
                        placeholder = { Text("Enter amount tendered") },
                        prefix = {
                            Text(
                                "₱ ",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        },
                        trailingIcon = {
                            if (cashTenderedInput.isNotEmpty()) {
                                IconButton(
                                    onClick = { onCashTenderedChange("") },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Clear cash")
                                }
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        shape = MaterialTheme.shapes.small,
                        textStyle = MaterialTheme.typography.titleMedium.tabularNumbers(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val exactText = fmtQty(finalTotal)
                        FilterChip(
                            selected = cashTenderedInput == exactText,
                            onClick = { onCashTenderedChange(exactText) },
                            label = { Text("Exact", style = MaterialTheme.typography.labelMedium) }
                        )
                        QUICK_CASH_BILLS.forEach { bill ->
                            val billText = fmtQty(bill)
                            FilterChip(
                                selected = cashTenderedInput == billText,
                                onClick = { onCashTenderedChange(billText) },
                                label = { Text("₱$billText", style = MaterialTheme.typography.labelMedium) }
                            )
                        }
                    }

                    if (changeAmount != null) {
                        Spacer(Modifier.height(8.dp))
                        val chBg = if (isCashShort) AlynTheme.colors.unpaidContainer else AlynTheme.colors.paidContainer
                        val chFg = if (isCashShort) AlynTheme.colors.unpaid else AlynTheme.colors.paid
                        Surface(
                            color = chBg,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (isCashShort) "Short by" else "Change",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = chFg
                                )
                                Text(
                                    text = formatPeso(currencyFormatter, abs(changeAmount)),
                                    style = MaterialTheme.typography.titleMedium.tabularNumbers().copy(fontWeight = FontWeight.Black),
                                    color = chFg
                                )
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = "Customer Name (Required)",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    Column(Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = customerNameInput,
                            onValueChange = {
                                customerError = null
                                onCustomerNameChange(it)
                            },
                            placeholder = { Text("e.g. Mang Juan") },
                            isError = customerError != null,
                            supportingText = customerError?.let { msg -> { Text(msg) } },
                            singleLine = true,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("unpaid_customer_name_input")
                        )
                        val filtered = remember(customerNameInput, customerSuggestions) {
                            if (customerNameInput.isNotBlank()) {
                                customerSuggestions.filter { it.contains(customerNameInput, ignoreCase = true) }
                            } else customerSuggestions
                        }
                        if (showCustomerDropdown && filtered.isNotEmpty()) {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp),
                                shape = MaterialTheme.shapes.small,
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                            ) {
                                Column {
                                    filtered.take(5).forEach { suggestion ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 48.dp)
                                                .clickable {
                                                    customerError = null
                                                    onSelectSuggestion(suggestion)
                                                }
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                Icons.Default.Person,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(Modifier.width(10.dp))
                                            Text(
                                                text = suggestion,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !isProcessing,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) { Text("Cancel") }

                    Button(
                        onClick = {
                            if (isProcessing) return@Button
                            if (!isPaid && customerNameInput.isBlank()) {
                                customerError = "Please enter the customer's name for Utang tracking."
                                return@Button
                            }
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onConfirm(if (isPaid) parsedCash else null)
                        },
                        enabled = !isProcessing && !isCashShort,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = statusColor,
                            contentColor = onStatusColor
                        ),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .weight(1.5f)
                            .height(48.dp)
                            .testTag("confirm_transaction_button")
                    ) {
                        Text(
                            text = when {
                                isProcessing -> "Saving…"
                                isPaid -> "Confirm Paid"
                                else -> "Save Unpaid"
                            },
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun POSCheckoutConfirmedDialog(
    confirmedStatus: String,
    confirmedCustomer: String,
    confirmedTotal: Double,
    confirmedCashReceived: Double?,
    confirmedChange: Double?,
    confirmedCartItems: List<CartItem>,
    currencyFormatter: NumberFormat,
    onPrintReceipt: () -> Unit,
    onDismiss: () -> Unit
) {
    val isPaid = confirmedStatus == "PAID"
    val statusColor = if (isPaid) AlynTheme.colors.paid else AlynTheme.colors.unpaid
    val statusContainer = if (isPaid) AlynTheme.colors.paidContainer else AlynTheme.colors.unpaidContainer
    val statusLabel = if (isPaid) "Paid" else "Unpaid (Utang)"

    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 460.dp),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 10.dp)
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    modifier = Modifier.size(64.dp),
                    shape = CircleShape,
                    color = statusContainer
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = statusColor,
                            modifier = Modifier.size(38.dp)
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                Text(
                    text = "Transaction Confirmed",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(6.dp))
                StatusPill(
                    text = statusLabel,
                    color = statusColor,
                    containerColor = statusContainer,
                    icon = if (isPaid) Icons.Default.CheckCircle else Icons.Default.AccountBalanceWallet,
                    fontSize = 12.sp
                )

                if (confirmedCustomer.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Customer: $confirmedCustomer",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(Modifier.height(14.dp))

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Order Summary",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(8.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Spacer(Modifier.height(8.dp))

                        confirmedCartItems.forEach { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${item.product.name} (${item.variation.name}) × ${fmtQty(item.quantity)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = formatPeso(currencyFormatter, item.lineTotal),
                                    style = MaterialTheme.typography.bodySmall.tabularNumbers().copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        Spacer(Modifier.height(8.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Spacer(Modifier.height(8.dp))

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Total", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = formatPeso(currencyFormatter, confirmedTotal),
                                style = MaterialTheme.typography.titleMedium.tabularNumbers().copy(fontWeight = FontWeight.Black),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        val cash = confirmedCashReceived
                        val change = confirmedChange
                        if (cash != null && change != null) {
                            Spacer(Modifier.height(6.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Cash Received", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    formatPeso(currencyFormatter, cash),
                                    style = MaterialTheme.typography.bodySmall.tabularNumbers().copy(fontWeight = FontWeight.SemiBold)
                                )
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Change", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold), color = AlynTheme.colors.paid)
                                Text(
                                    formatPeso(currencyFormatter, change),
                                    style = MaterialTheme.typography.bodySmall.tabularNumbers().copy(fontWeight = FontWeight.Black),
                                    color = AlynTheme.colors.paid
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = onPrintReceipt,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Receipt")
                    }

                    Button(
                        onClick = onDismiss,
                        modifier = Modifier
                            .weight(1.4f)
                            .height(48.dp),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text("Done")
                    }
                }
            }
        }
    }
}
