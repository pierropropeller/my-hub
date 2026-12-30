package app.mollyhub.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface NotificationDao {
    @Insert
    suspend fun insert(n: NotificationEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<NotificationEntity>)

    @Query("SELECT * FROM notifications WHERE sbnKey = :key ORDER BY postedAt DESC, id DESC LIMIT 1")
    suspend fun latestForKey(key: String): NotificationEntity?

    @Query("SELECT * FROM notifications WHERE packageName = :pkg AND postedAt >= :since ORDER BY postedAt DESC LIMIT 50")
    suspend fun recentForPackage(pkg: String, since: Long): List<NotificationEntity>

    @Query("SELECT * FROM notifications WHERE postedAt >= :from AND postedAt < :to AND packageName IN (:pkgs) ORDER BY postedAt, id")
    suspend fun forPackages(pkgs: List<String>, from: Long, to: Long): List<NotificationEntity>
    @Query("SELECT * FROM notifications WHERE postedAt >= :from AND postedAt < :to AND takeoverChannel = :channel ORDER BY postedAt, id")
    suspend fun forChannel(channel: String, from: Long, to: Long): List<NotificationEntity>

    @Query("SELECT * FROM notifications WHERE postedAt >= :from AND postedAt < :to ORDER BY postedAt DESC, id DESC")
    fun observeRange(from: Long, to: Long): Flow<List<NotificationEntity>>

    @Query("SELECT packageName, MAX(appLabel) AS appLabel, COUNT(*) AS count FROM notifications WHERE postedAt >= :from GROUP BY packageName ORDER BY count DESC")
    suspend fun appCounts(from: Long): List<AppCount>

    @Query("SELECT categoryId, COUNT(*) AS count FROM notifications WHERE postedAt >= :from AND postedAt < :to GROUP BY categoryId")
    fun observeCategoryCounts(from: Long, to: Long): Flow<List<CategoryCount>>

    /** Counts per local day; [offsetMs] is the time-zone offset so days split at local midnight. */
    @Query("SELECT ((postedAt + :offsetMs) / 86400000) AS day, COUNT(*) AS count FROM notifications WHERE postedAt >= :from AND postedAt < :to GROUP BY day")
    fun observeDayCounts(from: Long, to: Long, offsetMs: Long): Flow<List<DayCount>>

    @Query("SELECT * FROM notifications WHERE id IN (:ids)")
    suspend fun byIds(ids: List<Long>): List<NotificationEntity>

    /** Free-form query for MCP: all filters optional. */
    @Query(
        "SELECT * FROM notifications WHERE postedAt >= :from AND postedAt < :to " +
            "AND (:pkg IS NULL OR packageName = :pkg OR appLabel LIKE :pkg) " +
            "AND (:categoryId IS NULL OR categoryId = :categoryId) " +
            "AND (:text IS NULL OR title LIKE :text OR text LIKE :text OR bigText LIKE :text OR conversationTitle LIKE :text) " +
            "AND (:route IS NULL OR route = :route) AND (:channel IS NULL OR takeoverChannel = :channel) " +
            "ORDER BY postedAt DESC LIMIT :limit"
    )
    suspend fun search(
        from: Long, to: Long, pkg: String?, categoryId: Long?, text: String?, limit: Int,
        route: String? = null, channel: String? = null,
    ): List<NotificationEntity>

    @Query("SELECT * FROM notifications WHERE notionSyncedAt IS NULL ORDER BY postedAt LIMIT :limit")
    suspend fun unsynced(limit: Int): List<NotificationEntity>

    @Query("UPDATE notifications SET notionSyncedAt = :at WHERE id IN (:ids)")
    suspend fun markSynced(ids: List<Long>, at: Long)

    @Query("SELECT COUNT(*) FROM notifications")
    suspend fun count(): Int

    /** Rows already mirrored to Notion (notionSyncedAt 0 means "deliberately not mirrored"). */
    @Query("SELECT COUNT(*) FROM notifications WHERE notionSyncedAt > 0")
    suspend fun countInNotion(): Int

    /** Same app and title (or app name when there was no title) within a time window: used to dedupe Notion restores. */
    @Query("SELECT COUNT(*) FROM notifications WHERE postedAt BETWEEN :from AND :to AND appLabel = :app AND COALESCE(title, appLabel) = :title")
    suspend fun countLike(from: Long, to: Long, app: String, title: String): Int

    @Query("SELECT * FROM notifications WHERE id > :afterId ORDER BY id LIMIT :limit")
    suspend fun page(afterId: Long, limit: Int): List<NotificationEntity>

    @Query("SELECT COUNT(*) FROM notifications WHERE sbnKey = :key AND postedAt = :postedAt AND contentHash = :hash")
    suspend fun countSame(key: String, postedAt: Long, hash: String): Int

    @Query("SELECT MIN(postedAt) FROM notifications")
    suspend fun firstPostedAt(): Long?

    @Query("DELETE FROM notifications")
    suspend fun clearAll()

    @Query("SELECT MAX(postedAt) FROM notifications")
    suspend fun lastPostedAt(): Long?

    @Query("DELETE FROM notifications WHERE id IN (:ids)")
    suspend fun deleteIds(ids: List<Long>)

    @Query("UPDATE notifications SET categoryId = :categoryId WHERE packageName = :pkg")
    suspend fun setCategoryForPackage(pkg: String, categoryId: Long)

    @Query("UPDATE notifications SET categoryId = :to WHERE categoryId = :from")
    suspend fun moveCategory(from: Long, to: Long)
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories ORDER BY sortOrder, id")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY sortOrder, id")
    suspend fun all(): List<CategoryEntity>

    @Query("SELECT COUNT(*) FROM categories")
    suspend fun count(): Int

    @Insert
    suspend fun insert(c: CategoryEntity): Long

    @Insert
    suspend fun insertAll(list: List<CategoryEntity>)

    @Update
    suspend fun update(c: CategoryEntity)

    @Query("DELETE FROM categories WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM categories")
    suspend fun clearAll()
}

@Dao
interface AppDao {
    @Query("SELECT * FROM apps WHERE packageName = :pkg")
    suspend fun get(pkg: String): AppEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(a: AppEntity)

    @Query("SELECT * FROM apps ORDER BY label COLLATE NOCASE")
    fun observeAll(): Flow<List<AppEntity>>

    @Query("SELECT * FROM apps")
    suspend fun all(): List<AppEntity>

    @Query("DELETE FROM apps")
    suspend fun clearAll()

    @Query("UPDATE apps SET manualCategoryId = :categoryId WHERE packageName = :pkg")
    suspend fun setManual(pkg: String, categoryId: Long?)

    @Query("UPDATE apps SET manualCategoryId = NULL WHERE manualCategoryId = :categoryId")
    suspend fun clearManualFor(categoryId: Long)

    @Query("UPDATE apps SET autoCategoryId = :to WHERE autoCategoryId = :from")
    suspend fun moveAuto(from: Long, to: Long)

    @Transaction
    suspend fun touch(pkg: String, label: String, autoCategoryId: Long, now: Long) {
        val old = get(pkg)
        upsert(
            AppEntity(
                packageName = pkg,
                label = label,
                manualCategoryId = old?.manualCategoryId,
                autoCategoryId = autoCategoryId,
                lastSeenAt = now,
                notificationCount = (old?.notificationCount ?: 0) + 1,
            )
        )
    }
}
