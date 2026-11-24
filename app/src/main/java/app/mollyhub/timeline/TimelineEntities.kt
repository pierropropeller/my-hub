package app.mollyhub.timeline

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** One continuous stretch of an app in the foreground. */
@Entity(tableName = "app_sessions", indices = [Index(value = ["packageName", "startAt"], unique = true), Index("startAt")])
data class AppSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val packageName: String,
    val label: String,
    val startAt: Long,
    val endAt: Long,
)

/** Lock, unlock, power off, power on. */
@Entity(tableName = "device_events", indices = [Index(value = ["at", "type"], unique = true)])
data class DeviceEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    val type: String,
)

/** A stretch where MollyHub itself wasn't running, so notifications in it were missed. */
@Entity(tableName = "hub_gaps", indices = [Index(value = ["startAt"], unique = true)])
data class HubGapEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startAt: Long,
    val endAt: Long,
    val reason: String,
)

object DeviceEventType {
    const val UNLOCK = "unlock"
    const val LOCK = "lock"
    const val SHUTDOWN = "shutdown"
    const val STARTUP = "startup"
}

data class DayUsage(val day: Long, val ms: Long)

@Dao
interface TimelineDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSessions(list: List<AppSessionEntity>)

    @Query("SELECT * FROM app_sessions WHERE packageName = :pkg AND startAt BETWEEN :from AND :to LIMIT 1")
    suspend fun sessionNear(pkg: String, from: Long, to: Long): AppSessionEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEvents(list: List<DeviceEventEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertGap(g: HubGapEntity)

    @Query("SELECT * FROM app_sessions WHERE endAt > :from AND startAt < :to ORDER BY startAt")
    suspend fun sessions(from: Long, to: Long): List<AppSessionEntity>

    @Query("SELECT * FROM device_events WHERE at >= :from AND at < :to ORDER BY at")
    suspend fun events(from: Long, to: Long): List<DeviceEventEntity>

    @Query("SELECT * FROM hub_gaps WHERE endAt > :from AND startAt < :to ORDER BY startAt")
    suspend fun gaps(from: Long, to: Long): List<HubGapEntity>

    @Query("DELETE FROM app_sessions")
    suspend fun clearSessions()

    @Query("DELETE FROM hub_gaps")
    suspend fun clearGaps()

    @Query("SELECT * FROM app_sessions ORDER BY startAt")
    suspend fun allSessions(): List<AppSessionEntity>

    @Query("SELECT * FROM device_events ORDER BY at")
    suspend fun allEvents(): List<DeviceEventEntity>

    @Query("SELECT * FROM hub_gaps ORDER BY startAt")
    suspend fun allGaps(): List<HubGapEntity>

    @Query("SELECT COUNT(*) FROM app_sessions")
    suspend fun sessionCount(): Int

    @Query("DELETE FROM device_events")
    suspend fun clearEvents()

    /** Sessions overlapping [from, to). */
    @Query("SELECT * FROM app_sessions WHERE endAt > :from AND startAt < :to ORDER BY startAt DESC")
    fun observeSessions(from: Long, to: Long): Flow<List<AppSessionEntity>>

    @Query("SELECT * FROM device_events WHERE at >= :from AND at < :to ORDER BY at DESC")
    fun observeEvents(from: Long, to: Long): Flow<List<DeviceEventEntity>>

    @Query("SELECT * FROM hub_gaps WHERE endAt > :from AND startAt < :to ORDER BY startAt DESC")
    fun observeGaps(from: Long, to: Long): Flow<List<HubGapEntity>>

    /** Foreground time per local day (sessions attributed to the day they started). */
    @Query("SELECT ((startAt + :offsetMs) / 86400000) AS day, SUM(endAt - startAt) AS ms FROM app_sessions WHERE startAt >= :from AND startAt < :to GROUP BY day")
    fun observeDayUsage(from: Long, to: Long, offsetMs: Long): Flow<List<DayUsage>>

    @Query("SELECT ((startAt + :offsetMs) / 86400000) FROM hub_gaps WHERE startAt >= :from AND startAt < :to")
    fun observeGapDays(from: Long, to: Long, offsetMs: Long): Flow<List<Long>>
}
