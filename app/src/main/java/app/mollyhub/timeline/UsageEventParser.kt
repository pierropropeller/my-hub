package app.mollyhub.timeline

/**
 * Turns the raw UsageStats event stream into foreground sessions and device events.
 * Pure Kotlin so it can be unit-tested; Android event-type numbers are passed in as-is.
 */
object UsageEventParser {
    // android.app.usage.UsageEvents.Event constants
    const val ACTIVITY_RESUMED = 1
    const val ACTIVITY_PAUSED = 2
    const val SCREEN_NON_INTERACTIVE = 16
    const val KEYGUARD_SHOWN = 17
    const val KEYGUARD_HIDDEN = 18
    const val ACTIVITY_STOPPED = 23
    const val DEVICE_SHUTDOWN = 26
    const val DEVICE_STARTUP = 27

    data class RawEvent(val time: Long, val type: Int, val pkg: String?)
    data class Session(val pkg: String, val start: Long, val end: Long)
    data class Result(
        val sessions: List<Session>,
        val deviceEvents: List<Pair<Long, String>>,
        /** Where the next sync should start reading from (start of the still-open session, if any). */
        val nextCursor: Long,
    )

    /** Same app resumed again within this long (e.g. switching activities inside it) counts as one session. */
    private const val MERGE_GAP_MS = 2_000L
    private const val MIN_SESSION_MS = 1_000L

    fun parse(events: List<RawEvent>, ignore: Set<String>, cursor: Long, now: Long): Result {
        val sessions = mutableListOf<Session>()
        val device = mutableListOf<Pair<Long, String>>()
        var openPkg: String? = null
        var openStart = 0L

        fun close(at: Long) {
            val pkg = openPkg ?: return
            openPkg = null
            if (at - openStart < MIN_SESSION_MS) return
            val last = sessions.lastOrNull()
            if (last != null && last.pkg == pkg && openStart - last.end <= MERGE_GAP_MS) {
                sessions[sessions.size - 1] = last.copy(end = at)
            } else {
                sessions += Session(pkg, openStart, at)
            }
        }

        for (e in events.sortedBy { it.time }) {
            when (e.type) {
                ACTIVITY_RESUMED -> {
                    val pkg = e.pkg ?: continue
                    if (pkg == openPkg) continue
                    close(e.time)
                    if (pkg !in ignore) { openPkg = pkg; openStart = e.time }
                }
                ACTIVITY_PAUSED, ACTIVITY_STOPPED -> if (e.pkg != null && e.pkg == openPkg) close(e.time)
                SCREEN_NON_INTERACTIVE -> close(e.time)
                KEYGUARD_SHOWN -> { close(e.time); device += e.time to DeviceEventType.LOCK }
                KEYGUARD_HIDDEN -> device += e.time to DeviceEventType.UNLOCK
                DEVICE_SHUTDOWN -> { close(e.time); device += e.time to DeviceEventType.SHUTDOWN }
                DEVICE_STARTUP -> device += e.time to DeviceEventType.STARTUP
            }
        }
        val next = if (openPkg != null) openStart else (events.maxOfOrNull { it.time }?.plus(1) ?: cursor)
        return Result(sessions, device, minOf(next, now))
    }
}
