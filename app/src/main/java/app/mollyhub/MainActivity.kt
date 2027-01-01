package app.mollyhub

import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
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
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.consumeWindowInsets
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
import app.mollyhub.ui.hub.HubScreen
import app.mollyhub.ui.notifications.CategoriesScreen
import app.mollyhub.ui.screenshots.ScreenshotRulesScreen
import app.mollyhub.ui.screenshots.ScreenshotsScreen
import app.mollyhub.ui.screenshots.ScreenshotsViewModel
import app.mollyhub.ui.notifications.NotificationsScreen
import app.mollyhub.ui.notifications.NotificationsViewModel
import app.mollyhub.ui.settings.SettingsScreen
import app.mollyhub.ui.timeline.TimelineScreen
import app.mollyhub.ui.timeline.TimelineViewModel
import app.mollyhub.ui.theme.Molly
import app.mollyhub.ui.theme.MollyHubTheme

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    Notifications("notif", "通知", Icons.Outlined.Notifications),
    Screenshots("shots", "截圖", Icons.Outlined.PhotoLibrary),
    Timeline("timeline", "時間線", Icons.Outlined.Timeline),
    Ledger("ledger", "流水賬", Icons.AutoMirrored.Outlined.ReceiptLong),
    Settings("settings", "設定", Icons.Outlined.Settings),
}

class MainActivity : ComponentActivity() {
    override fun onResume() {
        super.onResume()
        app.mollyhub.ui.common.GlobalDay.rollover()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        takeRoute(intent)
    }

    /** A notification (e.g. 打卡點 nearby) that wants a page opened. */
    private fun takeRoute(i: android.content.Intent?) {
        i?.getStringExtra(app.mollyhub.checkin.CheckinRepository.EXTRA_ROUTE)?.let { r ->
            i.removeExtra(app.mollyhub.checkin.CheckinRepository.EXTRA_ROUTE)
            app.mollyhub.ui.nav.PendingRoute.go(r)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) takeRoute(intent)
        // Bar icon colour follows 設定 › 外觀 (set below once the theme is known).
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        val container = (application as MollyHubApp).container
        // Start the MCP server from the foreground (Android blocks it from the background).
        lifecycleScope.launch {
            if (container.config.hubNow().serverEnabled && !app.mollyhub.mcp.HubService.status.value.running) app.mollyhub.mcp.HubService.start(this@MainActivity)
            app.mollyhub.location.TrackerService.sync(this@MainActivity)
        }
        // While the app stays open across midnight, jump to the new day right at 00:00.
        lifecycleScope.launch {
            while (true) {
                val now = java.time.ZonedDateTime.now()
                val next = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
                kotlinx.coroutines.delay(java.time.Duration.between(now, next).toMillis() + 500)
                app.mollyhub.ui.common.GlobalDay.rollover()
            }
        }
        app.mollyhub.ui.theme.Appearance.load(this)
        setContent {
            MollyHubTheme {
                val light = Molly.light
                val view = androidx.compose.ui.platform.LocalView.current
                androidx.compose.runtime.SideEffect {
                    androidx.core.view.WindowCompat.getInsetsController(window, view).apply {
                        isAppearanceLightStatusBars = light
                        isAppearanceLightNavigationBars = light
                    }
                }
                Root(container)
            }
        }
    }
}

