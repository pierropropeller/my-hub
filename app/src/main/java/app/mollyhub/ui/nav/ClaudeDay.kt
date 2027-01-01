package app.mollyhub.ui.nav

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.AppContainer
import app.mollyhub.claude.ClaudeClient
import app.mollyhub.ui.common.CalCell
import app.mollyhub.ui.common.CalendarSheet
import app.mollyhub.ui.common.GlobalDay
import app.mollyhub.ui.common.StripSpan
import app.mollyhub.ui.common.WeekStrip
import app.mollyhub.ui.common.StripValue
import app.mollyhub.ui.common.isWeekMax
import app.mollyhub.ui.common.StripColors
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * claude.ai chats by day for the Claude section (board 51i). The chat list comes newest-updated first, so
 * scanning back until updates fall before a day finds every chat made on it or touched on it. Kept for the
 * life of the app; pull to refresh starts over.
 */
object ClaudeDayIndex {
    data class Chat(val uuid: String, val name: String, val created: ZonedDateTime, val updated: ZonedDateTime)
    data class Msg(val human: Boolean, val at: ZonedDateTime, val text: String)
    data class Detail(val updated: ZonedDateTime, val msgs: List<Msg>) {
        val turns get() = msgs.count { it.human }
    }

    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val lock = Mutex()
    private val chatsMap = linkedMapOf<String, Chat>()
    private var scanned = 0
    private var oldestSeen: ZonedDateTime? = null
    private var complete = false
    private val details = mutableMapOf<String, Detail>()
    /** Bumps whenever something new is known, so screens re-read. */
    val version = MutableStateFlow(0)

    private fun time(iso: String?): ZonedDateTime? = iso?.takeIf { it.isNotBlank() }?.let {
        runCatching { OffsetDateTime.parse(it).atZoneSameInstant(zone) }.getOrNull()
    }

    /** Every chat touched on or after [from] is known afterwards. */
    suspend fun ensure(client: ClaudeClient, from: LocalDate, fresh: Boolean = false) = lock.withLock {
        if (fresh) { chatsMap.clear(); scanned = 0; oldestSeen = null; complete = false }
        val start = from.atStartOfDay(zone)
        var grew = false
        while (!complete && oldestSeen?.isBefore(start) != true && scanned < 3000) {
            val (items, more) = client.list(50, scanned)
            scanned += items.size
            for (o in items) {
                val c = time(o.optString("created_at")) ?: continue
                val u = time(o.optString("updated_at")) ?: c
                chatsMap[o.optString("uuid")] = Chat(o.optString("uuid"), o.optString("name").ifBlank { "（未命名）" }, c, u)
                oldestSeen = u
            }
            grew = true
            if (!more || items.isEmpty()) complete = true
        }
        if (grew) version.value++
    }

    private fun covers(day: LocalDate) = complete || oldestSeen?.isBefore(day.atStartOfDay(zone)) == true

    /** Chats made on [day], or null while that day hasn't been scanned yet. */
    fun createdCount(day: LocalDate): Int? = if (!covers(day)) null else chatsMap.values.count { it.created.toLocalDate() == day }

    fun createdCounts(days: List<LocalDate>): Map<LocalDate, Int> = days.filter { covers(it) }.associateWith { d -> chatsMap.values.count { it.created.toLocalDate() == d } }

    fun created(day: LocalDate) = chatsMap.values.filter { it.created.toLocalDate() == day }.sortedBy { it.created }

    /** Older chats whose last update is on or after [day]: they may have had messages that day. */
    fun touched(day: LocalDate) = chatsMap.values.filter { it.created.toLocalDate() < day && !it.updated.toLocalDate().isBefore(day) }

    /** A chat was deleted (here or over MCP): drop it locally. */
    fun forget(uuid: String) {
        synchronized(chatsMap) { chatsMap.remove(uuid) }
        synchronized(details) { details.remove(uuid) }
        runCatching { file(uuid)?.delete() }
        version.value++
    }

