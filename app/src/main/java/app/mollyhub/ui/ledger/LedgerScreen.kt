package app.mollyhub.ui.ledger

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.ViewWeek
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
import app.mollyhub.ui.common.weekdays
import app.mollyhub.ui.theme.Molly
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

private fun ms(d: LocalDate) = d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

private data class Period(val from: LocalDate, val to: LocalDate, val label: String, val kind: String)

private val PERIODS = listOf("d", "w", "m", "y")

/** The day / week / month / year that contains [date]. */
private fun period(kind: String, date: LocalDate): Period = when (kind) {
    "d" -> Period(date, date.plusDays(1), if (date == LocalDate.now()) "本日" else "${date.monthValue}/${date.dayOfMonth}", kind)
    "w" -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).let { Period(it, it.plusDays(7), if (LocalDate.now() in it..it.plusDays(6)) "本週" else "該週", kind) }
    "y" -> date.withDayOfYear(1).let { Period(it, it.plusYears(1), if (it.year == LocalDate.now().year) "本年" else "${it.year} 年", kind) }
    else -> date.withDayOfMonth(1).let { Period(it, it.plusMonths(1), if (it == LocalDate.now().withDayOfMonth(1)) "本月" else "${it.monthValue} 月", kind) }
}

/** Bars inside a period: 3-hour blocks, days, weeks or months. */
private fun buckets(p: Period): List<Pair<Long, Long>> = when (p.kind) {
    "d" -> (0 until 8).map { ms(p.from) + it * 3 * 3_600_000L to ms(p.from) + (it + 1) * 3 * 3_600_000L }
    "w" -> (0L..6L).map { ms(p.from.plusDays(it)) to ms(p.from.plusDays(it + 1)) }
    "y" -> (0L..11L).map { ms(p.from.plusMonths(it)) to ms(p.from.plusMonths(it + 1)) }
    else -> generateSequence(p.from) { it.plusDays(7) }.takeWhile { it < p.to }.map { ms(it) to ms(minOf(it.plusDays(7), p.to)) }.toList()
}

/** −1,020 / +880 / ±0 / "" (no entries). */
private fun shortNet(rows: List<LedgerEntryEntity>): String {
    if (rows.isEmpty()) return ""
    val v = rows.mapNotNull { it.signedHkd() }.sum()
    return when { v > 0.5 -> "+" + "%,.0f".format(v); v < -0.5 -> "−" + "%,.0f".format(-v); else -> "±0" }
}

