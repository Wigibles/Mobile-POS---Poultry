package com.example.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CleanHands
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Egg
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Grain
import androidx.compose.material.icons.filled.Grass
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Scale
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Vaccines
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

// ── Edge-to-edge bottom bar padding passed down from AlynAppShell to scrollable lists & FABs ──
val LocalShellBottomPadding = compositionLocalOf { 0.dp }

// ── Shared visual & state primitives for Alyn's Poultry Supply POS ──

/** Emoji glyph for a product, matching its category and name. Retained for backwards compatibility
 *  and unit tests; UI cards render crisp themed vector badges via [AlynProductThumbnail]. */
fun productEmoji(name: String, category: String = ""): String {
    val lowerName = name.lowercase(Locale.ROOT)
    val lowerCat = category.lowercase(Locale.ROOT)
    val text = "$lowerName $lowerCat"

    val words = text.split(Regex("[^a-z0-9\\-]+")).filter { it.isNotEmpty() }.toSet()

    fun hasWord(word: String): Boolean = words.contains(word)

    fun hasAny(vararg keywords: String): Boolean = keywords.any { kw -> text.contains(kw) }

    return when {
        // ── 1. Injectables & Vaccines (💉) ──
        lowerCat in listOf("injectable", "injectables", "vaccine", "vaccines", "biologics") ||
        hasAny("injectable", "injection", "vaccine", "vial", "ampoule", "biologic", "bexan xp", "ncd", "gumboro", "coryza", "fowl pox") ||
        hasWord("inject") -> "💉"

        // ── 2. Shampoo, Soap, Hygiene & Parasiticides (🧼) ──
        lowerCat in listOf("shampoo", "soap", "hygiene", "grooming", "disinfectant", "disinfectants") ||
        hasAny("shampoo", "soap", "wash out", "zero mite", "disinfect", "hygiene", "cleaner") ||
        hasWord("wash") || hasWord("bath") || hasWord("mite") || hasWord("lice") -> "🧼"

        // ── 3. Powders & Water Solubles (🧪) ──
        lowerCat in listOf("powder", "powders", "premix", "water soluble", "soluble") ||
        hasAny("powder", "pwd", "soluble", "wsp", "dextrose", "electrolyte", "selectogen", "vetracin", "tylosin", "probiotic", "premix", "trisul", "amprol") ||
        hasWord("ws") || hasWord("mix") -> "🧪"

        // ── 4. Liquids, Syrups & Drops (💧) ──
        lowerCat in listOf("liquid", "liquids", "syrup", "drops", "drop", "oral solution") ||
        hasAny("liquid", "syrup", "drop", "dropper", "suspension", "solution", "tonic", "respigen", "cod liver oil") ||
        hasWord("oil") -> "💧"

        // ── 5. Specific Accessories Overrides (🪢, 🥊, 🔪, 🏷️, 🥣, 🪣, 📦, ⚖️) ──
        hasAny("cord", "tether", "leash", "tali", "tie cord") || hasWord("tie") || hasWord("rope") -> "🪢"
        hasAny("glove", "boxing", "sparring", "muzzle", "boots", "tari cover") -> "🥊"
        hasAny("tari", "gaff", "blade", "sheath", "slasher") || hasWord("knife") -> "🔪"
        hasAny("wing band", "leg band", "tag", "tags") || hasWord("band") || hasWord("ring") -> "🏷️"
        hasAny("feeder", "feeding tray") || hasWord("tray") || hasWord("plate") -> "🥣"
        hasAny("waterer", "drinker", "gallon", "nipple") || hasWord("cup") -> "🪣"
        hasAny("cage", "coop", "teepee", "crate", "scratch pen", "carrying box") || hasWord("net") || hasWord("trap") -> "📦"
        hasAny("scale", "timbangan") || hasWord("weigh") -> "⚖️"

        // ── 6. General Accessories Category (🧰) ──
        lowerCat.contains("access") || lowerCat.contains("equip") || lowerCat.contains("suppl") ||
        lowerCat.contains("tool") || lowerCat.contains("gear") || lowerCat.contains("hardware") -> "🧰"

        // ── 7. Capsules, Tablets & Pills (💊) ──
        lowerCat in listOf("capsule", "capsules", "tablet", "tablets", "pill", "pills", "medicine", "medicines", "supplements", "vitamins") ||
        hasAny("capsule", "tablet", "pill", "bolus", "b12", "b-12", "b50", "b-50", "calvix", "pollen", "doxylac", "amptyl", "astig", "voltar", "viminolak", "red gel", "promotor", "reload plus", "tricon", "multivitamin", "vitamin", "calcium", "dewormer", "vermex", "anthelmintic") ||
        hasWord("cap") || hasWord("caps") || hasWord("tab") || hasWord("tabs") -> "💊"

        // ── 8. Feeds, Grains & Seeds by Life Stage / Type ──
        hasAny("booster", "starter", "pre-starter", "baby chick", "sisiw") || hasWord("chick") -> "🐣"
        hasAny("grower", "broiler", "cockerel", "stag", "bullstag", "rooster", "manok") -> "🐓"
        hasAny("layer", "quail", "pugo") || hasWord("egg") || hasWord("eggs") -> "🥚"
        hasAny("conditioner", "conditioning", "derby", "champion", "energy", "maintenance", "ready to fight", "bullet") || hasWord("power") -> "⚡"
        hasAny("corn", "mais", "grits") -> "🌽"
        hasAny("sunflower", "seed", "seeds", "munggo") || hasWord("peas") || hasWord("bean") || hasWord("beans") -> "🌱"

        // ── 9. Default Feeds / Grains / General Fallback ──
        else -> "🌾"
    }
}

