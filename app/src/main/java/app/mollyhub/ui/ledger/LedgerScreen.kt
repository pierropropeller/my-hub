package app.mollyhub.ui.ledger

import androidx.compose.foundation.Canvas
import app.mollyhub.food.healthCounts
import app.mollyhub.food.MealView
import app.mollyhub.food.FoodSlots
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.produceState
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.Inbox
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

internal fun ms(d: LocalDate) = d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

internal data class Period(val from: LocalDate, val to: LocalDate, val label: String, val kind: String)

internal val PERIODS = listOf("d", "w", "m", "y")

/** The day / week / month / year that contains [date]. */
internal fun period(kind: String, date: LocalDate): Period = when (kind) {
    "d" -> Period(date, date.plusDays(1), if (date == LocalDate.now()) "本日" else "${date.monthValue}/${date.dayOfMonth}", kind)
    "w" -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).let { Period(it, it.plusDays(7), if (LocalDate.now() in it..it.plusDays(6)) "本週" else "該週", kind) }
    "y" -> date.withDayOfYear(1).let { Period(it, it.plusYears(1), if (it.year == LocalDate.now().year) "本年" else "${it.year} 年", kind) }
    else -> date.withDayOfMonth(1).let { Period(it, it.plusMonths(1), if (it == LocalDate.now().withDayOfMonth(1)) "本月" else "${it.monthValue} 月", kind) }
}

/** Bars inside a period: 3-hour blocks, days, weeks or months. */
internal fun buckets(p: Period): List<Pair<Long, Long>> = when (p.kind) {
    "d" -> (0 until 8).map { ms(p.from) + it * 3 * 3_600_000L to ms(p.from) + (it + 1) * 3 * 3_600_000L }
    "w" -> (0L..6L).map { ms(p.from.plusDays(it)) to ms(p.from.plusDays(it + 1)) }
    "y" -> (0L..11L).map { ms(p.from.plusMonths(it)) to ms(p.from.plusMonths(it + 1)) }
    else -> generateSequence(p.from) { it.plusDays(7) }.takeWhile { it < p.to }.map { ms(it) to ms(minOf(it.plusDays(7), p.to)) }.toList()
}

/** −1,020 / +880 / ±0 / "" (no entries). */
internal fun shortNet(rows: List<LedgerEntryEntity>): String {
    if (rows.isEmpty()) return ""
    val v = rows.mapNotNull { it.signedHkd() }.sum()
    return when { v > 0.5 -> "+" + "%,.0f".format(v); v < -0.5 -> "−" + "%,.0f".format(-v); else -> "±0" }
}

