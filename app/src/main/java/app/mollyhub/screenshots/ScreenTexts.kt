package app.mollyhub.screenshots

import android.content.Context
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * 抓文字: the text on screen of an app that refuses screenshots (banking, wallets…), read from the accessibility
 * tree. Everything on the screen is kept, payment or not (raw capture, like a screenshot).
 */
@Entity(tableName = "screen_texts", indices = [Index("takenAt"), Index("packageName")])
data class ScreenTextEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val takenAt: Long,
    val packageName: String?,
    val appLabel: String?,
    /** open (開啟時) / change (畫面變化) / manual (快捷開關) / page (整頁) / long (流水賬長截圖) / frames (連續) / secure (截圖被拒時順手存的字) */
    val trigger: String,
    /** Lines top to bottom, joined with \n. */
    val text: String,
    val lineCount: Int,
    /** How many screens were read and joined (1 unless scrolled). */
    val screens: Int = 1,
    val openedAt: Long? = null,
    /** Entries recorded from this text. */
    val booked: Int = 0,
    /** Handed to 管家 as a 收件匣 item. */
    val inboxId: Long? = null,
) {
    val lines get() = text.split('\n')
}

@Dao
interface ScreenTextDao {
    @Insert suspend fun insert(t: ScreenTextEntity): Long
    @Query("SELECT * FROM screen_texts WHERE takenAt >= :from AND takenAt < :to ORDER BY takenAt DESC")
    fun observeRange(from: Long, to: Long): Flow<List<ScreenTextEntity>>
    @Query("SELECT * FROM screen_texts WHERE takenAt >= :from AND takenAt < :to ORDER BY takenAt DESC LIMIT :limit")
    suspend fun range(from: Long, to: Long, limit: Int): List<ScreenTextEntity>
    @Query("SELECT ((takenAt + :offsetMs) / 86400000) AS day, COUNT(*) AS count FROM screen_texts WHERE takenAt >= :from AND takenAt < :to GROUP BY day")
    fun observeDayCounts(from: Long, to: Long, offsetMs: Long): Flow<List<app.mollyhub.data.DayCount>>
    @Query("SELECT * FROM screen_texts WHERE id = :id") suspend fun get(id: Long): ScreenTextEntity?
    @Query("SELECT * FROM screen_texts WHERE id = :id") fun observe(id: Long): Flow<ScreenTextEntity?>
    @Query("SELECT * FROM screen_texts WHERE packageName = :pkg AND openedAt = :openedAt ORDER BY takenAt")
    suspend fun sameOpen(pkg: String, openedAt: Long): List<ScreenTextEntity>
    @Query("UPDATE screen_texts SET booked = :n WHERE id = :id") suspend fun setBooked(id: Long, n: Int)
    @Query("UPDATE screen_texts SET inboxId = :inboxId WHERE id = :id") suspend fun setInbox(id: Long, inboxId: Long)
    @Query("DELETE FROM screen_texts WHERE id IN (:ids)") suspend fun deleteIds(ids: List<Long>)
    /** 30 days on, only what was booked or handed to 管家 stays. */
    @Query("DELETE FROM screen_texts WHERE takenAt < :before AND booked = 0 AND inboxId IS NULL") suspend fun purge(before: Long)
    @Query("SELECT COUNT(*) FROM screen_texts") suspend fun count(): Int
}

/** Reads the screen as lines: visible text sorted top to bottom, pieces on the same row joined left to right. */
object ScreenTextReader {
    private class Piece(val text: String, val top: Int, val bottom: Int, val left: Int) { val cy get() = (top + bottom) / 2 }

