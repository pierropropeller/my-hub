package app.mollyhub.wish

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** 物慾清單 (boards 49–49c): slow, not-urgent wants. Not part of the ledger or its stats. Phone only. */
@Entity(tableName = "wishes")
data class WishEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val note: String? = null,
    /** Rough price in [currency]. */
    val price: Double? = null,
    /** ISO code: HKD, CNY, JPY, TWD, USD… */
    val currency: String = "HKD",
    val link: String? = null,
    /** 想要程度 0–100: how full the heart is. */
    val love: Int = 50,
    /** Cover icon (24×24 stroke path, Lucide) used while there is no photo. */
    val icon: String? = null,
    /** TagColors swatch name for the icon cover. */
    val color: String = "粉",
    /** Photo file names under files/wish, newline separated; the first is the cover. */
    val photos: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val boughtAt: Long? = null,
    /** The 流水賬 entry it was bought with, if linked. */
    val ledgerEntryId: Long? = null,
    /** me | mcp */
    val source: String = "me",
    /** User-made categories (board 49f), newline separated; an item can have several. */
    @ColumnInfo(defaultValue = "") val categories: String = "",
    /** 拔草: gave up wanting it (12/15). Null while wanted or bought. */
    val pulledAt: Long? = null,
    /** Its row in the Notion 物慾 database, once pushed. */
    val notionPageId: String? = null,
    /** [updatedAt] at the last push; behind it = needs pushing. */
    @ColumnInfo(defaultValue = "0") val notionSyncedAt: Long = 0,
) {
    val categoryList: List<String> get() = categories.split('\n').filter { it.isNotBlank() }
    val photoList: List<String> get() = photos.split('\n').filter { it.isNotBlank() }
    val bought: Boolean get() = boughtAt != null
    val pulled: Boolean get() = pulledAt != null && boughtAt == null
    val wanted: Boolean get() = boughtAt == null && pulledAt == null
}

@Dao
interface WishDao {
    @Query("SELECT * FROM wishes ORDER BY createdAt DESC") fun observeAll(): Flow<List<WishEntity>>
    @Query("SELECT * FROM wishes ORDER BY createdAt DESC") suspend fun all(): List<WishEntity>
    @Query("SELECT * FROM wishes WHERE id = :id") fun observe(id: Long): Flow<WishEntity?>
    @Query("SELECT * FROM wishes WHERE id = :id") suspend fun get(id: Long): WishEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(w: WishEntity): Long
    @Query("DELETE FROM wishes WHERE id = :id") suspend fun delete(id: Long)
    @Query("SELECT * FROM wishes WHERE notionSyncedAt < updatedAt ORDER BY id LIMIT :n") suspend fun needingNotion(n: Int): List<WishEntity>
    @Query("UPDATE wishes SET notionPageId = :page, notionSyncedAt = :at WHERE id = :id") suspend fun markSynced(id: Long, page: String, at: Long)
    @Query("SELECT * FROM wishes WHERE notionPageId = :page LIMIT 1") suspend fun byNotionPage(page: String): WishEntity?
}

object WishMoney {
    /** Rough HKD rates, only for the 「≈ HK$」 hints and the list total. */
    val rates = mapOf(
        "HKD" to 1.0, "CNY" to 1.08, "JPY" to 0.052, "TWD" to 0.24, "USD" to 7.8, "EUR" to 8.4,
        "GBP" to 9.9, "KRW" to 0.0056, "THB" to 0.22, "MOP" to 0.97, "SGD" to 5.8,
    )
    val main = listOf("HKD" to "港幣", "CNY" to "人民幣", "JPY" to "日元")
    val others = listOf("TWD" to "新台幣", "USD" to "美元", "EUR" to "歐元", "GBP" to "英鎊", "KRW" to "韓圜", "THB" to "泰銖", "MOP" to "澳門幣", "SGD" to "新加坡元")

    fun hkd(price: Double?, currency: String): Double? = price?.let { p -> rates[currency]?.let { p * it } }
    fun label(currency: String) = when (currency) { "HKD" -> "HK$"; "CNY" -> "RMB "; else -> "$currency " }
    fun text(price: Double?, currency: String): String? = price?.let {
        label(currency) + if (it % 1.0 == 0.0 || currency == "JPY" || currency == "KRW") "%,.0f".format(it) else "%,.2f".format(it)
    }
    fun normalize(c: String?): String = when (c?.trim()?.uppercase()) {
        null, "", "HK$", "$", "港幣", "HKD" -> "HKD"
        "RMB", "CNY", "人民幣", "¥" -> "CNY"
        "JPY", "円", "日元", "日圓" -> "JPY"
        else -> c.trim().uppercase()
    }
}

object WishLove {
    fun label(love: Int) = when {
        love >= 85 -> "好想要好想要"
        love >= 60 -> "幾想要"
        love >= 30 -> "有啲想"
        else -> "一點點"
    }
}

/** Wish-list prefs: the user's own categories (49f) and the 常用 cover icons (49d, newest first, max 8). */
object WishPrefs {
    /** Notion pages of deleted wishes, archived on the next push. */
    fun notionTrash(c: Context): List<String> = p(c).getString("notion_trash", null)?.split('\n')?.filter { it.isNotBlank() } ?: emptyList()
    fun setNotionTrash(c: Context, l: List<String>) = p(c).edit().putString("notion_trash", l.distinct().joinToString("\n")).apply()
    const val RECENT_MAX = 8
    val DEFAULT_RECENT = listOf("umbrella", "shopping-bag", "shirt", "footprints", "headphones", "book-open", "camera", "gem")
    private fun p(c: Context) = c.getSharedPreferences("wish", Context.MODE_PRIVATE)
    fun categories(c: Context): List<String> = p(c).getString("cats", null)?.split('\n')?.filter { it.isNotBlank() } ?: emptyList()
    fun setCategories(c: Context, list: List<String>) = p(c).edit().putString("cats", list.distinct().joinToString("\n")).apply()
    fun recent(c: Context): List<String> = p(c).getString("recent", null)?.split('\n')?.filter { it.isNotBlank() } ?: DEFAULT_RECENT
    /** First in, last out: the new one goes first and the oldest drops off past [RECENT_MAX]. */
    fun pushRecent(c: Context, name: String): List<String> =
        (listOf(name) + recent(c).filter { it != name }).take(RECENT_MAX).also { p(c).edit().putString("recent", it.joinToString("\n")).apply() }
}
