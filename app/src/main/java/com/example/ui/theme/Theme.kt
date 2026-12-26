package com.example.ui.theme

import android.os.Build
import android.provider.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density

/** User-selectable display theme; defaults to Light for clean, bright counter legibility. */
enum class ThemeMode(val label: String) {
    LIGHT("Light (Default)"),
    DARK("Dark"),
    SYSTEM("Follow System")
}

/** User-selectable in-app text size multiplier for senior-cashier readability. */
enum class AppFontScale(val label: String, val scale: Float) {
    NORMAL("Normal", 1.0f),
    LARGE("Large", 1.15f),
    EXTRA_LARGE("X-Large", 1.30f)
}

/**
 * Domain-specific semantic colors for Alyn's Poultry Supply POS.
 * Built around pure white surfaces, airy sage-tinted wells, grounded soft forest-sage
 * primary actions, and gentle leaf-green accents (`accent` / `accentText`).
 */
@Immutable
data class AlynSemanticColors(
    val accent: Color,
    val accentText: Color,
    val onAccent: Color,
    val accentContainer: Color,
    val onAccentContainer: Color,
    val paid: Color,
    val onPaid: Color,
    val paidContainer: Color,
    val onPaidContainer: Color,
    val unpaid: Color,
    val onUnpaid: Color,
    val unpaidContainer: Color,
    val onUnpaidContainer: Color,
    val warning: Color,
    val warningText: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val borrow: Color,
    val borrowContainer: Color,
    val onBorrowContainer: Color,
    val heroGradientStart: Color,
    val heroGradientEnd: Color,
    val onHero: Color,
    val onHeroMuted: Color,
    val heroChipSurface: Color,
    val heroTrackSurface: Color,
    val chartPeak: Color,
    val catFeedsBg: Color,
    val catFeedsFg: Color,
    val catMedBg: Color,
    val catMedFg: Color,
    val catBioBg: Color,
    val catBioFg: Color,
    val catCareBg: Color,
    val catCareFg: Color,
    val catGearBg: Color,
    val catGearFg: Color
)

private val LightAlynColors = AlynSemanticColors(
    accent = LeafAccentLight,
    accentText = LeafAccentTextLight,
    onAccent = LeafOnAccentLight,
    accentContainer = LeafContainerLight,
    onAccentContainer = LeafOnContainerLight,
    paid = PaidGreenLight,
    onPaid = OnPaidGreenLight,
    paidContainer = PaidContainerLight,
    onPaidContainer = OnPaidContainerLight,
    unpaid = UnpaidRedLight,
    onUnpaid = OnUnpaidRedLight,
    unpaidContainer = UnpaidContainerLight,
    onUnpaidContainer = OnUnpaidContainerLight,
    warning = WarningAmberLight,
    warningText = WarningTextLight,
    warningContainer = WarningContainerLight,
    onWarningContainer = OnWarningContainerLight,
    borrow = SlateTertiaryLight,
    borrowContainer = SlateTertiaryContainerLight,
    onBorrowContainer = SlateOnTertiaryContainerLight,
    heroGradientStart = HeroGradientStartLight,
    heroGradientEnd = HeroGradientEndLight,
    onHero = HeroOnLight,
    onHeroMuted = HeroOnMutedLight,
    heroChipSurface = HeroChipSurfaceLight,
    heroTrackSurface = HeroTrackSurfaceLight,
    chartPeak = ChartPeakGoldLight,
    // Unified quiet neutral wells so real product photos stand out cleanly (no rainbow tinting)
    catFeedsBg = NeutralThumbBgLight,
    catFeedsFg = NeutralThumbFgLight,
    catMedBg = NeutralThumbBgLight,
    catMedFg = NeutralThumbFgLight,
    catBioBg = NeutralThumbBgLight,
    catBioFg = NeutralThumbFgLight,
    catCareBg = NeutralThumbBgLight,
    catCareFg = NeutralThumbFgLight,
    catGearBg = NeutralThumbBgLight,
    catGearFg = NeutralThumbFgLight
)

