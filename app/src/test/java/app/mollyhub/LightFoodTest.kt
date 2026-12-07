package app.mollyhub

import app.mollyhub.food.FoodItemEntity
import app.mollyhub.food.FoodMealEntity
import app.mollyhub.food.FoodRepository
import app.mollyhub.food.FoodSlots
import app.mollyhub.food.MealView
import app.mollyhub.food.healthCounts
import app.mollyhub.ledger.Intraday
import app.mollyhub.ledger.Market
import app.mollyhub.ledger.Ticker
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class LightFoodTest {
    private val day = LocalDate.of(2026, 12, 4)

    private fun chart(points: List<Pair<Long, Double?>>) = JSONObject().put("chart", JSONObject().put("result", org.json.JSONArray().put(
        JSONObject().put("meta", JSONObject().put("chartPreviousClose", 121.04).put("fiftyTwoWeekHigh", 128.27).put("fiftyTwoWeekLow", 73.85))
            .put("timestamp", org.json.JSONArray(points.map { it.first / 1000 }))
            .put("indicators", JSONObject().put("quote", org.json.JSONArray().put(JSONObject().put("close",
                org.json.JSONArray().apply { points.forEach { put(it.second ?: JSONObject.NULL) } }))))
    ))).toString()

    @Test fun intradayKeepsSessionOnlyAndKnowsWhenDone() {
        val (open, close) = Market.session(day)
        val body = chart(listOf(open - 300_000L to 1.0, open to 122.0, open + 300_000L to null, open + 600_000L to 125.04, close + 300_000L to 9.0))
        val d = Ticker.parseIntraday(body, day, now = close + 3600_000L)
        assertEquals(2, d.points.size)
        assertEquals(125.04, d.last!!, 0.001)
        assertTrue(d.complete)
        assertEquals(4.0, d.change!!.first, 0.001)
        assertEquals(128.27, d.high52!!, 0.001)
        val live = Ticker.parseIntraday(body, day, now = open + 700_000L)
        assertFalse(live.complete)
        val back = Intraday.fromJson(d.toJson())
        assertEquals(d.points, back.points)
        assertEquals(d.prevClose, back.prevClose)
    }

    @Test fun sessionIsNewYorkTime() {
        val (open, _) = Market.session(day)
        val hk = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(open), ZoneId.of("Asia/Hong_Kong"))
        assertEquals(22, hk.hour) // December: ET = UTC-5 → 22:30 HKT
        assertEquals(30, hk.minute)
    }

    @Test fun nextOpenSkipsWeekend() {
        val sat = LocalDate.of(2026, 12, 5)
        val next = Market.nextOpen(sat, Market.session(day).second)
        assertEquals(Market.session(LocalDate.of(2026, 12, 7)).first, next)
    }

    @Test fun notionPropertyText() {
        assertEquals("午餐", FoodRepository.text(JSONObject("""{"type":"select","select":{"name":"午餐"}}""")))
        assertEquals("海南雞飯", FoodRepository.text(JSONObject("""{"type":"title","title":[{"plain_text":"海南"},{"plain_text":"雞飯"}]}""")))
        assertEquals("健康", FoodRepository.text(JSONObject("""{"type":"formula","formula":{"type":"string","string":"健康"}}""")))
        assertEquals("肉食、點心", FoodRepository.text(JSONObject("""{"type":"multi_select","multi_select":[{"name":"肉食"},{"name":"點心"}]}""")))
        assertNull(FoodRepository.text(JSONObject("""{"type":"select","select":null}""")))
    }

    @Test fun healthAndSlots() {
        val m = FoodMealEntity(notionId = "a", epochDay = 0, slot = "午餐", how = null, title = "")
        val v = MealView(m, listOf(FoodItemEntity("1", "雞飯", "肉食", "健康"), FoodItemEntity("2", "蛋撻", "點心", "垃圾"), FoodItemEntity("3", "菜", "膳食纖維", "健康")), emptyList())
        assertEquals(2 to 1, healthCounts(listOf(v)))
        assertTrue(FoodSlots.rank("早餐") < FoodSlots.rank("宵夜"))
        assertFalse("宵夜" in FoodSlots.ALWAYS)
        assertEquals(listOf("早餐", "午餐", "下午茶", "晚餐"), FoodSlots.visible(listOf("晚餐", "下午茶")))
        assertEquals(listOf("早餐", "午餐", "晚餐", "宵夜"), FoodSlots.visible(listOf("宵夜")))
    }
}
