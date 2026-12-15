package app.mollyhub.ui.backup

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.mollyhub.AppContainer
import app.mollyhub.MollyHubApp
import app.mollyhub.backup.BackupManifest
import app.mollyhub.backup.BackupProgress
import app.mollyhub.backup.ExportOptions
import app.mollyhub.backup.ExportSummary
import app.mollyhub.ui.common.Permissions
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Card get() = Molly.Card
private val Line get() = Molly.Line
private val ProgressBg get() = Molly.PinkTint
private val OkBg get() = Molly.OkBg
private val WarnBg get() = Molly.WarnBg

private fun mb(bytes: Long): String = when {
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0).replace(".0 ", " ")
    bytes >= 1_000 -> "${bytes / 1_000} KB"
    else -> "$bytes B"
}

@Composable
private fun CardBox(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Card), content = content)
}

@Composable
private fun Row2(first: Boolean, content: @Composable () -> Unit) {
    if (!first) HorizontalDivider(color = Line)
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { content() }
}

@Composable
private fun ProgressCard(p: BackupProgress) {
    val pct = if (p.total > 0) (p.done * 100 / p.total) else 0
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(ProgressBg).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(p.stage, fontWeight = FontWeight.Bold, color = Molly.OnPinkContainer, modifier = Modifier.weight(1f))
            if (p.total > 0) Text("$pct%", color = Molly.Pink)
        }
        if (p.total > 0) LinearProgressIndicator(progress = { p.done / p.total.toFloat() }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)))
        else LinearProgressIndicator(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)))
        Text("期間可以離開此頁", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
    }
}

