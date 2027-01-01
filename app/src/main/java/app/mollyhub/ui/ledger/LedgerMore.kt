package app.mollyhub.ui.ledger

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.AppContainer
import app.mollyhub.data.LedgerConfig
import app.mollyhub.food.healthCounts
import app.mollyhub.ledger.LedgerEntryEntity
import app.mollyhub.ui.common.weekdays
import app.mollyhub.ui.theme.Molly
import java.time.LocalDate

private fun wd(d: LocalDate) = "一二三四五六日"[d.dayOfWeek.value - 1]

/** Segmented two-option toggle used on the sheet (收支｜飲食). */
@Composable
internal fun Segmented(options: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit) {
    Row(Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(Molly.SurfaceHigh).padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        options.forEach { (id, n) ->
            val on = id == selected
            Box(Modifier.fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(if (on) Molly.Pink else Color.Transparent)
                .clickable { onPick(id) }.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                Text(n, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (on) Molly.OnPink else Molly.OnPinkContainer)
            }
        }
    }
}

/** 月曆 bottom sheet (board 45d): 收支 = day's spend under each date, 飲食 = cell tinted by healthy share; 最多／最少 rows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LedgerMonthSheet(c: AppContainer, selected: LocalDate, onDismiss: () -> Unit, onPick: (LocalDate) -> Unit) {
    val today = LocalDate.now()
    var month by rememberSaveable { mutableStateOf(selected.withDayOfMonth(1).toEpochDay()) }
    var mode by rememberSaveable { mutableStateOf("money") }
    val m = LocalDate.ofEpochDay(month)
    val rows by remember(month) { c.ledger.observeRange(ms(m), ms(m.plusMonths(1))) }.collectAsState(initial = emptyList())
    val meals by remember(month) { c.food.observeDays(m, m.plusMonths(1)) }.collectAsState(initial = emptyMap())
    val spend = rows.filter { !it.internal && it.direction == LedgerEntryEntity.OUT }
        .groupBy { timeOf(it.at).toLocalDate() }.mapValues { (_, l) -> l.sumOf { it.hkdValue() ?: 0.0 } }
    val health = meals.mapValues { (_, l) -> healthCounts(l) }.filterValues { it.first + it.second > 0 }
    val share = health.mapValues { (_, hj) -> hj.first.toFloat() / (hj.first + hj.second) }
    val green = Color(if (Molly.light) 0xFFBFE8CC else 0xFF1F4A2E)
    val yellow = Color(if (Molly.light) 0xFFFFE9A8 else 0xFF4A3B12)
    val red = Color(if (Molly.light) 0xFFFFC9C2 else 0xFF4A1C1A)
    fun tint(f: Float) = if (f >= 0.5f) lerp(yellow, green, (f - 0.5f) * 2) else lerp(red, yellow, f * 2)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Molly.Surface) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            app.mollyhub.ui.common.MonthSwipe(java.time.YearMonth.from(m), { month = it.atDay(1).toEpochDay() }, between = {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Segmented(listOf("money" to "收支", "food" to "飲食"), mode) { mode = it }
                }
            }) { ym ->
                app.mollyhub.ui.common.MonthGrid(ym) { d ->
                    val future = d > today
                    val bg = if (mode == "food") share[d]?.let(::tint) ?: Color.Transparent else Color.Transparent
                    val sub = when {
                        future -> ""
                        mode == "money" -> spend[d]?.takeIf { it > 0 }?.let { "%,.0f".format(it) } ?: ""
                        else -> if (health[d] == null) (if (ym.atDay(1) == m) "—" else "") else "${(share[d]!! * 100).toInt()}%"
                    }
                    Column(Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).background(bg)
                        .then(app.mollyhub.ui.common.dayRing(d, selected))
                        .clickable(enabled = !future) { onPick(d) },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Text("${d.dayOfMonth}", fontSize = 15.sp, fontWeight = FontWeight.Bold,
                            color = if (future) Molly.Faint else Molly.Text)
                        Text(sub, fontSize = 9.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                            color = Molly.PinkText)
                    }
                }
            }
            // 最多／最少 rows (today is not finished, so it never counts).
            val past = { d: LocalDate -> d < today }
            val rowsMm: List<Triple<String, LocalDate, String>> = if (mode == "money") {
                val l = spend.filterKeys(past).filterValues { it > 0 }
                listOfNotNull(
                    l.maxByOrNull { it.value }?.let { Triple("支出最多", it.key, "HK$" + "%,.0f".format(it.value)) },
                    l.minByOrNull { it.value }?.let { Triple("支出最少", it.key, "HK$" + "%,.0f".format(it.value)) },
                )
            } else {
                val l = share.filterKeys(past)
                listOfNotNull(
                    l.maxByOrNull { it.value }?.let { Triple("最健康", it.key, "健康 ${(it.value * 100).toInt()}%") },
                    l.minByOrNull { it.value }?.let { Triple("最垃圾", it.key, "健康 ${(it.value * 100).toInt()}%") },
                )
            }
            Column {
                HorizontalDivider(color = Molly.Line)
                if (rowsMm.isEmpty()) Text("這個月還沒有記錄", fontSize = 13.sp, color = Molly.Faint, modifier = Modifier.padding(vertical = 10.dp))
                rowsMm.forEachIndexed { i, (k, d, v) ->
                    if (i > 0) HorizontalDivider(color = Molly.Line)
                    Row(Modifier.fillMaxWidth().clickable { onPick(d) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(k, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Molly.TextDim, modifier = Modifier.width(56.dp))
                        Text("${d.monthValue}/${d.dayOfMonth}（${wd(d)}）", fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text(v, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = if (k == "最健康") LedgerColors.Healthy else if (k == "最垃圾") LedgerColors.Junk else Molly.Text)
                    }
                }
                Text(if (mode == "money") "格子下面是當日支出（港幣），今日未完不計。" else "越綠越健康，越紅越垃圾；「—」是沒有飲食記錄。今日未完不計。",
                    fontSize = 11.sp, color = Molly.Muted, modifier = Modifier.padding(top = 2.dp))
            }
            OutlinedButton(onClick = { onPick(today) }, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("回到今日", color = Molly.Pink) }
        }
    }
}

/** Full screens 44b-4 / 44b-5: 支出 or 行情 with 日週月年. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LedgerFullScreen(c: AppContainer, mode: String, day: LocalDate, onBack: () -> Unit, onOpen: (String) -> Unit = {}) {
    var kind by rememberSaveable { mutableStateOf(if (mode == "ant") "d" else "m") }
    val cfg by c.features.ledger.collectAsState(initial = LedgerConfig())
    val sym = cfg.tickers.firstOrNull() ?: "ANT"
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(if (mode == "ant") "行情 · $sym" else "支出分佈", fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") } },
        )
        Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
            Segmented(listOf("d" to "日", "w" to "週", "m" to "月", "y" to "年"), kind) { kind = it }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (mode == "ant") AntFull(c, sym, kind, day) else CatFull(c, kind, day) { cat ->
                onOpen("ledger/cat?name=${android.net.Uri.encode(cat)}&kind=$kind&day=${day.toEpochDay()}")
            }
        }
    }
}

@Composable
private fun CatFull(c: AppContainer, kind: String, day: LocalDate, onCat: (String) -> Unit) {
    val p = remember(kind, day) { period(kind, day) }
    val rows by remember(p) { c.ledger.observeRange(ms(p.from), ms(p.to)) }.collectAsState(initial = emptyList())
    val out = rows.filter { !it.internal && it.direction == LedgerEntryEntity.OUT }
    val cats = out.groupBy { it.category ?: "未分類" }.mapValues { (_, l) -> l.sumOf { it.hkdValue() ?: 0.0 } to l.size }
        .filterValues { it.first > 0 }.entries.sortedByDescending { it.value.first }
    val total = cats.sumOf { it.value.first }
    Text("${p.label} 支出", fontSize = 12.sp, color = Molly.TextDim)
    Text("HK$" + "%,.0f".format(total), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
    if (cats.isNotEmpty()) Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        cats.forEach { (n, v) -> Box(Modifier.weight(v.first.toFloat()).fillMaxHeight().background(catColor(n))) }
    }
    Column {
        if (cats.isEmpty()) Text("這段時間沒有支出", color = Molly.Faint, fontSize = 13.sp)
        cats.forEachIndexed { i, (n, v) ->
            if (i > 0) HorizontalDivider(color = Molly.Line)
            Row(Modifier.fillMaxWidth().clickable { onCat(n) }.heightIn(min = 52.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(catColor(n)))
                Column(Modifier.weight(1f)) {
                    Text(n, fontWeight = FontWeight.Bold)
                    Text("${v.second} 筆 · ${(v.first / total * 100).toInt()}%", fontSize = 12.sp, color = Molly.TextDim)
                }
                Text(kShort(v.first), fontWeight = FontWeight.ExtraBold)
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Molly.TextDim, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun AntFull(c: AppContainer, sym: String, kind: String, day: LocalDate) {
    if (kind == "d") {
        val data by produceState<Result<app.mollyhub.ledger.Intraday?>?>(null, sym, day) { value = runCatching { c.ticker.intraday(sym, day) } }
        val quotes by c.ticker.quotes.collectAsState()
        val d = data?.getOrNull()
        Text("${day.monthValue}/${day.dayOfMonth}（${wd(day)}）美東 09:30–16:00", fontSize = 12.sp, color = Molly.TextDim)
        d?.last?.let { last ->
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("%.2f".format(last), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
                d.change?.let { (v, p) -> Text("%+.2f · %+.2f%%".format(v, p * 100), fontWeight = FontWeight.Bold,
                    color = if (v >= 0) LedgerColors.Green else Molly.Error, modifier = Modifier.padding(bottom = 5.dp)) }
            }
        }
        when {
            data == null -> Spacer(Modifier.height(220.dp))
            data!!.isFailure -> Text("讀不到行情：${data!!.exceptionOrNull()?.message}", color = Molly.TextDim)
            d == null -> ClosedBox(day, quotes[sym]?.closes?.lastOrNull(), 160.dp)
            else -> {
                SessionChart(d, 240.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    RangeBox("當日", d.high, d.low, Modifier.weight(1f))
                    RangeBox("52 週", d.high52, d.low52, Modifier.weight(1f))
                }
            }
        }
    } else {
        val data by produceState<Result<List<Pair<LocalDate, Double>>>?>(null, sym) { value = runCatching { c.ticker.daily(sym) } }
        val all = data?.getOrNull().orEmpty()
        val n = when (kind) { "w" -> 5; "m" -> 22; else -> 260 }
        val l = all.takeLast(n)
        when {
            data == null -> Spacer(Modifier.height(220.dp))
            data!!.isFailure -> Text("讀不到行情：${data!!.exceptionOrNull()?.message}", color = Molly.TextDim)
            l.isEmpty() -> Text("沒有資料", color = Molly.TextDim)
            else -> {
                val first = l.first().second
                val last = l.last().second
                Text("${l.first().first} – ${l.last().first} · 每日收市", fontSize = 12.sp, color = Molly.TextDim)
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("%.2f".format(last), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
                    Text("%+.2f · %+.2f%%".format(last - first, (last - first) / first * 100), fontWeight = FontWeight.Bold,
                        color = if (last >= first) LedgerColors.Green else Molly.Error, modifier = Modifier.padding(bottom = 5.dp))
                }
                DailyChart(l, 240.dp)
                RangeBox("這段時間", l.maxOf { it.second }, l.minOf { it.second })
            }
        }
    }
}

/** 44b-6: every 支出 entry of one category in the period, newest day first, with day subtotals. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LedgerCatEntriesScreen(c: AppContainer, cat: String, kind0: String, day: LocalDate, onBack: () -> Unit, onOpen: (String) -> Unit) {
    var kind by rememberSaveable { mutableStateOf(kind0) }
    val p = remember(kind, day) { period(kind, day) }
    val rows by remember(p) { c.ledger.observeRange(ms(p.from), ms(p.to)) }.collectAsState(initial = emptyList())
    val list = rows.filter { !it.internal && it.direction == LedgerEntryEntity.OUT && (it.category ?: "未分類") == cat }.sortedByDescending { it.at }
    val total = list.sumOf { it.hkdValue() ?: 0.0 }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(12.dp).clip(RoundedCornerShape(6.dp)).background(catColor(cat)))
                    Text(cat, fontWeight = FontWeight.Bold)
                }
            },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") } },
        )
        Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
            Segmented(listOf("d" to "日", "w" to "週", "m" to "月", "y" to "年"), kind) { kind = it }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text("${p.label} · ${list.size} 筆", fontSize = 12.sp, color = Molly.TextDim)
            Text("HK$" + "%,.0f".format(total), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
            if (list.isEmpty()) Text("這段時間沒有這個分類的支出", color = Molly.Faint, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
            list.groupBy { timeOf(it.at).toLocalDate() }.forEach { (d, l) ->
                Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 2.dp)) {
                    Text("${d.monthValue}/${d.dayOfMonth}（${wd(d)}）", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Molly.TextDim, modifier = Modifier.weight(1f))
                    Text("HK$" + "%,.0f".format(l.sumOf { it.hkdValue() ?: 0.0 }), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Molly.TextDim)
                }
                l.forEachIndexed { i, e ->
                    if (i > 0) HorizontalDivider(color = Molly.Line)
                    EntryRow(e) { onOpen("ledger/entry/${e.id}") }
                }
            }
            Text("只列這個分類、這段時間的條目，新的在上面。點一筆打開記錄詳情，可以在那邊改分類。", fontSize = 12.sp, color = Molly.Muted,
                modifier = Modifier.padding(top = 20.dp))
        }
    }
}
