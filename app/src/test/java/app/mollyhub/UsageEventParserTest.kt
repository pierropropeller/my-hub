package app.mollyhub

import app.mollyhub.timeline.AppSessionEntity
import app.mollyhub.timeline.DeviceEventType
import app.mollyhub.timeline.UsageEventParser
import app.mollyhub.timeline.UsageEventParser.RawEvent
import app.mollyhub.timeline.UsageEventParser.Session
import app.mollyhub.ui.timeline.TimelineRow
import app.mollyhub.ui.timeline.compact
import org.junit.Assert.assertEquals
import org.junit.Test

class UsageEventParserTest {
    private val R = UsageEventParser.ACTIVITY_RESUMED
    private val P = UsageEventParser.ACTIVITY_PAUSED
    private val LOCK = UsageEventParser.KEYGUARD_SHOWN
    private val UNLOCK = UsageEventParser.KEYGUARD_HIDDEN
    private val OFF = UsageEventParser.SCREEN_NON_INTERACTIVE
    private val ON = UsageEventParser.SCREEN_INTERACTIVE

    private fun parse(vararg ev: RawEvent, ignore: Set<String> = emptySet(), now: Long = 10_000_000) =
        UsageEventParser.parse(ev.toList(), ignore, 0, now)

    @Test fun switchingAppsMakesSessions() {
        val r = parse(
            RawEvent(1_000, UNLOCK, null),
            RawEvent(2_000, R, "wa", "A"), RawEvent(60_000, P, "wa", "A"),
            RawEvent(60_500, R, "launcher", "L"), RawEvent(61_000, P, "launcher", "L"),
            RawEvent(61_500, R, "yt", "Y"), RawEvent(200_000, OFF, null), RawEvent(200_100, LOCK, null),
            ignore = setOf("launcher"),
        )
        assertEquals(listOf(Session("wa", 2_000, 60_000), Session("yt", 61_500, 200_000)), r.sessions)
        assertEquals(listOf(1_000L to DeviceEventType.UNLOCK, 200_100L to DeviceEventType.LOCK), r.deviceEvents)
    }

    /** The 18-hour bug: an app resumed behind the lock screen must not count until unlock. */
    @Test fun resumeBehindLockScreenDoesNotCount() {
        val r = parse(
            RawEvent(0, R, "claude", "C"), RawEvent(10_000, OFF, null), RawEvent(10_000, P, "claude", "C"),
            RawEvent(10_100, LOCK, null),
            // notification wakes the screen; Claude resumes under the keyguard and never pauses
            RawEvent(5_000_000, ON, null), RawEvent(5_000_100, R, "claude", "C"),
            RawEvent(5_005_000, OFF, null),
            // much later: user unlocks straight into Claude, which resumes again
            RawEvent(9_000_000, ON, null), RawEvent(9_000_500, UNLOCK, null), RawEvent(9_000_600, R, "claude", "C"),
            RawEvent(9_030_000, P, "claude", "C"), RawEvent(9_030_001, LOCK, null),
        )
        assertEquals(listOf(Session("claude", 0, 10_000), Session("claude", 9_000_600, 9_030_000)), r.sessions)
    }

    @Test fun overlayClosingHandsBackToAppBelow() {
        val r = parse(
            RawEvent(0, R, "tg", "T"),
            RawEvent(10_000, R, "autosign", "Overlay"), // transparent, tg not paused
            RawEvent(15_000, P, "autosign", "Overlay"),
            RawEvent(40_000, P, "tg", "T"),
        )
        assertEquals(listOf(Session("tg", 0, 10_000), Session("autosign", 10_000, 15_000), Session("tg", 15_000, 40_000)), r.sessions)
    }

    @Test fun lostPauseDoesNotLeakPastScreenOff() {
        val r = parse(
            RawEvent(0, R, "claude", "C"), // its pause is never logged
            RawEvent(20_000, R, "tg", "T"), RawEvent(30_000, OFF, null), RawEvent(30_001, LOCK, null),
            RawEvent(100_000, ON, null), RawEvent(100_500, UNLOCK, null),
            RawEvent(101_000, R, "tg", "T"), RawEvent(120_000, P, "tg", "T"), RawEvent(120_001, OFF, null),
        )
        assertEquals(listOf(Session("claude", 0, 20_000), Session("tg", 20_000, 30_000), Session("tg", 101_000, 120_000)), r.sessions)
    }

