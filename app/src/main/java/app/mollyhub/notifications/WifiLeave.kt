package app.mollyhub.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.SystemClock
import android.util.Log
import app.mollyhub.MollyHubApp
import app.mollyhub.data.AutoClearConfig
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

/**
 * 定時清除 › 離開 Wi-Fi 範圍. Looks at scan results every few minutes (connected or not). A rule fires once
 * after its network has been gone for awayMin, and again only after the network has been seen once more.
 */
object WifiLeave {
    private const val REQ = 42
    private const val EVERY_MS = 5 * 60_000L

    fun schedule(context: Context, cfg: AutoClearConfig) {
        val am = context.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(context, REQ, Intent(context, WifiLeaveReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        am.cancel(pi)
        if (cfg.rules.none { it.enabled && it.isWifi && it.ssid.isNotBlank() }) return
        am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + EVERY_MS, pi)
    }

    /** Networks seen in the last 3 minutes; null when scanning is not possible (no permission, location off). */
    @Suppress("DEPRECATION")
    private fun nearby(context: Context): Set<String>? = runCatching {
        val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
        runCatching { wifi.startScan() }
        val now = SystemClock.elapsedRealtime()
        val fresh = wifi.scanResults.filter { now - it.timestamp / 1000 <= 180_000 }
        if (fresh.isEmpty()) null else fresh.map { it.SSID.orEmpty().trim('"') }.toSet()
    }.getOrNull()

    suspend fun check(context: Context) {
        val c = (context.applicationContext as MollyHubApp).container
        val cfg = c.features.autoClearNow()
        val seen = nearby(context) ?: return
        val prefs = context.getSharedPreferences("autoclear_wifi_state", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val today = ZonedDateTime.now().dayOfWeek.value
        val svc = NotificationLogService.instance
        val edit = prefs.edit()
        cfg.rules.filter { it.enabled && it.isWifi && it.ssid.isNotBlank() }.forEach { r ->
            val key = "${r.id}|${r.ssid}"
            if (r.ssid in seen) {
                edit.putLong("seen|$key", now).putBoolean("armed|$key", true)
            } else if (prefs.getBoolean("armed|$key", false) && now - prefs.getLong("seen|$key", now) >= r.awayMin * 60_000L) {
                if (today in r.days) {
                    if (svc == null) return@forEach
                    val olderThan = now - if (cfg.keepRecent) AutoClearConfig.KEEP_RECENT_MS else 0
                    val n = svc.clearFor(AutoClear.matcher(context, r, cfg), olderThan)
                    Log.i("MollyHub", "auto clear left ${r.ssid}: $n")
                }
                edit.putBoolean("armed|$key", false)
            }
        }
        edit.apply()
    }
}

class WifiLeaveReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as MollyHubApp
        val pending = goAsync()
        app.appScope.launch {
            try {
                runCatching { WifiLeave.check(context) }
                WifiLeave.schedule(context, app.container.features.autoClearNow())
            } finally { pending.finish() }
        }
    }
}
