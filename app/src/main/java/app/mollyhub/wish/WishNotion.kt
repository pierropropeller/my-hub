package app.mollyhub.wish

import android.content.Context
import app.mollyhub.backup.NotifRestoreState
import app.mollyhub.data.ConfigStore
import app.mollyhub.notion.NotionClient
import app.mollyhub.notion.NotionException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * 物慾清單 ↔ a Notion database, the same way as 流水賬: the phone pushes (one way), and rows only Notion has come
 * back through 從 Notion 取回. Fits 老大's Expense/Bucket database (Name, Price Total, Status, Reason) and adds
 * Link / 分類 / 想要程度 columns when they're missing; a blank database gets every column it needs.
 */
class WishNotion(private val context: Context, private val repo: WishRepository, private val config: ConfigStore) {
    private class Props(
        val title: String, val price: String?, val status: String?, val statusKind: String?, val statusOptions: List<String>,
        val note: String?, val link: String?, val cats: String?, val love: String?,
    )

    private val WANT = listOf("Not started", "想要", "Want", "To buy")
    private val BOUGHT = listOf("Bought", "入手", "已入手", "Done")
    private val PULLED = listOf("Cancelled", "Canceled", "拔草", "已拔草")

    private fun props(client: NotionClient, dbId: String): Props {
        fun read() = client.call("GET", "/databases/$dbId").getJSONObject("properties")
        var all = read()
        fun type(k: String) = all.optJSONObject(k)?.optString("type")
        fun find(names: List<String>, types: Set<String>) = names.firstOrNull { type(it) in types }
        val add = JSONObject()
        if (find(listOf("Price Total", "Price", "價錢", "HKD"), setOf("number")) == null) add.put("Price Total", JSONObject().put("number", JSONObject().put("format", "number")))
        if (find(listOf("Status", "狀態"), setOf("status", "select")) == null) add.put("Status", JSONObject().put("select", JSONObject().put("options",
            JSONArray().apply { listOf("Not started", "Bought", "Cancelled").forEach { put(JSONObject().put("name", it)) } })))
        if (find(listOf("Reason", "備註", "Note", "Notes"), setOf("rich_text")) == null) add.put("備註", JSONObject().put("rich_text", JSONObject()))
        if (find(listOf("Link", "連結", "URL"), setOf("url")) == null) add.put("Link", JSONObject().put("url", JSONObject()))
        if (find(listOf("分類", "Category", "Categories", "Tags"), setOf("multi_select")) == null) add.put("分類", JSONObject().put("multi_select", JSONObject()))
        if (find(listOf("想要程度", "Love"), setOf("number")) == null) add.put("想要程度", JSONObject().put("number", JSONObject().put("format", "number")))
        if (add.length() > 0) { client.call("PATCH", "/databases/$dbId", JSONObject().put("properties", add)); all = read() }
        val status = find(listOf("Status", "狀態"), setOf("status", "select"))
        val kind = status?.let { type(it) }
        val opts = status?.let { k -> all.getJSONObject(k).optJSONObject(kind!!)?.optJSONArray("options") }
            ?.let { a -> List(a.length()) { a.getJSONObject(it).optString("name") } }.orEmpty()
        return Props(
            title = all.keys().asSequence().first { type(it) == "title" },
            price = find(listOf("Price Total", "Price", "價錢", "HKD"), setOf("number")),
            status = status, statusKind = kind, statusOptions = opts,
            note = find(listOf("Reason", "備註", "Note", "Notes"), setOf("rich_text")),
            link = find(listOf("Link", "連結", "URL"), setOf("url")),
            cats = find(listOf("分類", "Category", "Categories", "Tags"), setOf("multi_select")),
            love = find(listOf("想要程度", "Love"), setOf("number")),
        )
    }

    private fun statusName(w: WishEntity, p: Props): String? {
        val want = when { w.bought -> BOUGHT; w.pulled -> PULLED; else -> WANT }
        return want.firstOrNull { it in p.statusOptions } ?: if (p.statusKind == "select") want.first() else null
    }