    @Test fun activityHopsInsideOneAppStayOneSession() {
        val r = parse(
            RawEvent(0, R, "wa", "A"), RawEvent(10_000, R, "wa", "B"), RawEvent(10_001, P, "wa", "A"),
            RawEvent(30_000, P, "wa", "B"),
        )
        assertEquals(listOf(Session("wa", 0, 30_000)), r.sessions)
    }

    @Test fun openSessionIsNotStoredAndCursorGoesBackToLastLock() {
        val r = parse(
            RawEvent(1_000, LOCK, null), RawEvent(2_000, UNLOCK, null),
            RawEvent(5_000, R, "wa", "A"), RawEvent(9_000, P, "wa", "A"), RawEvent(10_000, R, "yt", "Y"),
            now = 50_000,
        )
        assertEquals(listOf(Session("wa", 5_000, 9_000)), r.sessions)
        assertEquals(1_000L, r.nextCursor)
    }

    /** 11/21: Claude resumed 00:54, phone slept without logging screen-off, paused at 12:02. */
    @Test fun sleepWithoutScreenOffIsCutAfterIdle() {
        val min = 60_000L
        val fgs = UsageEventParser.ACTIVITY_PAUSED + 18 // 20 = foreground service stop, not a sign of life
        val r = parse(
            RawEvent(0, R, "claude", "C"), RawEvent(5 * min, UsageEventParser.USER_INTERACTION, "claude"),
            RawEvent(60 * min, fgs, "tasker"), RawEvent(300 * min, fgs, "tasker"),
            RawEvent(668 * min, P, "claude", "C"),
            RawEvent(669 * min, R, "tg", "T"), RawEvent(700 * min, P, "tg", "T"),
            now = 1_000 * min,
        )
        assertEquals(listOf(Session("claude", 0, 6 * min), Session("tg", 669 * min, 700 * min)), r.sessions)
    }

    @Test fun lockBlipIsNotAnUnlock() {
        val r = parse(
            RawEvent(1_000, UNLOCK, null), RawEvent(50_000, LOCK, null), RawEvent(50_400, UNLOCK, null),
            RawEvent(90_000, LOCK, null), RawEvent(90_001, LOCK, null), RawEvent(200_000, UNLOCK, null),
        )
        assertEquals(listOf(1_000L to DeviceEventType.UNLOCK, 90_000L to DeviceEventType.LOCK, 200_000L to DeviceEventType.UNLOCK), r.deviceEvents)
    }

    @Test fun appInFrontIsReportedAsOngoing() {
        val r = parse(RawEvent(5_000, R, "claude", "C"), now = 60_000)
        assertEquals(Session("claude", 5_000, 60_000), r.ongoing)
        assertEquals(emptyList<Session>(), r.sessions)
    }

    @Test fun ocrKeepsTheMoreConfidentLine() {
        val L = app.mollyhub.screenshots.Ocr::OcrLine
        val zh = listOf(L("洛伊可講", 0.9f, 100, 10, 140), L("For yov", 0.4f, 0, 10, 40))
        val ja = listOf(L("For you", 0.8f, 2, 12, 41), L("洛イ可講", 0.5f, 101, 10, 140), L("44%", 0.7f, 0, 900, 30))
        assertEquals(listOf("For you", "44%", "洛伊可講"), app.mollyhub.screenshots.Ocr.merge(zh, ja))
    }

    @Test fun shortBouncesFoldIntoOneRow() {
        fun s(id: Long, pkg: String, a: Long, b: Long) = TimelineRow.Session(AppSessionEntity(id, pkg, pkg, a, b))
        val rows = listOf( // newest first
            s(9, "x", 500_000, 900_000),
            s(5, "tg", 100_000, 105_000), s(4, "auto", 92_000, 99_000), s(3, "tg", 85_000, 91_000),
            s(2, "auto", 80_000, 84_000), s(1, "tg", 10_000, 20_000),
        )
        val out = compact(rows)
        assertEquals(3, out.size)
        assertEquals(4, (out[1] as TimelineRow.Cluster).items.size)
    }
}
