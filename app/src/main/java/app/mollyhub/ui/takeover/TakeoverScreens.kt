package app.mollyhub.ui.takeover

import app.mollyhub.data.SettingsStore

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.unit.sp
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.produceState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.PathParser
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.mollyhub.AppContainer
import app.mollyhub.data.NotificationEntity
import app.mollyhub.takeover.TakeoverChannelEntity
import app.mollyhub.takeover.TakeoverIcons
import app.mollyhub.takeover.TakeoverRuleEntity
import app.mollyhub.takeover.TakeoverRules
import app.mollyhub.ui.common.AppIcon
import app.mollyhub.ui.common.Permissions
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun startOfToday() = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
private fun weekAgo() = System.currentTimeMillis() - 7 * 86_400_000L
private val timeFmt = DateTimeFormatter.ofPattern("M/d HH:mm")

/** A white (or tinted) line icon from 24×24 SVG path data. */
@Composable
fun LineIcon(path: String, size: Dp, color: Color = Color.White, modifier: Modifier = Modifier) {
    val p = remember(path) { runCatching { PathParser.createPathFromPathData(path).asComposePath() }.getOrNull() }
    Canvas(modifier.size(size)) {
        if (p == null) return@Canvas
        scale(this.size.width / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(p, color, style = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
private fun ChannelBadge(path: String, color: Long, size: Dp = 40.dp) {
    val (bg, fg) = channelColors(color)
    Box(Modifier.size(size).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
        LineIcon(path, size / 2, fg)
    }
}

/**
 * A 代發分類 colour on screen: the deep accent with white on top in dark mode; in light mode a pale tint
 * of it with the accent itself for text and icon (the accents are dark enough to read on their tint).
 */
fun channelColors(color: Long): Pair<Color, Color> =
    if (Molly.light) androidx.compose.ui.graphics.lerp(Color(color), Color.White, 0.84f) to Color(color)
    else Color(color) to Color.White

private fun levelLabel(l: String) = when (l) { "pop" -> "響＋彈出"; "ring" -> "只響"; else -> "靜音" }
private fun sourceLabel(s: String) = when (s) { "default" -> "預設"; "me" -> "我加的"; "mcp" -> "MCP"; "fix" -> "誤判修正"; else -> s }
private fun kindLabel(k: String) = when (k) { "keyword" -> "關鍵字"; "regex" -> "regex"; "channel" -> "channelId"; "app" -> "整個 app"; else -> k }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Bar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    TopAppBar(
        title = { Text(title) },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") } },
        actions = { actions() },
    )
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Molly.Surface),
    ) { content() }
}

// ───────────────────────── 總覽 ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TakeoverHomeScreen(c: AppContainer, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cfg by c.settings.takeover.collectAsState(initial = null)
    val dao = c.db.takeover()
    val routes by remember { dao.observeRouteCounts(startOfToday()) }.collectAsState(initial = emptyList())
    val channels by dao.observeChannels().collectAsState(initial = emptyList())
    val rules by dao.observeRules().collectAsState(initial = emptyList())
    val pending by remember { dao.observePending(weekAgo(), 500) }.collectAsState(initial = emptyList())
    val apps by c.notifications.observeApps().collectAsState(initial = emptyList())
    var canPost by remember { mutableStateOf(c.takeover.canPost()) }
    var listenerOk by remember { mutableStateOf(Permissions.notificationAccessGranted(context)) }
    LifecycleResumeEffect(Unit) { canPost = c.takeover.canPost(); listenerOk = Permissions.notificationAccessGranted(context); onPauseOrDispose { } }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { canPost = c.takeover.canPost() }
    LaunchedEffect(Unit) { c.takeover.ensureSeeded() }
    val cfgV = cfg ?: return
    val count = { r: String -> routes.firstOrNull { it.route == r }?.count ?: 0 }
    val nativeCount = if (cfgV.mode == TakeoverRules.MODE_WHITELIST) apps.count { it.packageName in cfgV.nativeApps } else apps.size - apps.count { it.packageName in cfgV.managedApps }
    val managedCount = apps.size - nativeCount

    Column(Modifier.fillMaxSize()) {
        Bar("通知託管", onBack) {
            Switch(checked = cfgV.enabled, onCheckedChange = { v ->
                if (v && !canPost && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                scope.launch { c.settings.setTakeoverEnabled(v) }
            }, modifier = Modifier.padding(end = 12.dp))
        }
        LazyColumn(Modifier.imePadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp))
                        .background(Molly.PinkContainer).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        if (!cfgV.enabled) "未開啟" else if (cfgV.mode == TakeoverRules.MODE_WHITELIST) "託管中 · 白名單模式" else "託管中 · 黑名單模式",
                        color = Molly.Pink, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge,
                    )
                    Text("$nativeCount 個 app 照常顯示原生通知，其餘 $managedCount 個交給 MollyHub", color = Molly.OnPinkContainer, style = MaterialTheme.typography.titleMedium)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf(TakeoverRules.MODE_WHITELIST to "白名單", TakeoverRules.MODE_BLACKLIST to "黑名單").forEachIndexed { i, (m, label) ->
                            SegmentedButton(
                                selected = cfgV.mode == m, onClick = { scope.launch { c.settings.setTakeoverMode(m) } },
                                shape = SegmentedButtonDefaults.itemShape(i, 2),
                            ) { Text(label) }
                        }
                    }
                }
            }
            if (cfgV.enabled && (!canPost || !listenerOk)) item {
                Text(
                    if (!listenerOk) "MollyHub 還沒有通知存取權，託管不會生效。" else "MollyHub 不能發通知（系統設定裡被關了），所以只會收起垃圾，其他通知會照原樣保留。",
                    color = Molly.Warn, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                )
            }
            item {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        Triple(count(TakeoverRules.ROUTE_NATIVE), "原生放行", Molly.Text),
                        Triple(count(TakeoverRules.ROUTE_REPOSTED), "代發", Molly.Pink),
                        Triple(count(TakeoverRules.ROUTE_JUNK), "收起", Molly.TextDim),
                        Triple(count(TakeoverRules.ROUTE_PENDING), "待定", Molly.Warn),
                    ).forEach { (n, label, color) ->
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Molly.Surface).padding(vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text("$n", color = color, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleLarge)
                            Text(label, color = Molly.TextDim, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                Text("今日 · 收起的通知照樣存入記錄，可經 MCP 查詢", color = Molly.TextDim, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 20.dp))
            }
            item {
                Card {
                    NavRow(TakeoverIcons.named("信封"), if (cfgV.mode == TakeoverRules.MODE_WHITELIST) "原生放行的 app" else "託管的 app",
                        if (cfgV.mode == TakeoverRules.MODE_WHITELIST) "${cfgV.nativeApps.size}" else "${cfgV.managedApps.size}") { onOpen("apps") }
                    HorizontalDivider(color = Molly.Outline)
                    NavRow("M3 4h7v7H3z M14 4h7v7h-7z M3 15h7v6H3z M14 15h7v6h-7z", "代發分類", "${channels.size}") { onOpen("channels") }
                    HorizontalDivider(color = Molly.Outline)
                    NavRow("M4 6h16 M4 12h10 M4 18h6 M17 15l2 2 3-3", "規則庫", "${rules.size}") { onOpen("rules") }
                    HorizontalDivider(color = Molly.Outline)
                    NavRow(TakeoverIcons.HOURGLASS, "待定通知", "${pending.size}") { onOpen("pending") }
                }
            }
            item {
                Card {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("在通知欄顯示待定通知")
                            Text("靜音、不彈出，放在通知欄最底；關閉後只存記錄", color = Molly.TextDim, style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = cfgV.showPending, onCheckedChange = { v -> scope.launch { c.settings.setShowPending(v) } })
                    }
                }
            }
            item {
                Text(
                    "託管的 app 一發通知，MollyHub 會即時收起原本那條，再按規則用自己的分類代發；點代發的通知會跳到原 app 的對應頁面。電話、鬧鐘、導航、播放中的音樂等常駐通知不會被託管。若手機沒有長期靜音，原本那條在收起前可能會先響一下，可用系統勿擾模式只放行白名單 app 和 MollyHub。",
                    color = Molly.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun NavRow(icon: String, name: String, badge: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(Molly.PinkTint), contentAlignment = Alignment.Center) { LineIcon(icon, 20.dp, Molly.Pink) }
        Spacer(Modifier.width(12.dp))
        Text(name, Modifier.weight(1f), fontWeight = FontWeight.Bold)
        Text(badge, color = Molly.Pink, fontWeight = FontWeight.Bold)
        Icon(Icons.Outlined.ChevronRight, null, tint = Molly.TextDim)
    }
}

