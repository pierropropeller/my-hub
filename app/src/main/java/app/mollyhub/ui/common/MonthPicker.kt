package app.mollyhub.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.mollyhub.ui.theme.Molly
import java.time.LocalDate
import java.time.YearMonth

/** Month grid like 時間線's: tint by [amount] (relative to the month's max), tap a day to pick it. */
@Composable
fun MonthPicker(month: YearMonth, selected: LocalDate, amount: Map<LocalDate, Float>, onShift: (Long) -> Unit, onPick: (LocalDate) -> Unit) {
    val today = LocalDate.now()
    val max = (amount.values.maxOrNull() ?: 0f).coerceAtLeast(1f)
    Column(Modifier.padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onShift(-1) }) { Icon(Icons.Outlined.ChevronLeft, "上個月") }
            Text("${month.year} 年 ${month.monthValue} 月", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            IconButton(onClick = { onShift(1) }, enabled = month.atEndOfMonth() < today) { Icon(Icons.Outlined.ChevronRight, "下個月") }
        }
        Row(Modifier.fillMaxWidth()) {
            weekdays.forEach { Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall, color = Molly.TextDim) }
        }
        val lead = month.atDay(1).dayOfWeek.value - 1
        val cells = (0 until lead).map { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                (0 until 7).forEach { i ->
                    val d = week.getOrNull(i)
                    Box(Modifier.weight(1f).aspectRatio(1f).padding(3.dp)) {
                        if (d != null) {
                            val v = amount[d] ?: 0f
                            val alpha = if (v <= 0f) 0f else 0.25f + 0.75f * (v / max)
                            Box(
                                Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp))
                                    .background(Molly.Pink.copy(alpha = alpha * 0.85f))
                                    .then(if (d == selected) Modifier.border(2.dp, Molly.Pink, RoundedCornerShape(10.dp)) else Modifier)
                                    .clickable(enabled = d <= today) { onPick(d) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("${d.dayOfMonth}", color = if (d > today) Molly.Outline else Molly.Text, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}
