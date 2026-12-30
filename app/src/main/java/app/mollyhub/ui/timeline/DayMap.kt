package app.mollyhub.ui.timeline

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Point
import android.graphics.RectF
import android.view.MotionEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import app.mollyhub.location.DayAnalysis
import app.mollyhub.location.DayLocation
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polyline
import java.io.File

private const val PINK = 0xFFF27BB0.toInt()
private const val PINK_DARK = 0xFF5E1F3F.toInt()
private const val PINK_LIGHT = 0xFFC93D78.toInt()
private const val GREY = 0xFF938F99.toInt()

/**
 * OpenStreetMap's standard tiles (no API key), darkened with [darkTiles] to match the app's black.
 * CARTO's dark basemap started asking for an API key in late 2026, so it isn't used any more.
 */
private val osmTiles = TileSourceFactory.MAPNIK

/** Greyscale, inverted and dimmed: land near-black, labels light grey, a faint purple cast. */
private fun channel(k: Float, offset: Float) = floatArrayOf(-0.3f * k, -0.59f * k, -0.11f * k, 0f, 255f * k + offset)
private val darkTiles = ColorMatrixColorFilter(ColorMatrix(
    channel(0.55f, 12f) + channel(0.52f, 11f) + channel(0.58f, 14f) + floatArrayOf(0f, 0f, 0f, 1f, 0f)
))

/** Light theme: grey, washed-out tiles (Positron-like) so the pink track stands out. */
private fun lightChannel(k: Float, offset: Float) = floatArrayOf(0.3f * k, 0.59f * k, 0.11f * k, 0f, offset)
private val lightTiles = ColorMatrixColorFilter(ColorMatrix(
    lightChannel(0.34f, 168f) + lightChannel(0.34f, 166f) + lightChannel(0.34f, 168f) + floatArrayOf(0f, 0f, 0f, 1f, 0f)
))

private var configured = false
private fun configure(context: Context) {
    if (configured) return
    Configuration.getInstance().apply {
        // OSM's tile policy asks for a user agent that names the app.
        userAgentValue = "MollyHub/" + context.packageName
        // Kept in files/ (not cache/, which Android may empty) and treated as fresh for 90 days: streets
        // don't change daily, so an area seen once (say on a Hong Kong network) still shows where OSM is blocked.
        osmdroidBasePath = File(context.filesDir, "osmdroid")
        osmdroidTileCache = File(context.filesDir, "osmdroid/tiles")
        tileFileSystemCacheMaxBytes = 500L * 1024 * 1024
        tileFileSystemCacheTrimBytes = 400L * 1024 * 1024
        expirationOverrideDuration = 90L * 24 * 3_600_000L
    }
    // The old cache/ copy can't be moved cheaply; drop it once.
    runCatching { File(context.cacheDir, "osmdroid").takeIf { it.exists() }?.deleteRecursively() }
    configured = true
}

private fun dp(context: Context, v: Float) = v * context.resources.displayMetrics.density

/** Places as filled circles (with names when [labels]), plus an optional highlighted point for scrubbing. */
private class DotsOverlay(
    private val context: Context,
    private val stays: List<Pair<DayAnalysis.Stay, String>>,
    private val labels: Boolean,
    private val highlight: DayAnalysis.P?,
    /** Light map (light theme + 地圖跟主題): white dots with a deep-pink ring, white chips with dark text. */
    light: Boolean,
) : Overlay() {
    private val pink = if (light) PINK_LIGHT else PINK
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (light) 0xFFFFFFFF.toInt() else PINK_DARK; style = Paint.Style.FILL }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pink; style = Paint.Style.STROKE; strokeWidth = dp(context, if (light) 3f else 2.5f) }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pink; style = Paint.Style.FILL }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pink; alpha = 60; style = Paint.Style.FILL }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (light) 0xFF1F1A1D.toInt() else 0xFFFFD9E8.toInt(); textSize = dp(context, 12f); isFakeBoldText = true }
    private val chip = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (light) 0xE6FFFFFF.toInt() else 0xD90D0B0E.toInt()
        if (light) setShadowLayer(dp(context, 2f), 0f, dp(context, 0.5f), 0x33000000)
    }

    override fun draw(c: Canvas, mv: MapView, shadow: Boolean) {
        if (shadow) return
        val pt = Point()
        val r = dp(context, 8f)
        // Several visits to the same place (家 in the morning and again at night) get one label.
        val labelled = mutableListOf<Pair<DayAnalysis.Stay, String>>()
        stays.forEach { (s, name) ->
            mv.projection.toPixels(GeoPoint(s.lat, s.lng), pt)
            c.drawCircle(pt.x.toFloat(), pt.y.toFloat(), r, fill)
            c.drawCircle(pt.x.toFloat(), pt.y.toFloat(), r, ring)
            val dup = labelled.any { (o, n) -> n == name && DayAnalysis.distance(o.lat, o.lng, s.lat, s.lng) < 250 }
            if (labels && !dup) {
                labelled += s to name
                val w = text.measureText(name)
                val pad = dp(context, 6f)
                val top = pt.y - r - dp(context, 24f)
                c.drawRoundRect(RectF(pt.x - w / 2 - pad, top, pt.x + w / 2 + pad, top + dp(context, 20f)), pad, pad, chip)
                c.drawText(name, pt.x - w / 2, top + dp(context, 14.5f), text)
            }
        }
        highlight?.let {
            mv.projection.toPixels(GeoPoint(it.lat, it.lng), pt)
            c.drawCircle(pt.x.toFloat(), pt.y.toFloat(), dp(context, 16f), halo)
            c.drawCircle(pt.x.toFloat(), pt.y.toFloat(), dp(context, 7f), dot)
        }
    }
}

