package app.mollyhub.location

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.os.IBinder
import android.os.Looper
import android.util.Log
import app.mollyhub.MainActivity
import app.mollyhub.MollyHubApp
import app.mollyhub.StatusNotification
import app.mollyhub.data.SettingsStore
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Records location fixes and step-counter readings in the background.
 *
 * Location runs in two gears: while moving, a fix every N minutes (user setting) at high accuracy;
 * once no steps and no movement for 5 minutes, it drops to a cheap Wi-Fi/cell fix every 15 minutes
 * and goes back up as soon as steps start again or the phone has clearly moved.
 */
class TrackerService : Service(), SensorEventListener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private val sensors by lazy { getSystemService(SensorManager::class.java) }
    private val app get() = application as MollyHubApp

    @Volatile private var cfg: SettingsStore.Location? = null
    @Volatile private var still = false
    @Volatile private var stillAnchor: Location? = null
    private val recent = ArrayDeque<Location>()
    @Volatile private var lastStepTotal = -1L
    @Volatile private var lastStepWritten = 0L
    @Volatile private var lastStepChangeAt = System.currentTimeMillis()
    private var stepListening = false
    private var locationOn = false
    @Volatile private var pinned: SettingsStore.Quotes? = null
    /** Recent counter readings (time, total) for the "walking" rule on the ongoing notification. */
    private val walkBuf = ArrayDeque<Pair<Long, Long>>()
    @Volatile private var stepsShownAt = 0L

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) { result.locations.forEach(::onFix) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        StatusNotification.ensureChannel(this)
        if (!goForeground("記錄啟動中…")) { stopSelf(); return }
        scope.launch {
            app.container.settings.location.distinctUntilChanged().collect { c ->
                cfg = c
                if (!c.enabled && !c.steps) { stopSelf(); return@collect }
                launch(Dispatchers.Main) { apply(c) }
            }
        }
        scope.launch { app.container.settings.quotes.collect { pinned = it; if (!it.walkSteps) showWalking(null) } }
        // While the step count is on the notification, check every 30 s whether the walk has ended.
        scope.launch {
            while (true) {
                delay(30_000L)
                if (StatusNotification.steps != null) {
                    if (stepListening) runCatching { sensors.flush(this@TrackerService) }
                    updateWalking(System.currentTimeMillis())
                }
            }
        }
        // Re-guess 家 / 公司 now and then.
        scope.launch {
            while (true) {
                runCatching { app.container.location.guessHomeWork() }.onFailure { Log.w(TAG, "guess places", it) }
                delay(6 * 3_600_000L)
            }
        }
        // Step counter: flush the sensor's batch every few minutes so hours get their own counts.
        scope.launch {
            while (true) {
                delay(5 * 60_000L)
                if (stepListening) runCatching { sensors.flush(this@TrackerService) }
                kotlinx.coroutines.withContext(Dispatchers.Main) { checkStill() }
            }
        }
    }

    private fun types(c: SettingsStore.Location): Int {
        var t = 0
        if (c.enabled && hasLocation(this)) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        if (c.steps && hasActivity(this)) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
        return t
    }

    private fun goForeground(text: String, ok: Boolean = true): Boolean {
        val c = cfg ?: SettingsStore.Location(enabled = hasLocation(this), steps = hasActivity(this), showMock = false, intervalMin = 1)
        val t = types(c)
        if (t == 0) return false
        return try {
            startForeground(StatusNotification.ID, StatusNotification.tracker(this, text, ok), t); true
        } catch (e: Exception) {
            Log.w(TAG, "can't start tracker in foreground", e); false
        }
    }

    private fun apply(c: SettingsStore.Location) {
        val problem = problemText(c)
        goForeground(problem ?: statusText(c), problem == null)
        // Location
        val wantLoc = c.enabled && hasLocation(this)
        if (wantLoc) requestLocation() else if (locationOn) { fused.removeLocationUpdates(callback); locationOn = false }
        // Steps
        val wantSteps = c.steps && hasActivity(this)
        if (wantSteps && !stepListening) {
            val counter = sensors.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
            stepListening = counter != null && sensors.registerListener(this, counter, SensorManager.SENSOR_DELAY_NORMAL, 60_000_000)
        } else if (!wantSteps && stepListening) {
            sensors.unregisterListener(this); stepListening = false
        }
        if (types(c) == 0) stopSelf()
    }

    /** Something switched on that can't run (permission taken away), or null when all is fine. */
    private fun problemText(c: SettingsStore.Location): String? = listOfNotNull(
        "位置記錄沒有權限".takeIf { c.enabled && !hasLocation(this) },
        "步數記錄沒有權限".takeIf { c.steps && !hasActivity(this) },
    ).joinToString(" · ").ifEmpty { null }

    private fun statusText(c: SettingsStore.Location) = when {
        c.enabled && c.steps -> "記錄位置與步數"
        c.enabled -> "記錄位置"
        else -> "記錄步數"
    }

    @Suppress("MissingPermission")
    private fun requestLocation() {
        val c = cfg ?: return
        val req = if (still) {
            LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 15 * 60_000L)
                .setMinUpdateIntervalMillis(5 * 60_000L).build()
        } else {
            val ms = c.intervalMin * 60_000L
            LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, ms)
                .setMinUpdateIntervalMillis(ms / 2).setWaitForAccurateLocation(false).build()
        }
        try {
            if (locationOn) fused.removeLocationUpdates(callback)
            fused.requestLocationUpdates(req, callback, Looper.getMainLooper())
            locationOn = true
        } catch (e: Exception) {
            Log.w(TAG, "location request failed", e)
        }
    }

    private fun onFix(l: Location) {
        val mock = l.isMock
        scope.launch {
            app.container.db.location().insertPoint(
                LocationPointEntity(at = l.time, lat = l.latitude, lng = l.longitude, accuracy = l.accuracy,
                    speed = if (l.hasSpeed()) l.speed else -1f, mock = mock))
        }
        if (mock) return
        recent.addLast(l)
        while (recent.size > 1 && l.time - recent.first().time > 6 * 60_000L) recent.removeFirst()
        val anchor = stillAnchor
        if (still && anchor != null && l.distanceTo(anchor) > 150f && l.accuracy < 100f) goMoving()
        else checkStill()
    }

    private fun checkStill() {
        if (still) return
        val now = System.currentTimeMillis()
        val list = recent.toList()
        if (list.size < 2 || list.last().time - list.first().time < 4 * 60_000L) return
        val spread = list.maxOf { a -> list.maxOf { b -> a.distanceTo(b) } }
        val noSteps = !stepListening || now - lastStepChangeAt > 5 * 60_000L
        if (spread < 60f && noSteps) {
            still = true
            stillAnchor = list.last()
            scopeMain { requestLocation() }
        }
    }

    private fun goMoving() {
        if (!still) return
        still = false
        stillAnchor = null
        recent.clear()
        scopeMain { requestLocation() }
    }

    private fun scopeMain(block: () -> Unit) = scope.launch(Dispatchers.Main) { block() }

    /** Walking = the counter rose by the set amount within the set minutes; then the notification shows today's steps. */
    private fun updateWalking(now: Long) {
        val p = pinned
        if (p == null || !p.walkSteps) { showWalking(null); return }
        val buf = synchronized(walkBuf) { walkBuf.toList() }
        val latest = buf.lastOrNull()
        val base = buf.firstOrNull { it.first >= now - p.walkMinutes * 60_000L }
        val walking = latest != null && base != null && latest.second - base.second >= p.walkThreshold
        if (!walking) { showWalking(null); return }
        if (now - stepsShownAt < 20_000L && StatusNotification.steps != null) return
        stepsShownAt = now
        scope.launch {
            val zone = java.time.ZoneId.systemDefault()
            val midnight = java.time.LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
            val samples = app.container.db.location().steps(midnight, now + 1).map { it.at to it.total } + (now to latest!!.second)
            val today = DayAnalysis.stepsBetween(samples, midnight, now) ?: (latest.second - base!!.second)
            showWalking("今日 %,d 步".format(today))
        }
    }

    private fun showWalking(text: String?) {
        if (StatusNotification.steps == text) return
        StatusNotification.steps = text
        StatusNotification.refresh(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val total = event.values.firstOrNull()?.toLong() ?: return
        val now = System.currentTimeMillis()
        synchronized(walkBuf) {
            walkBuf.addLast(now to total)
            while (walkBuf.size > 1 && now - walkBuf.first().first > 11 * 60_000L) walkBuf.removeFirst()
        }
        updateWalking(now)
        if (lastStepTotal >= 0 && total - lastStepTotal >= 20) {
            lastStepChangeAt = now
            goMoving()
        } else if (lastStepTotal < 0) lastStepChangeAt = now
        // At most one row a minute; the counter is cumulative so nothing is lost between rows.
        if (total != lastStepTotal && now - lastStepWritten >= 60_000L) {
            lastStepWritten = now
            lastStepTotal = total
            scope.launch { app.container.db.location().insertSteps(StepSampleEntity(at = now, total = total)) }
        } else if (lastStepTotal < 0) lastStepTotal = total
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        if (locationOn) runCatching { fused.removeLocationUpdates(callback) }
        if (stepListening) runCatching { sensors.unregisterListener(this) }
        // Keep the last reading so the next start counts from it.
        val total = lastStepTotal
        if (total >= 0) app.appScope.launch { app.container.db.location().insertSteps(StepSampleEntity(at = System.currentTimeMillis(), total = total)) }
        StatusNotification.steps = null
        StatusNotification.tracker(this, null)
        StatusNotification.refresh(this)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "MollyTracker"

        fun hasLocation(c: Context) = c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        fun hasBackgroundLocation(c: Context) = c.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        fun hasActivity(c: Context) = c.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

        /** Starts or stops the tracker to match the settings and the permissions granted. */
        suspend fun sync(context: Context) {
            val c = (context.applicationContext as MollyHubApp).container.settings.locationNow()
            val want = (c.enabled && hasLocation(context)) || (c.steps && hasActivity(context))
            val intent = Intent(context, TrackerService::class.java)
            if (want) runCatching { context.startForegroundService(intent) }.onFailure { Log.w(TAG, "start tracker", it) }
            else context.stopService(intent)
        }
    }
}
