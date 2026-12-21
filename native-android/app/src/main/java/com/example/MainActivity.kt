package com.example

import com.example.ui.screens.FirstRunGuideHost
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Laptop
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Laptop
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.example.R
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.ui.AssetViewModel
import com.example.ui.components.PrimaryNavigationLayout
import com.example.ui.components.TrackoraNavigationRail
import com.example.ui.components.primaryNavigationLayout
import com.example.ui.screens.AddEditAssetScreen
import com.example.ui.screens.AssetDetailScreen
import com.example.ui.screens.AssetListScreen
import com.example.ui.screens.AuditsScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.PeopleScreen
import com.example.ui.screens.CustodyScreen
import com.example.ui.screens.LocationsScreen
import com.example.ui.screens.RepairsScreen
import com.example.ui.screens.LicensesScreen
import com.example.ui.screens.ReservationsScreen
import com.example.ui.screens.LoansScreen
import com.example.ui.screens.ConsumablesScreen
import com.example.ui.screens.RemindersScreen
import com.example.ui.screens.DataTransferScreen
import com.example.ui.screens.BackupSection
import com.example.data.ReminderKind
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.ThemeMode
import com.example.ui.theme.TrackoraDarkBg
import com.example.ui.update.PlayUpdateReminder

const val ROUTE_HOME = "home"
const val ROUTE_ASSETS = "assets"
const val ROUTE_SETTINGS = "settings"
const val ROUTE_AUDITS = "audits"
const val ROUTE_PEOPLE = "people"
const val ROUTE_CUSTODY = "custody"
const val ROUTE_LOCATIONS = "locations"
const val ROUTE_REPAIRS = "repairs"
const val ROUTE_LICENSES = "licenses"
const val ROUTE_RESERVATIONS = "reservations"
const val ROUTE_LOANS = "loans"
const val ROUTE_CONSUMABLES = "consumables"
const val ROUTE_REMINDERS = "reminders"
const val ROUTE_DATA = "data"
const val ROUTE_PLANS = "plans"
const val ROUTE_ADD_ASSET = "add_edit_asset"
const val ROUTE_EDIT_ASSET = "add_edit_asset?assetId={assetId}"
const val ROUTE_ASSET_DETAIL = "asset_detail/{assetId}"

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        // Android 13+ supplies the app locale directly; only older versions need a wrapper.
        super.attachBaseContext(
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) newBase
            else com.example.ui.AppLanguage.wrap(newBase)
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.example.ui.AppLanguage.migrateLegacyChoice(this)
        enableEdgeToEdge()
        val preferences = getSharedPreferences("trackora2_appearance", MODE_PRIVATE)
        setContent {
            var mode by remember { mutableStateOf(ThemeMode.fromPreference(preferences.getString("theme", null))) }
            val dark = mode.isDark(isSystemInDarkTheme())
            SideEffect {
                val bars = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            var dynamicColor by remember { mutableStateOf(preferences.getBoolean("dynamic_color", false)) }
            MyApplicationTheme(darkTheme = dark, dynamicColor = dynamicColor) {
                TrackoraApp(themeMode = mode, onThemeModeChange = {
                    mode = it
                    preferences.edit().putString("theme", it.name).apply()
                }, dynamicColor = dynamicColor, onDynamicColorChange = {
                    dynamicColor = it
                    preferences.edit().putBoolean("dynamic_color", it).apply()
                })
                PlayUpdateReminder()
            }
        }
    }
}

