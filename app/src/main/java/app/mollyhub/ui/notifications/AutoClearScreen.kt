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
    val (at, rules) = AutoClear.next(cfg, now) ?: return "未開啟"
    val day = when (at.toLocalDate()) {
        now.toLocalDate() -> "今天"
        now.toLocalDate().plusDays(1) -> "明天"
        else -> "週" + DAY_NAMES[at.dayOfWeek.value - 1]
    }
    val what = rules.joinToString("、") { r ->
        when (r.scope) {
            AutoClearRule.SCOPE_ALL -> "全部通知"
            AutoClearRule.SCOPE_CHAT -> "$chatCount 個聊天 app"
            else -> "${r.apps.size} 個 app"
        }
    }
    return "下次：$day ${at.toLocalTime()} · 清除 $what"
}

/** 通知設定 › 定時清除 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AutoClearScreen(c: AppContainer, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cfg by c.features.autoClear.collectAsState(initial = null)
    val apps by c.notifications.observeApps().collectAsState(initial = emptyList())
    val labels = apps.associate { it.packageName to it.label }
    val chat by produceState(emptySet<String>(), apps) { value = AutoClear.chatApps(context) }
    var selId by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    var timeFor by remember { mutableStateOf<String?>(null) } // rule id, or "new"
    val s = cfg ?: return
    LaunchedEffect(Unit) { AutoClear.migrate(context) }
    LaunchedEffect(s) { AutoClear.schedule(context) }
    fun update(f: (AutoClearConfig) -> AutoClearConfig) { scope.launch { c.features.updateAutoClear(f) } }
    fun updateRule(id: String, f: (AutoClearRule) -> AutoClearRule) = update { cur -> cur.copy(rules = cur.rules.map { if (it.id == id) f(it) else it }) }
    val sel = s.rules.firstOrNull { it.id == selId } ?: s.rules.firstOrNull()

    SubPage("定時清除", onBack) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color(0xFF2A1621)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(autoClearSummary(s, chat.size), fontWeight = FontWeight.Bold, color = Molly.OnPinkContainer)
            Text("只清走通知欄，記錄仍留在通知頁和 Notion", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
        }
        Label("時間表", "點一下編輯")
        s.rules.sortedBy { it.time }.forEachIndexed { i, r ->
            Divider(i == 0)
            Row(Modifier.fillMaxWidth().clickable { selId = r.id }.heightIn(min = 64.dp).padding(start = 20.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(r.time, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = if (r.id == sel?.id) Molly.Pink else Molly.Text,
                    modifier = Modifier.width(88.dp))
                Column(Modifier.weight(1f)) {
                    Text(daysLabel(r.days), fontWeight = FontWeight.SemiBold)
                    Text(when (r.scope) {
                        AutoClearRule.SCOPE_ALL -> "全部通知"
                        AutoClearRule.SCOPE_CHAT -> "聊天類 app · ${chat.size} 個"
                        else -> if (r.apps.isEmpty()) "還沒選 app" else r.apps.take(3).joinToString("、") { labels[it] ?: app.mollyhub.ui.common.appLabel(context, it) } +
                            if (r.apps.size > 3) " 等 ${r.apps.size} 個" else ""
                    }, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                }
                Switch(r.enabled, { v -> updateRule(r.id) { it.copy(enabled = v) } })
            }
        }
        Divider(false)
        Row(Modifier.fillMaxWidth().clickable { timeFor = "new" }.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.Add, null, tint = Molly.Pink, modifier = Modifier.size(18.dp))
            Text("新增時間", color = Molly.Pink, fontWeight = FontWeight.Bold)
        }

        if (sel != null) {
            Label("${sel.time} 清除甚麼")
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..7).forEach { d ->
                        val on = d in sel.days
                        Text(DAY_NAMES[d - 1].toString(), fontWeight = FontWeight.Bold, color = if (on) Molly.OnPinkContainer else Color(0xFF7A7480),
                            modifier = Modifier.size(36.dp).clip(RoundedCornerShape(18.dp)).background(if (on) Molly.PinkContainer else Color.Transparent)
                                .border(1.dp, if (on) Color.Transparent else Color(0xFF4A4550), RoundedCornerShape(18.dp))
                                .clickable { updateRule(sel.id) { it.copy(days = if (on) it.days - d else it.days + d) } }
                                .padding(top = 8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(AutoClearRule.SCOPE_ALL, AutoClearRule.SCOPE_APPS).forEach { sc ->
                        val on = sc == sel.scope || (sc == AutoClearRule.SCOPE_APPS && sel.scope == AutoClearRule.SCOPE_CHAT)
                        Text(scopeLabel(sc), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall,
                            color = if (on) Color(0xFF2A0A1A) else Molly.TextDim,
                            modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(if (on) Molly.Pink else Color.Transparent)
                                .border(1.dp, if (on) Color.Transparent else Color(0xFF4A4550), RoundedCornerShape(16.dp))
                                .clickable { updateRule(sel.id) { it.copy(scope = sc) } }.padding(horizontal = 14.dp, vertical = 8.dp))
                    }
                }
                val list = when (sel.scope) { AutoClearRule.SCOPE_ALL -> emptySet(); AutoClearRule.SCOPE_CHAT -> chat; else -> sel.apps }
                if (sel.scope != AutoClearRule.SCOPE_ALL) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    list.sortedBy { labels[it] ?: app.mollyhub.ui.common.appLabel(context, it) }.forEach { p ->
                        Row(Modifier.clip(RoundedCornerShape(16.dp)).background(Molly.SurfaceHigh).padding(start = 6.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AppIcon(p, 20.dp)
                            Text(labels[p] ?: app.mollyhub.ui.common.appLabel(context, p), style = MaterialTheme.typography.bodySmall)
                            if (sel.scope == AutoClearRule.SCOPE_APPS) Icon(Icons.Outlined.Close, "移除", tint = Molly.TextDim,
                                modifier = Modifier.size(16.dp).clickable { updateRule(sel.id) { it.copy(apps = it.apps - p) } })
                        }
                    }
                    if (sel.scope == AutoClearRule.SCOPE_APPS) Text("＋ 加 app", color = Molly.Pink, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.clip(RoundedCornerShape(16.dp)).border(1.dp, Color(0xFF6E5263), RoundedCornerShape(16.dp))
                            .clickable { picking = true }.padding(horizontal = 12.dp, vertical = 6.dp))
                }
                Text(when (sel.scope) {
                    AutoClearRule.SCOPE_ALL -> "通知欄裡可以清走的全部清走（常駐通知、音樂播放這類不會動）。"
                    AutoClearRule.SCOPE_CHAT -> "正在轉成自選 app…"
                    else -> "每個時間各自一張清單，想清甚麼就加甚麼。也可以在通知詳情裡的「定時清除」勾選要放進哪個時間。"
                }, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { timeFor = sel.id }) { Text("改時間") }
                    TextButton(onClick = { update { cur -> cur.copy(rules = cur.rules.filter { it.id != sel.id }) }; selId = null }) { Text("刪除這個時間", color = Color(0xFFFFB4AB)) }
                }
            }
        }

        Label("其他")
        SwitchRow("保留最近 10 分鐘的", "剛收到的先不清，免得錯過", s.keepRecent, first = true) { v -> update { it.copy(keepRecent = v) } }
        FootNote("只會清走通知欄，通知頁、Notion 和管家都照樣看得到。手機要開著「通知存取」才能清。")
    }

    if (picking && sel != null) AppPickerSheet("${sel.time} 清除的 app", sel.apps, onDismiss = { picking = false }) { set ->
        updateRule(sel.id) { it.copy(scope = AutoClearRule.SCOPE_APPS, apps = set) }; picking = false
    }

    timeFor?.let { forId ->
        val cur = s.rules.firstOrNull { it.id == forId }
        val (h, m) = (cur?.time ?: "21:00").split(":").map { it.toInt() }
        val st = rememberTimePickerState(h, m, is24Hour = true)
        AlertDialog(onDismissRequest = { timeFor = null }, title = { Text(if (cur == null) "新增時間" else "改時間") },
            text = { TimePicker(st) },
            confirmButton = {
                TextButton(onClick = {
                    val t = "%02d:%02d".format(st.hour, st.minute)
                    if (cur == null) {
                        val id = System.currentTimeMillis().toString(36)
                        update { it.copy(rules = it.rules + AutoClearRule(id, t, (1..7).toSet(), AutoClearRule.SCOPE_APPS)) }
                        selId = id
                    } else updateRule(cur.id) { it.copy(time = t) }
                    timeFor = null
                }) { Text("確定") }
            },
            dismissButton = { TextButton(onClick = { timeFor = null }) { Text("取消") } })
    }
}
