package app.mollyhub.period

import android.content.Context
import app.mollyhub.data.ConfigStore
import app.mollyhub.notion.NotionClient
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class PeriodEntry(
    val start: LocalDate, val end: LocalDate? = null, val cycle: Int? = null,
    val notionId: String? = null, val dirty: Boolean = false, val deleted: Boolean = false,
) {
    val lastDay: LocalDate get() = end ?: start.plusDays(4)
}

data class PeriodStatus(
    val latest: PeriodEntry?, val cycle: Int, val nextStart: LocalDate?, val ovulation: LocalDate?,
    val periodDay: Int?, val daysToNext: Long?,
)

/** The phone's records are the real ones (prefs "period", same format as 0.25.9); Notion Period/Log is a copy. */
class PeriodStore(context: Context, private val config: ConfigStore) {
    private val prefs = context.getSharedPreferences("period", Context.MODE_PRIVATE)
    private val mutex = Mutex()

    private fun load(): List<PeriodEntry> {
        val a = JSONArray(prefs.getString("entries", "[]"))
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            PeriodEntry(
                start = LocalDate.parse(o.getString("start")),
                end = o.optString("end").takeIf { it.isNotBlank() && it != "null" }?.let(LocalDate::parse),
                cycle = if (o.has("cycle") && !o.isNull("cycle")) o.getInt("cycle") else null,
                notionId = o.optString("notionId").takeIf { it.isNotBlank() && it != "null" },
                dirty = o.optBoolean("dirty"), deleted = o.optBoolean("deleted"),
            )
        }
    }

    /** Refills every cycle (days to the next start), marking changed rows, then writes. */
    private fun store(all: List<PeriodEntry>) {
        val starts = all.filter { !it.deleted }.map { it.start }.sorted()
        val out = JSONArray()
        all.sortedBy { it.start }.forEach { e ->
            val next = starts.firstOrNull { it > e.start }
            val cycle = next?.let { ChronoUnit.DAYS.between(e.start, it).toInt() }
            val row = if (!e.deleted && cycle != e.cycle) e.copy(cycle = cycle, dirty = true) else e
            out.put(JSONObject().put("start", row.start.toString()).put("end", row.end?.toString() ?: JSONObject.NULL)
                .put("cycle", row.cycle ?: JSONObject.NULL).put("notionId", row.notionId ?: JSONObject.NULL)
                .put("dirty", row.dirty).put("deleted", row.deleted))
        }
        check(prefs.edit().putString("entries", out.toString()).commit()) { "寫入失敗" }
    }

    /** Newest first. */
    fun list(): List<PeriodEntry> = load().filter { !it.deleted }.sortedByDescending { it.start }

    fun status(date: LocalDate): PeriodStatus {
        val all = list().filter { it.start <= date }
        val latest = all.firstOrNull()
        val valid = all.drop(1).mapNotNull { it.cycle }.filter { it in 21..45 }
        val last = all.getOrNull(1)?.cycle?.takeIf { it in 21..45 }
        val median = valid.take(6).sorted().let { if (it.isEmpty()) null else (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }
        val cycle = last ?: median ?: prefs.getInt("default_cycle", 32)
        val next = latest?.start?.plusDays(cycle.toLong())
        return PeriodStatus(
            latest, cycle, next, next?.minusDays(14),
            latest?.takeIf { date <= it.lastDay }?.let { ChronoUnit.DAYS.between(it.start, date).toInt() + 1 },
            next?.let { ChronoUnit.DAYS.between(date, it) },
        )
    }

    /** A start within 10 days of an existing record is the same period. */
    suspend fun save(start: LocalDate, end: LocalDate?) = mutex.withLock {
        val all = load()
        val same = all.filter { !it.deleted && kotlin.math.abs(ChronoUnit.DAYS.between(it.start, start)) <= 10 }
            .minByOrNull { kotlin.math.abs(ChronoUnit.DAYS.between(it.start, start)) }
        val row = same?.copy(start = start, end = end ?: same.end?.takeIf { it >= start }, dirty = true)
            ?: PeriodEntry(start, end, dirty = true)
        store(all.filter { it !== same } + row)
    }

    suspend fun delete(start: LocalDate): Boolean = mutex.withLock {
        val all = load()
        val hit = all.firstOrNull { !it.deleted && it.start == start } ?: return@withLock false
        val rest = all.filter { it !== hit }
        store(if (hit.notionId == null) rest else rest + hit.copy(deleted = true, dirty = true))
        true
    }

    /** Sends changed rows to Notion. Returns how many are still waiting. */
    suspend fun sync(): Int = mutex.withLock {
        withContext(Dispatchers.IO) {
            val token = config.notionNow().token
            val db = NotionClient.parseId(prefs.getString("notion_db", "c591440e029647868f07e2ad5abafa5e")!!)
            var all = load()
            if (token.isNotBlank() && db != null && all.any { it.dirty }) {
                val client = NotionClient(token)
                val props = client.call("GET", "/databases/$db").getJSONObject("properties")
                fun ofType(t: String) = props.keys().asSequence().filter { props.getJSONObject(it).optString("type") == t }.toList()
                val title = ofType("title").first()
                val date = ofType("date").let { l -> l.firstOrNull { it == "Date" } ?: l.first() }
                val number = ofType("number").let { l -> l.firstOrNull { it == "Cycle" } ?: l.firstOrNull() }
                for (e in all.filter { it.dirty }) {
                    var id = e.notionId
                    if (e.deleted) {
                        id?.let { client.call("PATCH", "/pages/$it", JSONObject().put("archived", true)) }
                        all = all.filter { it !== e }
                    } else {
                        val p = JSONObject().put(date, JSONObject().put("date", JSONObject().put("start", e.start.toString()).put("end", e.lastDay.toString())))
                        number?.let { p.put(it, JSONObject().put("number", e.cycle ?: JSONObject.NULL)) }
                        if (id == null) {
                            p.put(title, JSONObject().put("title", NotionClient.richText(e.start.toString())))
                            id = client.call("POST", "/pages", JSONObject().put("parent", JSONObject().put("database_id", db)).put("properties", p)).getString("id")
                        } else client.call("PATCH", "/pages/$id", JSONObject().put("properties", p))
                        all = all.map { if (it === e) e.copy(notionId = id, dirty = false) else it }
                    }
                    store(all)
                    all = load()
                    break
                }
            }
            all.count { it.dirty }
        }
    }

    /** Pushes one row at a time until nothing changes. Never throws. */
    suspend fun syncAll() {
        runCatching {
            var left = sync()
            var guard = 0
            while (left > 0 && guard++ < 100) { val next = sync(); if (next >= left) break; left = next }
        }
    }
}