/** 流水賬 tab: small banner (淨額 / 性質 × 日週月年), week strip with each day's net, then that day's entries. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LedgerScreen(c: AppContainer, onOpen: (String) -> Unit) {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    var periodKind by rememberSaveable { mutableStateOf("w") }
    var view by rememberSaveable { mutableStateOf("net") }
    var monthMode by rememberSaveable { mutableStateOf(false) }
    var day by rememberSaveable { mutableStateOf(today.toEpochDay()) }
    var monthShown by rememberSaveable { mutableStateOf(today.withDayOfMonth(1).toEpochDay()) }
    val date = LocalDate.ofEpochDay(day)
    val p = remember(periodKind, day) { period(periodKind, date) }
    val week = remember(day) { date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).let { m -> (0L..6L).map { m.plusDays(it) } } }
    val periodRows by remember(p) { c.ledger.observeRange(ms(p.from), ms(p.to)) }.collectAsState(initial = emptyList())
    val weekRows by remember(week) { c.ledger.observeRange(ms(week.first()), ms(week.last().plusDays(1))) }.collectAsState(initial = emptyList())
    val month = LocalDate.ofEpochDay(monthShown)
    val monthRows by remember(monthShown, monthMode) {
        if (monthMode) c.ledger.observeRange(ms(month), ms(month.plusMonths(1))) else kotlinx.coroutines.flow.flowOf(emptyList())
    }.collectAsState(initial = emptyList())
    val dayRows = weekRows.filter { timeOf(it.at).toLocalDate() == date }
    val todo by c.ledger.dao.observeTodo().collectAsState(initial = emptyList())
    val cfg by c.features.ledger.collectAsState(initial = LedgerConfig())
    val quotes by c.ticker.quotes.collectAsState()
    var tickerIdx by remember { mutableIntStateOf(0) }
    LaunchedEffect(cfg.tickers) { c.ticker.refresh(cfg.tickers) }
    LaunchedEffect(Unit) { c.ledger.ensureSeeded(); c.ledger.purgeOldImages() }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text("流水賬", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { monthShown = date.withDayOfMonth(1).toEpochDay(); monthMode = !monthMode }) {
                        Icon(if (monthMode) Icons.Outlined.ViewWeek else Icons.Outlined.CalendarMonth, if (monthMode) "週檢視" else "選日期")
                    }
                    IconButton(onClick = { onOpen("ledger/settings") }) { Icon(Icons.Outlined.Tune, "流水賬設定") }
                },
            )
            if (monthMode) {
                MonthGrid(month, date, monthRows, onShift = { monthShown = month.plusMonths(it).toEpochDay() }) { d -> day = d.toEpochDay(); monthMode = false }
                return@Column
            }
            // Same metrics as 時間線: full-width week strip, everything else 16 dp from the edges.
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
                item {
                    Banner(p, view, periodRows, cfg, quotes, tickerIdx,
                        onView = { view = if (view == "net") "cat" else "net" },
                        onPeriod = { periodKind = PERIODS[(PERIODS.indexOf(periodKind) + 1) % PERIODS.size] },
                        onTicker = { tickerIdx++ })
                }
                item {
                    val byDay = weekRows.groupBy { timeOf(it.at).toLocalDate() }
                    app.mollyhub.ui.common.WeekStrip(date, week, emptyMap(), onPick = { day = it.toEpochDay() },
                        onShift = { day = date.plusWeeks(it).let { d -> minOf(d, today) }.toEpochDay() }) { d, sel ->
                        val amt = shortNet(byDay[d].orEmpty())
                        Text(amt.ifEmpty { " " }, fontSize = 10.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                            color = if (amt.startsWith("+")) LedgerColors.Green else if (sel) Color(0xFFFFB0D0) else LedgerColors.Muted)
                    }
                }
                if (todo.isNotEmpty()) item {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF2E2410))
                        .clickable { onOpen("ledger/pending") }.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(LedgerColors.Yellow))
                        Text("${todo.size} 筆收付款通知沒有規則", color = Color(0xFFF7D08A), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Color(0xFFF7D08A))
                    }
                }
                if (dayRows.isEmpty()) item {
                    Text(if (date == today) "今日還沒有記錄。收付款通知會自動記進來，也可以按右下角手動記。" else "這天沒有記錄。",
                        color = Molly.TextDim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 24.dp, horizontal = 24.dp))
                }
                itemsIndexed(dayRows, key = { _, e -> e.id }) { i, e ->
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        if (i > 0) HorizontalDivider(color = LedgerColors.Line)
                        EntryRow(e) { onOpen("ledger/entry/${e.id}") }
                    }
                }
            }
        }
        FloatingActionButton(onClick = { onOpen("ledger/entry/0") }, containerColor = Molly.Pink, contentColor = Color(0xFF2A0A1A),
            shape = RoundedCornerShape(18.dp), modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
            Icon(Icons.Outlined.Add, "手動記一筆")
        }
    }
}

/** Week of days, each with that day's net under the date (like 時間線's week strip). */
@Composable
private fun LedgerWeek(selected: LocalDate, week: List<LocalDate>, rows: List<LedgerEntryEntity>, onPick: (LocalDate) -> Unit, onShift: (Long) -> Unit) {
    val today = LocalDate.now()
    val byDay = rows.groupBy { timeOf(it.at).toLocalDate() }
    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onShift(-1) }) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "上一週") }
        Text("${selected.year} 年 ${selected.monthValue} 月", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (selected != today) Text("回到今天", color = Molly.Pink, modifier = Modifier.clickable { onPick(today) }.padding(8.dp))
        IconButton(onClick = { onShift(1) }, enabled = week.last() < today) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "下一週") }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        week.forEachIndexed { i, d ->
            val sel = d == selected
            val future = d > today
            val amt = shortNet(byDay[d].orEmpty())
            Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(if (sel) Molly.PinkContainer else Color.Transparent)
                .clickable(enabled = !future) { onPick(d) }.padding(vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(weekdays[i], fontSize = 11.sp, lineHeight = 14.sp, color = if (sel) Molly.OnPinkContainer else Molly.TextDim)
                Text("${d.dayOfMonth}", fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold,
                    color = when { sel -> Molly.OnPinkContainer; future -> Molly.Outline; d == today -> Molly.Pink; else -> Molly.Text })
                Text(amt.ifEmpty { " " }, fontSize = 10.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                    color = if (amt.startsWith("+")) LedgerColors.Green else if (sel) Color(0xFFFFB0D0) else LedgerColors.Muted)
            }
        }
    }
}

