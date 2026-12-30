package app.mollyhub.period

import android.content.Context
import app.mollyhub.data.ConfigStore
import app.mollyhub.notion.NotionClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * One period: [start] is the day it came, [end] the last day (null = start + 4, like the Notion rows).
 * [cycle] is the days from this start to the next one; it is only known once the next one has come.
 */
data class PeriodEntry(
    val start: LocalDate,
    val end: LocalDate? = null,
    val cycle: Int? = null,
    val notionId: String? = null,
    /** Changed on the phone and not yet in Notion. */
    val dirty: Boolean = false,
    /** Deleted on the phone; the Notion page is archived on the next push, then the row goes. */
    val deleted: Boolean = false,
) {
    val lastDay: LocalDate get() = end ?: start.plusDays(DEFAULT_LENGTH - 1L)
    val length: Int get() = ChronoUnit.DAYS.between(start, lastDay).toInt() + 1

    companion object { const val DEFAULT_LENGTH = 5 }
}

data class PeriodSettings(
    /** Water drops on the timeline's week strip and month calendar. */
    val show: Boolean = true,
    /** Purple marks for the mid-cycle window and the estimated day. */
    val ovulation: Boolean = true,
    /** Used when no recent cycle is usable. */
    val defaultCycle: Int = 32,
    /** The Notion Period/Log database (link or id). */
    val notionDb: String = DEFAULT_DB,
) {
    companion object { const val DEFAULT_DB = "c591440e029647868f07e2ad5abafa5e" }
}

/** What a calendar day carries. */
enum class DayMark { PERIOD, PREDICTED, WINDOW, OVULATION }

/**
 * The prediction rules 管家 used (its 6:30 早報 prompt), now on the phone:
 * 1. Count from the latest start.
 * 2. Cycle = the cycle that just finished, if it is 21–45 days; otherwise the median of the other most recent
 *    (up to 6) cycles that are 21–45; with none, the default (32).
 * 3. Next = latest start + cycle.
 * 4. The luteal phase is a fixed 14 days: estimated ovulation = next − 14; the window is ovulation − 5 to ovulation + 1.
 */
object PeriodCalc {
    private fun valid(c: Int?) = c != null && c in 21..45

    fun cycleFor(entries: List<PeriodEntry>, default: Int): Int {
        val cycles = entries.sortedBy { it.start }.zipWithNext { a, b -> ChronoUnit.DAYS.between(a.start, b.start).toInt() }
        if (cycles.isEmpty()) return default
        if (valid(cycles.last())) return cycles.last()
        val others = cycles.dropLast(1).filter(::valid).takeLast(6).sorted()
        return if (others.isEmpty()) default else others[others.size / 2].let { m ->
            if (others.size % 2 == 0) (others[others.size / 2 - 1] + m) / 2 else m
        }
    }

    fun lengthFor(entries: List<PeriodEntry>): Int {
        val l = entries.filter { it.end != null }.sortedBy { it.start }.takeLast(6).map { it.length }.filter { it in 2..12 }.sorted()
        return if (l.isEmpty()) PeriodEntry.DEFAULT_LENGTH else l[l.size / 2]
    }

    data class Status(
        val latest: PeriodEntry?,
        val cycle: Int,
        val length: Int,
        val nextStart: LocalDate?,
        val ovulation: LocalDate?,
        /** "Day N" of the current period, or null when not in one. */
        val periodDay: Int?,
        val daysToNext: Long?,
    )

    fun status(entries: List<PeriodEntry>, s: PeriodSettings, today: LocalDate = LocalDate.now()): Status {
        val list = entries.filter { !it.deleted }.sortedBy { it.start }
        val latest = list.lastOrNull()
        val cycle = cycleFor(list, s.defaultCycle)
        val next = latest?.start?.plusDays(cycle.toLong())
        val inNow = list.lastOrNull { today >= it.start && today <= it.lastDay }
        return Status(
            latest, cycle, lengthFor(list), next, next?.minusDays(14),
            inNow?.let { ChronoUnit.DAYS.between(it.start, today).toInt() + 1 },
            next?.let { ChronoUnit.DAYS.between(today, it) },
        )
    }

