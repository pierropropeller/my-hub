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
import app.mollyhub.R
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

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) { result.locations.forEach(::onFix) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "位置與步數記錄", NotificationManager.IMPORTANCE_MIN).apply {
            description = "記錄位置軌跡或步數時常駐顯示"
            setShowBadge(false)
        })
        if (!goForeground("啟動中…")) { stopSelf(); return }
        scope.launch {
            app.container.settings.location.distinctUntilChanged().collect { c ->
                cfg = c
                if (!c.enabled && !c.steps) { stopSelf(); return@collect }
                launch(Dispatchers.Main) { apply(c) }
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

    private fun goForeground(text: String): Boolean {
        val c = cfg ?: SettingsStore.Location(enabled = hasLocation(this), steps = hasActivity(this), showMock = false, intervalMin = 1)
        val t = types(c)
        if (t == 0) return false
        return try {
            startForeground(ID, notification(text), t); true
        } catch (e: Exception) {
            Log.w(TAG, "can't start tracker in foreground", e); false
        }
    }

    private fun apply(c: SettingsStore.Location) {
        goForeground(statusText(c))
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

    private fun statusText(c: SettingsStore.Location) = when {
        c.enabled && c.steps -> "記錄位置與步數中"
        c.enabled -> "記錄位置中"
        else -> "記錄步數中"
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

    override fun onSensorChanged(event: SensorEvent) {
        val total = event.values.firstOrNull()?.toLong() ?: return
        val now = System.currentTimeMillis()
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
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_hub)
            .setContentTitle("MollyHub")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "MollyTracker"
        private const val CHANNEL = "tracker"
        private const val ID = 7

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
