package app.mollyhub.screenshots

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

data class DayCount(val day: Long, val count: Int)

@Dao
interface ScreenTextDao {
    @Insert suspend fun insert(row: ScreenTextEntity): Long

    @Query("SELECT * FROM screen_texts WHERE id = :id")
    suspend fun get(id: Long): ScreenTextEntity?

    @Query("SELECT * FROM screen_texts WHERE takenAt >= :from AND takenAt < :to ORDER BY takenAt DESC LIMIT :limit")
    suspend fun range(from: Long, to: Long, limit: Int): List<ScreenTextEntity>

    @Query("SELECT * FROM screen_texts WHERE packageName = :pkg AND openedAt = :openedAt ORDER BY takenAt")
    suspend fun session(pkg: String, openedAt: Long): List<ScreenTextEntity>

    @Query("SELECT ((takenAt + :offset) / 86400000) AS day, COUNT(*) AS count FROM screen_texts WHERE takenAt >= :from AND takenAt < :to GROUP BY day")
    suspend fun dayCounts(offset: Long, from: Long, to: Long): List<DayCount>

    @Query("UPDATE screen_texts SET booked = :booked WHERE id = :id")
    suspend fun setBooked(id: Long, booked: Int)

    @Query("UPDATE screen_texts SET inboxId = :inboxId WHERE id = :id")
    suspend fun setInbox(id: Long, inboxId: Long?)

    @Query("DELETE FROM screen_texts WHERE takenAt < :before AND booked = 0 AND inboxId IS NULL")
    suspend fun prune(before: Long)
}