/** 流水賬 tab (boards 44b + 45c): 支出｜行情 banner, week strip, that day's 收付款, then 飲食 by meal. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LedgerScreen(c: AppContainer, onOpen: (String) -> Unit) {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    var ant by rememberSaveable { mutableStateOf(false) }
    var sheet by rememberSaveable { mutableStateOf(false) }
    val date by app.mollyhub.ui.common.GlobalDay.date.collectAsState()
    val day = date.toEpochDay()
    val monthStart = today.withDayOfMonth(1)
    val monthRows by remember(monthStart) { c.ledger.observeRange(ms(monthStart), ms(monthStart.plusMonths(1))) }.collectAsState(initial = emptyList())
    var span by remember { mutableStateOf(app.mollyhub.ui.common.StripSpan.around(date)) }
    val weekRows by remember(span) { c.ledger.observeRange(ms(span.from), ms(span.to)) }.collectAsState(initial = emptyList())
    val dayRows by remember(day) { c.ledger.observeRange(ms(date), ms(date.plusDays(1))) }.collectAsState(initial = emptyList())
    val meals by remember(day) { c.food.observeDays(date, date.plusDays(1)) }.collectAsState(initial = emptyMap())
    val dayMeals = meals[date].orEmpty()
    val todo by c.ledger.dao.observeTodo().collectAsState(initial = emptyList())
    val inbox by c.ledger.dao.observeInboxTodo().collectAsState(initial = emptyList())
    val cfg by c.features.ledger.collectAsState(initial = LedgerConfig())
    val foodOn by produceState(false) { value = c.food.configured() }
    LaunchedEffect(Unit) { c.ledger.ensureSeeded(); c.ledger.purgeOldImages(); c.food.pullIfStale(3 * 60_000L) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { app.mollyhub.ui.nav.SourceTitle(app.mollyhub.ui.nav.Source.LEDGER) },
            actions = {
                IconButton(onClick = { onOpen("wish") }) { Icon(androidx.compose.material.icons.Icons.Outlined.ShoppingCart, "物慾清單") }
                IconButton(onClick = { onOpen("ledger/inbox") }) {
                    BadgedBox(badge = { if (inbox.isNotEmpty()) Badge(containerColor = Molly.Pink, contentColor = Molly.OnPink) { Text("${inbox.size}") } }) {
                        Icon(Icons.Outlined.Inbox, "截圖收件匣")
                    }
                }
                IconButton(onClick = { sheet = true }) { Icon(Icons.Outlined.CalendarMonth, "月曆") }
                IconButton(onClick = { onOpen("ledger/settings") }) { Icon(Icons.Outlined.Tune, "流水賬設定") }
            },
        )
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Banner(c, ant, date, monthRows, cfg, onMode = { ant = it },
                    onFull = { onOpen("ledger/full/${if (ant) "ant" else "cat"}?day=${date.toEpochDay()}") })
            }
            item {
                val byDay = weekRows.groupBy { timeOf(it.at).toLocalDate() }
                app.mollyhub.ui.common.WeekStrip(date, emptyMap(), onPick = { app.mollyhub.ui.common.GlobalDay.set(it) },
                    onVisible = { f, t -> span = app.mollyhub.ui.common.StripSpan.next(span, f, t) }) { d, sel ->
                    val amt = shortNet(byDay[d].orEmpty())
                    Text(amt.ifEmpty { " " }, fontSize = 10.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                        color = if (amt.startsWith("+")) LedgerColors.Green else if (sel) Molly.PinkText else LedgerColors.Muted)
                }
            }
            if (todo.isNotEmpty()) item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(Molly.WarnBg)
                    .clickable { onOpen("ledger/pending") }.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(LedgerColors.Yellow))
                    Text("${todo.size} 筆收付款通知沒有規則", color = Molly.WarnText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Molly.WarnText)
                }
            }
            item { SectionHead("收付款", if (dayRows.isEmpty()) null else "${dayRows.size} 筆") }
            if (dayRows.isEmpty()) item {
                Text(if (date == today) "今日還沒有記錄" else "這天沒有記錄", color = Molly.Faint, fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
            }
            itemsIndexed(dayRows, key = { _, e -> e.id }) { i, e ->
                Column(Modifier.padding(horizontal = 16.dp)) {
                    if (i > 0) HorizontalDivider(color = LedgerColors.Line)
                    EntryRow(e) { onOpen("ledger/entry/${e.id}") }
                }
            }
            if (foodOn || dayMeals.isNotEmpty()) {
                item { FoodHead(dayMeals) }
                val slots = FoodSlots.visible(dayMeals.mapNotNull { it.meal.slot })
                val bySlot = dayMeals.groupBy { it.meal.slot?.takeIf { s -> s in FoodSlots.ORDER } ?: "其他" }
                val shown = (slots + (if (bySlot.containsKey("其他")) listOf("其他") else emptyList()))
                itemsIndexed(shown, key = { _, s -> "meal-$s" }) { i, slot ->
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        if (i > 0) HorizontalDivider(color = LedgerColors.Line)
                        MealRow(slot, bySlot[slot].orEmpty())
                    }
                }
            }
        }
    }
    if (sheet) LedgerMonthSheet(c, date, onDismiss = { sheet = false }) { d -> app.mollyhub.ui.common.GlobalDay.set(d); sheet = false }
}

@Composable
private fun SectionHead(title: String, trailing: String?) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Molly.TextDim, modifier = Modifier.weight(1f))
        trailing?.let { Text(it, fontSize = 12.sp, color = Molly.Muted) }
    }
}

/** 飲食 + day ratio bar 健康 n · 垃圾 n. */
@Composable
private fun FoodHead(meals: List<MealView>) {
    val (h, j) = healthCounts(meals)
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("飲食", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Molly.TextDim)
        if (h + j > 0) {
            Row(Modifier.width(64.dp).height(6.dp).clip(RoundedCornerShape(3.dp))) {
                if (h > 0) Box(Modifier.weight(h.toFloat()).fillMaxHeight().background(LedgerColors.Healthy))
                if (j > 0) Box(Modifier.weight(j.toFloat()).fillMaxHeight().background(LedgerColors.Junk))
            }
            Text("健康 $h · 垃圾 $j", fontSize = 11.sp, color = Molly.TextDim)
        }
    }
}

