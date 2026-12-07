package app.mollyhub.ui.settings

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mollyhub.AppContainer
import app.mollyhub.data.UnrepliedConfig
import app.mollyhub.ui.common.AppIcon
import app.mollyhub.ui.common.AppPickerSheet
import app.mollyhub.ui.common.Divider
import app.mollyhub.ui.common.FootNote
import app.mollyhub.ui.common.Label
import app.mollyhub.ui.common.SubPage
import app.mollyhub.ui.common.SwitchRow
import app.mollyhub.ui.common.appLabel
import app.mollyhub.ui.theme.Molly
import app.mollyhub.unreplied.ChatView
import app.mollyhub.unreplied.Logic
import kotlinx.coroutines.launch

private val HOURS = listOf(1, 2, 3, 6, 12, 24)

@Composable
private fun Chip(text: String, on: Boolean, onClick: () -> Unit) {
    Text(text, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall,
        color = if (on) Molly.OnPink else Molly.TextDim,
        modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(if (on) Molly.Pink else Color.Transparent)
            .border(1.dp, if (on) Color.Transparent else Molly.ChipLine, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp))
}

/** 設定 › 未回覆訊息: chats waiting on the user, and when to pass them to a bot to draft replies. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun UnrepliedScreen(c: AppContainer, onBack: () -> Unit, onRecipients: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val u = c.unreplied
    val cfgOrNull by c.features.unreplied.collectAsState(initial = null)
    val threads by c.db.chatThreads().observeWaiting().collectAsState(initial = emptyList())
    var tick by remember { mutableIntStateOf(0) }
    val waiting by produceState(emptyList<ChatView>(), threads, cfgOrNull, tick) { value = u.waiting(3) }
    val watched by produceState(emptySet<String>(), cfgOrNull) { value = u.watchedApps() }
    val chatApps by produceState(emptySet<String>()) { value = app.mollyhub.notifications.AutoClear.chatApps(context) }
    var picking by remember { mutableStateOf(false) }
    var timeOpen by remember { mutableStateOf(false) }
    var idleResult by remember { mutableStateOf<String?>(null) }
    var dailyResult by remember { mutableStateOf<String?>(null) }
    val cfg = cfgOrNull ?: return
    LaunchedEffect(cfg) { u.schedule() }
    fun update(f: (UnrepliedConfig) -> UnrepliedConfig) { scope.launch { c.features.updateUnreplied(f) } }
    val recipients = remember(tick) { c.butler.recipients() }
    val now = System.currentTimeMillis()

    SubPage("未回覆訊息", onBack) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Molly.PinkTint).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(if (waiting.isEmpty()) "暫時冇對話等緊你回 (´▽｀)" else "${waiting.size} 個對話等緊你回", fontWeight = FontWeight.Bold, color = Molly.OnPinkContainer)
            Text(buildList {
                if (cfg.idleOn) add("等 ${cfg.idleHours} 小時未處理就交俾 ${u.recipient(cfg.idleTo)?.name ?: "（未揀對象）"}")
                if (cfg.dailyOn) add("每日 ${cfg.dailyTime} 送摘要俾 ${u.recipient(cfg.dailyTo)?.name ?: "（未揀對象）"}")
            }.ifEmpty { listOf("自動傳送未開") }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
        }

        Label("等緊你回", if (waiting.isEmpty()) null else "最舊排先")
        waiting.forEachIndexed { i, v ->
            Divider(i == 0)
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AppIcon(v.packageName, 36.dp)
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(v.chat, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        Text("  " + Logic.ago(now - (v.thread?.waitingSince ?: v.lastAt)), style = MaterialTheme.typography.labelSmall, color = Molly.PinkText)
                    }
                    val last = v.lines.lastOrNull()
                    Text(last?.let { (if (v.isGroup && it.sender != null) "${it.sender}：" else "") + it.text.replace('\n', ' ') } ?: v.thread?.lastText.orEmpty(),
                        style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (v.thread?.sentAt != null && v.thread.pendingSince == null)
                        Text("已交俾 bot", style = MaterialTheme.typography.labelSmall, color = Molly.Muted)
                }
                TextButton(onClick = { scope.launch { u.mark(v.packageName, v.chat, "done"); tick++ } }) { Text("已回") }
                TextButton(onClick = { scope.launch { u.mark(v.packageName, v.chat, "mute"); tick++ } }) { Text("唔理", color = Molly.TextDim) }
            }
        }
        if (waiting.isEmpty()) FootNote("收到新訊息之後，未點開、未喺 app 睇、未回覆嘅對話會出現喺度。")

        Label("等太耐就交俾 bot")
        SwitchRow("自動交俾 bot draft 回覆", "對話等咗夠鐘仲未處理，就將嗰啲訊息一次過傳過去", cfg.idleOn, first = true) { v ->
            update { it.copy(idleOn = v, idleTo = it.idleTo ?: recipients.firstOrNull()?.id) }
        }
        Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("等幾耐", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HOURS.forEach { h -> Chip("$h 小時", cfg.idleHours == h) { update { it.copy(idleHours = h) } } }
            }
            RecipientChips(recipients, cfg.idleTo, onRecipients) { id -> update { it.copy(idleTo = id) } }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(enabled = waiting.isNotEmpty() && u.recipient(cfg.idleTo) != null && idleResult != "傳送中…", onClick = {
                    idleResult = "傳送中…"
                    scope.launch {
                        val s = u.sendIdle(force = true, via = "app")
                        idleResult = when { s == null -> "冇嘢要傳"; s.ok -> "已傳 ${waiting.size} 個對話 ✓"; else -> s.error ?: "失敗" }
                        tick++
                    }
                }) { Text("而家傳晒去") }
                idleResult?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim) }
            }
        }

        Label("每日摘要")
        SwitchRow("每日定時送聊天摘要", "過去 24 小時每個對話最後幾句，bot 揀出要回嘅幫你 draft", cfg.dailyOn, first = true) { v ->
            update { it.copy(dailyOn = v, dailyTo = it.dailyTo ?: recipients.firstOrNull()?.id) }
        }
        Divider(false)
        Row(Modifier.fillMaxWidth().clickable { timeOpen = true }.heightIn(min = 56.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("時間", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(cfg.dailyTime, fontWeight = FontWeight.ExtraBold, color = Molly.Pink)
        }
        SwitchRow("只送仲未回嘅", "關咗就連已經睇過嘅對話都送，等 bot 一齊判斷", cfg.dailyWaitingOnly) { v -> update { it.copy(dailyWaitingOnly = v) } }
        Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            RecipientChips(recipients, cfg.dailyTo, onRecipients) { id -> update { it.copy(dailyTo = id) } }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(enabled = u.recipient(cfg.dailyTo) != null && dailyResult != "傳送中…", onClick = {
                    dailyResult = "傳送中…"
                    scope.launch {
                        val s = u.sendDaily(via = "app")
                        dailyResult = when { s == null -> "未揀對象"; s.ok -> "已傳 ✓"; else -> s.error ?: "失敗" }
                    }
                }) { Text("而家試傳") }
                dailyResult?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim) }
            }
        }

        Label("睇邊啲 app", "${watched.size} 個")
        FlowRow(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            watched.sortedBy { appLabel(context, it) }.forEach { p ->
                Row(Modifier.clip(RoundedCornerShape(16.dp)).background(Molly.SurfaceHigh).padding(start = 6.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppIcon(p, 20.dp)
                    Text(appLabel(context, p), style = MaterialTheme.typography.bodySmall)
                    Icon(Icons.Outlined.Close, "移除", tint = Molly.TextDim, modifier = Modifier.size(16.dp).clickable {
                        update { it.copy(offApps = if (p in chatApps) it.offApps + p else it.offApps, extraApps = it.extraApps - p) }
                    })
                }
            }
            Text("＋ 加 app", color = Molly.Pink, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.clip(RoundedCornerShape(16.dp)).border(1.dp, Molly.ChipBorder, RoundedCornerShape(16.dp))
                    .clickable { picking = true }.padding(horizontal = 12.dp, vertical = 6.dp))
        }
        FootNote("預設係通知分類「聊天」入面嘅 app。")

        val muted = cfg.muted.sorted()
        Label("唔理嘅對話", "${muted.size} 個")
        muted.forEachIndexed { i, key ->
            val pkg = key.substringBefore('|'); val chat = key.substringAfter('|')
            Divider(i == 0)
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AppIcon(pkg, 22.dp)
                Text(chat, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { update { it.copy(muted = it.muted - key) } }) { Text("恢復") }
            }
        }

        FootNote("點樣算「未回」：對話收到新訊息就開始等你。你點開通知、喺 app 入面睇咗（app 自己收返通知，喺電腦回咗都算）、單獨滑走、或者直接喺通知回覆，就當處理咗。" +
            "MollyHub 定時清除同「全部清除」唔計。只睇到通知顯示過嘅內容，相片同語音只得一個「Photo」。MCP 工具：chats_latest、chats_unreplied、chats_mark。")
    }

    if (picking) AppPickerSheet("睇邊啲 app", watched, onDismiss = { picking = false }) { set ->
        update { it.copy(extraApps = set - chatApps, offApps = chatApps - set) }; picking = false
    }
    if (timeOpen) {
        val (h, m) = cfg.dailyTime.split(":").map { it.toIntOrNull() ?: 0 }
        val st = rememberTimePickerState(h, m, is24Hour = true)
        AlertDialog(onDismissRequest = { timeOpen = false }, title = { Text("每日摘要時間") }, text = { TimePicker(st) },
            confirmButton = { TextButton(onClick = { update { it.copy(dailyTime = "%02d:%02d".format(st.hour, st.minute)) }; timeOpen = false }) { Text("確定") } },
            dismissButton = { TextButton(onClick = { timeOpen = false }) { Text("取消") } })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecipientChips(list: List<app.mollyhub.butler.Recipient>, selected: String?, onAdd: () -> Unit, onPick: (String) -> Unit) {
    Text("傳俾邊個", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val sel = selected ?: list.singleOrNull()?.id
        list.forEach { r -> Chip(r.name + if (!r.configured) "（未設定好）" else "", r.id == sel) { onPick(r.id) } }
        Text("＋ 傳話對象", color = Molly.Pink, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.clip(RoundedCornerShape(16.dp)).border(1.dp, Molly.ChipBorder, RoundedCornerShape(16.dp))
                .clickable(onClick = onAdd).padding(horizontal = 12.dp, vertical = 6.dp))
    }
}
