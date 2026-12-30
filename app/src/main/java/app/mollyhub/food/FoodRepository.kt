package app.mollyhub.food

import android.content.Context
import app.mollyhub.data.ConfigStore
import app.mollyhub.data.MollyDb
import app.mollyhub.notion.NotionClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * 飲食 in 流水賬. The Notion Food Log is where meals live (老大 and 管家 already write there); the phone
 * pulls a copy, with the Food List (類型, 陣營) and Food Contact rows its relations point to.
 * New meals from MCP are written to Notion first and then pulled, so there is only ever one original.
 */
class FoodRepository(private val context: Context, private val db: MollyDb, private val config: ConfigStore) {
    val dao: FoodDao get() = db.food()
    private val mutex = Mutex()
    private val prefs get() = context.getSharedPreferences("food", Context.MODE_PRIVATE)
    private val _status = MutableStateFlow<String?>(null)
    /** Last pull error, or null. */
    val status = _status.asStateFlow()

    fun observeDays(from: LocalDate, toExclusive: LocalDate): Flow<Map<LocalDate, List<MealView>>> =
        combine(dao.observeRange(from.toEpochDay(), toExclusive.toEpochDay()), dao.observeItems(), dao.observeContacts()) { meals, items, people ->
            val byItem = items.associateBy { it.notionId }
            val byPerson = people.associateBy { it.notionId }
            meals.map { m -> MealView(m, ids(m.foodsJson).mapNotNull { byItem[it] }, ids(m.peopleJson).mapNotNull { byPerson[it] }) }
                .groupBy { LocalDate.ofEpochDay(it.meal.epochDay) }
        }

    suspend fun configured(): Boolean = config.notionNow().let { it.token.isNotBlank() && NotionClient.parseId(it.foodDb) != null }

    /** Pulls when the last pull is older than [maxAgeMs]. Never throws; the error goes to [status]. */
    suspend fun pullIfStale(maxAgeMs: Long = 10 * 60_000L) {
        if (System.currentTimeMillis() - prefs.getLong("pulled_at", 0) < maxAgeMs) return
        runCatching { pull() }
    }

    /** Pulls Food List, Food Contact and the last [days] days of Food Log. Returns the number of meals seen. */
    suspend fun pull(days: Long = 120): Int = mutex.withLock {
        withContext(Dispatchers.IO) {
            val c = config.notionNow()
            val logId = NotionClient.parseId(c.foodDb) ?: return@withContext 0
            if (c.token.isBlank()) return@withContext 0
            val client = NotionClient(c.token)
            runCatching {
                val schema = schema(client, logId)
                schema.foodsDb?.let { id -> dao.upsertItems(queryAll(client, id, null).map(::item)) }
                schema.peopleDb?.let { id -> dao.upsertContacts(queryAll(client, id, null).map(::contact)) }
                val from = LocalDate.now().minusDays(days)
                val filter = schema.date?.let {
                    JSONObject().put("property", it).put("date", JSONObject().put("on_or_after", from.toString()))
                }
                val pages = queryAll(client, logId, filter)
                val seen = HashSet<String>()
                for (p in pages) {
                    val m = meal(p, schema) ?: continue
                    seen += m.notionId!!
                    val old = dao.byNotion(m.notionId)
                    dao.insertMeal(m.copy(id = old?.id ?: 0, time = m.time ?: old?.time))
                }
                // Rows deleted in Notion go away here too.
                dao.notionIdsSince(from.toEpochDay()).filter { it !in seen }.takeIf { it.isNotEmpty() }?.let { dao.deleteMeals(it) }
                prefs.edit().putLong("pulled_at", System.currentTimeMillis()).apply()
                _status.value = null
                pages.size
            }.onFailure { _status.value = it.message }.getOrThrow()
        }
    }

    /** Property names of the Food Log and where its relations point. */
    data class Schema(
        val title: String, val date: String?, val slot: String?, val how: String?,
        val foods: String?, val foodsDb: String?, val people: String?, val peopleDb: String?,
    )

    private var cachedSchema: Pair<String, Schema>? = null

    private fun schema(client: NotionClient, dbId: String): Schema {
        cachedSchema?.takeIf { it.first == dbId }?.let { return it.second }
        val props = client.call("GET", "/databases/$dbId").getJSONObject("properties")
        fun ofType(t: String) = props.keys().asSequence().filter { props.getJSONObject(it).optString("type") == t }.toList()
        fun pick(t: String, vararg names: String) = ofType(t).let { l -> names.firstOrNull { it in l } ?: l.firstOrNull() }
        val rels = ofType("relation")
        fun relDb(name: String?) = name?.let { props.getJSONObject(it).optJSONObject("relation")?.optString("database_id")?.ifBlank { null } }
        val foods = listOf("食咗", "食物").firstOrNull { it in rels } ?: rels.firstOrNull()
        val people = listOf("同邊個", "一起").firstOrNull { it in rels } ?: rels.firstOrNull { it != foods }
        val selects = ofType("select")
        return Schema(
            title = ofType("title").first(),
            date = pick("date", "Date", "日期"),
            slot = listOf("餐", "Meal").firstOrNull { it in selects },
            how = listOf("點食", "方式").firstOrNull { it in selects },
            foods = foods, foodsDb = relDb(foods), people = people, peopleDb = relDb(people),
        ).also { cachedSchema = dbId to it }
    }

