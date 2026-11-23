package app.mollyhub.timeline

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import app.mollyhub.data.MollyDb
import app.mollyhub.data.SettingsStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val PARSER_VERSION = 4

class TimelineRepository(
    private val context: Context,
    db: MollyDb,
    private val settings: SettingsStore,
) {
    private val dao = db.timeline()
    private val lock = Mutex()

    fun observeSessions(from: Long, to: Long) = dao.observeSessions(from, to)
    fun observeEvents(from: Long, to: Long) = dao.observeEvents(from, to)
    fun observeGaps(from: Long, to: Long) = dao.observeGaps(from, to)
    fun observeDayUsage(from: Long, to: Long, offsetMs: Long) = dao.observeDayUsage(from, to, offsetMs)
    fun observeGapDays(from: Long, to: Long, offsetMs: Long) = dao.observeGapDays(from, to, offsetMs)

    /**
     * Reads new UsageStats events since the last sync and stores sessions + lock/unlock.
     * The system keeps these events for several days, so time when MollyHub wasn't running is
     * back-filled on the next sync. First run reads the last 7 days.
     */
    /** The app in front at the last sync, from its start until then. Never stored. */
    @Volatile var ongoing: AppSessionEntity? = null
        private set

    suspend fun sync(force: Boolean = false) = lock.withLock {
        // Sessions written by an older, buggier parser are rebuilt from the system's own events.
        if (settings.timelineParserVersion() < PARSER_VERSION) {
            dao.clearSessions()
            dao.clearEvents()
            settings.clearTimelineCursor()
            settings.setTimelineParserVersion(PARSER_VERSION)
        }
        val now = System.currentTimeMillis()
        if (!force && now - settings.lastTimelineSync() < 5 * 60_000) return@withLock
        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return@withLock
        val cursor = settings.timelineCursor() ?: (now - 7 * 86_400_000L)
        val raw = mutableListOf<UsageEventParser.RawEvent>()
        val it = usm.queryEvents(cursor, now) ?: return@withLock
        val e = UsageEvents.Event()
        while (it.hasNextEvent()) {
            it.getNextEvent(e)
            raw += UsageEventParser.RawEvent(e.timeStamp, e.eventType, e.packageName, e.className)
        }
        // queryEvents returns nothing without usage access; don't move the cursor then.
        if (raw.isEmpty()) return@withLock
        val result = UsageEventParser.parse(raw, ignoredPackages(), cursor, now)
        val pm = context.packageManager
        val labels = HashMap<String, String>()
        fun label(pkg: String) = labels.getOrPut(pkg) {
            try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (_: PackageManager.NameNotFoundException) { pkg }
        }
        ongoing = result.ongoing?.let { AppSessionEntity(packageName = it.pkg, label = label(it.pkg), startAt = it.start, endAt = it.end) }
        // Skip a session that is already stored with (nearly) the same start, e.g. from an overlapping re-read.
        val fresh = result.sessions.filter { s -> dao.sessionNear(s.pkg, s.start - 2_000, s.start + 2_000) == null }
        dao.insertSessions(fresh.map { s -> AppSessionEntity(packageName = s.pkg, label = label(s.pkg), startAt = s.start, endAt = s.end) })
        dao.insertEvents(result.deviceEvents.map { (at, type) -> DeviceEventEntity(at = at, type = type) })
        settings.setTimelineCursor(result.nextCursor)
        settings.setLastTimelineSync(now)
    }

    /** Launchers and the system UI aren't "using an app". */
    private fun ignoredPackages(): Set<String> {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val launchers = context.packageManager.queryIntentActivities(home, PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName }
        return (launchers + "com.android.systemui").toSet()
    }

    /**
     * Called once per process start. Any process exits the system recorded since we last looked
     * become gaps: from the moment MollyHub died until now (when it came back).
     */
    suspend fun recordProcessGaps() = lock.withLock {
        val now = System.currentTimeMillis()
        val last = settings.lastExitHandled()
        settings.setLastExitHandled(now)
        if (last == null) return@withLock // first run ever: nothing to compare against
        val am = context.getSystemService(ActivityManager::class.java) ?: return@withLock
        val exits = am.getHistoricalProcessExitReasons(context.packageName, 0, 16)
            .filter { it.timestamp > last && it.processName == context.packageName }
        val latest = exits.maxByOrNull { it.timestamp } ?: return@withLock
        if (now - latest.timestamp < 60_000) return@withLock
        dao.insertGap(HubGapEntity(startAt = latest.timestamp, endAt = now, reason = describe(latest.reason)))
    }

    suspend fun listenerDisconnected() = settings.setListenerDownAt(System.currentTimeMillis())

    suspend fun listenerConnected() {
        val down = settings.listenerDownAt() ?: return
        settings.setListenerDownAt(null)
        val now = System.currentTimeMillis()
        if (now - down >= 60_000) dao.insertGap(HubGapEntity(startAt = down, endAt = now, reason = "通知監聽被系統中斷"))
    }

    private fun describe(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_LOW_MEMORY -> "記憶體不足，被系統關閉"
        ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> "被手動停止"
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> "MollyHub 當機"
        ApplicationExitInfo.REASON_ANR -> "MollyHub 沒有回應"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "權限變更"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "App 更新"
        ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "被系統終止"
        ApplicationExitInfo.REASON_EXIT_SELF -> "自行結束"
        else -> "原因不明"
    }
}
