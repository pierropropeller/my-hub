package app.mollyhub.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.ui.theme.Molly
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.launch

/** What one day cell shows: text under the date, a background tint, a small dot in the corner. */
data class CalCell(
    val sub: String = "", val tint: Color? = null, val dot: Color? = null,
    /** A small mark in the top-right corner (the 生理期 drop). */
    val badge: (@Composable () -> Unit)? = null,
    /** Show this cell on a future day too (predictions); otherwise future days stay blank. */
    val future: Boolean = false,
    /** A dashed outline instead of a fill (predicted days). */
    val dashed: Color? = null,
)

/** A 最多／最少 row at the bottom. */
data class CalExtreme(val label: String, val day: LocalDate, val value: String, val color: Color? = null)

fun calWeekday(d: LocalDate) = "一二三四五六日"[d.dayOfWeek.value - 1]

/** Board 45f: only three background steps (none / light pink / pink). */
fun tier(level: Int): Color? = when (level) {
    1 -> app.mollyhub.ui.theme.dl(0xFF2A1621, 0xFFFFEAF2)
    2 -> app.mollyhub.ui.theme.dl(0xFF5E1F3F, 0xFFFFD9E8)
    else -> null
}

/** Steps: 7k+ light pink, 10k+ pink. */
fun stepTier(steps: Long): Color? = tier(if (steps >= 10_000) 2 else if (steps >= 7_000) 1 else 0)

/** Anything else: top third of the month pink, middle third light pink. */
fun pinkTint(v: Float, max: Float): Color? = if (v <= 0f || max <= 0f) null else tier(if (v >= max * 2 / 3) 2 else if (v >= max / 3) 1 else 0)

/** Two extremes of a value per day; today is unfinished so it never counts. */
fun <T : Comparable<T>> extremes(values: Map<LocalDate, T>, maxLabel: String, minLabel: String, fmt: (T) -> String): List<CalExtreme> {
    val past = values.filterKeys { it < LocalDate.now() }
    return listOfNotNull(
        past.maxByOrNull { it.value }?.let { CalExtreme(maxLabel, it.key, fmt(it.value)) },
        past.minByOrNull { it.value }?.let { CalExtreme(minLabel, it.key, fmt(it.value)) },
    )
}

/**
 * The shared 月曆 bottom sheet (boards 45d–45f): month row, optional tabs, day grid, 最多／最少 rows, 回到今日.
 * Tapping a day picks it straight away.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarSheet(
    month: YearMonth,
    selected: LocalDate,
    onMonth: (YearMonth) -> Unit,
    cell: (LocalDate) -> CalCell,
    extremes: List<CalExtreme>,
    note: String,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
    tabs: List<Pair<String, String>> = emptyList(),
    tab: String = "",
    onTab: (String) -> Unit = {},
    /** How many months past this one can be paged to (for predictions). */
    aheadMonths: Int = 0,
) {
    val today = LocalDate.now()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Molly.Surface) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MonthSwipe(month, onMonth, aheadMonths = aheadMonths, between = {
                if (tabs.isNotEmpty()) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Row(Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(Molly.SurfaceHigh).padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        tabs.forEach { (id, n) ->
                            val on = id == tab
                            Box(Modifier.fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(if (on) Molly.Pink else Color.Transparent)
                                .clickable { onTab(id) }.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                                Text(n, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (on) Molly.OnPink else Molly.OnPinkContainer)
                            }
                        }
                    }
                }
            }) { m ->
                MonthGrid(m) { d ->
                    val future = d > today
                    val sel = d == selected
                    val c = cell(d).let { if (future && !it.future) CalCell() else it }
                    // Selected = pink ring, no fill; today = thin light-pink ring (board 45f).
                    Box(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp))
                        .background(c.tint ?: Color.Transparent)
                        .then(c.dashed?.let { dashedBox(it) } ?: Modifier)
                        .then(dayRing(d, selected))
                        .clickable(enabled = !future) { onPick(d) },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Text("${d.dayOfMonth}", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (future) Molly.Faint else Molly.Text)
                        if (c.sub.isNotEmpty() || c.dot == null)
                            Text(c.sub, fontSize = 9.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, color = Molly.PinkText)
                        c.dot?.let { Box(Modifier.padding(top = 2.dp).size(5.dp).clip(CircleShape).background(it)) }
                    }
                    c.badge?.let { b -> Box(Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 5.dp)) { b() } }
                    }
                }
            }
            Column {
                HorizontalDivider(color = Molly.Line)
                if (extremes.isEmpty()) Text("這個月還沒有記錄", fontSize = 13.sp, color = Molly.Faint, modifier = Modifier.padding(vertical = 10.dp))
                extremes.forEachIndexed { i, x ->
                    if (i > 0) HorizontalDivider(color = Molly.Line)
                    Row(Modifier.fillMaxWidth().clickable { onPick(x.day) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(x.label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Molly.TextDim, modifier = Modifier.width(56.dp))
                        Text("${x.day.monthValue}/${x.day.dayOfMonth}（${calWeekday(x.day)}）", fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text(x.value, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = x.color ?: Molly.Text)
                    }
                }
                Text(note, fontSize = 11.sp, color = Molly.Muted, modifier = Modifier.padding(top = 2.dp))
            }
            OutlinedButton(onClick = { onPick(today) }, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("回到今日", color = Molly.Pink) }
        }
    }
}

