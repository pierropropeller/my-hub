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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.ui.theme.Molly
import java.time.LocalDate
import java.time.YearMonth

/** What one day cell shows: text under the date, a background tint, a small dot in the corner. */
data class CalCell(val sub: String = "", val tint: Color? = null, val dot: Color? = null)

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
) {
    val today = LocalDate.now()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Molly.Surface) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onMonth(month.minusMonths(1)) }) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "上個月") }
                Text("${month.year} 年 ${month.monthValue} 月", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                IconButton(onClick = { onMonth(month.plusMonths(1)) }, enabled = month.plusMonths(1).atDay(1) <= today) {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "下個月")
                }
            }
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
            Row(Modifier.fillMaxWidth()) { weekdays.forEach { Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = 12.sp, color = Molly.TextDim) } }
            val first = month.atDay(1)
            val cells = List(first.dayOfWeek.value - 1) { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                cells.chunked(7).forEach { wk ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        (0 until 7).forEach { i ->
                            val d = wk.getOrNull(i)
                            Box(Modifier.weight(1f).height(48.dp)) {
                                if (d != null) {
                                    val future = d > today
                                    val sel = d == selected
                                    val c = if (future) CalCell() else cell(d)
                                    // Selected = pink ring, no fill; today = thin light-pink ring (board 45f).
                                    Column(Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp))
                                        .background(c.tint ?: Color.Transparent)
                                        .then(when {
                                            sel -> Modifier.border(2.dp, Molly.Pink, RoundedCornerShape(12.dp))
                                            d == today -> Modifier.border(1.dp, app.mollyhub.ui.theme.dl(0xFF8A4A68, 0xFFE8A6C3), RoundedCornerShape(12.dp))
                                            else -> Modifier
                                        })
                                        .clickable(enabled = !future) { onPick(d) },
                                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                        Text("${d.dayOfMonth}", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (future) Molly.Faint else Molly.Text)
                                        if (c.sub.isNotEmpty() || c.dot == null)
                                            Text(c.sub, fontSize = 9.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, color = Molly.PinkText)
                                        c.dot?.let { Box(Modifier.padding(top = 2.dp).size(5.dp).clip(CircleShape).background(it)) }
                                    }
                                }
                            }
                        }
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
