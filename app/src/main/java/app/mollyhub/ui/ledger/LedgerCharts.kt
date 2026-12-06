package app.mollyhub.ui.ledger

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.ledger.Intraday
import app.mollyhub.ledger.Market
import app.mollyhub.ui.theme.Molly
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * IBKR-style line chart (board 44b-1): dashed-free light grid, price axis on the right, x labels below.
 * [pts] are (x in 0..1, price). A [live] chart ends in a pink dot.
 */
@Composable
internal fun PriceChart(
    pts: List<Pair<Float, Double>>,
    xLabels: List<Pair<Float, String>>,
    height: Dp,
    live: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val lo0 = pts.minOfOrNull { it.second } ?: 0.0
    val hi0 = pts.maxOfOrNull { it.second } ?: 1.0
    val pad = ((hi0 - lo0) * 0.08).coerceAtLeast(0.05)
    val lo = lo0 - pad
    val hi = hi0 + pad
    val grid = Molly.ChartGrid
    val line = Molly.ChartLine
    val dot = Molly.Pink
    val axisW = 40.dp
    val labelH = 14.dp
    Row(modifier.fillMaxWidth().height(height)) {
        Column(Modifier.weight(1f)) {
            Canvas(Modifier.fillMaxWidth().weight(1f)) {
                val w = size.width
                val h = size.height
                for (k in 0..4) { val y = 2f + (h - 4f) * k / 4f; drawLine(grid, Offset(0f, y), Offset(w, y), 1f) }
                xLabels.forEach { (x, _) -> drawLine(grid, Offset(x * w, 0f), Offset(x * w, h), 1f) }
                if (pts.size < 2) return@Canvas
                fun X(f: Float) = f * w
                fun Y(p: Double) = (2f + (h - 4f) * (1 - (p - lo) / (hi - lo))).toFloat()
                val path = Path().apply { pts.forEachIndexed { i, (x, p) -> if (i == 0) moveTo(X(x), Y(p)) else lineTo(X(x), Y(p)) } }
                val area = Path().apply { addPath(path); lineTo(X(pts.last().first), h); lineTo(X(pts.first().first), h); close() }
                drawPath(area, line.copy(alpha = 0.14f))
                drawPath(path, line, style = Stroke(width = 1.4.dp.toPx()))
                if (live) drawCircle(dot, 2.6.dp.toPx(), Offset(X(pts.last().first), Y(pts.last().second)))
            }
            BoxWithConstraints(Modifier.fillMaxWidth().height(labelH)) {
                val w = maxWidth
                xLabels.forEachIndexed { i, (x, s) ->
                    val lw = 36.dp
                    val off = (w * x - lw / 2).coerceIn(0.dp, w - lw)
                    Text(s, fontSize = 9.sp, lineHeight = 12.sp, color = Molly.Muted, maxLines = 1, softWrap = false,
                        textAlign = when (i) { 0 -> TextAlign.Start; xLabels.lastIndex -> TextAlign.End; else -> TextAlign.Center },
                        modifier = Modifier.width(lw).offset(x = off).padding(top = 2.dp))
                }
            }
        }
        Column(Modifier.width(axisW).padding(start = 4.dp, bottom = labelH), verticalArrangement = Arrangement.SpaceBetween) {
            for (k in 0..4) {
                val v = hi - (hi - lo) * k / 4
                Text(if (pts.isEmpty()) "" else "%.2f".format(v), fontSize = 9.sp, lineHeight = 10.sp, color = Molly.Muted, fontFamily = FontFamily.Monospace, maxLines = 1)
            }
        }
    }
}

private val SESSION_TICKS = listOf(0f to "09:30", 90f / 390 to "11:00", 180f / 390 to "12:30", 270f / 390 to "14:00", 1f to "16:00")

/** Intraday chart on the fixed 09:30–16:00 axis: a live session draws only the part so far. */
@Composable
internal fun SessionChart(d: Intraday, height: Dp, modifier: Modifier = Modifier) {
    val (open, close) = Market.session(d.day)
    val pts = d.points.map { ((it.first - open).toFloat() / (close - open)).coerceIn(0f, 1f) to it.second }
    PriceChart(pts, SESSION_TICKS, height, live = !d.complete, modifier = modifier)
}

/** Daily closes, oldest first, with three date labels. */
@Composable
internal fun DailyChart(days: List<Pair<LocalDate, Double>>, height: Dp, modifier: Modifier = Modifier) {
    val n = days.size
    val pts = days.mapIndexed { i, (_, p) -> (if (n <= 1) 0f else i.toFloat() / (n - 1)) to p }
    val f = DateTimeFormatter.ofPattern(if (n > 120) "yy/M" else "M/d")
    val labels = if (n == 0) emptyList() else listOf(0f to days.first().first.format(f), 0.5f to days[n / 2].first.format(f), 1f to days.last().first.format(f))
    PriceChart(pts, labels, height, modifier = modifier)
}

/** 「未開市」 box with the next open in local time and the last close. */
@Composable
internal fun ClosedBox(day: LocalDate, lastClose: Double?, height: Dp, modifier: Modifier = Modifier) {
    val now = System.currentTimeMillis()
    val zone = ZoneId.systemDefault()
    val next = Market.nextOpen(day, now)
    val at = java.time.Instant.ofEpochMilli(next).atZone(zone)
    val wd = "一二三四五六日"[at.dayOfWeek.value - 1]
    val where = if (zone.id == "Asia/Hong_Kong") "香港時間" else "本地時間"
    val why = when {
        Market.weekend(day) -> "週末休市"
        Market.session(day).first > now -> "還沒開市"
        else -> "休市"
    }
    Column(modifier.fillMaxWidth().height(height).border(1.dp, Molly.Muted, RoundedCornerShape(10.dp)),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
        Text("未開市", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
        Text("$why · 下次開市 ${at.monthValue}/${at.dayOfMonth}（$wd）${at.format(DateTimeFormatter.ofPattern("HH:mm"))} $where",
            fontSize = 11.sp, color = Molly.TextDim, textAlign = TextAlign.Center)
        lastClose?.let { Text("上次收市 %.2f".format(it), fontSize = 11.sp, color = Molly.Muted) }
    }
}

/** 當日 / 52 週 high-low box (full screen). */
@Composable
internal fun RangeBox(name: String, hi: Double?, lo: Double?, modifier: Modifier = Modifier) {
    Column(modifier.border(1.dp, Molly.Line, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 6.dp)) {
        Text(name, fontSize = 11.sp, color = Molly.TextDim, fontWeight = FontWeight.Bold)
        Row { Text("高 ", fontSize = 12.sp, color = Molly.Muted); Text(hi?.let { "%.2f".format(it) } ?: "—", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        Row { Text("低 ", fontSize = 12.sp, color = Molly.Muted); Text(lo?.let { "%.2f".format(it) } ?: "—", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
    }
}
