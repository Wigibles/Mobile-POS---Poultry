package com.example.ui.theme

import androidx.compose.ui.graphics.Color

// ── Alyn's Poultry Supply — "White & Soft Green" Palette ──
// Clean, calm retail palette: pure white cards, airy sage-tinted off-white canvas,
// grounded soft forest-sage primary controls, and gentle leaf-green accents.
// Semantic error/unpaid stays muted terracotta-red so debts and stock warnings
// remain unmistakably distinct from positive green actions.
// Zero raw hex values belong outside ui/theme.

// Brand Primary — Grounded Soft Forest / Sage Green (Light)
internal val SagePrimaryLight = Color(0xFF2D6A4F)             // 6.39:1 on white
internal val SageOnPrimaryLight = Color(0xFFFFFFFF)
internal val SagePrimaryContainerLight = Color(0xFFE4F0E9)    // Soft pastel sage wash
internal val SageOnPrimaryContainerLight = Color(0xFF163B2A)  // 10.6:1 on container

// Secondary Accent — Soft Leaf Sage (Light)
internal val LeafAccentLight = Color(0xFF3E8260)              // 4.65:1 w/ white (bubbles, badges, buttons)
internal val LeafAccentTextLight = Color(0xFF2B6B4D)          // 6.32:1 on white (WCAG AA text & ₱ symbol)
internal val LeafOnAccentLight = Color(0xFFFFFFFF)
internal val LeafContainerLight = Color(0xFFE8F3EC)           // Soft green banner/chip tint
internal val LeafOnContainerLight = Color(0xFF19412E)         // 10.1:1 on container

// Tertiary — Quiet Cool Slate (Borrows)
internal val SlateTertiaryLight = Color(0xFF46535E)           // 7.90:1 on white
internal val SlateOnTertiaryLight = Color(0xFFFFFFFF)
internal val SlateTertiaryContainerLight = Color(0xFFEEF1F3)
internal val SlateOnTertiaryContainerLight = Color(0xFF212930)

// White & Soft Sage Neutrals (Light)
internal val CanvasLight = Color(0xFFF5F7F5)                  // Airy sage-tinted off-white canvas
internal val SurfaceLowestLight = Color(0xFFFFFFFF)           // Pure white cards & sheets
internal val SurfaceLowLight = Color(0xFFFAFBF9)              // Subtle elevated card tint
internal val SurfaceContainerLight = Color(0xFFECF1ED)        // Search pill, icon wells, tab tracks
internal val SurfaceContainerHighLight = Color(0xFFE2E9E3)    // Pressed / hairline tracks
internal val SurfaceContainerHighestLight = Color(0xFFD6E0D8)
internal val InkPrimaryLight = Color(0xFF18231D)              // 16.2:1 on white, 15.0:1 on canvas
internal val InkSecondaryLight = Color(0xFF506057)            // 6.66:1 on white (senior-readable)
internal val OutlineLight = Color(0xFFC3CEC5)
internal val OutlineVariantLight = Color(0xFFDEE5DF)
internal val InverseSurfaceLight = Color(0xFF1E3228)
internal val InverseOnSurfaceLight = Color(0xFFF5F7F5)
internal val InversePrimaryLight = Color(0xFF8CD0AC)

// Calm Status Accents (Light — clearly distinct from green brand primary)
internal val PaidGreenLight = Color(0xFF1C6B49)               // 6.46:1 on white
internal val OnPaidGreenLight = Color(0xFFFFFFFF)
internal val PaidContainerLight = Color(0xFFE4F4EC)
internal val OnPaidContainerLight = Color(0xFF12452E)

internal val UnpaidRedLight = Color(0xFFB84030)               // 5.51:1 on white (muted terracotta-red)
internal val OnUnpaidRedLight = Color(0xFFFFFFFF)
internal val UnpaidContainerLight = Color(0xFFFCECE9)
internal val OnUnpaidContainerLight = Color(0xFF641D14)

internal val WarningAmberLight = Color(0xFFC98212)
internal val WarningTextLight = Color(0xFF8E5A0B)             // 5.81:1 on white
internal val WarningContainerLight = Color(0xFFFCF3E3)
internal val OnWarningContainerLight = Color(0xFF4B2E03)

