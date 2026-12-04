package app.mollyhub.ui.ledger

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.AppContainer
import app.mollyhub.data.LedgerConfig
import app.mollyhub.ledger.LedgerEntryEntity
import app.mollyhub.ui.common.DatePickButton
import app.mollyhub.ui.theme.Molly
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

private fun ms(d: LocalDate) = d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

private data class Period(val from: LocalDate, val to: LocalDate, val label: String, val buckets: List<Pair<LocalDate, LocalDate>>)

private fun period(kind: String, today: LocalDate): Period = when (kind) {
    "w" -> {
        val mon = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        Period(mon, mon.plusDays(7), "本週", (0L..6L).map { mon.plusDays(it) to mon.plusDays(it + 1) })
    }
    "y" -> {
        val jan = today.withDayOfYear(1)
        Period(jan, jan.plusYears(1), "本年", (0L..11L).map { jan.plusMonths(it) to jan.plusMonths(it + 1) })
    }
    else -> {
        val first = today.withDayOfMonth(1)
        val end = first.plusMonths(1)
        Period(first, end, "本月", generateSequence(first) { it.plusDays(7) }.takeWhile { it < end }.map { it to minOf(it.plusDays(7), end) }.toList())
    }
}

/** 流水賬 tab: period banner with the stock line, then one day of entries. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LedgerScreen(c: AppContainer, onOpen: (String) -> Unit) {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    var periodKind by rememberSaveable { mutableStateOf("m") }
    var day by rememberSaveable { mutableStateOf(today.toEpochDay()) }
    val date = LocalDate.ofEpochDay(day)
    val p = remember(periodKind, today) { period(periodKind, today) }
    val periodRows by remember(p) { c.ledger.observeRange(ms(p.from), ms(p.to)) }.collectAsState(initial = emptyList())
    val dayRows by remember(day) { c.ledger.observeRange(ms(date), ms(date.plusDays(1))) }.collectAsState(initial = emptyList())
    val todo by c.ledger.dao.observeTodo().collectAsState(initial = emptyList())
    val inbox by c.ledger.dao.observeInboxTodo().collectAsState(initial = emptyList())
    val cfg by c.features.ledger.collectAsState(initial = LedgerConfig())
    val quotes by c.ticker.quotes.collectAsState()
    val tickerErr by c.ticker.error.collectAsState()
    var tickerIdx by remember { mutableIntStateOf(0) }
    LaunchedEffect(cfg.tickers) { c.ticker.refresh(cfg.tickers) }
    LaunchedEffect(Unit) { c.ledger.ensureSeeded(); c.ledger.purgeOldImages() }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text("流水賬", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { onOpen("ledger/inbox") }) {
                        BadgedBox(badge = { if (inbox.isNotEmpty()) Badge(containerColor = Molly.Pink) { Text("${inbox.size}", color = Color(0xFF2A0A1A)) } }) {
                            Icon(Icons.Outlined.Inbox, "截圖收件匣")
                        }
                    }
                    IconButton(onClick = { onOpen("ledger/settings") }) { Icon(Icons.Outlined.Tune, "流水賬設定") }
                },
            )
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp)) {
                item { Banner(p, periodKind, periodRows, onPeriod = { periodKind = it }, cfg = cfg, quotes = quotes, tickerErr = tickerErr, idx = tickerIdx) { tickerIdx++ } }
                item {
                    val countable = dayRows.mapNotNull { it.signedHkd() }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { day-- }) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "前一日") }
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            val wd = "一二三四五六日"[date.dayOfWeek.value - 1]
                            Text((if (date == today) "今日 · " else if (date == today.minusDays(1)) "昨日 · " else "") + "${date.monthValue} 月 ${date.dayOfMonth} 日（$wd）",
                                fontWeight = FontWeight.Bold)
                            Text("支出 ${money(-countable.filter { it < 0 }.sum())} · 收入 ${money(countable.filter { it > 0 }.sum())} · ${dayRows.size} 筆",
                                style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                        }
                        DatePickButton(date) { day = it.toEpochDay() }
                        IconButton(onClick = { day++ }, enabled = date < today) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "後一日") }
                    }
                }
                if (todo.isNotEmpty()) item {
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF2E2410))
                        .clickable { onOpen("ledger/pending") }.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(LedgerColors.Yellow))
                        Text("${todo.size} 筆收付款通知沒有規則，管家今晚處理", color = Color(0xFFF7D08A), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Color(0xFFF7D08A))
                    }
                }
                if (dayRows.isEmpty()) item {
                    Text(if (date == today) "今日還沒有記錄。收付款通知會自動記進來，也可以按右下角手動記。" else "這天沒有記錄。",
                        color = Molly.TextDim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 24.dp, horizontal = 8.dp))
                }
                itemsIndexed(dayRows, key = { _, e -> e.id }) { i, e ->
                    if (i > 0) HorizontalDivider(color = LedgerColors.Line)
                    EntryRow(e) { onOpen("ledger/entry/${e.id}") }
                }
            }
        }
        FloatingActionButton(onClick = { onOpen("ledger/entry/0") }, containerColor = Molly.Pink, contentColor = Color(0xFF2A0A1A),
            shape = RoundedCornerShape(18.dp), modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
            Icon(Icons.Outlined.Add, "手動記一筆")
        }
    }
}

@Composable
private fun EntryRow(e: LedgerEntryEntity, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 58.dp).padding(vertical = 6.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val key = e.account ?: e.name
        LetterAvatar(key, key)
        Column(Modifier.weight(1f)) {
            Text(e.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(timeOf(e.at).format(DateTimeFormatter.ofPattern("HH:mm")), fontSize = 11.sp, color = Molly.TextDim)
                if (e.internal) CategoryChip("內部轉帳") else e.category?.let { CategoryChip(it) }
                Text(sourceLabel(e), fontSize = 11.sp, color = Molly.TextDim)
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(signedMoney(e), fontWeight = FontWeight.ExtraBold, color = when {
                e.internal -> LedgerColors.Muted
                e.direction == LedgerEntryEntity.IN -> LedgerColors.Green
                else -> Molly.Text
            })
            val note = when {
                e.internal -> "不計入收支"
                e.pending -> "待結算港幣"
                e.currency != "HKD" && e.hkd != null -> "≈ " + money(e.hkd)
                else -> null
            }
            note?.let { Text(it, fontSize = 11.sp, color = if (e.pending) LedgerColors.Yellow else LedgerColors.Muted) }
        }
    }
}

@Composable
private fun Banner(
    p: Period, kind: String, rows: List<LedgerEntryEntity>, onPeriod: (String) -> Unit,
    cfg: LedgerConfig, quotes: Map<String, app.mollyhub.ledger.Quote>, tickerErr: String?, idx: Int, onTicker: () -> Unit,
) {
    val vals = rows.mapNotNull { e -> e.signedHkd()?.let { e.at to it } }
    val out = -vals.filter { it.second < 0 }.sumOf { it.second }
    val inn = vals.filter { it.second > 0 }.sumOf { it.second }
    val net = inn - out
    val uncounted = rows.count { !it.internal && it.hkdValue() == null }
    val bars = p.buckets.map { (a, b) ->
        val inB = vals.filter { it.first >= ms(a) && it.first < ms(b) }
        inB.filter { it.second > 0 }.sumOf { it.second } to -inB.filter { it.second < 0 }.sumOf { it.second }
    }
    val maxBar = bars.maxOfOrNull { maxOf(it.first, it.second) }?.takeIf { it > 0 } ?: 1.0
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
        .background(Brush.linearGradient(listOf(Color(0xFF3B1027), Color(0xFF1A1218)), start = Offset(0f, 0f), end = Offset(900f, 700f)))
        .padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("w" to "本週", "m" to "本月", "y" to "本年").forEach { (id, n) ->
                val on = id == kind
                Text(n, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (on) Color(0xFF2A0A1A) else Molly.OnPinkContainer,
                    modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(if (on) Molly.Pink else Color.Transparent)
                        .clickable { onPeriod(id) }.padding(horizontal = 12.dp, vertical = 6.dp))
            }
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("${p.label}淨額", fontSize = 12.sp, color = Color(0xFFFFB0D0))
                Text(hkdShort(net), fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = if (net > 0) LedgerColors.Green else Molly.OnPinkContainer)
                Text("支出 ${money(out)} · 收入 ${money(inn)}", fontSize = 12.sp, color = Molly.TextDim)
                if (uncounted > 0) Text("另有 $uncounted 筆外幣未計", fontSize = 11.sp, color = LedgerColors.Yellow)
            }
            Row(Modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                bars.forEach { (up, down) ->
                    Column(Modifier.width(6.dp).height(48.dp)) {
                        Spacer(Modifier.weight(1f))
                        Box(Modifier.fillMaxWidth().height((up / maxBar * 22).dp).clip(RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)).background(LedgerColors.Green))
                        Box(Modifier.fillMaxWidth().height(1.dp).background(LedgerColors.Chip))
                        Box(Modifier.fillMaxWidth().height((down / maxBar * 22).dp).clip(RoundedCornerShape(bottomStart = 2.dp, bottomEnd = 2.dp)).background(Molly.Pink))
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        if (cfg.tickers.isNotEmpty()) {
            val sym = cfg.tickers[idx % cfg.tickers.size]
            val q = quotes[sym]
            HorizontalDivider(color = Color(0xFF4A2A3A))
            Row(Modifier.fillMaxWidth().clickable(onClick = onTicker), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("行情", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Molly.OnPinkContainer)
                Text(q?.let { (it.name ?: sym) + " · " + "%,.2f".format(it.price) } ?: if (tickerErr != null) "讀取失敗" else "讀取中…",
                    fontSize = 12.sp, color = Molly.TextDim, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sym, fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                val ch = q?.weekChange
                val up = (ch ?: 0.0) >= 0
                val col = if (up) LedgerColors.Green else Molly.Pink
                if (q != null && q.closes.size >= 2) Canvas(Modifier.width(44.dp).height(16.dp)) {
                    val pts = q.closes.takeLast(22)
                    val lo = pts.min(); val hi = pts.max(); val span = (hi - lo).takeIf { it > 0 } ?: 1.0
                    val path = Path()
                    pts.forEachIndexed { i, v ->
                        val x = size.width * i / (pts.size - 1); val y = size.height - (size.height * ((v - lo) / span)).toFloat()
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, col, style = Stroke(width = 1.6.dp.toPx()))
                }
                if (ch != null) Text((if (up) "+" else "") + "%.1f%% 週".format(ch * 100), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = col,
                    textAlign = TextAlign.End)
            }
        }
    }
}
