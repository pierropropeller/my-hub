package app.mollyhub.timeline

/**
 * Turns the raw UsageStats event stream into foreground sessions and device events.
 * Pure Kotlin so it can be unit-tested; Android event-type numbers are passed in as-is.
 *
 * Model: an app is "up" while any of its activities is resumed. The foreground app is the most
 * recently resumed app that is still up, but only while the screen is on and unlocked —
 * apps that resume behind the lock screen (e.g. when a notification wakes the screen) don't count.
 * A transparent overlay activity (like Autosign) closing hands the foreground back to the app below.
 *
 * Some phones (bedtime mode, some OEM builds) don't log screen-off at all, so an app left open
 * when the phone goes to sleep would "run" until it is next touched. If nothing that needs a
 * person (activity change, interaction, screen or lock change) happens for [IDLE_MS], the
 * session is cut [IDLE_TAIL_MS] after the last such sign of life.
 */
object UsageEventParser {
    // android.app.usage.UsageEvents.Event constants
    const val ACTIVITY_RESUMED = 1
    const val ACTIVITY_PAUSED = 2
    const val USER_INTERACTION = 7
    const val SCREEN_INTERACTIVE = 15
    const val SCREEN_NON_INTERACTIVE = 16
    const val KEYGUARD_SHOWN = 17
    const val KEYGUARD_HIDDEN = 18
    const val ACTIVITY_STOPPED = 23
    const val DEVICE_SHUTDOWN = 26
    const val DEVICE_STARTUP = 27

    data class RawEvent(val time: Long, val type: Int, val pkg: String?, val cls: String? = null)
    data class Session(val pkg: String, val start: Long, val end: Long)
    data class Result(
        val sessions: List<Session>,
        val deviceEvents: List<Pair<Long, String>>,
        /** Where the next sync should start reading from. */
        val nextCursor: Long,
        /** The app in front right now (not stored; it isn't finished). */
        val ongoing: Session? = null,
    )

    /** A lock followed by an unlock this quickly is the same wake-up logged twice, not a real unlock. */
    private const val LOCK_BLIP_MS = 2_000L
    /** Same app back in front within this long counts as one session. */
    private const val MERGE_GAP_MS = 2_000L
    private const val MIN_SESSION_MS = 1_000L
    const val IDLE_MS = 45 * 60_000L
    const val IDLE_TAIL_MS = 60_000L
    private val SIGNS_OF_LIFE = setOf(
        ACTIVITY_RESUMED, ACTIVITY_PAUSED, USER_INTERACTION, SCREEN_INTERACTIVE, SCREEN_NON_INTERACTIVE,
        KEYGUARD_SHOWN, KEYGUARD_HIDDEN, ACTIVITY_STOPPED, DEVICE_SHUTDOWN, DEVICE_STARTUP,
    )

    fun parse(
        events: List<RawEvent>, ignore: Set<String>, cursor: Long, now: Long,
        idleMs: Long = IDLE_MS, idleTailMs: Long = IDLE_TAIL_MS,
    ): Result {
        val sessions = mutableListOf<Session>()
        val device = mutableListOf<Pair<Long, String>>()

        // pkg -> resumed activity classes; insertion order of `stack` = resume order.
        val resumed = HashMap<String, MutableSet<String>>()
        val stack = ArrayList<String>()
        var screenOff = false
        var locked = false
        var fg: String? = null
        var fgStart = 0L
        // Earliest moment at which nothing is open — a safe restart point for the next sync.
        var quietSince: Long? = cursor
        var lastAlive = cursor

        fun currentForeground(): String? {
            if (screenOff || locked) return null
            for (i in stack.indices.reversed()) {
                val p = stack[i]
                if (resumed[p].isNullOrEmpty()) continue
                return if (p in ignore) null else p
            }
            return null
        }

        fun update(at: Long) {
            val next = currentForeground()
            if (next == fg) return
            fg?.let { pkg ->
                if (at - fgStart >= MIN_SESSION_MS) {
                    val last = sessions.lastOrNull()
                    if (last != null && last.pkg == pkg && fgStart - last.end <= MERGE_GAP_MS) {
                        sessions[sessions.size - 1] = last.copy(end = at)
                    } else {
                        sessions += Session(pkg, fgStart, at)
                    }
                }
            }
            fg = next
            fgStart = at
        }

        for (e in events.sortedBy { it.time }) {
            if (fg != null && e.time - lastAlive > idleMs) {
                // Nobody has touched the phone for a long time: it was asleep without saying so.
                resumed.clear(); stack.clear()
                update(maxOf(fgStart, lastAlive + idleTailMs))
            }
            if (e.type in SIGNS_OF_LIFE) lastAlive = e.time
            when (e.type) {
                ACTIVITY_RESUMED -> {
                    val pkg = e.pkg ?: continue
                    resumed.getOrPut(pkg) { HashSet() } += (e.cls ?: "")
                    stack.remove(pkg); stack += pkg
                }
                ACTIVITY_PAUSED, ACTIVITY_STOPPED -> {
                    val pkg = e.pkg ?: continue
                    val set = resumed[pkg] ?: continue
                    if (e.cls == null) set.clear() else set -= e.cls
                    if (set.isEmpty()) { resumed.remove(pkg); stack.remove(pkg) }
                }
                SCREEN_NON_INTERACTIVE -> {
                    // Everything pauses when the screen goes off; drop any activity whose pause
                    // event got lost so it can't leak into the next unlock.
                    screenOff = true; resumed.clear(); stack.clear()
                }
                SCREEN_INTERACTIVE -> screenOff = false
                KEYGUARD_SHOWN -> {
                    if (device.lastOrNull()?.second != DeviceEventType.LOCK) device += e.time to DeviceEventType.LOCK
                    locked = true
                }
                KEYGUARD_HIDDEN -> {
                    val prev = device.lastOrNull()
                    when {
                        prev?.second == DeviceEventType.UNLOCK -> {}
                        prev?.second == DeviceEventType.LOCK && e.time - prev.first <= LOCK_BLIP_MS -> device.removeAt(device.size - 1)
                        else -> device += e.time to DeviceEventType.UNLOCK
                    }
                    locked = false
                }
                DEVICE_SHUTDOWN -> {
                    screenOff = true; resumed.clear(); stack.clear()
                    device += e.time to DeviceEventType.SHUTDOWN
                }
                DEVICE_STARTUP -> {
                    resumed.clear(); stack.clear()
                    device += e.time to DeviceEventType.STARTUP
                }
                else -> continue
            }
            update(e.time)
            // Restart point: the screen just went off / got locked and nothing is open. Re-reading
            // from this event (inclusive) rebuilds the locked state correctly.
            if (fg == null && (e.type == KEYGUARD_SHOWN || e.type == SCREEN_NON_INTERACTIVE)) quietSince = e.time
        }
        // Never write the in-progress session; re-read from the last lock/screen-off next time.
        val next = when {
            fg != null || screenOff || locked -> quietSince ?: cursor
            else -> events.maxOfOrNull { it.time }?.plus(1) ?: cursor
        }
        val ongoing = fg?.takeIf { now - lastAlive <= idleMs }?.let { Session(it, fgStart, now) }
        return Result(sessions, device, minOf(next, now), ongoing)
    }
}