private val DarkAlynColors = AlynSemanticColors(
    accent = LeafAccentDark,
    accentText = LeafAccentTextDark,
    onAccent = LeafOnAccentDark,
    accentContainer = LeafContainerDark,
    onAccentContainer = LeafOnContainerDark,
    paid = PaidGreenDark,
    onPaid = OnPaidGreenDark,
    paidContainer = PaidContainerDark,
    onPaidContainer = OnPaidContainerDark,
    unpaid = UnpaidRedDark,
    onUnpaid = OnUnpaidRedDark,
    unpaidContainer = UnpaidContainerDark,
    onUnpaidContainer = OnUnpaidContainerDark,
    warning = WarningAmberDark,
    warningText = WarningTextDark,
    warningContainer = WarningContainerDark,
    onWarningContainer = OnWarningContainerDark,
    borrow = SlateTertiaryDark,
    borrowContainer = SlateTertiaryContainerDark,
    onBorrowContainer = SlateOnTertiaryContainerDark,
    heroGradientStart = HeroGradientStartDark,
    heroGradientEnd = HeroGradientEndDark,
    onHero = HeroOnDark,
    onHeroMuted = HeroOnMutedDark,
    heroChipSurface = HeroChipSurfaceDark,
    heroTrackSurface = HeroTrackSurfaceDark,
    chartPeak = ChartPeakGoldDark,
    catFeedsBg = NeutralThumbBgDark,
    catFeedsFg = NeutralThumbFgDark,
    catMedBg = NeutralThumbBgDark,
    catMedFg = NeutralThumbFgDark,
    catBioBg = NeutralThumbBgDark,
    catBioFg = NeutralThumbFgDark,
    catCareBg = NeutralThumbBgDark,
    catCareFg = NeutralThumbFgDark,
    catGearBg = NeutralThumbBgDark,
    catGearFg = NeutralThumbFgDark
)

val LocalAlynColors = staticCompositionLocalOf { LightAlynColors }
val LocalReducedMotion = staticCompositionLocalOf { false }

private val LightColorScheme = lightColorScheme(
    primary = SagePrimaryLight,
    onPrimary = SageOnPrimaryLight,
    primaryContainer = SagePrimaryContainerLight,
    onPrimaryContainer = SageOnPrimaryContainerLight,
    secondary = LeafAccentLight,
    onSecondary = LeafOnAccentLight,
    secondaryContainer = LeafContainerLight,
    onSecondaryContainer = LeafOnContainerLight,
    tertiary = SlateTertiaryLight,
    onTertiary = SlateOnTertiaryLight,
    tertiaryContainer = SlateTertiaryContainerLight,
    onTertiaryContainer = SlateOnTertiaryContainerLight,
    background = CanvasLight,
    onBackground = InkPrimaryLight,
    surface = SurfaceLowestLight,
    onSurface = InkPrimaryLight,
    surfaceVariant = SurfaceContainerLight,
    onSurfaceVariant = InkSecondaryLight,
    surfaceContainerLowest = SurfaceLowestLight,
    surfaceContainerLow = SurfaceLowLight,
    surfaceContainer = SurfaceContainerLight,
    surfaceContainerHigh = SurfaceContainerHighLight,
    surfaceContainerHighest = SurfaceContainerHighestLight,
    outline = OutlineLight,
    outlineVariant = OutlineVariantLight,
    error = UnpaidRedLight,
    onError = OnUnpaidRedLight,
    errorContainer = UnpaidContainerLight,
    onErrorContainer = OnUnpaidContainerLight,
    inverseSurface = InverseSurfaceLight,
    inverseOnSurface = InverseOnSurfaceLight,
    inversePrimary = InversePrimaryLight
)

