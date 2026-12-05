package app.mollyhub.ui.timeline

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import app.mollyhub.data.TrackStyle
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** A point of the track on screen, with [t] = how far through the day (0 = first fix, 1 = last). */
data class TrackPt(val x: Float, val y: Float, val t: Float)

/**
 * Draws a day's track in the user's 軌跡樣式: a line or stamps (footprints, dots, hearts, their own picture),
 * optionally smoothed (display only) and fading towards the start of the day.
 */
object TrackPainter {
    private val SMOOTH_PASSES = intArrayOf(0, 2, 4)
    private val GAP_DP = floatArrayOf(28f, 18f, 11f)
    const val MAX_STAMPS = 300

    fun alpha(style: TrackStyle, t: Float): Int = if (style.fade) ((0.15f + 0.85f * t.coerceIn(0f, 1f)) * 255).toInt() else 255

    /** Drops points closer than [minPx] to the previous one, so long days stay cheap to draw. */
    fun decimate(pts: List<TrackPt>, minPx: Float = 2f): List<TrackPt> {
        if (pts.size < 3) return pts
        val out = ArrayList<TrackPt>(pts.size)
        out += pts.first()
        for (i in 1 until pts.size - 1) {
            val l = out.last()
            if (hypot(pts[i].x - l.x, pts[i].y - l.y) >= minPx) out += pts[i]
        }
        out += pts.last()
        return out
    }

    /** Chaikin corner cutting: each pass replaces every corner with two points a quarter of the way along. */
    fun chaikin(pts: List<TrackPt>, passes: Int): List<TrackPt> {
        var p = pts
        repeat(passes) {
            if (p.size < 3) return p
            val out = ArrayList<TrackPt>(p.size * 2)
            out += p.first()
            for (i in 0 until p.size - 1) {
                val a = p[i]; val b = p[i + 1]
                out += TrackPt(a.x * .75f + b.x * .25f, a.y * .75f + b.y * .25f, a.t * .75f + b.t * .25f)
                out += TrackPt(a.x * .25f + b.x * .75f, a.y * .25f + b.y * .75f, a.t * .25f + b.t * .75f)
            }
            out += p.last()
            p = out
        }
        return p
    }

    private fun shape(kind: String, s: Float): Path = Path().apply {
        when (kind) {
            "feet" -> {
                addOval(RectF(-2.4f * s, -2.1f * s, 2.4f * s, 5.1f * s), Path.Direction.CW)
                addCircle(-1.1f * s, -4.6f * s, 1.1f * s, Path.Direction.CW)
                addCircle(1.6f * s, -5.2f * s, 1.0f * s, Path.Direction.CW)
            }
            "heart" -> {
                moveTo(0f, 4f * s)
                cubicTo(-7f * s, -1f * s, -3.5f * s, -7f * s, 0f, -2.8f * s)
                cubicTo(3.5f * s, -7f * s, 7f * s, -1f * s, 0f, 4f * s)
                close()
            }
            else -> addCircle(0f, 0f, 3f * s, Path.Direction.CW)
        }
    }

    private val stampCache = HashMap<String, Bitmap?>()

    /** The uploaded picture as a circle, cached per path. */
    fun stampBitmap(path: String?): Bitmap? {
        path ?: return null
        return stampCache.getOrPut(path) { BitmapFactory.decodeFile(path) }
    }

    /** Cuts a picture to a [size] px circle (the 上載圖片 stamp). */
    fun circleCrop(src: Bitmap, size: Int = 48): Bitmap {
        val side = minOf(src.width, src.height)
        val sq = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val scaled = Bitmap.createScaledBitmap(sq, size, size, true)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        Canvas(out).drawCircle(size / 2f, size / 2f, size / 2f, p)
        return out
    }