/** One meal slot: foods one per line (類型 chip, 健康/垃圾 dot, name), people as small avatars on the right. */
@Composable
private fun MealRow(slot: String, meals: List<MealView>) {
    val foods = meals.flatMap { m -> m.foods.ifEmpty { if (m.meal.title.isNotBlank()) listOf(app.mollyhub.food.FoodItemEntity("", m.meal.title, null, null)) else emptyList() } }
    val people = meals.flatMap { it.people }.distinctBy { it.notionId }
    Row(Modifier.fillMaxWidth().heightIn(min = if (foods.isEmpty()) 40.dp else 56.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(slot, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (foods.isEmpty()) Molly.Faint else Molly.Text, modifier = Modifier.width(44.dp))
        if (foods.isEmpty()) {
            Text("沒有記錄", fontSize = 13.sp, color = Molly.Faint, modifier = Modifier.weight(1f))
            return@Row
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            foods.forEach { f ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val type = f.type?.substringBefore("、")
                    if (type != null) {
                        val (bg, fg) = LedgerColors.foodType(type)
                        Text(type, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = fg, textAlign = TextAlign.Center, maxLines = 1,
                            modifier = Modifier.width(58.dp).clip(RoundedCornerShape(6.dp)).background(bg).padding(vertical = 1.dp))
                    } else Spacer(Modifier.width(58.dp))
                    Box(Modifier.size(7.dp).clip(RoundedCornerShape(4.dp)).background(when (f.camp) {
                        "健康" -> LedgerColors.Healthy; "垃圾" -> LedgerColors.Junk; else -> Color.Transparent }))
                    Text(f.name, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (people.isNotEmpty()) Row(Modifier.align(Alignment.Top).padding(top = 1.dp)) {
            people.take(4).forEachIndexed { i, p ->
                Box(Modifier.padding(start = if (i == 0) 0.dp else 0.dp).offset(x = (-6 * i).dp).size(24.dp).clip(RoundedCornerShape(12.dp))
                    .background(Molly.Bg).padding(2.dp).clip(RoundedCornerShape(10.dp)).background(LedgerColors.avatar(p.name)),
                    contentAlignment = Alignment.Center) {
                    Text(p.name.take(1), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF1F1A1D))
                }
            }
        }
    }
}

@Composable
internal fun EntryRow(e: LedgerEntryEntity, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val key = e.account ?: e.name
        LetterAvatar(key, key)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(e.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (e.internal) CategoryChip("內部轉帳") else e.category?.let { CategoryChip(it) }
                Text(sourceLabel(e), fontSize = 12.sp, color = Molly.TextDim)
                val note = when {
                    e.internal -> "不計入收支"
                    e.pending -> "待結算港幣"
                    e.currency != "HKD" && e.hkd != null -> "≈ " + money(e.hkd)
                    else -> null
                }
                note?.let { Text(it, fontSize = 12.sp, color = if (e.pending) LedgerColors.Yellow else LedgerColors.Muted, maxLines = 1) }
            }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(timeOf(e.at).format(DateTimeFormatter.ofPattern("HH:mm")), fontSize = 12.sp, color = Molly.TextDim)
            Text(signedMoney(e), fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, color = when {
                e.internal -> LedgerColors.Muted
                e.direction == LedgerEntryEntity.IN -> LedgerColors.Green
                else -> Molly.Text
            })
        }
    }
}

/** 支出｜行情: two side-by-side buttons, the selected one filled. */
@Composable
private fun ModeButtons(ant: Boolean, onMode: (Boolean) -> Unit) {
    Row(Modifier.height(26.dp).clip(RoundedCornerShape(13.dp)).background(Molly.Glass).padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        listOf(false to "支出", true to "行情").forEach { (v, n) ->
            val on = v == ant
            Box(Modifier.fillMaxHeight().clip(RoundedCornerShape(11.dp)).background(if (on) Molly.Pink else Color.Transparent)
                .clickable { onMode(v) }.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                Text(n, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (on) Molly.OnPink else Molly.OnPinkContainer)
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Banner(c: AppContainer, ant: Boolean, date: LocalDate, monthRows: List<LedgerEntryEntity>, cfg: LedgerConfig, onMode: (Boolean) -> Unit, onFull: () -> Unit) {
    val sym = cfg.tickers.firstOrNull() ?: "ANT"
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).height(if (ant) 142.dp else 118.dp).clip(RoundedCornerShape(20.dp))
        .background(Brush.linearGradient(listOf(Molly.BannerTop, Molly.BannerBottom), start = Offset(0f, 0f), end = Offset(700f, 900f)))
        .padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        var title by remember(ant, sym) { mutableStateOf(if (ant) sym else "本月支出分佈") }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ModeButtons(ant, onMode)
            Text(title, fontSize = 11.sp, color = Molly.TextDim, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.size(26.dp).clip(RoundedCornerShape(13.dp)).background(Molly.Glass).clickable(onClick = onFull), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.OpenInFull, "全屏", tint = Molly.OnPinkContainer, modifier = Modifier.size(14.dp))
            }
        }
        if (!ant) {
            val cats = monthRows.filter { !it.internal && it.direction == LedgerEntryEntity.OUT }
                .groupBy { it.category ?: "未分類" }.mapValues { (_, l) -> l.sumOf { it.hkdValue() ?: 0.0 } }
                .filterValues { it > 0 }.entries.sortedByDescending { it.value }
            val top = if (cats.size > 5) cats.take(4).map { it.key to it.value } + ("其他" to cats.drop(4).sumOf { it.value }) else cats.map { it.key to it.value }
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom)) {
                if (top.isEmpty()) Text("本月還沒有支出", fontSize = 11.sp, color = Molly.TextDim)
                else {
                    Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        top.forEach { (n, v) -> Box(Modifier.weight(v.toFloat()).fillMaxHeight().background(catColor(n))) }
                    }
                    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        top.forEach { (n, v) ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Box(Modifier.size(7.dp).clip(RoundedCornerShape(4.dp)).background(catColor(n)))
                                Text(n, fontSize = 11.sp, lineHeight = 14.sp, color = Molly.TextDim, maxLines = 1)
                                Text(kShort(v), fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                        }
                    }
                }
            }
        } else {
            val quotes by c.ticker.quotes.collectAsState()
            LaunchedEffect(sym) { c.ticker.refresh(listOf(sym)) }
            var tick by remember { mutableIntStateOf(0) }
            val data by produceState<Result<app.mollyhub.ledger.Intraday?>?>(null, sym, date, tick) {
                value = runCatching { c.ticker.intraday(sym, date) }
            }
            // A live session refreshes every two minutes while the banner is showing.
            LaunchedEffect(data) {
                val d = data?.getOrNull()
                if (d != null && !d.complete) { kotlinx.coroutines.delay(120_000); tick++ }
            }
            val d = data?.getOrNull()
            LaunchedEffect(d) {
                title = d?.let { x -> x.last?.let { last -> "$sym  %.2f".format(last) + (x.change?.let { (v, p) -> "  %+.2f · %+.2f%%".format(v, p * 100) } ?: "") } } ?: sym
            }
            when {
                data == null -> Box(Modifier.fillMaxWidth().height(88.dp))
                data!!.isFailure -> Box(Modifier.fillMaxWidth().height(88.dp), contentAlignment = Alignment.Center) {
                    Text("讀不到行情：${data!!.exceptionOrNull()?.message}", fontSize = 11.sp, color = Molly.TextDim)
                }
                d == null -> ClosedBox(date, quotes[sym]?.closes?.lastOrNull(), 88.dp)
                else -> SessionChart(d, 88.dp)
            }
        }
    }
}

/**
 * Bar segment / legend dot colour for a category. Light mode uses the middle tone between the chip's tint and its ink,
 * so the bar reads as the same family as the pale chip below it (one colour system: tint = fill, mid = marks, ink = text).
 */
internal fun catColor(name: String): androidx.compose.ui.graphics.Color =
    if (name == "其他" || name == "未分類") LedgerColors.Muted
    else LedgerColors.category(name).let { (bg, fg) -> if (app.mollyhub.ui.theme.Molly.light) app.mollyhub.ui.theme.TagColors.mid(bg, fg) else fg }

internal fun kShort(v: Double) = "HK$" + if (v >= 10_000) "%.1fk".format(v / 1000) else "%,.0f".format(v)
