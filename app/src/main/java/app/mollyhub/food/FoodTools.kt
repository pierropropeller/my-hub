package app.mollyhub.food

import app.mollyhub.AppContainer
import app.mollyhub.mcp.Tool
import app.mollyhub.mcp.ToolResult
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import kotlinx.coroutines.flow.first

/** MCP tools for the 飲食 part of 流水賬 (Notion Food Log). */
class FoodTools(private val c: AppContainer, private val schema: (Array<out Pair<String, JSONObject>>, List<String>) -> JSONObject) {
    private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun arr(desc: String) = JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")).put("description", desc)

    private fun mealJson(m: MealView) = JSONObject().put("date", LocalDate.ofEpochDay(m.meal.epochDay).toString())
        .put("meal", m.meal.slot ?: JSONObject.NULL).put("how", m.meal.how ?: JSONObject.NULL).put("title", m.meal.title)
        .put("foods", JSONArray().apply { m.foods.forEach { put(JSONObject().put("name", it.name).put("type", it.type ?: JSONObject.NULL).put("camp", it.camp ?: JSONObject.NULL)) } })
        .put("with", JSONArray(m.people.map { it.name }))
        .put("notion_id", m.meal.notionId ?: JSONObject.NULL)

    val tools = listOf(
        Tool("food_log_days", "Read the food log",
            "飲食記錄（Notion Food Log 的手機副本）：from–to 每天吃了甚麼，每樣食物的類型和健康／垃圾，和誰一起吃。先從 Notion 拉一次最新。",
            schema(arrayOf("from" to str("開始日期 YYYY-MM-DD，預設今日"), "to" to str("結束日期（含），預設同 from")), emptyList())) { a ->
            runCatching { c.food.pull(days = 60) }
            val from = a.optString("from").takeIf { it.isNotBlank() }?.let(LocalDate::parse) ?: LocalDate.now()
            val to = a.optString("to").takeIf { it.isNotBlank() }?.let(LocalDate::parse) ?: from
            val days = c.food.observeDays(from, to.plusDays(1)).first()
            ToolResult.json(JSONObject().put("days", JSONArray().apply {
                days.toSortedMap().forEach { (d, l) ->
                    val (h, j) = healthCounts(l)
                    put(JSONObject().put("date", d.toString()).put("healthy", h).put("junk", j)
                        .put("meals", JSONArray().apply { l.sortedBy { FoodSlots.rank(it.meal.slot) }.forEach { put(mealJson(it)) } }))
                }
            }).put("error", c.food.status.value ?: JSONObject.NULL))
        },
        Tool("food_log_add", "Add a meal to the food log",
            "在 Notion Food Log 加一餐（再同步回手機）。foods 用 Food List 的名字；新名字會加進 Food List（類型和陣營請老大之後在 Notion 補）。with 只配對 Food Contact 已有的人。",
            schema(arrayOf(
                "date" to str("日期 YYYY-MM-DD，預設今日"),
                "meal" to str("早餐／午餐／下午茶／晚餐／宵夜"),
                "how" to str("自煮／外賣／堂食，可留空"),
                "foods" to arr("食物名字"),
                "with" to arr("一起吃的人（Food Contact 的名字），可留空"),
                "title" to str("標題，預設用食物名字"),
            ), listOf("meal", "foods"))) { a ->
            val slot = a.getString("meal")
            if (slot !in FoodSlots.ORDER) return@Tool ToolResult.error("meal 要是 ${FoodSlots.ORDER.joinToString("／")} 其中之一")
            val list = { k: String -> a.optJSONArray(k)?.let { j -> List(j.length()) { j.getString(it) } }.orEmpty() }
            runCatching {
                c.food.add(a.optString("date").takeIf { it.isNotBlank() }?.let(LocalDate::parse) ?: LocalDate.now(), slot,
                    a.optString("how").takeIf { it.isNotBlank() }, list("foods"), list("with"), a.optString("title").takeIf { it.isNotBlank() })
            }.fold({ ToolResult.json(JSONObject().put("ok", true).put("notion_id", it.notionId)) }, { ToolResult.error(it.message ?: "失敗") })
        },
    )
}
