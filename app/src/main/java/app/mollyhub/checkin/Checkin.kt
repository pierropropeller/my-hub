package app.mollyhub.checkin

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import app.mollyhub.MollyHubApp
import app.mollyhub.R
import app.mollyhub.location.DayAnalysis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * A 打卡點: somewhere 老大 wants to go. Claude (MCP) or 老大 adds it with reference pictures and a 備註;
 * going there and pressing 打卡 (with or without own photos) marks it done.
 */
data class CheckinSpot(
    val id: Long,
    val name: String,
    val lat: Double,
    val lng: Double,
    val address: String? = null,
    val note: String = "",
    val tags: List<String> = emptyList(),
    /** File names in files/checkin. */
    val refPhotos: List<String> = emptyList(),
    /** "claude" (MCP) or "me". */
    val source: String = "claude",
    val addedAt: Long = System.currentTimeMillis(),
    /** Per-spot 走近時提醒我. */
    val alert: Boolean = true,
    val checkedAt: Long? = null,
    val myPhotos: List<String> = emptyList(),
    /** 正 / 普通 / 伏, or null. */
    val feel: String? = null,
    val checkNote: String = "",
    /** Metres from the spot when checked in, if known. */
    val checkDistM: Int? = null,
    /** Day (yyyy-MM-dd) the nearby alert last fired or was muted with 今天不提. */
    val alertDay: String? = null,
) {
    val done get() = checkedAt != null

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("lat", lat).put("lng", lng)
        .put("address", address ?: JSONObject.NULL).put("note", note).put("tags", JSONArray(tags))
        .put("refPhotos", JSONArray(refPhotos)).put("source", source).put("addedAt", addedAt).put("alert", alert)
        .put("checkedAt", checkedAt ?: JSONObject.NULL).put("myPhotos", JSONArray(myPhotos))
        .put("feel", feel ?: JSONObject.NULL).put("checkNote", checkNote).put("checkDistM", checkDistM ?: JSONObject.NULL)
        .put("alertDay", alertDay ?: JSONObject.NULL)

    companion object {
        private fun JSONObject.strOrNull(k: String) = if (isNull(k)) null else optString(k).takeIf { it.isNotEmpty() }
        private fun JSONArray?.strings() = if (this == null) emptyList() else (0 until length()).map { getString(it) }
        fun from(o: JSONObject) = CheckinSpot(
            id = o.getLong("id"), name = o.optString("name"), lat = o.getDouble("lat"), lng = o.getDouble("lng"),
            address = o.strOrNull("address"), note = o.optString("note"), tags = o.optJSONArray("tags").strings(),
            refPhotos = o.optJSONArray("refPhotos").strings(), source = o.optString("source", "claude"),
            addedAt = o.optLong("addedAt"), alert = o.optBoolean("alert", true),
            checkedAt = if (o.isNull("checkedAt")) null else o.optLong("checkedAt"),
            myPhotos = o.optJSONArray("myPhotos").strings(), feel = o.strOrNull("feel"), checkNote = o.optString("checkNote"),
            checkDistM = if (o.isNull("checkDistM")) null else o.optInt("checkDistM"), alertDay = o.strOrNull("alertDay"),
        )
    }
}

/** 時間線設定 › 打卡點. */
data class CheckinSettings(
    /** S / M / L → 28 / 40 / 56 dp pins. */
    val pinSize: String = "M",
    /** Checked-in spots on every day's map; off = only on the day they were checked in. */
    val showDone: Boolean = true,
    /** Spots not yet checked in on the map; off = only in the list (the nearby alert still fires). */
    val showTodo: Boolean = true,
    val alert: Boolean = true,
    /** Metres that count as 附近, for the alert and the 打卡 button. */
    val radiusM: Int = 200,
    /** Allow 打卡 from anywhere (補打卡). */
    val allowFar: Boolean = false,
) {
    val pinDp get() = when (pinSize) { "S" -> 28; "L" -> 56; else -> 40 }

    companion object {
        val RADII = listOf(100, 150, 200, 300, 500, 1000)
        val FEELS = listOf("正", "普通", "伏")
    }
}