    /**
     * Marks for every day in [from, to). Past cycles get their window from the real next start; after the latest
     * start, [ahead] predicted cycles follow (an overdue prediction stays where it was, in grey).
     */
    fun marks(entries: List<PeriodEntry>, s: PeriodSettings, from: LocalDate, to: LocalDate, ahead: Int = 3): Map<LocalDate, DayMark> {
        val list = entries.filter { !it.deleted }.sortedBy { it.start }
        if (list.isEmpty()) return emptyMap()
        val out = HashMap<LocalDate, DayMark>()
        fun put(d: LocalDate, m: DayMark) { if (d >= from && d < to && (out[d] == null || out[d]!!.ordinal > m.ordinal)) out[d] = m }
        fun window(nextStart: LocalDate) {
            if (!s.ovulation) return
            val ov = nextStart.minusDays(14)
            var d = ov.minusDays(5)
            while (d <= ov.plusDays(1)) { put(d, if (d == ov) DayMark.OVULATION else DayMark.WINDOW); d = d.plusDays(1) }
        }
        list.forEachIndexed { i, e ->
            var d = e.start
            while (d <= e.lastDay) { put(d, DayMark.PERIOD); d = d.plusDays(1) }
            list.getOrNull(i + 1)?.let { window(it.start) }
        }
        val st = status(list, s)
        var next = st.nextStart ?: return out
        repeat(ahead) {
            window(next)
            var d = next
            repeat(st.length) { put(d, DayMark.PREDICTED); d = d.plusDays(1) }
            next = next.plusDays(st.cycle.toLong())
        }
        return out
    }

    /** Fills each row's Cycle from the next start; returns the rows whose Cycle changed (marked dirty). */
    fun fillCycles(entries: List<PeriodEntry>): List<PeriodEntry> {
        val live = entries.filter { !it.deleted }.sortedBy { it.start }
        val fixed = live.mapIndexed { i, e ->
            val c = live.getOrNull(i + 1)?.let { ChronoUnit.DAYS.between(e.start, it.start).toInt() }
            if (c != e.cycle) e.copy(cycle = c, dirty = true) else e
        }
        return fixed + entries.filter { it.deleted }
    }
}

/**
 * 生理期 records. The phone keeps the list (a small JSON in prefs, no Room table) and copies it one way to the
 * Notion Period/Log database (名稱 = start date, Date = start–end, Cycle = days to the next start), like 流水賬.
 * Rows that only Notion has come back through 從 Notion 取回.
 */
class PeriodRepository(private val context: Context, private val config: ConfigStore) {
    private val prefs get() = context.getSharedPreferences("period", Context.MODE_PRIVATE)
    private val mutex = Mutex()

    private val _entries = MutableStateFlow(load())
    val entries: StateFlow<List<PeriodEntry>> = _entries.asStateFlow()
    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<PeriodSettings> = _settings.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    /** Last Notion error, or null. */
    val error: StateFlow<String?> = _error.asStateFlow()
    val pulledAt: Long get() = prefs.getLong("pulled_at", 0)

    val visible: List<PeriodEntry> get() = _entries.value.filter { !it.deleted }.sortedBy { it.start }

    private fun load(): List<PeriodEntry> = runCatching {
        val a = JSONArray(prefs.getString("entries", "[]"))
        List(a.length()) { i ->
            val o = a.getJSONObject(i)
            PeriodEntry(
                LocalDate.parse(o.getString("start")),
                o.optString("end").ifBlank { null }?.let(LocalDate::parse),
                if (o.has("cycle") && !o.isNull("cycle")) o.getInt("cycle") else null,
                o.optString("notionId").ifBlank { null },
                o.optBoolean("dirty"), o.optBoolean("deleted"),
            )
        }
    }.getOrDefault(emptyList())

    private fun store(list: List<PeriodEntry>) {
        val a = JSONArray()
        list.sortedBy { it.start }.forEach { e ->
            a.put(JSONObject().put("start", e.start.toString()).put("end", e.end?.toString() ?: "").put("cycle", e.cycle ?: JSONObject.NULL)
                .put("notionId", e.notionId ?: "").put("dirty", e.dirty).put("deleted", e.deleted))
        }
        prefs.edit().putString("entries", a.toString()).apply()
        _entries.value = list.sortedBy { it.start }
    }

