package app.mollyhub

import app.mollyhub.timeline.DeviceEventType
import app.mollyhub.timeline.UsageEventParser
import app.mollyhub.timeline.UsageEventParser.RawEvent
import app.mollyhub.timeline.UsageEventParser.Session
import org.junit.Assert.assertEquals
import org.junit.Test

class UsageEventParserTest {
    private val R = UsageEventParser.ACTIVITY_RESUMED
    private val P = UsageEventParser.ACTIVITY_PAUSED

    @Test fun switchingAppsMakesSessions() {
        val ev = listOf(
            RawEvent(1_000, UsageEventParser.KEYGUARD_HIDDEN, null),
            RawEvent(2_000, R, "wa"), RawEvent(60_000, P, "wa"),
            RawEvent(60_500, R, "launcher"), RawEvent(61_000, P, "launcher"),
            RawEvent(61_500, R, "yt"), RawEvent(200_000, UsageEventParser.KEYGUARD_SHOWN, null),
        )
        val r = UsageEventParser.parse(ev, setOf("launcher"), 0, 300_000)
        assertEquals(listOf(Session("wa", 2_000, 60_000), Session("yt", 61_500, 200_000)), r.sessions)
        assertEquals(listOf(1_000L to DeviceEventType.UNLOCK, 200_000L to DeviceEventType.LOCK), r.deviceEvents)
        assertEquals(200_001L, r.nextCursor)
    }

    @Test fun activityHopsInsideOneAppMerge() {
        val ev = listOf(
            RawEvent(0, R, "wa"), RawEvent(10_000, P, "wa"),
            RawEvent(10_500, R, "wa"), RawEvent(30_000, P, "wa"),
        )
        val r = UsageEventParser.parse(ev, emptySet(), 0, 40_000)
        assertEquals(listOf(Session("wa", 0, 30_000)), r.sessions)
    }

    @Test fun openSessionIsNotStoredAndCursorStaysAtItsStart() {
        val ev = listOf(RawEvent(5_000, R, "wa"), RawEvent(9_000, P, "wa"), RawEvent(10_000, R, "yt"))
        val r = UsageEventParser.parse(ev, emptySet(), 0, 50_000)
        assertEquals(listOf(Session("wa", 5_000, 9_000)), r.sessions)
        assertEquals(10_000L, r.nextCursor)
    }

    @Test fun screenOffClosesAndBlipsAreDropped() {
        val ev = listOf(
            RawEvent(0, R, "a"), RawEvent(500, P, "a"), // < 1s, dropped
            RawEvent(1_000, R, "b"), RawEvent(5_000, UsageEventParser.SCREEN_NON_INTERACTIVE, null),
        )
        val r = UsageEventParser.parse(ev, emptySet(), 0, 10_000)
        assertEquals(listOf(Session("b", 1_000, 5_000)), r.sessions)
    }
}