@Composable
private fun Note(text: String, bg: Color, fg: Color) {
    Text(text, color = fg, style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(bg).padding(horizontal = 14.dp, vertical = 10.dp))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Header(title: String, onBack: (() -> Unit)?, badge: String? = null) {
    TopAppBar(
        title = { Text(title, fontWeight = FontWeight.Bold) },
        navigationIcon = { if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") } },
        actions = {
            if (badge != null) Text(badge, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelMedium, color = Molly.Pink,
                modifier = Modifier.padding(end = 16.dp).clip(RoundedCornerShape(13.dp)).background(ProgressBg).padding(horizontal = 10.dp, vertical = 4.dp))
        },
    )
}

// ------------------------------------------------------------------ export

@Composable
fun ExportScreen(c: AppContainer, onBack: () -> Unit) {
    val context = LocalContext.current
    val appScope = (context.applicationContext as MollyHubApp).appScope
    val state by c.backup.exportState.collectAsState()
    var summary by remember { mutableStateOf<ExportSummary?>(null) }
    var opts by remember { mutableStateOf(ExportOptions()) }
    var password by remember { mutableStateOf("") }
    var target by remember { mutableStateOf<Pair<Uri, String>?>(null) }
    LaunchedEffect(Unit) { summary = c.backup.summary() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) target = uri to c.backup.displayName(uri).first
    }

    Column(Modifier.fillMaxSize()) {
        Header("匯出資料", onBack)
        Column(Modifier.weight(1f).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val s = summary
            if (s != null) {
                val local = s.notifications - s.notificationsInNotion
                val perNotif = if (s.notifications > 0) s.notificationBytes / s.notifications else 700L
                @Composable
                fun section(title: String, hint: String) = Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, fontWeight = FontWeight.Bold, color = Molly.Pink, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                    Text(hint, style = MaterialTheme.typography.labelMedium, color = Molly.TextDim)
                }
                @Composable
                fun rows(list: List<Pair<Triple<String, String, Boolean>, ((Boolean) -> Unit)?>>) = Column {
                    list.forEachIndexed { i, (r, set) ->
                        Row2(i == 0) {
                            Checkbox(checked = r.third, onCheckedChange = set, enabled = !state.running && set != null)
                            Text(r.first, fontWeight = FontWeight.SemiBold, color = if (r.third) Molly.Text else Molly.TextDim, modifier = Modifier.weight(1f))
                            Text(r.second, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                        }
                    }
                }
                section("只在手機上", "一定要打包")
                rows(listOf<Pair<Triple<String, String, Boolean>, ((Boolean) -> Unit)?>>(
                    Triple("通知記錄：未同步的 ${"%,d".format(local)} 條", mb(local * perNotif), true) to null,
                    Triple("截圖：未同步的 ${s.shotsUnsynced} 張", mb(s.shotsUnsyncedBytes), true) to null,
                    Triple("App 時間線 ${"%,d".format(s.sessions)} 筆", "", true) to null,
                    Triple("分類與規則", "${s.categories} 個分類", true) to null,
                    Triple("截圖文字辨識結果", mb(s.ocrBytes), true) to null,
                    Triple("MCP 清單與連線設定", "${s.mcps} 個 MCP", true) to null,
                    Triple("密碼與 token", if (password.isNotEmpty()) "會加密" else "需設定匯出密碼", password.isNotEmpty()) to null,
                ))
                section("Notion 已有", "可以不打包，匯入時自動取回")
                rows(listOf<Pair<Triple<String, String, Boolean>, ((Boolean) -> Unit)?>>(
                    Triple("通知記錄：已在 Notion 的 ${"%,d".format(s.notificationsInNotion)} 條", mb(s.notificationsInNotion * perNotif), opts.notificationsSynced) to { v: Boolean -> opts = opts.copy(notificationsSynced = v) },
                    Triple("截圖：已在 Notion 的 ${s.shotsSynced} 張", mb(s.shotsSyncedBytes), opts.shotsSynced) to { v: Boolean -> opts = opts.copy(shotsSynced = v) },
                ))
            }
            OutlinedTextField(password, { password = it }, singleLine = true, enabled = !state.running,
                label = { Text("匯出密碼（選填，設定後才會一併搬走 token）") },
                placeholder = { Text("不設定則需在新 app 重新輸入 token") },
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())

            val est = s?.let {
                val perNotif = if (it.notifications > 0) it.notificationBytes / it.notifications else 700L
                (if (opts.notificationsSynced) it.notificationBytes else (it.notifications - it.notificationsInNotion) * perNotif) + (if (opts.shotsUnsynced) it.shotsUnsyncedBytes else 0) +
                    (if (opts.shotsSynced) it.shotsSyncedBytes else 0) + (if (opts.ocr) it.ocrBytes else 0)
            } ?: 0
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Card).padding(start = 14.dp, end = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val free = android.os.Environment.getExternalStorageDirectory().usableSpace
                    Text("儲存位置 · 預計 ${mb(est)} · 可用 ${mb(free)}", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                    Text(target?.second ?: "Download/MollyHub/${c.backup.defaultFileName()}", fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(onClick = { picker.launch(c.backup.defaultFileName()) }, enabled = !state.running) { Text("更改") }
            }

            when {
                state.running -> ProgressCard(state)
                state.result != null -> {
                    Note("已匯出到 ${state.result!!.where}（花了 ${state.result!!.seconds} 秒）。要還原時在「設定 › 同步與備份 › 從備份檔匯入」選這個檔案。", OkBg, Molly.OkOnBg)
                }
                state.error != null -> Note(state.error!!, WarnBg, Molly.WarnText)
            }
        }
        Column(Modifier.padding(16.dp)) {
            if (state.running) {
                OutlinedButton(onClick = { c.backup.cancelExport() }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("取消匯出") }
            } else {
                Button(onClick = {
                    c.backup.resetExport()
                    val (uri, where) = target ?: run {
                        val name = c.backup.defaultFileName()
                        val u = c.backup.createInDownloads(name) ?: return@Button
                        u to "Download/MollyHub/$name"
                    }
                    target = null
                    c.backup.startExport(appScope, uri, where, opts, password)
                }, enabled = summary != null, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text(if (state.result != null) "再匯出一次" else "開始匯出", fontWeight = FontWeight.ExtraBold) }
            }
        }
    }
}

// ------------------------------------------------------------------ import

@Composable
fun ImportScreen(c: AppContainer, onBack: () -> Unit) {
    val context = LocalContext.current
    val appScope = (context.applicationContext as MollyHubApp).appScope
    val scope = rememberCoroutineScope()
    val state by c.backup.importState.collectAsState()
    val restore by c.notionRestore.status.collectAsState()
    var uri by remember { mutableStateOf<Uri?>(null) }
    var manifest by remember { mutableStateOf<BackupManifest?>(null) }
    var readError by remember { mutableStateOf<String?>(null) }
    var password by remember { mutableStateOf("") }
    var overwrite by remember { mutableStateOf(false) }
    var existing by remember { mutableStateOf(0) }
    val notionCfg by c.config.notion.collectAsState(initial = null)
    val notionOn = notionCfg?.token?.isNotBlank() == true && notionCfg?.notificationsDb?.isNotBlank() == true
    var pullNotifs by remember { mutableStateOf(true) }
    var pullShots by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { existing = c.backup.existingNotifications() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u == null) return@rememberLauncherForActivityResult
        uri = u; readError = null; manifest = null
        c.backup.resetImport()
        scope.launch {
            runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { c.backup.peek(u) } }
                .onSuccess { manifest = it }.onFailure { readError = it.message ?: "讀不到這個檔案" }
        }
    }

    val result = state.result
    if (result != null) { ImportDone(c, state, restore.pending, restore.total, onBack); return }

    Column(Modifier.fillMaxSize()) {
        Header("從備份檔匯入", onBack)
        Column(Modifier.weight(1f).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val m = manifest
            if (m == null) {
                Text("選之前在「設定 › 同步與備份 › 匯出資料」做好的 .mhub 檔。", style = MaterialTheme.typography.bodyMedium, color = Molly.TextDim, modifier = Modifier.padding(4.dp))
                readError?.let { Note(it, WarnBg, Molly.WarnText) }
            } else {
                val fmt = SimpleDateFormat("M/d HH:mm", Locale.getDefault())
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Card).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Molly.PinkTint), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Description, null, tint = Molly.Pink)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(m.fileName, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${mb(m.fileBytes)} · ${fmt.format(Date(m.exportedAt))} 匯出" + if (m.encrypted) " · 已加密" else "", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                    }
                    OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !state.running) { Text("換檔案") }
                }
                Text("檔案內容", fontWeight = FontWeight.Bold, color = Molly.Pink, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
                val cnt = m.counts
                val day = SimpleDateFormat("M/d", Locale.getDefault())
                val rows = buildList {
                    if (cnt.optInt("notifications") > 0) add("通知記錄" to ("${"%,d".format(cnt.optInt("notifications"))} 條" +
                        (if (m.firstNotification != null && m.lastNotification != null) " · ${day.format(Date(m.firstNotification))}–${day.format(Date(m.lastNotification))}" else "")))
                    if (cnt.optInt("sessions") > 0) add("App 時間線" to "${"%,d".format(cnt.optInt("sessions"))} 筆")
                    add("截圖" to "${cnt.optInt("screenshots_packed")} 張在檔案內 · ${cnt.optInt("screenshots_notion")} 張從 Notion 取回")
                    if (cnt.optInt("categories") > 0) add("分類與規則" to "${cnt.optInt("categories")} 個分類")
                    add("MCP" to "${cnt.optInt("mcps")} 個 · 含連線設定")
                    add("密碼與 token" to if (m.encrypted) "已加密，需輸入密碼" else "沒有一併匯出")
                }
                CardBox { rows.forEachIndexed { i, (k, v) -> Row2(i == 0) { Text(k, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)); Text(v, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim) } } }
                val notifLeft = cnt.optInt("notifications_notion")
                val shotsLeft = cnt.optInt("screenshots_notion")
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("從 Notion 取回", fontWeight = FontWeight.Bold, color = Molly.Pink, modifier = Modifier.weight(1f))
                    Text(if (notionOn) "● Notion 已連接" else "Notion 未連接", style = MaterialTheme.typography.labelMedium, color = if (notionOn) Molly.Ok else Molly.TextDim)
                }
                CardBox {
                    Row2(true) {
                        Column(Modifier.weight(1f)) {
                            Text("通知記錄", fontWeight = FontWeight.SemiBold)
                            Text(if (notifLeft > 0) "${"%,d".format(notifLeft)} 條沒打包，從 Notion 補回" else "把 Notion 有、這裡沒有的補回來", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                        }
                        androidx.compose.material3.Switch(checked = pullNotifs && notionOn, onCheckedChange = { pullNotifs = it }, enabled = notionOn && !state.running)
                    }
                    Row2(false) {
                        Column(Modifier.weight(1f)) {
                            Text("每日截圖", fontWeight = FontWeight.SemiBold)
                            Text("$shotsLeft 張 · 背景慢慢下載", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                        }
                        androidx.compose.material3.Switch(checked = pullShots && notionOn, onCheckedChange = { pullShots = it }, enabled = notionOn && !state.running)
                    }
                }
                Text(if (notionOn) "備份檔沒打包的部分會從 Notion 下載回來，已經有的自動略過。" else "要從 Notion 補回，先在「同步與備份」連接 Notion；備份檔裡有 token 的話，匯入後也會自動連上。",
                    style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, modifier = Modifier.padding(horizontal = 4.dp))
                if (m.encrypted) OutlinedTextField(password, { password = it }, singleLine = true, label = { Text("匯出密碼") },
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(), enabled = !state.running)
                if (existing > 0) CardBox {
                    Text("這裡已有 ${"%,d".format(existing)} 條通知，要怎樣處理？", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, modifier = Modifier.padding(start = 14.dp, top = 10.dp))
                    listOf(false to "合併，重複的自動略過（推薦）", true to "以匯入檔為準，覆蓋這裡的資料").forEach { (v, label) ->
                        Row(Modifier.fillMaxWidth().clickable(enabled = !state.running) { overwrite = v }.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = overwrite == v, onClick = { overwrite = v }, enabled = !state.running)
                            Text(label, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                if (state.running) ProgressCard(state)
                state.error?.let { Note(it, WarnBg, Molly.WarnText) }
            }
        }
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            if (manifest == null) {
                Button(onClick = { picker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("選擇匯出檔", fontWeight = FontWeight.ExtraBold) }
            } else {
                Button(onClick = { c.backup.startImport(appScope, uri!!, password.takeIf { it.isNotEmpty() }, overwrite,
                    notionNotifs = pullNotifs && (notionOn || manifest!!.encrypted), notionShots = pullShots) },
                    enabled = !state.running && (!manifest!!.encrypted || password.isNotEmpty()),
                    modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("開始匯入", fontWeight = FontWeight.ExtraBold) }
            }
            TextButton(onClick = onBack, enabled = !state.running, modifier = Modifier.fillMaxWidth()) { Text(if (existing == 0) "略過，從空白開始" else "取消") }
        }
    }
}

@Composable
private fun ImportDone(c: AppContainer, state: BackupProgress, restorePending: Int, restoreTotal: Int, onDone: () -> Unit) {
    val context = LocalContext.current
    val r = state.result!!
    val pm = context.getSystemService(PowerManager::class.java)
    fun perms() = listOf(
        Triple("通知存取權", Permissions.notificationAccessGranted(context), Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)),
        Triple("無障礙服務（記得先允許受限制設定）", Permissions.screenshotServiceEnabled(context), Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)),
        Triple("使用情況存取權", Permissions.usageAccessGranted(context), Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)),
        Triple("電池用量：不受限制", pm.isIgnoringBatteryOptimizations(context.packageName),
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))),
    )
    var perms by remember { mutableStateOf(perms()) }
    val openA11y = app.mollyhub.ui.common.rememberAccessibilityOpener()
    LifecycleResumeEffect(Unit) { perms = perms(); onPauseOrDispose { } }

    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
            Box(Modifier.size(52.dp).clip(CircleShape).background(OkBg), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.CheckCircle, null, tint = Molly.Ok) }
            Spacer(Modifier.width(14.dp))
            Column {
                Text("匯入完成", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold)
                Text("花了 ${r.seconds} 秒", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            }
        }
        CardBox {
            r.lines.forEachIndexed { i, (k, v) ->
                val shown = if (k == "截圖" && restoreTotal > 0) v + (if (restorePending > 0) " ${(restoreTotal - restorePending) * 100 / restoreTotal}%" else "（已完成）") else v
                Row2(i == 0) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(if ("略過" in v || "下載" in v || "重新" in v) Molly.Yellow else Molly.Ok))
                    Spacer(Modifier.width(10.dp))
                    Text(k, modifier = Modifier.weight(1f))
                    Text(shown, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                }
            }
        }
        val todo = perms.count { !it.second }
        Row(Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) {
            Text(if (todo > 0) "還差這幾步才能繼續記錄" else "權限都開好了", fontWeight = FontWeight.Bold, color = Molly.Pink, modifier = Modifier.weight(1f))
            Text("${perms.size - todo} / ${perms.size}", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
        }
        CardBox {
            perms.forEachIndexed { i, (name, ok, intent) ->
                Row2(i == 0) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(if (ok) Molly.Ok else Molly.Yellow))
                    Spacer(Modifier.width(10.dp))
                    Text(name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (ok) Text("已授權", color = Molly.Ok, style = MaterialTheme.typography.labelMedium)
                    else Button(onClick = { if (intent.action == Settings.ACTION_ACCESSIBILITY_SETTINGS) openA11y() else context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) { Text("前往設定") }
                }
            }
        }
        if (r.lines.any { it.first == "密碼與 token" && it.second == "已還原" })
            Note("claude.ai / Grok 連接沿用原本的網址和密碼，不用重新設定。到「設定 › MCP 伺服器」打開伺服器就好。", OkBg, Molly.OkOnBg)
        Note("確認新版記錄正常後，再卸載舊版 MollyHub，避免兩個版本同時截圖、記錄和連 Cloudflare 通道。", WarnBg, Molly.WarnText)
        Spacer(Modifier.height(8.dp))
        Button(onClick = { c.backup.resetImport(); onDone() }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("完成", fontWeight = FontWeight.ExtraBold) }
    }
}
