package app.mollyhub.quotes

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.mollyhub.MollyHubApp
import app.mollyhub.StatusNotification
import app.mollyhub.data.ConfigStore
import app.mollyhub.data.SettingsStore
import app.mollyhub.notion.NotionClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Puts a random line from the user's quote list (plus titles from a Notion database, if set) on the
 * ongoing MollyHub notification, and swaps it every N minutes or when 換一句 is tapped.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QuoteTicker(private val context: Context, private val settings: SettingsStore, private val config: ConfigStore) {
    private val _current = MutableStateFlow<String?>(null)
    val current: StateFlow<String?> get() = _current
    private val kick = MutableStateFlow(0)

    fun start(scope: CoroutineScope) {
        scope.launch {
            kotlinx.coroutines.flow.combine(settings.quotes.distinctUntilChanged(), kick) { q, _ -> q }.collectLatest { q ->
                val pool = q.pool
                if (!q.on || pool.isEmpty()) { show(null); return@collectLatest }
                // Notion list: refresh once a day in the background.
                if (q.notionDb.isNotBlank() && System.currentTimeMillis() - q.notionAt > 24 * 3_600_000L) {
                    scope.launch { runCatching { pullNotion(q.notionDb) } }
                }
                while (true) {
                    show(pick(pool))
                    delay(q.minutes * 60_000L)
                }
            }
        }
    }

    /** Next quote now (the timer restarts from here). */
    fun shuffle() { kick.value++ }

    private fun pick(pool: List<String>): String {
        if (pool.size == 1) return pool[0]
        val last = _current.value
        return pool.filter { it != last }.random()
    }

    private fun show(q: String?) {
        _current.value = q
        StatusNotification.quote = q
        StatusNotification.refresh(context)
    }

    /** Pulls every page title from a Notion database into the quote pool. Returns how many. */
    suspend fun pullNotion(dbLink: String): Int = withContext(Dispatchers.IO) {
        val token = config.notionNow().token
        require(token.isNotBlank()) { "先在設定 › Notion 同步填 Integration Token" }
        val id = requireNotNull(NotionClient.parseId(dbLink)) { "看不懂這個資料庫連結" }
        val client = NotionClient(token)
        val out = mutableListOf<String>()
        var cursor: String? = null
        do {
            val body = JSONObject().put("page_size", 100)
            cursor?.let { body.put("start_cursor", it) }
            val res = client.call("POST", "/databases/$id/query", body)
            val results = res.optJSONArray("results")
            for (i in 0 until (results?.length() ?: 0)) {
                val props = results!!.getJSONObject(i).optJSONObject("properties") ?: continue
                for (k in props.keys()) {
                    val p = props.getJSONObject(k)
                    if (p.optString("type") != "title") continue
                    val arr = p.optJSONArray("title") ?: continue
                    val text = (0 until arr.length()).joinToString("") { arr.getJSONObject(it).optString("plain_text") }
                        .replace('\n', ' ').trim()
                    if (text.isNotEmpty()) out += text
                }
            }
            cursor = if (res.optBoolean("has_more")) res.optString("next_cursor").ifEmpty { null } else null
        } while (cursor != null && out.size < 2000)
        settings.setQuoteNotionCache(out.distinct())
        out.distinct().size
    }
}

/** 換一句 on the notification. */
class QuoteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as MollyHubApp).container.quotes.shuffle()
    }
}