    private fun properties(w: WishEntity, p: Props): JSONObject {
        val o = JSONObject().put(p.title, JSONObject().put("title", NotionClient.richText(w.name.take(200))))
        p.price?.let { k -> o.put(k, JSONObject().put("number", WishMoney.hkd(w.price, w.currency)?.let { Math.round(it * 100) / 100.0 } ?: JSONObject.NULL)) }
        p.status?.let { k -> statusName(w, p)?.let { n -> o.put(k, JSONObject().put(p.statusKind!!, JSONObject().put("name", n))) } }
        p.note?.let { k ->
            val extra = if (w.currency != "HKD" && w.price != null) "（原價 ${WishMoney.text(w.price, w.currency)}）" else ""
            o.put(k, JSONObject().put("rich_text", NotionClient.richText(((w.note ?: "") + extra).trim())))
        }
        p.link?.let { k -> o.put(k, JSONObject().put("url", w.link?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)) }
        p.cats?.let { k -> o.put(k, JSONObject().put("multi_select", JSONArray().apply { w.categoryList.forEach { put(JSONObject().put("name", it.replace(",", " ").take(100))) } })) }
        p.love?.let { k -> o.put(k, JSONObject().put("number", w.love)) }
        return o
    }

    private fun titleOf(page: JSONObject, p: Props): String =
        page.optJSONObject("properties")?.optJSONObject(p.title)?.optJSONArray("title")
            ?.let { a -> (0 until a.length()).joinToString("") { a.getJSONObject(it).optString("plain_text") } }.orEmpty().trim()

    /** An existing Notion row with the same name that no wish owns yet: adopted instead of adding a twin. */
    private suspend fun sameName(client: NotionClient, dbId: String, p: Props, name: String): String? {
        val res = client.call("POST", "/databases/$dbId/query", JSONObject().put("page_size", 5)
            .put("filter", JSONObject().put("property", p.title).put("title", JSONObject().put("equals", name.take(200)))))
        val rows = res.optJSONArray("results") ?: return null
        return (0 until rows.length()).map { rows.getJSONObject(it).optString("id") }.firstOrNull { repo.dao.byNotionPage(it) == null }
    }

    /** Pushes changed wishes and archives deleted ones. Returns rows written. */
    suspend fun push(client: NotionClient, dbId: String): Int {
        val trash = WishPrefs.notionTrash(context)
        val dao = repo.dao
        if (trash.isEmpty() && dao.needingNotion(1).isEmpty()) return 0
        trash.forEach { id -> runCatching { client.call("PATCH", "/pages/$id", JSONObject().put("archived", true)) } }
        WishPrefs.setNotionTrash(context, WishPrefs.notionTrash(context) - trash.toSet())
        val p = props(client, dbId)
        var n = 0
        var guard = 0
        while (guard++ < 20) {
            val batch = dao.needingNotion(50)
            if (batch.isEmpty()) break
            for (w in batch) {
                val props = properties(w, p)
                fun create() = client.call("POST", "/pages", JSONObject().put("parent", JSONObject().put("database_id", dbId)).put("properties", props)).getString("id")
                val page = w.notionPageId?.let { old ->
                    runCatching { client.call("PATCH", "/pages/$old", JSONObject().put("properties", props)); old }
                        .recoverCatching { err -> if (err is NotionException && (err.status == 404 || err.status == 400)) null else throw err }.getOrThrow()
                } ?: sameName(client, dbId, p, w.name)?.also { client.call("PATCH", "/pages/$it", JSONObject().put("properties", props)) } ?: create()
                dao.markSynced(w.id, page, w.updatedAt)
                n++
            }
        }
        return n
    }

    // ---- 從 Notion 取回 ----

    private val _state = MutableStateFlow(NotifRestoreState())
    val state = _state.asStateFlow()
    private val mutex = Mutex()
    private var pending: List<WishEntity> = emptyList()

