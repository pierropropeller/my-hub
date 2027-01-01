package app.mollyhub.remind

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.provider.CalendarContract
import android.provider.Settings
import android.util.Log
import app.mollyhub.MollyHubApp
import app.mollyhub.R
import app.mollyhub.notifications.AutoClearWifi
import app.mollyhub.location.DayAnalysis
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * 設定 › 通知 › 地點提醒 (boards 56a–56e). A rule fires when you are somewhere (a Wi-Fi network is nearby, no need to
 * connect, or you are inside a saved place) for a few minutes and its other conditions hold: battery below X%,
 * not charging, not on any Wi-Fi, a calendar event within N hours, a time window.
 */
data class PlaceRule(
    val id: String,
    val enabled: Boolean = true,
    val name: String = "",
    /** [WHERE_WIFI] or [WHERE_PLACE]. */
    val where: String = WHERE_WIFI,
    val ssids: List<String> = emptyList(),
    val placeId: Long? = null,
    val placeName: String = "",
    /** Minutes it must be there before it counts (passing by doesn't). */
    val stayMin: Int = 3,
    val battBelow: Int? = null,
    val notCharging: Boolean = false,
    val noWifi: Boolean = false,
    val calHours: Int? = null,
    /** Calendar ids to look at; empty = all visible calendars. */
    val calendars: Set<Long> = emptySet(),
    val timeFrom: String? = null,
    val timeTo: String? = null,
    val days: Set<Int> = (1..7).toSet(),
    val title: String = "",
    val body: String = "",
    /** [REPEAT_ARRIVAL], [REPEAT_HOURLY] or [REPEAT_DAILY]. */
    val repeat: String = REPEAT_ARRIVAL,
) {
    val hasPlace get() = if (where == WHERE_PLACE) placeId != null else ssids.isNotEmpty()

    fun toJson() = JSONObject().apply {
        put("id", id); put("enabled", enabled); put("name", name); put("where", where)
        put("ssids", JSONArray(ssids)); placeId?.let { put("placeId", it) }; put("placeName", placeName)
        put("stayMin", stayMin); battBelow?.let { put("battBelow", it) }; put("notCharging", notCharging); put("noWifi", noWifi)
        calHours?.let { put("calHours", it) }; put("calendars", JSONArray(calendars.toList()))
        timeFrom?.let { put("timeFrom", it) }; timeTo?.let { put("timeTo", it) }
        put("days", JSONArray(days.sorted())); put("title", title); put("body", body); put("repeat", repeat)
    }

    companion object {
        const val WHERE_WIFI = "wifi"
        const val WHERE_PLACE = "place"
        const val REPEAT_ARRIVAL = "arrival"
        const val REPEAT_HOURLY = "hourly"
        const val REPEAT_DAILY = "daily"

        fun from(o: JSONObject) = PlaceRule(
            id = o.getString("id"), enabled = o.optBoolean("enabled", true), name = o.optString("name"),
            where = o.optString("where", WHERE_WIFI),
            ssids = o.optJSONArray("ssids")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(),
            placeId = if (o.has("placeId")) o.getLong("placeId") else null, placeName = o.optString("placeName"),
            stayMin = o.optInt("stayMin", 3), battBelow = if (o.has("battBelow")) o.getInt("battBelow") else null,
            notCharging = o.optBoolean("notCharging"), noWifi = o.optBoolean("noWifi"),
            calHours = if (o.has("calHours")) o.getInt("calHours") else null,
            calendars = o.optJSONArray("calendars")?.let { a -> (0 until a.length()).map { a.getLong(it) }.toSet() }.orEmpty(),
            timeFrom = o.optString("timeFrom").ifBlank { null }, timeTo = o.optString("timeTo").ifBlank { null },
            days = o.optJSONArray("days")?.let { a -> (0 until a.length()).map { a.getInt(it) }.toSet() } ?: (1..7).toSet(),
            title = o.optString("title"), body = o.optString("body"), repeat = o.optString("repeat", REPEAT_ARRIVAL),
        )
    }
}

data class PlaceRemindConfig(
    val rules: List<PlaceRule> = emptyList(),
    /** The same rule never fires again within this many minutes. */
    val gapMin: Int = 60,
    val quietOn: Boolean = true,
    val quietFrom: String = "00:00",
    val quietTo: String = "08:00",
)

/** A rule's starting point on the 地點提醒 page (56a 從範本開始). */
data class PlaceTemplate(val label: String, val sub: String, val make: (String) -> PlaceRule)

object PlaceRemind {
    private const val PREFS = "place_remind"
    const val CHANNEL = "place_remind"
    private const val NOTIF_BASE = 72_000
    /** Not seen for this long = you left; coming back is a new arrival. */
    private const val LEFT_MS = 10 * 60_000L
    const val EXTRA_ID = "id"
    const val ACTION_DONE = "app.mollyhub.remind.DONE"
    const val ACTION_MUTE = "app.mollyhub.remind.MUTE"

