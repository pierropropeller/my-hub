package app.mollyhub.ui.ledger

import android.content.Intent
import android.graphics.BitmapFactory
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CenterFocusWeak
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.AppContainer
import app.mollyhub.ledger.LedgerEntryEntity
import app.mollyhub.ledger.LedgerInboxEntity
import app.mollyhub.ledger.LedgerPendingEntity
import app.mollyhub.screenshots.ScreenshotService
import app.mollyhub.ui.common.AppIcon
import app.mollyhub.ui.common.LaunchableApp
import app.mollyhub.ui.common.SubPage
import app.mollyhub.ui.common.launchableApps
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter

private val hm = DateTimeFormatter.ofPattern("HH:mm")
private val mdhm = DateTimeFormatter.ofPattern("M/d HH:mm")

private fun whenText(ms: Long): String {
    val z = timeOf(ms)
    return if (z.toLocalDate() == java.time.LocalDate.now()) z.format(hm) else z.format(mdhm)
}

/** 未分類收付款 (board 47): payment-looking notifications no rule could read, grouped by app + channel. */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun LedgerPendingScreen(c: AppContainer, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf("todo") }
    val todo by c.ledger.dao.observeTodo().collectAsState(initial = emptyList())
    val done by c.ledger.dao.observeDone().collectAsState(initial = emptyList())
    val channels by c.db.takeover().observeChannels().collectAsState(initial = emptyList())
    var offer by remember { mutableStateOf<app.mollyhub.ui.common.UndoOffer?>(null) }
    var other by remember { mutableStateOf<LedgerPendingEntity?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) { c.ledger.fillPendingChannels() }

    fun notPayment(p: LedgerPendingEntity) {
        scope.launch {
            c.ledger.resolvePending(p.id, "not_payment", "你：不是收付款", LedgerEntryEntity.BY_ME)
            val what = p.appLabel + (p.channel?.let { " · $it" } ?: "")
            offer = app.mollyhub.ui.common.UndoOffer("已略過。以後「$what」都不記賬？",
                onRule = { scope.launch { c.ledger.addSkipRule(p) } },
                onUndo = { scope.launch { c.ledger.reopenPending(p.id) } })
        }
    }

    Box(Modifier.fillMaxSize()) {
        SubPage("未分類收付款", onBack) {
            Tabs(listOf("todo" to "待處理 ${todo.size}", "done" to "管家已處理"), tab) { tab = it }
            val isTodo = tab == "todo"
            if (isTodo) Text(if (todo.isEmpty()) "沒有待處理的。" else "這些通知被送來記賬，但沒有規則對得上。管家每晚會先處理一輪；你點過的會當作「誤判修正」樣本。",
                style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            val groups = (if (isTodo) todo else done).groupBy { it.packageName to it.channel }
            groups.forEach { (key, items) ->
                val first = items.first()
                HorizontalDivider(color = LedgerColors.Line, modifier = Modifier.padding(horizontal = 16.dp))
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppIcon(key.first, 24.dp)
                    Text(first.appLabel, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                    Text(key.second?.let { "channel: $it" } ?: "", fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 11.sp,
                        color = Molly.Muted, maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f))
                }
                items.forEach { p ->
                    Column(Modifier.fillMaxWidth().padding(start = 54.dp, end = 20.dp, top = 6.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(p.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            Text(whenText(p.at), style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                        }
                        if (p.status == LedgerPendingEntity.TODO) androidx.compose.foundation.layout.FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            app.mollyhub.ui.common.PillButton("記一筆＋規則", filled = true) { onOpen("ledger/rule/0?pending=${p.id}") }
                            app.mollyhub.ui.common.PillButton("→ 不是收付款") { notPayment(p) }
                            app.mollyhub.ui.common.PillButton("其他…", accent = true) { other = p }
                        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(p.result ?: "", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
                                color = if (p.status == "recorded" || p.status == "rule") Molly.OkText else Molly.TextDim)
                            Text("復原", color = Molly.Pink, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.clickable { scope.launch { c.ledger.reopenPending(p.id) } }.padding(4.dp))
                        }
                    }
                }
            }
            if (isTodo && todo.isNotEmpty()) Text("「其他…」＝只記這一筆（不建規則）、改送去別的通知分類。", fontSize = 11.sp, color = Molly.Muted,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
            if (!isTodo && done.isEmpty()) Text("還沒有處理過的。", color = Molly.TextDim, modifier = Modifier.padding(20.dp))
            Spacer(Modifier.height(72.dp))
        }
        offer?.let { o -> app.mollyhub.ui.common.UndoBar(o, onDone = { if (offer?.key == o.key) offer = null }, modifier = Modifier.align(Alignment.BottomCenter)) }
    }

    other?.let { p ->
        ModalBottomSheet(onDismissRequest = { other = null }, containerColor = Molly.Surface) {
            Column(Modifier.padding(bottom = 24.dp)) {
                Text(p.text, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, maxLines = 3, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
                Text("只記這一筆（不建規則）", fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth()
                    .clickable { other = null; onOpen("ledger/entry/0?pending=${p.id}") }.padding(horizontal = 20.dp, vertical = 14.dp))
                HorizontalDivider(color = LedgerColors.Line)
                Text("改送去別的通知分類", style = MaterialTheme.typography.labelMedium, color = Molly.Muted, modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp))
                channels.forEach { ch ->
                    Text("→ ${ch.name}", modifier = Modifier.fillMaxWidth().clickable {
                        other = null
                        scope.launch {
                            c.db.takeover().setRoute(p.notificationId, app.mollyhub.takeover.TakeoverRules.ROUTE_REPOSTED, ch.key, null)
                            c.ledger.resolvePending(p.id, "not_payment", "你：改送去「${ch.name}」", LedgerEntryEntity.BY_ME)
                            offer = app.mollyhub.ui.common.UndoOffer("已改送去「${ch.name}」", onRule = null,
                                onUndo = { scope.launch { c.ledger.reopenPending(p.id) } })
                        }
                    }.padding(horizontal = 20.dp, vertical = 12.dp))
                }
            }
        }
    }
}

@Composable
private fun SmallButton(text: String, filled: Boolean = false, dim: Boolean = false, onClick: () -> Unit) {
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (dim) Molly.TextDim else Molly.OnPinkContainer,
        modifier = Modifier.clip(RoundedCornerShape(15.dp)).background(if (filled) Molly.PinkContainer else Color.Transparent)
            .border(1.dp, if (filled) Color.Transparent else if (dim) LedgerColors.Chip else LedgerColors.ChipBorder, RoundedCornerShape(15.dp))
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp))
}

