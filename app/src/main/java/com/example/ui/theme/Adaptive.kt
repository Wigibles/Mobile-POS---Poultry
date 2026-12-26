package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Adaptive window width classes aligned with Material 3 canonical breakpoints:
 * - Compact: < 600dp (phones in portrait)
 * - Medium: 600dp..839dp (small tablets, foldables, phones in landscape)
 * - Expanded: >= 840dp (tablets & large landscape displays — two-pane layouts)
 */
@Immutable
enum class AlynWidthClass {
    Compact,
    Medium,
    Expanded
}

@Immutable
data class AlynWindowInfo(
    val widthClass: AlynWidthClass = AlynWidthClass.Compact,
    val screenWidthDp: Int = 360
) {
    val isCompact: Boolean get() = widthClass == AlynWidthClass.Compact
    val isMediumOrLarger: Boolean get() = widthClass != AlynWidthClass.Compact
    val isExpanded: Boolean get() = widthClass == AlynWidthClass.Expanded

    val horizontalPadding: Dp
        get() = when (widthClass) {
            AlynWidthClass.Compact -> 16.dp
            AlynWidthClass.Medium -> 20.dp
            AlynWidthClass.Expanded -> 24.dp
        }

    fun adaptiveColumns(compactCols: Int = 2, mediumCols: Int = 3, expandedCols: Int = 3): Int =
        when (widthClass) {
            AlynWidthClass.Compact -> compactCols
            AlynWidthClass.Medium -> mediumCols
            AlynWidthClass.Expanded -> expandedCols
        }
}

fun calculateWindowInfo(screenWidthDp: Int): AlynWindowInfo {
    val widthClass = when {
        screenWidthDp >= 840 -> AlynWidthClass.Expanded
        screenWidthDp >= 600 -> AlynWidthClass.Medium
        else -> AlynWidthClass.Compact
    }
    return AlynWindowInfo(widthClass = widthClass, screenWidthDp = screenWidthDp)
}

val LocalAlynWindowInfo = staticCompositionLocalOf { AlynWindowInfo() }
