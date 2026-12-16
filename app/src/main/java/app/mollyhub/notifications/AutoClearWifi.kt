package app.mollyhub.notifications

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.SystemClock
import android.util.Log
import app.mollyhub.MollyHubApp
import app.mollyhub.data.AutoClearConfig
import org.json.JSONObject
import java.time.LocalDate

/**
 * 定時清除 › 離開 Wi-Fi 範圍時: watches nearby Wi-Fi (scan results, not the connection).
 * Once a rule's network has been missing from scans for its minutes, the rule clears once,
 * and waits until the network is seen again before it can clear again.
 */
object AutoClearWifi {
    data class Nearby(val ssid: String, val level: Int, val nearby: Boolean, val lastSeen: Long)

    private const val PREFS = "autoclear_wifi"
    private const val FRESH_MS = 3 * 60_000L
    private var lastScanAsk = 0L

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun canScan(c: Context): Boolean {
        val perm = c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val loc = runCatching { c.getSystemService(LocationManager::class.java).isLocationEnabled }.getOrDefault(false)
        return perm && loc
    }

    /** Networks seen before, ssid → last seen (wall ms). */
    private fun seen(c: Context): MutableMap<String, Long> = runCatching {
        val o = JSONObject(prefs(c).getString("seen", "{}")!!)
        o.keys().asSequence().associateWith { o.getLong(it) }.toMutableMap()
    }.getOrDefault(mutableMapOf())

    private fun saveSeen(c: Context, m: Map<String, Long>) {
        val keep = m.entries.sortedByDescending { it.value }.take(40)
        prefs(c).edit().putString("seen", JSONObject().apply { keep.forEach { put(it.key, it.value) } }.toString()).apply()
    }

    /** Fresh scan: ssid → best level, plus the newest scan time (wall ms), or null when nothing usable. */
    internal fun read(c: Context, askScan: Boolean): Pair<Map<String, Int>, Long>? {
        if (!canScan(c)) return null
        val wm = c.applicationContext.getSystemService(WifiManager::class.java) ?: return null
        val now = System.currentTimeMillis()
        if (askScan && now - lastScanAsk > FRESH_MS) {
            lastScanAsk = now
            @Suppress("DEPRECATION") runCatching { wm.startScan() }
        }
        val results = runCatching { wm.scanResults }.getOrNull() ?: return null
        val bootToWall = now - SystemClock.elapsedRealtime()
        var newest = 0L
        val best = HashMap<String, Int>()
        results.forEach { r ->
            val at = bootToWall + r.timestamp / 1000
            if (at > newest) newest = at
            if (now - at > FRESH_MS) return@forEach
            @Suppress("DEPRECATION") val ssid = r.SSID?.trim('"').orEmpty()
            if (ssid.isBlank() || ssid == "<unknown ssid>") return@forEach
            best[ssid] = maxOf(best[ssid] ?: Int.MIN_VALUE, r.level)
        }
        return best to newest
    }

    /** For the picker: nearby networks first (strongest first), then ones seen before. */
    fun list(c: Context): List<Nearby> {
        val (now, _) = read(c, askScan = true) ?: (emptyMap<String, Int>() to 0L)
        val seen = seen(c)
        val t = System.currentTimeMillis()
        now.keys.forEach { seen[it] = t }
        if (now.isNotEmpty()) saveSeen(c, seen)
        val near = now.entries.sortedByDescending { it.value }.map { Nearby(it.key, it.value, true, t) }
        val old = seen.entries.filter { it.key !in now }.sortedByDescending { it.value }.map { Nearby(it.key, Int.MIN_VALUE, false, it.value) }
        return near + old
    }

    fun isNearby(c: Context, ssid: String): Boolean? = read(c, askScan = false)?.first?.containsKey(ssid)

    /** Adds networks from a scan to the 曾經見過 list (used by 地點提醒 too). */
    internal fun noteSeen(c: Context, near: Collection<String>) {
        if (near.isEmpty()) return
        val seen = seen(c)
        val t = System.currentTimeMillis()
        near.forEach { seen[it] = t }
        saveSeen(c, seen)
    }

    /** Runs about once a minute while the notification listener is alive. */
    suspend fun tick(c: Context) {
        val app = c.applicationContext as MollyHubApp
        val cfg = app.container.features.autoClearNow()
        val rules = cfg.rules.filter { it.enabled && it.isWifi && it.ssid.isNotBlank() }
        if (rules.isEmpty()) return
        val (near, newestScan) = read(c, askScan = true) ?: return
        val now = System.currentTimeMillis()
        val seen = seen(c)
        near.keys.forEach { seen[it] = now }
        saveSeen(c, seen)
        val p = prefs(c)
        val today = LocalDate.now().dayOfWeek.value
        rules.forEach { r ->
            val armedKey = "armed_${r.id}"
            if (r.ssid in near) { p.edit().putBoolean(armedKey, true).apply(); return@forEach }
            val last = seen[r.ssid] ?: return@forEach
            val away = now - last >= r.awayMin * 60_000L
            // Needs a scan taken after we last saw it, so a stalled scanner doesn't count as leaving.
            if (!p.getBoolean(armedKey, false) || !away || newestScan <= last || today !in r.days) return@forEach
            p.edit().putBoolean(armedKey, false).apply()
            val svc = NotificationLogService.instance ?: return@forEach
            val olderThan = now - if (cfg.keepRecent) AutoClearConfig.KEEP_RECENT_MS else 0
            val n = svc.clearFor(AutoClear.matcher(c, r, cfg), olderThan)
            Log.i("MollyHub", "auto clear left ${r.ssid}: $n")
        }
    }
}
