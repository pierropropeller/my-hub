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
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionRequest
import com.google.android.gms.location.ActivityTransitionResult
import com.google.android.gms.location.DetectedActivity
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
 * and goes back up as soon as steps start again, activity recognition sees walking or a vehicle, or the
 * phone has clearly moved. While moving, a missing fix is asked for again (Doze and OEM savers drop them).
 */
/** Activity recognition transitions (walking, in a vehicle…) for the running [TrackerService]. */
class ActivityTransitionReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!ActivityTransitionResult.hasResult(intent)) return
        val last = ActivityTransitionResult.extractResult(intent)?.transitionEvents?.lastOrNull() ?: return
        TrackerService.instance?.onActivity(last.activityType)
    }
}

class TrackerWatchdogReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) { TrackerService.instance?.onWatchdog() }
}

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
    @Volatile private var lastFixAt = 0L
    @Volatile private var lastNudgeAt = 0L
    private var transitionsOn = false

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) { result.locations.forEach(::onFix) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        StatusNotification.ensureChannel(this)
        if (!goForeground("記錄啟動中…")) { stopSelf(); return }
        instance = this
        log("start")
        watchWifi()
        armWatchdog()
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
        if (wantLoc && hasActivity(this)) startTransitions() else stopTransitions()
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
            log("location request failed: ${e.message}")
        }
    }

    private fun onFix(l: Location) {
        val mock = l.isMock
        if (!mock) lastFixAt = maxOf(lastFixAt, l.time)
        scope.launch {
            app.container.db.location().insertPoint(
                LocationPointEntity(at = l.time, lat = l.latitude, lng = l.longitude, accuracy = l.accuracy,
                    speed = if (l.hasSpeed()) l.speed else -1f, mock = mock))
        }
        if (mock) return
        recent.addLast(l)
        while (recent.size > 1 && l.time - recent.first().time > 6 * 60_000L) recent.removeFirst()
        val anchor = stillAnchor
        // A rough Wi-Fi/cell fix still counts when it is clearly further away than its own error.
        if (still && anchor != null && l.accuracy < 1_000f && l.distanceTo(anchor) > maxOf(150f, l.accuracy + anchor.accuracy + 100f)) goMoving()
        else checkStill()
    }

    private fun checkStill() {
        if (still) return
        val now = System.currentTimeMillis()
        val list = recent.toList()
        if (list.size < 2 || list.last().time - list.first().time < 4 * 60_000L) return
        val spread = list.maxOf { a -> list.maxOf { b -> a.distanceTo(b) } }
        val noSteps = !stepListening || now - lastStepChangeAt > 5 * 60_000L
        // Only rest on Wi-Fi: on a bus or train there are no steps either, but we still want the route.
        if (spread < 60f && noSteps && onWifi()) {
            log("still (Wi-Fi)")
            still = true
            stillAnchor = list.last()
            scopeMain { requestLocation() }
        }
    }

    private fun goMoving() {
        if (!still) return
        log("moving")
        still = false
        stillAnchor = null
        recent.clear()
        scopeMain { requestLocation() }
    }

    /**
     * Steps or the activity sensor say we're on the move but no fix came in for a while (Doze, an OEM
     * battery saver, underground): ask again, plus one high-accuracy fix right now.
     */
    @Suppress("MissingPermission")
    private fun nudge(now: Long) {
        val c = cfg ?: return
        if (!c.enabled || !hasLocation(this)) return
        val due = maxOf(3 * c.intervalMin * 60_000L, 3 * 60_000L)
        if (now - lastFixAt < due || now - lastNudgeAt < 2 * 60_000L) return
        lastNudgeAt = now
        log("no fix for ${(now - lastFixAt) / 60_000} min, asking again")
        scopeMain {
            requestLocation()
            runCatching {
                fused.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null).addOnSuccessListener { l -> if (l != null) onFix(l) }
            }
        }
    }

    /** Activity recognition: walking / riding / in a vehicle wakes the location gear even in Doze. */
    @Suppress("MissingPermission")
    private fun startTransitions() {
        if (transitionsOn) return
        val types = listOf(DetectedActivity.WALKING, DetectedActivity.RUNNING, DetectedActivity.ON_BICYCLE, DetectedActivity.IN_VEHICLE, DetectedActivity.STILL)
        val req = ActivityTransitionRequest(types.map {
            ActivityTransition.Builder().setActivityType(it).setActivityTransition(ActivityTransition.ACTIVITY_TRANSITION_ENTER).build()
        })
        runCatching {
            ActivityRecognition.getClient(this).requestActivityTransitionUpdates(req, transitionIntent(this))
                .addOnFailureListener { Log.w(TAG, "activity transitions", it) }
            transitionsOn = true
        }.onFailure { Log.w(TAG, "activity transitions", it) }
    }

    @Suppress("MissingPermission")
    private fun stopTransitions() {
        if (!transitionsOn) return
        transitionsOn = false
        runCatching { ActivityRecognition.getClient(this).removeActivityTransitionUpdates(transitionIntent(this)) }
    }

    /** Called from [ActivityTransitionReceiver]. */
    fun onActivity(type: Int) {
        val now = System.currentTimeMillis()
        log("activity $type")
        if (type == DetectedActivity.STILL) return
        lastStepChangeAt = now
        if (still) goMoving() else nudge(now)
    }

    private fun onWifi(): Boolean = runCatching {
        val cm = getSystemService(android.net.ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
    }.getOrDefault(false)

    private var netCallback: android.net.ConnectivityManager.NetworkCallback? = null

    /** Leaving the Wi-Fi you were resting on means you're out: back to the moving gear. */
    private fun watchWifi() {
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) {
                if (still && !caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) scopeMain { log("left Wi-Fi"); goMoving() }
            }
            override fun onLost(network: android.net.Network) { if (still) scopeMain { if (!onWifi()) { log("left Wi-Fi"); goMoving() } } }
        }
        runCatching { getSystemService(android.net.ConnectivityManager::class.java).registerDefaultNetworkCallback(cb); netCallback = cb }
    }

    /** A 3-minute alarm that fires through Doze: asks for a fix when none came while moving. */
    private fun armWatchdog() {
        val am = getSystemService(android.app.AlarmManager::class.java)
        val at = System.currentTimeMillis() + 3 * 60_000L
        val pi = watchdogIntent(this)
        runCatching {
            if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    /** Called from [TrackerWatchdogReceiver]. */
    fun onWatchdog() {
        val now = System.currentTimeMillis()
        if (!still) nudge(now)
        else if (!onWifi()) scopeMain { log("still but off Wi-Fi"); goMoving() }
        if (stepListening) runCatching { sensors.flush(this) }
        armWatchdog()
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
            if (still) goMoving() else nudge(now)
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
        if (instance === this) instance = null
        stopTransitions()
        netCallback?.let { runCatching { getSystemService(android.net.ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
        runCatching { getSystemService(android.app.AlarmManager::class.java).cancel(watchdogIntent(this)) }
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
        @Volatile var instance: TrackerService? = null

        /** Last tracker events (gear changes, retries, activity), for hub_status. */
        private val events = ArrayDeque<String>()
        fun log(msg: String) {
            Log.i(TAG, msg)
            val line = java.time.LocalTime.now().withNano(0).toString() + " " + msg
            synchronized(events) { events.addLast(line); while (events.size > 40) events.removeFirst() }
        }
        fun recentEvents(): List<String> = synchronized(events) { events.toList() }
        fun gear(): String = instance?.let { if (it.still) "still" else "moving" } ?: "off"
        fun lastFixAt(): Long = instance?.lastFixAt ?: 0L

        private fun watchdogIntent(c: Context): PendingIntent = PendingIntent.getBroadcast(c, 52,
            Intent(c, TrackerWatchdogReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        private fun transitionIntent(c: Context): PendingIntent = PendingIntent.getBroadcast(c, 51,
            Intent(c, ActivityTransitionReceiver::class.java), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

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
