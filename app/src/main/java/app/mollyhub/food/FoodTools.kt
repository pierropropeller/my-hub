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
        .put("notion_id", m.meal.notionId ?: JSONObject.NULL).put("time", m.meal.time ?: JSONObject.NULL)

    private suspend fun save(a: JSONObject): ToolResult {
        fun list(k: String) = a.optJSONArray(k)?.let { j -> List(j.length()) { j.getString(it).trim() } }.orEmpty().filter { it.isNotEmpty() }
        val foods = list("foods")
        val people = list("with")
        if (foods.isEmpty()) return ToolResult.error("foods 不可以空白")

        val raw = a.optString("time").trim()
        val clock = Regex("\\d{1,2}:\\d{2}").find(raw)?.value
        val dateText = Regex("\\d{4}-\\d{2}-\\d{2}").find(raw)?.value
        if (raw.isNotEmpty() && clock == null && dateText == null) return ToolResult.error("看不懂 time")
        val day = dateText?.let { runCatching { LocalDate.parse(it) }.getOrNull() ?: return ToolResult.error("看不懂日期") } ?: LocalDate.now()
        val at = if (clock != null) {
            val (h, m) = clock.split(":").map { it.toInt() }
            if (h > 23 || m > 59) return ToolResult.error("看不懂時間")
            java.time.LocalTime.of(h, m)
        } else if (dateText == null) java.time.LocalTime.now() else null

        val asked = a.optString("meal").trim()
        val slot = when {
            asked in FoodSlots.ORDER -> asked
            asked.isNotEmpty() -> mapOf("早" to "早餐", "午" to "午餐", "茶" to "下午茶", "晚" to "晚餐", "宵" to "宵夜", "早飯" to "早餐", "午飯" to "午餐", "晚飯" to "晚餐")[asked]
                ?: return ToolResult.error("meal 要是 ${FoodSlots.ORDER.joinToString("／")} 其中之一")
            at == null -> return ToolResult.error("只給日期時請同時給 meal")
            at.hour in 4..10 -> "早餐"
            at.hour in 11..14 -> "午餐"
            at.hour in 15..17 -> "下午茶"
            at.hour in 18..21 -> "晚餐"
            else -> "宵夜"
        }
        val howText = a.optString("how").trim()
        val how = mapOf("外卖" to "外賣", "外帶" to "外賣", "自己煮" to "自煮", "煮" to "自煮", "堂吃" to "堂食", "出去吃" to "堂食")[howText] ?: howText.ifEmpty { null }

        if (c.food.dao.items().isEmpty()) runCatching { c.food.pull() }
        val items = c.food.dao.items().associate { it.name.trim().lowercase() to it.notionId }
        val contacts = c.food.dao.contacts().associate { it.name.trim().lowercase() to it.notionId }
        val addNew = list("add_new").map { it.lowercase() }.toSet()
        val unknown = foods.filter { it.lowercase() !in items && it.lowercase() !in addNew } +
            people.filter { it.lowercase() !in contacts && it.lowercase() !in addNew }
        if (unknown.isNotEmpty()) {
            val foodNames = c.food.dao.items().map { it.name }
            val peopleNames = c.food.dao.contacts().map { it.name }
            val similar = (foodNames + peopleNames).filter { n -> unknown.any { u -> n.contains(u, true) || u.contains(n, true) } }
            return ToolResult.json(JSONObject().put("saved", false).put("unknown", JSONArray(unknown)).put("similar", JSONArray(similar))
                .put("food_list", JSONArray(foodNames)).put("contacts", JSONArray(peopleNames)))
        }
        return runCatching {
            val foodIds = foods.map { items[it.lowercase()] ?: c.food.create(it, person = false) }
            val peopleIds = people.map { contacts[it.lowercase()] ?: c.food.create(it, person = true) }
            c.food.saveLocal(FoodMealEntity(
                notionId = null, epochDay = day.toEpochDay(), slot = slot, how = how,
                title = a.optString("title").ifBlank { foods.joinToString("、") },
                foodsJson = JSONArray(foodIds).toString(), peopleJson = JSONArray(peopleIds).toString(),
                editedAt = System.currentTimeMillis(), time = at?.let { "%02d:%02d".format(it.hour, it.minute) },
            ))
        }.fold({ ToolResult.json(JSONObject().put("saved", true).put("meal", it.slot).put("synced", it.notionId != null)) },
            { ToolResult.error(it.message ?: "失敗") })
    }

    val tools = listOf(
        Tool("food_log_days", "Read the food log",
            "飲食記錄（Notion Food Log 的手機副本）：from–to 每天吃了甚麼，每樣食物的類型和健康／垃圾，和誰一起吃。先從 Notion 拉一次最新。",
            schema(arrayOf("from" to str("開始日期 YYYY-MM-DD，預設今日"), "to" to str("結束日期（含），預設同 from")), emptyList())) { a ->
            runCatching { c.food.pushPending() }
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
        Tool("food_log_save", "Save a meal (phone first, then Notion)",
            "記一餐（首選，比 food_log_add 省）：先存手機，再自動同步到 Notion Food Log。foods／with 要用 Food List／Food Contact 的名字；有對不上的名字時甚麼都不會存，會回傳 unknown、相近的名字和整份清單，請用清單裡的名字重試。清單裡真的沒有的，先問老大要不要加，老大同意後把那些名字放進 add_new 再叫一次。",
            schema(arrayOf(
                "foods" to arr("吃了甚麼（Food List 的名字）"),
                "meal" to str("早／午／茶／晚／宵（或全名）；不給就按 time 推算"),
                "how" to str("自煮／外賣／堂食，可留空"),
                "time" to str("HH:mm（今日）或 YYYY-MM-DD HH:mm 或 YYYY-MM-DD；預設現在"),
                "with" to arr("一起吃的人（Food Contact 的名字），可留空"),
                "add_new" to arr("老大已同意新增的名字（食物或人）"),
                "title" to str("標題，預設用食物名字"),
            ), listOf("foods"))) { a -> save(a) },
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
