package app.mollyhub.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.mollyhub.ui.theme.Molly
import java.time.LocalDate

val weekdays = listOf("一", "二", "三", "四", "五", "六", "日")

/** Monday-first week of day buttons with a dot on days that have records. */
@Composable
fun WeekStrip(
    selected: LocalDate,
    week: List<LocalDate>,
    counts: Map<LocalDate, Int>,
    onPick: (LocalDate) -> Unit,
    onShift: (Long) -> Unit,
    /** What goes under each date instead of the activity dot (the 流水賬 puts the day's net there). */
    below: (@Composable (day: LocalDate, selected: Boolean) -> Unit)? = null,
) {
    val today = LocalDate.now()
    Column(Modifier.padding(horizontal = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onShift(-1) }) { Icon(Icons.Outlined.ChevronLeft, "上一週") }
            Text(
                "${selected.year} 年 ${selected.monthValue} 月",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            if (selected != today) {
                Text("回到今天", color = Molly.Pink, modifier = Modifier.clickable { onPick(today) }.padding(8.dp))
            }
            IconButton(onClick = { onShift(1) }, enabled = week.last() < today) { Icon(Icons.Outlined.ChevronRight, "下一週") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            week.forEachIndexed { i, d ->
                val isSel = d == selected
                val future = d > today
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isSel) Molly.PinkContainer else Molly.Bg)
                        .clickable(enabled = !future) { onPick(d) }
                        .padding(vertical = 8.dp),
                ) {
                    Text(weekdays[i], style = MaterialTheme.typography.labelSmall, color = Molly.TextDim)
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
            }
        }
    }
}