private enum class CategoryVisualGroup { FEEDS, MEDICINE, BIOLOGIC, CARE, GEAR }

private data class ProductCategoryVisual(
    val icon: ImageVector,
    val group: CategoryVisualGroup
)

private fun resolveProductVisual(name: String, category: String): ProductCategoryVisual {
    return when (productEmoji(name, category)) {
        "💉" -> ProductCategoryVisual(Icons.Default.Vaccines, CategoryVisualGroup.BIOLOGIC)
        "🧼" -> ProductCategoryVisual(Icons.Default.CleanHands, CategoryVisualGroup.CARE)
        "🧪" -> ProductCategoryVisual(Icons.Default.Science, CategoryVisualGroup.MEDICINE)
        "💧" -> ProductCategoryVisual(Icons.Default.WaterDrop, CategoryVisualGroup.CARE)
        "💊" -> ProductCategoryVisual(Icons.Default.Medication, CategoryVisualGroup.MEDICINE)
        "⚖️" -> ProductCategoryVisual(Icons.Default.Scale, CategoryVisualGroup.GEAR)
        "📦" -> ProductCategoryVisual(Icons.Default.Inventory2, CategoryVisualGroup.GEAR)
        "🪢", "🥊", "🔪", "🏷️", "🥣", "🪣", "🧰" ->
            ProductCategoryVisual(Icons.Default.Build, CategoryVisualGroup.GEAR)
        "🥚" -> ProductCategoryVisual(Icons.Default.Egg, CategoryVisualGroup.FEEDS)
        "⚡" -> ProductCategoryVisual(Icons.Default.Bolt, CategoryVisualGroup.FEEDS)
        "🌽" -> ProductCategoryVisual(Icons.Default.Grain, CategoryVisualGroup.FEEDS)
        "🌱" -> ProductCategoryVisual(Icons.Default.Grain, CategoryVisualGroup.FEEDS)
        else -> {
            val catLower = category.lowercase(Locale.ROOT)
            val icon = if (catLower.contains("grain") || catLower.contains("corn") || catLower.contains("seed")) {
                Icons.Default.Grain
            } else {
                Icons.Default.Grass
            }
            ProductCategoryVisual(icon, CategoryVisualGroup.FEEDS)
        }
    }
}

/** Exposes the clean category vector icon so circular category filters and thumbnails stay cohesive. */
fun resolveCategoryIcon(categoryName: String, productName: String = ""): ImageVector =
    resolveProductVisual(productName, categoryName).icon

/**
 * Clean studio product thumbnail: renders the actual product photo (via Coil AsyncImage)
 * when available, or a quiet monochrome vector icon on a soft neutral surface so real
 * product photos always stand out without neon/rainbow clutter.
 */
