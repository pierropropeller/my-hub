package app.mollyhub

import app.mollyhub.remind.PlaceRemind
import app.mollyhub.remind.PlaceRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

class PlaceRemindTest {
    @Test fun fillsTokens() {
        val vars = mapOf("電量" to "24", "地點" to "公司", "活動" to "飲茶", "時間" to "11:30")
        assertEquals("電量 24%，記得充電", PlaceRemind.fill("電量 {電量}%，記得充電", vars))
        assertEquals("飲茶 11:30 開始", PlaceRemind.fill("{活動} {時間} 開始", vars))
        assertEquals("你在公司", PlaceRemind.fill("你在{地點}", vars))
    }

    @Test fun timeWindowCrossesMidnight() {
        assertTrue(PlaceRemind.inWindow(LocalTime.of(23, 30), "23:00", "03:00"))
        assertTrue(PlaceRemind.inWindow(LocalTime.of(1, 0), "23:00", "03:00"))
        assertFalse(PlaceRemind.inWindow(LocalTime.of(12, 0), "23:00", "03:00"))
        assertTrue(PlaceRemind.inWindow(LocalTime.of(7, 59), "00:00", "08:00"))
        assertFalse(PlaceRemind.inWindow(LocalTime.of(8, 0), "00:00", "08:00"))
    }

    @Test fun ruleRoundTrips() {
        val r = PlaceRule("a1", name = "家 · 出門前充電", ssids = listOf("Home-Molly"), stayMin = 0, battBelow = 60, notCharging = true,
            calHours = 2, calendars = setOf(3L, 5L), timeFrom = "23:00", timeTo = "03:00", days = setOf(1, 2, 3), title = "{活動}", body = "b",
            repeat = PlaceRule.REPEAT_DAILY)
        assertEquals(r, PlaceRule.from(r.toJson()))
        val bare = PlaceRule("b2")
        assertEquals(bare, PlaceRule.from(bare.toJson()))
    }

    @Test fun templatesNeedAPlace() {
        PlaceRemind.TEMPLATES.forEach { assertFalse(it.make("x").hasPlace) }
    }
}