    val TOKENS = listOf("電量", "地點", "分鐘", "Wi-Fi 名", "活動", "時間")

    val TEMPLATES = listOf(
        PlaceTemplate("公司 · 電量低", "看到公司 Wi-Fi 5 分鐘 · 電量低於 30% · 沒在充電 · 一至五") { id ->
            PlaceRule(id, name = "公司 · 電量低", stayMin = 5, battBelow = 30, notCharging = true, days = (1..5).toSet(),
                title = "電量 {電量}%，記得充電", body = "你在{地點}，趁現在插個電吧")
        },
        PlaceTemplate("家 · 沒連 Wi-Fi", "看到家 Wi-Fi 3 分鐘 · 沒連上任何 Wi-Fi") { id ->
            PlaceRule(id, name = "家 · 沒連 Wi-Fi", stayMin = 3, noWifi = true,
                title = "{Wi-Fi 名} 沒連上", body = "你在用流動數據（已經 {分鐘} 分鐘）")
        },
        PlaceTemplate("家 · 出門前充電", "看到家 Wi-Fi · 日曆 2 小時內有活動 · 電量低於 60% · 沒在充電") { id ->
            PlaceRule(id, name = "家 · 出門前充電", stayMin = 0, battBelow = 60, notCharging = true, calHours = 2,
                title = "{活動} {時間} 開始，電量 {電量}%", body = "出門前充個電吧")
        },
        PlaceTemplate("到家沒充電", "看到家 Wi-Fi · 23:00 後 · 電量低於 50% · 沒在充電") { id ->
            PlaceRule(id, name = "到家沒充電", stayMin = 5, battBelow = 50, notCharging = true, timeFrom = "23:00", timeTo = "03:00",
                title = "電量 {電量}%，睡前插個電", body = "明天出門才不會沒電")
        },
    )

    private val _config = MutableStateFlow(PlaceRemindConfig())
    val config: StateFlow<PlaceRemindConfig> = _config
    private var loaded = false

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(c: Context): StateFlow<PlaceRemindConfig> {
        if (!loaded) {
            loaded = true
            val p = prefs(c)
            _config.value = runCatching {
                val a = JSONArray(p.getString("rules", "[]"))
                PlaceRemindConfig(
                    rules = (0 until a.length()).map { PlaceRule.from(a.getJSONObject(it)) },
                    gapMin = p.getInt("gapMin", 60), quietOn = p.getBoolean("quietOn", true),
                    quietFrom = p.getString("quietFrom", "00:00")!!, quietTo = p.getString("quietTo", "08:00")!!,
                )
            }.getOrDefault(PlaceRemindConfig())
        }
        return config
    }

    @Synchronized
    fun update(c: Context, f: (PlaceRemindConfig) -> PlaceRemindConfig) {
        load(c)
        val n = f(_config.value)
        prefs(c).edit().putString("rules", JSONArray().apply { n.rules.forEach { put(it.toJson()) } }.toString())
            .putInt("gapMin", n.gapMin).putBoolean("quietOn", n.quietOn)
            .putString("quietFrom", n.quietFrom).putString("quietTo", n.quietTo).apply()
        _config.value = n
    }

    fun updateRule(c: Context, id: String, f: (PlaceRule) -> PlaceRule) =
        update(c) { cfg -> cfg.copy(rules = cfg.rules.map { if (it.id == id) f(it) else it }) }

    /** When a rule last fired (wall ms), or 0. */
    fun lastFired(c: Context, id: String) = prefs(c).getLong("fired_$id", 0L)

    // ---- conditions

    data class Battery(val percent: Int, val charging: Boolean)

