package com.example

import android.os.Build
import android.os.Bundle
import androidx.annotation.StringRes
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.AuthState
import com.example.data.Role
import com.example.data.SupabaseConfig
import com.example.data.SupabasePOSRepository
import com.example.data.ThemePreferences
import com.example.ui.components.UpdatePromptDialog
import com.example.ui.screens.CashLogScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.InventoryScreen
import com.example.ui.screens.LoginScreen
import com.example.ui.screens.POSScreen
import com.example.ui.screens.TransactionsScreen
import com.example.ui.theme.AlynBrandMark
import com.example.ui.theme.AlynTheme
import com.example.ui.theme.LocalShellBottomPadding
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.AppFontScale
import com.example.ui.theme.ThemeMode
import com.example.ui.theme.calculateWindowInfo
import com.example.viewmodel.POSViewModel
import com.example.viewmodel.POSViewModelFactory
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySystemBarStyle(darkTheme = false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Prevents Android from adding a translucent grey scrim behind the custom NavigationBar.
            window.isNavigationBarContrastEnforced = false
        }

        if (!SupabaseConfig.isConfigured) {
            setContent {
                MyApplicationTheme(darkTheme = false) {
                    SupabaseSetupScreen()
                }
            }
            return
        }

        // 1. Initialize the Supabase repository (PostgREST + Realtime + Auth)
        val repository = SupabasePOSRepository(applicationContext)
        val themePreferences = ThemePreferences(applicationContext)

        // Configure Google Sheets sync — paste your deployed Google Apps Script web app URL here.
        // Leave blank to disable sheet sync. See sheets-sync.gs for deployment instructions.
        repository.sheetSyncManager.sheetWebAppUrl = "https://script.google.com/macros/s/AKfycbziH2otpVqq9HoZW3UePz9ZjiHXP-IWUW9vzpr7_SQWTgYbyi_gfYlCoFOM3eDjS_9C/exec"

        // 2. ViewModel (Supabase Auth email/password + staff profile)
        val viewModel: POSViewModel by viewModels {
            POSViewModelFactory(repository)
        }

        setContent {
            val themeMode by themePreferences.themeMode.collectAsStateWithLifecycle(initialValue = ThemeMode.LIGHT)
            val fontScale by themePreferences.fontScale.collectAsStateWithLifecycle(initialValue = AppFontScale.NORMAL)
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (themeMode) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
                ThemeMode.SYSTEM -> systemDark
            }
            val scope = rememberCoroutineScope()

            DisposableEffect(darkTheme) {
                applySystemBarStyle(darkTheme = darkTheme)
                onDispose {}
            }

            MyApplicationTheme(darkTheme = darkTheme, fontScale = fontScale) {
                val currentScreen by viewModel.currentScreen.collectAsStateWithLifecycle()
                val cartItems by viewModel.cartItems.collectAsStateWithLifecycle()
                val authState by viewModel.authState.collectAsStateWithLifecycle()
                val availableRelease by viewModel.availableRelease.collectAsStateWithLifecycle()
                val showUpdateDialog by viewModel.showUpdateDialog.collectAsStateWithLifecycle()
                val updateState by viewModel.updateState.collectAsStateWithLifecycle()
                val pendingSyncCount by viewModel.pendingSyncCount.collectAsStateWithLifecycle()

                var showExitWithCartDialog by remember { mutableStateOf(false) }

                val snackbarHostState = remember { SnackbarHostState() }
                LaunchedEffect(Unit) {
                    viewModel.userMessages.collect { message ->
                        snackbarHostState.showSnackbar(
                            message = message,
                            duration = SnackbarDuration.Short
                        )
                    }
                }

                val cartBadgeLabel = remember(cartItems) {
                    if (cartItems.isEmpty()) null
                    else {
                        val total = cartItems.sumOf { it.quantity }
                        if (total == total.toLong().toDouble()) "${total.toLong()}"
                        else String.format(Locale.US, "%.1f", total)
                    }
                }

                // Predictable back navigation: secondary tabs return to Home;
                // on Home with an active POS cart, confirm before exiting the app.
                BackHandler(
                    enabled = authState is AuthState.SignedIn &&
                        (currentScreen != "HOME" || cartItems.isNotEmpty())
                ) {
                    if (currentScreen != "HOME") {
                        viewModel.navigateTo("HOME")
                    } else if (cartItems.isNotEmpty()) {
                        showExitWithCartDialog = true
                    }
                }

                when (val auth = authState) {
                    AuthState.Loading -> {
                        AlynSessionLoadingScreen()
                    }

                    AuthState.SignedOut -> {
                        LoginScreen(viewModel = viewModel, modifier = Modifier.fillMaxSize())
                    }

                    is AuthState.SignedIn -> {
                        val isAdmin = auth.role == Role.ADMIN
                        AlynAppShell(
                            currentScreen = currentScreen,
                            isAdmin = isAdmin,
                            cartBadgeLabel = cartBadgeLabel,
                            snackbarHostState = snackbarHostState,
                            onNavigate = { viewModel.navigateTo(it) }
                        ) { contentModifier ->
                            Crossfade(
                                targetState = currentScreen,
                                animationSpec = tween(if (AlynTheme.reducedMotion) 0 else 200),
                                label = "screen_transition",
                                modifier = contentModifier
                            ) { screen ->
                                when (screen) {
                                    "HOME" -> DashboardScreen(
                                        viewModel = viewModel,
                                        onEnterPOS = { viewModel.navigateTo("POS") },
                                        themeMode = themeMode,
                                        onThemeModeChange = { newMode ->
                                            scope.launch { themePreferences.setThemeMode(newMode) }
                                        },
                                        fontScale = fontScale,
                                        onFontScaleChange = { newScale ->
                                            scope.launch { themePreferences.setFontScale(newScale) }
                                        }
                                    )
                                    "POS" -> POSScreen(
                                        viewModel = viewModel
                                    )
                                    "TRANSACTIONS" -> TransactionsScreen(
                                        viewModel = viewModel
                                    )
                                    "CASH_LOG" -> CashLogScreen(
                                        viewModel = viewModel
                                    )
                                    "INVENTORY" -> if (isAdmin) {
                                        InventoryScreen(viewModel = viewModel)
                                    } else {
                                        // Defense-in-depth: redirect cashiers away from admin-only inventory.
                                        LaunchedEffect(Unit) { viewModel.navigateTo("HOME") }
                                    }
                                }
                            }
                        }

                        if (showExitWithCartDialog) {
                            AlertDialog(
                                onDismissRequest = { showExitWithCartDialog = false },
                                containerColor = MaterialTheme.colorScheme.surface,
                                shape = MaterialTheme.shapes.large,
                                title = { Text("Exit with active cart?", style = MaterialTheme.typography.titleLarge) },
                                text = {
                                    Text(
                                        "You still have ${cartBadgeLabel ?: cartItems.size} item(s) in your POS cart. Leave anyway?",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                },
                                confirmButton = {
                                    Button(
                                        onClick = {
                                            showExitWithCartDialog = false
                                            finish()
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.error,
                                            contentColor = MaterialTheme.colorScheme.onError
                                        ),
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) { Text("Exit App") }
                                },
                                dismissButton = {
                                    TextButton(
                                        onClick = { showExitWithCartDialog = false },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) { Text("Stay") }
                                }
                            )
                        }

                        val release = availableRelease
                        if (showUpdateDialog && release != null) {
                            UpdatePromptDialog(
                                release = release,
                                updateState = updateState,
                                pendingSyncCount = pendingSyncCount,
                                onUpdateNow = { viewModel.startAppUpdate() },
                                onSyncFirst = { viewModel.syncNow() },
                                onOpenPermissionSettings = {
                                    startActivity(viewModel.getInstallPermissionIntent())
                                },
                                onInstallReady = { viewModel.installDownloadedApk() },
                                onDismiss = { viewModel.dismissUpdateDialog() }
                            )
                        }
                    }
                }
            }
        }
    }

    private fun applySystemBarStyle(darkTheme: Boolean) {
        val barStyle = if (darkTheme) {
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        }
        enableEdgeToEdge(
            statusBarStyle = barStyle,
            navigationBarStyle = barStyle
        )
    }
}

