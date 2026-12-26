package com.example.data

import androidx.compose.runtime.Immutable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Immutable
@Serializable
data class Product(
    val id: Int = 0,
    val name: String,
    val category: String,
    @SerialName("supply_count") val supplyCount: Double? = null,
    @SerialName("image_uri") val imageUri: String? = null,
    @SerialName("is_active") val isActive: Boolean = true,
    @SerialName("sort_order") val sortOrder: Int = 0,
    @SerialName("low_stock_threshold") val lowStockThreshold: Double? = null
)

@Immutable
@Serializable
data class ProductVariation(
    val id: Int = 0,
    @SerialName("product_id") val productId: Int,
    val name: String, // e.g., "per kilo", "per 3kg", "50kg bag"
    val price: Double,
    val multiplier: Double = 1.0 // base-unit multiplier: 1.0 = per kilo, 3.0 = per 3kg, 50.0 = 50kg bag
)

@Immutable
@Serializable
data class Category(
    val id: Int = 0,
    val name: String,
    @SerialName("is_active") val isActive: Boolean = true,
    @SerialName("sort_order") val sortOrder: Int = 0
)

@Immutable
@Serializable
data class TransactionRecord(
    val id: Int = 0,
    @SerialName("customer_name") val customerName: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val status: String, // "PAID", "UNPAID", or "VOIDED"
    val subtotal: Double,
    val tax: Double,
    val discount: Double,
    @SerialName("total_amount") val totalAmount: Double,
    @SerialName("settled_timestamp") val settledTimestamp: Long? = null // when an unpaid transaction was marked as paid
)

@Immutable
@Serializable
data class TransactionItem(
    val id: Int = 0,
    @SerialName("transaction_id") val transactionId: Int,
    @SerialName("product_id") val productId: Int,
    @SerialName("product_name") val productName: String,
    @SerialName("variation_name") val variationName: String,
    val price: Double,
    val quantity: Double,
    val multiplier: Double = 1.0
)

enum class Role { ADMIN, CASHIER }

/** Bulk stock update operations executed atomically via public.bulk_update_product_stock. */
enum class BulkStockMode { ADD, SET, UNTRACK }

// Cash a cashier takes out of the till (e.g. their daily pay), logged for the owner
// to audit later since they don't monitor daily operations in person.
@Immutable
@Serializable
data class CashOutEntry(
    val id: Int = 0,
    @SerialName("cashier_name") val cashierName: String,
    val amount: Double,
    val note: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)

// Money a family member borrowed from the store, tracked separately from employee
// expenses. Binary outstanding/returned, like TransactionRecord's PAID/UNPAID.
@Immutable
@Serializable
data class BorrowEntry(
    val id: Int = 0,
    @SerialName("borrower_name") val borrowerName: String,
    val amount: Double,
    val note: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    @SerialName("returned_timestamp") val returnedTimestamp: Long? = null // null = still outstanding
)

// Store operational expense (e.g. delivery of feeds/supplies) that initiates a sales-tracking cycle.
@Immutable
@Serializable
data class OperationalExpense(
    val id: Int = 0,
    val title: String,
    val amount: Double,
    val note: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)

// Remote POS configuration managed from the Owner Web Portal (single row, id = 1).
@Immutable
@Serializable
data class StoreSettings(
    val id: Int = 1,
    @SerialName("shop_name") val shopName: String = "Alyn's Poultry Supply",
    @SerialName("receipt_header") val receiptHeader: String = "",
    @SerialName("receipt_footer") val receiptFooter: String = "Thank you for your purchase!",
    @SerialName("low_stock_threshold") val lowStockThreshold: Double = 5.0,
    @SerialName("allow_custom_prices") val allowCustomPrices: Boolean = true,
    @SerialName("allow_cashier_mark_paid") val allowCashierMarkPaid: Boolean = true,
    @SerialName("stock_enforcement_mode") val stockEnforcementMode: String = "ENFORCE",
    @SerialName("pos_banner_message") val posBannerMessage: String = ""
)

// Published mobile APK release metadata stored in public.app_releases.
@Immutable
@Serializable
data class AppRelease(
    val id: Int = 0,
    @SerialName("version_code") val versionCode: Int,
    @SerialName("version_name") val versionName: String,
    @SerialName("storage_path") val storagePath: String,
    @SerialName("file_size_bytes") val fileSizeBytes: Long? = null,
    val sha256: String,
    @SerialName("release_notes") val releaseNotes: String = "",
    @SerialName("is_mandatory") val isMandatory: Boolean = false,
    @SerialName("min_supported_version_code") val minSupportedVersionCode: Int = 0
)
