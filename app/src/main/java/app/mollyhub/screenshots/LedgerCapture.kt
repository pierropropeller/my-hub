package app.mollyhub.screenshots

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

/**
 * 輔助截圖 for the 流水賬 inbox: a small bar over the payment app.
 * 長截圖 scrolls the page by itself and joins the frames; 連續截圖 keeps a frame each time the
 * screen settles on something new while you scroll by hand. The bar is hidden while grabbing.
 */
class LedgerCapture(
    private val svc: ScreenshotService,
    private val scope: CoroutineScope,
    private val pkg: String,
    private val label: String,
    private val grab: suspend () -> Pair<Bitmap, Long>?,
) {
    private val wm = svc.getSystemService(WindowManager::class.java)
    private val d = svc.resources.displayMetrics.density
    private var bar: LinearLayout? = null
    private lateinit var status: TextView
    private lateinit var modeBtn: TextView
    private lateinit var goBtn: TextView
    private var long = true
    private var job: Job? = null
    private val folder: File by lazy { svc.container.ledger.captureFolder() }
    private val files = mutableListOf<File>()
    private val sigs = mutableListOf<IntArray>()
    private var height = 0
    private var width = 0
    private var lastThumb: IntArray? = null
    /** The app refused screenshots (不准截圖): read the screen's text instead of taking pictures. */
    private var textMode = false
    private val screens = ArrayList<List<String>>()
    private var textStatus = ""

    fun show() {
        val v = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(12), px(8), px(8), px(8))
            background = GradientDrawable().apply { cornerRadius = px(24).toFloat(); setColor(0xCC221D26.toInt()) }
            alpha = 0.9f
        }
        val prefs = svc.getSharedPreferences("capture_bar", android.content.Context.MODE_PRIVATE)
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.BOTTOM; y = prefs.getInt("y", px(96)); horizontalMargin = 0.03f }
        // Drag handle: move the bar up or down so it never sits on the target app's own navbar. Position is remembered.
        val handle = text("⋮⋮", 0xFFB9AEB6.toInt(), true).apply {
            textSize = 18f
            setPadding(px(4), px(4), px(10), px(4))
            var startRaw = 0f
            var startY = 0
            setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> { startRaw = e.rawY; startY = lp.y; v.alpha = 1f }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val max = svc.resources.displayMetrics.heightPixels - v.height - px(24)
                        lp.y = (startY - (e.rawY - startRaw).toInt()).coerceIn(px(8), max.coerceAtLeast(px(8)))
                        runCatching { wm.updateViewLayout(v, lp) }
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        v.alpha = 0.9f
                        prefs.edit().putInt("y", lp.y).apply()
                    }
                }
                true
            }
        }
        v.addView(handle)
        status = text("", 0xFFE6E0E9.toInt(), false).also { v.addView(it, LinearLayout.LayoutParams(0, -2, 1f)) }
        modeBtn = button("") { if (job == null) { long = !long; refresh() } }.also { v.addView(it) }
        goBtn = button("開始") { if (job == null) start() else finish() }.also { v.addView(it) }
        v.addView(button("取消") { cancel() })
        runCatching { wm.addView(v, lp); bar = v }.onFailure { Log.w("MollyHub", "capture bar failed", it) }
        refresh()
    }

    private fun refresh() {
        modeBtn.text = if (long) "長截圖 ⇄" else "連續 ⇄"
        status.text = when {
            textMode -> (if (long) "長截圖 · 改抓文字\n" else "連續 · 改抓文字\n") + "$label 不准截圖 · $textStatus"
            job == null -> if (long) "$label：捲到要截的開頭，按開始" else "$label：按開始後慢慢捲，停下就截"
            long -> "截圖中… ${files.size} 張"
            else -> "已截 ${files.size} 張 · 捲完按完成"
        }
        goBtn.text = if (job == null) "開始" else "完成"
    }

    private fun start() {
        job = scope.launch {
            try { if (long) runLong() else runContinuous() } finally { withContext(Dispatchers.Main) { if (job != null) finish() } }
        }
        refresh()
    }

    private suspend fun runLong() {
        while (scope.isActive && files.size < MAX_FRAMES) {
            val shot = shoot() ?: run {
                if (files.isEmpty() && svc.lastGrabSecure) { textMode = true; runLongText() }
                null
            } ?: break
            val thumb = FrameCompare.signature(shot)
            if (lastThumb != null && FrameCompare.sameAs(thumb, lastThumb!!)) { shot.recycle(); break } // reached the end
            keep(shot, thumb)
            withContext(Dispatchers.Main) { refresh() }
            swipe()
            delay(900)
        }
    }

    private suspend fun runContinuous() {
        var prev: IntArray? = null
        while (scope.isActive && files.size < MAX_FRAMES) {
            delay(1000)
            val shot = shoot() ?: run {
                if (files.isEmpty() && svc.lastGrabSecure) { textMode = true; runContinuousText() }
                null
            } ?: continue
            val thumb = FrameCompare.signature(shot)
            val settled = prev != null && FrameCompare.sameAs(thumb, prev)
            prev = thumb
            if (settled && (lastThumb == null || !FrameCompare.sameAs(thumb, lastThumb!!)) && !FrameCompare.isFlat(thumb)) {
                keep(shot, thumb); withContext(Dispatchers.Main) { refresh() }
            } else shot.recycle()
        }
    }

    // ---- text mode: the app is 不准截圖, so read the screen's text after each scroll ----

    private fun readScreen(): List<String>? {
        val root = svc.rootInActiveWindow ?: return null
        if (root.packageName?.toString() != pkg) return null
        return ScreenTextReader.read(root)
    }

    private suspend fun textProgress() {
        val joined = TextLines.join(screens)
        val p = TextParse.parse(joined, java.time.LocalDate.now())
        val oldest = p.txns.minOfOrNull { it.date }
        textStatus = "已捲 ${screens.size} 屏 · 讀到 ${p.txns.size} 筆" + (oldest?.let { " · 到 ${it.monthValue} 月 ${it.dayOfMonth} 日" } ?: "")
        withContext(Dispatchers.Main) { refresh() }
    }

    /** Scrolls like 長截圖 does, reading the text each time; stops when a scroll changes nothing. */
    private suspend fun runLongText() {
        while (scope.isActive && screens.size < MAX_TEXT_SCREENS) {
            val lines = readScreen() ?: break
            if (screens.lastOrNull() == lines) break // reached the end
            screens += lines
            textProgress()
            swipe()
            delay(900)
        }
        // Done: wait for 完成 (the bar stays so the user can check where it stopped).
        while (scope.isActive) delay(1000)
    }

    /** You scroll; each time the screen settles on something new, its text is kept. */
    private suspend fun runContinuousText() {
        var prev: List<String>? = null
        while (scope.isActive && screens.size < MAX_TEXT_SCREENS) {
            val lines = readScreen()
            if (lines != null && lines == prev && lines != screens.lastOrNull() && lines.isNotEmpty()) { screens += lines; textProgress() }
            prev = lines
            delay(1000)
        }
    }

    private suspend fun shoot(): Bitmap? {
        withContext(Dispatchers.Main) { bar?.visibility = View.INVISIBLE }
        delay(90)
        val shot = runCatching { grab() }.getOrNull()
        withContext(Dispatchers.Main) { bar?.visibility = View.VISIBLE }
        return shot?.first
    }

    private suspend fun keep(b: Bitmap, thumb: IntArray) = withContext(Dispatchers.Default) {
        lastThumb = thumb
        width = b.width; height = b.height
        if (long) {
            val px = IntArray(b.width * b.height)
            b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
            sigs += Stitch.rowSigs(px, b.width, b.height)
        }
        val f = File(folder, "f%02d.jpg".format(files.size + 1))
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        b.recycle()
        files += f
    }

    private suspend fun swipe() = swipeUp(svc)

    companion object {
        const val MAX_FRAMES = 25
        const val MAX_TEXT_SCREENS = 60

        /** Drags the page up by about a third of the screen. Needs canPerformGestures. */
        suspend fun swipeUp(svc: AccessibilityService) {
        val dm = svc.resources.displayMetrics
        val x = dm.widthPixels * 0.5f
        val path = Path().apply { moveTo(x, dm.heightPixels * 0.68f); lineTo(x, dm.heightPixels * 0.32f) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 650)).build()
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { c ->
                val ok = svc.dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) { if (c.isActive) c.resume(Unit) }
                    override fun onCancelled(gestureDescription: GestureDescription?) { if (c.isActive) c.resume(Unit) }
                }, null)
                if (!ok && c.isActive) c.resume(Unit)
            }
        }
        }
    }

    private fun finish() {
        val j = job; job = null
        j?.cancel()
        removeBar()
        if (textMode) { finishText(); return }
        val frames = files.toList()
        if (frames.isEmpty()) { folder.deleteRecursively(); svc.ledgerCaptureEnded(this); return }
        scope.launch {
            runCatching {
                val title = "$label · " + if (long) "長截圖" else "連續截圖 ${frames.size} 張"
                val stitched = if (long && frames.size > 1 && sigs.size == frames.size) stitch(frames) else null
                if (stitched != null) {
                    svc.container.ledger.addInboxFiles(title, pkg, "long", stitched)
                    frames.forEach { it.delete() }
                } else svc.container.ledger.addInboxFiles(title, pkg, "frames", frames)
                withContext(Dispatchers.Main) { toast("已加入流水賬收件匣") }
            }.onFailure { Log.w("MollyHub", "saving capture failed", it) }
            svc.ledgerCaptureEnded(this@LedgerCapture)
        }
    }

    /** Saves the joined text and opens 解析結果, where nothing is booked until you confirm. */
    private fun finishText() {
        folder.deleteRecursively()
        val shots = screens.toList()
        scope.launch {
            runCatching {
                val st = svc.container.screenTexts.save(pkg, if (long) "long" else "frames", TextLines.join(shots), screens = shots.size)
                withContext(Dispatchers.Main) {
                    if (st == null) toast("讀不到字")
                    else {
                        app.mollyhub.ui.nav.PendingRoute.go("shots/text-review/${st.id}")
                        svc.startActivity(android.content.Intent(svc, app.mollyhub.MainActivity::class.java)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
                    }
                }
            }.onFailure { Log.w("MollyHub", "saving text capture failed", it) }
            svc.ledgerCaptureEnded(this@LedgerCapture)
        }
    }

    /** Joined pieces written next to the frames, or null when nothing lines up (then the frames are kept). */
    private fun stitch(frames: List<File>): List<File>? {
        val matches = (0 until sigs.size - 1).map { Stitch.match(sigs[it], sigs[it + 1], height) }
        if (matches.all { it == null }) return null
        val out = mutableListOf<File>()
        val cache = HashMap<Int, Bitmap>()
        fun frame(i: Int): Bitmap = cache.getOrPut(i) {
            cache.keys.filter { it < i - 1 }.forEach { k -> cache.remove(k)?.recycle() }
            BitmapFactory.decodeFile(frames[i].absolutePath)
        }
        for (group in Stitch.plan(height, matches)) for (piece in Stitch.pieces(group)) {
            val h = piece.sumOf { it.height }
            val bmp = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
            val cv = Canvas(bmp)
            var y = 0
            for (s in piece) {
                cv.drawBitmap(frame(s.frame), Rect(0, s.from, width, s.to), Rect(0, y, width, y + s.height), null)
                y += s.height
            }
            val f = File(folder, "%02d.jpg".format(out.size + 1))
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            bmp.recycle()
            out += f
        }
        cache.values.forEach { it.recycle() }
        return out
    }

    fun cancel() {
        job?.cancel(); job = null
        removeBar()
        folder.deleteRecursively()
        svc.ledgerCaptureEnded(this)
    }

    private fun removeBar() { bar?.let { runCatching { wm.removeView(it) } }; bar = null }

    private fun toast(s: String) = android.widget.Toast.makeText(svc, s, android.widget.Toast.LENGTH_SHORT).show()
    private fun px(v: Int) = (v * d).toInt()
    private fun text(s: String, color: Int, bold: Boolean) = TextView(svc).apply {
        text = s; setTextColor(color); textSize = 13f; if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        maxLines = 2
    }
    private fun button(s: String, onClick: () -> Unit) = text(s, 0xFF3B0A24.toInt(), true).apply {
        setPadding(px(12), px(7), px(12), px(7))
        background = GradientDrawable().apply { cornerRadius = px(16).toFloat(); setColor(0xFFF27BB0.toInt()) }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(6) }
        setOnClickListener { onClick() }
    }

}
