package app.mollyhub

import app.mollyhub.usage.AiUsage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AiUsageTest {
    @Test fun parsesClaudeUsage() {
        val u = AiUsage.parseClaude(JSONObject("""{"five_hour":{"utilization":41.6,"resets_at":"2026-12-10T08:40:00.123456+00:00"},"seven_day":{"utilization":18.0,"resets_at":null},"seven_day_opus":null}"""))
        assertEquals(42, u.fiveHour!!.pct)
        assertEquals(java.time.Instant.parse("2026-12-10T08:40:00.123456Z"), u.fiveHour!!.resetsAt)
        assertEquals(18, u.week!!.pct)
        assertNull(u.week!!.resetsAt)
    }

    @Test fun missingWindowsAreNull() {
        val u = AiUsage.parseClaude(JSONObject("""{"five_hour":null}"""))
        assertNull(u.fiveHour); assertNull(u.week)
    }
}

class AiUsageGrokTest {
    @Test fun parsesGrokAndFormats() {
        val g = AiUsage.parseGrok(JSONObject("""{"currentPeriodStart":"2026-12-05T16:20:44.098Z","nextResetTimestampUtc":"2026-12-12T16:20:44.098Z","usagePercent":100}"""))!!
        assertEquals(100, g.pct)
        val hk = java.time.ZoneId.of("Asia/Hong_Kong")
        val today = java.time.LocalDate.of(2026, 12, 10)
        assertEquals("12/13 週日 00:20", AiUsage.whenLabel(g.resetsAt!!, hk, today, true))
        assertEquals("17:59", AiUsage.whenLabel(java.time.Instant.parse("2026-12-10T09:59:59Z"), hk, today, true))
        assertEquals("12/15 週二", AiUsage.whenLabel(java.time.Instant.parse("2026-12-15T05:59:59Z"), hk, today, false))
        assertNull(AiUsage.parseGrok(JSONObject("{}")))
    }
}
