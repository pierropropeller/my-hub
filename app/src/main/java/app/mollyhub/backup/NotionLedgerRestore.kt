package app.mollyhub.backup

import app.mollyhub.data.ConfigStore
import app.mollyhub.data.MollyDb
import app.mollyhub.ledger.LedgerBackup
import app.mollyhub.ledger.LedgerEntryEntity
import app.mollyhub.notion.NotionClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

/**
 * 從 Notion 取回 for the 流水賬: reads the Expense Log database and adds rows the phone doesn't have (same Notion
 * page, or same day + name + amount). Restored rows count as already synced, so nothing is written back.
 */
class NotionLedgerRestore(private val db: MollyDb, private val config: ConfigStore) {
    private val _state = MutableStateFlow(NotifRestoreState())
    val state = _state.asStateFlow()
    private val mutex = Mutex()
    private var pending: List<LedgerEntryEntity> = emptyList()

    suspend fun scan(since: Long?, range: String? = null): NotifRestoreState = mutex.withLock {
        withContext(Dispatchers.IO) {
            _state.value = NotifRestoreState(running = true, range = range)
            try {
                val n = config.notionNow()
                require(n.token.isNotBlank()) { "還沒連接 Notion" }
                val dbId = requireNotNull(NotionClient.parseId(n.ledgerDb)) { "還沒設定流水賬資料庫" }
                val client = NotionClient(n.token)
                val zone = ZoneId.systemDefault()
                val dao = db.ledger()
                val found = ArrayList<LedgerEntryEntity>()
                val seen = HashSet<String>()
                var scanned = 0
                var cursor: String? = null
                do {
                    val body = JSONObject().put("page_size", 100)
                    if (since != null) body.put("filter", JSONObject().put("timestamp", "created_time")
                        .put("created_time", JSONObject().put("on_or_after", java.time.Instant.ofEpochMilli(since).toString())))
                    cursor?.let { body.put("start_cursor", it) }
                    val res = client.call("POST", "/databases/$dbId/query", body)
                    val rows = res.optJSONArray("results") ?: JSONArray()
                    for (i in 0 until rows.length()) {
                        val page = rows.getJSONObject(i)
                        scanned++
                        val id = page.optString("id")
                        if (!seen.add(id) || dao.byNotionPage(id) != null) continue
                        val e = LedgerBackup.fromNotion(id, page.optJSONObject("properties") ?: continue, zone, System.currentTimeMillis()) ?: continue
                        if (dao.findSame(e.at - 13 * 3_600_000L, e.at + 13 * 3_600_000L, e.name, e.amount) != null) continue
                        found += e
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

    suspend fun apply(): Int = mutex.withLock {
        withContext(Dispatchers.IO) {
            val rows = pending
            pending = emptyList()
            rows.forEach { db.ledger().insert(it) }
            _state.value = _state.value.copy(added = rows.size, missing = 0)
            rows.size
        }
    }

    fun reset() { if (!_state.value.running) _state.value = NotifRestoreState() }
}