@Composable
fun AlynProductThumbnail(
    name: String,
    category: String,
    imageUri: String?,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.small,
    iconSize: Dp = 24.dp,
    containerColor: Color = AlynTheme.colors.catFeedsBg,
    iconTint: Color = AlynTheme.colors.catFeedsFg
) {
    val visual = resolveProductVisual(name, category)

    Box(
        modifier = modifier
            .clip(shape)
            .background(containerColor),
        contentAlignment = Alignment.Center
    ) {
        if (!imageUri.isNullOrBlank()) {
            val isCutout = remember(imageUri) { isLikelyCutoutImage(imageUri) }
            AsyncImage(
                model = imageUri,
                contentDescription = null,
                contentScale = if (isCutout) ContentScale.Fit else ContentScale.Crop,
                modifier = if (isCutout) Modifier.fillMaxSize().padding(4.dp) else Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = visual.icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(iconSize)
            )
        }
    }
}

/** True for image formats that typically carry alpha transparency (e.g. background-removed cutouts). */
private fun isLikelyCutoutImage(uri: String): Boolean {
    val clean = uri.trim().lowercase(Locale.ROOT).substringBefore('?').substringBefore('#')
    return clean.endsWith(".png") || clean.endsWith(".webp") ||
        clean.startsWith("data:image/png") || clean.startsWith("data:image/webp")
}

/**
 * Crisp two-tone price display matching the clean reference style: warm coral `₱` symbol
 * paired with bold charcoal numerals for instant cashier scannability.
 */
@Composable
fun AccentPesoText(
    amount: Double,
    formatter: NumberFormat,
    style: TextStyle,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    numeralColor: Color = MaterialTheme.colorScheme.onSurface,
    pesoColor: Color = AlynTheme.colors.accentText
) {
    val raw = if (compact) formatCompactPeso(formatter, amount) else formatPeso(formatter, amount)
    val digits = raw.removePrefix("₱").trim()
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "₱",
            style = style.copy(fontSize = style.fontSize * 0.85f),
            color = pesoColor,
            maxLines = 1
        )
        Spacer(Modifier.width(2.dp))
        Text(
            text = digits,
            style = style.tabularNumbers(),
            color = numeralColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Formats a peso amount, swapping the formatter's literal "PHP" prefix for the ₱ symbol. */
fun formatPeso(formatter: NumberFormat, amount: Double): String =
    formatter.format(amount).replace("PHP", "₱")

/** Compact peso format: "₱47" for whole pesos, "₱22.50" for centavos. */
fun formatCompactPeso(formatter: NumberFormat, amount: Double): String {
    val formatted = formatPeso(formatter, amount)
    return if (amount == amount.toLong().toDouble()) formatted.removeSuffix(".00") else formatted
}

/** Brand emblem used in Login, Splash/Loading, Dashboard header, and Tablet NavigationRail. */
@Composable
fun AlynBrandMark(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    iconSize: Dp = 22.dp,
    contentDescription: String? = null
) {
    Surface(
        modifier = modifier.size(size),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shadowElevation = 2.dp
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(id = R.drawable.ic_alyn_mark),
                contentDescription = contentDescription,
                modifier = Modifier.size(iconSize * 1.2f)
            )
        }
    }
}

/** Soft semantic status pill with an optional icon or status indicator dot (never color alone). */
@Composable
fun StatusPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    containerColor: Color = color.copy(alpha = 0.13f),
    showDot: Boolean = true,
    icon: ImageVector? = null,
    fontSize: TextUnit = 11.sp,
    maxLines: Int = 1
) {
    Row(
        modifier = modifier
            .clip(MaterialTheme.shapes.extraSmall)
            .background(containerColor)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(12.dp)
            )
            Spacer(Modifier.width(4.dp))
        } else if (showDot) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                color = color,
                fontSize = fontSize,
                fontWeight = FontWeight.Bold
            ),
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// ── Zero-subcomposition Modifier.Node press-scale indication (replaces legacy Modifier.composed) ──

private data class PressScaleIndication(
    val pressedScale: Float,
    val baseRipple: IndicationNodeFactory = ripple()
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        PressScaleIndicationNode(interactionSource, pressedScale, baseRipple)
}

