package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.data.BulkStockMode
import com.example.data.Category
import com.example.data.Product
import com.example.data.ProductImageHelper
import com.example.data.ProductVariation
import com.example.ui.theme.*
import com.example.viewmodel.POSViewModel
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class InventoryStockFilter { ALL, LOW, OUT, UNTRACKED }

private val BULK_ADD_PRESETS = listOf(10.0, 25.0, 50.0, 100.0)
private val BULK_SET_PRESETS = listOf(0.0, 10.0, 25.0, 50.0, 100.0)

private val IntSetSaver = Saver<Set<Int>, ArrayList<Int>>(
    save = { ArrayList(it) },
    restore = { it.toSet() }
)

private fun sanitizePositiveDecimal(raw: String): String = buildString {
    var seenDot = false
    for (ch in raw) {
        when {
            ch.isDigit() -> append(ch)
            ch == '.' && !seenDot -> {
                seenDot = true
                append(ch)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryScreen(
    viewModel: POSViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val products by viewModel.products.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val variations by viewModel.variations.collectAsStateWithLifecycle()
    val storeSettings by viewModel.storeSettings.collectAsStateWithLifecycle()
    val isSaving by viewModel.isSavingProduct.collectAsStateWithLifecycle()
    val isBulkUpdating by viewModel.isBulkUpdatingStock.collectAsStateWithLifecycle()
    val isLoading by viewModel.isCatalogLoading.collectAsStateWithLifecycle()
    val lastDataError by viewModel.lastDataError.collectAsStateWithLifecycle()

    var showForm by rememberSaveable { mutableStateOf(false) }
    var productToDeleteId by rememberSaveable { mutableStateOf<Int?>(null) }
    val productToDelete = remember(products, productToDeleteId) {
        productToDeleteId?.let { id -> products.firstOrNull { it.id == id } }
    }

    var inventoryCategoryFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var stockFilterName by rememberSaveable { mutableStateOf(InventoryStockFilter.ALL.name) }
    val stockFilter = remember(stockFilterName) {
        InventoryStockFilter.entries.firstOrNull { it.name == stockFilterName } ?: InventoryStockFilter.ALL
    }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    // Configuration-safe bulk selection state
    var isSelectionMode by rememberSaveable { mutableStateOf(false) }
    var selectedIds by rememberSaveable(stateSaver = IntSetSaver) { mutableStateOf(emptySet()) }
    var showBulkRestockDialog by rememberSaveable { mutableStateOf(false) }
    var showBulkUntrackDialog by rememberSaveable { mutableStateOf(false) }

    // System Back exits Bulk Selection before navigating away from Inventory.
    BackHandler(enabled = isSelectionMode) {
        isSelectionMode = false
        selectedIds = emptySet()
    }

    val validProductIds = remember(products) { products.map { it.id }.toSet() }
    val activeSelectedIds = remember(selectedIds, validProductIds) {
        selectedIds.intersect(validProductIds)
    }
    val selectedProducts = remember(products, activeSelectedIds) {
        products.filter { it.id in activeSelectedIds }
    }

    // Configuration-safe product form state
    var editingProductId by rememberSaveable { mutableIntStateOf(0) }
    var editingOriginalSupplyCount by rememberSaveable { mutableStateOf<Double?>(null) }
    var nameInput by rememberSaveable { mutableStateOf("") }
    var categoryInput by rememberSaveable { mutableStateOf("") }
    var supplyCountInput by rememberSaveable { mutableStateOf("") }
    var imageUriInput by rememberSaveable { mutableStateOf<String?>(null) }
    var isUploadingPhoto by remember { mutableStateOf(false) }
    var pendingCameraUri by rememberSaveable { mutableStateOf<String?>(null) }
    var formError by rememberSaveable { mutableStateOf<String?>(null) }
    val variationOptions = remember { mutableStateListOf<PackageDraft>() }
    val coroutineScope = rememberCoroutineScope()

    fun processAndUploadPhoto(sourceUri: Uri) {
        isUploadingPhoto = true
        coroutineScope.launch {
            val prepared = ProductImageHelper.compressAndCacheLocal(context, sourceUri)
            if (prepared == null) {
                isUploadingPhoto = false
                viewModel.notifyUser("Could not read selected photo.")
                return@launch
            }
            val (jpegBytes, localPath) = prepared
            // Show local preview immediately while cloud upload runs
            imageUriInput = localPath
            viewModel.uploadProductImage(jpegBytes) { publicUrl, error ->
                isUploadingPhoto = false
                if (!publicUrl.isNullOrBlank()) {
                    imageUriInput = publicUrl
                    viewModel.notifyUser("Photo uploaded — visible to all devices.")
                } else {
                    // Graceful fallback when offline or before Storage bucket SQL is run
                    viewModel.notifyUser(
                        if (error?.contains("Bucket", ignoreCase = true) == true || error?.contains("not found", ignoreCase = true) == true)
                            "Saved locally. Run the product-images SQL in Supabase to share photos across phones."
                        else
                            "Saved on this device only (offline or upload failed)."
                    )
                }
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) processAndUploadPhoto(uri)
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success: Boolean ->
        val uri = pendingCameraUri?.let(Uri::parse)
        pendingCameraUri = null
        if (success && uri != null) {
            processAndUploadPhoto(uri)
        }
    }

    fun launchCameraCapture() {
        try {
            val uri = ProductImageHelper.createCameraPhotoUri(context)
            pendingCameraUri = uri.toString()
            cameraLauncher.launch(uri)
        } catch (_: Exception) {
            viewModel.notifyUser("Camera is not available on this device.")
        }
    }

    val currencyFormatter = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    val variationsByProduct = remember(variations) { variations.groupBy { it.productId } }

    fun startNewProductForm() {
        editingProductId = 0
        editingOriginalSupplyCount = null
        nameInput = ""
        categoryInput = categories.firstOrNull()?.name ?: "Feeds"
        supplyCountInput = ""
        imageUriInput = null
        formError = null
        variationOptions.clear()
        variationOptions.add(PackageDraft(name = "per Kilo", price = "45", size = "1"))
        showForm = true
    }

    fun startEditProductForm(product: Product) {
        editingProductId = product.id
        editingOriginalSupplyCount = product.supplyCount
        nameInput = product.name
        categoryInput = product.category
        supplyCountInput = product.supplyCount?.let { formatDraftNumber(it) } ?: ""
        imageUriInput = product.imageUri
        formError = null

        variationOptions.clear()
        val prodVars = variationsByProduct[product.id].orEmpty()
        prodVars.forEach {
            variationOptions.add(
                PackageDraft(
                    name = it.name,
                    price = formatDraftNumber(it.price),
                    size = formatDraftNumber(it.multiplier),
                    priceManual = true
                )
            )
        }
        if (variationOptions.isEmpty()) {
            variationOptions.add(PackageDraft("Standard Unit", "100", "1", priceManual = true))
        }
        showForm = true
    }

    InventoryScreenContent(
        products = products,
        categories = categories,
        variationsByProduct = variationsByProduct,
        defaultLowStockThreshold = storeSettings.lowStockThreshold,
        searchQuery = searchQuery,
        selectedCategory = inventoryCategoryFilter,
        stockFilter = stockFilter,
        isLoading = isLoading,
        errorMessage = lastDataError,
        isSelectionMode = isSelectionMode,
        selectedProductIds = activeSelectedIds,
        onSearchQueryChange = { searchQuery = it },
        onSelectCategory = { inventoryCategoryFilter = it },
        onSelectStockFilter = { stockFilterName = it.name },
        onClearFilters = {
            searchQuery = ""
            inventoryCategoryFilter = null
            stockFilterName = InventoryStockFilter.ALL.name
        },
        onAddProduct = ::startNewProductForm,
        onEditProduct = ::startEditProductForm,
        onToggleSelectionMode = { enabled ->
            isSelectionMode = enabled
            if (!enabled) selectedIds = emptySet()
        },
        onToggleProductSelection = { productId ->
            if (!isSelectionMode) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
            isSelectionMode = true
            selectedIds = if (productId in activeSelectedIds) {
                activeSelectedIds - productId
            } else {
                activeSelectedIds + productId
            }
        },
        onSelectAllFiltered = { visibleIds ->
            val visibleSet = visibleIds.toSet()
            val allSelected = visibleSet.isNotEmpty() && visibleSet.all { it in activeSelectedIds }
            selectedIds = if (allSelected) {
                activeSelectedIds - visibleSet
            } else {
                activeSelectedIds + visibleSet
            }
        },
        onOpenBulkRestock = { if (activeSelectedIds.isNotEmpty()) showBulkRestockDialog = true },
        onOpenBulkUntrack = { if (activeSelectedIds.isNotEmpty()) showBulkUntrackDialog = true },
        onRetryLoad = { viewModel.retryLoadData() },
        modifier = modifier
    )

    // Bulk Restock / Set Stock Dialog
    if (showBulkRestockDialog && selectedProducts.isNotEmpty()) {
        BulkStockDialog(
            selectedProducts = selectedProducts,
            isSaving = isBulkUpdating,
            onDismiss = { if (!isBulkUpdating) showBulkRestockDialog = false },
            onApply = { mode, amount ->
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                viewModel.bulkUpdateProductStock(
                    productIds = selectedProducts.map { it.id },
                    mode = mode,
                    amount = amount
                ) { updated ->
                    showBulkRestockDialog = false
                    isSelectionMode = false
                    selectedIds = emptySet()
                    val label = if (updated == 1) "1 product" else "$updated products"
                    val msg = if (mode == BulkStockMode.ADD) {
                        "Added ${formatDraftNumber(amount)} base units to $label."
                    } else {
                        "Set stock to ${formatDraftNumber(amount)} for $label."
                    }
                    viewModel.notifyUser(msg)
                }
            }
        )
    }

    // Bulk Make Untracked Confirmation Dialog
    if (showBulkUntrackDialog && selectedProducts.isNotEmpty()) {
        BulkUntrackDialog(
            selectedProducts = selectedProducts,
            isSaving = isBulkUpdating,
            onDismiss = { if (!isBulkUpdating) showBulkUntrackDialog = false },
            onConfirm = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                viewModel.bulkUpdateProductStock(
                    productIds = selectedProducts.map { it.id },
                    mode = BulkStockMode.UNTRACK,
                    amount = null
                ) { updated ->
                    showBulkUntrackDialog = false
                    isSelectionMode = false
                    selectedIds = emptySet()
                    val label = if (updated == 1) "1 product" else "$updated products"
                    viewModel.notifyUser("$label marked as untracked.")
                }
            }
        )
    }

    // Delete Product Confirmation
    if (productToDelete != null) {
        AlertDialog(
            onDismissRequest = { productToDeleteId = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.large,
            icon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(32.dp)) },
            title = { Text("Delete Product?", style = MaterialTheme.typography.titleLarge) },
            text = {
                Text("Permanently delete \"${productToDelete.name}\"? All pricing options for this product will also be removed.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteProduct(productToDelete)
                        productToDeleteId = null
                        showForm = false
                        viewModel.notifyUser("\"${productToDelete.name}\" deleted.")
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { productToDeleteId = null }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Cancel")
                }
            }
        )
    }

    // Product Add/Edit Modal Bottom Sheet
    val productSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    if (showForm) {
        ModalBottomSheet(
            onDismissRequest = { showForm = false },
            sheetState = productSheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            dragHandle = { BottomSheetDefaults.DragHandle() },
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (editingProductId == 0) "New Product" else "Edit Product",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (editingProductId == 0) "Create inventory item with photo & pricing tiers"
                            else "Modify catalog details, stock, and packaging options",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { showForm = false }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                ) {
                    val activeError = formError
                    if (activeError != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                                Text(
                                    text = activeError,
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }

                    FormSectionLabel("PRODUCT PICTURE")

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(88.dp)
                                .clip(MaterialTheme.shapes.medium)
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
                                .clickable(enabled = !isUploadingPhoto) {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (!imageUriInput.isNullOrBlank()) {
                                AsyncImage(
                                    model = imageUriInput,
                                    contentDescription = "Product Picture",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(
                                        Icons.Default.AddPhotoAlternate,
                                        contentDescription = "Add Photo",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(28.dp)
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        "No Photo",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (isUploadingPhoto) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(24.dp),
                                        strokeWidth = 2.5.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    isUploadingPhoto -> "Uploading photo…"
                                    imageUriInput != null -> "Photo ready"
                                    else -> "Add a real photo"
                                },
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "Helps cashiers recognize items fast",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = ::launchCameraCapture,
                                    enabled = !isUploadingPhoto,
                                    shape = MaterialTheme.shapes.extraLarge,
                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Camera")
                                }
                                OutlinedButton(
                                    onClick = {
                                        photoPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    },
                                    enabled = !isUploadingPhoto,
                                    shape = MaterialTheme.shapes.extraLarge,
                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Gallery")
                                }
                                if (imageUriInput != null) {
                                    OutlinedButton(
                                        onClick = { imageUriInput = null },
                                        enabled = !isUploadingPhoto,
                                        shape = MaterialTheme.shapes.extraLarge,
                                        contentPadding = PaddingValues(horizontal = 12.dp),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Remove")
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                    FormSectionLabel("PRODUCT INFORMATION")

                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it; formError = null },
                        label = { Text("Product name *") },
                        placeholder = { Text("e.g. Broiler Grower Feeds") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("form_product_name")
                    )

                    Spacer(Modifier.height(12.dp))

                    Text("Category *", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(6.dp))
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(
                            items = categories,
                            key = { "form_cat_${it.id}" },
                            contentType = { "form_cat_chip" }
                        ) { cat ->
                            val isSelected = categoryInput.equals(cat.name, ignoreCase = true)
                            FilterChip(
                                selected = isSelected,
                                onClick = { categoryInput = cat.name; formError = null },
                                label = { Text(cat.name, style = MaterialTheme.typography.labelMedium) }
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = if (categories.any { it.name.equals(categoryInput, ignoreCase = true) }) "" else categoryInput,
                        onValueChange = { categoryInput = it.trim(); formError = null },
                        placeholder = { Text("Or type a new category…") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(Modifier.height(12.dp))

                    OutlinedTextField(
                        value = supplyCountInput,
                        onValueChange = { supplyCountInput = sanitizePositiveDecimal(it) },
                        label = { Text("Supply count (Optional)") },
                        placeholder = { Text("Leave blank for untracked stock") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("form_product_supply_count")
                    )

                    Spacer(Modifier.height(18.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        FormSectionLabel("PRICING & PACKAGES")
                        TextButton(
                            onClick = { variationOptions.add(PackageDraft(priceManual = false)) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Default.AddCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add Package")
                        }
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                    ) {
                        Text(
                            text = "The first package anchors your base unit price. Additional packages (e.g. 50kg sacks) calculate suggested prices automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }

                    if (variationOptions.isEmpty()) {
                        Text(
                            text = "Add at least one package option (e.g., per Kilo at ₱45, 50kg Bag at ₱2,100).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    } else {
                        val basePrice = variationOptions.getOrNull(0)?.price?.toDoubleOrNull()

                        fun recomputeDependents(newBasePrice: Double?) {
                            if (newBasePrice == null) return
                            for (i in 1 until variationOptions.size) {
                                val row = variationOptions[i]
                                if (row.priceManual) continue
                                val size = row.size.toDoubleOrNull() ?: continue
                                variationOptions[i] = row.copy(price = formatDraftNumber(size * newBasePrice))
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            variationOptions.forEachIndexed { index, draft ->
                                val isBase = index == 0
                                Card(
                                    colors = CardDefaults.cardColors(
                                        containerColor = if (isBase) MaterialTheme.colorScheme.surface
                                        else MaterialTheme.colorScheme.surfaceContainerLow
                                    ),
                                    border = BorderStroke(
                                        1.dp,
                                        if (isBase) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                                        else MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            StatusPill(
                                                text = if (isBase) "BASE UNIT (1x)" else "TIER #${index + 1}",
                                                color = if (isBase) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                containerColor = if (isBase) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                                                showDot = false
                                            )
                                            if (!isBase) {
                                                IconButton(
                                                    onClick = { variationOptions.removeAt(index) },
                                                    modifier = Modifier.size(48.dp)
                                                ) {
                                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Remove option", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                                                }
                                            }
                                        }

                                        Spacer(Modifier.height(8.dp))

                                        OutlinedTextField(
                                            value = draft.name,
                                            onValueChange = { variationOptions[index] = draft.copy(name = it); formError = null },
                                            label = { Text(if (isBase) "Base Package Name (e.g. per Kilo)" else "Package Name (e.g. 50kg Bag)") },
                                            singleLine = true,
                                            shape = MaterialTheme.shapes.extraSmall,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("variation_name_$index")
                                        )

                                        Spacer(Modifier.height(8.dp))

                                        if (isBase) {
                                            OutlinedTextField(
                                                value = draft.price,
                                                onValueChange = { newVal ->
                                                    val clean = sanitizePositiveDecimal(newVal)
                                                    variationOptions[index] = draft.copy(price = clean)
                                                    formError = null
                                                    recomputeDependents(clean.toDoubleOrNull())
                                                },
                                                label = { Text("Base Unit Price (₱)") },
                                                supportingText = if (variationOptions.size > 1) {
                                                    { Text("Additional tiers suggest prices from this") }
                                                } else null,
                                                prefix = { Text("₱ ", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) },
                                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                                singleLine = true,
                                                shape = MaterialTheme.shapes.extraSmall,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("variation_price_$index")
                                            )
                                        } else {
                                            val size = draft.size.toDoubleOrNull()
                                            val actualPrice = draft.price.toDoubleOrNull()
                                            val linearPrice = if (basePrice != null && size != null) size * basePrice else null
                                            val diffPct = if (linearPrice != null && linearPrice > 0 && actualPrice != null) {
                                                (actualPrice - linearPrice) / linearPrice * 100
                                            } else null
                                            val resetPrice = if (draft.priceManual) linearPrice else null

                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                OutlinedTextField(
                                                    value = draft.size,
                                                    onValueChange = { newVal ->
                                                        val clean = sanitizePositiveDecimal(newVal)
                                                        val updated = draft.copy(size = clean)
                                                        variationOptions[index] = updated
                                                        if (!draft.priceManual) {
                                                            val newSize = clean.toDoubleOrNull()
                                                            if (basePrice != null && newSize != null) {
                                                                variationOptions[index] = updated.copy(price = formatDraftNumber(newSize * basePrice))
                                                            }
                                                        }
                                                    },
                                                    label = { Text("Multiplier") },
                                                    supportingText = { Text("= ${draft.size.ifBlank { "?" }} base") },
                                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                                    singleLine = true,
                                                    shape = MaterialTheme.shapes.extraSmall,
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .testTag("variation_multiplier_$index")
                                                )
                                                OutlinedTextField(
                                                    value = draft.price,
                                                    onValueChange = { newVal ->
                                                        variationOptions[index] = draft.copy(
                                                            price = sanitizePositiveDecimal(newVal),
                                                            priceManual = true
                                                        )
                                                        formError = null
                                                    },
                                                    label = { Text("Price (₱)") },
                                                    prefix = { Text("₱ ", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) },
                                                    trailingIcon = resetPrice?.let { targetPrice ->
                                                        {
                                                            IconButton(
                                                                onClick = {
                                                                    variationOptions[index] = draft.copy(
                                                                        price = formatDraftNumber(targetPrice),
                                                                        priceManual = false
                                                                    )
                                                                },
                                                                modifier = Modifier.size(48.dp)
                                                            ) {
                                                                Icon(Icons.Default.Restore, contentDescription = "Reset to suggested price", modifier = Modifier.size(18.dp))
                                                            }
                                                        }
                                                    },
                                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                                    singleLine = true,
                                                    shape = MaterialTheme.shapes.extraSmall,
                                                    modifier = Modifier
                                                        .weight(1.4f)
                                                        .testTag("variation_price_$index")
                                                )
                                            }

                                            if (diffPct != null && linearPrice != null && abs(diffPct) >= 1.0) {
                                                Spacer(Modifier.height(6.dp))
                                                val isDiscount = diffPct < 0
                                                val badgeColor = if (isDiscount) AlynTheme.colors.paid else AlynTheme.colors.warningText
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Icon(
                                                        imageVector = if (isDiscount) Icons.AutoMirrored.Filled.TrendingDown else Icons.AutoMirrored.Filled.TrendingUp,
                                                        contentDescription = null,
                                                        tint = badgeColor,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                    Spacer(Modifier.width(4.dp))
                                                    Text(
                                                        text = "${abs(diffPct).roundToInt()}% ${if (isDiscount) "bulk discount" else "markup"} vs base (${formatPeso(currencyFormatter, linearPrice)} linear)",
                                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                        color = badgeColor
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (editingProductId != 0) {
                        Spacer(Modifier.height(20.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Spacer(Modifier.height(10.dp))
                        TextButton(
                            onClick = { productToDeleteId = editingProductId },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Delete this product from catalog")
                        }
                    }

                    Spacer(Modifier.height(28.dp))
                }

                // Sticky Bottom Action Bar
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 4.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { showForm = false },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = MaterialTheme.shapes.small
                        ) { Text("Cancel") }

                        Button(
                            onClick = {
                                if (isSaving) return@Button
                                val finalName = nameInput.trim()
                                val finalCategory = categoryInput.trim()

                                if (finalName.isBlank() || finalCategory.isBlank()) {
                                    formError = "Product name and category are required."
                                    return@Button
                                }

                                val validVariations = variationOptions.mapIndexedNotNull { idx, draft ->
                                    val vName = draft.name.trim()
                                    val vPrice = draft.price.toDoubleOrNull()
                                    val vMultiplier = if (idx == 0) 1.0 else (draft.size.toDoubleOrNull() ?: 1.0).coerceAtLeast(0.01)
                                    if (vName.isNotEmpty() && vPrice != null && vPrice >= 0.0) {
                                        ProductVariation(
                                            id = 0,
                                            productId = editingProductId,
                                            name = vName,
                                            price = vPrice,
                                            multiplier = vMultiplier
                                        )
                                    } else null
                                }

                                if (validVariations.isEmpty()) {
                                    formError = "Add at least 1 valid package option with a numeric price."
                                    return@Button
                                }

                                formError = null
                                val finalSupplyCount = supplyCountInput.trim().toDoubleOrNull()
                                viewModel.saveProduct(
                                    id = editingProductId,
                                    name = finalName,
                                    category = finalCategory,
                                    supplyCount = finalSupplyCount,
                                    originalSupplyCount = editingOriginalSupplyCount,
                                    imageUri = imageUriInput,
                                    variationsList = validVariations
                                ) {
                                    showForm = false
                                    viewModel.notifyUser("Product saved successfully.")
                                }
                            },
                            enabled = !isSaving && !isUploadingPhoto,
                            shape = MaterialTheme.shapes.extraLarge,
                            modifier = Modifier
                                .weight(1.5f)
                                .height(48.dp)
                                .testTag("save_product_button")
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (isUploadingPhoto) "Uploading…"
                                else if (isSaving) "Saving…"
                                else if (editingProductId == 0) "Save Product"
                                else "Update Product"
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun InventoryScreenContent(
    products: List<Product>,
    categories: List<Category>,
    variationsByProduct: Map<Int, List<ProductVariation>>,
    defaultLowStockThreshold: Double,
    searchQuery: String,
    selectedCategory: String?,
    stockFilter: InventoryStockFilter,
    isLoading: Boolean,
    errorMessage: String?,
    onSearchQueryChange: (String) -> Unit,
    onSelectCategory: (String?) -> Unit,
    onSelectStockFilter: (InventoryStockFilter) -> Unit,
    onClearFilters: () -> Unit,
    onAddProduct: () -> Unit,
    onEditProduct: (Product) -> Unit,
    onRetryLoad: () -> Unit,
    modifier: Modifier = Modifier,
    isSelectionMode: Boolean = false,
    selectedProductIds: Set<Int> = emptySet(),
    onToggleSelectionMode: (Boolean) -> Unit = {},
    onToggleProductSelection: (Int) -> Unit = {},
    onSelectAllFiltered: (List<Int>) -> Unit = {},
    onOpenBulkRestock: () -> Unit = {},
    onOpenBulkUntrack: () -> Unit = {}
) {
    val currencyFormatter = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    val windowInfo = AlynTheme.windowInfo
    val shellBottomPadding = LocalShellBottomPadding.current
    val alynColors = AlynTheme.colors

    val lowCount = remember(products, defaultLowStockThreshold) {
        products.count { p ->
            val s = p.supplyCount
            val t = p.lowStockThreshold ?: defaultLowStockThreshold
            s != null && s > 0.0 && s <= t
        }
    }
    val outCount = remember(products) {
        products.count { p -> p.supplyCount != null && p.supplyCount <= 0.0 }
    }
    val untrackedCount = remember(products) {
        products.count { p -> p.supplyCount == null }
    }

    val filteredProducts = remember(products, selectedCategory, stockFilter, searchQuery, defaultLowStockThreshold) {
        products.filter { p ->
            val matchesCategory = selectedCategory == null || p.category.equals(selectedCategory, ignoreCase = true)
            val matchesSearch = searchQuery.isBlank() ||
                p.name.contains(searchQuery, ignoreCase = true) ||
                p.category.contains(searchQuery, ignoreCase = true)
            val threshold = p.lowStockThreshold ?: defaultLowStockThreshold
            val matchesStock = when (stockFilter) {
                InventoryStockFilter.ALL -> true
                InventoryStockFilter.LOW -> p.supplyCount != null && p.supplyCount > 0.0 && p.supplyCount <= threshold
                InventoryStockFilter.OUT -> p.supplyCount != null && p.supplyCount <= 0.0
                InventoryStockFilter.UNTRACKED -> p.supplyCount == null
            }
            matchesCategory && matchesSearch && matchesStock
        }
    }

    val allFilteredSelected = remember(filteredProducts, selectedProductIds) {
        filteredProducts.isNotEmpty() && filteredProducts.all { it.id in selectedProductIds }
    }

    val hasActiveFilters = searchQuery.isNotBlank() || selectedCategory != null || stockFilter != InventoryStockFilter.ALL

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Header — transforms into Selection Toolbar during bulk selection
            if (isSelectionMode) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = windowInfo.horizontalPadding)
                        .padding(top = 10.dp, bottom = 6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { onToggleSelectionMode(false) },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Exit bulk select",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            Column {
                                Text(
                                    text = "${selectedProductIds.size} selected",
                                    style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = "Tap items to toggle",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                )
                            }
                        }

                        TextButton(
                            onClick = { onSelectAllFiltered(filteredProducts.map { it.id }) },
                            enabled = filteredProducts.isNotEmpty(),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("bulk_select_all_button")
                        ) {
                            Text(
                                text = if (allFilteredSelected) "Deselect all" else "Select all (${filteredProducts.size})",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = windowInfo.horizontalPadding)
                        .padding(top = 12.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Inventory",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = if (products.isEmpty()) "No products yet" else "${products.size} products in catalog",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (products.isNotEmpty()) {
                        FilledTonalButton(
                            onClick = { onToggleSelectionMode(true) },
                            shape = MaterialTheme.shapes.small,
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("bulk_select_toggle")
                        ) {
                            Icon(Icons.Default.Checklist, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Bulk", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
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

            // Search bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = { Text("Search products or categories…") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(20.dp)) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { onSearchQueryChange("") },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search")
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = windowInfo.horizontalPadding, vertical = 4.dp),
                shape = MaterialTheme.shapes.extraLarge,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                ),
                singleLine = true
            )

            // Filter Chips: Stock Status (proper ≥48dp FilterChips) + Categories
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = windowInfo.horizontalPadding)
            ) {
                item(key = "inv_all", contentType = "filter_chip") {
                    val selected = selectedCategory == null && stockFilter == InventoryStockFilter.ALL
                    FilterChip(
                        selected = selected,
                        onClick = onClearFilters,
                        label = { Text("All (${products.size})", style = MaterialTheme.typography.labelMedium) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                            containerColor = MaterialTheme.colorScheme.surface,
                            labelColor = MaterialTheme.colorScheme.onSurface
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            borderColor = MaterialTheme.colorScheme.outlineVariant,
                            selectedBorderColor = Color.Transparent
                        )
                    )
                }
                if (lowCount > 0) {
                    item(key = "inv_low", contentType = "filter_chip") {
                        val selected = stockFilter == InventoryStockFilter.LOW
                        FilterChip(
                            selected = selected,
                            onClick = {
                                onSelectStockFilter(
                                    if (selected) InventoryStockFilter.ALL else InventoryStockFilter.LOW
                                )
                            },
                            leadingIcon = {
                                Icon(Icons.Default.WarningAmber, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("$lowCount Low", style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = alynColors.warningText,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary,
                                containerColor = alynColors.warningContainer,
                                labelColor = alynColors.warningText,
                                iconColor = alynColors.warningText
                            ),
                            border = null
                        )
                    }
                }
                if (outCount > 0) {
                    item(key = "inv_out", contentType = "filter_chip") {
                        val selected = stockFilter == InventoryStockFilter.OUT
                        FilterChip(
                            selected = selected,
                            onClick = {
                                onSelectStockFilter(
                                    if (selected) InventoryStockFilter.ALL else InventoryStockFilter.OUT
                                )
                            },
                            leadingIcon = {
                                Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("$outCount Out", style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = alynColors.unpaid,
                                selectedLabelColor = alynColors.onUnpaid,
                                selectedLeadingIconColor = alynColors.onUnpaid,
                                containerColor = alynColors.unpaidContainer,
                                labelColor = alynColors.unpaid,
                                iconColor = alynColors.unpaid
                            ),
                            border = null
                        )
                    }
                }
                if (untrackedCount > 0) {
                    item(key = "inv_untracked", contentType = "filter_chip") {
                        val selected = stockFilter == InventoryStockFilter.UNTRACKED
                        FilterChip(
                            selected = selected,
                            onClick = {
                                onSelectStockFilter(
                                    if (selected) InventoryStockFilter.ALL else InventoryStockFilter.UNTRACKED
                                )
                            },
                            label = { Text("Untracked ($untrackedCount)", style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                containerColor = MaterialTheme.colorScheme.surface,
                                labelColor = MaterialTheme.colorScheme.onSurface
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = MaterialTheme.colorScheme.outlineVariant,
                                selectedBorderColor = Color.Transparent
                            )
                        )
                    }
                }
                items(
                    items = categories,
                    key = { "inv_cat_${it.id}" },
                    contentType = { "filter_chip" }
                ) { cat ->
                    val selected = selectedCategory == cat.name
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectCategory(if (selected) null else cat.name) },
                        label = { Text(cat.name, style = MaterialTheme.typography.labelMedium) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                            containerColor = MaterialTheme.colorScheme.surface,
                            labelColor = MaterialTheme.colorScheme.onSurface
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            borderColor = MaterialTheme.colorScheme.outlineVariant,
                            selectedBorderColor = Color.Transparent
                        )
                    )
                }
            }

            // Product List / Adaptive Tablet Grid / Loading / Error / Empty
            val bottomContentPadding = shellBottomPadding + 104.dp
            when {
                isLoading && products.isEmpty() -> {
                    AlynLoadingState(
                        message = "Loading inventory catalog…",
                        cardCount = 4,
                        modifier = Modifier.weight(1f)
                    )
                }
                errorMessage != null && products.isEmpty() -> {
                    AlynErrorState(
                        title = "Couldn't load inventory",
                        message = errorMessage,
                        onRetry = onRetryLoad,
                        modifier = Modifier.weight(1f)
                    )
                }
                filteredProducts.isEmpty() -> {
                    AlynEmptyState(
                        icon = if (hasActiveFilters) Icons.Default.SearchOff else Icons.Default.Inventory2,
                        title = when {
                            products.isEmpty() -> "Empty Inventory"
                            searchQuery.isNotBlank() -> "No matches for \"$searchQuery\""
                            else -> "No matching products"
                        },
                        subtitle = if (products.isEmpty()) {
                            "Start by adding your first product and packaging prices."
                        } else {
                            "Try another keyword or clear your active filters."
                        },
                        actionLabel = if (products.isEmpty()) "Add Product" else "Clear filters",
                        onAction = if (products.isEmpty()) onAddProduct else onClearFilters,
                        modifier = Modifier.weight(1f)
                    )
                }
                windowInfo.isMediumOrLarger -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 280.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = windowInfo.horizontalPadding),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(top = 6.dp, bottom = bottomContentPadding)
                    ) {
                        items(
                            items = filteredProducts,
                            key = { it.id },
                            contentType = { "inventory_row" }
                        ) { product ->
                            InventoryProductRow(
                                product = product,
                                variations = variationsByProduct[product.id].orEmpty(),
                                defaultLowStockThreshold = defaultLowStockThreshold,
                                currencyFormatter = currencyFormatter,
                                selectionMode = isSelectionMode,
                                isSelectedProvider = { product.id in selectedProductIds },
                                onClick = {
                                    if (isSelectionMode) onToggleProductSelection(product.id)
                                    else onEditProduct(product)
                                },
                                onLongClick = { onToggleProductSelection(product.id) }
                            )
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = windowInfo.horizontalPadding),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(top = 6.dp, bottom = bottomContentPadding)
                    ) {
                        items(
                            items = filteredProducts,
                            key = { it.id },
                            contentType = { "inventory_row" }
                        ) { product ->
                            InventoryProductRow(
                                product = product,
                                variations = variationsByProduct[product.id].orEmpty(),
                                defaultLowStockThreshold = defaultLowStockThreshold,
                                currencyFormatter = currencyFormatter,
                                selectionMode = isSelectionMode,
                                isSelectedProvider = { product.id in selectedProductIds },
                                onClick = {
                                    if (isSelectionMode) onToggleProductSelection(product.id)
                                    else onEditProduct(product)
                                },
                                onLongClick = { onToggleProductSelection(product.id) }
                            )
                        }
                    }
                }
            }
        }

        // Thumb-zone Extended FAB (hidden while bulk selection is active)
        if (!isSelectionMode) {
            ExtendedFloatingActionButton(
                onClick = onAddProduct,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = MaterialTheme.shapes.medium,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("New Product", style = MaterialTheme.typography.labelLarge) },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = shellBottomPadding + 16.dp)
                    .testTag("add_product_fab")
            )
        }

        // Thumb-zone docked Bulk Action Bar
        AnimatedVisibility(
            visible = isSelectionMode,
            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .padding(bottom = shellBottomPadding + 12.dp)
                .testTag("bulk_action_bar")
        ) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                shadowElevation = 4.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onOpenBulkUntrack,
                        enabled = selectedProductIds.isNotEmpty(),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("bulk_untrack_button")
                    ) {
                        Icon(Icons.Default.AllInclusive, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Untrack", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }

                    Button(
                        onClick = onOpenBulkRestock,
                        enabled = selectedProductIds.isNotEmpty(),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .weight(1.25f)
                            .height(48.dp)
                            .testTag("bulk_restock_button")
                    ) {
                        Icon(Icons.Default.AddBox, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Restock (${selectedProductIds.size})", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
            }
        }
    }
}

private data class PackageDraft(
    val name: String = "",
    val price: String = "",
    val size: String = "",
    val priceManual: Boolean = false
)

private fun formatDraftNumber(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString()
    else String.format(Locale.US, "%.2f", value)

@Composable
private fun FormSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp
        ),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 8.dp)
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun InventoryProductRow(
    product: Product,
    variations: List<ProductVariation>,
    currencyFormatter: NumberFormat,
    onClick: () -> Unit,
    defaultLowStockThreshold: Double = 5.0,
    selectionMode: Boolean = false,
    isSelected: Boolean = false,
    isSelectedProvider: (() -> Boolean)? = null,
    onLongClick: (() -> Unit)? = null
) {
    val selected = isSelectedProvider?.invoke() ?: isSelected
    val alynColors = AlynTheme.colors
    val priceSummary = remember(variations) {
        when {
            variations.isEmpty() -> "No pricing"
            variations.size == 1 -> {
                val v = variations.first()
                "${v.name} ${formatPeso(currencyFormatter, v.price)}"
            }
            else -> {
                val v = variations.first()
                "${v.name} ${formatPeso(currencyFormatter, v.price)} · +${variations.size - 1} more"
            }
        }
    }

    val threshold = product.lowStockThreshold ?: defaultLowStockThreshold
    val supply = product.supplyCount

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.surfaceContainerLow
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = if (selected) 0.dp else 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selectionMode) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { onClick() },
                    modifier = Modifier.size(48.dp)
                )
                Spacer(Modifier.width(4.dp))
            }

            AlynProductThumbnail(
                name = product.name,
                category = product.category,
                imageUri = product.imageUri,
                modifier = Modifier.size(56.dp),
                shape = MaterialTheme.shapes.small,
                iconSize = 26.dp
            )

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = product.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (!product.isActive) {
                        StatusPill(
                            text = "Hidden",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            showDot = false,
                            fontSize = 10.sp
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = priceSummary,
                    style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                    color = AlynTheme.colors.accentText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = product.category,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.extraSmall)
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                    val (stockLabel, fg, bg) = when {
                        supply == null -> Triple("Untracked", MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.surfaceContainer)
                        supply <= 0.0 -> Triple("Out of stock", alynColors.unpaid, alynColors.unpaidContainer)
                        supply <= threshold -> Triple("Low: ${formatDraftNumber(supply)}", alynColors.warningText, alynColors.warningContainer)
                        else -> Triple("Stock: ${formatDraftNumber(supply)}", MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.surfaceContainer)
                    }
                    Text(
                        text = stockLabel,
                        style = MaterialTheme.typography.labelSmall.tabularNumbers().copy(fontWeight = FontWeight.SemiBold),
                        color = fg,
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.extraSmall)
                            .background(bg)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            if (!selectionMode) {
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
internal fun BulkStockDialog(
    selectedProducts: List<Product>,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onApply: (mode: BulkStockMode, amount: Double) -> Unit
) {
    Dialog(onDismissRequest = { if (!isSaving) onDismiss() }) {
        BulkStockDialogBody(
            selectedProducts = selectedProducts,
            isSaving = isSaving,
            onDismiss = onDismiss,
            onApply = onApply
        )
    }
}

@Composable
internal fun BulkStockDialogBody(
    selectedProducts: List<Product>,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onApply: (mode: BulkStockMode, amount: Double) -> Unit,
    modifier: Modifier = Modifier
) {
    var modeIndex by rememberSaveable { mutableIntStateOf(0) } // 0 = ADD, 1 = SET
    var amountInput by rememberSaveable { mutableStateOf("") }
    val mode = if (modeIndex == 0) BulkStockMode.ADD else BulkStockMode.SET
    val parsedAmount = amountInput.toDoubleOrNull()
    val isValid = parsedAmount != null && (if (mode == BulkStockMode.ADD) parsedAmount > 0.0 else parsedAmount >= 0.0)
    val presets = if (mode == BulkStockMode.ADD) BULK_ADD_PRESETS else BULK_SET_PRESETS

    val previewText = remember(selectedProducts) {
        val names = selectedProducts.take(3).joinToString(", ") { it.name }
        if (selectedProducts.size > 3) "$names, +${selectedProducts.size - 3} more" else names
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 440.dp)
            .imePadding(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.AddBox,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Bulk Restock (${selectedProducts.size})",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = previewText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            AlynSegmentedTabs(
                labels = listOf("Add (+)", "Set (=)"),
                selectedIndex = modeIndex,
                onSelect = { modeIndex = it }
            )

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (mode == BulkStockMode.ADD) {
                        "Adds this amount to each item's current stock. Untracked items start tracking at this count."
                    } else {
                        "Sets each selected product's supply count to this exact amount."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(10.dp)
                )
            }

            OutlinedTextField(
                value = amountInput,
                onValueChange = { amountInput = sanitizePositiveDecimal(it) },
                label = {
                    Text(if (mode == BulkStockMode.ADD) "Quantity to add (base units)" else "New stock count (base units)")
                },
                placeholder = { Text(if (mode == BulkStockMode.ADD) "e.g. 50" else "e.g. 100") },
                singleLine = true,
                enabled = !isSaving,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("bulk_stock_amount_input")
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                presets.forEach { preset ->
                    val presetStr = formatDraftNumber(preset)
                    FilterChip(
                        selected = amountInput == presetStr,
                        onClick = { amountInput = presetStr },
                        label = {
                            Text(
                                text = if (mode == BulkStockMode.ADD) "+$presetStr" else presetStr,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    enabled = !isSaving,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) { Text("Cancel") }

                Button(
                    onClick = { parsedAmount?.let { onApply(mode, it) } },
                    enabled = isValid && !isSaving,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .weight(1.3f)
                        .height(48.dp)
                        .testTag("bulk_stock_confirm_button")
                ) {
                    Text(
                        when {
                            isSaving -> "Updating…"
                            mode == BulkStockMode.ADD -> "Restock"
                            else -> "Set Stock"
                        }
                    )
                }
            }
        }
    }
}

@Composable
internal fun BulkUntrackDialog(
    selectedProducts: List<Product>,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val previewText = remember(selectedProducts) {
        val names = selectedProducts.take(3).joinToString(", ") { it.name }
        if (selectedProducts.size > 3) "$names, +${selectedProducts.size - 3} more" else names
    }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        containerColor = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.extraLarge,
        icon = {
            Icon(
                imageVector = Icons.Default.AllInclusive,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp)
            )
        },
        title = {
            Text(
                text = "Make ${selectedProducts.size} untracked?",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = previewText,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Supply counts will be cleared for these products. POS will no longer deduct or block sales for them. You can re-enable tracking anytime by restocking or editing them.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isSaving,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("bulk_untrack_confirm_button")
            ) {
                Text(if (isSaving) "Updating…" else "Make Untracked")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSaving,
                modifier = Modifier.heightIn(min = 48.dp)
            ) { Text("Cancel") }
        }
    )
}

private val PreviewInvProducts = listOf(
    Product(id = 1, name = "Broiler Starter Crumble", category = "Feeds", supplyCount = 48.0),
    Product(id = 2, name = "Crack Corn", category = "Grains", supplyCount = 3.0),
    Product(id = 3, name = "B12 Capsules", category = "Medicine", supplyCount = 0.0),
    Product(id = 4, name = "Seasonal Cage Cover", category = "Accessories", supplyCount = 12.0, isActive = false)
)

private val PreviewInvVars = mapOf(
    1 to listOf(
        ProductVariation(id = 1, productId = 1, name = "per Kilo", price = 48.0, multiplier = 1.0),
        ProductVariation(id = 2, productId = 1, name = "50kg Sack", price = 2250.0, multiplier = 50.0)
    ),
    2 to listOf(ProductVariation(id = 3, productId = 2, name = "per Kilo", price = 36.0)),
    3 to listOf(ProductVariation(id = 4, productId = 3, name = "per Capsule", price = 15.0)),
    4 to listOf(ProductVariation(id = 5, productId = 4, name = "per Piece", price = 180.0))
)

private val PreviewInvCats = listOf(
    Category(id = 1, name = "Feeds"),
    Category(id = 2, name = "Grains"),
    Category(id = 3, name = "Medicine"),
    Category(id = 4, name = "Accessories")
)

@Preview(name = "Inventory — Phone Light", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun InventoryLightPreview() {
    MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(390)) {
        InventoryScreenContent(
            products = PreviewInvProducts,
            categories = PreviewInvCats,
            variationsByProduct = PreviewInvVars,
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

@Preview(name = "Inventory — Dark", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun InventoryDarkPreview() {
    MyApplicationTheme(darkTheme = true, windowInfo = calculateWindowInfo(390)) {
        InventoryScreenContent(
            products = PreviewInvProducts,
            categories = PreviewInvCats,
            variationsByProduct = PreviewInvVars,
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

@Preview(name = "Inventory — Bulk Selection Light", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun InventoryBulkSelectionPreview() {
    MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(390)) {
        InventoryScreenContent(
            products = PreviewInvProducts,
            categories = PreviewInvCats,
            variationsByProduct = PreviewInvVars,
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

@Preview(name = "Inventory — Tablet Grid", showBackground = true, widthDp = 960, heightDp = 640)
@Composable
private fun InventoryTabletPreview() {
    MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(960)) {
        InventoryScreenContent(
            products = PreviewInvProducts,
            categories = PreviewInvCats,
            variationsByProduct = PreviewInvVars,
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