    private fun loadSettings() = PeriodSettings(
        prefs.getBoolean("show", true), prefs.getBoolean("ovulation", true), prefs.getInt("default_cycle", 32),
        prefs.getString("notion_db", PeriodSettings.DEFAULT_DB) ?: PeriodSettings.DEFAULT_DB,
    )

    fun updateSettings(f: (PeriodSettings) -> PeriodSettings) {
        val n = f(_settings.value).let { it.copy(defaultCycle = it.defaultCycle.coerceIn(21, 45)) }
        prefs.edit().putBoolean("show", n.show).putBoolean("ovulation", n.ovulation).putInt("default_cycle", n.defaultCycle)
            .putString("notion_db", n.notionDb.trim()).apply()
        if (n.notionDb.trim() != _settings.value.notionDb.trim()) prefs.edit().putLong("pulled_at", 0).apply()
        _settings.value = n
    }

    fun status(today: LocalDate = LocalDate.now()) = PeriodCalc.status(visible, _settings.value, today)

    // ---- editing (phone first; Notion follows on sync) ----

    data class SaveResult(val entry: PeriodEntry, val created: Boolean, val previous: PeriodEntry?)

    /**
     * Records a period. A row whose start is within 10 days of [start] is the same period and gets updated
     * (start moved, end set); otherwise a new row. Cycles are refilled for every row.
     */
    suspend fun save(start: LocalDate, end: LocalDate?): SaveResult = mutex.withLock {
        require(end == null || !end.isBefore(start)) { "end 不可以早過 start" }
        val all = _entries.value
        val same = all.filter { !it.deleted }.minByOrNull { Math.abs(ChronoUnit.DAYS.between(it.start, start)) }
            ?.takeIf { Math.abs(ChronoUnit.DAYS.between(it.start, start)) <= 10 }
        val keepEnd = if (same != null && same.start == start) same.end else null
        val entry = (same ?: PeriodEntry(start)).copy(start = start, end = end ?: keepEnd ?: start.plusDays(PeriodEntry.DEFAULT_LENGTH - 1L), dirty = true)
        val next = PeriodCalc.fillCycles(all.filter { it !== same } + entry)
        store(next)
        val saved = next.first { it.start == start && !it.deleted }
        SaveResult(saved, same == null, next.filter { !it.deleted && it.start < start }.maxByOrNull { it.start })
    }

    suspend fun delete(start: LocalDate): Boolean = mutex.withLock {
        val all = _entries.value
        val e = all.firstOrNull { !it.deleted && it.start == start } ?: return@withLock false
        val rest = all.filter { it !== e } + listOfNotNull(e.takeIf { it.notionId != null }?.copy(deleted = true, dirty = true))
        store(PeriodCalc.fillCycles(rest))
        true
    }

    // ---- Notion ----

    suspend fun configured(): Boolean = config.notionNow().token.isNotBlank() && NotionClient.parseId(_settings.value.notionDb) != null

    suspend fun syncIfStale(maxAgeMs: Long = 10 * 60_000L) {
        if (_entries.value.none { it.dirty }) return
        runCatching { sync() }
    }

    private class Schema(val title: String, val date: String, val cycle: String?)

    private fun schema(client: NotionClient, db: String): Schema {
        val props = client.call("GET", "/databases/$db").getJSONObject("properties")
        fun ofType(t: String) = props.keys().asSequence().filter { props.getJSONObject(it).optString("type") == t }.toList()
        return Schema(ofType("title").first(), ofType("date").let { l -> l.firstOrNull { it == "Date" } ?: l.first() },
            ofType("number").let { l -> l.firstOrNull { it == "Cycle" } ?: l.firstOrNull() })
    }