// ───────────────────────── App 名單 ─────────────────────────

@Composable
fun TakeoverAppsScreen(c: AppContainer, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val cfg by c.settings.takeover.collectAsState(initial = null)
    val apps by c.notifications.observeApps().collectAsState(initial = emptyList())
    var q by remember { mutableStateOf("") }
    val cfgV = cfg ?: return
    val white = cfgV.mode == TakeoverRules.MODE_WHITELIST
    fun on(pkg: String) = if (white) pkg in cfgV.nativeApps else pkg in cfgV.managedApps
    val list = apps.filter { q.isBlank() || it.label.contains(q, true) || it.packageName.contains(q, true) }
        .filter { it.packageName !in TakeoverRules.EXEMPT_PACKAGES && it.packageName != "io.molly.hub" }
        .sortedWith(compareByDescending<app.mollyhub.data.AppEntity> { on(it.packageName) }.thenByDescending { it.notificationCount })

    Column(Modifier.fillMaxSize()) {
        Bar(if (white) "原生放行的 app" else "託管的 app", onBack)
        Text(
            if (white) "打開開關的 app 保持原本的通知，不經 MollyHub。其餘全部託管：重要的由 MollyHub 代發，垃圾只存不顯示。"
            else "打開開關的 app 交給 MollyHub 託管，其餘保持原本的通知。",
            color = Molly.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp),
        )
        OutlinedTextField(q, { q = it }, singleLine = true, placeholder = { Text("搜尋 ${apps.size} 個發過通知的 app") },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
        LazyColumn(Modifier.imePadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(list, key = { it.packageName }) { a ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(a.packageName, size = 32.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(a.label)
                        Text("共 ${a.notificationCount} 條", color = Molly.TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = on(a.packageName), onCheckedChange = { v ->
                        scope.launch { if (white) c.settings.setNativeApp(a.packageName, v) else c.settings.setManagedApp(a.packageName, v) }
                    })
                }
            }
        }
    }
}

