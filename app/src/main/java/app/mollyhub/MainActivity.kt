package app.mollyhub

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Cable
import app.mollyhub.ui.common.EmptyState
import app.mollyhub.ui.notifications.CategoriesScreen
import app.mollyhub.ui.notifications.NotificationsScreen
import app.mollyhub.ui.notifications.NotificationsViewModel
import app.mollyhub.ui.settings.SettingsScreen
import app.mollyhub.ui.timeline.TimelineScreen
import app.mollyhub.ui.timeline.TimelineViewModel
import app.mollyhub.ui.theme.Molly
import app.mollyhub.ui.theme.MollyHubTheme

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    Hub("hub", "Hub", Icons.Outlined.Hub),
    Notifications("notif", "通知", Icons.Outlined.Notifications),
    Screenshots("shots", "截圖", Icons.Outlined.PhotoLibrary),
    Timeline("timeline", "時間線", Icons.Outlined.Timeline),
    Settings("settings", "設定", Icons.Outlined.Settings),
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Always light status-bar icons: the app is dark even when the phone is in light mode.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        val container = (application as MollyHubApp).container
        setContent { MollyHubTheme { Root(container) } }
    }
}

@Composable
private fun Root(container: AppContainer) {
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val entry by nav.currentBackStackEntryAsState()
    val dest = entry?.destination

    Scaffold(
        containerColor = Molly.Bg,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar(containerColor = Molly.Surface) {
                Tab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = dest?.hierarchy?.any { it.route == tab.route } == true,
                        onClick = {
                            nav.navigate(tab.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, null) },
                        label = { Text(tab.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Molly.OnPinkContainer,
                            indicatorColor = Molly.PinkContainer,
                            selectedTextColor = Molly.Pink,
                            unselectedIconColor = Molly.TextDim,
                            unselectedTextColor = Molly.TextDim,
                        ),
                    )
                }
            }
        },
    ) { pad ->
        NavHost(nav, startDestination = Tab.Notifications.route, modifier = Modifier.padding(bottom = pad.calculateBottomPadding())) {
            composable(Tab.Hub.route) {
                EmptyState(modifier = Modifier.statusBarsPadding(), icon = Icons.Outlined.Cable, title = "MCP 連線（第五階段）", body = "之後會在這裡開關 MollyHub MCP 伺服器、設定 Cloudflare 通道和存取金鑰，並加入其他自架 MCP。")
            }
            navigation(startDestination = "notif/list", route = Tab.Notifications.route) {
                composable("notif/list") {
                    val vm: NotificationsViewModel = viewModel(factory = viewModelFactory {
                        initializer { NotificationsViewModel(container.notifications) }
                    })
                    NotificationsScreen(vm, snackbar, onOpenCategories = { nav.navigate("notif/categories") })
                }
                composable("notif/categories") {
                    CategoriesScreen(container.notifications, container.settings, onBack = { nav.popBackStack() })
                }
            }
            composable(Tab.Screenshots.route) {
                EmptyState(modifier = Modifier.statusBarsPadding(), icon = Icons.Outlined.CameraAlt, title = "截圖（第三階段）", body = "開啟指定 App 時、前景每隔幾分鐘、或每天固定時間自動截圖，可選擇在手機上做文字辨識。")
            }
            composable(Tab.Timeline.route) {
                val vm: TimelineViewModel = viewModel(factory = viewModelFactory {
                    initializer { TimelineViewModel(container.timeline) }
                })
                TimelineScreen(vm)
            }
            composable(Tab.Settings.route) { SettingsScreen(container.settings) }
        }
    }
}