    /**
     * Phone → Notion only (the phone is the original, like 流水賬): pushes rows changed on the phone.
     * Rows only in Notion come back through 從 Notion 取回. Returns how many rows went up.
     */
    suspend fun sync(): Int = mutex.withLock {
        withContext(Dispatchers.IO) {
            val token = config.notionNow().token
            val db = NotionClient.parseId(_settings.value.notionDb)
            if (token.isBlank() || db == null) { _error.value = "未設定 Notion（token 或生理期資料庫）"; return@withContext 0 }
            val client = NotionClient(token)
            runCatching {
                if (_entries.value.none { it.dirty }) { _error.value = null; return@runCatching 0 }
                val sc = schema(client, db)
                var n = 0
                val out = ArrayList<PeriodEntry>()
                for (e in _entries.value) {
                    if (!e.dirty) { out += e; continue }
                    if (e.deleted) {
                        e.notionId?.let { runCatching { client.call("PATCH", "/pages/$it", JSONObject().put("archived", true)) } }
                        continue
                    }
                    val p = JSONObject()
                        .put(sc.title, JSONObject().put("title", NotionClient.richText(e.start.toString())))
                        .put(sc.date, JSONObject().put("date", JSONObject().put("start", e.start.toString()).put("end", e.lastDay.toString())))
                    sc.cycle?.let { p.put(it, JSONObject().put("number", e.cycle ?: JSONObject.NULL)) }
                    val id = e.notionId?.let { old ->
                        // Deleted in Notion: the phone is the original, so it goes back as a new row.
                        runCatching { client.call("PATCH", "/pages/$old", JSONObject().put("properties", p)); old }
                            .recoverCatching { err -> if (err is app.mollyhub.notion.NotionException && (err.status == 404 || err.status == 400)) null else throw err }.getOrThrow()
                    } ?: client.call("POST", "/pages", JSONObject().put("parent", JSONObject().put("database_id", db)).put("properties", p)).getString("id")
                    out += e.copy(notionId = id, dirty = false)
                    n++
                }
                store(out)
                prefs.edit().putLong("pulled_at", System.currentTimeMillis()).apply()
                _error.value = null
                n
            }.onFailure { _error.value = it.message ?: it.toString() }.getOrThrow()
        }
    }

    private var restorePending: List<PeriodEntry> = emptyList()

    /** 從 Notion 取回: Notion rows the phone doesn't have (not the same page, and no phone row within 10 days). Returns (rows read, missing). */
    suspend fun restoreScan(): Pair<Int, Int> = mutex.withLock {
        withContext(Dispatchers.IO) {
            val token = config.notionNow().token
            val db = requireNotNull(NotionClient.parseId(_settings.value.notionDb)) { "還沒設定生理期資料庫" }
            require(token.isNotBlank()) { "還沒連接 Notion" }
            val client = NotionClient(token)
            val sc = schema(client, db)
            val mine = _entries.value
            val found = ArrayList<PeriodEntry>()
            var scanned = 0
            var cursor: String? = null
            var guard = 0
            do {
                val body = JSONObject().put("page_size", 100)
                cursor?.let { body.put("start_cursor", it) }
                val res = client.call("POST", "/databases/$db/query", body)
                val arr = res.getJSONArray("results")
                for (i in 0 until arr.length()) {
                    val page = arr.getJSONObject(i)
                    if (page.optBoolean("archived") || page.optBoolean("in_trash")) continue
                    scanned++
                    val id = page.getString("id")
                    val pr = page.getJSONObject("properties")
                    val d = pr.optJSONObject(sc.date)?.optJSONObject("date") ?: continue
                    val st = runCatching { LocalDate.parse(d.optString("start").take(10)) }.getOrNull() ?: continue
                    val en = d.optString("end").takeIf { it.length >= 10 }?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }
                    if (mine.any { it.notionId == id || (!it.deleted && Math.abs(ChronoUnit.DAYS.between(it.start, st)) <= 10) }) continue
                    if (found.any { Math.abs(ChronoUnit.DAYS.between(it.start, st)) <= 10 }) continue
                    found += PeriodEntry(st, en, null, id)
                }
                cursor = if (res.optBoolean("has_more")) res.optString("next_cursor").ifBlank { null } else null
            } while (cursor != null && guard++ < 20)
            restorePending = found
            scanned to found.size
        }
    }

    /** Adds what [restoreScan] found. Cycles are refilled; any that change go up on the next sync. */
    suspend fun restoreApply(): Int = mutex.withLock {
        val rows = restorePending
        restorePending = emptyList()
        if (rows.isEmpty()) return@withLock 0
        store(PeriodCalc.fillCycles(_entries.value + rows))
        rows.size
    }
}
