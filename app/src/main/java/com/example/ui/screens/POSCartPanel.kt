package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.ui.theme.*
import com.example.viewmodel.CartItem
import java.text.NumberFormat
import java.util.Locale

/** Shared cart panel used inside both the phone ModalBottomSheet and the tablet right-hand split pane. */
@Composable
internal fun POSCartPanelContent(
    cartItems: List<CartItem>,
    stockInfoByProduct: Map<Int, ProductStockInfo>,
    allowCustomPrices: Boolean,
    enforceStock: Boolean,
    isProcessing: Boolean,
    currencyFormatter: NumberFormat,
    showCloseButton: Boolean,
    onClose: () -> Unit,
    onRequestClearCart: () -> Unit,
    onIncreaseQty: (CartItem) -> Unit,
    onDecreaseQty: (CartItem) -> Unit,
    onSetQty: (CartItem, Double) -> Unit,
    onRemoveItem: (CartItem) -> Unit,
    onEditPrice: (CartItem, Double?) -> Unit,
    onCheckoutPaid: () -> Unit,
    onCheckoutUnpaid: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cartCount = remember(cartItems) { cartItems.sumOf { it.quantity } }
    val subtotal = remember(cartItems) { cartItems.sumOf { it.lineTotal } }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Current Order",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (cartItems.isEmpty()) "Tap products to build an order"
                    else "${fmtQty(cartCount)} item${if (cartCount == 1.0) "" else "s"} · ${cartItems.size} line${if (cartItems.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (cartItems.isNotEmpty()) {
                    TextButton(
                        onClick = onRequestClearCart,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(
                            Icons.Default.DeleteSweep,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Clear", color = MaterialTheme.colorScheme.error)
                    }
                }
                if (showCloseButton) {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close cart")
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(10.dp))

        val listModifier = if (showCloseButton) {
            Modifier.fillMaxWidth().heightIn(max = 330.dp)
        } else {
            Modifier.fillMaxWidth().weight(1f)
        }

        if (cartItems.isEmpty()) {
            Box(
                modifier = listModifier.heightIn(min = 140.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Default.ShoppingCart,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier.size(40.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Cart is empty",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = listModifier,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(
                    items = cartItems,
                    key = { index, item ->
                        "${item.product.id}_${item.variation.id}_${item.customPrice ?: "std"}_$index"
                    },
                    contentType = { _, _ -> "cart_item" }
                ) { _, item ->
                    val productStock = stockInfoByProduct[item.product.id]
                    val maxAllowedQty = productStock?.remainingStock?.let { rem ->
                        (rem + (item.quantity * item.variation.multiplier)) / item.variation.multiplier
                    }
                    val canIncrease = !enforceStock || maxAllowedQty == null || (item.quantity + 1.0) <= maxAllowedQty + 1e-6

                    CartItemRow(
                        item = item,
                        allowCustomPrices = allowCustomPrices,
                        canIncrease = canIncrease,
                        onQtyIncrease = { onIncreaseQty(item) },
                        onQtyDecrease = { onDecreaseQty(item) },
                        onSetQty = { newQty -> onSetQty(item, newQty) },
                        onRemove = { onRemoveItem(item) },
                        onEditPrice = { newPrice -> onEditPrice(item, newPrice) }
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // Clean Order Summary (Reference Screen 3 — hairline dividers, bold Total)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
        ) {
            Text(
                text = "Order Summary",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (cartItems.size == 1 && cartCount == 1.0) "Item total (1)" else "Items (${cartItems.size} · ${fmtQty(cartCount)} qty)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = formatPeso(currencyFormatter, subtotal),
                    style = MaterialTheme.typography.bodyMedium.tabularNumbers().copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Total",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                AccentPesoText(
                    amount = subtotal,
                    formatter = currencyFormatter,
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    numeralColor = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // Dual checkout actions: clean Charcoal pill CTA + calm Unpaid option
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onCheckoutUnpaid,
                enabled = cartItems.isNotEmpty() && !isProcessing,
                shape = CircleShape,
                border = BorderStroke(1.dp, AlynTheme.colors.unpaid.copy(alpha = 0.6f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = AlynTheme.colors.unpaid
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(54.dp)
                    .testTag("checkout_unpaid_button")
            ) {
                Text("Unpaid", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
            }

            Button(
                onClick = onCheckoutPaid,
                enabled = cartItems.isNotEmpty() && !isProcessing,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                shape = CircleShape,
                modifier = Modifier
                    .weight(1.7f)
                    .height(54.dp)
                    .testTag("checkout_paid_button")
            ) {
                Text("Complete Sale", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
            }
        }
    }
}

@Composable
fun CartItemRow(
    item: CartItem,
    onQtyIncrease: () -> Unit,
    onQtyDecrease: () -> Unit,
    onRemove: () -> Unit,
    allowCustomPrices: Boolean = true,
    onSetQty: ((Double) -> Unit)? = null,
    onEditPrice: ((Double?) -> Unit)? = null,
    canIncrease: Boolean = true
) {
    val currencyFormatter = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    var showEditPriceDialog by remember { mutableStateOf(false) }
    var showEditQtyDialog by remember { mutableStateOf(false) }
    var manualPriceText by remember(item.unitPrice) { mutableStateOf(fmtQty(item.unitPrice)) }
    var manualQtyText by remember(item.quantity) { mutableStateOf(fmtQty(item.quantity)) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AlynProductThumbnail(
                    name = item.product.name,
                    category = item.product.category,
                    imageUri = item.product.imageUri,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.size(56.dp),
                    iconSize = 24.dp
                )

                Spacer(Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.product.name,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${item.variation.name} · ${fmtQty(item.quantity)} qty",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(Modifier.width(8.dp))

                AccentPesoText(
                    amount = item.lineTotal,
                    formatter = currencyFormatter,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    numeralColor = MaterialTheme.colorScheme.onSurface
                )
            }

            // Bottom control row with strict ≥48dp ergonomic touch targets for counter speed
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val priceLabel = "${formatPeso(currencyFormatter, item.unitPrice)} / unit"
                if (allowCustomPrices) {
                    Surface(
                        onClick = {
                            manualPriceText = fmtQty(item.unitPrice)
                            showEditPriceDialog = true
                        },
                        shape = MaterialTheme.shapes.small,
                        color = if (item.customPrice != null) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = priceLabel,
                                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                color = if (item.customPrice != null) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.primary
                                }
                            )
                            if (item.customPrice != null) {
                                Text(
                                    text = "CUSTOM",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.Black),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = "Edit price",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                } else {
                    Text(
                        text = priceLabel,
                        style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                val isLastUnit = item.quantity <= 1.0
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                ) {
                    IconButton(
                        onClick = { if (isLastUnit) onRemove() else onQtyDecrease() },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = if (isLastUnit) Icons.Default.DeleteOutline else Icons.Default.Remove,
                            contentDescription = if (isLastUnit) "Remove from cart" else "Decrease quantity",
                            tint = if (isLastUnit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .widthIn(min = 48.dp)
                            .clip(MaterialTheme.shapes.extraSmall)
                            .clickable(enabled = onSetQty != null, onClickLabel = "Edit quantity") {
                                manualQtyText = fmtQty(item.quantity)
                                showEditQtyDialog = true
                            }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = fmtQty(item.quantity),
                            style = MaterialTheme.typography.titleSmall.tabularNumbers().copy(fontWeight = FontWeight.Black),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    IconButton(
                        onClick = onQtyIncrease,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Increase quantity",
                            tint = if (canIncrease) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }

    if (showEditQtyDialog && onSetQty != null) {
        Dialog(onDismissRequest = { showEditQtyDialog = false }) {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 400.dp)
                    .imePadding()
            ) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp)
                ) {
                    Text("Edit Quantity", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                    Text(
                        text = "${item.product.name} — ${item.variation.name}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = manualQtyText,
                        onValueChange = { manualQtyText = sanitizeDecimalInput(it) },
                        label = { Text("Quantity (supports decimals)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        QUICK_QTY_PRESETS.forEach { preset ->
                            FilterChip(
                                selected = manualQtyText == fmtQty(preset),
                                onClick = { manualQtyText = fmtQty(preset) },
                                label = { Text(fmtQty(preset)) }
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { showEditQtyDialog = false },
                            modifier = Modifier.weight(1f).height(48.dp),
                            shape = MaterialTheme.shapes.small
                        ) { Text("Cancel") }
                        Button(
                            onClick = {
                                manualQtyText.toDoubleOrNull()?.takeIf { it > 0.0 }?.let(onSetQty)
                                showEditQtyDialog = false
                            },
                            modifier = Modifier.weight(1f).height(48.dp),
                            shape = MaterialTheme.shapes.small
                        ) { Text("Apply") }
                    }
                }
            }
        }
    }

    if (showEditPriceDialog && allowCustomPrices) {
        Dialog(onDismissRequest = { showEditPriceDialog = false }) {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 400.dp)
                    .imePadding()
            ) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp)
                ) {
                    Text(
                        text = "Edit Price: ${item.product.name}",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    )
                    Text(
                        text = "Standard catalog price: ${formatPeso(currencyFormatter, item.variation.price)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(14.dp))
                    OutlinedTextField(
                        value = manualPriceText,
                        onValueChange = { manualPriceText = sanitizeDecimalInput(it) },
                        label = { Text("Custom Unit Price (₱)") },
                        prefix = {
                            Text("₱ ", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (item.customPrice != null) {
                            TextButton(
                                onClick = {
                                    onEditPrice?.invoke(null)
                                    showEditPriceDialog = false
                                },
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) { Text("Reset", color = MaterialTheme.colorScheme.error) }
                        }
                        OutlinedButton(
                            onClick = { showEditPriceDialog = false },
                            modifier = Modifier.weight(1f).height(48.dp),
                            shape = MaterialTheme.shapes.small
                        ) { Text("Cancel") }
                        Button(
                            onClick = {
                                manualPriceText.toDoubleOrNull()?.takeIf { it >= 0.0 }?.let { onEditPrice?.invoke(it) }
                                showEditPriceDialog = false
                            },
                            modifier = Modifier.weight(1f).height(48.dp),
                            shape = MaterialTheme.shapes.small
                        ) { Text("Apply") }
                    }
                }
            }
        }
    }
}