/** A fix the phone had recently; null when location is off. */
data class Fix(val lat: Double, val lng: Double, val at: Long)

class CheckinRepository(private val context: Context) {
    private val folder: File get() = File(context.filesDir, "checkin").apply { mkdirs() }
    private val store get() = File(folder, "spots.json")
    private val prefs = context.getSharedPreferences("checkin", Context.MODE_PRIVATE)
    private val lock = Mutex()

    private val _spots = MutableStateFlow(load())
    val spots: StateFlow<List<CheckinSpot>> = _spots
    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<CheckinSettings> = _settings
    private val _lastFix = MutableStateFlow<Fix?>(null)
    val lastFix: StateFlow<Fix?> = _lastFix

    fun file(name: String) = File(folder, name)

    private fun load(): List<CheckinSpot> = runCatching {
        val a = JSONArray(store.readText())
        (0 until a.length()).map { CheckinSpot.from(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    private fun persist(list: List<CheckinSpot>) {
        val tmp = File(folder, "spots.json.tmp")
        tmp.writeText(JSONArray().apply { list.forEach { put(it.toJson()) } }.toString())
        tmp.renameTo(store)
        _spots.value = list
    }

    private fun loadSettings() = CheckinSettings(
        pinSize = prefs.getString("pinSize", "M") ?: "M",
        showDone = prefs.getBoolean("showDone", true),
        showTodo = prefs.getBoolean("showTodo", true),
        alert = prefs.getBoolean("alert", true),
        radiusM = prefs.getInt("radiusM", 200),
        allowFar = prefs.getBoolean("allowFar", false),
    )

    fun updateSettings(f: (CheckinSettings) -> CheckinSettings) {
        val s = f(_settings.value)
        prefs.edit().putString("pinSize", s.pinSize).putBoolean("showDone", s.showDone).putBoolean("showTodo", s.showTodo)
            .putBoolean("alert", s.alert).putInt("radiusM", s.radiusM).putBoolean("allowFar", s.allowFar).apply()
        _settings.value = s
    }

    fun get(id: Long) = _spots.value.firstOrNull { it.id == id }

    suspend fun add(spot: CheckinSpot): CheckinSpot = lock.withLock {
        withContext(Dispatchers.IO) {
            val id = maxOf(System.currentTimeMillis(), (_spots.value.maxOfOrNull { it.id } ?: 0L) + 1)
            val s = spot.copy(id = id, name = spot.name.trim())
            persist(_spots.value + s)
            s
        }
    }

    suspend fun update(id: Long, f: (CheckinSpot) -> CheckinSpot): CheckinSpot? = lock.withLock {
        withContext(Dispatchers.IO) {
            var out: CheckinSpot? = null
            val list = _spots.value.map { if (it.id == id) f(it).also { n -> out = n } else it }
            if (out != null) {
                // Pictures dropped by the edit are deleted from the phone.
                val old = _spots.value.first { it.id == id }
                (old.refPhotos + old.myPhotos - (out!!.refPhotos + out!!.myPhotos).toSet()).forEach { runCatching { file(it).delete() } }
                persist(list)
            }
            out
        }
    }

    suspend fun delete(ids: Collection<Long>): Int = lock.withLock {
        withContext(Dispatchers.IO) {
            val (gone, keep) = _spots.value.partition { it.id in ids }
            gone.forEach { s -> (s.refPhotos + s.myPhotos).forEach { runCatching { file(it).delete() } } }
            if (gone.isNotEmpty()) persist(keep)
            gone.size
        }
    }

    suspend fun checkIn(id: Long, photos: List<String>, feel: String?, note: String, at: Long = System.currentTimeMillis()) =
        update(id) { s ->
            val dist = lastFix.value?.takeIf { at - it.at < 30 * 60_000L }?.let { distanceM(s, it) }
            s.copy(checkedAt = s.checkedAt ?: at, myPhotos = photos, feel = feel, checkNote = note.trim(), checkDistM = s.checkDistM ?: dist)
        }

    suspend fun undoCheckIn(id: Long) = update(id) { it.copy(checkedAt = null, myPhotos = emptyList(), feel = null, checkNote = "", checkDistM = null) }

    fun distanceM(s: CheckinSpot, f: Fix) = DayAnalysis.distance(s.lat, s.lng, f.lat, f.lng).toInt()

    /** Metres to the spot from the last fix (if under 30 min old). */
    fun distanceNow(s: CheckinSpot): Int? = lastFix.value?.takeIf { System.currentTimeMillis() - it.at < 30 * 60_000L }?.let { distanceM(s, it) }

    fun isNear(s: CheckinSpot): Boolean = distanceNow(s)?.let { it <= settings.value.radiusM } == true

    // ---- pictures

    suspend fun importPhotos(uris: List<Uri>): List<String> = withContext(Dispatchers.IO) {
        uris.mapNotNull { u -> runCatching { context.contentResolver.openInputStream(u)?.use { store(it.readBytes()) } }.getOrNull() }
    }

    suspend fun downloadPhoto(url: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val u = if (url.startsWith("//")) "https:$url" else url
            (URL(u).openConnection() as HttpURLConnection).run {
                connectTimeout = 15_000; readTimeout = 25_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) Mobile")
                inputStream.use { store(it.readBytes()) }
            }
        }.getOrNull()
    }

    /** A new empty file for the camera to write into (shared through the FileProvider). */
    fun newCameraFile(): File = File(folder, "cam_${System.currentTimeMillis()}.jpg")

    /** Downscales a camera shot in place; returns its name, or null if the camera left it empty. */
    suspend fun keepCameraFile(f: File): String? = withContext(Dispatchers.IO) {
        if (!f.exists() || f.length() == 0L) { f.delete(); return@withContext null }
        val name = runCatching { store(f.readBytes()) }.getOrNull()
        f.delete()
        name
    }

    private fun store(bytes: ByteArray): String? {
        val bm = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val rotated = rotate(bm, bytes)
        val scale = minOf(1f, 1600f / maxOf(rotated.width, rotated.height))
        val out = if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(rotated, (rotated.width * scale).toInt(), (rotated.height * scale).toInt(), true) else rotated
        val name = "c${System.currentTimeMillis()}_${(Math.random() * 1e6).toInt()}.jpg"
        file(name).outputStream().use { out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it) }
        return name
    }

