package app.mollyhub.food

import app.mollyhub.AppContainer
import app.mollyhub.mcp.Tool
import app.mollyhub.mcp.ToolResult
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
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
        Tool("food_log_save", "Save a meal (phone first, then Notion)",
            "記一餐（首選，比 food_log_add 省）：先存手機，再自動同步到 Notion Food Log。foods／with 要用 Food List／Food Contact 的名字；" +
                "有對不上的名字時甚麼都不會存，會回傳 unknown、相近的名字和整份清單，請用清單裡的名字重試。清單裡真的沒有的，先問老大要不要加，" +
                "老大同意後把那些名字放進 add_new 再叫一次（類型和陣營老大之後在 Notion 補）。",
            schema(arrayOf(
                "foods" to arr("吃了甚麼（Food List 的名字）"),
                "meal" to str("早／午／茶／晚／宵（或 早餐／午餐／下午茶／晚餐／宵夜）；不給就按 time 推算"),
                "how" to str("自煮／外賣／堂食，可留空"),
                "time" to str("幾點吃：HH:mm（今日）或 YYYY-MM-DD HH:mm 或 YYYY-MM-DD；預設現在"),
                "with" to arr("一起吃的人（Food Contact 的名字），可留空"),
                "add_new" to arr("老大已同意新增的名字（食物或人）"),
                "title" to str("標題，預設用食物名字"),
            ), listOf("foods"))) { a ->
            val list = { k: String -> a.optJSONArray(k)?.let { j -> List(j.length()) { j.optString(it).trim() } }.orEmpty().filter { it.isNotEmpty() } }
            val foods = list("foods")
            if (foods.isEmpty()) return@Tool ToolResult.error("foods 不能空")
            val (date, time) = parseWhen(a.optString("time").trim())
                ?: return@Tool ToolResult.error("time 看不懂：用 HH:mm、YYYY-MM-DD HH:mm 或 YYYY-MM-DD")
            val slot = slotOf(a.optString("meal").trim(), time)
                ?: return@Tool ToolResult.error("meal 要是 早／午／茶／晚／宵")
            val how = a.optString("how").trim().ifEmpty { null }?.let { HOW[it] ?: it }
            val r = runCatching { c.food.save(date, time?.toString(), slot, how, foods, list("with"), list("add_new"), a.optString("title").trim().ifEmpty { null }) }
                .getOrElse { return@Tool ToolResult.error(it.message ?: "失敗") }
            val meal = r.meal ?: return@Tool ToolResult.json(mismatch(r))
            // Push to Notion now; if Notion is down or not set up, the meal stays on the phone and goes up on the next sync.
            val notion: Any = if (!c.food.configured()) "未設定飲食資料庫，只存在手機" else
                runCatching { c.food.pull(days = 7) }.exceptionOrNull()?.message?.let { "稍後再同步：$it" }
                    ?: c.food.status.value ?: true
            val names = c.food.dao.items().associateBy { it.notionId }
            val who = c.food.dao.contacts().associateBy { it.notionId }
            val synced = c.food.dao.byId(meal.id) ?: meal
            val said = buildString {
                append(date).append(' ').append(slot)
                time?.let { append(' ').append(it) }
                how?.let { append(' ').append(it) }
                append("｜").append(ids(synced.foodsJson).joinToString("、") { names[it]?.name ?: "?" })
                ids(synced.peopleJson).takeIf { it.isNotEmpty() }?.let { l -> append("｜同 ").append(l.joinToString("、") { who[it]?.name ?: "?" }) }
            }
            ToolResult.json(JSONObject().put("ok", true).put("saved", said).put("notion", notion))
        },
        Tool("food_log_add", "Add a meal to the food log",
            "（舊方法，記一餐請優先用 food_log_save）在 Notion Food Log 加一餐（再同步回手機）。foods 用 Food List 的名字；新名字會加進 Food List（類型和陣營請老大之後在 Notion 補）。with 只配對 Food Contact 已有的人。",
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
    /** Nothing saved: say which names were off, what they might mean, and the whole list to pick from. */
    private suspend fun mismatch(r: FoodRepository.SaveResult): JSONObject {
        val o = JSONObject().put("ok", false).put("saved", false)
            .put("hint", "沒有存。請改用清單裡的名字重試；清單真的沒有的，先問老大要不要加，同意後放進 add_new 再叫一次。")
        if (r.unknownFoods.isNotEmpty()) {
            val items = c.food.dao.items()
            o.put("unknown_foods", JSONArray(r.unknownFoods))
            o.put("close", JSONObject().apply { r.unknownFoods.forEach { n -> put(n, JSONArray(close(n, items.map { it.name }))) } })
            o.put("food_list", JSONObject().apply {
                items.groupBy { it.type ?: "未分類" }.toSortedMap().forEach { (t, l) -> put(t, JSONArray(l.map { it.name }.sorted())) }
            })
        }
        if (r.unknownPeople.isNotEmpty()) {
            val people = c.food.dao.contacts().map { it.name }
            o.put("unknown_people", JSONArray(r.unknownPeople))
            o.put("close_people", JSONObject().apply { r.unknownPeople.forEach { n -> put(n, JSONArray(close(n, people))) } })
            o.put("contacts", JSONArray(people.sorted()))
        }
        return o
    }

    companion object {
        private val HOW = mapOf("外卖" to "外賣", "自己煮" to "自煮", "煮" to "自煮", "外帶" to "外賣", "堂吃" to "堂食", "出去吃" to "堂食")
        private val SLOT = mapOf("早" to "早餐", "午" to "午餐", "茶" to "下午茶", "晚" to "晚餐", "宵" to "宵夜", "早飯" to "早餐", "午飯" to "午餐", "晚飯" to "晚餐")
        private val HM = Regex("\\d{1,2}:\\d{2}")
        private val YMD = Regex("\\d{4}-\\d{2}-\\d{2}")

        private fun hm(s: String) = LocalTime.parse(s.trim().take(5).let { if (it.indexOf(':') == 1) "0$it" else it }.take(5))

        /** Empty → now (date + time). */
        fun parseWhen(s: String): Pair<LocalDate, LocalTime?>? {
            if (s.isEmpty()) return LocalDateTime.now().let { it.toLocalDate() to it.toLocalTime().withSecond(0).withNano(0) }
            val t = s.replace('T', ' ').replace('：', ':').trim()
            return runCatching {
                when {
                    HM.matches(t) -> LocalDate.now() to hm(t)
                    YMD.matches(t) -> LocalDate.parse(t) to null
                    else -> t.split(' ', limit = 2).let { (d, h) -> LocalDate.parse(d) to hm(h) }
                }
            }.getOrNull()
        }

        /** 早／午／茶／晚／宵 or a full slot name; empty → guessed from the time (or now). */
        fun slotOf(s: String, time: LocalTime?): String? {
            if (s.isNotEmpty()) return s.takeIf { it in FoodSlots.ORDER } ?: SLOT[s] ?: SLOT[s.take(1)]
            val m = (time ?: LocalTime.now()).let { it.hour * 60 + it.minute }
            return when {
                m < 4 * 60 -> "宵夜"
                m < 11 * 60 -> "早餐"
                m < 15 * 60 -> "午餐"
                m < 17 * 60 + 30 -> "下午茶"
                m < 22 * 60 -> "晚餐"
                else -> "宵夜"
            }
        }

        /** Up to 5 list names that look like [n]: one contains the other, or they share most characters. */
        fun close(n: String, names: List<String>): List<String> {
            val k = FoodRepository.norm(n)
            if (k.isEmpty()) return emptyList()
            return names.map { it to FoodRepository.norm(it) }.mapNotNull { (name, m) ->
                val score = when {
                    m.isEmpty() -> 0.0
                    m.contains(k) || k.contains(m) -> 2.0
                    else -> k.toSet().intersect(m.toSet()).size.toDouble() / maxOf(k.toSet().size, m.toSet().size)
                }
                if (score >= 0.5) name to score else null
            }.sortedByDescending { it.second }.take(5).map { it.first }
        }
    }
}