    /** A chat was renamed: show the new name without refetching. */
    fun renamed(uuid: String, name: String) {
        synchronized(chatsMap) { chatsMap[uuid]?.let { chatsMap[uuid] = it.copy(name = name) } }
        version.value++
    }

    fun detail(uuid: String) = details[uuid] ?: fromDisk(uuid)?.also { synchronized(details) { details[uuid] = it } }

    /** files/claude_cache/msgs_<uuid>.json: each chat's messages, kept until the chat changes, so they survive restarts. */
    @Volatile var diskDir: java.io.File? = null
    private fun file(uuid: String) = diskDir?.let { java.io.File(it, "msgs_$uuid.json") }
    private fun fromDisk(uuid: String): Detail? = runCatching {
        val o = JSONObject(file(uuid)?.takeIf { it.exists() }?.readText() ?: return null)
        val upd = time(o.optString("updated")) ?: return null
        val a = o.getJSONArray("msgs")
        Detail(upd, (0 until a.length()).mapNotNull { i ->
            val m = a.getJSONObject(i); time(m.optString("at"))?.let { Msg(m.optBoolean("h"), it, m.optString("t")) }
        })
    }.getOrNull()
    private fun toDisk(uuid: String, d: Detail) = runCatching {
        val a = JSONArray(); d.msgs.forEach { a.put(JSONObject().put("h", it.human).put("at", it.at.toOffsetDateTime().toString()).put("t", it.text)) }
        file(uuid)?.writeText(JSONObject().put("updated", d.updated.toOffsetDateTime().toString()).put("msgs", a).toString())
    }

    private fun text(m: JSONObject): String {
        m.optString("text").takeIf { it.isNotBlank() }?.let { return it }
        val parts = m.optJSONArray("content") ?: JSONArray()
        return (0 until parts.length()).mapNotNull { i -> parts.optJSONObject(i)?.takeIf { it.optString("type") == "text" }?.optString("text")?.ifBlank { null } }
            .joinToString("\n")
    }

    /** Messages of each chat (cached until the chat changes), four at a time. */
    suspend fun loadDetails(client: ClaudeClient, chats: List<Chat>) = coroutineScope {
        val gate = Semaphore(4)
        // Rows fill in one by one (before, nothing showed until every chat had loaded, and a slow one held up the rest).
        chats.filter { detail(it.uuid)?.updated?.toInstant() != it.updated.toInstant() }.map { ch ->
            async(Dispatchers.IO) {
                gate.withPermit {
                    runCatching {
                        val conv = client.conversation(ch.uuid)
                        val ms = conv.optJSONArray("chat_messages") ?: JSONArray()
                        val list = (0 until ms.length()).mapNotNull { ms.optJSONObject(it) }.sortedBy { it.optInt("index", 0) }.mapNotNull { m ->
                            val at = time(m.optString("created_at")) ?: return@mapNotNull null
                            Msg(m.optString("sender") == "human", at, text(m).trim())
                        }
                        val d = Detail(ch.updated, list)
                        synchronized(details) { details[ch.uuid] = d }
                        toDisk(ch.uuid, d)
                        version.value++
                    }
                }
            }
        }.awaitAll()
        version.value++
    }
}

private val HM = DateTimeFormatter.ofPattern("HH:mm")
private val MDHM = DateTimeFormatter.ofPattern("M/d HH:mm")
private val MD = DateTimeFormatter.ofPattern("M/d")

private data class Row(val chat: ClaudeDayIndex.Chat, val turns: Int?, val range: String, val tag: String?, val preview: String?)