    private fun queryAll(client: NotionClient, dbId: String, filter: JSONObject?): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        var cursor: String? = null
        var guard = 0
        do {
            val body = JSONObject().put("page_size", 100)
            filter?.let { body.put("filter", it) }
            cursor?.let { body.put("start_cursor", it) }
            val res = client.call("POST", "/databases/$dbId/query", body)
            val arr = res.getJSONArray("results")
            for (i in 0 until arr.length()) out += arr.getJSONObject(i)
            cursor = if (res.optBoolean("has_more")) res.optString("next_cursor").ifBlank { null } else null
        } while (cursor != null && guard++ < 50)
        return out
    }

    private fun meal(page: JSONObject, s: Schema): FoodMealEntity? {
        if (page.optBoolean("archived")) return null
        val props = page.getJSONObject("properties")
        val date = s.date?.let { props.optJSONObject(it)?.optJSONObject("date")?.optString("start") }?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: return null
        fun rel(name: String?) = JSONArray().apply {
            name?.let { props.optJSONObject(it)?.optJSONArray("relation") }?.let { a -> for (i in 0 until a.length()) put(a.getJSONObject(i).getString("id")) }
        }.toString()
        return FoodMealEntity(
            notionId = page.getString("id"), epochDay = date.toEpochDay(),
            slot = s.slot?.let { text(props.optJSONObject(it)) }, how = s.how?.let { text(props.optJSONObject(it)) },
            title = text(props.optJSONObject(s.title)).orEmpty(),
            foodsJson = rel(s.foods), peopleJson = rel(s.people),
            time = s.date?.let { props.optJSONObject(it)?.optJSONObject("date")?.optString("start") }
                ?.takeIf { it.length >= 16 }?.substring(11, 16),
            editedAt = runCatching { java.time.Instant.parse(page.optString("last_edited_time")).toEpochMilli() }.getOrDefault(0L),
        )
    }

    private fun item(page: JSONObject): FoodItemEntity {
        val props = page.getJSONObject("properties")
        val title = props.keys().asSequence().first { props.getJSONObject(it).optString("type") == "title" }
        fun prop(vararg names: String) = names.firstNotNullOfOrNull { n -> props.optJSONObject(n)?.let { text(it) } }
        return FoodItemEntity(page.getString("id"), text(props.getJSONObject(title)).orEmpty(), prop("類型", "Type"), prop("陣營", "Camp"))
    }

    private fun contact(page: JSONObject): FoodContactEntity {
        val props = page.getJSONObject("properties")
        val title = props.keys().asSequence().first { props.getJSONObject(it).optString("type") == "title" }
        return FoodContactEntity(page.getString("id"), text(props.getJSONObject(title)).orEmpty())
    }

    /** Adds a meal to the Notion Food Log (foods by name; unknown foods are added to Food List), then pulls it. */
    suspend fun add(date: LocalDate, slot: String, how: String?, foods: List<String>, people: List<String>, title: String?): FoodMealEntity =
        withContext(Dispatchers.IO) {
            val c = config.notionNow()
            val logId = requireNotNull(NotionClient.parseId(c.foodDb)) { "還沒設定飲食資料庫（設定 › 同步與備份）" }
            require(c.token.isNotBlank()) { "Notion 未連接" }
            val client = NotionClient(c.token)
            val s = schema(client, logId)
            val items = dao.items().associateBy { it.name.trim().lowercase() }
            val foodIds = foods.map { it.trim() }.filter { it.isNotEmpty() }.map { n ->
                items[n.lowercase()]?.notionId ?: run {
                    val db = requireNotNull(s.foodsDb) { "Food Log 沒有連到 Food List" }
                    val fl = client.call("GET", "/databases/$db").getJSONObject("properties")
                    val t = fl.keys().asSequence().first { fl.getJSONObject(it).optString("type") == "title" }
                    val page = client.call("POST", "/pages", JSONObject().put("parent", JSONObject().put("database_id", db))
                        .put("properties", JSONObject().put(t, JSONObject().put("title", NotionClient.richText(n)))))
                    dao.upsertItems(listOf(item(page)))
                    page.getString("id")
                }
            }
            val contacts = dao.contacts().associateBy { it.name.trim().lowercase() }
            val peopleIds = people.mapNotNull { contacts[it.trim().lowercase()]?.notionId }
            fun rel(l: List<String>) = JSONObject().put("relation", JSONArray().apply { l.forEach { put(JSONObject().put("id", it)) } })
            val props = JSONObject().put(s.title, JSONObject().put("title", NotionClient.richText(title?.ifBlank { null } ?: foods.joinToString("、"))))
            s.date?.let { props.put(it, JSONObject().put("date", JSONObject().put("start", date.toString()))) }
            s.slot?.let { props.put(it, JSONObject().put("select", JSONObject().put("name", slot))) }
            if (how != null) s.how?.let { props.put(it, JSONObject().put("select", JSONObject().put("name", how))) }
            s.foods?.let { props.put(it, rel(foodIds)) }
            if (peopleIds.isNotEmpty()) s.people?.let { props.put(it, rel(peopleIds)) }
            val page = client.call("POST", "/pages", JSONObject().put("parent", JSONObject().put("database_id", logId)).put("properties", props))
            val m = requireNotNull(meal(page, s)) { "Notion 回傳的頁面沒有日期" }
            dao.insertMeal(m).let { m.copy(id = it) }
        }

    /** Saves a meal on the phone first, then tries to send it to Notion. */
    suspend fun saveLocal(m: FoodMealEntity): FoodMealEntity {
        val id = dao.insertMeal(m)
        runCatching { pushPending() }.onFailure { _status.value = it.message }
        return dao.unsynced().firstOrNull { it.id == id } ?: m.copy(id = id)
    }

    /** Sends meals that only exist on the phone. Safe to call again after a failure. */
    suspend fun pushPending() = mutex.withLock {
        withContext(Dispatchers.IO) {
            val c = config.notionNow()
            val logId = NotionClient.parseId(c.foodDb) ?: return@withContext
            if (c.token.isBlank()) return@withContext
            val waiting = dao.unsynced()
            if (waiting.isEmpty()) return@withContext
            val client = NotionClient(c.token)
            val s = schema(client, logId)
            fun rel(json: String) = JSONObject().put("relation", JSONArray().apply { ids(json).forEach { put(JSONObject().put("id", it)) } })
            for (m in waiting) {
                val day = LocalDate.ofEpochDay(m.epochDay)
                val start = m.time?.let {
                    java.time.ZonedDateTime.of(day, java.time.LocalTime.parse(it), java.time.ZoneId.systemDefault())
                        .format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                } ?: day.toString()
                val props = JSONObject().put(s.title, JSONObject().put("title", NotionClient.richText(m.title)))
                s.date?.let { props.put(it, JSONObject().put("date", JSONObject().put("start", start))) }
                m.slot?.let { v -> s.slot?.let { props.put(it, JSONObject().put("select", JSONObject().put("name", v))) } }
                m.how?.let { v -> s.how?.let { props.put(it, JSONObject().put("select", JSONObject().put("name", v))) } }
                s.foods?.let { props.put(it, rel(m.foodsJson)) }
                s.people?.let { props.put(it, rel(m.peopleJson)) }
                val page = client.call("POST", "/pages", JSONObject().put("parent", JSONObject().put("database_id", logId)).put("properties", props))
                dao.insertMeal(m.copy(notionId = page.getString("id")))
            }
        }
    }

    /** Creates a Food List or Food Contact row for a name the user agreed to add. */
    suspend fun create(name: String, person: Boolean): String = withContext(Dispatchers.IO) {
        val c = config.notionNow()
        val logId = requireNotNull(NotionClient.parseId(c.foodDb)) { "還沒設定飲食資料庫" }
        val client = NotionClient(c.token)
        val s = schema(client, logId)
        val db = requireNotNull(if (person) s.peopleDb else s.foodsDb) { "Food Log 沒有連到對應的清單" }
        val props = client.call("GET", "/databases/$db").getJSONObject("properties")
        val t = props.keys().asSequence().first { props.getJSONObject(it).optString("type") == "title" }
        val page = client.call("POST", "/pages", JSONObject().put("parent", JSONObject().put("database_id", db))
            .put("properties", JSONObject().put(t, JSONObject().put("title", NotionClient.richText(name)))))
        if (person) dao.upsertContacts(listOf(contact(page))) else dao.upsertItems(listOf(item(page)))
        page.getString("id")
    }

    companion object {
        /** Plain text of a Notion property value: title, rich_text, select, multi_select, formula, rollup. */
        fun text(p: JSONObject?): String? {
            if (p == null) return null
            return when (p.optString("type")) {
                "title", "rich_text" -> p.optJSONArray(p.optString("type"))?.let { a -> (0 until a.length()).joinToString("") { a.getJSONObject(it).optString("plain_text") } }
                "select", "status" -> p.optJSONObject(p.optString("type"))?.optString("name")
                "multi_select" -> p.optJSONArray("multi_select")?.let { a -> (0 until a.length()).joinToString("、") { a.getJSONObject(it).optString("name") } }
                "formula" -> p.optJSONObject("formula")?.let { f -> f.opt(f.optString("type"))?.toString() }
                "rollup" -> p.optJSONObject("rollup")?.let { r ->
                    when (r.optString("type")) {
                        "array" -> r.optJSONArray("array")?.let { a -> (0 until a.length()).mapNotNull { text(a.getJSONObject(it)) }.joinToString("、") }
                        else -> r.opt(r.optString("type"))?.toString()
                    }
                }
                else -> null
            }?.ifBlank { null }
        }
    }
}
