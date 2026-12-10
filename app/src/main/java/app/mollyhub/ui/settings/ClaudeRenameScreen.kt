package app.mollyhub.ui.settings

import android.content.Context
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.AppContainer
import app.mollyhub.claude.ClaudeChat
import app.mollyhub.claude.ClaudeClient
import app.mollyhub.claude.ClaudeTitles
import app.mollyhub.ui.common.CalCell
import app.mollyhub.ui.common.CalendarSheet
import app.mollyhub.ui.common.UndoBar
import app.mollyhub.ui.common.UndoOffer
import app.mollyhub.ui.common.calWeekday
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** " · 更新中…" while refreshing, else " · 上次更新 HH:mm" (or a date when older than today). */
private fun updatedLabel(at: Long?, refreshing: Boolean): String {
    if (refreshing) return " · 更新中…"
    if (at == null) return ""
    val t = java.time.Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
    val fmt = if (t.toLocalDate() == LocalDate.now()) "HH:mm" else "M/d HH:mm"
    return " · 上次更新 " + t.format(DateTimeFormatter.ofPattern(fmt))
}

private data class Chat(val uuid: String, val name: String, val createdAt: String, val time: String)

/** Mine = 老大's own messages on the chat's current branch; null while loading, error text on failure. */
private data class Mine(val texts: List<String>? = null, val error: String? = null)

