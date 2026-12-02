package app.mollyhub.location

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** One location fix. [mock] = Android said it came from a mock-location app (fake GPS). */
@Entity(tableName = "location_points", indices = [Index(value = ["at"], unique = true)])
data class LocationPointEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    val lat: Double,
    val lng: Double,
    val accuracy: Float,
    val speed: Float = -1f,
    val mock: Boolean = false,
)

/** The phone's step counter reading at [at]. It counts since boot, so it drops to ~0 after a restart. */
@Entity(tableName = "step_samples", indices = [Index(value = ["at"], unique = true)])
data class StepSampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    val total: Long,
)

/** A named place: guessed (家 / 公司, [auto] = true) or named by the user (long-press). */
@Entity(tableName = "saved_places")
data class SavedPlaceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val lat: Double,
    val lng: Double,
    val radiusM: Int = 150,
    val auto: Boolean = false,
    /** Which guess this is ("home" / "work"), so a later guess updates it instead of adding another. */
    val autoKind: String? = null,
)

/** Street address for a ~100 m grid cell, so the geocoder isn't asked again. */
@Entity(tableName = "geocode_cache")
data class GeocodeEntity(
    @PrimaryKey val cell: String,
    val address: String,
    val at: Long,
)

/** Steps per hour imported once from Health Connect, for the time before the step counter was on. */
@Entity(tableName = "imported_steps")
data class ImportedStepsEntity(
    @PrimaryKey val hourStart: Long,
    val count: Long,
)

@Dao
interface LocationDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPoint(p: LocationPointEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSteps(s: StepSampleEntity)

    @Query("SELECT * FROM location_points WHERE at >= :from AND at < :to ORDER BY at")
    suspend fun points(from: Long, to: Long): List<LocationPointEntity>

    @Query("SELECT * FROM location_points WHERE at >= :from AND at < :to ORDER BY at")
    fun observePoints(from: Long, to: Long): Flow<List<LocationPointEntity>>

    /** Includes the last sample before [from], so the first hour's steps can be counted. */
    @Query("SELECT * FROM step_samples WHERE at >= (SELECT COALESCE(MAX(at), 0) FROM step_samples WHERE at < :from) AND at < :to ORDER BY at")
    suspend fun steps(from: Long, to: Long): List<StepSampleEntity>

    @Query("SELECT * FROM step_samples WHERE at >= (SELECT COALESCE(MAX(at), 0) FROM step_samples WHERE at < :from) AND at < :to ORDER BY at")
    fun observeSteps(from: Long, to: Long): Flow<List<StepSampleEntity>>

    @Query("SELECT * FROM step_samples ORDER BY at DESC LIMIT 1")
    suspend fun lastSteps(): StepSampleEntity?

    @Query("SELECT * FROM location_points WHERE mock = 0 ORDER BY at DESC LIMIT 1")
    suspend fun lastRealPoint(): LocationPointEntity?

    @Query("SELECT * FROM saved_places ORDER BY auto DESC, name")
    fun observePlaces(): Flow<List<SavedPlaceEntity>>

    @Query("SELECT * FROM saved_places")
    suspend fun places(): List<SavedPlaceEntity>

    @Upsert
    suspend fun upsertPlace(p: SavedPlaceEntity): Long

    @Query("DELETE FROM saved_places WHERE id = :id")
    suspend fun deletePlace(id: Long)

    @Query("SELECT * FROM geocode_cache WHERE cell = :cell")
    suspend fun geocode(cell: String): GeocodeEntity?

    @Upsert
    suspend fun putGeocode(g: GeocodeEntity)

    @Query("SELECT COUNT(*) FROM location_points")
    suspend fun pointCount(): Int

    @Query("SELECT COUNT(*) FROM location_points WHERE at >= :from")
    suspend fun pointCountSince(from: Long): Int

    @Upsert
    suspend fun putImportedSteps(rows: List<ImportedStepsEntity>)

    @Query("SELECT * FROM imported_steps WHERE hourStart >= :from AND hourStart < :to ORDER BY hourStart")
    suspend fun importedSteps(from: Long, to: Long): List<ImportedStepsEntity>

    @Query("SELECT * FROM imported_steps WHERE hourStart >= :from AND hourStart < :to ORDER BY hourStart")
    fun observeImportedSteps(from: Long, to: Long): Flow<List<ImportedStepsEntity>>
}
