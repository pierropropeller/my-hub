package app.mollyhub.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

val weekdays = listOf("一", "二", "三", "四", "五", "六", "日")

fun mondayOf(d: LocalDate): LocalDate = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

/** How far back the strip goes. */
private const val WEEKS_BACK = 520L

/**
 * Board 46: a continuous row of days, seven on screen. It scrolls freely (no snapping to weeks) and stops
 * where it is let go; dragging never changes the selected day, only a tap does. A faint line sits between
 * weeks, a pink line with 「12月」 before each 1st. It cannot scroll past this week's Sunday.
 * [onVisible] reports the first and last day on screen so the caller can load what goes under each date.
 */
@Composable
fun WeekStrip(
    selected: LocalDate,
    counts: Map<LocalDate, Int>,
    onPick: (LocalDate) -> Unit,
    onVisible: (from: LocalDate, to: LocalDate) -> Unit = { _, _ -> },
    /** A small mark in the cell's top-right corner (時間線: the 生理期 drop). */
    badge: (@Composable (day: LocalDate) -> Unit)? = null,
    /** What goes under each date instead of the activity dot (the 流水賬 puts the day's net there). */
    below: (@Composable (day: LocalDate, selected: Boolean) -> Unit)? = null,
) {
    val today = LocalDate.now()
    val end = mondayOf(today).plusDays(6)
    val start = remember(end) { mondayOf(today).minusWeeks(WEEKS_BACK) }
    val total = ChronoUnit.DAYS.between(start, end).toInt() + 1
    fun indexOf(d: LocalDate) = ChronoUnit.DAYS.between(start, d).toInt().coerceIn(0, total - 1)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = indexOf(mondayOf(selected)))
    val scope = rememberCoroutineScope()

    // The day in the middle of the screen decides the label; when the seven days span two months both show.
    val shownFrom by remember { derivedStateOf { start.plusDays(list.firstVisibleItemIndex.toLong() + if (list.firstVisibleItemScrollOffset > 0) 1 else 0) } }
    val shownTo = shownFrom.plusDays(6).let { if (it > end) end else it }
    val todayShown = today in shownFrom..shownTo

    val visible by rememberUpdatedState(onVisible)
    LaunchedEffect(list) {
        snapshotFlow { list.firstVisibleItemIndex }.distinctUntilChanged().collect { i ->
            val f = start.plusDays(i.toLong())
            visible(f, minOf(f.plusDays(7), end.plusDays(1)))
        }
    }
    // A pick from elsewhere (calendar, 回到今天) brings its week on screen if it is off-screen.
    LaunchedEffect(selected) {
        val i = indexOf(selected)
        val fv = list.firstVisibleItemIndex
        if (i < fv || i > fv + 6) list.animateScrollToItem(indexOf(mondayOf(selected)))
    }

    Column(Modifier.padding(horizontal = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { scope.launch { list.animateScrollToItem((list.firstVisibleItemIndex - 7).coerceAtLeast(0)) } }) {
                Icon(Icons.Outlined.ChevronLeft, "上一週")
            }
            val label = if (shownFrom.monthValue == shownTo.monthValue) "${shownFrom.year} 年 ${shownFrom.monthValue} 月"
                else if (shownFrom.year == shownTo.year) "${shownFrom.year} 年 ${shownFrom.monthValue} – ${shownTo.monthValue} 月"
                else "${shownFrom.year} 年 ${shownFrom.monthValue} 月 – ${shownTo.year} 年 ${shownTo.monthValue} 月"
            Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            if (!todayShown || selected != today) {
                Text("回到今天", color = Molly.Pink, fontWeight = FontWeight.Bold, modifier = Modifier.clickable {
                    onPick(today)
                    scope.launch { list.animateScrollToItem(indexOf(mondayOf(today))) }
                }.padding(8.dp))
            }
            IconButton(onClick = { scope.launch { list.animateScrollToItem((list.firstVisibleItemIndex + 7).coerceAtMost(total - 7)) } },
                enabled = list.canScrollForward) { Icon(Icons.Outlined.ChevronRight, "下一週") }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val w = maxWidth / 7
            LazyRow(state = list, modifier = Modifier.fillMaxWidth()) {
                items(total, key = { it }) { i ->
                    val d = start.plusDays(i.toLong())
                    val isSel = d == selected
                    val future = d > today
                    Box(Modifier.width(w)) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 1.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (isSel) Molly.PinkContainer else Molly.Bg)
                                .clickable(enabled = !future) { onPick(d) }
                                .padding(vertical = 8.dp),
                        ) {
                            Text(weekdays[d.dayOfWeek.value - 1], style = MaterialTheme.typography.labelSmall,
                                color = if (isSel) Molly.OnPinkContainer else Molly.TextDim)
                            Text(
                                "${d.dayOfMonth}",
                                style = MaterialTheme.typography.titleMedium,
                                color = when { isSel -> Molly.OnPinkContainer; future -> Molly.Outline; d == today -> Molly.Pink; else -> Molly.Text },
                            )
                            if (below != null) below(d, isSel)
                            else Box(
                                Modifier.padding(top = 3.dp).size(5.dp).clip(CircleShape)
                                    .background(if ((counts[d] ?: 0) > 0) Molly.Pink else Molly.Bg)
                            )
                        }
                        if (badge != null) Box(Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 5.dp)) { badge(d) }
                        // Pink line + month name before each 1st; a faint line between weeks.
                        if (d.dayOfMonth == 1) {
                            Box(Modifier.align(Alignment.CenterStart).width(1.5.dp).height(42.dp).background(Molly.Pink))
                            Text("${d.monthValue}月", fontSize = 9.sp, lineHeight = 10.sp, fontWeight = FontWeight.ExtraBold, color = Molly.Pink,
                                modifier = Modifier.align(Alignment.TopStart).offset(x = 3.dp, y = (-1).dp))
                        } else if (d.dayOfWeek == DayOfWeek.MONDAY) {
                            Box(Modifier.align(Alignment.CenterStart).width(1.dp).height(42.dp).background(Molly.Line))
                        }
                    }
                }
            }
        }
    }
}

