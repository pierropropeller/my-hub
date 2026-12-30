package app.mollyhub.ledger

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** One line of the 流水賬. [amount] is always positive; [direction] says which way it went. */
@Entity(tableName = "ledger_entries", indices = [Index("at"), Index("notificationId"), Index("inboxId")])
data class LedgerEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    val name: String,
    val amount: Double,
    /** ISO code: HKD, CNY, JPY… */
    val currency: String = "HKD",
    /** The HKD amount. Same as [amount] for HKD; for other currencies set once the bank shows it. */
    val hkd: Double? = null,
    /** out = 支出, in = 收入 */
    val direction: String = OUT,
    /** Between two of the user's own accounts: shown, synced, but not counted as spending or income. */
    val internal: Boolean = false,
    /** Foreign spending waiting for the HKD amount (待結算). */
    val pending: Boolean = false,
    val category: String? = null,
    val account: String? = null,
    val note: String? = null,
    /** notif, shot, manual, mcp */
    val source: String = SRC_MANUAL,
    val notificationId: Long? = null,
    val inboxId: Long? = null,
    val ruleId: Long? = null,
    /** rule, butler (管家 through MCP) or me */
    val createdBy: String = BY_ME,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val notionPageId: String? = null,
    val notionSyncedAt: Long? = null,
    /** Deleted on the phone; the Notion page still has to be archived. */
    val deleted: Boolean = false,
    /** Read from 截圖 › 抓文字 (screen_texts.id). */
    val screenTextId: Long? = null,
) {
    /** Signed HKD for totals: spending negative, income positive. Null when not countable in HKD yet. */
    fun signedHkd(): Double? {
        if (internal) return null
        val v = hkdValue() ?: return null
        return if (direction == IN) v else -v
    }

    fun hkdValue(): Double? = if (currency == "HKD") amount else hkd

    companion object {
        const val OUT = "out"
        const val IN = "in"
        const val SRC_NOTIF = "notif"
        const val SRC_SHOT = "shot"
        const val SRC_MANUAL = "manual"
        const val SRC_MCP = "mcp"
        const val SRC_TEXT = "text"
        const val BY_RULE = "rule"
        const val BY_BUTLER = "butler"
        const val BY_ME = "me"
    }
}

/**
 * Reads a payment notification. [pattern] is a regex with named groups 對手 / 幣種 / 金額 (and optional 方向);
 * English names party / currency / amount / dir work too. [exceptionsJson] is checked top to bottom.
 */
@Entity(tableName = "ledger_rules")
data class LedgerRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Null = any source app. */
    val packageName: String?,
    val pattern: String,
    /** out, in, or auto (from the 方向 group: 收/入/退 → in). */
    val direction: String = "out",
    /** Used when the pattern has no 幣種 group. */
    val currency: String = "HKD",
    /** Null = the 對手 text. May contain {對手}. */
    val nameTemplate: String? = null,
    val category: String? = null,
    val account: String? = null,
    val exceptionsJson: String = "[]",
    val createdBy: String = LedgerEntryEntity.BY_ME,
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val hits: Int = 0,
    val lastHitAt: Long? = null,
    /** record = 記一筆 (tier ①); skip = 不是收付款, nothing is recorded and it never reaches 未分類 (tier ②). */
    @ColumnInfo(defaultValue = "record") val action: String = RECORD,
    /** Only notifications posted to this Android channel. Null = any channel. */
    val channel: String? = null,
) {
    val isSkip get() = action == SKIP

    companion object {
        const val RECORD = "record"
        const val SKIP = "skip"
        /** Made from a 未分類 item by tapping (誤判修正). */
        const val BY_FIX = "fix"
    }
}

/** One time a rule matched; used for the 7 日 counts. Rows older than 30 days are pruned. */
@Entity(tableName = "ledger_rule_hits", indices = [Index("ruleId"), Index("at")])
data class LedgerRuleHitEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ruleId: Long,
    val at: Long,
)

data class RuleHitCount(val ruleId: Long, val n: Int)

/** A payment-looking notification from a source app that no rule could read. 管家 handles these via MCP. */
@Entity(tableName = "ledger_pending", indices = [Index(value = ["notificationId"], unique = true), Index("status")])
data class LedgerPendingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val notificationId: Long,
    val at: Long,
    val packageName: String,
    val appLabel: String,
    val text: String,
    /** The Android channel the notification came in on (grouping, skip rules). */
    val channel: String? = null,
    /** todo, recorded, rule, not_payment, skipped */
    val status: String = TODO,
    val result: String? = null,
    val resolvedBy: String? = null,
    val resolvedAt: Long? = null,
) {
    companion object {
        const val TODO = "todo"
    }
}

