package app.mollyhub.ui.timeline

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.mollyhub.period.DayMark
import app.mollyhub.ui.theme.dl

/** 生理期 colours: red drop for real days, grey dashed drop for predicted ones, lavender for the mid-cycle window. */
object PeriodColors {
    val drop @Composable get() = dl(0xFFFF6B7A, 0xFFE53950)
    val predicted @Composable get() = dl(0xFF8C8C96, 0xFFA9A9B3)
    val ovulation @Composable get() = dl(0xFFC9A4FF, 0xFF9C6ADE)
    /** 生理期 tab backgrounds. */
    val periodTint @Composable get() = dl(0xFF6B2635, 0xFFFFD3DA)
    val windowTint @Composable get() = dl(0xFF2E2440, 0xFFF1E8FF)
}

/** A water drop: point at the top, round at the bottom. */
@Composable
fun Drop(color: Color, dashed: Boolean = false, size: Float = 9f) {
    Canvas(Modifier.size(size.dp, (size * 1.3f).dp)) {
        val w = this.size.width; val h = this.size.height
        val r = w / 2
        val p = Path().apply {
            moveTo(w / 2, 0f)
            cubicTo(w / 2, h * 0.25f, w, h * 0.45f, w, h - r)
            cubicTo(w, h - r * 0.45f, w / 2 + r * 0.55f, h, w / 2, h)
            cubicTo(w / 2 - r * 0.55f, h, 0f, h - r * 0.45f, 0f, h - r)
            cubicTo(0f, h * 0.45f, w / 2, h * 0.25f, w / 2, 0f)
            close()
        }
        if (dashed) drawPath(p, color, style = Stroke(1.2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 1.5.dp.toPx()))))
        else drawPath(p, color)
    }
}

/** The corner mark for one day, or nothing. The ovulation day gets a ringed dot, the rest of the window a small dot. */
@Composable
fun PeriodBadge(mark: DayMark?) {
    when (mark) {
        DayMark.PERIOD -> Drop(PeriodColors.drop)
        DayMark.PREDICTED -> Drop(PeriodColors.predicted, dashed = true)
        DayMark.OVULATION -> {
            val c = PeriodColors.ovulation
            Canvas(Modifier.size(9.dp)) {
                drawCircle(c, size.width / 2, style = Stroke(1.2.dp.toPx()))
                drawCircle(c, size.width / 4, Offset(size.width / 2, size.height / 2))
            }
        }
        DayMark.WINDOW -> {
            val c = PeriodColors.ovulation
            Canvas(Modifier.size(6.dp)) { drawCircle(c) }
        }
        null -> {}
    }
}