/** The real track in the user's 軌跡樣式, projected each frame so stamps keep their spacing at any zoom. */
private class TrackOverlay(private val context: Context, private val segs: List<DayAnalysis.Segment>, private val style: app.mollyhub.data.TrackStyle) : Overlay() {
    private val t0 = segs.flatMap { it.points }.minOfOrNull { it.at } ?: 0L
    private val t1 = segs.flatMap { it.points }.maxOfOrNull { it.at } ?: 1L
    override fun draw(c: Canvas, mv: MapView, shadow: Boolean) {
        if (shadow) return
        val pt = Point()
        val span = (t1 - t0).coerceAtLeast(1L).toFloat()
        val lines = segs.map { seg ->
            seg.points.map { p ->
                mv.projection.toPixels(GeoPoint(p.lat, p.lng), pt)
                TrackPt(pt.x.toFloat(), pt.y.toFloat(), (p.at - t0) / span)
            } to seg.dashed
        }
        TrackPainter.draw(c, lines, style, context.resources.displayMetrics.density)
    }
}


/** A 打卡點 on the map: square photo pin, pink border when nearby, green ✓ once checked in. */
data class MapPin(val id: Long, val lat: Double, val lng: Double, val done: Boolean, val near: Boolean, val photo: File?)

/** Square photo pins; pins that would overlap stack into one with a "+N" count (tap zooms in). */
private class PinsOverlay(private val context: Context, private val pins: List<MapPin>, private val sizeDp: Int, private val onPin: ((Long) -> Unit)?) : Overlay() {
    private val d = context.resources.displayMetrics.density
    private val size = sizeDp * d
    private val border = (if (sizeDp <= 28) 2f else 2.5f) * d
    private val radius = maxOf(5f, sizeDp * 0.2f) * d
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); setShadowLayer(3 * d, 0f, d, 0x55000000) }
    private val pinkP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PINK_LIGHT; setShadowLayer(3 * d, 0f, d, 0x55000000) }
    private val placeholder = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFD9E8.toInt() }
    private val green = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1E7B4A.toInt() }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 1.8f * d; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PINK_LIGHT; alpha = 40 }
    private val haloRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PINK_LIGHT; alpha = 110; style = Paint.Style.STROKE; strokeWidth = 1.5f * d }
    private val countBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4A0F2C.toInt() }
    private val countText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = 11 * d; isFakeBoldText = true; textAlign = Paint.Align.CENTER }
    private val bitmaps = HashMap<String, android.graphics.Bitmap?>()
    private class Drawn(val pin: MapPin, val x: Float, val y: Float, val members: List<MapPin>)
    private var drawn: List<Drawn> = emptyList()

    private fun bitmap(f: File): android.graphics.Bitmap? = bitmaps.getOrPut(f.path) {
        runCatching {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(f.path, o)
            var sample = 1
            while (minOf(o.outWidth, o.outHeight) / (sample * 2) >= 168) sample *= 2
            android.graphics.BitmapFactory.decodeFile(f.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()
    }

    override fun draw(c: Canvas, mv: MapView, shadow: Boolean) {
        if (shadow) return
        val pt = Point()
        // Nearby first, then not-done, so they win the top of a stack.
        val placed = mutableListOf<Drawn>()
        pins.sortedWith(compareBy({ !it.near }, { it.done })).forEach { p ->
            mv.projection.toPixels(GeoPoint(p.lat, p.lng), pt)
            val hit = placed.indexOfFirst { kotlin.math.abs(it.x - pt.x) < size * 0.8f && kotlin.math.abs(it.y - pt.y) < size * 0.8f }
            if (hit >= 0) placed[hit] = Drawn(placed[hit].pin, placed[hit].x, placed[hit].y, placed[hit].members + p)
            else placed += Drawn(p, pt.x.toFloat(), pt.y.toFloat(), listOf(p))
        }
        drawn = placed
        placed.asReversed().forEach { dr -> drawPin(c, dr) }
    }

    private fun drawPin(c: Canvas, dr: Drawn) {
        val p = dr.pin; val x = dr.x; val y = dr.y
        if (p.near) { c.drawCircle(x, y, 22 * d, halo); c.drawCircle(x, y, 22 * d, haloRing) }
        c.drawCircle(x, y, 3 * d, if (p.done) green else pinkP)
        val frame = if (p.near) pinkP else white
        val bw = if (p.near) border + 0.5f * d else border
        val bottom = y - 9 * d
        val box = RectF(x - size / 2 - bw, bottom - size - 2 * bw, x + size / 2 + bw, bottom)
        // pointer
        val tri = android.graphics.Path().apply { moveTo(x - 6 * d, bottom - 1); lineTo(x + 6 * d, bottom - 1); lineTo(x, bottom + 7 * d); close() }
        c.drawPath(tri, frame)
        c.drawRoundRect(box, radius + bw, radius + bw, frame)
        val inner = RectF(box.left + bw, box.top + bw, box.right - bw, box.bottom - bw)
        val bm = p.photo?.let(::bitmap)
        c.save()
        c.clipPath(android.graphics.Path().apply { addRoundRect(inner, radius, radius, android.graphics.Path.Direction.CW) })
        if (bm != null) {
            // centre-crop
            val s = maxOf(inner.width() / bm.width, inner.height() / bm.height)
            val w = bm.width * s; val h = bm.height * s
            c.drawBitmap(bm, null, RectF(inner.centerX() - w / 2, inner.centerY() - h / 2, inner.centerX() + w / 2, inner.centerY() + h / 2), null)
            if (p.done) c.drawColor(0x22FFFFFF)
        } else c.drawRect(inner, placeholder)
        c.restore()
        if (p.done) {
            val r = 8 * d; val cx = box.right - 1 * d; val cy = box.top + 1 * d
            c.drawCircle(cx, cy, r + 1.5f * d, white); c.drawCircle(cx, cy, r, green)
            c.drawPath(android.graphics.Path().apply { moveTo(cx - 3.5f * d, cy); lineTo(cx - 1 * d, cy + 2.6f * d); lineTo(cx + 3.8f * d, cy - 2.6f * d) }, tick)
        }
        if (dr.members.size > 1) {
            val label = "+${dr.members.size - 1}"
            val w = maxOf(20 * d, countText.measureText(label) + 10 * d)
            val r = RectF(box.left - 6 * d, box.top - 6 * d, box.left - 6 * d + w, box.top + 12 * d)
            c.drawRoundRect(r, 9 * d, 9 * d, countBg)
            c.drawText(label, r.centerX(), r.centerY() + 4 * d, countText)
        }
    }

    override fun onSingleTapConfirmed(e: MotionEvent, mv: MapView): Boolean {
        val tap = onPin ?: return false
        val hit = drawn.firstOrNull { dr ->
            e.x in (dr.x - size / 2 - 8 * d)..(dr.x + size / 2 + 8 * d) && e.y in (dr.y - size - 20 * d)..(dr.y + 6 * d)
        } ?: return false
        if (dr_isStack(hit)) {
            mv.controller.animateTo(GeoPoint(hit.pin.lat, hit.pin.lng), (mv.zoomLevelDouble + 2).coerceAtMost(19.0), 350L)
        } else tap(hit.pin.id)
        return true
    }
    private fun dr_isStack(dr: Drawn) = dr.members.size > 1
}

private class MapState {
    var style: app.mollyhub.data.TrackStyle? = null
    var light: Boolean? = null
    var loc: DayLocation? = null
    var highlight: DayAnalysis.P? = null
    var framed: Any? = null
    var pins: List<MapPin>? = null
    var pinDp: Int = 0
}

/**
 * The day's track on a dark map. Solid pink = walking fixes; dashed = a vehicle leg or a no-signal gap
 * where the line between fixes is a guess; grey dashed = fake GPS (only when the setting is on).
 */
@Composable
fun DayMap(
    loc: DayLocation,
    interactive: Boolean,
    modifier: Modifier = Modifier,
    labels: Boolean = false,
    highlight: DayAnalysis.P? = null,
    paddingDp: Float = 28f,
    pins: List<MapPin> = emptyList(),
    pinDp: Int = 40,
    onPin: ((Long) -> Unit)? = null,
) {
    val context = LocalContext.current
    val map = remember {
        configure(context)
        MapView(context).apply {
            setTileSource(osmTiles)
            isTilesScaledToDpi = true
            setMultiTouchControls(interactive)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            minZoomLevel = 3.0
            maxZoomLevel = 19.0
            if (!interactive) setOnTouchListener { _, _: MotionEvent -> true }
        }
    }
    DisposableEffect(Unit) { onDispose { map.onDetach() } }
    val lightMap = app.mollyhub.ui.theme.Molly.light && app.mollyhub.ui.theme.Molly.mapFollowsTheme
    androidx.compose.runtime.LaunchedEffect(lightMap) {
        val bg = if (lightMap) 0xFFF2EEF0.toInt() else 0xFF17141A.toInt()
        map.overlayManager.tilesOverlay.setColorFilter(if (lightMap) lightTiles else darkTiles)
        map.overlayManager.tilesOverlay.loadingBackgroundColor = bg
        map.overlayManager.tilesOverlay.loadingLineColor = bg
        map.setBackgroundColor(bg)
        map.invalidate()
    }
    val state = remember { MapState() }
    val features = (context.applicationContext as app.mollyhub.MollyHubApp).container.features
    val style by features.trackStyle.collectAsState(initial = app.mollyhub.data.TrackStyle())
    Box(modifier) {
        AndroidView({ map }, Modifier.fillMaxSize(), update = { mv ->
            if (state.loc === loc && state.highlight == highlight && state.style == style && state.light == lightMap && state.pins == pins && state.pinDp == pinDp) return@AndroidView
            // Only the 打卡點 changed (a new fix, a check-in): redraw without moving the map.
            val onlyPins = state.loc === loc && state.highlight == highlight && state.style == style && state.light == lightMap && state.framed != null
            state.style = style; state.light = lightMap; state.pins = pins; state.pinDp = pinDp
            // The banner re-frames as new fixes come in; the full map only when the day changes, so panning sticks.
            val dayKey: Any? = if (interactive) loc.day.realPoints.firstOrNull()?.at else loc.day.realPoints.firstOrNull()?.at to loc.day.realPoints.size
            val sameDay = state.framed == dayKey
            state.loc = loc; state.highlight = highlight
            mv.overlays.clear()
            val ctx = mv.context
            mv.overlays += TrackOverlay(ctx, loc.day.segments, style)
            if (loc.settings.showMock) loc.day.mockSegments.forEach { seg ->
                mv.overlays += Polyline(mv).apply {
                    setPoints(seg.map { GeoPoint(it.lat, it.lng) })
                    outlinePaint.color = GREY
                    outlinePaint.strokeWidth = dp(ctx, 3f)
                    outlinePaint.pathEffect = DashPathEffect(floatArrayOf(dp(ctx, 5f), dp(ctx, 5f)), 0f)
                    setOnClickListener { _, _, _ -> true }
                }
            }
            mv.overlays += DotsOverlay(ctx, loc.stays.map { it.stay to it.name }, labels, highlight, lightMap)
            if (pins.isNotEmpty()) mv.overlays += PinsOverlay(ctx, pins, pinDp, onPin)

            // Frame the day once per day; while scrubbing keep the user's zoom.
            if (!onlyPins && (!sameDay || highlight == null)) {
                state.framed = dayKey
                // Every place dot counts too, so a day across the border (Shenzhen + HK) shows all of it.
                val track = loc.day.realPoints.map { GeoPoint(it.lat, it.lng) } + loc.stays.map { GeoPoint(it.stay.lat, it.stay.lng) } +
                    (if (loc.settings.showMock) loc.day.mockSegments.flatten().map { GeoPoint(it.lat, it.lng) } else emptyList())
                // A day with no track (only 打卡點 to show) frames the pins instead.
                val pts = track.ifEmpty { if (interactive) pins.map { GeoPoint(it.lat, it.lng) } else emptyList() }
                val frame = {
                    when {
                        pts.isEmpty() -> Unit
                        pts.size == 1 || BoundingBox.fromGeoPointsSafe(pts).let { it.latitudeSpan < 0.002 && it.longitudeSpanWithDateLine < 0.002 } -> {
                            mv.controller.setZoom(16.0); mv.controller.setCenter(pts.last())
                        }
                        else -> {
                            val bb = BoundingBox.fromGeoPointsSafe(pts)
                            // Work the zoom out ourselves (zoomToBoundingBox could land too close on the short banner),
                            // leaving the padding on every side plus a little room for the chips over the map.
                            val pad = dp(ctx, paddingDp).toInt()
                            val z = MapView.getTileSystem().getBoundingBoxZoom(bb, (mv.width - 2 * pad).coerceAtLeast(1), (mv.height - 2 * pad).coerceAtLeast(1))
                            mv.controller.setZoom((if (z.isFinite()) z - 0.25 else 12.0).coerceIn(3.0, 17.0))
                            mv.controller.setCenter(bb.centerWithDateLine)
                        }
                    }
                }
                if (mv.width > 0 && mv.height > 0) frame() else mv.addOnFirstLayoutListener { _, _, _, _, _ -> frame() }
            }
            mv.invalidate()
        })
    }
}
