package app.mollyhub.ui.notifications

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.unit.sp
import app.mollyhub.AppContainer
import app.mollyhub.data.AutoClearConfig
import app.mollyhub.data.AutoClearRule
import app.mollyhub.notifications.AutoClear
import app.mollyhub.notifications.AutoClearWifi
import app.mollyhub.ui.common.AppIcon
import app.mollyhub.ui.common.AppPickerSheet
import app.mollyhub.ui.common.Divider
import app.mollyhub.ui.common.FootNote
import app.mollyhub.ui.common.Label
import app.mollyhub.ui.common.SubPage
import app.mollyhub.ui.common.SwitchRow
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.ZonedDateTime

private val DAY_NAMES = "一二三四五六日".toList()

fun daysLabel(days: Set<Int>): String = when (days) {
    (1..7).toSet() -> "每天"
    (1..5).toSet() -> "週一至五"
    setOf(6, 7) -> "週末"
    emptySet<Int>() -> "沒有選日子"
    else -> "週" + days.sorted().joinToString("、") { DAY_NAMES[it - 1].toString() }
}

fun scopeLabel(scope: String) = when (scope) {
    AutoClearRule.SCOPE_ALL -> "全部通知"
    else -> "自選 app"
}

/** One line for 通知設定 and the banner: when the next clearing happens and what it covers. */
fun autoClearSummary(cfg: AutoClearConfig, chatCount: Int): String {
    val now = ZonedDateTime.now(ZoneId.systemDefault())
    val wifi = cfg.rules.filter { it.enabled && it.isWifi && it.ssid.isNotBlank() }.map { it.ssid }.distinct()
    val wifiPart = if (wifi.isEmpty()) "" else "離開 ${wifi.joinToString("／")} 範圍時"
    val (at, rules) = AutoClear.next(cfg, now) ?: return if (wifi.isEmpty()) "未開啟" else "下次：$wifiPart"
    val day = when (at.toLocalDate()) {
        now.toLocalDate() -> "今天"
        now.toLocalDate().plusDays(1) -> "明天"
        else -> "週" + DAY_NAMES[at.dayOfWeek.value - 1]
    }
    if (wifi.isNotEmpty()) return "下次：$day ${at.toLocalTime()}，或$wifiPart"
    val what = rules.joinToString("、") { r ->
        when (r.scope) {
            AutoClearRule.SCOPE_ALL -> "全部通知"
            AutoClearRule.SCOPE_CHAT -> "$chatCount 個聊天 app"
            else -> "${r.apps.size} 個 app"
        }
    }
    return "下次：$day ${at.toLocalTime()} · 清除 $what"
}

private fun ruleTitle(r: AutoClearRule) =
    if (r.isWifi) "離開 ${r.ssid.ifBlank { "（未選 Wi-Fi）" }} 範圍 · ${daysLabel(r.days)}" else "${r.time} · ${daysLabel(r.days)}"

@Composable
private fun RuleIcon(wifi: Boolean) {
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).background(Molly.PinkTint), contentAlignment = Alignment.Center) {
        Icon(if (wifi) Icons.Outlined.Wifi else Icons.Outlined.Schedule, null, tint = Molly.PinkText, modifier = Modifier.size(20.dp))
    }
}