private class PressScaleIndicationNode(
    private val interactionSource: InteractionSource,
    private val pressedScale: Float,
    baseRipple: IndicationNodeFactory
) : DelegatingNode(), DrawModifierNode, CompositionLocalConsumerModifierNode {

    private val rippleNode = delegate(baseRipple.create(interactionSource))
    private val scaleAnim = Animatable(1f)

    override fun onAttach() {
        coroutineScope.launch {
            interactionSource.interactions.collectLatest { interaction ->
                val reducedMotion = currentValueOf(LocalReducedMotion)
                when (interaction) {
                    is PressInteraction.Press -> {
                        if (!reducedMotion) {
                            scaleAnim.animateTo(
                                targetValue = pressedScale,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            )
                        }
                    }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        if (scaleAnim.value != 1f) {
                            scaleAnim.animateTo(
                                targetValue = 1f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val currentScale = scaleAnim.value
        if (currentScale == 1f) {
            drawContent()
        } else {
            scale(scaleX = currentScale, scaleY = currentScale, pivot = center) {
                this@draw.drawContent()
            }
        }
    }
}

/**
 * Draw-phase spring press-in scale feedback + Material 3 ripple via [IndicationNodeFactory].
 * Zero subcomposition (`Modifier.composed` eliminated), zero Composition recomposition on press,
 * and honors OS reduced-motion preferences.
 */
fun Modifier.pressScale(
    pressedScale: Float = 0.97f,
    enabled: Boolean = true,
    role: Role? = null,
    onClickLabel: String? = null,
    onClick: () -> Unit
): Modifier = this.clickable(
    interactionSource = null,
    indication = PressScaleIndication(pressedScale),
    enabled = enabled,
    role = role,
    onClickLabel = onClickLabel,
    onClick = onClick
)

/** Smooth animated numeric counter with tabular figures for hero KPIs (honors reduced motion). */
@Composable
fun AnimatedCounterText(
    value: Double,
    format: (Double) -> String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified
) {
    val reducedMotion = AlynTheme.reducedMotion
    val displayText = if (reducedMotion) {
        format(value)
    } else {
        val animated by animateFloatAsState(
            targetValue = value.toFloat(),
            animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing),
            label = "counter"
        )
        format(animated.toDouble())
    }
    Text(
        text = displayText,
        style = style.tabularNumbers(),
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

/** Consistent clean section header with optional count badge and ≥48dp action link. */
@Composable
fun AlynSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!badgeText.isNullOrBlank()) {
                Spacer(Modifier.width(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = CircleShape
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }
        if (actionLabel != null && onAction != null) {
            TextButton(
                onClick = onAction,
                modifier = Modifier.heightIn(min = AlynTheme.spacing.minTouchTarget),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = AlynTheme.colors.accentText
                )
            }
        }
    }
}

/** Accessible M3 segmented tab switch (strict ≥48dp touch height + TalkBack selectableGroup semantics). */
@Composable
fun AlynSegmentedTabs(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            labels.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = AlynTheme.spacing.minTouchTarget)
                        .clip(MaterialTheme.shapes.small)
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            onClick = { onSelect(index) }
                        ),
                    shape = MaterialTheme.shapes.small,
                    color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                    shadowElevation = if (selected) 1.dp else 0.dp
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/** Unified offline / pending-sync status banner with ≥48dp Sync action. */
@Composable
fun AlynSyncBanner(
    isOnline: Boolean,
    pendingCount: Int,
    isSyncing: Boolean,
    onSyncNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (isOnline && pendingCount <= 0) return

    val containerColor = if (!isOnline) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val contentColor = if (!isOnline) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    val accentColor = if (!isOnline) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = containerColor,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.25f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (!isOnline) Icons.Default.CloudOff else Icons.Default.Sync,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = when {
                    !isOnline && pendingCount > 0 ->
                        "Offline · $pendingCount record(s) queued locally for sync."
                    !isOnline ->
                        "Offline mode · Sales & expenses are saved locally."
                    isSyncing ->
                        "Syncing $pendingCount pending record(s)…"
                    else ->
                        "$pendingCount pending record(s) waiting to sync."
                },
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = contentColor,
                modifier = Modifier.weight(1f)
            )
            if (isOnline && pendingCount > 0 && !isSyncing) {
                TextButton(
                    onClick = onSyncNow,
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp)
                ) {
                    Text(
                        text = "Sync",
                        style = MaterialTheme.typography.labelLarge,
                        color = accentColor
                    )
                }
            }
        }
    }
}