    suspend fun scan(range: String?): NotifRestoreState = mutex.withLock {
        withContext(Dispatchers.IO) {
            _state.value = NotifRestoreState(running = true, range = range)
            try {
                val c = config.notionNow()
                require(c.token.isNotBlank()) { "還沒連接 Notion" }
                val dbId = requireNotNull(NotionClient.parseId(c.wishDb)) { "還沒設定物慾資料庫" }
                val client = NotionClient(c.token)
                val p = props(client, dbId)
                val mineNames = repo.dao.all().map { it.name.trim().lowercase() }.toMutableSet()
                val found = ArrayList<WishEntity>()
                var scanned = 0
                var cursor: String? = null
                do {
                    val body = JSONObject().put("page_size", 100)
                    cursor?.let { body.put("start_cursor", it) }
                    val res = client.call("POST", "/databases/$dbId/query", body)
                    val rows = res.optJSONArray("results") ?: JSONArray()
                    for (i in 0 until rows.length()) {
                        val page = rows.getJSONObject(i)
                        scanned++
                        val id = page.optString("id")
                        val name = titleOf(page, p)
                        if (name.isBlank() || repo.dao.byNotionPage(id) != null || !mineNames.add(name.lowercase())) continue
                        found += fromNotion(id, page, p, name)
                    }
                    _state.value = NotifRestoreState(running = true, scanned = scanned, missing = found.size, range = range)
                    cursor = if (res.optBoolean("has_more")) res.optString("next_cursor").ifEmpty { null } else null
                } while (cursor != null)
                pending = found
                NotifRestoreState(scanned = scanned, missing = found.size, checkedAt = System.currentTimeMillis(), range = range).also { _state.value = it }
            } catch (e: Exception) {
                NotifRestoreState(error = e.message ?: e.toString(), range = range).also { _state.value = it }
            }
        }
    }

    private fun fromNotion(id: String, page: JSONObject, p: Props, name: String): WishEntity {
        val pr = page.optJSONObject("properties") ?: JSONObject()
        fun num(k: String?) = k?.let { pr.optJSONObject(it) }?.takeIf { !it.isNull("number") }?.optDouble("number")?.takeIf { !it.isNaN() }
        fun text(k: String?) = k?.let { pr.optJSONObject(it)?.optJSONArray("rich_text") }
            ?.let { a -> (0 until a.length()).joinToString("") { a.getJSONObject(it).optString("plain_text") } }?.ifBlank { null }
        val status = p.status?.let { pr.optJSONObject(it)?.optJSONObject(p.statusKind!!)?.optString("name") }
        val created = runCatching { Instant.parse(page.optString("created_time")).toEpochMilli() }.getOrDefault(System.currentTimeMillis())
        val edited = runCatching { Instant.parse(page.optString("last_edited_time")).toEpochMilli() }.getOrDefault(created)
        val cats = p.cats?.let { pr.optJSONObject(it)?.optJSONArray("multi_select") }?.let { a -> List(a.length()) { a.getJSONObject(it).optString("name") } }.orEmpty()
        return WishEntity(
            name = name, note = text(p.note), price = num(p.price), currency = "HKD",
            link = p.link?.let { pr.optJSONObject(it)?.optString("url") }?.takeIf { it.isNotBlank() && it != "null" },
            love = num(p.love)?.toInt()?.coerceIn(0, 100) ?: 50,
            createdAt = created, updatedAt = created,
            boughtAt = if (status in BOUGHT) edited else null,
            pulledAt = if (status in PULLED) edited else null,
            categories = cats.joinToString("\n"), source = "notion",
            notionPageId = id, notionSyncedAt = created,
        )
    }

    suspend fun apply(): Int = mutex.withLock {
        withContext(Dispatchers.IO) {
            val rows = pending
            pending = emptyList()
            rows.forEach { repo.dao.upsert(it) }
            if (rows.isNotEmpty()) WishPrefs.setCategories(context, (WishPrefs.categories(context) + rows.flatMap { it.categoryList }).distinct())
            _state.value = _state.value.copy(added = rows.size, missing = 0)
            rows.size
        }
    }

    fun reset() { if (!_state.value.running) _state.value = NotifRestoreState() }
}
