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
    private val container get() = (application as MollyHubApp).container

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
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg == "com.android.systemui" || "inputmethod" in pkg) return
        if (pkg == foreground) return
        foreground = pkg
        scope.launch {
            val cfg = container.config.screenshotsNow()
            if (cfg.enabled && pkg in cfg.onOpenApps) {
                delay(1200) // let the app draw its first frame
                if (foreground == pkg) capture("open")
            }
        }
    }

    private suspend fun intervalTick() {
        val cfg = container.config.screenshotsNow()
        if (!cfg.enabled || cfg.intervalMinutes <= 0) return
        val pkg = foreground ?: return
        if (pkg !in cfg.intervalApps) return
        if (!getSystemService(PowerManager::class.java).isInteractive) return
        val now = System.currentTimeMillis()
        if (now - lastIntervalShot < cfg.intervalMinutes * 60_000L) return
        lastIntervalShot = now
        capture("interval")
    }

    fun capture(trigger: String) {
        if (!getSystemService(PowerManager::class.java).isInteractive) return
        val pkg = foreground
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                val bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                result.hardwareBuffer.close()
                if (bmp == null) return
                scope.launch {
                    runCatching { container.screenshots.save(bmp, pkg, trigger); container.notion.kickIfEnabled() }
                        .onFailure { Log.w("MollyHub", "saving screenshot failed", it) }
                }
            }
            override fun onFailure(errorCode: Int) {
                Log.i("MollyHub", "screenshot ($trigger) failed: $errorCode")
            }
        })
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        ticker?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        @Volatile var instance: ScreenshotService? = null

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
