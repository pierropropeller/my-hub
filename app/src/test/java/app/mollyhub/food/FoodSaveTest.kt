package app.mollyhub.food

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class FoodSaveTest {
    @Test fun parsesTimes() {
        assertEquals(LocalTime.of(9, 5), FoodTools.parseWhen("9:05")!!.second)
        assertEquals(LocalDate.now(), FoodTools.parseWhen("12:30")!!.first)
        assertEquals(LocalDate.of(2026, 12, 13) to LocalTime.of(19, 30), FoodTools.parseWhen("2026-12-13 19:30"))
        assertEquals(LocalDate.of(2026, 12, 13) to LocalTime.of(19, 30), FoodTools.parseWhen("2026-12-13T19:30:00"))
        assertEquals(LocalDate.of(2026, 12, 13) to null, FoodTools.parseWhen("2026-12-13"))
        assertNull(FoodTools.parseWhen("昨晚"))
    }

    @Test fun slots() {
        assertEquals("下午茶", FoodTools.slotOf("茶", null))
        assertEquals("早餐", FoodTools.slotOf("早", null))
        assertEquals("晚餐", FoodTools.slotOf("晚餐", null))
        assertEquals("午餐", FoodTools.slotOf("", LocalTime.of(13, 0)))
        assertEquals("宵夜", FoodTools.slotOf("", LocalTime.of(23, 30)))
        assertNull(FoodTools.slotOf("brunch", null))
    }

    @Test fun matching() {
        assertEquals(FoodRepository.norm("Ｃｏｋｅ Zero"), FoodRepository.norm("coke zero"))
        val close = FoodTools.close("雞胸", listOf("雞胸肉", "牛肉", "沙律"))
        assertTrue("雞胸肉" in close && "沙律" !in close)
    }
}