/** 通知設定 › 定時清除: one list of rules (到時間 and 離開 Wi-Fi 範圍). Tap a rule to edit it. */
@Composable
fun AutoClearScreen(c: AppContainer, onBack: () -> Unit, onEdit: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cfg by c.features.autoClear.collectAsState(initial = null)
    val apps by c.notifications.observeApps().collectAsState(initial = emptyList())
    val labels = apps.associate { it.packageName to it.label }
    val chat by produceState(emptySet<String>(), apps) { value = AutoClear.chatApps(context) }
    val s = cfg ?: return
    LaunchedEffect(Unit) { AutoClear.migrate(context) }
    LaunchedEffect(s) { AutoClear.schedule(context) }
    fun update(f: (AutoClearConfig) -> AutoClearConfig) { scope.launch { c.features.updateAutoClear(f) } }

    SubPage("定時清除", onBack) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(autoClearSummary(s, chat.size), fontWeight = FontWeight.Bold)
            Text("哪個先到就先清；只清通知欄，記錄仍保留", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
        }
        Spacer(Modifier.height(8.dp))
        s.rules.sortedWith(compareBy({ it.isWifi }, { it.time })).forEachIndexed { i, r ->
            Divider(i == 0)
            Row(Modifier.fillMaxWidth().clickable { onEdit(r.id) }.heightIn(min = 68.dp).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                RuleIcon(r.isWifi)
                Column(Modifier.weight(1f)) {
                    Text(ruleTitle(r), fontWeight = FontWeight.Bold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text(when (r.scope) {
                        AutoClearRule.SCOPE_ALL -> "全部通知"
                        AutoClearRule.SCOPE_CHAT -> "聊天類 app · ${chat.size} 個"
                        else -> if (r.apps.isEmpty()) "還沒選 app" else r.apps.take(3).joinToString("、") { labels[it] ?: app.mollyhub.ui.common.appLabel(context, it) } +
                            if (r.apps.size > 3) " 等 ${r.apps.size} 個" else ""
                    }, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                }
                Switch(r.enabled, { v -> update { cur -> cur.copy(rules = cur.rules.map { if (it.id == r.id) it.copy(enabled = v) else it }) } })
            }
        }
        Divider(s.rules.isEmpty())
        Row(Modifier.fillMaxWidth().clickable {
            val id = System.currentTimeMillis().toString(36)
            scope.launch {
                c.features.updateAutoClear { it.copy(rules = it.rules + AutoClearRule(id, "21:00", (1..7).toSet(), AutoClearRule.SCOPE_APPS)) }
                onEdit(id)
            }
        }.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.Add, null, tint = Molly.Pink, modifier = Modifier.size(18.dp))
            Text("新增規則", color = Molly.Pink, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        SwitchRow("保留最近 10 分鐘的", "剛收到的先不清，免得錯過", s.keepRecent, first = false) { v -> update { it.copy(keepRecent = v) } }
        FootNote("點一下規則進去編輯，右邊開關暫停／啟用。手機要開著「通知存取」才能清。")
    }
}

@Composable
private fun Pill(text: String, on: Boolean, dashed: Boolean = false, onClick: () -> Unit) {
    Text(text, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall,
        color = if (on) Molly.OnPink else if (dashed) Molly.Pink else Molly.Text,
        modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(if (on) Molly.Pink else Color.Transparent)
            .border(1.dp, if (on) Color.Transparent else if (dashed) Molly.ChipBorder else Molly.ChipLine, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp))
}

/** 定時清除 › 編輯規則 (board 42b). */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AutoClearEditScreen(c: AppContainer, id: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cfg by c.features.autoClear.collectAsState(initial = null)
    val apps by c.notifications.observeApps().collectAsState(initial = emptyList())
    val labels = apps.associate { it.packageName to it.label }
    val chat by produceState(emptySet<String>(), apps) { value = AutoClear.chatApps(context) }
    var picking by remember { mutableStateOf(false) }
    var pickWifi by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    var askDelete by remember { mutableStateOf(false) }
    val s = cfg ?: return
    val r = s.rules.firstOrNull { it.id == id }
    if (r == null) { LaunchedEffect(Unit) { onBack() }; return }
    LaunchedEffect(s) { AutoClear.schedule(context) }
    fun upd(f: (AutoClearRule) -> AutoClearRule) { scope.launch { c.features.updateAutoClear { cur -> cur.copy(rules = cur.rules.map { if (it.id == id) f(it) else it }) } } }
    val nearby by produceState<Boolean?>(null, r.ssid) { value = if (r.ssid.isBlank()) null else AutoClearWifi.isNearby(context, r.ssid) }

    SubPage("編輯規則", onBack, actions = { IconButton(onClick = { askDelete = true }) { Icon(Icons.Outlined.Delete, "刪除規則") } }) {
        Label("條件")
        Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).border(1.dp, Molly.ChipLine, RoundedCornerShape(22.dp))) {
            listOf(false to "到時間", true to "離開 Wi-Fi 範圍").forEach { (wifi, label) ->
                val on = r.isWifi == wifi
                Row(Modifier.weight(1f).clip(RoundedCornerShape(22.dp)).background(if (on) Molly.PinkContainer else Color.Transparent)
                    .clickable { upd { it.copy(kind = if (wifi) AutoClearRule.KIND_WIFI else AutoClearRule.KIND_TIME) } }.padding(vertical = 11.dp),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (wifi) Icons.Outlined.Wifi else Icons.Outlined.Schedule, null, Modifier.size(16.dp), tint = if (on) Molly.OnPinkContainer else Molly.Text)
                    Spacer(Modifier.width(6.dp))
                    Text(label, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium, color = if (on) Molly.OnPinkContainer else Molly.Text)
                }
            }
        }
        if (r.isWifi) {
            Label("哪個 Wi-Fi")
            Row(Modifier.fillMaxWidth().clickable { pickWifi = true }.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                RuleIcon(true)
                Column(Modifier.weight(1f)) {
                    Text(r.ssid.ifBlank { "點一下選 Wi-Fi" }, fontWeight = FontWeight.Bold, color = if (r.ssid.isBlank()) Molly.Pink else Molly.Text)
                    if (r.ssid.isNotBlank()) Text(when (nearby) { true -> "現在在附近（不用連上）"; false -> "現在不在附近"; null -> "掃描要開位置權限和定位" },
                        style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                }
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Molly.TextDim)
            }
            Divider(false)
            Label("多久掃不到才算離開")
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(5, 10, 15, 30).forEach { m -> Pill("$m 分鐘", r.awayMin == m) { upd { it.copy(awayMin = m) } } }
            }
        } else {
            Label("時間")
            Row(Modifier.fillMaxWidth().clickable { pickTime = true }.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                RuleIcon(false)
                Text(r.time, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Molly.TextDim)
            }
            Divider(false)
        }
        Label("哪幾天")
        Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (1..7).forEach { d ->
                val on = d in r.days
                Text(DAY_NAMES[d - 1].toString(), fontWeight = FontWeight.Bold, color = if (on) Molly.OnPinkContainer else Molly.Muted,
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(if (on) Molly.PinkContainer else Color.Transparent)
                        .clickable { upd { it.copy(days = if (on) it.days - d else it.days + d) } }
                        .padding(vertical = 8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        Label("清除甚麼")
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(AutoClearRule.SCOPE_ALL, AutoClearRule.SCOPE_APPS).forEach { sc ->
                    val on = sc == r.scope || (sc == AutoClearRule.SCOPE_APPS && r.scope == AutoClearRule.SCOPE_CHAT)
                    Pill(scopeLabel(sc), on) { upd { it.copy(scope = sc) } }
                }
            }
            val list = when (r.scope) { AutoClearRule.SCOPE_ALL -> emptySet(); AutoClearRule.SCOPE_CHAT -> chat; else -> r.apps }
            if (r.scope != AutoClearRule.SCOPE_ALL) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                list.sortedBy { labels[it] ?: app.mollyhub.ui.common.appLabel(context, it) }.forEach { p ->
                    Row(Modifier.clip(RoundedCornerShape(16.dp)).background(Molly.SurfaceHigh).padding(start = 6.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppIcon(p, 20.dp)
                        Text(labels[p] ?: app.mollyhub.ui.common.appLabel(context, p), style = MaterialTheme.typography.bodySmall)
                        if (r.scope == AutoClearRule.SCOPE_APPS) Icon(Icons.Outlined.Close, "移除", tint = Molly.TextDim,
                            modifier = Modifier.size(16.dp).clickable { upd { it.copy(apps = it.apps - p) } })
                    }
                }
                if (r.scope == AutoClearRule.SCOPE_APPS) Text("＋ 加 app", color = Molly.Pink, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.clip(RoundedCornerShape(16.dp)).border(1.dp, Molly.ChipBorder, RoundedCornerShape(16.dp))
                        .clickable { picking = true }.padding(horizontal = 12.dp, vertical = 6.dp))
            }
        }
        FootNote(if (r.isWifi) "只看附近有沒有這個 Wi-Fi，連不連都一樣。清過一次後，要再看到它又離開才會再清。螢幕關著時 Android 掃得比較少，可能晚幾分鐘才發現。"
            else if (r.scope == AutoClearRule.SCOPE_ALL) "通知欄裡可以清走的全部清走（常駐通知、音樂播放這類不會動）。"
            else "每條規則各自一張清單。也可以在通知詳情裡的「定時清除」勾選要放進哪條規則。")
    }

    if (picking) AppPickerSheet("要清除的 app", r.apps, onDismiss = { picking = false }) { set ->
        upd { it.copy(scope = AutoClearRule.SCOPE_APPS, apps = set) }; picking = false
    }
    if (pickWifi) WifiPickSheet(r.ssid, onDismiss = { pickWifi = false }) { ssid -> upd { it.copy(ssid = ssid) }; pickWifi = false }
    if (pickTime) {
        val (h, m) = r.time.split(":").map { it.toInt() }
        val st = rememberTimePickerState(h, m, is24Hour = true)
        AlertDialog(onDismissRequest = { pickTime = false }, title = { Text("選時間") }, text = { TimePicker(st) },
            confirmButton = { TextButton(onClick = { upd { it.copy(time = "%02d:%02d".format(st.hour, st.minute)) }; pickTime = false }) { Text("確定") } },
            dismissButton = { TextButton(onClick = { pickTime = false }) { Text("取消") } })
    }
    if (askDelete) AlertDialog(onDismissRequest = { askDelete = false }, title = { Text("刪除這條規則？") }, text = { Text(ruleTitle(r)) },
        confirmButton = { TextButton(onClick = {
            askDelete = false
            scope.launch { c.features.updateAutoClear { cur -> cur.copy(rules = cur.rules.filter { it.id != id }) } }
        }) { Text("刪除", color = Molly.Error) } },
        dismissButton = { TextButton(onClick = { askDelete = false }) { Text("取消") } })
}

