package app.mollyhub.backup

import android.content.Context
import app.mollyhub.data.ConfigStore
import app.mollyhub.data.DefaultCategories
import app.mollyhub.data.MollyDb
import app.mollyhub.data.NotificationEntity
import app.mollyhub.notion.NotionClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

data class NotifRestoreState(
    val running: Boolean = false,
    /** Notion rows looked at so far. */
    val scanned: Int = 0,
    /** Of those, rows the phone doesn't have. */
    val missing: Int = 0,
    val added: Int = -1,
    val error: String? = null,
    /** When the last comparison finished; null = never compared (or range changed). */
    val checkedAt: Long? = null,
    val range: String? = null,
)

/**
 * 從 Notion 取回: reads the Notion notification database back and adds the rows the phone doesn't have.
 * Notion only keeps time, app name, category name, title and body, so package names are matched back by
 * app name and categories re-applied from today's rules. Restored rows are marked as already in Notion.
 */
class NotionNotifRestore(private val context: Context, private val db: MollyDb, private val config: ConfigStore) {
    private val _state = MutableStateFlow(NotifRestoreState())
    val state = _state.asStateFlow()
    private val mutex = Mutex()
    private var pending: List<NotificationEntity> = emptyList()

    /** Phone-side counts for the screenshot row: files that are in Notion but missing here. */
    suspend fun missingShotIds(): List<Long> = withContext(Dispatchers.IO) {
        db.screenshots().all().filter { it.notionBlockId != null && (it.path == null || !File(it.path).exists()) }.map { it.id }
    }

    /** Looks through Notion (from [since], or everything) and remembers what's missing; nothing is written yet. */
    suspend fun scan(since: Long?, range: String? = null): NotifRestoreState = mutex.withLock {
        withContext(Dispatchers.IO) {
            _state.value = NotifRestoreState(running = true, range = range)
            try {
                val n = config.notionNow()
                require(n.token.isNotBlank()) { "還沒連接 Notion" }
                val dbId = requireNotNull(NotionClient.parseId(n.notificationsDb)) { "還沒設定通知資料庫" }
                val client = NotionClient(n.token)
                val labelToPkg = packagesByLabel()
                val cats = db.categories().all()
                val uncategorized = cats.firstOrNull { it.systemKey == DefaultCategories.UNCATEGORIZED } ?: cats.last()
                val apps = db.apps().all().associateBy { it.packageName }
                val zone = ZoneId.systemDefault()
                val found = ArrayList<NotificationEntity>()
                var scanned = 0
                var cursor: String? = null
                do {
                    val body = JSONObject().put("page_size", 100)
                        .put("sorts", JSONArray().put(JSONObject().put("property", "時間").put("direction", "ascending")))
                    if (since != null) body.put("filter", JSONObject().put("property", "時間")
                        .put("date", JSONObject().put("on_or_after", java.time.Instant.ofEpochMilli(since).atZone(zone).toOffsetDateTime().toString())))
                    cursor?.let { body.put("start_cursor", it) }
                    val res = client.call("POST", "/databases/$dbId/query", body)
                    val rows = res.optJSONArray("results") ?: JSONArray()
                    for (i in 0 until rows.length()) {
                        val page = rows.getJSONObject(i)
                        scanned++
                        val row = parse(page, zone) ?: continue
                        val title = row.title
                        // Notion keeps times to the minute, so look a minute either side.
                        if (db.notifications().countLike(row.at - 60_000, row.at + 60_000, row.app, title) > 0) continue
                        val pkg = labelToPkg[row.app] ?: row.app
                        val app = apps[pkg]
                        val catId = app?.manualCategoryId ?: app?.autoCategoryId
                            ?: cats.firstOrNull { it.name == row.category }?.id ?: uncategorized.id
                        found += NotificationEntity(
                            sbnKey = "notion:${page.optString("id")}", packageName = pkg, appLabel = row.app, postedAt = row.at,
                            title = title.takeIf { it != row.app }, text = row.body.ifBlank { null }, bigText = null, subText = null,
                            conversationTitle = row.conversation, isGroupConversation = false, messagesJson = null,
                            androidCategory = null, channelId = null, categoryId = catId,
                            contentHash = "notion:${page.optString("id")}", notionSyncedAt = System.currentTimeMillis(),
                        )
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

    /** Writes what the last [scan] found. Returns how many rows were added. */
    suspend fun apply(): Int = mutex.withLock {
        withContext(Dispatchers.IO) {
            val rows = pending
            pending = emptyList()
            rows.chunked(300).forEach { db.notifications().insertAll(it) }
            _state.value = _state.value.copy(added = rows.size, missing = 0)
            rows.size
        }
    }

    /** Scan everything and add what's missing, in one go (after an import). */
    suspend fun restoreAll(): Int { scan(null); return if (_state.value.error == null) apply() else 0 }

    fun reset() { if (!_state.value.running) _state.value = NotifRestoreState() }

    private data class Row(val at: Long, val app: String, val category: String?, val title: String, val body: String, val conversation: String?)

    private fun parse(page: JSONObject, zone: ZoneId): Row? {
        val props = page.optJSONObject("properties") ?: return null
        var title = ""
        for (k in props.keys()) {
            val p = props.getJSONObject(k)
            if (p.optString("type") == "title") title = plain(p.optJSONArray("title"))
        }
        val start = props.optJSONObject("時間")?.optJSONObject("date")?.optString("start").orEmpty()
        if (start.isEmpty()) return null
        val at = runCatching { OffsetDateTime.parse(start).toInstant().toEpochMilli() }
            .recoverCatching { LocalDate.parse(start).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull() ?: return null
        val app = props.optJSONObject("App")?.optJSONObject("select")?.optString("name").orEmpty().ifEmpty { title }
        return Row(
            at = at, app = app,
            category = props.optJSONObject("分類")?.optJSONObject("select")?.optString("name"),
            title = title,
            body = plain(props.optJSONObject("內容")?.optJSONArray("rich_text")),
            conversation = plain(props.optJSONObject("對話")?.optJSONArray("rich_text")).ifBlank { null },
        )
    }

    private fun plain(a: JSONArray?): String =
        if (a == null) "" else (0 until a.length()).joinToString("") { a.getJSONObject(it).optString("plain_text") }

    /** App name → package, from apps that posted before, then installed apps. */
    private suspend fun packagesByLabel(): Map<String, String> {
        val out = HashMap<String, String>()
        runCatching {
            val pm = context.packageManager
            pm.getInstalledApplications(0).forEach { out.putIfAbsent(pm.getApplicationLabel(it).toString(), it.packageName) }
        }
        db.apps().all().forEach { out[it.label] = it.packageName }
        return out
    }
}