    /** Camera JPEGs are often stored sideways with an EXIF orientation tag. */
    private fun rotate(bm: android.graphics.Bitmap, bytes: ByteArray): android.graphics.Bitmap = runCatching {
        val deg = when (android.media.ExifInterface(bytes.inputStream()).getAttributeInt(
            android.media.ExifInterface.TAG_ORIENTATION, 1)) {
            6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f
        }
        if (deg == 0f) bm else android.graphics.Bitmap.createBitmap(bm, 0, 0, bm.width, bm.height, android.graphics.Matrix().apply { postRotate(deg) }, true)
    }.getOrDefault(bm)

    fun deleteFile(name: String) { runCatching { file(name).delete() } }

    // ---- nearby

    /** A fix the UI asked for (no alerts). */
    fun noteFix(lat: Double, lng: Double, at: Long) {
        if ((_lastFix.value?.at ?: 0L) <= at) _lastFix.value = Fix(lat, lng, at)
    }

    /** Asks Fused Location for a fresh fix (the tracker may be resting), so 在附近 is up to date. */
    @android.annotation.SuppressLint("MissingPermission")
    fun refreshFix() {
        if (context.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        runCatching {
            val fused = com.google.android.gms.location.LocationServices.getFusedLocationProviderClient(context)
            fused.lastLocation.addOnSuccessListener { l -> if (l != null && !l.isMock) noteFix(l.latitude, l.longitude, l.time) }
            fused.getCurrentLocation(com.google.android.gms.location.Priority.PRIORITY_HIGH_ACCURACY, null)
                .addOnSuccessListener { l -> if (l != null && !l.isMock) noteFix(l.latitude, l.longitude, l.time) }
        }
    }

    /** Called for every real (non-mock) fix from the tracker. Posts at most one alert per spot per day. */
    fun onFix(lat: Double, lng: Double, at: Long) {
        _lastFix.value = Fix(lat, lng, at)
        val st = settings.value
        if (!st.alert) return
        val today = LocalDate.now().toString()
        val near = _spots.value.filter { !it.done && it.alert && it.alertDay != today }
            .map { it to DayAnalysis.distance(it.lat, it.lng, lat, lng) }
            .filter { (_, d) -> d <= st.radiusM }
            .minByOrNull { it.second } ?: return
        val (spot, d) = near
        (context.applicationContext as MollyHubApp).appScope.launch {
            update(spot.id) { it.copy(alertDay = today) }
            notifyNear(spot, d.toInt())
        }
    }

    private fun notifyNear(s: CheckinSpot, d: Int) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "打卡點", NotificationManager.IMPORTANCE_HIGH))
        val nid = NOTIF_BASE + (s.id % 100_000).toInt()
        fun open(route: String, rc: Int) = PendingIntent.getActivity(context, rc,
            Intent(context, app.mollyhub.MainActivity::class.java).putExtra(EXTRA_ROUTE, route)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun act(action: String, rc: Int) = PendingIntent.getBroadcast(context, rc,
            Intent(context, CheckinReceiver::class.java).setAction(action).putExtra("id", s.id).putExtra("nid", nid),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val who = if (s.source == "claude") "Claude" else "你"
        val added = Instant.ofEpochMilli(s.addedAt).atZone(ZoneId.systemDefault()).toLocalDate()
        val b = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_hub)
            .setContentTitle("你在「${s.name}」附近")
            .setContentText("$d m · $who ${added.monthValue}/${added.dayOfMonth} 加入的打卡點")
            .setContentIntent(open("checkin/${s.id}", nid))
            .setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, "拍照打卡", open("checkin/${s.id}?go=1", nid + 1)).build())
            .addAction(Notification.Action.Builder(null, "直接打卡", act(ACTION_CHECK, nid + 2)).build())
            .addAction(Notification.Action.Builder(null, "今天不提", act(ACTION_MUTE, nid + 3)).build())
        s.refPhotos.firstOrNull()?.let { f ->
            runCatching {
                val o = android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }
                android.graphics.BitmapFactory.decodeFile(file(f).path, o)?.let { b.setLargeIcon(it) }
            }
        }
        runCatching { nm.notify(nid, b.build()) }
    }

    companion object {
        const val CHANNEL = "checkin"
        const val NOTIF_BASE = 70_000
        const val EXTRA_ROUTE = "mh_route"
        const val ACTION_CHECK = "app.mollyhub.checkin.CHECK"
        const val ACTION_MUTE = "app.mollyhub.checkin.MUTE"
    }
}

/** 直接打卡 / 今天不提 from the nearby notification. */
class CheckinReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as MollyHubApp
        val id = intent.getLongExtra("id", 0L)
        val nid = intent.getIntExtra("nid", 0)
        val pending = goAsync()
        app.appScope.launch {
            try {
                val repo = app.container.checkins
                when (intent.action) {
                    CheckinRepository.ACTION_CHECK -> repo.checkIn(id, emptyList(), null, "")
                    CheckinRepository.ACTION_MUTE -> repo.update(id) { it.copy(alertDay = LocalDate.now().toString()) }
                }
                context.getSystemService(NotificationManager::class.java).cancel(nid)
            } finally { pending.finish() }
        }
    }
}
