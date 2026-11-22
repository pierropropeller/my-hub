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

    @Query("SELECT * FROM notifications WHERE postedAt >= :from AND postedAt < :to ORDER BY postedAt DESC, id DESC")
    fun observeRange(from: Long, to: Long): Flow<List<NotificationEntity>>

    @Query("SELECT categoryId, COUNT(*) AS count FROM notifications WHERE postedAt >= :from AND postedAt < :to GROUP BY categoryId")
    fun observeCategoryCounts(from: Long, to: Long): Flow<List<CategoryCount>>

    /** Counts per local day; [offsetMs] is the time-zone offset so days split at local midnight. */
    @Query("SELECT ((postedAt + :offsetMs) / 86400000) AS day, COUNT(*) AS count FROM notifications WHERE postedAt >= :from AND postedAt < :to GROUP BY day")
    fun observeDayCounts(from: Long, to: Long, offsetMs: Long): Flow<List<DayCount>>

    @Query("SELECT * FROM notifications WHERE id IN (:ids)")
    suspend fun byIds(ids: List<Long>): List<NotificationEntity>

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