/** 截圖收件匣: assisted captures and uploads waiting for 管家. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LedgerInboxScreen(c: AppContainer, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf("todo") }
    val todo by c.ledger.dao.observeInboxTodo().collectAsState(initial = emptyList())
    val done by c.ledger.dao.observeInboxDone().collectAsState(initial = emptyList())
    var viewing by remember { mutableStateOf<LedgerInboxEntity?>(null) }
    var picking by remember { mutableStateOf(false) }
    var needService by remember { mutableStateOf(false) }
    val openA11y = app.mollyhub.ui.common.rememberAccessibilityOpener()
    val upload = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        scope.launch { c.ledger.addUploads(uris) }
    }

    SubPage("截圖收件匣", onBack) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { upload.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, modifier = Modifier.weight(1f).height(44.dp)) {
                Icon(Icons.Outlined.FileUpload, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("上載圖片", fontWeight = FontWeight.Bold)
            }
            Button(onClick = { if (ScreenshotService.instance == null) needService = true else picking = true }, modifier = Modifier.weight(1f).height(44.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Molly.Pink, contentColor = Molly.OnPink)) {
                Icon(Icons.Outlined.CenterFocusWeak, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("開 app 截圖", fontWeight = FontWeight.ExtraBold)
            }
        }
        Tabs(listOf("todo" to "待處理 ${todo.size}", "done" to "已處理"), tab) { tab = it }
        val list = if (tab == "todo") todo else done
        if (list.isEmpty()) Text(if (tab == "todo") "沒有等處理的截圖。" else "還沒有處理過的。", color = Molly.TextDim,
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp))
        list.forEachIndexed { i, item ->
            if (i > 0) HorizontalDivider(color = LedgerColors.Line, modifier = Modifier.padding(horizontal = 16.dp))
            InboxRow(c, item) { viewing = item }
        }
        if (tab == "todo") Text("管家用 MCP 讀圖、辨識每一筆，跟已有記錄比對後寫入流水賬。處理完的圖移到「已處理」，30 天後自動刪除。",
            style = MaterialTheme.typography.bodySmall, color = LedgerColors.Muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
    }

    viewing?.let { item ->
        ModalBottomSheet(onDismissRequest = { viewing = null }, containerColor = Molly.Surface) {
            val paths = remember(item) { c.ledger.paths(item) }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(item.title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { scope.launch { c.ledger.deleteInbox(item.id); viewing = null } }) { Text("刪除", color = Molly.Error) }
            }
            if (item.text != null) {
                androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().fillMaxHeight(0.85f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp)) {
                    item.text.split('\n').forEach { l -> Text(app.mollyhub.ui.screenshots.moneyLine(l), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp)) }
                }
            } else if (paths.isEmpty()) Text("圖已刪除。", color = Molly.TextDim, modifier = Modifier.padding(16.dp))
            if (item.text == null) LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(0.85f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(paths) { p ->
                    val bmp by produceState<android.graphics.Bitmap?>(null, p) {
                        value = withContext(Dispatchers.IO) {
                            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeFile(p, o)
                            var s = 1
                            while (o.outWidth / (s * 2) >= 900 || o.outHeight / (s * 2) >= 6000) s *= 2
                            BitmapFactory.decodeFile(p, BitmapFactory.Options().apply { inSampleSize = s })
                        }
                    }
                    bmp?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth()) }
                }
            }
        }
    }

    if (needService) AlertDialog(onDismissRequest = { needService = false }, title = { Text("要先開「無障礙服務」") },
        text = { Text("輔助截圖用的是自動截圖同一個無障礙服務（截圖、捲動畫面和浮窗都靠它）。在系統設定裡打開 MollyHub 的無障礙服務後再試。") },
        confirmButton = { TextButton(onClick = { needService = false; openA11y() }) { Text("去設定") } },
        dismissButton = { TextButton(onClick = { needService = false }) { Text("取消") } })

    if (picking) CaptureAppPicker(c, onDismiss = { picking = false }) { app ->
        picking = false
        val svc = ScreenshotService.instance ?: run { needService = true; return@CaptureAppPicker }
        val launch = context.packageManager.getLaunchIntentForPackage(app.packageName)
        if (launch == null) return@CaptureAppPicker
        svc.startLedgerCapture(app.packageName, app.label)
        context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

@Composable
private fun InboxRow(c: AppContainer, i: LedgerInboxEntity, onClick: () -> Unit) {
    val thumb by produceState<android.graphics.Bitmap?>(null, i.id, i.pathsJson) {
        value = withContext(Dispatchers.IO) { c.ledger.paths(i).firstOrNull()?.let { BitmapFactory.decodeFile(it, BitmapFactory.Options().apply { inSampleSize = 8 }) } }
    }
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (i.text != null) Box(Modifier.size(52.dp, 76.dp).clip(RoundedCornerShape(8.dp)).background(androidx.compose.ui.graphics.Color.White)
            .border(1.dp, Molly.ChipLine, RoundedCornerShape(8.dp)).padding(4.dp)) {
            Text(i.text.lines().take(10).joinToString("\n"), fontSize = 5.sp, lineHeight = 7.sp, color = androidx.compose.ui.graphics.Color(0xFF3A3238), maxLines = 10)
        } else Box(Modifier.size(52.dp, 76.dp).clip(RoundedCornerShape(8.dp)).background(Molly.Placeholder).border(1.dp, Molly.ChipLine, RoundedCornerShape(8.dp))) {
            thumb?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize()) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(i.title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f, fill = false))
                if (i.text != null) app.mollyhub.ui.screenshots.TextTag("文字", app.mollyhub.ui.theme.dl(0xFF1C2E4A, 0xFFE3EAFB), app.mollyhub.ui.theme.dl(0xFFAFC8FF, 0xFF2F4FA0))
            }
            Text(if (i.text != null) "${i.text.lines().size} 行 · ${whenText(i.createdAt)}" else "${kindLabel(i.kind)} ${i.imageCount} 張 · ${whenText(i.createdAt)}", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            if (i.status == "todo") Text("等管家讀取", color = Molly.WarnText, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
            else {
                Text(i.result ?: "已處理", color = if (i.added > 0) Molly.OkText else Molly.TextDim, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                val left = i.processedAt?.let { ((it + app.mollyhub.ledger.LedgerRepository.PURGE_AFTER_MS - System.currentTimeMillis()) / 86_400_000L).coerceAtLeast(0) }
                Text(if (i.pathsJson == "[]" && i.text == null) "圖已刪除" else "$left 天後刪除", fontSize = 11.sp, color = LedgerColors.Muted)
            }
        }
    }
}

/** Which app to open for 輔助截圖: ledger source apps first, then everything else. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CaptureAppPicker(c: AppContainer, onDismiss: () -> Unit, onPick: (LaunchableApp) -> Unit) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    val apps by produceState(emptyList<LaunchableApp>()) { value = withContext(Dispatchers.IO) { launchableApps(context) } }
    val sources by produceState(emptySet<String>()) { value = c.ledger.sourceApps() + setOf("com.tencent.mm", "com.eg.android.AlipayGphone", "hk.alipay.wallet", "com.taobao.taobao") }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Molly.Surface) {
        Text("開哪個 app 截圖？", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp))
        Text("開到帳單／交易記錄頁，再按浮窗的「開始」。", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, modifier = Modifier.padding(horizontal = 16.dp))
        OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("搜尋") }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
        val shown = apps.filter { query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true) }.sortedByDescending { it.packageName in sources }
        LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(0.7f)) {
            items(shown, key = { it.packageName }) { a ->
                Row(Modifier.fillMaxWidth().clickable { onPick(a) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(a.packageName, 32.dp); Spacer(Modifier.width(12.dp))
                    Text(a.label, modifier = Modifier.weight(1f))
                    if (a.packageName in sources) Text("記賬來源", fontSize = 11.sp, color = Molly.Pink)
                }
            }
        }
    }
}
