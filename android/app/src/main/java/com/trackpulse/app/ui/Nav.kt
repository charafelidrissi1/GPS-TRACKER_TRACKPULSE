package com.trackpulse.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.trackpulse.app.LocalSession
import com.trackpulse.app.ui.screens.DashboardScreen
import com.trackpulse.app.ui.screens.DevicesScreen
import com.trackpulse.app.ui.screens.EventsScreen
import com.trackpulse.app.ui.screens.ExpenseNav
import com.trackpulse.app.ui.screens.ExpensesScreen
import com.trackpulse.app.ui.screens.GeofencesScreen
import com.trackpulse.app.ui.screens.LoginScreen
import com.trackpulse.app.ui.screens.MoreScreen
import com.trackpulse.app.ui.screens.ReplayScreen
import com.trackpulse.app.ui.screens.ReportsScreen
import com.trackpulse.app.ui.screens.SettingsScreen
import com.trackpulse.app.ui.screens.SetupScreen
import com.trackpulse.app.ui.screens.SplashScreen
import com.trackpulse.app.ui.screens.TracksScreen
import com.trackpulse.app.ui.screens.UsersScreen

object Routes {
    const val SPLASH = "splash"
    const val SETUP = "setup"
    const val LOGIN = "login"
    const val MAIN = "main"
    const val LIVE = "live"
    const val REPORTS = "reports"
    const val REPLAY = "replay"
    const val TRACKS = "tracks"
    const val MORE = "more"
    const val EVENTS = "events"
    const val GEOFENCES = "geofences"
    const val DEVICES = "devices"
    const val EXPENSES = "expenses/{imei}"
    const val USERS = "users"
    const val SETTINGS = "settings"
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab(Routes.LIVE, "Live", Icons.Filled.Map),
    Tab(Routes.REPORTS, "Reports", Icons.Filled.DirectionsCar),
    Tab(Routes.REPLAY, "Replay", Icons.Filled.PlayCircle),
    Tab(Routes.TRACKS, "Trips", Icons.Filled.History),
    Tab(Routes.MORE, "More", Icons.Filled.MoreHoriz)
)

@Composable
fun NavGraph() {
    val session = LocalSession.current
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = Routes.SPLASH) {
        composable(Routes.SPLASH) {
            SplashScreen(
                onNeedSetup = { nav.navigate(Routes.SETUP) { popUpTo(Routes.SPLASH) { inclusive = true } } },
                onNeedLogin = { nav.navigate(Routes.LOGIN) { popUpTo(Routes.SPLASH) { inclusive = true } } },
                onReady = { nav.navigate(Routes.MAIN) { popUpTo(Routes.SPLASH) { inclusive = true } } }
            )
        }
        composable(Routes.SETUP) {
            SetupScreen(onDone = {
                nav.navigate(Routes.MAIN) { popUpTo(Routes.SETUP) { inclusive = true } }
            })
        }
        composable(Routes.LOGIN) {
            LoginScreen(
                onLoggedIn = {
                    nav.navigate(Routes.MAIN) { popUpTo(Routes.LOGIN) { inclusive = true } }
                },
                onNeedSetup = {
                    nav.navigate(Routes.SETUP) { popUpTo(Routes.LOGIN) { inclusive = true } }
                }
            )
        }
        composable(Routes.MAIN) {
            MainScaffold(
                onLogout = {
                    session.logout {
                        nav.navigate(Routes.LOGIN) { popUpTo(Routes.MAIN) { inclusive = true } }
                    }
                }
            )
        }
    }
}

@Composable
fun MainScaffold(onLogout: () -> Unit) {
    val tabsNav = rememberNavController()
    val backStack by tabsNav.currentBackStackEntryAsState()
    val current = backStack?.destination?.route
    // Localized bottom tabs (EN/FR/AR, web Settings → Language parity).
    val tabs = listOf(
        Tab(Routes.LIVE, tr("nav.live"), Icons.Filled.Map),
        Tab(Routes.REPORTS, tr("nav.reports"), Icons.Filled.DirectionsCar),
        Tab(Routes.REPLAY, tr("nav.replay"), Icons.Filled.PlayCircle),
        Tab(Routes.TRACKS, tr("nav.trips"), Icons.Filled.History),
        Tab(Routes.MORE, tr("nav.more"), Icons.Filled.MoreHoriz)
    )
    Scaffold(
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 3.dp
            ) {
                tabs.forEach { tab ->
                    NavigationBarItem(
                        selected = current == tab.route ||
                            (current == null && tab.route == Routes.LIVE),
                        onClick = {
                            tabsNav.navigate(tab.route) {
                                popUpTo(tabsNav.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                        alwaysShowLabel = true,
                        colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    )
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = tabsNav,
            startDestination = Routes.LIVE,
            modifier = Modifier.padding(padding)
        ) {
            composable(Routes.LIVE) {
                DashboardScreen(onOpenGeofences = { tabsNav.navigate(Routes.GEOFENCES) })
            }
            composable(Routes.REPORTS) {
                ReportsScreen(onOpenExpenses = { tabsNav.navigate(ExpenseNav.path(it)) })
            }
            composable(Routes.REPLAY) { ReplayScreen() }
            composable(Routes.TRACKS) { TracksScreen(onOpenReplay = { tabsNav.navigate(Routes.REPLAY) }) }
            composable(Routes.MORE) {
                MoreScreen(
                    onOpen = { route -> tabsNav.navigate(route) },
                    onLogout = onLogout
                )
            }
            composable(Routes.EVENTS) { EventsScreen() }
            composable(Routes.GEOFENCES) { GeofencesScreen() }
            composable(Routes.DEVICES) {
                DevicesScreen(onOpenExpenses = { tabsNav.navigate(ExpenseNav.path(it)) })
            }
            composable(Routes.EXPENSES, arguments = listOf(navArgument("imei") { type = NavType.StringType })) { entry ->
                ExpensesScreen(
                    imei = entry.arguments?.getString("imei").orEmpty(),
                    onBack = { tabsNav.popBackStack() }
                )
            }
            composable(Routes.USERS) { UsersScreen() }
            composable(Routes.SETTINGS) { SettingsScreen(onLogout = onLogout) }
        }
    }
}

// Unused import guard for Event icon used by More screen badges.
@Suppress("unused")
private val moreEventIcon = Icons.Filled.Event