    fun read(root: AccessibilityNodeInfo?): List<String> {
        root ?: return emptyList()
        val pieces = ArrayList<Piece>()
        val seen = HashSet<String>()
        val stack = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
        val r = Rect()
        var visited = 0
        while (stack.isNotEmpty() && visited < 5000) {
            val n = stack.removeLast(); visited++
            if (n.isVisibleToUser && !n.isPassword) {
                val t = n.text?.toString()?.trim().orEmpty()
                val cd = n.contentDescription?.toString()?.trim().orEmpty()
                val s = t.ifEmpty { if (n.childCount == 0) cd else "" }
                if (s.isNotEmpty()) {
                    n.getBoundsInScreen(r)
                    if (r.height() > 0 && seen.add("$s@${r.left},${r.top}")) pieces += Piece(s.replace('\n', ' '), r.top, r.bottom, r.left)
                }
            }
            for (i in n.childCount - 1 downTo 0) n.getChild(i)?.let { stack.add(it) }
        }
        pieces.sortWith(compareBy({ it.cy }, { it.left }))
        val rows = ArrayList<MutableList<Piece>>()
        for (p in pieces) {
            val row = rows.lastOrNull()
            val h = row?.let { minOf(it.first().bottom - it.first().top, p.bottom - p.top) } ?: 0
            if (row != null && kotlin.math.abs(row.first().cy - p.cy) <= h / 2) row += p else rows += mutableListOf(p)
        }
        return rows.map { row -> row.sortedBy { it.left }.joinToString("  ") { it.text } }.filter { it.isNotBlank() }
    }
}

/** 截圖 › 抓文字 settings, plus which apps refused a screenshot lately (for 「建議加入」). */
class TextConfigStore(context: Context) {
    data class Cfg(
        val apps: Set<String> = emptySet(),
        val onOpen: Boolean = true,
        val onChange: Boolean = true,
        /** 認得出的交易直接記賬 */
        val autoBook: Boolean = true,
        /** 認不出的交給管家 */
        val toButler: Boolean = true,
        /** Apps the user said no to in 「建議加入」. */
        val dismissed: Set<String> = emptySet(),
    )

    private val prefs = context.getSharedPreferences("screen_text", Context.MODE_PRIVATE)
    private val _cfg = MutableStateFlow(load())
    val cfg: StateFlow<Cfg> = _cfg
    private val _refused = MutableStateFlow(loadRefused())
    /** package → times a screenshot was refused as a secure screen in the last 7 days */
    val refused: StateFlow<Map<String, Int>> = _refused

    private fun load() = Cfg(
        apps = prefs.getStringSet("apps", emptySet())!!.toSet(),
        onOpen = prefs.getBoolean("on_open", true), onChange = prefs.getBoolean("on_change", true),
        autoBook = prefs.getBoolean("auto_book", true), toButler = prefs.getBoolean("to_butler", true),
        dismissed = prefs.getStringSet("dismissed", emptySet())!!.toSet(),
    )

    fun update(f: (Cfg) -> Cfg) {
        val n = f(_cfg.value)
        prefs.edit().putStringSet("apps", n.apps).putBoolean("on_open", n.onOpen).putBoolean("on_change", n.onChange)
            .putBoolean("auto_book", n.autoBook).putBoolean("to_butler", n.toButler).putStringSet("dismissed", n.dismissed).apply()
        _cfg.value = n
    }

    private fun refusedTimes(): MutableMap<String, MutableList<Long>> = runCatching {
        val o = JSONObject(prefs.getString("refused", "{}")!!)
        o.keys().asSequence().associateWith { k -> o.getJSONArray(k).let { a -> MutableList(a.length()) { a.getLong(it) } } }.toMutableMap()
    }.getOrDefault(mutableMapOf())

    private fun loadRefused(): Map<String, Int> {
        val since = System.currentTimeMillis() - WEEK
        return refusedTimes().mapValues { (_, v) -> v.count { it >= since } }.filterValues { it > 0 }
    }

    /** The system refused a screenshot of [pkg] because the screen is marked secure. */
    fun noteRefused(pkg: String) {
        val now = System.currentTimeMillis()
        val m = refusedTimes()
        val l = m.getOrPut(pkg) { mutableListOf() }
        if (l.lastOrNull()?.let { now - it < 60_000 } == true) return // one per minute is enough
        l += now
        m.forEach { (_, v) -> v.removeAll { it < now - WEEK } }
        prefs.edit().putString("refused", JSONObject().apply { m.filterValues { it.isNotEmpty() }.forEach { (k, v) -> put(k, JSONArray(v)) } }.toString()).apply()
        _refused.value = loadRefused()
    }

    companion object { const val WEEK = 7L * 86_400_000 }
}