@Immutable
private data class NavDestination(
    val route: String,
    @param:StringRes val labelRes: Int,
    val contentDescription: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val adminOnly: Boolean = false
)

private val AllDestinations = listOf(
    NavDestination("HOME", R.string.nav_home, "Home", Icons.Filled.Home, Icons.Outlined.Home),
    NavDestination("POS", R.string.nav_pos, "POS Mode", Icons.Filled.ShoppingCart, Icons.Outlined.ShoppingCart),
    NavDestination(
        "TRANSACTIONS",
        R.string.nav_history,
        "Transaction History",
        Icons.AutoMirrored.Filled.ReceiptLong,
        Icons.AutoMirrored.Outlined.ReceiptLong
    ),
    NavDestination(
        "CASH_LOG",
        R.string.nav_expenses,
        "Expenses and Operations",
        Icons.Filled.AccountBalanceWallet,
        Icons.Outlined.AccountBalanceWallet
    ),
    NavDestination("INVENTORY", R.string.nav_inventory, "Inventory", Icons.Filled.Inventory2, Icons.Outlined.Inventory2, adminOnly = true)
)

/**
 * Adaptive edge-to-edge root navigation shell:
 * - Compact (<600dp): Thumb-zone Material 3 NavigationBar with tonal surface separation; forwards
 *   bottom bar padding via [LocalShellBottomPadding] so scrollable lists flow behind system chrome.
 * - Medium / Expanded (>=600dp): Scrollable left NavigationRail with brand mark so tablets
 *   maximize workspace height without clipping on short landscape screens.
 */