    /**
     * [lines]: each polyline with whether it's dashed (a vehicle leg or a gap without fixes). Dashed legs are
     * always drawn as a thin dashed line, so footprints only appear where the user walked.
     */
    fun draw(c: Canvas, lines: List<Pair<List<TrackPt>, Boolean>>, style: TrackStyle, dp: Float) {
        val color = style.color.toInt()
        val smoothed = lines.map { (pts, dashed) -> chaikin(decimate(pts), SMOOTH_PASSES[style.smooth.coerceIn(0, 2)]) to dashed }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color; this.style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        smoothed.forEach { (pts, dashed) ->
            if (pts.size < 2) return@forEach
            if (dashed) {
                line.strokeWidth = 3f * dp
                line.pathEffect = DashPathEffect(floatArrayOf(2f * dp, 7f * dp), 0f)
                line.alpha = (alpha(style, pts[pts.size / 2].t) * 0.63f).toInt()
                c.drawPath(pathOf(pts), line)
                line.pathEffect = null
            } else if (style.kind == "line") {
                line.strokeWidth = 4f * dp
                if (!style.fade) { line.alpha = 255; c.drawPath(pathOf(pts), line) }
                else fadeRuns(pts, style).forEach { (a, run) ->
                    // One path per alpha step: drawing each tiny segment on its own stacks the round caps
                    // where they overlap, so a smoothed line came out almost opaque.
                    line.alpha = a
                    c.drawPath(pathOf(run), line)
                }
            }
        }
        if (style.kind != "line") drawStamps(c, smoothed.filter { !it.second }.map { it.first }, style, dp)
    }

    /** Consecutive points grouped by fade step (16 steps); runs share their end point so the line stays joined. */
    fun fadeRuns(pts: List<TrackPt>, style: TrackStyle): List<Pair<Int, List<TrackPt>>> {
        val out = mutableListOf<Pair<Int, List<TrackPt>>>()
        var start = 0
        fun step(i: Int) = alpha(style, pts[i].t) / 16
        for (i in 1 until pts.size) {
            if (i == pts.size - 1 || step(i) != step(start)) {
                out += alpha(style, pts[(start + i) / 2].t) to pts.subList(start, i + 1)
                start = i
            }
        }
        return out
    }

    private fun pathOf(pts: List<TrackPt>) = Path().apply { moveTo(pts[0].x, pts[0].y); for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y) }

    private fun drawStamps(c: Canvas, lines: List<List<TrackPt>>, style: TrackStyle, dp: Float) {
        val total = lines.sumOf { l -> (0 until l.size - 1).sumOf { i -> hypot(l[i + 1].x - l[i].x, l[i + 1].y - l[i].y).toDouble() } }.toFloat()
        if (total <= 0f) return
        var gap = GAP_DP[style.density.coerceIn(0, 2)] * dp
        if (total / gap > MAX_STAMPS) gap = total / MAX_STAMPS
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = style.color.toInt(); this.style = Paint.Style.FILL }
        val bmp = if (style.kind == "img") stampBitmap(style.imagePath) else null
        val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = style.color.toInt(); this.style = Paint.Style.STROKE; strokeWidth = 1.5f * dp }
        val path = shape(if (style.kind == "img") "dot" else style.kind, 1.15f * dp)
        val imgR = 11f * dp
        var side = 1
        lines.forEach { l ->
            var d = gap / 2
            var acc = 0f
            for (i in 0 until l.size - 1) {
                val a = l[i]; val b = l[i + 1]
                val len = hypot(b.x - a.x, b.y - a.y)
                while (d <= acc + len) {
                    val f = if (len == 0f) 0f else (d - acc) / len
                    val ang = atan2(b.y - a.y, b.x - a.x)
                    var x = a.x + (b.x - a.x) * f
                    var y = a.y + (b.y - a.y) * f
                    val t = a.t + (b.t - a.t) * f
                    val al = alpha(style, t)
                    if (style.kind == "feet") {
                        x += -sin(ang) * 3.5f * dp * side; y += cos(ang) * 3.5f * dp * side; side = -side
                    }
                    when {
                        style.kind == "img" && bmp != null -> {
                            bmpPaint.alpha = al
                            c.drawBitmap(bmp, null, RectF(x - imgR, y - imgR, x + imgR, y + imgR), bmpPaint)
                            ring.alpha = al
                            c.drawCircle(x, y, imgR, ring)
                        }
                        else -> {
                            fill.alpha = al
                            c.save(); c.translate(x, y)
                            if (style.kind == "feet") c.rotate(Math.toDegrees(ang.toDouble()).toFloat() + 90f)
                            c.drawPath(path, fill)
                            c.restore()
                        }
                    }
                    d += gap
                }
                acc += len
            }
        }
    }
}
