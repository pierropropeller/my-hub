package app.mollyhub.ui.settings

import android.Manifest
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Power
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.mollyhub.AppContainer
import app.mollyhub.notifications.AutoClearWifi
import app.mollyhub.remind.NotifAlerts
import app.mollyhub.remind.PlaceRemind
import app.mollyhub.remind.PlaceRule
import app.mollyhub.ui.common.Divider
import app.mollyhub.ui.common.FootNote
import app.mollyhub.ui.common.Label
import app.mollyhub.ui.common.NavRow
import app.mollyhub.ui.common.SubPage
import app.mollyhub.ui.notifications.WifiPickSheet
import app.mollyhub.ui.theme.Molly
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private val DAY_NAMES = "一二三四五六日"

/** 設定 › 通知 (board 56): everything MollyHub posts by itself, on one page. */
@Composable
fun NotifHubScreen(c: AppContainer, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val quotes by c.settings.quotes.collectAsState(initial = null)
    val place by PlaceRemind.load(context).collectAsState()
    val checkin by c.checkins.settings.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }

    SubPage("通知", onBack) {
        Text("MollyHub 自己發的通知都在這裡管。別的 App 的通知（分類、託管、定時清除）在最下面那一行。",
            style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, modifier = Modifier.padding(horizontal = 20.dp))
        Label("常駐通知")
        NavRow(Icons.Outlined.NotificationsActive, "常駐通知", buildString {
            val q = quotes
            if (q?.walkSteps == true) append("走路時顯示步數 · ")
            append(if (q?.on == true) "其他時候摘錄" else "其他時候顯示運作狀態")
            append(" · AI 用量")
        }, first = true) { onOpen("quotes") }
        Label("提醒")
        val on = place.rules.filter { it.enabled }
        NavRow(Icons.Outlined.Place, "地點提醒", if (place.rules.isEmpty()) "在公司電量低、在家沒連 Wi-Fi…到了才提醒"
            else "${on.size} 條開著" + (if (on.isNotEmpty()) " · " + on.joinToString("、") { it.name.ifBlank { "未命名" } } else ""),
            first = true) { onOpen("place-remind") }
        IconSwitchRow(Icons.Outlined.Flag, "走近打卡點", "${checkin.radiusM} m 內提醒 · 距離在 位置與步數 › 打卡點 改", checkin.alert) { v ->
            c.checkins.updateSettings { it.copy(alert = v) }
        }
        Label("出問題時通知我")
        val alerts = remember(tick) { listOf(NotifAlerts.SCREENSHOT, NotifAlerts.TAOBAO, NotifAlerts.X_REPLIES).associateWith { NotifAlerts.on(context, it) } }
        var shown by remember(alerts) { mutableStateOf(alerts) }
        fun flip(k: String, v: Boolean) { NotifAlerts.set(context, k, v); shown = shown + (k to v) }
        IconSwitchRow(Icons.Outlined.CameraAlt, "截圖服務被系統關掉", "每 10 分鐘檢查一次，重開後自動收起", shown[NotifAlerts.SCREENSHOT] == true, first = true) { flip(NotifAlerts.SCREENSHOT, it) }
        IconSwitchRow(Icons.Outlined.ShoppingBag, "淘寶要人手驗證", "點開親手拖滑塊；之後停 30 分鐘不碰淘寶", shown[NotifAlerts.TAOBAO] == true) { flip(NotifAlerts.TAOBAO, it) }
        IconSwitchRow(Icons.Outlined.Forum, "Claude 想抓推文留言", "沒開「顯示在其他應用程式上層」時才需要；關了 Claude 就抓不到", shown[NotifAlerts.X_REPLIES] == true) { flip(NotifAlerts.X_REPLIES, it) }
        Label("別的 App 的通知")
        NavRow(Icons.Outlined.Apps, "通知設定", "分類、託管、代發的樣子、定時清除", first = true) { onOpen("notif/settings") }
        Row(Modifier.fillMaxWidth().clickable {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = Molly.Pink, modifier = Modifier.size(16.dp))
            Text("聲音、震動、鎖屏顯示：到系統的 MollyHub 通知類別改", color = Molly.Pink, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun IconTile(icon: ImageVector, muted: Boolean = false) {
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(if (muted) Molly.SurfaceHigh else Molly.PinkTint), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = if (muted) Molly.TextDim else Molly.PinkText, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun IconSwitchRow(icon: ImageVector, title: String, sub: String, checked: Boolean, first: Boolean = false, onChange: (Boolean) -> Unit) {
    Divider(first)
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        IconTile(icon)
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
        }
        Switch(checked, onChange)
    }
}

fun ruleSummary(r: PlaceRule): String = buildList {
    add(when {
        r.where == PlaceRule.WHERE_PLACE -> if (r.placeId == null) "還沒選地點" else "在${r.placeName}"
        r.ssids.isEmpty() -> "還沒選 Wi-Fi"
        else -> "看到 ${r.ssids.joinToString("／")}" + if (r.stayMin > 0) " ${r.stayMin} 分鐘" else ""
    })
    r.calHours?.let { add("日曆 $it 小時內有活動") }
    r.battBelow?.let { add("電量低於 $it%") }
    if (r.notCharging) add("沒在充電")
    if (r.noWifi) add("沒連上任何 Wi-Fi")
    if (r.timeFrom != null && r.timeTo != null) add("${r.timeFrom}–${r.timeTo}")
    add(daysText(r.days))
}.joinToString(" · ")

private fun daysText(d: Set<Int>) = when (d) {
    (1..7).toSet() -> "每天"; (1..5).toSet() -> "一至五"; setOf(6, 7) -> "週末"
    else -> d.sorted().joinToString("") { DAY_NAMES[it - 1].toString() }
}

private fun firedText(at: Long): String {
    if (at <= 0) return "還沒提醒過"
    val z = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
    val day = when (z.toLocalDate()) { LocalDate.now() -> "今天"; LocalDate.now().minusDays(1) -> "昨天"; else -> "${z.monthValue}/${z.dayOfMonth}" }
    return "$day ${"%02d:%02d".format(z.hour, z.minute)} 提醒過"
}

private fun newId() = System.currentTimeMillis().toString(36)

/** 地點提醒 (board 56a). */
@Composable
fun PlaceRemindListScreen(onBack: () -> Unit, onEdit: (String) -> Unit) {
    val context = LocalContext.current
    val cfg by PlaceRemind.load(context).collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    var quietPick by remember { mutableStateOf<Int?>(null) }
    fun add(r: PlaceRule) { PlaceRemind.update(context) { it.copy(rules = it.rules + r) }; onEdit(r.id) }

    SubPage("地點提醒", onBack, actions = {
        IconButton(onClick = { add(PlaceRule(newId(), name = "新提醒", title = "提醒", body = "你在{地點}")) }) { Icon(Icons.Outlined.Add, "新增提醒", tint = Molly.Pink) }
    }) {
        Text("用附近看到的 Wi-Fi 判斷你在哪，不用連上，跟定時清除用同一套掃描，不會多耗電。",
            style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        cfg.rules.forEachIndexed { i, r ->
            Divider(i == 0)
            Row(Modifier.fillMaxWidth().clickable { onEdit(r.id) }.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                IconTile(ruleIcon(r))
                Column(Modifier.weight(1f)) {
                    Text(r.name.ifBlank { "未命名" }, fontWeight = FontWeight.Bold)
                    Text(ruleSummary(r), style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                    Text(remember(tick, r.id) { firedText(PlaceRemind.lastFired(context, r.id)) }, style = MaterialTheme.typography.labelSmall, color = Molly.Muted)
                }
                Switch(r.enabled, { v -> PlaceRemind.updateRule(context, r.id) { it.copy(enabled = v) } })
            }
        }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp))
            .border(1.dp, Molly.ChipBorder, RoundedCornerShape(22.dp))
            .clickable { add(PlaceRule(newId(), name = "新提醒", title = "提醒", body = "你在{地點}")) }.padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Add, null, tint = Molly.Pink, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("新增提醒", color = Molly.Pink, fontWeight = FontWeight.Bold)
        }
        Label("從範本開始")
        PlaceRemind.TEMPLATES.forEachIndexed { i, t ->
            Divider(i == 0)
            Row(Modifier.fillMaxWidth().clickable { add(t.make(newId())) }.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                IconTile(ruleIcon(t.make("")), muted = true)
                Column(Modifier.weight(1f)) {
                    Text(t.label, fontWeight = FontWeight.Bold)
                    Text(t.sub, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                }
                Text("用這個", color = Molly.Pink, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
            }
        }
        Label("全部提醒共用")
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            IconTile(Icons.Outlined.Schedule, muted = true)
            Column(Modifier.weight(1f)) {
                Text("同一條最少相隔", fontWeight = FontWeight.Bold)
                Text("同一次到達只提一次；離開再回來才會再提", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            }
            Stepper("${cfg.gapMin} 分", onMinus = { PlaceRemind.update(context) { it.copy(gapMin = (it.gapMin - 15).coerceAtLeast(15)) } },
                onPlus = { PlaceRemind.update(context) { it.copy(gapMin = (it.gapMin + 15).coerceAtMost(240)) } })
        }
        Divider(false)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            IconTile(Icons.Outlined.Bedtime, muted = true)
            Column(Modifier.weight(1f)) {
                Text("這段時間不提醒", fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(cfg.quietFrom, color = Molly.Pink, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall, modifier = Modifier.clickable { quietPick = 0 })
                    Text("–", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                    Text(cfg.quietTo, color = Molly.Pink, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall, modifier = Modifier.clickable { quietPick = 1 })
                }
            }
            Switch(cfg.quietOn, { v -> PlaceRemind.update(context) { it.copy(quietOn = v) } })
        }
        FootNote("螢幕關著時 Android 掃 Wi-Fi 比較少，到了可能要一兩分鐘才知道。提醒用新的通知類別「地點提醒」。")
    }
    quietPick?.let { which ->
        TimeDialog(if (which == 0) cfg.quietFrom else cfg.quietTo, onDismiss = { quietPick = null }) { t ->
            PlaceRemind.update(context) { if (which == 0) it.copy(quietFrom = t) else it.copy(quietTo = t) }; quietPick = null
        }
    }
}

private fun ruleIcon(r: PlaceRule): ImageVector = when {
    r.calHours != null -> Icons.Outlined.Event
    r.noWifi -> Icons.Outlined.WifiOff
    r.battBelow != null -> Icons.Outlined.BatteryAlert
    r.notCharging -> Icons.Outlined.Power
    else -> Icons.Outlined.Place
}

@Composable
private fun Stepper(value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("−", fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.size(34.dp).clip(RoundedCornerShape(17.dp))
            .border(1.dp, Molly.ChipLine, RoundedCornerShape(17.dp)).clickable(onClick = onMinus).padding(top = 6.dp))
        Text(value, color = Molly.Pink, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.width(56.dp))
        Text("+", fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.size(34.dp).clip(RoundedCornerShape(17.dp))
            .border(1.dp, Molly.ChipLine, RoundedCornerShape(17.dp)).clickable(onClick = onPlus).padding(top = 6.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(value: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val (h, m) = value.split(":").map { it.toIntOrNull() ?: 0 }
    val st = rememberTimePickerState(h, m, is24Hour = true)
    AlertDialog(onDismissRequest = onDismiss, title = { Text("選時間") }, text = { TimePicker(st) },
        confirmButton = { TextButton(onClick = { onPick("%02d:%02d".format(st.hour, st.minute)) }) { Text("確定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}

@Composable
private fun Pill(text: String, on: Boolean, onClick: () -> Unit) {
    Text(text, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall,
        color = if (on) Molly.OnPinkContainer else Molly.Text,
        modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(if (on) Molly.PinkContainer else Color.Transparent)
            .border(1.dp, if (on) Color.Transparent else Molly.ChipLine, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp))
}

@Composable
private fun CondCard(icon: ImageVector, title: String, sub: String?, onRemove: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Molly.SurfaceHigh)
        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, tint = Molly.Pink, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
            if (!sub.isNullOrBlank()) Text(sub, style = MaterialTheme.typography.labelSmall, color = Molly.TextDim)
        }
        trailing()
        IconButton(onClick = onRemove) { Icon(Icons.Outlined.Close, "移除條件", tint = Molly.TextDim, modifier = Modifier.size(18.dp)) }
    }
}

/** 地點提醒 › 編輯提醒 (boards 56b–56d). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaceRemindEditScreen(c: AppContainer, id: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val cfg by PlaceRemind.load(context).collectAsState()
    val r = cfg.rules.firstOrNull { it.id == id }
    if (r == null) { LaunchedEffect(Unit) { onBack() }; return }
    fun upd(f: (PlaceRule) -> PlaceRule) = PlaceRemind.updateRule(context, id, f)
    val places by c.location.observePlaces().collectAsState(initial = emptyList())
    var pickWifi by remember { mutableStateOf(false) }
    var addMenu by remember { mutableStateOf(false) }
    var askDelete by remember { mutableStateOf(false) }
    var timePick by remember { mutableStateOf<Int?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    val near by produceState<Map<String, Int>?>(null, tick) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { AutoClearWifi.read(context, askScan = false)?.first }
    }
    val calOk = remember(tick) { PlaceRemind.hasCalendar(context) }
    val cals = remember(tick, calOk) { PlaceRemind.calendars(context) }
    val calLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val blind = remember(tick) { PlaceRemind.scanBlind(context) }

    var name by remember(id) { mutableStateOf(r.name) }
    var title by remember(id) { mutableStateOf(TextFieldValue(r.title)) }
    var body by remember(id) { mutableStateOf(TextFieldValue(r.body)) }
    var focus by remember { mutableIntStateOf(0) }
    fun insert(token: String) {
        val t = "{$token}"
        fun ins(v: TextFieldValue) = TextFieldValue(v.text.substring(0, v.selection.start) + t + v.text.substring(v.selection.end),
            TextRange(v.selection.start + t.length))
        if (focus == 0) { title = ins(title); upd { it.copy(title = title.text) } } else { body = ins(body); upd { it.copy(body = body.text) } }
    }

    SubPage("編輯提醒", onBack, actions = { IconButton(onClick = { askDelete = true }) { Icon(Icons.Outlined.Delete, "刪除提醒") } }) {
        OutlinedTextField(name, { name = it; upd { r2 -> r2.copy(name = it) } }, label = { Text("名稱") }, singleLine = true,
            modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth())
        Label("在哪裡")
        Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).border(1.dp, Molly.ChipLine, RoundedCornerShape(22.dp))) {
            listOf(PlaceRule.WHERE_WIFI to "Wi-Fi 附近", PlaceRule.WHERE_PLACE to "地點（GPS）").forEach { (w, label) ->
                val on = r.where == w
                Row(Modifier.weight(1f).clip(RoundedCornerShape(22.dp)).background(if (on) Molly.PinkContainer else Color.Transparent)
                    .clickable { upd { it.copy(where = w) } }.padding(vertical = 11.dp),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (w == PlaceRule.WHERE_WIFI) Icons.Outlined.Wifi else Icons.Outlined.Place, null, Modifier.size(16.dp),
                        tint = if (on) Molly.OnPinkContainer else Molly.Text)
                    Spacer(Modifier.width(6.dp))
                    Text(label, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium, color = if (on) Molly.OnPinkContainer else Molly.Text)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        if (r.where == PlaceRule.WHERE_WIFI) {
            r.ssids.forEach { s ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    IconTile(Icons.Outlined.Wifi)
                    Column(Modifier.weight(1f)) {
                        Text(s, fontWeight = FontWeight.Bold)
                        Text(when { near == null -> "掃描要開位置權限和定位"; s in near!! -> "現在在附近（不用連上）"; else -> "現在不在附近" },
                            style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                    }
                    IconButton(onClick = { upd { it.copy(ssids = it.ssids - s) } }) { Icon(Icons.Outlined.Close, "移除", tint = Molly.TextDim) }
                }
            }
            Row(Modifier.fillMaxWidth().clickable { pickWifi = true }.padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.Add, null, tint = Molly.Pink, modifier = Modifier.size(18.dp))
                Text(if (r.ssids.isEmpty()) "選 Wi-Fi" else "再加一個 Wi-Fi", color = Molly.Pink, fontWeight = FontWeight.Bold)
            }
            if (blind) Text("Wi-Fi 關了，而系統的「Wi-Fi 掃描」也關了，手機看不到附近的 Wi-Fi，這條不會響。到 位置 › 位置服務 › Wi-Fi 掃描 打開。",
                style = MaterialTheme.typography.bodySmall, color = Molly.WarnText,
                modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Molly.WarnBg)
                    .clickable { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .padding(12.dp))
        } else {
            if (places.isEmpty()) FootNote("還沒有地點。時間線地圖上長按可以命名地點，家／公司會自動猜。")
            places.forEach { pl ->
                Row(Modifier.fillMaxWidth().clickable { upd { it.copy(placeId = pl.id, placeName = pl.name) } }.padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    IconTile(Icons.Outlined.Place, muted = r.placeId != pl.id)
                    Column(Modifier.weight(1f)) {
                        Text(pl.name, fontWeight = FontWeight.Bold)
                        Text("半徑 ${pl.radiusM} m" + if (pl.auto) " · 自動猜的" else "", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                    }
                    androidx.compose.material3.RadioButton(selected = r.placeId == pl.id, onClick = { upd { it.copy(placeId = pl.id, placeName = pl.name) } })
                }
            }
            FootNote("用位置記錄已有的定位判斷，不另外開 GPS；位置記錄要開著。")
        }

        Label("看到多久才算到了（路過不算）")
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "馬上", 3 to "3 分鐘", 5 to "5 分鐘", 10 to "10 分鐘").forEach { (m, t) -> Pill(t, r.stayMin == m) { upd { it.copy(stayMin = m) } } }
        }

        Label("而且")
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            r.calHours?.let { h ->
                CondCard(Icons.Outlined.Event, "日曆 $h 小時內有活動", "全天活動不算", onRemove = { upd { it.copy(calHours = null) } }) {
                    Stepper("$h 小時", onMinus = { upd { it.copy(calHours = (h - 1).coerceAtLeast(1)) } }, onPlus = { upd { it.copy(calHours = (h + 1).coerceAtMost(12)) } })
                }
                if (!calOk) Text("要先允許讀取日曆。點這裡。", style = MaterialTheme.typography.bodySmall, color = Molly.WarnText,
                    modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Molly.WarnBg)
                        .clickable { calLauncher.launch(Manifest.permission.READ_CALENDAR) }.padding(12.dp))
                else FlowRow(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("看哪些日曆" + if (r.calendars.isEmpty()) "（沒選＝全部）" else "", style = MaterialTheme.typography.labelSmall,
                        color = Molly.TextDim, modifier = Modifier.padding(top = 8.dp))
                    cals.forEach { cal ->
                        val on = cal.id in r.calendars
                        Pill(cal.name.ifBlank { cal.account }, on) { upd { it.copy(calendars = if (on) it.calendars - cal.id else it.calendars + cal.id) } }
                    }
                }
            }
            r.battBelow?.let { b ->
                CondCard(Icons.Outlined.BatteryAlert, "電量低於", "到了之後才跌穿也會提", onRemove = { upd { it.copy(battBelow = null) } }) {
                    Stepper("$b%", onMinus = { upd { it.copy(battBelow = (b - 5).coerceAtLeast(5)) } }, onPlus = { upd { it.copy(battBelow = (b + 5).coerceAtMost(95)) } })
                }
            }
            if (r.notCharging) CondCard(Icons.Outlined.Power, "沒在充電", "插電後提醒自動收起", onRemove = { upd { it.copy(notCharging = false) } })
            if (r.noWifi) CondCard(Icons.Outlined.WifiOff, "沒連上任何 Wi-Fi", "Wi-Fi 關了、或開著但沒連上都算；連上後提醒自動收起", onRemove = { upd { it.copy(noWifi = false) } })
            if (r.timeFrom != null && r.timeTo != null) CondCard(Icons.Outlined.Schedule, "時段", null, onRemove = { upd { it.copy(timeFrom = null, timeTo = null) } }) {
                Text(r.timeFrom, color = Molly.Pink, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { timePick = 0 }.padding(4.dp))
                Text("–", color = Molly.TextDim)
                Text(r.timeTo, color = Molly.Pink, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { timePick = 1 }.padding(4.dp))
            }
            Box {
                Row(Modifier.clickable { addMenu = true }.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Outlined.Add, null, tint = Molly.Pink, modifier = Modifier.size(18.dp))
                    Text("加條件", color = Molly.Pink, fontWeight = FontWeight.Bold)
                    Text("電量、充電、有沒有連 Wi-Fi、日曆、時段", style = MaterialTheme.typography.labelSmall, color = Molly.Muted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(addMenu, { addMenu = false }) {
                    listOf<Triple<String, Boolean, (PlaceRule) -> PlaceRule>>(
                        Triple("電量低於…", r.battBelow == null) { it.copy(battBelow = 30) },
                        Triple("沒在充電", !r.notCharging) { it.copy(notCharging = true) },
                        Triple("沒連上任何 Wi-Fi", !r.noWifi) { it.copy(noWifi = true) },
                        Triple("日曆有活動", r.calHours == null) { it.copy(calHours = 2) },
                        Triple("時段", r.timeFrom == null) { it.copy(timeFrom = "23:00", timeTo = "03:00") },
                    ).filter { it.second }.forEach { (t, _, f) ->
                        DropdownMenuItem(text = { Text(t) }, onClick = { upd(f); addMenu = false })
                    }
                }
            }
        }

        Label("哪幾天")
        Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (1..7).forEach { d ->
                val on = d in r.days
                Text(DAY_NAMES[d - 1].toString(), fontWeight = FontWeight.Bold, color = if (on) Molly.OnPinkContainer else Molly.Muted,
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(if (on) Molly.PinkContainer else Color.Transparent)
                        .clickable { upd { it.copy(days = if (on) it.days - d else it.days + d) } }
                        .padding(vertical = 8.dp), textAlign = TextAlign.Center)
            }
        }

        Label("提醒內容")
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(title, { title = it; upd { r2 -> r2.copy(title = it.text) } }, label = { Text("標題") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) focus = 0 })
            OutlinedTextField(body, { body = it; upd { r2 -> r2.copy(body = it.text) } }, label = { Text("內文") },
                modifier = Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) focus = 1 })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("點一下插入", style = MaterialTheme.typography.labelSmall, color = Molly.TextDim, modifier = Modifier.padding(top = 6.dp))
                PlaceRemind.TOKENS.filter { t -> when (t) { "活動", "時間" -> r.calHours != null; "Wi-Fi 名" -> r.where == PlaceRule.WHERE_WIFI; else -> true } }.forEach { t ->
                    Text("＋$t", color = Molly.Pink, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.clip(RoundedCornerShape(12.dp)).border(1.dp, Molly.ChipBorder, RoundedCornerShape(12.dp))
                            .clickable { insert(t) }.padding(horizontal = 10.dp, vertical = 5.dp))
                }
            }
            Text("按鈕：" + (if (r.noWifi) "打開 Wi-Fi" else "知道了") + "、" + (if (r.calHours != null) "這個活動不再提" else "今天不再提"),
                style = MaterialTheme.typography.labelSmall, color = Molly.TextDim)
        }

        Label("提過之後")
        if (r.calHours != null) FootNote("同一個活動只提一次；活動改了時間會當新的再算。沒有活動就不提。")
        else Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(PlaceRule.REPEAT_ARRIVAL to "這次到達不再提", PlaceRule.REPEAT_HOURLY to "每 ${cfg.gapMin} 分鐘", PlaceRule.REPEAT_DAILY to "一天一次").forEach { (k, t) ->
                Pill(t, r.repeat == k) { upd { it.copy(repeat = k) } }
            }
        }
        FootNote("{電量} 這類會換成當時的數字。離開超過 10 分鐘再回來，才算新的一次到達。")
    }

    if (pickWifi) WifiPickSheet(r.ssids.firstOrNull().orEmpty(), onDismiss = { pickWifi = false },
        hint = "手機看到這個 Wi-Fi，就當你在這裡，不用連上") { s ->
        upd { if (s in it.ssids) it else it.copy(ssids = it.ssids + s) }; pickWifi = false
    }
    timePick?.let { which ->
        TimeDialog(if (which == 0) r.timeFrom ?: "23:00" else r.timeTo ?: "03:00", onDismiss = { timePick = null }) { t ->
            upd { if (which == 0) it.copy(timeFrom = t) else it.copy(timeTo = t) }; timePick = null
        }
    }
    if (askDelete) AlertDialog(onDismissRequest = { askDelete = false }, title = { Text("刪除這條提醒？") }, text = { Text(r.name) },
        confirmButton = { TextButton(onClick = {
            askDelete = false
            PlaceRemind.update(context) { cur -> cur.copy(rules = cur.rules.filter { it.id != id }) }
            PlaceRemind.forget(context, id)
        }) { Text("刪除", color = Molly.Error) } },
        dismissButton = { TextButton(onClick = { askDelete = false }) { Text("取消") } })
}
