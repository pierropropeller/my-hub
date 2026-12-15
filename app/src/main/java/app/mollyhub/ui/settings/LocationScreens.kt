package app.mollyhub.ui.settings

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.mollyhub.AppContainer
import androidx.health.connect.client.PermissionController
import app.mollyhub.location.SavedPlaceEntity
import app.mollyhub.location.StepsImport
import app.mollyhub.location.TrackerService
import app.mollyhub.ui.theme.Molly
import app.mollyhub.ui.timeline.RenamePlaceDialog
import kotlinx.coroutines.launch

/** 設定 › 位置與步數 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocationSettingsScreen(c: AppContainer, onBack: () -> Unit, onPermissions: () -> Unit, onTrackStyle: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cfg by c.settings.location.collectAsState(initial = null)
    val places by c.location.observePlaces().collectAsState(initial = emptyList())
    var fine by remember { mutableStateOf(TrackerService.hasLocation(context)) }
    var bg by remember { mutableStateOf(TrackerService.hasBackgroundLocation(context)) }
    var act by remember { mutableStateOf(TrackerService.hasActivity(context)) }
    var todayPoints by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        fine = TrackerService.hasLocation(context); bg = TrackerService.hasBackgroundLocation(context); act = TrackerService.hasActivity(context)
        scope.launch { TrackerService.sync(context) }
        onPauseOrDispose { }
    }
    LaunchedEffect(cfg) {
        val start = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        todayPoints = c.db.location().pointCountSince(start)
    }
    val activityLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        act = ok
        scope.launch { c.settings.setStepsEnabled(ok); TrackerService.sync(context) }
    }
    // 補入過去步數: one Health Connect read, then the permission is handed back.
    var importing by remember { mutableStateOf(false) }
    var importNote by remember { mutableStateOf<String?>(null) }
    fun runImport() {
        importing = true
        scope.launch {
            importNote = when (val r = c.stepsImport.run()) {
                is StepsImport.Result.Done ->
                    if (r.steps == 0L) "Health Connect 沒有過去 30 日的步數記錄。權限已自動撤銷。"
                    else "已補入 ${r.days} 日、共 ${"%,d".format(r.steps)} 步。Health Connect 權限已自動撤銷，之後照常用手機計步感應器。"
                StepsImport.Result.NotInstalled -> "這部手機沒有 Health Connect。"
                StepsImport.Result.NoPermission -> "沒有授權讀取步數，未補入。"
                is StepsImport.Result.Failed -> "補入失敗：${r.message}"
            }
            importing = false
        }
    }
    val hcLauncher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        if (granted.containsAll(c.stepsImport.permissions)) runImport() else importNote = "沒有授權讀取步數，未補入。"
    }
    var renaming by remember { mutableStateOf<SavedPlaceEntity?>(null) }
    var othersOpen by remember { mutableStateOf(false) }
    renaming?.let { p ->
        RenamePlaceDialog(p.name, onDismiss = { renaming = null }) { n -> scope.launch { c.location.renamePlace(p, n) }; renaming = null }
    }
    val s = cfg ?: return

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("位置與步數", fontWeight = FontWeight.SemiBold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") } },
        )
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Card {
                SwitchRow(
                    "記錄位置軌跡",
                    when {
                        s.enabled && !fine -> "未允許位置權限 · 點這裡設定"
                        s.enabled && !bg -> "未選「一律允許」，關掉 app 後會停 · 點這裡設定"
                        s.enabled -> "今日已記錄 $todayPoints 點 · 靜止時自動暫停"
                        else -> "時間線上方顯示當日軌跡和停留地點"
                    },
                    s.enabled,
                    warn = s.enabled && (!fine || !bg),
                    onClickText = if (s.enabled && (!fine || !bg)) onPermissions else null,
                ) { on ->
                    scope.launch {
                        c.settings.setLocationEnabled(on)
                        if (on && (!fine || !bg)) onPermissions() else TrackerService.sync(context)
                    }
                }
                Divider()
                SwitchRow(
                    "記錄步數",
                    if (s.steps && !act) "未允許「體能活動」權限" else "來源：手機計步感應器",
                    s.steps,
                    warn = s.steps && !act,
                ) { on ->
                    if (on && !act) activityLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                    else scope.launch { c.settings.setStepsEnabled(on); TrackerService.sync(context) }
                }
                Divider()
                SwitchRow("在地圖顯示模擬定位", "預設隱藏，只在時間線留一行灰色記錄", s.showMock) { on ->
                    scope.launch { c.settings.setShowMock(on) }
                }
            }

            val track by c.features.trackStyle.collectAsState(initial = null)
            Card {
                Row(Modifier.fillMaxWidth().clickable(onClick = onTrackStyle).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("軌跡樣式", fontWeight = FontWeight.SemiBold)
                        Text(track?.let { t ->
                            listOf(mapOf("line" to "實線", "feet" to "腳印", "dot" to "圓點", "heart" to "愛心", "img" to "自己的圖片")[t.kind] ?: "實線",
                                listOf("折線", "少少圓", "很順")[t.smooth.coerceIn(0, 2)]).plus(if (t.fade) listOf("越早越淡") else emptyList()).joinToString(" · ")
                        } ?: "", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                    }
                    Icon(androidx.compose.material.icons.Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Molly.TextDim)
                }
            }

            Card {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("記錄間隔", fontWeight = FontWeight.SemiBold)
                        Text("移動時每隔多久記一點，靜止時自動暫停", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                    }
                    OutlinedIconButton(onClick = { scope.launch { c.settings.setLocationInterval(s.intervalMin - 1) } }, enabled = s.intervalMin > 1) {
                        Icon(Icons.Outlined.Remove, "減少")
                    }
                    Text("${s.intervalMin} 分鐘", color = Molly.Pink, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp))
                    OutlinedIconButton(onClick = { scope.launch { c.settings.setLocationInterval(s.intervalMin + 1) } }, enabled = s.intervalMin < 30) {
                        Icon(Icons.Outlined.Add, "增加")
                    }
                }
            }

            Card {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("補入過去步數", fontWeight = FontWeight.SemiBold)
                        Text(
                            importNote ?: "一次性從 Health Connect 讀取過去 30 日的步數（例如 Google Fit 的記錄），讀完自動撤銷權限。",
                            style = MaterialTheme.typography.bodySmall, color = Molly.TextDim,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    TextButton(
                        enabled = !importing,
                        onClick = {
                            importNote = null
                            if (!c.stepsImport.available()) importNote = "這部手機沒有 Health Connect。"
                            else hcLauncher.launch(c.stepsImport.permissions)
                        },
                    ) { Text(if (importing) "補入中…" else "補入") }
                }
            }

            PeriodSection(c)

            Text("常去地點", color = Molly.Pink, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 4.dp))
            Card {
                if (places.isEmpty()) {
                    Text("還沒有。在時間線上長按任何地點都可以命名。",
                        style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, modifier = Modifier.padding(16.dp))
                }
                // 家 and 公司 stay on top; everything else (malls, border crossings…) folds away.
                val pinned = places.filter { it.name == "家" || it.name == "公司" }.sortedBy { if (it.name == "家") 0 else 1 }
                val others = places.filter { it !in pinned }.sortedBy { it.name }
                @Composable fun PlaceRow(p: SavedPlaceEntity) {
                    Row(Modifier.fillMaxWidth().clickable { renaming = p }.padding(start = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(p.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { scope.launch { c.location.deletePlace(p) } }) { Icon(Icons.Outlined.DeleteOutline, "刪除", tint = Molly.TextDim) }
                    }
                }
                pinned.forEachIndexed { i, p -> if (i > 0) Divider(); PlaceRow(p) }
                if (others.isNotEmpty()) {
                    if (pinned.isNotEmpty()) Divider()
                    Row(Modifier.fillMaxWidth().clickable { othersOpen = !othersOpen }.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("其他地點", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text("${others.size} 個", color = Molly.TextDim, style = MaterialTheme.typography.bodySmall)
                        Icon(if (othersOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (othersOpen) "收起" else "展開",
                            tint = Molly.TextDim, modifier = Modifier.padding(start = 6.dp))
                    }
                    if (othersOpen) others.forEach { p -> Divider(); PlaceRow(p) }
                }
            }
            Text(
                "停留 10 分鐘以上的地方會自動成為「地點」，預設顯示街道地址。在時間線上長按地點可以命名，之後再到附近 150 m 內會自動套用。點這裡的地點可以改名。",
                style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

/** 時間線設定 › 生理期: drops on/off, the mid-cycle marks, default cycle, the Notion Period/Log link. */
@Composable
private fun PeriodSection(c: AppContainer) {
    val scope = rememberCoroutineScope()
    val p by c.period.settings.collectAsState()
    val err by c.period.error.collectAsState()
    val entries by c.period.entries.collectAsState()
    var syncing by remember { mutableStateOf(false) }
    var editingDb by remember { mutableStateOf(false) }
    val st = remember(entries, p) { c.period.status() }
    Text("生理期", color = Molly.Pink, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 4.dp))
    Card {
        SwitchRow("顯示生理期水滴", "週曆和月曆右上角：紅水滴是經期，虛線水滴是預計", p.show) { on -> c.period.updateSettings { it.copy(show = on) } }
        Divider()
        SwitchRow("顯示排卵期", "紫點是中段窗，圈點是排卵日（下次經期前 14 日推算）", p.ovulation) { on -> c.period.updateSettings { it.copy(ovulation = on) } }
        Divider()
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("預設週期", fontWeight = FontWeight.SemiBold)
                Text("最近的週期不正常（少過 21 或多過 45 日）又沒有其他記錄時才用。目前用 ${st.cycle} 日",
                    style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            }
            OutlinedIconButton(onClick = { c.period.updateSettings { it.copy(defaultCycle = it.defaultCycle - 1) } }, enabled = p.defaultCycle > 21) {
                Icon(Icons.Outlined.Remove, "減少")
            }
            Text("${p.defaultCycle} 日", color = Molly.Pink, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp))
            OutlinedIconButton(onClick = { c.period.updateSettings { it.copy(defaultCycle = it.defaultCycle + 1) } }, enabled = p.defaultCycle < 45) {
                Icon(Icons.Outlined.Add, "增加")
            }
        }
        Divider()
        Row(Modifier.fillMaxWidth().clickable { editingDb = true }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Notion Period/Log", fontWeight = FontWeight.SemiBold)
                val at = c.period.pulledAt.takeIf { it > 0 }?.let { java.text.SimpleDateFormat("M/d HH:mm", java.util.Locale.getDefault()).format(java.util.Date(it)) }
                Text(err?.let { "同步失敗：$it" } ?: listOfNotNull("${entries.count { !it.deleted }} 筆", at?.let { "上次同步 $it" }).joinToString(" · ") + " · 點這裡改連結",
                    style = MaterialTheme.typography.bodySmall, color = if (err != null) Molly.Warn else Molly.TextDim)
            }
            TextButton(enabled = !syncing, onClick = { syncing = true; scope.launch { runCatching { c.period.sync() }; syncing = false } }) {
                Text(if (syncing) "同步中…" else "立即同步")
            }
        }
    }
    Text("記錄在手機和 Notion 兩邊都可以改：管家用 period_save 記、在 Notion 直接加行也可以。每次有新一次，上一行的 Cycle 會自動填好。",
        style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, modifier = Modifier.padding(horizontal = 4.dp))

    if (editingDb) {
        var v by remember { mutableStateOf(p.notionDb) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { editingDb = false },
            title = { Text("生理期資料庫連結") },
            text = { androidx.compose.material3.OutlinedTextField(v, { v = it }, singleLine = true, placeholder = { Text("貼上 Notion 資料庫連結") }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                TextButton(enabled = app.mollyhub.notion.NotionClient.parseId(v) != null, onClick = {
                    c.period.updateSettings { it.copy(notionDb = v.trim()) }
                    editingDb = false
                    syncing = true; scope.launch { runCatching { c.period.sync() }; syncing = false }
                }) { Text("儲存") }
            },
            dismissButton = { TextButton(onClick = { editingDb = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Molly.Surface)) { content() }
}

@Composable
private fun Divider() = Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Molly.Outline))

@Composable
private fun SwitchRow(title: String, sub: String, checked: Boolean, warn: Boolean = false, onClickText: (() -> Unit)? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).then(if (onClickText != null) Modifier.clickable(onClick = onClickText) else Modifier)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = if (warn) Molly.Warn else Molly.TextDim)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** The "prominent disclosure" Google Play requires before asking for background location, and the 3 grants. */
@Composable
fun LocationPermissionsScreen(c: AppContainer, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var fine by remember { mutableStateOf(TrackerService.hasLocation(context)) }
    var bg by remember { mutableStateOf(TrackerService.hasBackgroundLocation(context)) }
    var act by remember { mutableStateOf(TrackerService.hasActivity(context)) }
    fun refresh() {
        fine = TrackerService.hasLocation(context); bg = TrackerService.hasBackgroundLocation(context); act = TrackerService.hasActivity(context)
        scope.launch { TrackerService.sync(context) }
    }
    LifecycleResumeEffect(Unit) { refresh(); onPauseOrDispose { } }
    val fineLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }
    val bgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        refresh()
        // Some phones answer "denied" without showing the page: open the app's settings instead.
        if (!ok && !TrackerService.hasBackgroundLocation(context)) {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
    val actLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        refresh(); if (ok) scope.launch { c.settings.setStepsEnabled(true); TrackerService.sync(context) }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
        IconButton(onClick = onDone, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.Outlined.Close, "關閉", tint = Molly.TextDim) }
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(Molly.PinkContainer), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Place, null, tint = Molly.OnPinkContainer, modifier = Modifier.size(32.dp))
        }
        Text("記錄每日路線和步數", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
        Text(
            "MollyHub 會在背景記錄你的位置，即使 app 關閉或未在使用中，用來畫出時間線上的當日軌跡和停留地點。資料只存在這部手機，經你自己的 MCP 讀取，不會上傳到任何伺服器。",
            style = MaterialTheme.typography.bodyMedium, color = Molly.TextDim,
        )
        Spacer(Modifier.height(20.dp))
        val steps = listOf(
            Triple("位置：使用 app 時允許", "系統彈窗，選「精確位置」。", fine),
            Triple("位置：一律允許", "Android 不容許彈窗直接給，要在系統設定的「位置」頁手動改。", bg),
            Triple("步數：體能活動", "直接讀手機內建計步感應器，不經 Health Connect。只能從授權當刻開始記錄。", act),
        )
        val next = steps.indexOfFirst { !it.third }
        steps.forEachIndexed { i, (title, desc, done) ->
            Row(
                Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(18.dp)).background(Molly.Surface)
                    .then(if (i == next) Modifier.border(1.dp, Molly.PinkContainer, RoundedCornerShape(18.dp)) else Modifier)
                    .padding(14.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(when { done -> Molly.OkBg; i == next -> Molly.Pink; else -> Molly.ChipLine }),
                    contentAlignment = Alignment.Center,
                ) { Text("${i + 1}", fontWeight = FontWeight.Bold, color = when { done -> Molly.OkOnBg; i == next -> Molly.OnPink; else -> Molly.TextDim }) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.SemiBold)
                    Text(desc, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                }
                Text(when { done -> "已完成"; i == next -> "下一步"; else -> "" }, style = MaterialTheme.typography.labelMedium,
                    color = if (done) Molly.Ok else Molly.Pink, modifier = Modifier.padding(top = 4.dp))
            }
        }
        Spacer(Modifier.height(16.dp))
        val (label, action) = when (next) {
            0 -> "允許位置權限" to { fineLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }
            1 -> "前往系統設定：選「一律允許」" to { bgLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
            2 -> "允許體能活動（步數）" to { actLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION) }
            else -> "完成" to onDone
        }
        Button(onClick = action, modifier = Modifier.fillMaxWidth().height(52.dp), colors = ButtonDefaults.buttonColors(containerColor = Molly.Pink, contentColor = Molly.OnPink)) {
            Text(label, fontWeight = FontWeight.Bold)
        }
        if (next in 0..1) TextButton(onClick = {
            scope.launch { c.settings.setLocationEnabled(false); if (act) c.settings.setStepsEnabled(true); TrackerService.sync(context) }
            if (!act) actLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION) else onDone()
        }, modifier = Modifier.fillMaxWidth()) { Text("暫時不要，只記錄步數", color = Molly.TextDim) }
        if (next == 2) TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("略過，不記錄步數", color = Molly.TextDim) }
    }
}