private fun rowsFor(day: LocalDate): Pair<List<Row>, List<Row>> {
    val today = LocalDate.now()
    fun fmt(t: ZonedDateTime) = if (t.toLocalDate() == day) t.format(HM) else t.format(MDHM)
    val made = ClaudeDayIndex.created(day).map { ch ->
        val d = ClaudeDayIndex.detail(ch.uuid)
        val first = d?.msgs?.firstOrNull()?.at ?: ch.created
        val last = d?.msgs?.lastOrNull()?.at ?: ch.updated
        Row(ch, d?.turns, "${fmt(first)} – ${fmt(last)}", if (last.toLocalDate() != day) "跨日" else null,
            d?.msgs?.firstOrNull { it.human }?.text)
    }
    val cont = ClaudeDayIndex.touched(day).mapNotNull { ch ->
        val d = ClaudeDayIndex.detail(ch.uuid)
        val that = d?.msgs?.filter { it.at.toLocalDate() == day }
        if (d != null && that.isNullOrEmpty()) return@mapNotNull null
        val from = that?.firstOrNull()?.at
        val to = that?.lastOrNull()?.at
        val range = if (from != null && to != null) (if (day == today) "今天 " else "") + "${from.format(HM)} – ${to.format(HM)}" else "更新於 ${fmt(ch.updated)}"
        val opened = if (ch.created.toLocalDate() == day.minusDays(1)) ch.created.format(MDHM) else ch.created.format(MD)
        Row(ch, that?.count { it.human }, range, "跨日 · $opened 開", that?.firstOrNull { it.human }?.text) to (from ?: ch.updated)
    }.sortedBy { it.second }.map { it.first }
    return made to cont
}

