package app.mollyhub.screenshots

import android.content.Context
import android.content.pm.PackageManager
import app.mollyhub.data.MollyDb
import app.mollyhub.ledger.LedgerEntryEntity
import app.mollyhub.ledger.LedgerInboxEntity
import app.mollyhub.ledger.LedgerRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * 抓文字 records: saves what was read, books the transactions it can read into the 流水賬 (skipping ones
 * already there, e.g. from a notification), and hands what it can't read to 管家 through the 收件匣.
 */
class ScreenTextRepository(private val context: Context, db: MollyDb, private val ledger: LedgerRepository) {
    val dao = db.screenTexts()
    val config = TextConfigStore(context)
    private val zone get() = ZoneId.systemDefault()
    private val lock = Mutex()
    /** Last text saved per app, so the same screen isn't stored again and again. */
    private val lastText = HashMap<String, String>()

    fun label(pkg: String?): String? = pkg?.let {
        try { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(it, 0)).toString() }
        catch (_: PackageManager.NameNotFoundException) { it }
    }

    /** Saves the lines unless they're the same as the last ones saved for that app. Null when nothing was saved. */
    suspend fun save(pkg: String?, trigger: String, lines: List<String>, screens: Int = 1, openedAt: Long? = null,
                     at: Long = System.currentTimeMillis()): ScreenTextEntity? = lock.withLock {
        val clean = lines.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return@withLock null
        val text = clean.joinToString("\n")
        if (pkg != null && lastText[pkg] == text && trigger != "long" && trigger != "frames") return@withLock null
        pkg?.let { lastText[it] = text }
        val e = ScreenTextEntity(takenAt = at, packageName = pkg, appLabel = label(pkg), trigger = trigger, text = text,
            lineCount = clean.size, screens = screens, openedAt = openedAt)
        val id = dao.insert(e)
        if (System.currentTimeMillis() % 20 == 0L) dao.purge(System.currentTimeMillis() - PURGE_AFTER_MS)
        e.copy(id = id)
    }

    /** One row of 解析結果. [dupOf] is the entry it matches when it's already in the 流水賬. */
    data class Row(val txn: TextTxn, val at: Long, val dupOf: LedgerEntryEntity?)
    data class Review(val rows: List<Row>, val unreadable: List<String>) {
        val toBook get() = rows.filter { it.dupOf == null }
        val dups get() = rows.filter { it.dupOf != null }
    }

    private fun atOf(t: TextTxn, takenAt: Long): Long {
        val taken = Instant.ofEpochMilli(takenAt).atZone(zone)
        val time = t.time ?: if (t.date == taken.toLocalDate()) taken.toLocalTime() else LocalTime.NOON
        return t.date.atTime(time).atZone(zone).toInstant().toEpochMilli()
    }

    /**
     * Reads the transactions and checks each against the 流水賬: same day, same amount = already recorded
     * (one match each, so two real 52.00 lunches on one day still count twice if the ledger has only one).
     */
    suspend fun review(st: ScreenTextEntity): Review {
        val today = Instant.ofEpochMilli(st.takenAt).atZone(zone).toLocalDate()
        val lines = st.lines
        val parsed = TextParse.parse(lines, today)
        val used = HashSet<Long>()
        val rows = parsed.txns.map { t ->
            val from = t.date.atStartOfDay(zone).toInstant().toEpochMilli()
            val dup = ledger.dao.sameAmount(from, from + 86_400_000, t.amount)
                .filter { it.screenTextId != st.id && it.id !in used }
                .minByOrNull { kotlin.math.abs(it.at - atOf(t, st.takenAt)) }
            dup?.let { used += it.id }
            Row(t, atOf(t, st.takenAt), dup)
        }
        return Review(rows, parsed.unreadable.map { lines[it] })
    }

    /** Records [rows] (from [review], maybe edited) as entries pointing back to [st]. Returns how many. */
    suspend fun book(st: ScreenTextEntity, rows: List<Row>): Int {
        val cfg = ledger.features.ledgerNow()
        rows.forEach { r ->
            val t = r.txn
            ledger.add(LedgerEntryEntity(
                at = r.at, name = t.name, amount = t.amount, currency = t.currency, hkd = if (t.currency == "HKD") t.amount else null,
                direction = t.direction, pending = t.currency != "HKD" && t.currency != "CNY",
                category = cfg.nameCategories[t.name], account = cfg.accountFor(st.packageName),
                source = LedgerEntryEntity.SRC_TEXT, screenTextId = st.id, createdBy = LedgerEntryEntity.BY_RULE,
                note = "抓文字：${st.appLabel ?: ""}",
            ))
        }
        val n = ledger.dao.byScreenText(st.id).size
        dao.setBooked(st.id, n)
        return n
    }

    /** Puts the text in the 截圖收件匣 for 管家. [lines] = only these lines (else the whole text). */
    suspend fun toButler(st: ScreenTextEntity, lines: List<String>? = null): Long {
        val body = (lines ?: st.lines).joinToString("\n")
        val kindLabel = when (st.trigger) { "long" -> "長抓文字"; "frames" -> "連續抓文字"; else -> "抓文字" }
        val id = ledger.dao.insertInbox(LedgerInboxEntity(createdAt = System.currentTimeMillis(), title = "${st.appLabel ?: "?"} · $kindLabel",
            packageName = st.packageName, kind = "text", pathsJson = "[]", imageCount = 0, text = body))
        dao.setInbox(st.id, id)
        return id
    }

    /**
     * For captures nobody looks at as they happen (開啟時, 畫面變化, 快捷開關): book what reads cleanly when
     * 「認得出的交易直接記賬」 is on, and hand lines with money no rule could read to 管家 — once per week per text.
     */
    suspend fun autoProcess(st: ScreenTextEntity) {
        val cfg = config.cfg.value
        val r = review(st)
        if (cfg.autoBook && r.toBook.isNotEmpty()) book(st, r.toBook)
        if (cfg.toButler && r.unreadable.isNotEmpty()) {
            val body = r.unreadable.joinToString("\n")
            val recent = ledger.dao.textInboxSince(System.currentTimeMillis() - 7L * 86_400_000)
            if (recent.none { it.packageName == st.packageName && it.text?.contains(body) == true }) toButler(st, st.lines)
        }
    }

    fun dayRange(d: LocalDate): Pair<Long, Long> = d.atStartOfDay(zone).toInstant().toEpochMilli() to d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

    companion object {
        const val PURGE_AFTER_MS = 30L * 86_400_000
    }
}
