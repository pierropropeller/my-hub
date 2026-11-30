package app.mollyhub.screenshots

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "screenshots", indices = [Index("takenAt")])
data class ScreenshotEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val takenAt: Long,
    val packageName: String?,
    val appLabel: String?,
    /** open / interval / daily / manual */
    val trigger: String,
    /** Absolute path of the JPEG on the phone; null once deleted from the phone only. */
    val path: String?,
    val width: Int,
    val height: Int,
    val ocrText: String? = null,
    val notionSyncedAt: Long? = null,
    /** Notion image block id, so 「兩邊都刪」 can remove it there too. */
    val notionBlockId: String? = null,
    /** For "open" shots: when the app came to the front, so the shot can show "+0.5s". */
    val openedAt: Long? = null,
    /** Text read from the screen's accessibility tree at the same moment (searchable, no OCR needed). */
    val screenText: String? = null,
)

@Dao
interface ScreenshotDao {
    @Insert
    suspend fun insert(s: ScreenshotEntity): Long

    @Query("SELECT * FROM screenshots WHERE takenAt >= :from AND takenAt < :to ORDER BY takenAt DESC")
    fun observeRange(from: Long, to: Long): Flow<List<ScreenshotEntity>>

    @Query("SELECT * FROM screenshots WHERE takenAt >= :from AND takenAt < :to ORDER BY takenAt DESC LIMIT :limit")
    suspend fun range(from: Long, to: Long, limit: Int): List<ScreenshotEntity>

    @Query("SELECT ((takenAt + :offsetMs) / 86400000) AS day, COUNT(*) AS count FROM screenshots WHERE takenAt >= :from AND takenAt < :to GROUP BY day")
    fun observeDayCounts(from: Long, to: Long, offsetMs: Long): Flow<List<app.mollyhub.data.DayCount>>

    @Query("SELECT * FROM screenshots WHERE id = :id")
    suspend fun get(id: Long): ScreenshotEntity?

    @Query("SELECT * FROM screenshots WHERE id IN (:ids)")
    suspend fun byIds(ids: List<Long>): List<ScreenshotEntity>

    @Query("DELETE FROM screenshots WHERE id IN (:ids)")
    suspend fun deleteIds(ids: List<Long>)

    @Query("UPDATE screenshots SET path = NULL WHERE id IN (:ids)")
    suspend fun clearPaths(ids: List<Long>)

    @Query("UPDATE screenshots SET ocrText = :text WHERE id = :id")
    suspend fun setOcr(id: Long, text: String)

    @Query("SELECT * FROM screenshots WHERE ocrText IS NULL AND path IS NOT NULL ORDER BY takenAt DESC LIMIT :limit")
    suspend fun needingOcr(limit: Int): List<ScreenshotEntity>

    @Query("SELECT * FROM screenshots WHERE notionSyncedAt IS NULL AND path IS NOT NULL ORDER BY takenAt LIMIT :limit")
    suspend fun unsynced(limit: Int): List<ScreenshotEntity>

    @Query("UPDATE screenshots SET notionSyncedAt = :at, notionBlockId = :blockId WHERE id = :id")
    suspend fun markSynced(id: Long, at: Long, blockId: String?)

    @Query("SELECT COUNT(*) FROM screenshots")
    suspend fun count(): Int

    @Query("SELECT * FROM screenshots ORDER BY takenAt")
    suspend fun all(): List<ScreenshotEntity>

    @Query("SELECT id FROM screenshots WHERE takenAt = :takenAt LIMIT 1")
    suspend fun idAt(takenAt: Long): Long?

    @Query("UPDATE screenshots SET path = :path WHERE id = :id")
    suspend fun setPath(id: Long, path: String)

    @Query("DELETE FROM screenshots")
    suspend fun clearAll()
}