@Composable
fun AlynAppShell(
    currentScreen: String,
    isAdmin: Boolean,
    cartBadgeLabel: String?,
    snackbarHostState: SnackbarHostState,
    onNavigate: (String) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (Modifier) -> Unit
) {
    val destinations = remember(isAdmin) {
        AllDestinations.filter { !it.adminOnly || isAdmin }
    }
    val useRail = AlynTheme.windowInfo.isMediumOrLarger

    if (useRail) {
        Scaffold(
            modifier = modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.navigationBarsPadding()
                )
            },
            contentWindowInsets = WindowInsets(0, 0, 0, 0)
        ) { innerPadding ->
            val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    windowInsets = WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Vertical + WindowInsetsSides.Start
                    ),
                    header = {
                        Spacer(Modifier.height(8.dp))
                        AlynBrandMark(size = 44.dp, iconSize = 22.dp)
                        Spacer(Modifier.height(12.dp))
                    },
                    modifier = Modifier.testTag("bottom_nav")
                ) {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        destinations.forEach { dest ->
                            val selected = currentScreen == dest.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { onNavigate(dest.route) },
                                label = {
                                    Text(
                                        text = stringResource(dest.labelRes),
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                icon = {
                                    NavDestinationIcon(
                                        destination = dest,
                                        selected = selected,
                                        cartBadgeLabel = if (dest.route == "POS") cartBadgeLabel else null
                                    )
                                },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            )
                        }
                    }
                }

                VerticalDivider(
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant
                )

                CompositionLocalProvider(LocalShellBottomPadding provides navBarBottom) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(
                                    WindowInsetsSides.Top + WindowInsetsSides.End
                                )
                            )
                    ) {
                        content(Modifier.fillMaxSize())
                    }
                }
            }
        }
    } else {
        Scaffold(
            modifier = modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets.safeDrawing.only(
                WindowInsetsSides.Top + WindowInsetsSides.Horizontal
            ),
            bottomBar = {
                Column(modifier = Modifier.testTag("bottom_nav")) {
                    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        tonalElevation = 0.dp,
                        windowInsets = NavigationBarDefaults.windowInsets
                    ) {
                        destinations.forEach { dest ->
                            val selected = currentScreen == dest.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { onNavigate(dest.route) },
                                label = {
                                    Text(
                                        text = stringResource(dest.labelRes),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                icon = {
                                    NavDestinationIcon(
                                        destination = dest,
                                        selected = selected,
                                        cartBadgeLabel = if (dest.route == "POS") cartBadgeLabel else null
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            val bottomInset = innerPadding.calculateBottomPadding()
            CompositionLocalProvider(LocalShellBottomPadding provides bottomInset) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            top = innerPadding.calculateTopPadding(),
                            start = innerPadding.calculateStartPadding(androidx.compose.ui.platform.LocalLayoutDirection.current),
                            end = innerPadding.calculateEndPadding(androidx.compose.ui.platform.LocalLayoutDirection.current)
                        )
                        .consumeWindowInsets(
                            PaddingValues(
                                top = innerPadding.calculateTopPadding(),
                                bottom = bottomInset
                            )
                        )
                ) {
                    content(Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable
private fun NavDestinationIcon(
    destination: NavDestination,
    selected: Boolean,
    cartBadgeLabel: String?
) {
    val icon = if (selected) destination.selectedIcon else destination.unselectedIcon
    if (cartBadgeLabel != null) {
        BadgedBox(
            modifier = Modifier.semantics(mergeDescendants = true) {
                contentDescription = "$cartBadgeLabel items in cart"
            },
            badge = {
                Badge(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ) {
                    Text(cartBadgeLabel)
                }
            }
        ) {
            Icon(imageVector = icon, contentDescription = null)
        }
    } else {
        // Decorative beside visible label — avoids duplicate TalkBack announcements.
        Icon(imageVector = icon, contentDescription = null)
    }
}

@Composable
private fun AlynSessionLoadingScreen() {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            AlynBrandMark(size = 72.dp, iconSize = 36.dp)
            Spacer(Modifier.height(20.dp))
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(Modifier.height(12.dp))
            CircularProgressIndicator(
                modifier = Modifier.size(28.dp),
                strokeWidth = 3.dp,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.session_restoring),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Shown instead of the login screen until `.env` has a real Supabase URL + publishable key. */
@Composable
private fun SupabaseSetupScreen() {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Card(
                modifier = Modifier.widthIn(max = 460.dp),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    AlynBrandMark(size = 56.dp, iconSize = 28.dp)
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "Supabase isn't configured",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Copy .env.example to .env in the project root and set SUPABASE_URL and " +
                            "SUPABASE_ANON_KEY to your project's URL and publishable key. " +
                            "Then rebuild the app. See SUPABASE_SETUP.md for full setup steps.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Preview(name = "App Shell — Phone Light", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun AlynAppShellPhonePreview() {
    MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(390)) {
        AlynAppShell(
            currentScreen = "POS",
            isAdmin = true,
            cartBadgeLabel = "3",
            snackbarHostState = remember { SnackbarHostState() },
            onNavigate = {}
        ) { mod ->
            Box(mod, contentAlignment = Alignment.Center) {
                Text("POS Content", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Preview(name = "App Shell — Tablet Rail Light", showBackground = true, widthDp = 960, heightDp = 640)
@Composable
private fun AlynAppShellTabletPreview() {
    MyApplicationTheme(darkTheme = false, windowInfo = calculateWindowInfo(960)) {
        AlynAppShell(
            currentScreen = "HOME",
            isAdmin = true,
            cartBadgeLabel = "2.5",
            snackbarHostState = remember { SnackbarHostState() },
            onNavigate = {}
        ) { mod ->
            Box(mod, contentAlignment = Alignment.Center) {
                Text("Dashboard Two-Pane Content", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Preview(name = "App Shell — Phone Dark", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun AlynAppShellDarkPreview() {
    MyApplicationTheme(darkTheme = true, windowInfo = calculateWindowInfo(390)) {
        AlynAppShell(
            currentScreen = "HOME",
            isAdmin = false,
            cartBadgeLabel = null,
            snackbarHostState = remember { SnackbarHostState() },
            onNavigate = {}
        ) { mod ->
            Box(mod, contentAlignment = Alignment.Center) {
                Text("Cashier Home", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
