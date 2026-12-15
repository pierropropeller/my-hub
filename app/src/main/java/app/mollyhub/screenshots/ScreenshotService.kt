package app.mollyhub.screenshots

import android.accessibilityservice.AccessibilityService
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.PowerManager
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import app.mollyhub.MollyHubApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.coroutines.resume
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Takes screenshots through the accessibility API (no per-session consent, unlike screen capture).
 * Screens marked secure by their app (banking etc.) can't be captured; those are skipped.
 */
class ScreenshotService : AccessibilityService() {
    // A crash here makes Android switch the accessibility service off for good, so never let one escape.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default +
        kotlinx.coroutines.CoroutineExceptionHandler { _, e -> Log.w("MollyHub", "screenshot service error", e) })
    private var foreground: String? = null
    private var lastIntervalShot = 0L
    private var ticker: Job? = null
    internal val container get() = (application as MollyHubApp).container
    private var ledgerCapture: LedgerCapture? = null

    /** Shows the 輔助截圖 bar for the 流水賬 inbox; the caller then opens the app. */
    fun startLedgerCapture(pkg: String, label: String) {
        ledgerCapture?.cancel()
        ledgerCapture = LedgerCapture(this, scope, pkg, label) { grab() }.also { it.show() }
    }

    internal fun ledgerCaptureEnded(c: LedgerCapture) { if (ledgerCapture === c) ledgerCapture = null }

    override fun onServiceConnected() {
        instance = this
        ticker = scope.launch {
            while (isActive) {
                delay(30_000)
                runCatching { intervalTick() }
            }
        }
        scope.launch { scheduleDaily(this@ScreenshotService) }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED || event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            onContentChanged(event.packageName?.toString())
            return
        }
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg == "com.android.systemui" || "inputmethod" in pkg) return
        event.className?.toString()?.let { windowClass = it }
        if (pkg == foreground) return
        foreground = pkg
        val openedAt = System.currentTimeMillis()
        // The interval clock starts when the app comes to the front, so the first interval shot comes
        // N minutes in instead of right next to the on-open burst.
        lastIntervalShot = openedAt
        lastKept = null
        burst?.cancel()
        textJob?.cancel()
        currentOpenedAt = openedAt
        val texts = container.screenTexts.config.cfg.value
        burst = if (pkg in texts.apps) scope.launch { if (texts.onOpen) textOnOpen(pkg, openedAt) }
        else scope.launch { openBurst(pkg, openedAt) }
    }

    // ---- 抓文字: apps that refuse screenshots ----

    @Volatile private var currentOpenedAt: Long? = null
    private var textJob: Job? = null
    @Volatile private var lastTextAt = 0L

    /** Waits for the app's own screen to fill in (up to [READY_WAIT_MS]), lets it settle, then reads it. */
    private suspend fun textOnOpen(pkg: String, openedAt: Long) {
        while (System.currentTimeMillis() - openedAt < READY_WAIT_MS) {
            if (foreground != pkg) return
            val root = rootInActiveWindow
            if (root?.packageName?.toString() == pkg && ScreenTextReader.read(root).size >= 5) break
            delay(200)
        }
        delay(800)
        if (foreground == pkg) captureText(pkg, "open", openedAt)
    }

    /** Screen changed in a 抓文字 app: read it once things are quiet for 1.5 s, at most once every 2 s. */
    private fun onContentChanged(pkg: String?) {
        if (pkg == null || pkg != foreground) return
        val cfg = container.screenTexts.config.cfg.value
        if (!cfg.onChange || pkg !in cfg.apps) return
        textJob?.cancel()
        textJob = scope.launch {
            delay(1_500)
            val wait = lastTextAt + 2_000 - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            if (foreground == pkg) captureText(pkg, "change", currentOpenedAt)
        }
    }

    /** Reads the screen of [pkg] (the app in front) and saves it as a 抓文字 record. */
    suspend fun captureText(pkg: String?, trigger: String, openedAt: Long? = currentOpenedAt): ScreenTextEntity? {
        val p = pkg ?: foreground ?: return null
        if (getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) return null
        val root = rootInActiveWindow ?: return null
        if (root.packageName?.toString() != p) return null
        val lines = ScreenTextReader.read(root)
        lastTextAt = System.currentTimeMillis()
        val st = container.screenTexts.save(p, trigger, lines, openedAt = openedAt) ?: return null
        runCatching { container.screenTexts.autoProcess(st) }.onFailure { Log.w("MollyHub", "screen text booking failed", it) }
        return st
    }

    /** 快捷開關: one screen, or (long-press) the whole page scrolled to the end. Runs after the shade has closed. */
    fun captureTextFromTile(page: Boolean) {
        scope.launch {
            delay(700)
            val pkg = foreground ?: return@launch
            if (!page) {
                val st = captureText(pkg, "manual")
                toastMain(if (st == null) "這個畫面讀不到新的字" else "已抓文字 ${st.lineCount} 行")
                return@launch
            }
            toastMain("整頁抓文字中…")
            val screens = ArrayList<List<String>>()
            while (screens.size < LedgerCapture.MAX_FRAMES) {
                val root = rootInActiveWindow ?: break
                if (root.packageName?.toString() != pkg) break
                val lines = ScreenTextReader.read(root)
                if (screens.lastOrNull() == lines) break // reached the end
                screens += lines
                LedgerCapture.swipeUp(this@ScreenshotService)
                delay(900)
            }
            val st = container.screenTexts.save(pkg, "page", TextLines.join(screens), screens = screens.size, openedAt = currentOpenedAt)
            st?.let { runCatching { container.screenTexts.autoProcess(it) } }
            toastMain(if (st == null) "讀不到字" else "已抓整頁 ${st.lineCount} 行（${screens.size} 屏）")
        }
    }

    private suspend fun toastMain(s: String) = kotlinx.coroutines.withContext(Dispatchers.Main) {
        android.widget.Toast.makeText(this@ScreenshotService, s, android.widget.Toast.LENGTH_SHORT).show()
    }

    /** The last screenshot refusal was a secure (不准截圖) screen. */
    @Volatile var lastGrabSecure = false
        private set

    private var burst: Job? = null
    /** Signature of the last frame saved for the app in front; an interval shot of the same screen is skipped. */
    @Volatile private var lastKept: IntArray? = null
    @Volatile private var windowClass: String? = null

    /** A launch ad or splash screen is showing: splash-like activity name, or a 跳過/Skip button. */
    private fun splashShowing(words: List<String>): Boolean =
        FrameCompare.isSplashClass(windowClass) || runCatching { FrameCompare.hasSkipButton(rootInActiveWindow, words) }.getOrDefault(false)

    /**
     * Apps like 小紅書 and X refresh their feed a moment after opening, so a single late shot misses
     * what was showing. Wait until the feed is on screen (not the launcher, a logo or a launch ad; up
     * to [READY_WAIT_MS]), then shoot at once and again at +0.5 s and +1.5 s. Frames that look the
     * same as the last kept one (or are blank) are dropped.
     */
    private suspend fun openBurst(pkg: String, openedAt: Long) {
        val cfg = container.config.screenshotsNow()
        if (!cfg.enabled || pkg !in cfg.onOpenApps) return
        val words = cfg.splashWordsFor(pkg)
        // Wait for the feed itself: the app's own window with a scrollable list and some text, no ad.
        // Until then the screen is still the launcher animation, a logo or a launch ad.
        while (true) {
            if (foreground != pkg) return
            val splash = splashShowing(words)
            if (!splash && runCatching { FrameCompare.contentReady(rootInActiveWindow, pkg) }.getOrDefault(false)) break
            if (System.currentTimeMillis() - openedAt > READY_WAIT_MS) {
                if (splash) { Log.i("MollyHub", "$pkg launch ad outlasted wait"); return }
                break // no list showed up (some apps don't expose one); shoot what's there
            }
            delay(READY_POLL_MS)
        }
        val start = System.currentTimeMillis()
        var last: IntArray? = null
        var kept = 0
        for (at in OPEN_BURST_MS) {
            val wait = start + at - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            if (foreground != pkg) return
            if (splashShowing(words) || rootInActiveWindow?.packageName?.toString().let { it != null && it != pkg }) continue
            hideFlash() // never let the marker end up in a frame
            val shot = grab() ?: run {
                if (lastGrabSecure) { refusedSecure(pkg, openedAt); return }
                null
            } ?: continue
            if (splashShowing(words)) continue
            val sig = FrameCompare.signature(shot.first)
            if (FrameCompare.isFlat(sig) || (last != null && FrameCompare.sameAs(sig, last))) continue
            last = sig
            lastKept = sig
            kept++
            if (cfg.flashOnOpen) showFlash("已截 +" + "%.1f".format((shot.second - openedAt) / 1000.0).removeSuffix(".0") + "s")
            val text = runCatching { FrameCompare.screenText(rootInActiveWindow) }.getOrNull()
            scope.launch {
                runCatching { container.screenshots.save(shot.first, pkg, "open", shot.second, openedAt, text); container.notion.kickIfEnabled() }
                    .onFailure { Log.w("MollyHub", "saving screenshot failed", it) }
            }
        }
        if (kept == 0) Log.i("MollyHub", "open burst for $pkg kept nothing")
    }

    private var flashView: android.view.View? = null

    /** A small pill at the top of the screen for ~0.35 s (accessibility overlay: no extra permission). */
    private suspend fun showFlash(text: String) = kotlinx.coroutines.withContext(Dispatchers.Main) {
        runCatching {
            hideFlashNow()
            val d = resources.displayMetrics.density
            val v = android.widget.TextView(this@ScreenshotService).apply {
                this.text = text
                setTextColor(0xFF3B0A24.toInt())
                textSize = 13f
                setPadding((14 * d).toInt(), (6 * d).toInt(), (14 * d).toInt(), (6 * d).toInt())
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 20 * d; setColor(0xF2F27BB0.toInt()) }
            }
            val lp = android.view.WindowManager.LayoutParams(
                android.view.WindowManager.LayoutParams.WRAP_CONTENT, android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                android.graphics.PixelFormat.TRANSLUCENT,
            ).apply { gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL; y = (36 * d).toInt() }
            getSystemService(android.view.WindowManager::class.java).addView(v, lp)
            flashView = v
            v.postDelayed({ if (flashView === v) hideFlashNow() }, 350)
        }
    }

    private suspend fun hideFlash() {
        val had = kotlinx.coroutines.withContext(Dispatchers.Main) { val h = flashView != null; hideFlashNow(); h }
        if (had) delay(60) // let the frame without the marker reach the screen
    }

    private fun hideFlashNow() {
        flashView?.let { runCatching { getSystemService(android.view.WindowManager::class.java).removeView(it) } }
        flashView = null
    }

    /** One frame and the moment it was taken, or null if the system refused (secure screen, too soon…). */
    private suspend fun grab(): Pair<Bitmap, Long>? = kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        if (!getSystemService(PowerManager::class.java).isInteractive) { cont.resume(null); return@suspendCancellableCoroutine }
        val at = System.currentTimeMillis()
        lastGrabSecure = false
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                lastGrabSecure = false
                val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                var bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                result.hardwareBuffer.close()
                // Some secure apps (e.g. iFAST Chat) don't get refused; the shot just comes back black.
                if (bmp != null && runCatching { FrameCompare.blackedOut(bmp!!) }.getOrDefault(false)) {
                    Log.i("MollyHub", "screenshot came back black: treating as a secure window")
                    bmp!!.recycle(); bmp = null
                    lastGrabSecure = true
                }
                if (cont.isActive) cont.resume(bmp?.let { it to at })
            }
            override fun onFailure(errorCode: Int) {
                Log.i("MollyHub", "screenshot failed: $errorCode")
                lastGrabSecure = errorCode == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW
                if (cont.isActive) cont.resume(null)
            }
        })
    }

    private suspend fun intervalTick() {
        val cfg = container.config.screenshotsNow()
        if (!cfg.enabled || cfg.intervalMinutes <= 0) return
        val pkg = foreground ?: return
        if (pkg !in cfg.intervalApps) return
        if (!getSystemService(PowerManager::class.java).isInteractive) return
        // Locked, or the charging screensaver (a big clock) is up: the app is still "in front" as far as
        // window events go, but what's on screen isn't it.
        if (getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) return
        if (runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull() != pkg) return
        val now = System.currentTimeMillis()
        if (now - lastIntervalShot < cfg.intervalMinutes * 60_000L) return
        lastIntervalShot = now
        capture("interval")
    }

    fun capture(trigger: String) {
        val pkg = foreground
        scope.launch {
            if (trigger != "manual" && getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) return@launch
            val shot = grab() ?: run {
                if (lastGrabSecure && pkg != null) refusedSecure(pkg, if (trigger == "open") currentOpenedAt else null)
                return@launch
            }
            if (trigger == "interval") {
                val sig = FrameCompare.signature(shot.first)
                val prev = lastKept
                if (prev != null && FrameCompare.sameAs(sig, prev)) return@launch // nothing new on screen
                lastKept = sig
            }
            val text = runCatching { FrameCompare.screenText(rootInActiveWindow) }.getOrNull()
            runCatching { container.screenshots.save(shot.first, pkg, trigger, shot.second, null, text); container.notion.kickIfEnabled() }
                .onFailure { Log.w("MollyHub", "saving screenshot failed", it) }
        }
    }

    /**
     * The system refused a screenshot because the screen is secure. Note it (for 「建議加入」 in 抓文字) and keep
     * the screen's text instead, so the moment isn't lost.
     */
    private suspend fun refusedSecure(pkg: String, openedAt: Long?) {
        container.screenTexts.config.noteRefused(pkg)
        captureText(pkg, "secure", openedAt)
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        runCatching { ledgerCapture?.cancel() }
        ticker?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        @Volatile var instance: ScreenshotService? = null
        val OPEN_BURST_MS = listOf(0L, 500L, 1_500L)
        const val READY_WAIT_MS = 8_000L
        const val READY_POLL_MS = 100L

        /** Sets one alarm for the next of the user's daily times. */
        suspend fun scheduleDaily(context: Context) {
            val app = context.applicationContext as MollyHubApp
            val cfg = app.container.config.screenshotsNow()
            val am = context.getSystemService(AlarmManager::class.java)
            val pi = PendingIntent.getBroadcast(context, 7, Intent(context, DailyShotReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            am.cancel(pi)
            if (!cfg.enabled || cfg.dailyTimes.isEmpty()) return
            val zone = ZoneId.systemDefault()
            val now = System.currentTimeMillis()
            val next = cfg.dailyTimes.mapNotNull { runCatching { LocalTime.parse(it) }.getOrNull() }.flatMap { t ->
                listOf(LocalDate.now(zone), LocalDate.now(zone).plusDays(1)).map { d -> d.atTime(t).atZone(zone).toInstant().toEpochMilli() }
            }.filter { it > now + 5_000 }.minOrNull() ?: return
            if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
        }
    }
}

class DailyShotReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ScreenshotService.instance?.capture("daily")
        val app = context.applicationContext as MollyHubApp
        val pending = goAsync()
        app.appScope.launch {
            try { ScreenshotService.scheduleDaily(context) } finally { pending.finish() }
        }
    }
}