// ───────────────────────── 代發分類 ─────────────────────────

@Composable
fun TakeoverChannelsScreen(c: AppContainer, onBack: () -> Unit, onEdit: (String?) -> Unit) {
    val scope = rememberCoroutineScope()
    val dao = c.db.takeover()
    val channels by dao.observeChannels().collectAsState(initial = emptyList())
    val rules by dao.observeRules().collectAsState(initial = emptyList())
    val counts by remember { dao.observeChannelCounts(startOfToday()) }.collectAsState(initial = emptyList())
    val cfg by c.settings.takeover.collectAsState(initial = null)
    Column(Modifier.fillMaxSize()) {
        Bar("代發分類", onBack) { IconButton(onClick = { onEdit(null) }) { Icon(Icons.Outlined.Add, "新分類") } }
        LazyColumn(Modifier.imePadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Text("每個分類是一條獨立的 Android 通知類別，有自己的白色 icon 和提醒方式。", color = Molly.TextDim,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            }
            item {
                Card {
                    channels.forEachIndexed { i, ch ->
                        if (i > 0) HorizontalDivider(color = Molly.Outline)
                        Row(Modifier.fillMaxWidth().clickable { onEdit(ch.key) }.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            ChannelBadge(ch.iconPath, ch.color)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(ch.name, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.width(6.dp))
                                    Text(levelLabel(ch.level), color = Molly.OnPinkContainer, style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Molly.PinkContainer).padding(horizontal = 8.dp, vertical = 2.dp))
                                }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("今日 ${counts.firstOrNull { it.key == ch.key }?.count ?: 0}", fontWeight = FontWeight.Bold)
                                Text("${rules.count { it.target == ch.key }} 條規則", color = Molly.TextDim, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            item { Text("固定分類", color = Molly.TextDim, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp)) }
            item {
                Card {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        ChannelBadge(TakeoverIcons.HOURGLASS, 0xFF3A3640)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("待定", fontWeight = FontWeight.Bold)
                            Text("規則都沒命中 · 靜音放在通知欄最底", color = Molly.TextDim, style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = cfg?.showPending ?: true, onCheckedChange = { v -> scope.launch { c.settings.setShowPending(v) } })
                    }
                    HorizontalDivider(color = Molly.Outline)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        ChannelBadge(TakeoverIcons.ARCHIVE, 0xFF3A3640)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("垃圾", fontWeight = FontWeight.Bold)
                            Text("促銷、新聞、天氣 · 只存記錄不顯示，經 MCP 拿", color = Molly.TextDim, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChannelEditScreen(c: AppContainer, key: String?, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val dao = c.db.takeover()
    var loaded by remember { mutableStateOf(key == null) }
    var orig by remember { mutableStateOf<TakeoverChannelEntity?>(null) }
    var name by remember { mutableStateOf("") }
    var icon by remember { mutableStateOf(TakeoverIcons.presets.first().second) }
    var color by remember { mutableStateOf(TakeoverIcons.colors.first()) }
    var level by remember { mutableStateOf("ring") }
    var customPath by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    LaunchedEffect(key) {
        if (key != null) dao.channel(key)?.let { orig = it; name = it.name; icon = it.iconPath; color = it.color; level = it.level }
        loaded = true
    }
    if (!loaded) return
    fun current(): TakeoverChannelEntity {
        val o = orig
        return o?.copy(name = name.trim(), iconPath = icon, color = color, level = level)
            ?: TakeoverChannelEntity("c${System.currentTimeMillis().toString(36)}", name.trim(), icon, color, level, 1000)
    }

    Column(Modifier.fillMaxSize()) {
        Bar(if (orig == null) "新分類" else "編輯分類", onBack) {
            if (orig != null) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, "刪除分類") }
            TextButton(enabled = name.isNotBlank(), onClick = {
                scope.launch { c.takeover.saveChannel(current()); onBack() }
            }) { Text("儲存") }
        }
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Preview, as it shows in the shade.
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Molly.SurfaceHigh).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ChannelBadge(icon, color, 24.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("MollyHub · ${name.ifBlank { "分類" }} · App", color = Molly.TextDim, style = MaterialTheme.typography.labelMedium)
                }
                Text("通知標題", fontWeight = FontWeight.Bold)
                Text("通知內容", color = Molly.TextDim)
            }
            OutlinedTextField(name, { name = it }, label = { Text("名稱") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Text("白色 icon（通知欄小圖示）", color = Molly.TextDim, style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TakeoverIcons.presets.forEach { (n, p) ->
                    val sel = p == icon
                    Box(
                        Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(if (sel) channelColors(color).first else Molly.Surface)
                            .border(if (sel) BorderStroke(2.dp, Molly.Pink) else BorderStroke(1.dp, Molly.Outline), RoundedCornerShape(12.dp))
                            .clickable { icon = p },
                        contentAlignment = Alignment.Center,
                    ) { LineIcon(p, 20.dp, if (sel) channelColors(color).second else Molly.TextSoft) }
                }
            }
            // Search the whole Lucide set (2,000+ line icons).
            val ctx = androidx.compose.ui.platform.LocalContext.current
            var lq by remember { mutableStateOf("") }
            val found by androidx.compose.runtime.produceState(emptyList<app.mollyhub.takeover.LucideIcons.Icon>(), lq) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.mollyhub.takeover.LucideIcons.search(ctx, lq) }
            }
            OutlinedTextField(lq, { lq = it }, label = { Text("搜尋更多 icon（Lucide）") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("例如 truck、bell、貨車") },
                supportingText = { Text(if (lq.isBlank()) "英文名或標籤最準，也認得一些中文字" else if (found.isEmpty()) "找不到" else "${found.size} 個結果" + if (found.size >= 60) "（只顯示前 60 個）" else "") })
            if (found.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                found.forEach { ic ->
                    val sel = ic.path == icon
                    Box(
                        Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(if (sel) channelColors(color).first else Molly.Surface)
                            .border(if (sel) BorderStroke(2.dp, Molly.Pink) else BorderStroke(1.dp, Molly.Outline), RoundedCornerShape(12.dp))
                            .clickable { icon = ic.path },
                        contentAlignment = Alignment.Center,
                    ) { LineIcon(ic.path, 20.dp, if (sel) channelColors(color).second else Molly.TextSoft) }
                }
            }
            OutlinedTextField(customPath, { customPath = it }, label = { Text("自訂 SVG path（24×24，可留空）") },
                supportingText = { Text("貼上 SVG 的 d=\"…\" 內容，按「用這個」") }, modifier = Modifier.fillMaxWidth(),
                trailingIcon = { TextButton(enabled = customPath.isNotBlank(), onClick = { icon = customPath.trim() }) { Text("用這個") } })
            Text("強調色", color = Molly.TextDim, style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TakeoverIcons.colors.forEach { col ->
                    // Light mode shows the colour as it is used: tint fill, accent outline (= icon line colour). Picked = outer ring.
                    val (fill, ink) = channelColors(col)
                    Box(Modifier.size(40.dp).clip(CircleShape)
                        .border(2.dp, if (col == color) Molly.Text else Color.Transparent, CircleShape)
                        .clickable { color = col }.padding(5.dp).clip(CircleShape)
                        .background(if (Molly.light) fill else Color(col))
                        .border(if (Molly.light) 2.dp else 0.dp, if (Molly.light) ink else Color.Transparent, CircleShape))
                }
            }
            Text("提醒方式", color = Molly.TextDim, style = MaterialTheme.typography.labelLarge)
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Molly.Surface)) {
                listOf("pop" to "響＋彈出", "ring" to "只響", "quiet" to "靜音").forEach { (k, l) ->
                    Row(Modifier.fillMaxWidth().clickable { level = k }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = level == k, onClick = { level = k })
                        Text(l)
                    }
                }
            }
            OutlinedButton(enabled = name.isNotBlank(), onClick = {
                scope.launch { val ch = current(); c.takeover.saveChannel(ch); orig = dao.channel(ch.key); c.takeover.testPost(orig ?: ch) }
            }, modifier = Modifier.fillMaxWidth()) { Text("儲存並試發一條") }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("刪除「${orig?.name}」？") },
            text = { Text("指向這個分類的規則會一起刪除，之後命中不了的通知會變成待定。") },
            confirmButton = { TextButton(onClick = { scope.launch { orig?.let { c.takeover.deleteChannel(it.key) }; onBack() } }) { Text("刪除", color = Molly.Pink) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }
}

// ───────────────────────── 規則庫 ─────────────────────────

/** A short title for a rule: its note when short, else made from the app / channel / first keyword. */
private fun ruleTitle(r: TakeoverRuleEntity, label: (String) -> String): String {
    r.note?.trim()?.takeIf { it.isNotEmpty() && it.length <= 24 }?.let { return it }
    val app = r.packageName?.let(label)
    return when (r.kind) {
        "app" -> app ?: "整個 app"
        "channel" -> "${app ?: "所有 app"} · ${r.pattern}"
        "keyword" -> r.pattern.split('|').map { it.trim() }.filter { it.isNotEmpty() }.let { k ->
            (k.firstOrNull() ?: "關鍵字") + if (k.size > 1) " 等 ${k.size} 個" else ""
        }
        else -> "${app ?: "所有 app"} · 正則"
    }
}

private fun rulePattern(r: TakeoverRuleEntity) = when (r.kind) { "app" -> r.packageName ?: ""; "channel" -> "channel = ${r.pattern}"; else -> r.pattern }

@Composable
private fun SourceTag(source: String) {
    val (bg, fg) = when (source) {
        "mcp" -> app.mollyhub.ui.theme.dl(0xFF1C2E4A, 0xFFE3EAFB) to app.mollyhub.ui.theme.dl(0xFFAFC8FF, 0xFF2F4FA0)
        "fix" -> app.mollyhub.ui.theme.dl(0xFF4A3A12, 0xFFFFEBC7) to app.mollyhub.ui.theme.dl(0xFFFFD58A, 0xFF8A5A00)
        else -> Molly.SurfaceHigh to Molly.TextSoft
    }
    Text(sourceLabel(source), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = fg,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 6.dp, vertical = 1.dp))
}

