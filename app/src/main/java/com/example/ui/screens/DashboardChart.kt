package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.*
import com.example.viewmodel.ChartDataPoint
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/**
 * Draw-cached smooth area chart with Harvest Gold peak highlight, auto-width callout pill
 * (zero tooltip clipping on large totals), and TalkBack summary semantics.
 */
@Composable
internal fun ModernSalesChart(
    chartData: List<ChartDataPoint>,
    chartPeriod: String,
    onPeriodChange: (String) -> Unit,
    onViewAll: () -> Unit
) {
    val currencyFormatter = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    var selectedPointIndex by rememberSaveable(chartPeriod) { mutableStateOf<Int?>(null) }

    val dataPoints = remember(chartData, chartPeriod) {
        when (chartPeriod) {
            "30D", "MTD", "1M" -> {
                if (chartData.size <= 10) chartData
                else chartData.chunked(5).mapIndexed { idx, bucket ->
                    ChartDataPoint(
                        label = "W${idx + 1}",
                        amount = bucket.sumOf { it.amount },
                        dateString = bucket.firstOrNull()?.dateString.orEmpty()
                    )
                }
            }
            "1Y" -> chartData.take(12)
            "DAY", "1D" -> chartData.take(8)
            else -> chartData.take(7)
        }
    }

    val maxAmount = remember(dataPoints) { dataPoints.maxOfOrNull { it.amount }?.coerceAtLeast(100.0) ?: 100.0 }
    val peakIndex = remember(dataPoints) {
        val peakVal = dataPoints.maxOfOrNull { it.amount } ?: 0.0
        if (peakVal > 0.0) dataPoints.indexOfFirst { it.amount == peakVal } else -1
    }
    val niceMax = remember(maxAmount) { computeNiceCeiling(maxAmount) }
    val totalForPeriod = remember(dataPoints) { dataPoints.sumOf { it.amount } }
    val avgForPeriod = if (dataPoints.isNotEmpty()) totalForPeriod / dataPoints.size else 0.0

    val primaryColor = MaterialTheme.colorScheme.primary
    val surfaceColor = MaterialTheme.colorScheme.surface
    val outlineColor = MaterialTheme.colorScheme.outlineVariant
    val peakGoldColor = AlynTheme.colors.chartPeak

    val accessibilitySummary = remember(chartPeriod, totalForPeriod, avgForPeriod, maxAmount, dataPoints) {
        if (dataPoints.isEmpty()) {
            "Sales chart for $chartPeriod: no sales data."
        } else {
            val peakLabel = if (peakIndex in dataPoints.indices) dataPoints[peakIndex].label else ""
            "Sales chart for $chartPeriod. Total ${formatPeso(currencyFormatter, totalForPeriod)}, " +
                "average ${formatPeso(currencyFormatter, avgForPeriod)}, peak ${formatPeso(currencyFormatter, maxAmount)}" +
                if (peakLabel.isNotBlank()) " on $peakLabel." else "."
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = surfaceColor),
        shape = MaterialTheme.shapes.extraLarge,
        border = BorderStroke(1.dp, outlineColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            AlynSectionHeader(
                title = "Sales Overview",
                actionLabel = "View all",
                onAction = onViewAll
            )

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "DAY" to "Day",
                    "7D" to "Week",
                    "30D" to "30D",
                    "MTD" to "MTD",
                    "1Y" to "Year"
                ).forEach { (periodKey, label) ->
                    val selected = chartPeriod == periodKey
                    FilterChip(
                        selected = selected,
                        onClick = {
                            onPeriodChange(periodKey)
                            selectedPointIndex = null
                        },
                        label = {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            labelColor = MaterialTheme.colorScheme.onSurface
                        ),
                        border = null
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            if (dataPoints.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ChartSummaryStat("Total", formatPeso(currencyFormatter, totalForPeriod))
                        VerticalDivider(modifier = Modifier.height(28.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        ChartSummaryStat("Average", formatPeso(currencyFormatter, avgForPeriod))
                        VerticalDivider(modifier = Modifier.height(28.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        ChartSummaryStat(
                            "Peak",
                            formatPeso(currencyFormatter, maxAmount),
                            valueColor = peakGoldColor
                        )
                    }
                }
            }

            // Auto-sizing selected-point callout (never clips large totals like ₱1,250,000.00)
            val activePoint = selectedPointIndex?.takeIf { it in dataPoints.indices }?.let { dataPoints[it] }
            if (activePoint != null) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    color = MaterialTheme.colorScheme.inverseSurface,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (activePoint.dateString.isNotBlank()) "${activePoint.label} · ${activePoint.dateString}" else activePoint.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.85f)
                        )
                        Text(
                            text = formatPeso(currencyFormatter, activePoint.amount),
                            style = MaterialTheme.typography.titleSmall.tabularNumbers().copy(fontWeight = FontWeight.Black),
                            color = MaterialTheme.colorScheme.inverseOnSurface
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            if (dataPoints.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ShowChart,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                            modifier = Modifier.size(44.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "No sales data for this period",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                val yAxisWidth = 54.dp
                val chartHeight = 190.dp

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics(mergeDescendants = true) {
                            contentDescription = accessibilitySummary
                        }
                ) {
                    Column(
                        modifier = Modifier
                            .width(yAxisWidth)
                            .height(chartHeight),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        (0..3).reversed().forEach { i ->
                            val value = niceMax * i / 3.0
                            Text(
                                text = compactCurrency(currencyFormatter, value),
                                style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }

                    Spacer(Modifier.width(4.dp))

                    // Zero BoxWithConstraints + Modifier.drawWithCache caches Path/Brush/PathEffect
                    Spacer(
                        modifier = Modifier
                            .weight(1f)
                            .height(chartHeight)
                            .pointerInput(dataPoints) {
                                detectTapGestures { offset ->
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    val dx = if (dataPoints.size > 1) w / (dataPoints.size - 1) else 1f
                                    val index = ((offset.x + dx / 2f) / dx)
                                        .toInt()
                                        .coerceIn(0, dataPoints.size - 1)
                                    selectedPointIndex = if (selectedPointIndex == index) null else index
                                }
                            }
                            .drawWithCache {
                                val widthPx = size.width
                                val heightPx = size.height
                                val dx = if (dataPoints.size > 1) widthPx / (dataPoints.size - 1) else widthPx
                                val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                                val strokeStyle = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                                val gridStrokePx = 1.dp.toPx()
                                val axisStrokePx = 1.5.dp.toPx()

                                val coordinates = dataPoints.mapIndexed { index, point ->
                                    val x = if (dataPoints.size > 1) index * dx else widthPx / 2f
                                    val y = heightPx - ((point.amount / niceMax).toFloat() * heightPx).coerceIn(0f, heightPx)
                                    Offset(x, y)
                                }

                                val strokePath = Path()
                                val fillPath = Path()
                                if (coordinates.size >= 2) {
                                    strokePath.moveTo(coordinates.first().x, coordinates.first().y)
                                    fillPath.moveTo(coordinates.first().x, heightPx)
                                    fillPath.lineTo(coordinates.first().x, coordinates.first().y)
                                    for (i in 0 until coordinates.size - 1) {
                                        val p0 = coordinates[i]
                                        val p1 = coordinates[i + 1]
                                        val cp1 = Offset(p0.x + (p1.x - p0.x) / 2f, p0.y)
                                        val cp2 = Offset(p0.x + (p1.x - p0.x) / 2f, p1.y)
                                        strokePath.cubicTo(cp1.x, cp1.y, cp2.x, cp2.y, p1.x, p1.y)
                                        fillPath.cubicTo(cp1.x, cp1.y, cp2.x, cp2.y, p1.x, p1.y)
                                    }
                                    fillPath.lineTo(coordinates.last().x, heightPx)
                                    fillPath.close()
                                }

                                val fillBrush = Brush.verticalGradient(
                                    colors = listOf(
                                        primaryColor.copy(alpha = 0.24f),
                                        primaryColor.copy(alpha = 0.02f)
                                    ),
                                    startY = 0f,
                                    endY = heightPx
                                )

                                onDrawBehind {
                                    for (i in 0..3) {
                                        val y = heightPx - (i * (heightPx / 3f))
                                        drawLine(
                                            color = outlineColor,
                                            start = Offset(0f, y),
                                            end = Offset(widthPx, y),
                                            strokeWidth = gridStrokePx,
                                            pathEffect = dashEffect
                                        )
                                    }

                                    drawLine(
                                        color = outlineColor,
                                        start = Offset(0f, heightPx),
                                        end = Offset(widthPx, heightPx),
                                        strokeWidth = axisStrokePx
                                    )

                                    if (coordinates.size >= 2) {
                                        drawPath(path = fillPath, brush = fillBrush)
                                        drawPath(path = strokePath, color = primaryColor, style = strokeStyle)
                                    }

                                    val activeIdx = selectedPointIndex
                                    if (activeIdx != null && activeIdx in coordinates.indices) {
                                        val selPt = coordinates[activeIdx]
                                        drawLine(
                                            color = primaryColor.copy(alpha = 0.45f),
                                            start = Offset(selPt.x, 0f),
                                            end = Offset(selPt.x, heightPx),
                                            strokeWidth = 1.5.dp.toPx(),
                                            pathEffect = dashEffect
                                        )
                                    }

                                    coordinates.forEachIndexed { i, pt ->
                                        val isSelected = activeIdx == i
                                        val isPeak = i == peakIndex
                                        val dotColor = if (isPeak) peakGoldColor else primaryColor
                                        when {
                                            isSelected -> {
                                                drawCircle(dotColor.copy(alpha = 0.2f), 14.dp.toPx(), pt)
                                                drawCircle(surfaceColor, 7.dp.toPx(), pt)
                                                drawCircle(dotColor, 5.dp.toPx(), pt)
                                            }
                                            isPeak -> {
                                                drawCircle(surfaceColor, 6.dp.toPx(), pt)
                                                drawCircle(peakGoldColor, 4.5.dp.toPx(), pt)
                                            }
                                            else -> {
                                                drawCircle(primaryColor.copy(alpha = 0.45f), 3.dp.toPx(), pt)
                                            }
                                        }
                                    }
                                }
                            }
                    )
                }

                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 58.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    dataPoints.forEachIndexed { index, point ->
                        val showLabel = dataPoints.size <= 12 || index % 2 == 0 || index == dataPoints.lastIndex
                        if (showLabel) {
                            Text(
                                text = point.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (selectedPointIndex == index || index == peakIndex) FontWeight.Bold else FontWeight.Normal
                                ),
                                color = when {
                                    selectedPointIndex == index -> MaterialTheme.colorScheme.primary
                                    index == peakIndex -> peakGoldColor
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1
                            )
                        } else {
                            Spacer(Modifier.width(1.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChartSummaryStat(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.tabularNumbers(),
            color = valueColor,
            maxLines = 1
        )
    }
}

private fun computeNiceCeiling(value: Double): Double {
    if (value <= 0) return 100.0
    val magnitude = 10.0.pow(floor(log10(value)))
    val normalized = value / magnitude
    val nice = when {
        normalized <= 1.0 -> 1.0
        normalized <= 2.0 -> 2.0
        normalized <= 2.5 -> 2.5
        normalized <= 5.0 -> 5.0
        else -> 10.0
    }
    return nice * magnitude
}

private fun compactCurrency(formatter: NumberFormat, amount: Double): String = when {
    amount >= 1_000_000 -> "₱${String.format(Locale.US, "%.1f", amount / 1_000_000)}M"
    amount >= 10_000 -> "₱${String.format(Locale.US, "%.0f", amount / 1_000)}k"
    amount >= 1_000 -> "₱${String.format(Locale.US, "%.1f", amount / 1_000)}k"
    else -> formatCompactPeso(formatter, amount)
}
