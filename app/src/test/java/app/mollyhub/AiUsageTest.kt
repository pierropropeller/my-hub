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