/** 通知規則庫 (same layout as 47a): ① 代發 ② 垃圾 ③ 都不中 → 待定, no card backgrounds. */
@Composable
fun TakeoverRulesScreen(c: AppContainer, onBack: () -> Unit, onPending: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    val dao = c.db.takeover()
    val context = androidx.compose.ui.platform.LocalContext.current
    val rules by dao.observeRules().collectAsState(initial = emptyList())
    val channels by dao.observeChannels().collectAsState(initial = emptyList())
    val apps by c.notifications.observeApps().collectAsState(initial = emptyList())
    val pending by remember { dao.observePending(weekAgo(), 300) }.collectAsState(initial = emptyList())
    val hits by remember { dao.observeRuleHits(weekAgo()) }.collectAsState(initial = emptyList())
    var filter by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<TakeoverRuleEntity?>(null) }
    val byKey = channels.associateBy { it.key }
    val labels = apps.associate { it.packageName to it.label }
    val label = { p: String -> labels[p] ?: app.mollyhub.ui.common.appLabel(context, p) }
    val shown = rules.filter { filter == null || it.source == filter }

    Column(Modifier.fillMaxSize()) {
        Bar("規則庫", onBack) {
            IconButton(onClick = {
                editing = TakeoverRuleEntity(kind = "keyword", pattern = "", target = channels.firstOrNull()?.key ?: TakeoverRules.JUNK,
                    source = "me", sortOrder = (rules.maxOfOrNull { it.sortOrder } ?: 0) + 10, createdAt = System.currentTimeMillis())
            }) { Icon(Icons.Outlined.Add, "新增規則") }
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (listOf(null to "全部") + listOf("me" to "我加的", "mcp" to "MCP", "fix" to "誤判修正").sortedByDescending { (k, _) -> rules.count { it.source == k } }).forEach { (k, l) ->
                FilterChip(selected = filter == k, onClick = { filter = k },
                    label = { Text("$l ${if (k == null) rules.size else rules.count { it.source == k }}") })
            }
        }
        LazyColumn(Modifier.imePadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
            listOf(
                Triple("① 命中即代發（由上至下，先中先得）", true, shown.filter { it.target != TakeoverRules.JUNK }),
                Triple("② 垃圾（只存不顯示）", false, shown.filter { it.target == TakeoverRules.JUNK }),
            ).forEach { (title, first, list) ->
                item { Text(title, color = if (first) Molly.PinkText else Molly.TextDim, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 2.dp)) }
                if (list.isEmpty()) item { Text("沒有規則", color = Molly.Faint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) }
                itemsIndexed(list, key = { _, r -> r.id }) { i, r ->
                    if (i > 0) HorizontalDivider(color = Molly.Line, modifier = Modifier.padding(horizontal = 16.dp))
                    val ch = byKey[r.target]
                    Row(Modifier.fillMaxWidth().clickable { editing = r }.padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(ruleTitle(r, label), fontWeight = FontWeight.Bold, color = if (r.enabled) Molly.Text else Molly.TextDim,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            Text(rulePattern(r), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Molly.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                SourceTag(r.source)
                                Text(listOfNotNull(kindLabel(r.kind), if (r.kind == "app") null else r.packageName?.let(label) ?: "所有 app",
                                    if (!r.enabled) "已停用" else null).joinToString(" · "), fontSize = 11.sp, color = Molly.Muted, maxLines = 1)
                            }
                        }
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (ch == null) Text("垃圾", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Molly.Muted,
                                modifier = Modifier.border(1.dp, Molly.Faint, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
                            else {
                                val (cbg, cfg) = channelColors(ch.color)
                                Row(verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(cbg).padding(horizontal = 8.dp, vertical = 2.dp)) {
                                    LineIcon(ch.iconPath, 13.dp, cfg)
                                    Spacer(Modifier.width(4.dp))
                                    Text(ch.name, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = cfg)
                                }
                            }
                            Text("7 日 ${hits.firstOrNull { it.ruleId == r.id }?.count ?: 0}", fontSize = 11.sp, color = Molly.Muted)
                        }
                    }
                }
            }
            item {
                HorizontalDivider(color = Molly.Line, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                Text("③ 都不中 → 待定通知", color = Molly.WarnText, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 20.dp))
                Text(if (pending.isEmpty()) "最近 7 日沒有待定" else "最近 7 日 ${pending.size} 條待定 ›", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim,
                    modifier = Modifier.clickable(enabled = pending.isNotEmpty(), onClick = onPending).padding(horizontal = 20.dp, vertical = 4.dp))
                Text("管家 bot 經 MCP（takeover_pending_list）拿待定通知歸納新規則。",
                    color = Molly.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            }
        }
    }
    editing?.let { r ->
        RuleDialog(r, channels, onDismiss = { editing = null }, onDelete = if (r.id != 0L) ({ scope.launch { dao.deleteRule(r.id) }; editing = null }) else null) { saved ->
            scope.launch { dao.upsertRule(saved) }; editing = null
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RuleDialog(r: TakeoverRuleEntity, channels: List<TakeoverChannelEntity>, onDismiss: () -> Unit, onDelete: (() -> Unit)?, onSave: (TakeoverRuleEntity) -> Unit) {
    var kind by remember { mutableStateOf(r.kind) }
    var pattern by remember { mutableStateOf(r.pattern) }
    var pkg by remember { mutableStateOf(r.packageName ?: "") }
    var target by remember { mutableStateOf(r.target) }
    var enabled by remember { mutableStateOf(r.enabled) }
    var order by remember { mutableStateOf(r.sortOrder.toString()) }
    val err = TakeoverRules.validate(kind, pattern, pkg.ifBlank { null })
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (r.id == 0L) "新增規則" else "編輯規則") },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TakeoverRules.KINDS.forEach { k -> FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(kindLabel(k)) }) }
                }
                if (kind != "app") OutlinedTextField(pattern, { pattern = it }, label = { Text(when (kind) { "keyword" -> "關鍵字（多個用 | 分隔）"; "regex" -> "正則"; else -> "channelId" }) })
                OutlinedTextField(pkg, { pkg = it }, singleLine = true, label = { Text(if (kind == "app") "套件名" else "只限套件名（可留空）") })
                Text("去向", color = Molly.TextDim, style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    channels.forEach { ch -> FilterChip(selected = target == ch.key, onClick = { target = ch.key }, label = { Text(ch.name) }) }
                    FilterChip(selected = target == TakeoverRules.JUNK, onClick = { target = TakeoverRules.JUNK }, label = { Text("垃圾") })
                }
                OutlinedTextField(order, { order = it.filter(Char::isDigit) }, singleLine = true, label = { Text("排序（越小越先）") },
                    keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                Row(verticalAlignment = Alignment.CenterVertically) { Text("啟用", Modifier.weight(1f)); Switch(enabled, { enabled = it }) }
                if (err != null && (pattern.isNotEmpty() || kind == "app")) Text(err, color = Molly.Warn, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = err == null, onClick = {
                onSave(r.copy(kind = kind, pattern = if (kind == "app") "" else pattern.trim(), packageName = pkg.trim().ifBlank { null },
                    target = target, enabled = enabled, sortOrder = order.toIntOrNull() ?: r.sortOrder))
            }) { Text("儲存") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("刪除", color = Molly.Pink) }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

// ───────────────────────── 待定 ─────────────────────────

/** 待定通知 (same pattern as board 47): grouped by app + channel; one tap handles the whole group, then 建規則 / 復原. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun TakeoverPendingScreen(c: AppContainer, snackbar: SnackbarHostState, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val dao = c.db.takeover()
    val pending by remember { dao.observePending(weekAgo(), 300) }.collectAsState(initial = emptyList())
    val channels by dao.observeChannels().collectAsState(initial = emptyList())
    val cfg by c.settings.takeover.collectAsState(initial = null)
    var offer by remember { mutableStateOf<app.mollyhub.ui.common.UndoOffer?>(null) }
    var other by remember { mutableStateOf<List<NotificationEntity>?>(null) }
    val groups = pending.groupBy { it.packageName to it.channelId }
    val suggestions by produceState(emptyMap<String, List<String>>(), groups.keys.map { it.first }.toSet()) {
        value = groups.keys.map { it.first }.distinct().associateWith { pkg -> dao.routesFor(pkg).mapNotNull { it.key }.take(2) }
    }
    val nameOf = { key: String -> if (key == TakeoverRules.JUNK) "垃圾" else channels.firstOrNull { it.key == key }?.name ?: key }

    fun classify(list: List<NotificationEntity>, target: String) {
        scope.launch {
            val junk = target == TakeoverRules.JUNK
            list.forEach { dao.setRoute(it.id, if (junk) TakeoverRules.ROUTE_JUNK else TakeoverRules.ROUTE_REPOSTED, target.takeIf { !junk }, null) }
            val n = list.first()
            val what = n.channelId?.let { "${n.appLabel} · $it" } ?: "${n.appLabel}（整個 app）"
            offer = app.mollyhub.ui.common.UndoOffer("已歸入「${nameOf(target)}」${if (list.size > 1) "（${list.size} 條）" else ""}。以後「$what」都這樣？",
                onRule = {
                    scope.launch {
                        dao.upsertRule(TakeoverRuleEntity(
                            kind = if (n.channelId != null) "channel" else "app", pattern = n.channelId ?: "", packageName = n.packageName,
                            target = target, source = "fix", sortOrder = 5, createdAt = System.currentTimeMillis(),
                        ))
                    }
                },
                onUndo = { scope.launch { list.forEach { dao.setRoute(it.id, TakeoverRules.ROUTE_PENDING, null, null) } } })
        }
    }

    fun makeNative(list: List<NotificationEntity>) {
        scope.launch {
            val v = cfg ?: return@launch
            val n = list.first()
            if (v.mode == TakeoverRules.MODE_WHITELIST) c.settings.setNativeApp(n.packageName, true) else c.settings.setManagedApp(n.packageName, false)
            list.forEach { dao.setRoute(it.id, TakeoverRules.ROUTE_NATIVE, null, null) }
            offer = app.mollyhub.ui.common.UndoOffer("${n.appLabel} 之後會照常顯示原生通知", onRule = null, onUndo = {
                scope.launch {
                    if (v.mode == TakeoverRules.MODE_WHITELIST) c.settings.setNativeApp(n.packageName, false) else c.settings.setManagedApp(n.packageName, true)
                    list.forEach { dao.setRoute(it.id, TakeoverRules.ROUTE_PENDING, null, null) }
                }
            })
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Bar("待定通知 · ${pending.size}", onBack)
            LazyColumn(Modifier.imePadding(), contentPadding = PaddingValues(bottom = 96.dp)) {
                item {
                    Text(if (pending.isEmpty()) "最近 7 日沒有待定通知。" else "沒有規則對得上的通知。管家 bot 可經 MCP 拿這裡的通知歸納新規則；你點過的會當作「誤判修正」樣本。",
                        color = Molly.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
                }
                groups.entries.forEach { (key, list) ->
                    item(key = "${key.first}|${key.second}") {
                        val n0 = list.first()
                        HorizontalDivider(color = Molly.Line, modifier = Modifier.padding(horizontal = 16.dp))
                        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                AppIcon(n0.packageName, size = 24.dp)
                                Text(n0.appLabel, fontWeight = FontWeight.Bold)
                                Text(key.second?.let { "channel: $it" } ?: "", Modifier.weight(1f), color = Molly.Muted, fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                            }
                            list.take(3).forEach { n ->
                                Row(Modifier.padding(start = 34.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(listOfNotNull((n.conversationTitle ?: n.title)?.takeIf { it.isNotBlank() }, (n.bigText ?: n.text)?.takeIf { it.isNotBlank() }).joinToString("：")
                                        .ifBlank { "（沒有內容）" }, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                    Text(Instant.ofEpochMilli(n.postedAt).atZone(ZoneId.systemDefault()).format(timeFmt), color = Molly.TextDim, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            if (list.size > 3) Text("還有 ${list.size - 3} 條", color = Molly.Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 34.dp))
                            FlowRow(Modifier.padding(start = 34.dp, top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                val sug = (suggestions[key.first].orEmpty() + TakeoverRules.JUNK).distinct()
                                    .filter { it == TakeoverRules.JUNK || channels.any { ch -> ch.key == it } }.take(3)
                                sug.forEachIndexed { i, t ->
                                    app.mollyhub.ui.common.PillButton("→ ${nameOf(t)}" + if (list.size > 1) "（${list.size}）" else "", filled = i == 0 && t != TakeoverRules.JUNK) { classify(list, t) }
                                }
                                app.mollyhub.ui.common.PillButton("其他…", accent = true) { other = list }
                            }
                        }
                    }
                }
            }
        }
        offer?.let { o -> app.mollyhub.ui.common.UndoBar(o, onDone = { if (offer?.key == o.key) offer = null }, modifier = Modifier.align(Alignment.BottomCenter)) }
    }

    other?.let { list ->
        ModalBottomSheet(onDismissRequest = { other = null }, containerColor = Molly.Surface) {
            Column(Modifier.padding(bottom = 24.dp)) {
                Text("${list.first().appLabel}${list.first().channelId?.let { " · $it" } ?: ""}（${list.size} 條）送去…", style = MaterialTheme.typography.labelMedium,
                    color = Molly.Muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
                (channels.map { it.key to it.name } + (TakeoverRules.JUNK to "垃圾")).forEach { (k, n) ->
                    Text("→ $n", modifier = Modifier.fillMaxWidth().clickable { other = null; classify(list, k) }.padding(horizontal = 20.dp, vertical = 12.dp))
                }
                HorizontalDivider(color = Molly.Line)
                Text("→ 原生放行（這個 app 以後不託管）", modifier = Modifier.fillMaxWidth().clickable { other = null; makeNative(list) }.padding(horizontal = 20.dp, vertical = 12.dp))
            }
        }
    }
}