/** Month grid opened from the calendar button: tint = how much that day moved (green = net in, pink = net out). */
@Composable
private fun MonthGrid(month: LocalDate, selected: LocalDate, rows: List<LedgerEntryEntity>, onShift: (Long) -> Unit, onPick: (LocalDate) -> Unit) {
    val today = LocalDate.now()
    val net = rows.groupBy { timeOf(it.at).toLocalDate() }.mapValues { (_, l) -> l.mapNotNull { it.signedHkd() }.sum() }
    val max = net.values.maxOfOrNull { kotlin.math.abs(it) }?.takeIf { it > 0 } ?: 1.0
    Column(Modifier.padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onShift(-1) }) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "上個月") }
            Text("${month.year} 年 ${month.monthValue} 月", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            IconButton(onClick = { onShift(1) }, enabled = month.plusMonths(1) <= today) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "下個月") }
        }
        Row(Modifier.fillMaxWidth()) {
            weekdays.forEach { Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = 11.sp, color = Molly.TextDim) }
        }
        val lead = month.dayOfWeek.value - 1
        val cells = (0 until lead).map { null } + (1..month.lengthOfMonth()).map { month.withDayOfMonth(it) }
        cells.chunked(7).forEach { wk ->
            Row(Modifier.fillMaxWidth()) {
                (0 until 7).forEach { i ->
                    val d = wk.getOrNull(i)
                    Box(Modifier.weight(1f).aspectRatio(0.82f).padding(3.dp)) {
                        if (d != null) {
                            val v = net[d]
                            val a = v?.let { 0.2f + 0.65f * (kotlin.math.abs(it) / max).toFloat() } ?: 0f
                            val tint = if ((v ?: 0.0) > 0) LedgerColors.Green else Molly.Pink
                            Column(Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = a * 0.6f))
                                .then(if (d == selected) Modifier.border(2.dp, Molly.Pink, RoundedCornerShape(10.dp)) else Modifier)
                                .clickable(enabled = d <= today) { onPick(d) },
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("${d.dayOfMonth}", color = if (d > today) Molly.Outline else Molly.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                if (v != null) Text(shortNet(rows.filter { timeOf(it.at).toLocalDate() == d }), fontSize = 8.sp, maxLines = 1, color = Molly.Text)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text("綠色是當天淨收入，粉紅是淨支出，顏色越深金額越大。", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, modifier = Modifier.padding(horizontal = 4.dp))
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
private fun BannerChip(text: String, onClick: () -> Unit) {
    Row(Modifier.height(26.dp).clip(RoundedCornerShape(13.dp)).background(Color(0xC70D0B0E)).clickable(onClick = onClick).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Molly.OnPinkContainer)
        Icon(Icons.Outlined.SwapHoriz, null, tint = Molly.OnPinkContainer, modifier = Modifier.size(12.dp))
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Banner(
    p: Period, view: String, rows: List<LedgerEntryEntity>, cfg: LedgerConfig, quotes: Map<String, app.mollyhub.ledger.Quote>, idx: Int,
    onView: () -> Unit, onPeriod: () -> Unit, onTicker: () -> Unit,
) {
    val vals = rows.mapNotNull { e -> e.signedHkd()?.let { e.at to it } }
    val out = -vals.filter { it.second < 0 }.sumOf { it.second }
    val inn = vals.filter { it.second > 0 }.sumOf { it.second }
    val net = inn - out
    val netColor = if (net > 0) LedgerColors.Green else Molly.OnPinkContainer
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).height(132.dp).clip(RoundedCornerShape(20.dp))
        .background(Brush.linearGradient(listOf(Color(0xFF3B1027), Color(0xFF1A1218)), start = Offset(0f, 0f), end = Offset(900f, 700f)))
        .padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            BannerChip(if (view == "net") "淨額" else "性質", onView)
            BannerChip(p.label, onPeriod)
            Spacer(Modifier.weight(1f))
            if (cfg.tickers.isNotEmpty()) {
                val sym = cfg.tickers[idx % cfg.tickers.size]
                val ch = quotes[sym]?.weekChange
                Row(Modifier.height(26.dp).clip(RoundedCornerShape(13.dp)).background(Color(0xC70D0B0E)).clickable(onClick = onTicker).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(sym, fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, color = Molly.Text)
                    Text(ch?.let { (if (it >= 0) "+" else "") + "%.1f%%".format(it * 100) } ?: "…", fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        color = if ((ch ?: 0.0) >= 0) LedgerColors.Green else Molly.Pink)
                }
            }
        }
        if (view == "net") {
            val bars = buckets(p).map { (a, b) ->
                val inB = vals.filter { it.first >= a && it.first < b }
                inB.filter { it.second > 0 }.sumOf { it.second } to -inB.filter { it.second < 0 }.sumOf { it.second }
            }
            val maxBar = bars.maxOfOrNull { maxOf(it.first, it.second) }?.takeIf { it > 0 } ?: 1.0
            Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(if (net == 0.0) "±HK$0" else hkdShort(net), fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = netColor, lineHeight = 32.sp, maxLines = 1)
                    Text("支出 ${money(out)} · 收入 ${money(inn)}", fontSize = 12.sp, lineHeight = 16.sp, color = Molly.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(Modifier.height(52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    bars.forEach { (up, down) ->
                        Column(Modifier.width(5.dp).height(52.dp)) {
                            Spacer(Modifier.weight(1f))
                            Box(Modifier.fillMaxWidth().height((up / maxBar * 24).dp).clip(RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)).background(LedgerColors.Green))
                            Box(Modifier.fillMaxWidth().height(1.dp).background(LedgerColors.Chip))
                            Box(Modifier.fillMaxWidth().height((down / maxBar * 24).dp).clip(RoundedCornerShape(bottomStart = 2.dp, bottomEnd = 2.dp)).background(Molly.Pink))
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        } else {
            val cats = rows.filter { !it.internal && it.direction == LedgerEntryEntity.OUT }
                .groupBy { it.category ?: "未分類" }.mapValues { (_, l) -> l.sumOf { it.hkdValue() ?: 0.0 } }
                .filterValues { it > 0 }.entries.sortedByDescending { it.value }
            val top = if (cats.size > 5) cats.take(4).map { it.key to it.value } + ("其他" to cats.drop(4).sumOf { it.value }) else cats.map { it.key to it.value }
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.Bottom)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("支出 ${money(out)}", fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text("淨額 ", fontSize = 11.sp, color = Molly.TextDim)
                    Text(if (net == 0.0) "±HK$0" else hkdShort(net), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = netColor)
                }
                if (top.isEmpty()) Text("這段時間沒有支出", fontSize = 11.sp, color = Molly.TextDim)
                else {
                    Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        top.forEach { (n, v) -> Box(Modifier.weight(v.toFloat()).fillMaxHeight().background(catColor(n))) }
                    }
                    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        top.forEach { (n, v) ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                Box(Modifier.size(7.dp).clip(RoundedCornerShape(4.dp)).background(catColor(n)))
                                Text(n, fontSize = 11.sp, lineHeight = 14.sp, color = Molly.TextDim, maxLines = 1)
                                Text(kShort(v), fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun catColor(name: String) = if (name == "其他" || name == "未分類") LedgerColors.Muted else LedgerColors.category(name).second

private fun kShort(v: Double) = "HK$" + if (v >= 10_000) "%.1fk".format(v / 1000) else "%,.0f".format(v)