/** Days a strip has data loaded for: whole weeks around what is on screen, so a short scroll needs no reload. */
data class StripSpan(val from: LocalDate, val to: LocalDate) {
    val days: List<LocalDate> get() = generateSequence(from) { it.plusDays(1) }.takeWhile { it < to }.toList()
    operator fun contains(d: LocalDate) = d >= from && d < to

    companion object {
        fun around(d: LocalDate) = StripSpan(mondayOf(d).minusWeeks(2), mondayOf(d).plusWeeks(3))
        /** The span to load for a visible range, or [current] when it already covers it. */
        fun next(current: StripSpan, from: LocalDate, to: LocalDate) =
            if (from in current && to.minusDays(1) in current) current
            else StripSpan(mondayOf(from).minusWeeks(2), mondayOf(to).plusWeeks(3))
    }
}

/** Highlight colours for a week's highest value (board 51g): 通知 red, 步數／對話 green like 流水賬. */
object StripColors {
    @Composable fun red() = if (Molly.light) androidx.compose.ui.graphics.Color(0xFFC62828) else androidx.compose.ui.graphics.Color(0xFFFF8A80)
    @Composable fun green() = if (Molly.light) androidx.compose.ui.graphics.Color(0xFF1E7B4A) else androidx.compose.ui.graphics.Color(0xFF9BE3B4)
}

/** True when [d] holds the highest value of its Monday–Sunday week (ties all count; zero never does). */
fun <T : Comparable<T>> isWeekMax(values: Map<LocalDate, T>, d: LocalDate): Boolean {
    val v = values[d] ?: return false
    val mon = mondayOf(d)
    val week = (0L..6L).mapNotNull { values[mon.plusDays(it)] }
    val max = week.maxOrNull() ?: return false
    return v == max && (v as? Number)?.toDouble() != 0.0
}

/** The small value under a date in the week strip. */
@Composable
fun StripValue(text: String, isMax: Boolean, selected: Boolean, maxColor: androidx.compose.ui.graphics.Color) {
    Text(text.ifEmpty { " " }, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1, softWrap = false,
        fontWeight = if (isMax) FontWeight.Bold else FontWeight.Normal,
        color = when { isMax -> maxColor; selected -> Molly.PinkText; else -> Molly.Muted })
}