/** 選 Wi-Fi (board 42c): nearby networks first, then ones seen before. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WifiPickSheet(current: String, onDismiss: () -> Unit, hint: String = "手機掃不到這個 Wi-Fi，就當你離開了，不用連上", onPick: (String) -> Unit) {
    val context = LocalContext.current
    val can = remember { AutoClearWifi.canScan(context) }
    val list by produceState(emptyList<AutoClearWifi.Nearby>()) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { AutoClearWifi.list(context) }
        kotlinx.coroutines.delay(4000)
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { AutoClearWifi.list(context) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Text("選 Wi-Fi", fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, modifier = Modifier.padding(horizontal = 20.dp))
            Text(hint, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            if (list.isEmpty()) FootNote(if (can) "正在掃描附近的 Wi-Fi…" else "要先開位置權限和定位才掃得到附近的 Wi-Fi。")
            list.forEachIndexed { i, n ->
                Divider(i == 0)
                Row(Modifier.fillMaxWidth().clickable { onPick(n.ssid) }.padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Icon(Icons.Outlined.Wifi, null, tint = if (n.ssid == current) Molly.Pink else Molly.TextDim)
                    Column(Modifier.weight(1f)) {
                        Text(n.ssid, fontWeight = FontWeight.Bold)
                        Text(if (n.nearby) "附近 · 訊號" + (if (n.level >= -67) "強" else "弱") else "不在附近 · 曾經見過",
                            style = MaterialTheme.typography.bodySmall, color = if (n.ssid == current && n.nearby) Molly.Pink else Molly.TextDim)
                    }
                    RadioButton(selected = n.ssid == current, onClick = { onPick(n.ssid) })
                }
            }
            Text("掃描附近 Wi-Fi 要開位置權限和定位，軌跡已經開了。螢幕關著時 Android 掃得比較少，所以可能晚幾分鐘才發現。",
                style = MaterialTheme.typography.bodySmall, color = Molly.TextDim,
                modifier = Modifier.padding(16.dp).fillMaxWidth().border(1.dp, Molly.ChipLine, RoundedCornerShape(14.dp)).padding(12.dp))
        }
    }
}