/** Screenshots waiting for 管家 to read (輔助截圖 or uploads). Images are deleted 30 days after processing. */
@Entity(tableName = "ledger_inbox", indices = [Index("status")])
data class LedgerInboxEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val createdAt: Long,
    val title: String,
    val packageName: String?,
    /** long (stitched), frames (continuous), upload */
    val kind: String,
    /** JSON array of absolute file paths; empty once the images are deleted. */
    val pathsJson: String,
    val imageCount: Int,
    /** todo or done */
    val status: String = "todo",
    val result: String? = null,
    val added: Int = 0,
    val duplicates: Int = 0,
    val processedAt: Long? = null,
    /** kind = text: lines read from a screen that refused screenshots (no images). */
    val text: String? = null,
)

data class LedgerTotals(val spent: Double, val income: Double)

@Dao
interface LedgerDao {
    @Insert suspend fun insert(e: LedgerEntryEntity): Long
    @Update suspend fun update(e: LedgerEntryEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertAll(list: List<LedgerEntryEntity>)
    @Query("SELECT * FROM ledger_entries WHERE name = :name AND category IS NULL AND deleted = 0 AND internal = 0") suspend fun uncategorisedNamed(name: String): List<LedgerEntryEntity>
    @Query("SELECT * FROM ledger_entries WHERE id = :id") suspend fun get(id: Long): LedgerEntryEntity?
    @Query("SELECT * FROM ledger_entries WHERE id = :id") fun observe(id: Long): Flow<LedgerEntryEntity?>
    @Query("SELECT category AS name, COUNT(*) AS n FROM ledger_entries WHERE deleted = 0 AND category IS NOT NULL GROUP BY category")
    suspend fun categoryUse(): List<NameCount>
    @Query("SELECT * FROM ledger_entries WHERE deleted = 0 AND at >= :from AND at < :to ORDER BY at DESC")
    fun observeRange(from: Long, to: Long): Flow<List<LedgerEntryEntity>>
    @Query("SELECT * FROM ledger_entries WHERE deleted = 0 AND at >= :from AND at < :to ORDER BY at DESC LIMIT :limit")
    suspend fun range(from: Long, to: Long, limit: Int): List<LedgerEntryEntity>
    @Query("SELECT * FROM ledger_entries WHERE deleted = 0 ORDER BY at DESC")
    suspend fun allLive(): List<LedgerEntryEntity>
    @Query("SELECT * FROM ledger_entries WHERE deleted = 0 AND notificationId = :nid LIMIT 1")
    suspend fun byNotification(nid: Long): LedgerEntryEntity?
    @Query("SELECT * FROM ledger_entries WHERE deleted = 0 AND at >= :from AND at < :to AND ABS(amount - :amount) < 0.005")
    suspend fun sameAmount(from: Long, to: Long, amount: Double): List<LedgerEntryEntity>
    @Query("SELECT * FROM ledger_entries WHERE deleted = 0 AND screenTextId = :id ORDER BY at DESC")
    suspend fun byScreenText(id: Long): List<LedgerEntryEntity>
    @Query("SELECT * FROM ledger_entries WHERE deleted = 0 AND screenTextId = :id ORDER BY at DESC")
    fun observeByScreenText(id: Long): Flow<List<LedgerEntryEntity>>
    @Query("SELECT * FROM ledger_inbox WHERE kind = 'text' AND createdAt >= :since") suspend fun textInboxSince(since: Long): List<LedgerInboxEntity>
    @Query("SELECT * FROM ledger_entries WHERE deleted = 0 AND inboxId = :inboxId ORDER BY at DESC")
    suspend fun byInbox(inboxId: Long): List<LedgerEntryEntity>
    @Query("SELECT * FROM ledger_entries WHERE deleted = 1 OR notionSyncedAt IS NULL OR updatedAt > notionSyncedAt ORDER BY at LIMIT :limit")
    suspend fun needingNotion(limit: Int): List<LedgerEntryEntity>
    @Query("UPDATE ledger_entries SET notionPageId = :pageId, notionSyncedAt = :at WHERE id = :id")
    suspend fun markSynced(id: Long, pageId: String?, at: Long)
    @Query("DELETE FROM ledger_entries WHERE id = :id") suspend fun hardDelete(id: Long)
    @Query("SELECT COUNT(*) FROM ledger_entries WHERE deleted = 0") suspend fun count(): Int
    @Query("SELECT COUNT(*) FROM ledger_pending") suspend fun pendingCount(): Int

    @Insert suspend fun insertRule(r: LedgerRuleEntity): Long
    @Update suspend fun updateRule(r: LedgerRuleEntity)
    @Query("DELETE FROM ledger_rules WHERE id = :id") suspend fun deleteRule(id: Long)
    @Query("SELECT * FROM ledger_rules ORDER BY id") suspend fun rules(): List<LedgerRuleEntity>
    @Query("SELECT * FROM ledger_rules ORDER BY id") fun observeRules(): Flow<List<LedgerRuleEntity>>
    @Query("SELECT * FROM ledger_rules WHERE id = :id") suspend fun rule(id: Long): LedgerRuleEntity?
    @Query("UPDATE ledger_rules SET hits = hits + 1, lastHitAt = :at WHERE id = :id") suspend fun hit(id: Long, at: Long)
    @Insert suspend fun insertHit(h: LedgerRuleHitEntity)
    @Query("DELETE FROM ledger_rule_hits WHERE at < :before") suspend fun pruneHits(before: Long)
    @Query("SELECT ruleId, COUNT(*) AS n FROM ledger_rule_hits WHERE at >= :since GROUP BY ruleId") fun observeHitsSince(since: Long): Flow<List<RuleHitCount>>

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertPending(p: LedgerPendingEntity): Long
    @Update suspend fun updatePending(p: LedgerPendingEntity)
    @Query("SELECT * FROM ledger_pending WHERE id = :id") suspend fun pending(id: Long): LedgerPendingEntity?
    @Query("SELECT * FROM ledger_pending WHERE (:status IS NULL AND status != 'todo') OR status = :status ORDER BY at DESC LIMIT :limit")
    suspend fun pendingList(status: String?, limit: Int): List<LedgerPendingEntity>
    @Query("SELECT * FROM ledger_pending WHERE status = 'todo' ORDER BY at DESC") fun observeTodo(): Flow<List<LedgerPendingEntity>>
    @Query("SELECT * FROM ledger_pending WHERE status != 'todo' ORDER BY COALESCE(resolvedAt, at) DESC LIMIT 100") fun observeDone(): Flow<List<LedgerPendingEntity>>
    @Query("SELECT * FROM ledger_pending ORDER BY id") suspend fun allPending(): List<LedgerPendingEntity>

    @Insert suspend fun insertInbox(i: LedgerInboxEntity): Long
    @Update suspend fun updateInbox(i: LedgerInboxEntity)
    @Query("SELECT * FROM ledger_inbox WHERE id = :id") suspend fun inbox(id: Long): LedgerInboxEntity?
    @Query("SELECT * FROM ledger_inbox WHERE status = :status ORDER BY createdAt DESC LIMIT :limit") suspend fun inboxList(status: String, limit: Int): List<LedgerInboxEntity>
    @Query("SELECT * FROM ledger_inbox WHERE status = 'todo' ORDER BY createdAt DESC") fun observeInboxTodo(): Flow<List<LedgerInboxEntity>>
    @Query("SELECT * FROM ledger_inbox WHERE status = 'done' ORDER BY processedAt DESC LIMIT 100") fun observeInboxDone(): Flow<List<LedgerInboxEntity>>
    @Query("SELECT * FROM ledger_inbox WHERE status = 'done' AND processedAt < :before AND pathsJson != '[]'") suspend fun inboxToPurge(before: Long): List<LedgerInboxEntity>
    @Query("DELETE FROM ledger_inbox WHERE id = :id") suspend fun deleteInbox(id: Long)
    @Query("SELECT * FROM ledger_inbox ORDER BY id") suspend fun allInbox(): List<LedgerInboxEntity>

    // ---- backup / restore ----
    @Query("SELECT * FROM ledger_entries WHERE notionPageId = :pageId LIMIT 1") suspend fun byNotionPage(pageId: String): LedgerEntryEntity?
    @Query("SELECT * FROM ledger_entries WHERE deleted = 0 AND at >= :from AND at < :to AND name = :name AND ABS(amount - :amount) < 0.005 LIMIT 1")
    suspend fun findSame(from: Long, to: Long, name: String, amount: Double): LedgerEntryEntity?
    @Query("DELETE FROM ledger_entries") suspend fun clearEntries()
    @Query("DELETE FROM ledger_rules") suspend fun clearRules()
    @Query("DELETE FROM ledger_pending") suspend fun clearPending()
    @Query("DELETE FROM ledger_inbox") suspend fun clearInbox()
    @Query("SELECT * FROM ledger_entries ORDER BY id") suspend fun allEntries(): List<LedgerEntryEntity>
}

data class NameCount(val name: String, val n: Int)