@Composable
fun TrackoraApp(
    viewModel: AssetViewModel = viewModel(factory = AssetViewModel.provideFactory(LocalContext.current)),
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    onThemeModeChange: (ThemeMode) -> Unit = {},
    dynamicColor: Boolean = false,
    onDynamicColorChange: (Boolean) -> Unit = {}
) {
    val state by viewModel.inventoryState.collectAsStateWithLifecycle()
    key(state.scope.id, state.generation) {
        val navController = rememberNavController()
        FirstRunGuideHost()
        // One-shot request lives only in the currently open workspace/generation.
        var requestScan by remember { mutableStateOf(false) }
        val navBackStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = navBackStackEntry?.destination?.route

        val showPrimaryNavigation = currentRoute == ROUTE_HOME ||
            currentRoute == ROUTE_ASSETS ||
            currentRoute == ROUTE_AUDITS ||
            currentRoute == ROUTE_SETTINGS

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val navigationLayout = primaryNavigationLayout(maxWidth.value)
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (showPrimaryNavigation && navigationLayout == PrimaryNavigationLayout.BOTTOM_BAR) {
                NavigationBar(
                    containerColor = if (MaterialTheme.colorScheme.background == TrackoraDarkBg) Color(0xFF171A21) else Color.White,
                    modifier = Modifier.testTag("bottom_navigation")
                ) {
                    val tabColors = NavigationBarItemDefaults.colors(
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val homeSelected = currentRoute == ROUTE_HOME
                    NavigationBarItem(
                        icon = {
                            Icon(
                                imageVector = if (homeSelected) Icons.Filled.Home else Icons.Outlined.Home,
                                contentDescription = null
                            )
                        },
                        label = { Text(stringResource(R.string.nav_home)) },
                        selected = homeSelected,
                        onClick = {
                            navController.navigate(ROUTE_HOME) {
                                popUpTo(ROUTE_HOME) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        colors = tabColors,
                        modifier = Modifier.testTag("nav_home")
                    )

                    val assetsSelected = currentRoute == ROUTE_ASSETS
                    NavigationBarItem(
                        icon = {
                            Icon(
                                imageVector = if (assetsSelected) Icons.Filled.Laptop else Icons.Outlined.Laptop,
                                contentDescription = null
                            )
                        },
                        label = { Text(stringResource(R.string.nav_assets)) },
                        selected = assetsSelected,
                        onClick = {
                            navController.navigate(ROUTE_ASSETS) {
                                popUpTo(ROUTE_HOME) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        colors = tabColors,
                        modifier = Modifier.testTag("nav_assets")
                    )

                    val auditsSelected = currentRoute == ROUTE_AUDITS
                    NavigationBarItem(
                        icon = { Icon(if (auditsSelected) Icons.AutoMirrored.Filled.FactCheck else Icons.AutoMirrored.Outlined.FactCheck, contentDescription = null) },
                        label = { Text(stringResource(R.string.nav_audits)) },
                        selected = auditsSelected,
                        onClick = {
                            navController.navigate(ROUTE_AUDITS) {
                                popUpTo(ROUTE_HOME) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        colors = tabColors,
                        modifier = Modifier.testTag("nav_audits")
                    )

                    val settingsSelected = currentRoute == ROUTE_SETTINGS
                    NavigationBarItem(
                        icon = {
                            Icon(
                                imageVector = if (settingsSelected) Icons.Filled.GridView else Icons.Outlined.GridView,
                                contentDescription = null
                            )
                        },
                        label = { Text(stringResource(R.string.nav_settings)) },
                        selected = settingsSelected,
                        onClick = {
                            navController.navigate(ROUTE_SETTINGS) {
                                popUpTo(ROUTE_HOME) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        colors = tabColors,
                        modifier = Modifier.testTag("nav_settings")
                    )
                }
            }
        }
    ) { innerPadding ->
        Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
        if (showPrimaryNavigation && navigationLayout != PrimaryNavigationLayout.BOTTOM_BAR) {
            TrackoraNavigationRail(
                layout = navigationLayout,
                currentRoute = currentRoute,
                onSelect = { route ->
                    navController.navigate(route) {
                        popUpTo(ROUTE_HOME) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
            )
        }
        NavHost(
            navController = navController,
            startDestination = ROUTE_HOME,
            enterTransition = { fadeIn(animationSpec = tween(180)) },
            exitTransition = { fadeOut(animationSpec = tween(150)) },
            popEnterTransition = { fadeIn(animationSpec = tween(180)) },
            popExitTransition = { fadeOut(animationSpec = tween(150)) },
            modifier = Modifier.weight(1f).fillMaxHeight()
        ) {
            composable(ROUTE_HOME) {
                HomeScreen(
                    viewModel = viewModel,
                    onNavigateToAssets = {
                        navController.navigate(ROUTE_ASSETS) {
                            popUpTo(ROUTE_HOME) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    onNavigateToAdd = { navController.navigate(ROUTE_ADD_ASSET) },
                    onNavigateToScan = {
                        requestScan = true
                        navController.navigate(ROUTE_ASSETS) {
                            popUpTo(ROUTE_HOME) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    onNavigateToDetail = { assetId -> navController.navigate("asset_detail/$assetId") },
                    onNavigateToImport = { navController.navigate(ROUTE_DATA) { launchSingleTop = true } }
                )
            }
            composable(ROUTE_ASSETS) {
                if (navigationLayout == PrimaryNavigationLayout.EXPANDED_RAIL) {
                    // Large screens: list and details side by side.
                    val workspaceId = viewModel.inventoryState.collectAsStateWithLifecycle().value.scope.id
                    var selected by androidx.compose.runtime.saveable.rememberSaveable(workspaceId) {
                        mutableStateOf<String?>(null)
                    }
                    Row(modifier = Modifier.fillMaxSize().testTag("assets_two_pane")) {
                        androidx.compose.foundation.layout.Box(modifier = Modifier.weight(0.45f).fillMaxHeight()) {
                            AssetListScreen(
                                viewModel = viewModel,
                                onNavigateToAdd = { navController.navigate(ROUTE_ADD_ASSET) },
                                onNavigateToDetail = { assetId -> selected = assetId },
                                scanOnOpen = requestScan,
                                onScanConsumed = { requestScan = false }
                            )
                        }
                        androidx.compose.material3.VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        androidx.compose.foundation.layout.Box(
                            modifier = Modifier.weight(0.55f).fillMaxHeight().testTag("assets_detail_pane"),
                            contentAlignment = androidx.compose.ui.Alignment.Center
                        ) {
                            val id = selected
                            if (id == null) {
                                Text(stringResource(R.string.tablet_select_device),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(24.dp))
                            } else {
                                androidx.compose.runtime.key(id) {
                                    AssetDetailScreen(
                                        viewModel = viewModel,
                                        assetId = id,
                                        onNavigateBack = { selected = null },
                                        onNavigateToEdit = { editId -> navController.navigate("add_edit_asset?assetId=$editId") }
                                    )
                                }
                            }
                        }
                    }
                } else {
                    AssetListScreen(
                        viewModel = viewModel,
                        onNavigateToAdd = { navController.navigate(ROUTE_ADD_ASSET) },
                        onNavigateToDetail = { assetId -> navController.navigate("asset_detail/$assetId") },
                        scanOnOpen = requestScan,
                        onScanConsumed = { requestScan = false }
                    )
                }
            }
            composable(ROUTE_AUDITS) {
                AuditsScreen(viewModel)
            }
            composable(ROUTE_SETTINGS) {
                SettingsScreen(viewModel = viewModel, themeMode = themeMode, onThemeModeChange = onThemeModeChange,
                    dynamicColor = dynamicColor, onDynamicColorChange = onDynamicColorChange,
                    onPeople = { navController.navigate(ROUTE_PEOPLE) { launchSingleTop = true } },
                    onCustody = { navController.navigate(ROUTE_CUSTODY) { launchSingleTop = true } },
                    onLocations = { navController.navigate(ROUTE_LOCATIONS) { launchSingleTop = true } },
                    onRepairs = { navController.navigate(ROUTE_REPAIRS) { launchSingleTop = true } },
                    onLicenses = { navController.navigate(ROUTE_LICENSES) { launchSingleTop = true } },
                    onReservations = { navController.navigate(ROUTE_RESERVATIONS) { launchSingleTop = true } },
                    onLoans = { navController.navigate(ROUTE_LOANS) { launchSingleTop = true } },
                    onConsumables = { navController.navigate(ROUTE_CONSUMABLES) { launchSingleTop = true } },
                    onReminders = { navController.navigate(ROUTE_REMINDERS) { launchSingleTop = true } },
                    onData = { navController.navigate(ROUTE_DATA) { launchSingleTop = true } },
                    onPlans = { navController.navigate(ROUTE_PLANS) { launchSingleTop = true } })
            }
            composable(ROUTE_PEOPLE) {
                PeopleScreen(viewModel, onBack = { navController.popBackStack() })
            }
            composable(ROUTE_CUSTODY) {
                CustodyScreen(viewModel, onBack = { navController.popBackStack() })
            }
            composable(ROUTE_LOCATIONS) {
                LocationsScreen(viewModel, onBack = { navController.popBackStack() })
            }
            composable(ROUTE_PLANS) {
                com.example.ui.screens.PlansScreen(viewModel) { navController.popBackStack() }
            }
            composable(ROUTE_DATA) {
                DataTransferScreen(viewModel, onBack = { navController.popBackStack() },
                    backupSection = { BackupSection(viewModel) })
            }
            composable(ROUTE_CONSUMABLES) {
                ConsumablesScreen(viewModel, onBack = { navController.popBackStack() })
            }
            composable(ROUTE_REMINDERS) {
                RemindersScreen(viewModel, onBack = { navController.popBackStack() }, onOpen = { reminder ->
                    val route = when (reminder.kind) {
                        ReminderKind.PICKUP -> ROUTE_RESERVATIONS
                        ReminderKind.LOAN -> ROUTE_LOANS
                        ReminderKind.LICENSE -> ROUTE_LICENSES
                        ReminderKind.WARRANTY -> "asset_detail/${reminder.id}"
                        ReminderKind.STOCK -> ROUTE_CONSUMABLES
                    }
                    navController.navigate(route) { launchSingleTop = true }
                })
            }
            composable(ROUTE_LOANS) {
                LoansScreen(viewModel, onBack = { navController.popBackStack() })
            }
            composable(ROUTE_RESERVATIONS) {
                ReservationsScreen(viewModel, onBack = { navController.popBackStack() })
            }
            composable(ROUTE_LICENSES) {
                LicensesScreen(viewModel, onBack = { navController.popBackStack() })
            }
            composable(ROUTE_REPAIRS) {
                RepairsScreen(viewModel, onBack = { navController.popBackStack() },
                    onOpenAsset = { id -> navController.navigate("asset_detail/$id") })
            }
            composable(ROUTE_ADD_ASSET) {
                AddEditAssetScreen(
                    onOpenPlans = { navController.navigate(ROUTE_PLANS) { launchSingleTop = true } },
                    viewModel = viewModel,
                    assetId = null,
                    onNavigateBack = { navController.popBackStack() }
                )
            }
            composable(
                route = ROUTE_EDIT_ASSET,
                arguments = listOf(
                    navArgument("assetId") {
                        type = NavType.StringType
                        nullable = true
                    }
                )
            ) { backStackEntry ->
                val assetId = backStackEntry.arguments?.getString("assetId")
                AddEditAssetScreen(
                    onOpenPlans = { navController.navigate(ROUTE_PLANS) { launchSingleTop = true } },
                    viewModel = viewModel,
                    assetId = assetId,
                    onNavigateBack = { navController.popBackStack() }
                )
            }
            composable(
                route = ROUTE_ASSET_DETAIL,
                arguments = listOf(navArgument("assetId") { type = NavType.StringType })
            ) { backStackEntry ->
                val assetId = backStackEntry.arguments?.getString("assetId") ?: return@composable
                AssetDetailScreen(
                    viewModel = viewModel,
                    assetId = assetId,
                    onNavigateBack = { navController.popBackStack() },
                    onNavigateToEdit = { id -> navController.navigate("add_edit_asset?assetId=$id") }
                )
            }
        }
    }
    }
    }
}
}