/** Boards 50 / 50a: pick a day and its chats, then prefix (creation date, how many times 老大 spoke) + hand-typed text. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClaudeRenameScreen(c: AppContainer, onBack: () -> Unit, onLogin: () -> Unit, startDay: LocalDate? = null, preselect: String? = null) {
    val claude = c.claude
    val days = c.claudeDays
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("claude_rename", Context.MODE_PRIVATE) }
    val zone = remember { ZoneId.systemDefault() }
    val scope = rememberCoroutineScope()
    val today = LocalDate.now(zone)

    var day by remember { mutableStateOf(startDay ?: today.minusDays(1)) }
    var chats by remember { mutableStateOf<List<Chat>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val mine = remember { mutableStateMapOf<String, Mine>() }
    val selected = remember { mutableStateListOf<String>() }
    var open by remember { mutableStateOf<String?>(null) }
    val expandedMsg = remember { mutableStateListOf<String>() }
    var calendar by remember { mutableStateOf(false) }
    var month by remember { mutableStateOf(YearMonth.from(day)) }
    var step by remember { mutableStateOf(0) }
    var useDate by remember { mutableStateOf(prefs.getBoolean("date", true)) }
    var useTurns by remember { mutableStateOf(prefs.getBoolean("turns", true)) }
    val texts = remember { mutableStateMapOf<String, String>() }
    var busy by remember { mutableStateOf(false) }
    var undo by remember { mutableStateOf<UndoOffer?>(null) }
    var askDelete by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }

    var refreshTick by remember { mutableStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    var fetchedAt by remember { mutableStateOf<Long?>(null) }
    var shownDay by remember { mutableStateOf<LocalDate?>(null) }
    var pending by remember { mutableStateOf(preselect) }

    // Cached copy first; the network only on first visit of a day or a pull-to-refresh, and the old list stays until the new one arrives.
    LaunchedEffect(day, refreshTick) {
        val newDay = shownDay != day
        shownDay = day
        error = null
        if (newDay) { chats = null; fetchedAt = null; selected.clear(); open = null }
        if (!ClaudeClient.loggedIn()) { error = "還沒登入 claude.ai"; return@LaunchedEffect }
        val hm = DateTimeFormatter.ofPattern("HH:mm")
        fun show(list: List<ClaudeChat>) {
            chats = list.map { c -> Chat(c.uuid, c.name, c.createdAt,
                ClaudeTitles.parseIso(c.createdAt)?.atZoneSameInstant(zone)?.format(hm).orEmpty()) }
            list.forEach { c -> c.mine?.let { mine[c.uuid] = Mine(it) } }
            val ids = list.map { it.uuid }.toSet()
            selected.retainAll(ids)
            pending?.let { u -> if (u in ids) { if (u !in selected) selected.add(u); open = u; pending = null } }
        }
        val cached = if (newDay) days.cached(day) else null
        if (cached != null) { show(cached.chats); fetchedAt = cached.fetchedAt }
        if (cached != null && cached.chats.all { it.mine != null }) return@LaunchedEffect
        refreshing = true
        try {
            days.refresh(day, zone, onList = { show(it) },
                onChat = { c -> mine[c.uuid] = c.mine?.let { Mine(it) } ?: Mine(error = c.error ?: "讀取失敗") })
            fetchedAt = System.currentTimeMillis()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) {
            if (chats == null) error = e.message ?: "讀取失敗" else notice = "更新失敗：${e.message ?: "連不上"}（先顯示舊資料）"
        } finally { refreshing = false }
    }

    fun turns(uuid: String) = mine[uuid]?.texts?.size
    fun dateOf(ch: Chat) = ClaudeTitles.datePrefix(ch.createdAt, zone)
    fun finalName(ch: Chat) = ClaudeTitles.build(if (useDate) dateOf(ch) else null, if (useTurns) turns(ch.uuid) else null,
        texts[ch.uuid] ?: ClaudeTitles.stripPrefix(ch.name))

    BackHandler(enabled = step == 1) { step = 0 }

    Column(Modifier.fillMaxSize().background(Molly.Bg)) {
        TopAppBar(
            title = { Text(if (step == 0) "Claude 對話改名" else "改名 ${selected.size} 個對話", fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = { if (step == 1) step = 0 else onBack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") } },
            actions = {
                val list = chats.orEmpty()
                if (step == 0 && list.isNotEmpty()) {
                    val all = selected.size == list.size
                    Text(if (all) "全不選" else "全選", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Molly.PinkText,
                        modifier = Modifier.padding(end = 12.dp).clip(RoundedCornerShape(18.dp))
                            .border(1.dp, Molly.PinkText.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
                            .clickable { if (all) selected.clear() else { selected.clear(); selected.addAll(list.map { it.uuid }) } }
                            .padding(horizontal = 14.dp, vertical = 8.dp))
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Molly.Bg),
        )
        Box(Modifier.weight(1f)) {
            if (step == 0) {
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { day = day.minusDays(1) }) { Text("‹", fontSize = 22.sp, color = Molly.TextDim) }
                        Text(dayLabel(day, today), fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        IconButton(onClick = { if (day < today) day = day.plusDays(1) }, enabled = day < today) { Text("›", fontSize = 22.sp, color = if (day < today) Molly.TextDim else Molly.Faint) }
                        IconButton(onClick = { month = YearMonth.from(day); calendar = true }) { Icon(Icons.Outlined.CalendarMonth, "月曆", tint = Molly.Pink) }
                    }
                    val list = chats
                    PullToRefreshBox(isRefreshing = refreshing && list != null, onRefresh = { refreshTick++ }, modifier = Modifier.fillMaxSize()) {
                    when {
                        error != null -> Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(error!!, color = Molly.TextDim, fontSize = 14.sp)
                            if (!ClaudeClient.loggedIn()) Button(onClick = onLogin) { Text("登入 claude.ai") }
                            else Button(onClick = { refreshTick++ }) { Text("再試一次") }
                        }
                        list == null -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Molly.Pink) }
                        list.isEmpty() -> LazyColumn(Modifier.fillMaxSize()) { item {
                            Text("這天沒有開新對話" + updatedLabel(fetchedAt, refreshing), color = Molly.TextDim, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                        } }
                        else -> Column(Modifier.fillMaxSize()) {
                            Text("這天開了 ${list.size} 個對話" + updatedLabel(fetchedAt, refreshing), fontSize = 12.sp, color = Molly.Muted,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                                itemsIndexed(list, key = { _, ch -> ch.uuid }) { i, ch ->
                                    if (i > 0) HorizontalDivider(color = Molly.Line)
                                    ChatRow(ch, mine[ch.uuid], ch.uuid in selected, open == ch.uuid, expandedMsg,
                                        onPick = { if (ch.uuid in selected) selected.remove(ch.uuid) else selected.add(ch.uuid) },
                                        onOpen = { open = if (open == ch.uuid) null else ch.uuid })
                                }
                            }
                        }
                    }
                    }
                }
            } else {
                val picked = chats.orEmpty().filter { it.uuid in selected }
                LazyColumn(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                    item {
                        Text("前綴", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Molly.Muted, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val first = picked.firstOrNull()
                            PrefixOption("建立日期", first?.let { dateOf(it) } ?: "", useDate, Modifier.weight(1f)) { useDate = !useDate; prefs.edit().putBoolean("date", useDate).apply() }
                            PrefixOption("你說了幾次", "(${first?.let { turns(it.uuid) } ?: "…"})", useTurns, Modifier.weight(1f)) { useTurns = !useTurns; prefs.edit().putBoolean("turns", useTurns).apply() }
                        }
                        Text("標題（只打前綴後面的字）", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Molly.Muted, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
                    }
                    itemsIndexed(picked, key = { _, ch -> ch.uuid }) { i, ch ->
                        if (i > 0) HorizontalDivider(color = Molly.Line)
                        Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(ch.name, fontSize = 12.sp, color = Molly.Faint, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = TextStyle(textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough))
                            val prefix = ClaudeTitles.prefix(if (useDate) dateOf(ch) else null, if (useTurns) turns(ch.uuid) else null)
                            Row(Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(12.dp)).background(Molly.Surface)
                                .border(1.5.dp, Molly.Line, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (prefix.isNotEmpty()) Text(prefix + if (!useTurns) " " else "", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Molly.Pink, maxLines = 1)
                                val typed = texts[ch.uuid] ?: ClaudeTitles.stripPrefix(ch.name)
                                BasicTextField(typed, { texts[ch.uuid] = it }, singleLine = true,
                                    textStyle = TextStyle(fontSize = 15.sp, color = Molly.Text), cursorBrush = SolidColor(Molly.Pink),
                                    modifier = Modifier.weight(1f))
                                // Clears only the typed part; the pink date/count prefix stays.
                                if (typed.isNotEmpty()) Box(Modifier.size(32.dp).clip(CircleShape).clickable { texts[ch.uuid] = "" }, contentAlignment = Alignment.Center) {
                                    Icon(Icons.Outlined.Cancel, "清空", tint = Molly.Muted, modifier = Modifier.size(18.dp))
                                }
                            }
                            mine[ch.uuid]?.texts?.firstOrNull()?.let {
                                Text("你：$it", fontSize = 12.sp, color = Molly.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
            undo?.let { u -> UndoBar(u, onDone = { undo = null }, modifier = Modifier.align(Alignment.BottomCenter)) }
            notice?.let { n ->
                LaunchedEffect(n) { kotlinx.coroutines.delay(4_000); notice = null }
                Text(n, color = Color.White, fontSize = 14.sp, modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp)
                    .clip(RoundedCornerShape(14.dp)).background(Color(0xFF322B30)).padding(horizontal = 16.dp, vertical = 14.dp))
            }
        }
        HorizontalDivider(color = Molly.Line)
        Row(Modifier.fillMaxWidth().background(Molly.Bg).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (step == 0) {
                Text(if (selected.isEmpty()) "揀要改名的對話" else "已選 ${selected.size} 個", fontSize = 14.sp, color = Molly.TextDim, modifier = Modifier.weight(1f))
                val red = Color(0xFFB3261E)
                Box(Modifier.size(44.dp).clip(CircleShape).border(1.dp, if (selected.isEmpty()) Molly.Line else red.copy(alpha = 0.45f), CircleShape)
                    .clickable(enabled = selected.isNotEmpty() && !busy) { askDelete = true }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Delete, "刪除", tint = if (selected.isEmpty()) Molly.Faint else red, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Button(onClick = { step = 1 }, enabled = selected.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = Molly.Pink, contentColor = Molly.OnPink)) { Text("下一步：改名", fontWeight = FontWeight.Bold) }
            } else {
                val picked = chats.orEmpty().filter { it.uuid in selected }
                val waiting = useTurns && picked.any { turns(it.uuid) == null && mine[it.uuid]?.error == null }
                Button(onClick = {
                    busy = true
                    val plan = picked.map { Triple(it, it.name, finalName(it)) }.filter { it.second != it.third && it.third.isNotBlank() }
                    scope.launch {
                        val done = mutableListOf<Pair<Chat, String>>()
                        var failed = 0
                        for ((ch, old, new) in plan) runCatching { claude.rename(ch.uuid, new) }.onSuccess { done += ch to old }.onFailure { failed++ }
                        val renamed = done.associate { (ch, _) -> ch.uuid to (plan.first { it.first.uuid == ch.uuid }.third) }
                        chats = chats?.map { ch -> renamed[ch.uuid]?.let { ch.copy(name = it) } ?: ch }
                        texts.clear(); selected.clear(); busy = false; step = 0
                        undo = UndoOffer("已改名 ${done.size} 個 ✓" + if (failed > 0) "（$failed 個失敗）" else "", ruleLabel = null, onRule = null, onUndo = {
                            scope.launch {
                                for ((ch, old) in done) runCatching { claude.rename(ch.uuid, old) }
                                val back = done.associate { it.first.uuid to it.second }
                                chats = chats?.map { ch -> back[ch.uuid]?.let { ch.copy(name = it) } ?: ch }
                            }
                        })
                    }
                }, enabled = !busy && !waiting && picked.isNotEmpty(), modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Molly.Pink, contentColor = Molly.OnPink)) {
                    Text(when { busy -> "改名中…"; waiting -> "正在數你說了幾次…"; else -> "全部改名" }, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (askDelete) {
        val doomed = chats.orEmpty().filter { it.uuid in selected }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { askDelete = false },
            title = { Text("刪除 ${doomed.size} 個對話？", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("會在 claude.ai 真的刪掉（不是封存），刪了救不回來。", fontSize = 14.sp)
                    Text(doomed.take(12).joinToString("\n") { "・" + it.name.ifBlank { "（未命名）" } } + if (doomed.size > 12) "\n…還有 ${doomed.size - 12} 個" else "",
                        fontSize = 13.sp, color = Molly.Muted)
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    askDelete = false; busy = true
                    scope.launch {
                        val gone = mutableSetOf<String>()
                        var failed = 0
                        for (ch in doomed) runCatching { claude.delete(ch.uuid) }.onSuccess { gone += ch.uuid }.onFailure { failed++ }
                        chats = chats?.filter { it.uuid !in gone }
                        selected.removeAll(gone); gone.forEach { mine.remove(it) }
                        busy = false
                        notice = "已刪除 ${gone.size} 個對話" + if (failed > 0) "（$failed 個失敗）" else ""
                    }
                }) { Text("刪除", color = Color(0xFFB3261E), fontWeight = FontWeight.Bold) }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { askDelete = false }) { Text("取消") } },
        )
    }

    if (calendar) CalendarSheet(
        month = month, selected = day, onMonth = { month = it }, cell = { CalCell() }, extremes = emptyList(),
        note = "揀一天，列出那天開的對話", onPick = { day = it; calendar = false }, onDismiss = { calendar = false },
    )
}

private fun dayLabel(d: LocalDate, today: LocalDate): String {
    val base = "${d.monthValue}月${d.dayOfMonth}日 週${calWeekday(d)}"
    return when (d) { today -> "$base · 今天"; today.minusDays(1) -> "$base · 昨天"; else -> base }
}

@Composable
private fun ChatRow(ch: Chat, m: Mine?, picked: Boolean, open: Boolean, expanded: MutableList<String>, onPick: () -> Unit, onOpen: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(24.dp).clip(CircleShape).background(if (picked) Molly.Pink else Color.Transparent)
                .border(2.dp, if (picked) Molly.Pink else Molly.Faint, CircleShape).clickable(onClick = onPick), contentAlignment = Alignment.Center) {
                if (picked) Text("✓", color = Molly.OnPink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            val ctx = androidx.compose.ui.platform.LocalContext.current
            Column(Modifier.weight(1f).clickable(onClick = onOpen), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                // Only the small ↗ opens the chat (老大: tapping the name opened it by mistake); the name just expands like the row.
                // claude.ai links go to the Claude app when installed (verified app link), else the browser.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(ch.name.ifBlank { "（未命名）" }, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                    Box(Modifier.size(32.dp).clip(CircleShape).clickable {
                        runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://claude.ai/chat/${ch.uuid}"))
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }, contentAlignment = Alignment.Center) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, "在 Claude App 打開", tint = Molly.Pink, modifier = Modifier.size(16.dp))
                    }
                }
                val said = when { m?.texts != null -> "你說了 ${m.texts.size} 次"; m?.error != null -> "讀不到訊息"; else -> "數緊…" }
                Text("${ch.time} 開始 · $said" + if (ClaudeTitles.hasDatePrefix(ch.name)) " · 已有日期前綴" else "", fontSize = 12.sp, color = Molly.Muted)
            }
            Text(if (open) "▴" else "▾", color = Molly.Muted, fontSize = 14.sp, modifier = Modifier.width(24.dp).clickable(onClick = onOpen))
        }
        if (open) {
            val msgs = m?.texts
            when {
                msgs == null -> Text(m?.error ?: "讀取中…", fontSize = 13.sp, color = Molly.Muted, modifier = Modifier.padding(start = 36.dp))
                msgs.isEmpty() -> Text("（沒有你發的訊息）", fontSize = 13.sp, color = Molly.Muted, modifier = Modifier.padding(start = 36.dp))
                else -> msgs.forEachIndexed { k, t ->
                    val id = "${ch.uuid}:$k"
                    val ex = id in expanded
                    // Offer 展開 only when the 4-line view really cuts text off (a short message with a blank line + status tail
                    // used to count as "long" and 展開 changed nothing).
                    var cut by remember(id) { mutableStateOf(false) }
                    val long = cut || ex
                    Column(Modifier.fillMaxWidth().padding(start = 36.dp).clickable(enabled = long) { if (ex) expanded.remove(id) else expanded.add(id) }) {
                        Text("你：$t", fontSize = 13.sp, lineHeight = 19.sp, color = Molly.TextDim, maxLines = if (ex) Int.MAX_VALUE else 4,
                            overflow = TextOverflow.Ellipsis, onTextLayout = { if (!ex) cut = it.hasVisualOverflow },
                            modifier = Modifier.drawLeftBar().padding(start = 10.dp, top = 2.dp, bottom = 2.dp))
                        if (long) Text(if (ex) "收起" else "展開全文（${t.length} 字）", fontSize = 11.sp, color = Molly.PinkText, modifier = Modifier.padding(start = 10.dp))
                    }
                }
            }
        }
    }
}

/** The thin pink line left of each of 老大's messages. */
private fun Modifier.drawLeftBar(): Modifier = this.then(Modifier.drawBehind {
    drawRect(Color(0xFFF3C6DA), size = androidx.compose.ui.geometry.Size(2.dp.toPx(), size.height))
})

@Composable
private fun PrefixOption(title: String, example: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.height(56.dp).clip(RoundedCornerShape(14.dp)).background(if (on) Molly.PinkTint else Color.Transparent)
        .border(if (on) 1.5.dp else 1.dp, if (on) Molly.Pink else Molly.Line, RoundedCornerShape(14.dp))
        .clickable(onClick = onClick).padding(horizontal = 12.dp), verticalArrangement = Arrangement.Center) {
        Text((if (on) "☑ " else "☐ ") + title, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text(example, fontSize = 12.sp, color = Molly.Muted)
    }
}
