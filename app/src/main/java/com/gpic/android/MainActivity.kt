package com.gpic.android

import android.content.Intent
import android.hardware.usb.UsbManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.util.Consumer
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navDeepLink
import com.gpic.android.camera.CameraState
import com.gpic.android.ui.navigation.AppRoutes
import com.gpic.android.ui.screens.activity.ActivityScreen
import com.gpic.android.ui.screens.albums.AlbumsScreen
import com.gpic.android.ui.screens.albums.AlbumsViewModel
import com.gpic.android.ui.screens.auth.AuthScreen
import com.gpic.android.ui.screens.camera.CameraScreen
import com.gpic.android.ui.screens.editor.EditorScreen
import com.gpic.android.ui.screens.editor.EditorViewModel
import com.gpic.android.ui.screens.home.HomeUiState
import com.gpic.android.ui.screens.home.HomeViewModel
import com.gpic.android.ui.screens.home.LibraryScreen
import com.gpic.android.ui.screens.home.Source
import com.gpic.android.ui.screens.settings.SettingsScreen
import com.gpic.android.ui.theme.GpicTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = application as GpicApp

        setContent {
            GpicTheme {
                val nav = rememberNavController()
                // Activity-scoped ViewModels survive tab switches and configuration changes.
                val homeVm = viewModel { HomeViewModel(app, app.credentialStore, app.djiScanner) }
                val albumsVm = viewModel { AlbumsViewModel(app, app.credentialStore) }
                val editorVm = viewModel { EditorViewModel(app, app.credentialStore) }
                val homeState by homeVm.state.collectAsState()
                val albumState by albumsVm.state.collectAsState()
                val backStackEntry by nav.currentBackStackEntryAsState()
                val currentDestination = backStackEntry?.destination
                val inShell = currentDestination == null ||
                    currentDestination.hierarchy.any { it.route == AppRoutes.SHELL }

                // Refresh auth whenever navigation changes (e.g. returning from Auth).
                LaunchedEffect(backStackEntry) {
                    homeVm.refreshAuth()
                }

                // Route notification/deep-link taps and USB attachments arriving on an existing task.
                DisposableEffect(nav) {
                    val listener = Consumer<Intent> { newIntent ->
                        setIntent(newIntent)
                        nav.handleDeepLink(newIntent)
                        if (newIntent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
                            homeVm.refreshUsb()
                        }
                    }
                    addOnNewIntentListener(listener)
                    onDispose { removeOnNewIntentListener(listener) }
                }

                Scaffold(
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    bottomBar = {
                        if (inShell) {
                            AppBottomBar(
                                currentDestination = currentDestination,
                                homeState = homeState,
                                onSelectTab = { route -> navigateToTab(nav, route) },
                            )
                        }
                    },
                ) { outerPadding ->
                    val shellTabInsets = WindowInsets.systemBars.only(WindowInsetsSides.Horizontal)
                    NavHost(
                        navController = nav,
                        startDestination = AppRoutes.SHELL,
                        modifier = Modifier.padding(outerPadding),
                    ) {
                        navigation(startDestination = AppRoutes.LIBRARY, route = AppRoutes.SHELL) {
                            composable(
                                route = AppRoutes.LIBRARY,
                                deepLinks = listOf(navDeepLink { uriPattern = AppRoutes.DEEP_LINK_LIBRARY }),
                            ) {
                                LibraryScreen(
                                    vm = homeVm,
                                    onNavigateAuth = { nav.navigate(AppRoutes.AUTH) { launchSingleTop = true } },
                                    onNavigateSettings = { navigateToTab(nav, AppRoutes.SETTINGS) },
                                    onNavigateActivity = { navigateToTab(nav, AppRoutes.ACTIVITY) },
                                    onNavigateAlbums = { nav.navigate(AppRoutes.ALBUMS) { launchSingleTop = true } },
                                    onNavigateEditor = { nav.navigate(AppRoutes.EDITOR) { launchSingleTop = true } },
                                    onOpenCamera = { navigateToTab(nav, AppRoutes.CAMERA) },
                                    onOpenViewer = { _ -> },
                                    albumSuggestions = albumState.suggestions.size,
                                    contentWindowInsets = shellTabInsets,
                                )
                            }
                            composable(
                                route = AppRoutes.CAMERA,
                                deepLinks = listOf(navDeepLink { uriPattern = AppRoutes.DEEP_LINK_CAMERA }),
                            ) {
                                CameraScreen(
                                    vm = homeVm,
                                    onOpenLibrary = { navigateToTab(nav, AppRoutes.LIBRARY) },
                                    contentWindowInsets = shellTabInsets,
                                )
                            }
                            composable(
                                route = AppRoutes.ACTIVITY,
                                deepLinks = listOf(navDeepLink { uriPattern = AppRoutes.DEEP_LINK_ACTIVITY }),
                            ) {
                                ActivityScreen(
                                    vm = homeVm,
                                    contentWindowInsets = shellTabInsets,
                                )
                            }
                            composable(route = AppRoutes.SETTINGS) {
                                SettingsScreen(
                                    store = app.credentialStore,
                                    contentWindowInsets = shellTabInsets,
                                )
                            }
                        }

                        composable(route = AppRoutes.AUTH) {
                            AuthScreen(store = app.credentialStore, onDone = { nav.popBackStack() })
                        }
                        composable(route = AppRoutes.ALBUMS) {
                            AlbumsScreen(vm = albumsVm, onBack = { nav.popBackStack() })
                        }
                        composable(route = AppRoutes.EDITOR) {
                            EditorScreen(
                                vm = editorVm,
                                onBack = { nav.popBackStack() },
                                // The edit goes to the Phone list like a picked file; Upload sends it.
                                onBackUp = { uri ->
                                    homeVm.selectSource(Source.DEVICE)
                                    homeVm.setDjiFileUris(listOf(uri), persist = false)
                                    if (!nav.popBackStack(AppRoutes.LIBRARY, inclusive = false)) {
                                        navigateToTab(nav, AppRoutes.LIBRARY)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class ShellNavItem(
    val route: String,
    val label: String,
    val icon: ImageVector,
)

private val shellNavItems = listOf(
    ShellNavItem(AppRoutes.LIBRARY, "Library", Icons.Default.PhotoLibrary),
    ShellNavItem(AppRoutes.CAMERA, "Camera", Icons.Default.Videocam),
    ShellNavItem(AppRoutes.ACTIVITY, "Activity", Icons.Default.CloudUpload),
    ShellNavItem(AppRoutes.SETTINGS, "Settings", Icons.Default.Settings),
)

@Composable
private fun AppBottomBar(
    currentDestination: NavDestination?,
    homeState: HomeUiState,
    onSelectTab: (String) -> Unit,
) {
    NavigationBar {
        shellNavItems.forEach { item ->
            val selected = currentDestination?.hierarchy?.any { it.route == item.route } == true
            val badgeText = when (item.route) {
                AppRoutes.CAMERA -> if (homeState.camera is CameraState.Ready) "" else null
                AppRoutes.ACTIVITY -> when {
                    homeState.uploadRunning -> ""
                    homeState.failed > 0 -> "${homeState.failed}"
                    else -> null
                }
                else -> null
            }
            NavigationBarItem(
                selected = selected,
                onClick = { onSelectTab(item.route) },
                icon = {
                    if (badgeText != null) {
                        BadgedBox(
                            badge = {
                                if (badgeText.isEmpty()) Badge() else Badge { Text(badgeText) }
                            },
                        ) {
                            Icon(item.icon, contentDescription = item.label)
                        }
                    } else {
                        Icon(item.icon, contentDescription = item.label)
                    }
                },
                label = { Text(item.label) },
            )
        }
    }
}

private fun navigateToTab(nav: NavHostController, route: String) {
    nav.navigate(route) {
        popUpTo(nav.graph.findStartDestination().id) {
            saveState = true
        }
        launchSingleTop = true
        restoreState = true
    }
}