private val DarkColorScheme = darkColorScheme(
    primary = SagePrimaryDark,
    onPrimary = SageOnPrimaryDark,
    primaryContainer = SagePrimaryContainerDark,
    onPrimaryContainer = SageOnPrimaryContainerDark,
    secondary = LeafAccentDark,
    onSecondary = LeafOnAccentDark,
    secondaryContainer = LeafContainerDark,
    onSecondaryContainer = LeafOnContainerDark,
    tertiary = SlateTertiaryDark,
    onTertiary = SlateOnTertiaryDark,
    tertiaryContainer = SlateTertiaryContainerDark,
    onTertiaryContainer = SlateOnTertiaryContainerDark,
    background = CanvasDark,
    onBackground = InkPrimaryDark,
    surface = SurfaceDark,
    onSurface = InkPrimaryDark,
    surfaceVariant = SurfaceContainerDark,
    onSurfaceVariant = InkSecondaryDark,
    surfaceContainerLowest = SurfaceLowestDark,
    surfaceContainerLow = SurfaceLowDark,
    surfaceContainer = SurfaceContainerDark,
    surfaceContainerHigh = SurfaceContainerHighDark,
    surfaceContainerHighest = SurfaceContainerHighestDark,
    outline = OutlineDark,
    outlineVariant = OutlineVariantDark,
    error = UnpaidRedDark,
    onError = OnUnpaidRedDark,
    errorContainer = UnpaidContainerDark,
    onErrorContainer = OnUnpaidContainerDark,
    inverseSurface = InverseSurfaceDark,
    inverseOnSurface = InverseOnSurfaceDark,
    inversePrimary = InversePrimaryDark
)

/** Convenience accessor matching MaterialTheme's ergonomics for extended tokens. */
object AlynTheme {
    val colors: AlynSemanticColors
        @Composable
        @ReadOnlyComposable
        get() = LocalAlynColors.current

    val spacing: AlynSpacing
        @Composable
        @ReadOnlyComposable
        get() = LocalAlynSpacing.current

    val windowInfo: AlynWindowInfo
        @Composable
        @ReadOnlyComposable
        get() = LocalAlynWindowInfo.current

    val reducedMotion: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalReducedMotion.current
}

/**
 * Root theme for Alyn's Poultry Supply POS ("White & Soft Green").
 * Defaults to airy white & soft sage-green Light mode for clean, calm counter legibility.
 */
@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = false,
    dynamicColor: Boolean = false,
    fontScale: AppFontScale = AppFontScale.NORMAL,
    windowInfo: AlynWindowInfo? = null,
    reducedMotion: Boolean? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val inInspection = LocalInspectionMode.current
    val baseDensity = LocalDensity.current
    val effectiveDensity = remember(baseDensity, fontScale) {
        // Clamp combined system + app font scaling so controls stay readable without clipping.
        val clamped = (baseDensity.fontScale * fontScale.scale).coerceIn(0.85f, 1.55f)
        Density(density = baseDensity.density, fontScale = clamped)
    }

    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }
    val extendedColors = if (darkTheme) DarkAlynColors else LightAlynColors
    val resolvedWindowInfo = windowInfo ?: run {
        val containerWidthPx = LocalWindowInfo.current.containerSize.width
        val widthDp = if (containerWidthPx > 0) with(baseDensity) { containerWidthPx.toDp().value.toInt() } else 360
        calculateWindowInfo(widthDp)
    }
    val resolvedReducedMotion = reducedMotion ?: remember(context, inInspection) {
        if (inInspection) false
        else runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }

    CompositionLocalProvider(
        LocalDensity provides effectiveDensity,
        LocalAlynColors provides extendedColors,
        LocalAlynSpacing provides AlynSpacing(),
        LocalAlynWindowInfo provides resolvedWindowInfo,
        LocalReducedMotion provides resolvedReducedMotion
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = AlynShapes,
            content = content
        )
    }
}