// Soft Deep Sage Hero Surface (Dashboard hero, Cash Log hero, Variant Picker curved header)
internal val HeroGradientStartLight = Color(0xFF244F3B)       // 9.31:1 w/ white
internal val HeroGradientEndLight = Color(0xFF33664E)         // 6.66:1 w/ white
internal val HeroOnLight = Color(0xFFFFFFFF)
internal val HeroOnMutedLight = Color(0xFFD7EAE0)             // 7.42:1 on hero start
internal val HeroChipSurfaceLight = Color(0x26FFFFFF)         // Subtle frosted chip
internal val HeroTrackSurfaceLight = Color(0x33FFFFFF)
internal val ChartPeakGoldLight = Color(0xFF8CD0AC)           // Soft mint peak highlight

// Quiet Soft-Sage Thumbnail Wells (lets real product photos stand out cleanly)
internal val NeutralThumbBgLight = Color(0xFFECF2EE)
internal val NeutralThumbFgLight = Color(0xFF3E5448)          // 7.21:1 on thumb bg

// ── Dark Mode — Pine-Charcoal Canvas & Soft Mint-Sage Primary ──
internal val SagePrimaryDark = Color(0xFF8CD0AC)              // 8.50:1 w/ dark onPrimary
internal val SageOnPrimaryDark = Color(0xFF0E2B1C)
internal val SagePrimaryContainerDark = Color(0xFF1F4230)
internal val SageOnPrimaryContainerDark = Color(0xFFD2EFE0)

internal val LeafAccentDark = Color(0xFF7CC49E)
internal val LeafAccentTextDark = Color(0xFF9AD9B7)
internal val LeafOnAccentDark = Color(0xFF0F2D1D)
internal val LeafContainerDark = Color(0xFF1B3A2A)
internal val LeafOnContainerDark = Color(0xFFCDEEE0)

internal val SlateTertiaryDark = Color(0xFFB3C0C8)
internal val SlateOnTertiaryDark = Color(0xFF1F282E)
internal val SlateTertiaryContainerDark = Color(0xFF2A343B)
internal val SlateOnTertiaryContainerDark = Color(0xFFE0E8EC)

internal val CanvasDark = Color(0xFF101512)
internal val SurfaceLowestDark = Color(0xFF0B0F0D)
internal val SurfaceLowDark = Color(0xFF141B17)
internal val SurfaceDark = Color(0xFF171E1A)
internal val SurfaceContainerDark = Color(0xFF1F2823)
internal val SurfaceContainerHighDark = Color(0xFF28332C)
internal val SurfaceContainerHighestDark = Color(0xFF323F37)
internal val InkPrimaryDark = Color(0xFFEEF3EF)
internal val InkSecondaryDark = Color(0xFFA5B5AC)
internal val OutlineDark = Color(0xFF425048)
internal val OutlineVariantDark = Color(0xFF2A352E)
internal val InverseSurfaceDark = Color(0xFFEEF3EF)
internal val InverseOnSurfaceDark = Color(0xFF18231D)
internal val InversePrimaryDark = Color(0xFF2D6A4F)

internal val PaidGreenDark = Color(0xFF78D4A4)
internal val OnPaidGreenDark = Color(0xFF0A301D)
internal val PaidContainerDark = Color(0xFF173D2A)
internal val OnPaidContainerDark = Color(0xFFC9F2DA)

internal val UnpaidRedDark = Color(0xFFF29688)
internal val OnUnpaidRedDark = Color(0xFF4A150E)
internal val UnpaidContainerDark = Color(0xFF46201A)
internal val OnUnpaidContainerDark = Color(0xFFFFDDD7)

internal val WarningAmberDark = Color(0xFFF0C26C)
internal val WarningTextDark = Color(0xFFF6CE81)
internal val WarningContainerDark = Color(0xFF44310F)
internal val OnWarningContainerDark = Color(0xFFFFE8BF)

internal val HeroGradientStartDark = Color(0xFF1B2B23)
internal val HeroGradientEndDark = Color(0xFF243A2F)
internal val HeroOnDark = Color(0xFFEFF6F2)
internal val HeroOnMutedDark = Color(0xFFBED3C7)
internal val HeroChipSurfaceDark = Color(0x22FFFFFF)
internal val HeroTrackSurfaceDark = Color(0x2EFFFFFF)
internal val ChartPeakGoldDark = Color(0xFF8CD0AC)

internal val NeutralThumbBgDark = Color(0xFF222C26)
internal val NeutralThumbFgDark = Color(0xFFA9C2B4)
