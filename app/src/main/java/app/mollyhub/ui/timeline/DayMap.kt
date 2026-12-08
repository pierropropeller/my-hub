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

private class MapState {
    var style: app.mollyhub.data.TrackStyle? = null
    var light: Boolean? = null
    var loc: DayLocation? = null
    var highlight: DayAnalysis.P? = null
    var framed: Any? = null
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
            if (state.loc === loc && state.highlight == highlight && state.style == style && state.light == lightMap) return@AndroidView
            state.style = style; state.light = lightMap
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

            // Frame the day once per day; while scrubbing keep the user's zoom.
            if (!sameDay || highlight == null) {
                state.framed = dayKey
                // Every place dot counts too, so a day across the border (Shenzhen + HK) shows all of it.
                val pts = loc.day.realPoints.map { GeoPoint(it.lat, it.lng) } + loc.stays.map { GeoPoint(it.stay.lat, it.stay.lng) } +
                    (if (loc.settings.showMock) loc.day.mockSegments.flatten().map { GeoPoint(it.lat, it.lng) } else emptyList())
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