/** A dashed rounded outline (predicted 生理期 days). */
fun dashedBox(color: Color): Modifier = Modifier.drawBehind {
    val r = 12.dp.toPx()
    drawRoundRect(color, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r), style = androidx.compose.ui.graphics.drawscope.Stroke(
        width = 1.5.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx()))))
}

private val FIRST_MONTH: YearMonth = YearMonth.of(2016, 1)

/** Selected = 2dp pink ring; today = thin light-pink ring (board 45f). */
fun dayRing(d: LocalDate, selected: LocalDate): Modifier = when {
    d == selected -> Modifier.border(2.dp, Molly.Pink, RoundedCornerShape(12.dp))
    d == LocalDate.now() -> Modifier.border(1.dp, app.mollyhub.ui.theme.dl(0xFF8A4A68, 0xFFE8A6C3), RoundedCornerShape(12.dp))
    else -> Modifier
}

/** Weekday header plus a Monday-first grid of [m]; always six rows tall so paging never changes the sheet height. */
@Composable
fun MonthGrid(m: YearMonth, day: @Composable (LocalDate) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp)) { weekdays.forEach { Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = 12.sp, color = Molly.TextDim) } }
        val cells = List(m.atDay(1).dayOfWeek.value - 1) { null } + (1..m.lengthOfMonth()).map { m.atDay(it) }
        (0 until 6).forEach { r ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                (0 until 7).forEach { i ->
                    val d = cells.getOrNull(r * 7 + i)
                    Box(Modifier.weight(1f).height(48.dp)) { if (d != null) day(d) }
                }
            }
        }
    }
}

/**
 * Board 46b: the month row with ‹ › that stay put, a title that slides and fades, and a grid that pages
 * by month when swiped left/right. [between] sits between the title and the grid (the tabs).
 */
@Composable
fun MonthSwipe(month: YearMonth, onMonth: (YearMonth) -> Unit, between: @Composable () -> Unit = {}, aheadMonths: Int = 0, grid: @Composable (YearMonth) -> Unit) {
    val count = ChronoUnit.MONTHS.between(FIRST_MONTH, YearMonth.now()).toInt() + 1 + aheadMonths
    fun pageOf(m: YearMonth) = ChronoUnit.MONTHS.between(FIRST_MONTH, m).toInt().coerceIn(0, count - 1)
    val pager = rememberPagerState(initialPage = pageOf(month)) { count }
    val scope = rememberCoroutineScope()
    val report by rememberUpdatedState(onMonth)
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { report(FIRST_MONTH.plusMonths(it.toLong())) } }
    LaunchedEffect(month) { if (pageOf(month) != pager.currentPage && !pager.isScrollInProgress) pager.animateScrollToPage(pageOf(month)) }
    val shown = FIRST_MONTH.plusMonths(pager.currentPage.toLong())
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }, enabled = pager.currentPage > 0) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "上個月")
            }
            AnimatedContent(shown, modifier = Modifier.weight(1f), label = "month", transitionSpec = {
                val dir = if (targetState > initialState) 1 else -1
                (slideInHorizontally { it / 3 * dir } + fadeIn()) togetherWith (slideOutHorizontally { -it / 3 * dir } + fadeOut())
            }) { m ->
                Text("${m.year} 年 ${m.monthValue} 月", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            }
            IconButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }, enabled = pager.currentPage < count - 1) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "下個月")
            }
        }
        between()
        HorizontalPager(pager, Modifier.fillMaxWidth(), pageSpacing = 16.dp, beyondViewportPageCount = 0) { p ->
            grid(FIRST_MONTH.plusMonths(p.toLong()))
        }
    }
}