/** The Claude section (board 51i): chats made that day, then older chats continued that day. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@androidx.compose.runtime.Composable
fun ClaudeDayScreen(c: AppContainer, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val day by GlobalDay.date.collectAsState()
    val ver by ClaudeDayIndex.version.collectAsState()
    var span by remember { mutableStateOf(StripSpan.around(day)) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var calendar by remember { mutableStateOf(false) }
    var month by remember { mutableStateOf(YearMonth.from(day)) }
    val loggedIn = remember { ClaudeClient.loggedIn() }
    remember { ClaudeDayIndex.diskDir = java.io.File(context.filesDir, "claude_cache").apply { mkdirs() } }

    suspend fun load(fresh: Boolean) {
        if (!ClaudeClient.loggedIn()) return
        loading = true; error = null
        runCatching {
            ClaudeDayIndex.ensure(c.claude, minOf(day, span.from), fresh)
            val chats = ClaudeDayIndex.created(day) + ClaudeDayIndex.touched(day)
            ClaudeDayIndex.loadDetails(c.claude, chats)
        }.onFailure { error = it.message ?: "讀取失敗" }
        loading = false
    }
    LaunchedEffect(day) { load(false) }
    LaunchedEffect(span) { if (ClaudeClient.loggedIn()) runCatching { withContext(Dispatchers.IO) { ClaudeDayIndex.ensure(c.claude, span.from) } } }

    Column(Modifier.fillMaxSize().background(Molly.Bg)) {
        TopAppBar(title = { SourceTitle(Source.CLAUDE) }, actions = {
            IconButton(onClick = { month = YearMonth.from(day); calendar = true }) { Icon(Icons.Outlined.CalendarMonth, "月曆") }
            IconButton(onClick = { onOpen("claude/rename?day=$day") }) { Icon(Icons.Outlined.Tune, "批量改名") }
        })
        val counts = remember(ver, span) { ClaudeDayIndex.createdCounts(span.days) }
        WeekStrip(day, counts, onPick = { GlobalDay.set(it) }, onVisible = { f, t -> span = StripSpan.next(span, f, t) }) { d, sel ->
            StripValue(counts[d]?.takeIf { it > 0 }?.toString() ?: "", isWeekMax(counts, d), sel, StripColors.green())
        }
        if (!loggedIn) {
            Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("未登入 claude.ai", fontWeight = FontWeight.Bold)
                Text("到 設定 › 帳號管理 登入之後，這裡會按日子列出你的對話。", color = Molly.TextDim, fontSize = 13.sp)
                Button(onClick = { onOpen("accounts") }) { Text("去帳號管理") }
            }
            return@Column
        }
        val (made, cont) = remember(ver, day) { rowsFor(day) }
        PullToRefreshBox(isRefreshing = loading, onRefresh = { scope.launch { load(true) } }, modifier = Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
                error?.let { e -> item { Text("讀取失敗：$e（往下拉重試）", color = Molly.Error, fontSize = 13.sp, modifier = Modifier.padding(vertical = 10.dp)) } }
                if (made.isEmpty() && cont.isEmpty() && !loading) item {
                    Text("這天沒有對話", color = Molly.Muted, modifier = Modifier.padding(vertical = 24.dp))
                }
                items(made, key = { "m" + it.chat.uuid }) { r -> ChatRow(r, first = r == made.first(), context, onOpen) }
                if (cont.isNotEmpty()) {
                    item {
                        Column(Modifier.padding(top = 14.dp)) {
                            HorizontalDivider(color = Molly.Line)
                            Text("之前開的對話，今天有繼續聊".let { if (day == LocalDate.now()) it else it.replace("今天", "這天") },
                                fontSize = 12.sp, fontWeight = FontWeight.Bold, color = claudeInk(), modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                        }
                    }
                    items(cont, key = { "c" + it.chat.uuid }) { r -> ChatRow(r, first = r == cont.first(), context, onOpen) }
                }
                if (made.isNotEmpty() || cont.isNotEmpty()) item {
                    Text("點一下 → 在 Claude app 打開　·　長按 → 編輯（改名）", fontSize = 11.sp, color = Molly.Muted,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        }
    }

    if (calendar) {
        LaunchedEffect(month) { runCatching { withContext(Dispatchers.IO) { ClaudeDayIndex.ensure(c.claude, month.atDay(1)) } } }
        val mc = remember(ver, month) { ClaudeDayIndex.createdCounts((1..month.lengthOfMonth()).map { month.atDay(it) }) }
        val max = mc.values.maxOrNull() ?: 0
        CalendarSheet(month, day, onMonth = { month = it },
            cell = { d -> val n = mc[d] ?: 0; CalCell(if (n > 0) "$n" else "", app.mollyhub.ui.common.pinkTint(n.toFloat(), max.toFloat())) },
            extremes = app.mollyhub.ui.common.extremes(mc.filterKeys { it != LocalDate.now() }.filterValues { it > 0 }, "對話最多", "對話最少") { "$it 個" },
            note = "數字 = 當天開的對話", onPick = { GlobalDay.set(it); calendar = false }, onDismiss = { calendar = false })
    }
}

@Composable
private fun claudeInk() = sourceColors(Source.CLAUDE).second.let { if (Molly.light) Color(Source.CLAUDE.ink) else it }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatRow(r: Row, first: Boolean, context: android.content.Context, onOpen: (String) -> Unit) {
    if (!first) HorizontalDivider(color = Molly.Line)
    Column(Modifier.fillMaxWidth().combinedClickable(
        // Row tap does nothing on purpose (老大 kept mis-tapping into the Claude app); only the ↗ opens the chat.
        onClick = {},
        onLongClick = { onOpen("claude/rename?day=${r.chat.created.toLocalDate()}&uuid=${r.chat.uuid}") },
    ).padding(vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(r.chat.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
            r.turns?.let { Text("$it 輪", fontSize = 12.sp, color = Molly.Muted) }
            Icon(Icons.AutoMirrored.Outlined.OpenInNew, "在 Claude 打開", tint = Molly.Pink,
                modifier = Modifier.size(26.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .clickable { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://claude.ai/chat/${r.chat.uuid}"))) } }
                    .padding(4.dp))
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(r.range, fontSize = 12.sp, color = Molly.Muted)
            r.tag?.let { t ->
                val (bg, fg) = sourceColors(Source.CLAUDE)
                Text(t, fontSize = 10.sp, color = fg, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(bg).padding(horizontal = 6.dp, vertical = 1.dp))
            }
        }
        r.preview?.takeIf { it.isNotBlank() }?.let {
            Text("你：" + it.replace('\n', ' '), fontSize = 13.sp, color = Molly.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