@Composable
private fun Root(container: AppContainer) {
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val entry by nav.currentBackStackEntryAsState()
    val dest = entry?.destination
    // A fresh install with nothing recorded yet: offer to bring data over from the old app, once.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (!container.settings.importOffered() && container.db.notifications().count() == 0) {
            container.settings.setImportOffered()
            nav.navigate("import")
        }
    }

    val pendingRoute by app.mollyhub.ui.nav.PendingRoute.route.collectAsState()
    androidx.compose.runtime.LaunchedEffect(pendingRoute) {
        pendingRoute?.let { r -> app.mollyhub.ui.nav.PendingRoute.route.value = null; runCatching { nav.navigate(r) } }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    remember { app.mollyhub.ui.nav.NavSlots.load(context) }
    val slots by app.mollyhub.ui.nav.NavSlots.slots.collectAsState()
    // A navbar section opens like a tab; one that isn't in the navbar is pushed on top, so Back returns to where you were.
    // The navbar section you're in. Many sub-pages (設定's pages, 時間線's location settings, 對話's rename page) sit outside
    // their section's nav graph, so the graph alone can't tell which tab they belong to.
    var activeTab by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(slots.firstOrNull()?.key) }
    // A source that isn't in the navbar is pushed on top of whatever tab you were in. Before switching tabs, take those
    // pages off again; otherwise they get saved into that tab's back stack, and the tab reopens on them (12/11 bug:
    // 截圖 opened from the title menu took over 流水賬's button).
    fun popStray() {
        while (true) {
            val d = nav.currentDestination ?: break
            val sec = app.mollyhub.ui.nav.Source.entries.firstOrNull { s -> d.hierarchy.any { it.route == s.route } }
            if (sec == null || sec in slots || nav.previousBackStackEntry == null || !nav.popBackStack()) break
        }
    }
    fun go(s: app.mollyhub.ui.nav.Source) {
        if (s in slots) {
            activeTab = s.key
            popStray()
            if (nav.currentDestination?.hierarchy?.any { it.route == s.route } == true) return
        }
        if (s in slots) nav.navigate(s.route) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        } else nav.navigate(s.route) { launchSingleTop = true }
    }
    val menu = remember { app.mollyhub.ui.nav.SourceMenu { go(it) } }
    val startRoute = remember { slots.firstOrNull { it.isSection }?.route ?: Tab.Notifications.route }

    androidx.compose.runtime.CompositionLocalProvider(app.mollyhub.ui.nav.LocalSourceMenu provides menu) {
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = Molly.Bg,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar(containerColor = Molly.Surface) {
                val inSection = app.mollyhub.ui.nav.Source.entries.firstOrNull { s -> dest?.hierarchy?.any { it.route == s.route } == true }
                // A section that isn't in the navbar lights no tab; a page outside every section belongs to the tab you came from.
                val current = when {
                    inSection != null -> inSection.takeIf { it in slots }
                    else -> slots.firstOrNull { it.key == activeTab }
                }
                slots.forEach { tab ->
                    val selected = tab == current
                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            // Tapping the section you're already in goes back to its outermost page.
                            if (selected) {
                                val node = nav.graph.findNode(tab.route)
                                val root = (node as? androidx.navigation.NavGraph)?.findStartDestination() ?: node
                                if (root == null || !nav.popBackStack(root.id, inclusive = false)) nav.navigate(tab.route) {
                                    popUpTo(nav.graph.findStartDestination().id)
                                    launchSingleTop = true
                                }
                            } else go(tab)
                        },
                        icon = { Icon(tab.icon, null) },
                        label = { Text(tab.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Molly.OnPinkContainer,
                            indicatorColor = Molly.PinkContainer,
                            selectedTextColor = Molly.Pink,
                            unselectedIconColor = Molly.TextDim,
                            unselectedTextColor = Molly.TextDim,
                            disabledIconColor = Molly.Outline,
                            disabledTextColor = Molly.Outline,
                        ),
                    )
                }
            }
        },
    ) { pad ->
        // consumeWindowInsets: the navbar's height already counts toward the keyboard, so imePadding() further down
        // only adds what the keyboard covers beyond it (before, a blank block sat above the keyboard on the wish editor).
        NavHost(nav, startDestination = startRoute, modifier = Modifier.padding(bottom = pad.calculateBottomPadding())
            .consumeWindowInsets(androidx.compose.foundation.layout.PaddingValues(bottom = pad.calculateBottomPadding()))) {
            composable("mcp") { HubScreen(container, snackbar, onBack = { nav.popBackStack() }) }
            navigation(startDestination = "notif/list", route = Tab.Notifications.route) {
                composable("notif/list") {
                    val vm: NotificationsViewModel = viewModel(factory = viewModelFactory {
                        initializer { NotificationsViewModel(container.notifications) }
                    })
                    NotificationsScreen(vm, snackbar, onOpenSettings = { nav.navigate("notif/settings") })
                }
                composable("notif/settings") {
                    app.mollyhub.ui.notifications.NotifSettingsScreen(container, onBack = { nav.popBackStack() },
                        onOpen = { nav.navigate(it) })
                }
                composable("notif/auto-clear") { app.mollyhub.ui.notifications.AutoClearScreen(container, onBack = { nav.popBackStack() }, onEdit = { nav.navigate("notif/auto-clear/$it") }) }
                composable("notif/auto-clear/{id}") { e -> app.mollyhub.ui.notifications.AutoClearEditScreen(container, e.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() }) }
                composable("notif/icon-style") { app.mollyhub.ui.takeover.TakeoverIconScreen(container, onBack = { nav.popBackStack() }) }
                composable("notif/categories") {
                    CategoriesScreen(container.notifications, container.settings, onBack = { nav.popBackStack() })
                }
                composable("notif/takeover") {
                    app.mollyhub.ui.takeover.TakeoverHomeScreen(container, onBack = { nav.popBackStack() }, onOpen = { nav.navigate("notif/takeover/$it") })
                }
                composable("notif/takeover/apps") { app.mollyhub.ui.takeover.TakeoverAppsScreen(container, onBack = { nav.popBackStack() }) }
                composable("notif/takeover/channels") {
                    app.mollyhub.ui.takeover.TakeoverChannelsScreen(container, onBack = { nav.popBackStack() },
                        onEdit = { key -> nav.navigate("notif/takeover/channel?key=${key ?: ""}") })
                }
                composable("notif/takeover/channel?key={key}") { e ->
                    val key = e.arguments?.getString("key")?.takeIf { it.isNotBlank() }
                    app.mollyhub.ui.takeover.ChannelEditScreen(container, key, onBack = { nav.popBackStack() })
                }
                composable("notif/takeover/rules") { app.mollyhub.ui.takeover.TakeoverRulesScreen(container, onBack = { nav.popBackStack() }, onPending = { nav.navigate("notif/takeover/pending") }) }
                composable("notif/takeover/pending") { app.mollyhub.ui.takeover.TakeoverPendingScreen(container, snackbar, onBack = { nav.popBackStack() }) }
            }
            navigation(startDestination = "shots/grid", route = Tab.Screenshots.route) {
                composable("shots/grid") {
                    val vm: ScreenshotsViewModel = viewModel(factory = viewModelFactory { initializer { ScreenshotsViewModel(container) } })
                    ScreenshotsScreen(vm, snackbar, onOpenRules = { nav.navigate("shots/rules") }, onOpenText = { nav.navigate("shots/text/$it") })
                }
                composable("shots/rules") { ScreenshotRulesScreen(container, onBack = { nav.popBackStack() }, onSplashWords = { nav.navigate("splash-words") },
                    onTextRules = { nav.navigate("shots/text-rules") }) }
            }
            navigation(startDestination = "timeline/day", route = Tab.Timeline.route) {
                composable("timeline/day") { e ->
                    val parent = remember(e) { nav.getBackStackEntry(Tab.Timeline.route) }
                    val vm: TimelineViewModel = viewModel(parent, factory = viewModelFactory {
                        initializer { TimelineViewModel(container.timeline, container.location, container.period, container.checkins) }
                    })
                    TimelineScreen(vm, onOpenMap = { nav.navigate("timeline/map") }, onOpenLocationSettings = { nav.navigate("location-settings") },
                        onOpenSettings = { nav.navigate("location-settings") }, onOpen = { nav.navigate(it) })
                }
                composable("timeline/map") { e ->
                    val parent = remember(e) { nav.getBackStackEntry(Tab.Timeline.route) }
                    val vm: TimelineViewModel = viewModel(parent, factory = viewModelFactory {
                        initializer { TimelineViewModel(container.timeline, container.location, container.period, container.checkins) }
                    })
                    app.mollyhub.ui.timeline.TimelineMapScreen(vm, onBack = { nav.popBackStack() }, onOpen = { nav.navigate(it) })
                }
            }
            navigation(startDestination = "ledger/home", route = Tab.Ledger.route) {
                composable("ledger/home") { app.mollyhub.ui.ledger.LedgerScreen(container, onOpen = { nav.navigate(it) }) }
                composable("ledger/entry/{id}?pending={pending}") { e ->
                    app.mollyhub.ui.ledger.LedgerEntryScreen(container, e.arguments?.getString("id")?.toLongOrNull() ?: 0L,
                        e.arguments?.getString("pending")?.toLongOrNull(), onBack = { nav.popBackStack() }, onOpen = { nav.navigate(it) })
                }
                composable("ledger/full/{mode}?day={day}") { e ->
                    val d = e.arguments?.getString("day")?.toLongOrNull()?.let { java.time.LocalDate.ofEpochDay(it) } ?: java.time.LocalDate.now()
                    app.mollyhub.ui.ledger.LedgerFullScreen(container, e.arguments?.getString("mode") ?: "cat", d, onBack = { nav.popBackStack() }, onOpen = { nav.navigate(it) })
                }
                composable("ledger/cat?name={name}&kind={kind}&day={day}") { e ->
                    val d = e.arguments?.getString("day")?.toLongOrNull()?.let { java.time.LocalDate.ofEpochDay(it) } ?: java.time.LocalDate.now()
                    app.mollyhub.ui.ledger.LedgerCatEntriesScreen(container, e.arguments?.getString("name").orEmpty(), e.arguments?.getString("kind") ?: "m", d,
                        onBack = { nav.popBackStack() }, onOpen = { nav.navigate(it) })
                }
                composable("wish") { app.mollyhub.ui.wish.WishListScreen(container, onBack = { nav.popBackStack() }, onOpen = { nav.navigate(it) }) }
                composable("wish-cats") { app.mollyhub.ui.wish.WishCategoriesScreen(container, onBack = { nav.popBackStack() }) }
                composable("wish-got") { app.mollyhub.ui.wish.WishListScreen(container, onBack = { nav.popBackStack() }, onOpen = { nav.navigate(it) }, bought = true) }
                composable("wish-pulled") { app.mollyhub.ui.wish.WishListScreen(container, onBack = { nav.popBackStack() }, onOpen = { nav.navigate(it) }, pulled = true) }
                composable("wish/{id}") { e ->
                    app.mollyhub.ui.wish.WishItemScreen(container, e.arguments?.getString("id")?.toLongOrNull() ?: 0, onBack = { nav.popBackStack() }, onOpen = { nav.navigate(it) })
                }
                composable("wish/edit/{id}") { e ->
                    val wid = e.arguments?.getString("id")?.toLongOrNull() ?: 0
                    app.mollyhub.ui.wish.WishEditScreen(container, wid, onBack = { nav.popBackStack() }, onSaved = { saved ->
                        nav.popBackStack()
                        if (wid == 0L) nav.navigate("wish/$saved")
                    })
                }
                composable("ledger/categories") { app.mollyhub.ui.ledger.LedgerCategoriesScreen(container, onBack = { nav.popBackStack() }) }
                composable("ledger/pending") { app.mollyhub.ui.ledger.LedgerPendingScreen(container, onBack = { nav.popBackStack() }, onOpen = { nav.navigate(it) }) }
                composable("ledger/inbox") { app.mollyhub.ui.ledger.LedgerInboxScreen(container, onBack = { nav.popBackStack() }) }
                composable("ledger/settings") { app.mollyhub.ui.ledger.LedgerSettingsScreen(container, onBack = { nav.popBackStack() }, onOpen = { nav.navigate(it) }) }
                composable("ledger/sources") { app.mollyhub.ui.ledger.LedgerSettingsScreen(container, onBack = { nav.popBackStack() }, onOpen = { nav.navigate(it) }, page = "sources") }
                composable("ledger/rules") { app.mollyhub.ui.ledger.LedgerRulesScreen(container, onBack = { nav.popBackStack() }, onOpen = { nav.navigate(it) }) }
                composable("ledger/rule/{id}?pending={pending}") { e ->
                    app.mollyhub.ui.ledger.LedgerRuleScreen(container, e.arguments?.getString("id")?.toLongOrNull() ?: 0L,
                        e.arguments?.getString("pending")?.toLongOrNull(), onBack = { nav.popBackStack() })
                }
            }
            composable("location-settings") {
                app.mollyhub.ui.settings.LocationSettingsScreen(container, onBack = { nav.popBackStack() }, onPermissions = { nav.navigate("location-perms") },
                    onTrackStyle = { nav.navigate("track-style") }, onCheckins = { nav.navigate("checkin-list") })
            }
            composable("checkin/{id}?go={go}") { e ->
                app.mollyhub.ui.checkin.CheckinSpotScreen(container, e.arguments?.getString("id")?.toLongOrNull() ?: 0L,
                    startCheckIn = e.arguments?.getString("go") == "1", onBack = { nav.popBackStack() })
            }
            composable("checkin-list") { app.mollyhub.ui.checkin.CheckinListScreen(container, onBack = { nav.popBackStack() }, onOpen = { nav.navigate(it) }) }
            composable("track-style") { app.mollyhub.ui.settings.TrackStyleScreen(container, onBack = { nav.popBackStack() }) }
            composable("location-perms") { app.mollyhub.ui.settings.LocationPermissionsScreen(container, onDone = { nav.popBackStack() }) }
            composable(Tab.Settings.route) {
                SettingsScreen(container, onOpen = { nav.navigate(it) })
            }
            composable("nav-slots") { app.mollyhub.ui.nav.NavSlotsScreen(onBack = { nav.popBackStack() }) }
            navigation(startDestination = "claude/day", route = app.mollyhub.ui.nav.Source.CLAUDE.route) {
                composable("claude/day") { app.mollyhub.ui.nav.ClaudeDayScreen(container, onOpen = { nav.navigate(it) }) }
            }
            composable("sync") { app.mollyhub.ui.backup.SyncBackupScreen(container, onBack = { nav.popBackStack() }, onOpen = { nav.navigate(it) }) }
            composable("notion-restore") { app.mollyhub.ui.backup.NotionRestoreScreen(container, onBack = { nav.popBackStack() }) }
            composable("recipients") { app.mollyhub.ui.settings.RecipientsScreen(container, onBack = { nav.popBackStack() }) }
            composable("unreplied") { app.mollyhub.ui.settings.UnrepliedScreen(container, onBack = { nav.popBackStack() }, onRecipients = { nav.navigate("recipients") }) }
            composable("accounts") { app.mollyhub.ui.settings.AccountsScreen(container, onBack = { nav.popBackStack() }, onOpen = { nav.navigate(it) }) }
            // claude/rename, or claude/rename?day=2026-12-08&uuid=… to open a day with one chat picked.
            composable("claude/rename?day={day}&uuid={uuid}", arguments = listOf(
                androidx.navigation.navArgument("day") { nullable = true; defaultValue = null },
                androidx.navigation.navArgument("uuid") { nullable = true; defaultValue = null },
            )) { e -> val ctx = androidx.compose.ui.platform.LocalContext.current
                app.mollyhub.ui.settings.ClaudeRenameScreen(container, onBack = { nav.popBackStack() },
                    onLogin = { ctx.startActivity(android.content.Intent(ctx, app.mollyhub.claude.ClaudeLoginActivity::class.java)) },
                    startDay = e.arguments?.getString("day")?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() },
                    preselect = e.arguments?.getString("uuid")) }
            composable("appearance") { app.mollyhub.ui.settings.AppearanceScreen(onBack = { nav.popBackStack() }) }
            composable("notif-hub") { app.mollyhub.ui.settings.NotifHubScreen(container, onBack = { nav.popBackStack() }, onOpen = { nav.navigate(it) }) }
            composable("place-remind") { app.mollyhub.ui.settings.PlaceRemindListScreen(onBack = { nav.popBackStack() }, onEdit = { nav.navigate("place-remind/$it") }) }
            composable("place-remind/{id}") { e -> app.mollyhub.ui.settings.PlaceRemindEditScreen(container, e.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() }) }
            composable("quotes") { app.mollyhub.ui.settings.QuotesScreen(container, onBack = { nav.popBackStack() }) }
            composable("shots/text-rules") { app.mollyhub.ui.screenshots.TextRulesScreen(container, onBack = { nav.popBackStack() }) }
            composable("shots/text/{id}") { e ->
                app.mollyhub.ui.screenshots.ScreenTextScreen(container, e.arguments?.getString("id")?.toLongOrNull() ?: 0L,
                    onBack = { nav.popBackStack() }, onOpen = { nav.navigate(it) { launchSingleTop = true } },
                    onReplace = { r -> nav.navigate(r) { popUpTo("shots/text/{id}") { inclusive = true } } })
            }
            composable("shots/text-review/{id}") { e ->
                app.mollyhub.ui.screenshots.TextReviewScreen(container, e.arguments?.getString("id")?.toLongOrNull() ?: 0L,
                    onBack = { nav.popBackStack() }, onOpen = { nav.navigate(it) })
            }
            composable("splash-words") { app.mollyhub.ui.screenshots.SplashWordsScreen(container, onBack = { nav.popBackStack() }) }
            composable("export") { app.mollyhub.ui.backup.ExportScreen(container, onBack = { nav.popBackStack() }) }
            composable("import") { app.mollyhub.ui.backup.ImportScreen(container, onBack = { nav.popBackStack() }) }
        }
    }
    app.mollyhub.ui.nav.SourceMenuOverlay(container, menu, slots)
    }
    }
}