/** Inline recoverable error banner with Retry action (≥48dp touch target). */
@Composable
fun AlynErrorBanner(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.3f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onRetry,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "Retry",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

/** Full-pane error state with Retry CTA for screens that failed initial load with no cache. */
@Composable
fun AlynErrorState(
    title: String,
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.widthIn(max = 360.dp)
        ) {
            Surface(
                modifier = Modifier.size(72.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.errorContainer
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(34.dp)
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(20.dp))
            Button(
                onClick = onRetry,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Try Again")
            }
        }
    }
}

/** Centered empty state with an icon badge, crisp copy, and optional primary action. */
@Composable
fun AlynEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.widthIn(max = 360.dp)
        ) {
            Surface(
                modifier = Modifier.size(76.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.size(36.dp)
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(20.dp))
                FilledTonalButton(
                    onClick = onAction,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}

/**
 * Draw-phase pulsing skeleton placeholder cards for initial cloud/cache load states.
 * Uses [Modifier.graphicsLayer] so pulse animation bypasses Composition & Layout entirely.
 */
@Composable
fun AlynLoadingState(
    modifier: Modifier = Modifier,
    message: String = "Loading shop data…",
    cardCount: Int = 4
) {
    val reducedMotion = AlynTheme.reducedMotion
    val pulseState = if (reducedMotion) {
        null
    } else {
        val transition = rememberInfiniteTransition(label = "skeleton")
        transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 0.9f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "skeletonAlpha"
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = AlynTheme.windowInfo.horizontalPadding, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        repeat(cardCount) { idx ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (idx == 0) 112.dp else 76.dp)
                    .graphicsLayer { alpha = pulseState?.value ?: 0.7f },
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {}
        }
    }
}

@Preview(name = "Design System — Light", showBackground = true)
@Composable
private fun AlynComponentsLightPreview() {
    MyApplicationTheme(darkTheme = false) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AlynSectionHeader(title = "Store Overview", badgeText = "12 items", actionLabel = "View all", onAction = {})
                AlynSegmentedTabs(labels = listOf("Employee Expenses", "Store Operational"), selectedIndex = 0, onSelect = {})
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AlynProductThumbnail(name = "Broiler Starter", category = "Feeds", imageUri = null, modifier = Modifier.size(44.dp))
                    AlynProductThumbnail(name = "B12 Capsule", category = "Medicine", imageUri = null, modifier = Modifier.size(44.dp))
                    AlynProductThumbnail(name = "Bexan XP", category = "Injectable", imageUri = null, modifier = Modifier.size(44.dp))
                    AlynProductThumbnail(name = "Zero Mite", category = "Shampoo", imageUri = null, modifier = Modifier.size(44.dp))
                    AlynProductThumbnail(name = "Plastic Feeder", category = "Accessories", imageUri = null, modifier = Modifier.size(44.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusPill(text = "PAID", color = AlynTheme.colors.paid, containerColor = AlynTheme.colors.paidContainer)
                    StatusPill(text = "UNPAID", color = AlynTheme.colors.unpaid, containerColor = AlynTheme.colors.unpaidContainer)
                    StatusPill(text = "LOW STOCK", color = AlynTheme.colors.warningText, containerColor = AlynTheme.colors.warningContainer)
                }
                AlynSyncBanner(isOnline = false, pendingCount = 2, isSyncing = false, onSyncNow = {})
                AlynErrorBanner(message = "Couldn't reach Supabase.", onRetry = {})
            }
        }
    }
}

@Preview(name = "Design System — Dark", showBackground = true)
@Composable
private fun AlynComponentsDarkPreview() {
    MyApplicationTheme(darkTheme = true) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AlynSectionHeader(title = "Store Overview", badgeText = "12 items", actionLabel = "View all", onAction = {})
                AlynSegmentedTabs(labels = listOf("Employee Expenses", "Store Operational"), selectedIndex = 1, onSelect = {})
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusPill(text = "PAID", color = AlynTheme.colors.paid, containerColor = AlynTheme.colors.paidContainer)
                    StatusPill(text = "UNPAID", color = AlynTheme.colors.unpaid, containerColor = AlynTheme.colors.unpaidContainer)
                    StatusPill(text = "LOW STOCK", color = AlynTheme.colors.warningText, containerColor = AlynTheme.colors.warningContainer)
                }
                AlynErrorBanner(message = "Couldn't reach Supabase.", onRetry = {})
            }
        }
    }
}