    fun battery(c: Context): Battery? {
        val i = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) return null
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        return Battery(level * 100 / scale, plugged)
    }

    fun onWifi(c: Context): Boolean {
        val cm = c.getSystemService(ConnectivityManager::class.java) ?: return false
        @Suppress("DEPRECATION")
        return cm.allNetworks.any { n -> cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
    }

    /** Wi-Fi is off and the system's 「Wi-Fi 掃描」 is off too, so nearby networks can't be seen. */
    fun scanBlind(c: Context): Boolean {
        val wm = c.applicationContext.getSystemService(WifiManager::class.java) ?: return false
        @Suppress("DEPRECATION")
        return !wm.isWifiEnabled && !wm.isScanAlwaysAvailable
    }

    fun hasCalendar(c: Context) = c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    data class Cal(val id: Long, val name: String, val account: String)
    data class Event(val id: Long, val title: String, val begin: Long)

    fun calendars(c: Context): List<Cal> {
        if (!hasCalendar(c)) return emptyList()
        return runCatching {
            c.contentResolver.query(CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, CalendarContract.Calendars.ACCOUNT_NAME),
                "${CalendarContract.Calendars.VISIBLE} = 1", null, null)?.use { cur ->
                buildList { while (cur.moveToNext()) add(Cal(cur.getLong(0), cur.getString(1).orEmpty(), cur.getString(2).orEmpty())) }
            }.orEmpty()
        }.getOrDefault(emptyList())
    }

    /** The first timed (not all-day) event starting within [hours] from now. */
    fun nextEvent(c: Context, hours: Int, cals: Set<Long>): Event? {
        if (!hasCalendar(c)) return null
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            android.content.ContentUris.appendId(it, now); android.content.ContentUris.appendId(it, now + hours * 3_600_000L)
        }.build()
        return runCatching {
            c.contentResolver.query(uri, arrayOf(CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.CALENDAR_ID),
                null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { cur ->
                var found: Event? = null
                while (found == null && cur.moveToNext()) {
                    if (cur.getInt(3) == 1) continue
                    val begin = cur.getLong(2)
                    if (begin <= now) continue
                    if (cals.isNotEmpty() && cur.getLong(4) !in cals) continue
                    found = Event(cur.getLong(0), cur.getString(1).orEmpty().ifBlank { "活動" }, begin)
                }
                found
            }
        }.getOrNull()
    }

    internal fun inWindow(now: LocalTime, from: String, to: String): Boolean {
        val f = runCatching { LocalTime.parse(from) }.getOrNull() ?: return true
        val t = runCatching { LocalTime.parse(to) }.getOrNull() ?: return true
        return if (f <= t) now >= f && now < t else now >= f || now < t
    }

    // ---- where you are (GPS mode)

    @Volatile private var lastFix: Triple<Double, Double, Long>? = null

    /** Every real fix from the tracker. */
    fun onFix(lat: Double, lng: Double, at: Long) { lastFix = Triple(lat, lng, at) }

    // ---- the loop

    /** Runs about once a minute (from the notification listener's Wi-Fi loop). */
    suspend fun tick(c: Context) {
        val cfg = load(c).value
        val rules = cfg.rules.filter { it.enabled && it.hasPlace }
        if (rules.isEmpty()) return
        val app = c.applicationContext as MollyHubApp
        val p = prefs(c)
        val now = System.currentTimeMillis()
        val scan = if (rules.any { it.where == PlaceRule.WHERE_WIFI }) AutoClearWifi.read(c, askScan = true) else null
        scan?.first?.keys?.let { AutoClearWifi.noteSeen(c, it) }
        val places = if (rules.any { it.where == PlaceRule.WHERE_PLACE }) app.container.db.location().places() else emptyList()
        val fix = lastFix?.takeIf { now - it.third < 15 * 60_000L }
        val batt = battery(c)
        val wifi = onWifi(c)
        val time = LocalTime.now()
        val today = LocalDate.now()
        val quiet = cfg.quietOn && inWindow(time, cfg.quietFrom, cfg.quietTo)
        val nm = c.getSystemService(NotificationManager::class.java)

        rules.forEach { r ->
            val presentSsid: String? = when (r.where) {
                PlaceRule.WHERE_WIFI -> {
                    val near = scan?.first ?: return@forEach
                    r.ssids.firstOrNull { it in near }
                }
                else -> {
                    val pl = places.firstOrNull { it.id == r.placeId }
                    if (pl != null && fix != null && DayAnalysis.distance(pl.lat, pl.lng, fix.first, fix.second) <= pl.radiusM) pl.name else null
                }
            }
            val nid = NOTIF_BASE + Math.floorMod(r.id.hashCode(), 1000)
            val seenKey = "seen_${r.id}"; val arriveKey = "arrived_${r.id}"; val armKey = "armed_${r.id}"
            if (presentSsid == null) {
                // Gone long enough = left: the next sighting is a new arrival.
                if (now - p.getLong(seenKey, 0) > LEFT_MS) {
                    if (p.getLong(arriveKey, 0) != 0L) p.edit().putLong(arriveKey, 0).apply()
                    nm.cancel(nid)
                }
                return@forEach
            }
            if (p.getLong(arriveKey, 0) == 0L || now - p.getLong(seenKey, 0) > LEFT_MS) {
                p.edit().putLong(arriveKey, now).putBoolean(armKey, true).apply()
            }
            p.edit().putLong(seenKey, now).apply()
            val arrived = p.getLong(arriveKey, now)
            val stayed = now - arrived >= r.stayMin * 60_000L

            // Conditions that can stop holding (charging, Wi-Fi) also take a shown reminder away.
            val battOk = r.battBelow == null || (batt != null && batt.percent < r.battBelow)
            val chargeOk = !r.notCharging || (batt != null && !batt.charging)
            val wifiOk = !r.noWifi || !wifi
            if (!chargeOk || !wifiOk) nm.cancel(nid)
            if (!stayed || !battOk || !chargeOk || !wifiOk) return@forEach
            if (today.dayOfWeek.value !in r.days) return@forEach
            if (r.timeFrom != null && r.timeTo != null && !inWindow(time, r.timeFrom, r.timeTo)) return@forEach
            if (quiet) return@forEach
            if (p.getString("muted_${r.id}", null) == today.toString()) return@forEach
            val event = if (r.calHours != null) nextEvent(c, r.calHours, r.calendars) ?: return@forEach else null
            val last = p.getLong("fired_${r.id}", 0)
            if (now - last < cfg.gapMin * 60_000L) return@forEach
            if (event != null) {
                // Once per event (a moved event counts as new).
                val key = "${event.id}@${event.begin}"
                val done = p.getStringSet("events_${r.id}", emptySet())!!
                if (key in done) return@forEach
                p.edit().putStringSet("events_${r.id}", (done + key).toList().takeLast(30).toSet()).apply()
            } else {
                when (r.repeat) {
                    PlaceRule.REPEAT_HOURLY -> Unit
                    PlaceRule.REPEAT_DAILY -> if (last > 0 && Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault()).toLocalDate() == today) return@forEach
                    else -> if (!p.getBoolean(armKey, true)) return@forEach
                }
            }
            p.edit().putLong("fired_${r.id}", now).putBoolean(armKey, false).apply()
            val vars = mapOf(
                "電量" to (batt?.percent?.toString() ?: "?"),
                "地點" to placeWord(r, presentSsid),
                "分鐘" to ((now - arrived) / 60_000L).coerceAtLeast(1).toString(),
                "Wi-Fi 名" to presentSsid,
                "活動" to (event?.title ?: ""),
                "時間" to (event?.let { Instant.ofEpochMilli(it.begin).atZone(ZoneId.systemDefault()).toLocalTime().toString().take(5) } ?: ""),
            )
            runCatching { post(c, r, nid, fill(r.title, vars), fill(r.body, vars), event != null) }
                .onFailure { Log.w("MollyHub", "place remind post failed", it) }
        }
    }

    /** 公司 · 電量低 → 公司; else the place or Wi-Fi name. */
    private fun placeWord(r: PlaceRule, present: String): String {
        val head = r.name.substringBefore("·").trim()
        return head.ifBlank { if (r.where == PlaceRule.WHERE_PLACE) r.placeName else present }
    }

    fun fill(text: String, vars: Map<String, String>): String =
        vars.entries.fold(text) { acc, (k, v) -> acc.replace("{$k}", v) }.replace(Regex("\\s{2,}"), " ").trim()

    fun ensureChannel(c: Context) {
        c.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "地點提醒", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun post(c: Context, r: PlaceRule, nid: Int, title: String, body: String, forEvent: Boolean) {
        ensureChannel(c)
        val nm = c.getSystemService(NotificationManager::class.java)
        fun act(action: String, rc: Int) = PendingIntent.getBroadcast(c, rc,
            Intent(c, PlaceRemindReceiver::class.java).setAction(action).putExtra(EXTRA_ID, r.id).putExtra("nid", nid),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_hub)
            .setContentTitle(title.ifBlank { r.name })
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true)
        if (r.noWifi) {
            val panel = PendingIntent.getActivity(c, nid + 7, Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE)
            b.setContentIntent(panel).addAction(Notification.Action.Builder(null, "打開 Wi-Fi", panel).build())
        } else {
            b.addAction(Notification.Action.Builder(null, "知道了", act(ACTION_DONE, nid + 1)).build())
        }
        b.addAction(Notification.Action.Builder(null, if (forEvent) "這個活動不再提" else "今天不再提", act(ACTION_MUTE, nid + 2)).build())
        nm.notify(nid, b.build())
    }

    /** 今天不再提: mutes the rule for today. For a calendar rule the event is already marked, so this only closes it. */
    fun mute(c: Context, id: String) {
        val r = load(c).value.rules.firstOrNull { it.id == id } ?: return
        if (r.calHours == null) prefs(c).edit().putString("muted_$id", LocalDate.now().toString()).apply()
    }

    /** Forgets a rule's runtime state (after it is deleted). */
    fun forget(c: Context, id: String) {
        val p = prefs(c)
        p.edit().apply { p.all.keys.filter { it.endsWith("_$id") }.forEach { remove(it) } }.apply()
    }
}

class PlaceRemindReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(PlaceRemind.EXTRA_ID) ?: return
        if (intent.action == PlaceRemind.ACTION_MUTE) PlaceRemind.mute(context, id)
        val nid = intent.getIntExtra("nid", 0)
        if (nid != 0) context.getSystemService(NotificationManager::class.java).cancel(nid)
    }
}
