package com.example.ui.screens

import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.example.data.Product
import com.example.data.StoreSettings
import com.example.data.shopDateFormat
import com.example.ui.theme.AlynTheme
import com.example.viewmodel.CartItem
import java.io.FileOutputStream
import java.io.IOException
import java.text.NumberFormat
import java.util.Date
import java.util.Locale
import kotlin.math.round

internal val QUICK_QTY_PRESETS = listOf(0.5, 1.0, 2.0, 5.0, 10.0)
internal val QUICK_CASH_BILLS = listOf(100.0, 200.0, 500.0, 1000.0)

/** Formats a quantity/multiplier without trailing zeros (e.g. 1.0 -> "1", 1.5 -> "1.5"). */
internal fun fmtQty(value: Double): String {
    val rounded = round(value * 100.0) / 100.0
    if (rounded == rounded.toLong().toDouble()) return rounded.toLong().toString()
    return String.format(Locale.US, "%.2f", rounded).trimEnd('0').trimEnd('.')
}

/** Filters text input to a valid positive decimal representation (digits + at most one dot). */
internal fun sanitizeDecimalInput(raw: String): String = buildString {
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

enum class StockLevel { UNTRACKED, IN_STOCK, LOW, OUT }

@Immutable
data class ProductStockInfo(
    val level: StockLevel,
    val remainingStock: Double?,
    val threshold: Double,
    val inCartUnits: Double,
    val inCartBaseUnits: Double
) {
    val badgeText: String
        get() = when (level) {
            StockLevel.UNTRACKED -> ""
            StockLevel.OUT -> "Out"
            StockLevel.LOW -> "Low · ${fmtQty(remainingStock ?: 0.0)}"
            StockLevel.IN_STOCK -> "${fmtQty(remainingStock ?: 0.0)} left"
        }
}

@Composable
internal fun stockBadgeForeground(level: StockLevel): Color = when (level) {
    StockLevel.OUT -> AlynTheme.colors.unpaid
    StockLevel.LOW -> AlynTheme.colors.warningText
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
internal fun stockBadgeBackground(level: StockLevel): Color = when (level) {
    StockLevel.OUT -> AlynTheme.colors.unpaidContainer
    StockLevel.LOW -> AlynTheme.colors.warningContainer
    else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)
}

/** Single O(P + C) pass building stock info for every product against the live cart. */
internal fun computeStockInfoMap(
    products: List<Product>,
    cartItems: List<CartItem>,
    defaultLowStockThreshold: Double
): Map<Int, ProductStockInfo> {
    val cartByProductId = cartItems.groupBy { it.product.id }
    return products.associate { product ->
        val productCartItems = cartByProductId[product.id].orEmpty()
        val inCartUnits = productCartItems.sumOf { it.quantity }
        val inCartBaseUnits = productCartItems.sumOf { it.quantity * it.variation.multiplier }
        val threshold = product.lowStockThreshold ?: defaultLowStockThreshold
        val remaining = product.supplyCount?.let { it - inCartBaseUnits }
        val level = when {
            remaining == null -> StockLevel.UNTRACKED
            remaining <= 0.0 -> StockLevel.OUT
            remaining <= threshold -> StockLevel.LOW
            else -> StockLevel.IN_STOCK
        }
        product.id to ProductStockInfo(
            level = level,
            remainingStock = remaining,
            threshold = threshold,
            inCartUnits = inCartUnits,
            inCartBaseUnits = inCartBaseUnits
        )
    }
}

/**
 * Generates an A6 PDF receipt using the owner web-configured shop name, receipt header,
 * and receipt footer, accurate custom-price line totals, and Asia/Manila shop time.
 */
internal fun generateReceiptPdf(
    context: Context,
    storeSettings: StoreSettings,
    status: String,
    customer: String,
    items: List<CartItem>,
    total: Double,
    cashReceived: Double?,
    change: Double?,
    timestampMs: Long,
    onError: (String) -> Unit
) {
    try {
        val printManager = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
        val doc = PrintedPdfDocument(
            context,
            PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A6)
                .setMinMargins(PrintAttributes.Margins(36, 36, 36, 36))
                .build()
        )

        val page = doc.startPage(0)
        val canvas = page.canvas
        val paint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = 11f
            color = android.graphics.Color.BLACK
        }
        val bold = android.graphics.Paint(paint).apply {
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }

        var y = 38f
        val lineH = 16f
        val left = 28f
        val right = page.canvas.width - 28f
        val contentWidth = right - left

        fun drawWrapped(text: String, p: android.graphics.Paint, extraGap: Float = 0f) {
            val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) return
            var line = ""
            for (word in words) {
                val candidate = if (line.isEmpty()) word else "$line $word"
                if (p.measureText(candidate) <= contentWidth) {
                    line = candidate
                } else {
                    canvas.drawText(line, left, y, p)
                    y += lineH - 2f
                    line = word
                }
            }
            if (line.isNotEmpty()) {
                canvas.drawText(line, left, y, p)
                y += lineH - 2f
            }
            y += extraGap
        }

        val shopName = storeSettings.shopName.ifBlank { "Alyn's Poultry Supply" }
        bold.textSize = 16f
        drawWrapped(shopName, bold, extraGap = 2f)

        if (storeSettings.receiptHeader.isNotBlank()) {
            paint.textSize = 9.5f
            paint.color = android.graphics.Color.DKGRAY
            storeSettings.receiptHeader.lines().filter { it.isNotBlank() }.forEach { line ->
                drawWrapped(line, paint)
            }
            paint.color = android.graphics.Color.BLACK
            y += 2f
        }

        bold.textSize = 11f
        canvas.drawText("SALES RECEIPT", left, y, bold)
        y += lineH

        canvas.drawLine(left, y, right, y, paint)
        y += 12f

        val sdf = shopDateFormat("MMM dd, yyyy  h:mm a")
        val dateText = sdf.format(Date(if (timestampMs > 0L) timestampMs else System.currentTimeMillis()))
        paint.textSize = 9.5f
        canvas.drawText("Date: $dateText", left, y, paint)
        y += lineH
        val statusLabel = if (status == "PAID") "PAID" else "UNPAID (UTANG)"
        canvas.drawText("Status: $statusLabel", left, y, paint)
        y += lineH
        if (customer.isNotBlank()) {
            drawWrapped("Customer: $customer", paint, extraGap = 2f)
        }
        canvas.drawLine(left, y, right, y, paint)
        y += 12f

        bold.textSize = 9.5f
        canvas.drawText("Item", left, y, bold)
        canvas.drawText("Qty", right - 92f, y, bold)
        val priceHdr = "Amount"
        canvas.drawText(priceHdr, right - bold.measureText(priceHdr), y, bold)
        y += 6f
        canvas.drawLine(left, y, right, y, paint)
        y += 12f

        paint.textSize = 9.5f
        items.forEach { item ->
            val customTag = if (item.customPrice != null) " *" else ""
            val name = "${item.product.name} - ${item.variation.name}$customTag"
            val qtyText = fmtQty(item.quantity)
            val amountText = formatPesoRaw(item.lineTotal)

            val maxNameWidth = contentWidth - 104f
            val displayName = if (paint.measureText(name) > maxNameWidth) {
                var truncated = name
                while (paint.measureText("$truncated…") > maxNameWidth && truncated.length > 3) {
                    truncated = truncated.dropLast(1)
                }
                "$truncated…"
            } else name

            canvas.drawText(displayName, left, y, paint)
            canvas.drawText(qtyText, right - 92f, y, paint)
            canvas.drawText(amountText, right - paint.measureText(amountText), y, paint)
            y += lineH
        }

        canvas.drawLine(left, y - 4f, right, y - 4f, paint)
        y += 10f
        bold.textSize = 13f
        canvas.drawText("TOTAL:", left, y, bold)
        val totalText = formatPesoRaw(total)
        canvas.drawText(totalText, right - bold.measureText(totalText), y, bold)
        y += lineH + 2f

        if (cashReceived != null && change != null) {
            paint.textSize = 9.5f
            val cashText = formatPesoRaw(cashReceived)
            canvas.drawText("Cash Received:", left, y, paint)
            canvas.drawText(cashText, right - paint.measureText(cashText), y, paint)
            y += lineH
            bold.textSize = 10f
            val changeText = formatPesoRaw(change)
            canvas.drawText("Change:", left, y, bold)
            canvas.drawText(changeText, right - bold.measureText(changeText), y, bold)
            y += lineH
        }

        y += 12f
        paint.textSize = 9f
        paint.color = android.graphics.Color.GRAY
        val footer = storeSettings.receiptFooter.ifBlank { "Thank you for your purchase!" }
        footer.lines().filter { it.isNotBlank() }.forEach { line ->
            drawWrapped(line, paint)
        }

        doc.finishPage(page)

        val jobName = "$shopName Receipt - $dateText"
        printManager.print(
            jobName,
            object : PrintDocumentAdapter() {
                override fun onLayout(
                    oldAttributes: PrintAttributes?,
                    newAttributes: PrintAttributes,
                    cancellationSignal: CancellationSignal?,
                    callback: LayoutResultCallback,
                    extras: Bundle?
                ) {
                    if (cancellationSignal?.isCanceled == true) {
                        callback.onLayoutCancelled()
                        return
                    }
                    val info = PrintDocumentInfo.Builder(jobName)
                        .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                        .setPageCount(1)
                        .build()
                    callback.onLayoutFinished(info, true)
                }

                override fun onWrite(
                    pages: Array<out PageRange>?,
                    destination: ParcelFileDescriptor,
                    cancellationSignal: CancellationSignal?,
                    callback: WriteResultCallback
                ) {
                    try {
                        doc.writeTo(FileOutputStream(destination.fileDescriptor))
                        callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                    } catch (e: IOException) {
                        callback.onWriteFailed(e.message)
                    } finally {
                        doc.close()
                    }
                }
            },
            null
        )
    } catch (e: Exception) {
        onError("Couldn't generate receipt: ${e.message ?: "unknown error"}")
    }
}

private fun formatPesoRaw(amount: Double): String {
    val formatter = NumberFormat.getNumberInstance(Locale.forLanguageTag("en-PH"))
    formatter.minimumFractionDigits = 2
    formatter.maximumFractionDigits = 2
    return "\u20B1${formatter.format(amount)}"
}
