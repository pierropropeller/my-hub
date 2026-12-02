package app.mollyhub.location

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.time.TimeRangeFilter
import app.mollyhub.data.MollyDb
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * One-off import of past steps from Health Connect (e.g. Google Fit's history), for the days before
 * the step counter was on. Health Connect only lets an app read 30 days back from the first grant.
 * After reading, MollyHub gives the permission back, so Health Connect isn't used again.
 */
class StepsImport(private val context: Context, private val db: MollyDb) {
    sealed interface Result {
        data class Done(val days: Int, val steps: Long) : Result
        data object NotInstalled : Result
        data object NoPermission : Result
        data class Failed(val message: String) : Result
    }

    val permissions = setOf(HealthPermission.getReadPermission(StepsRecord::class))

    /** True when Health Connect is on this phone (built in from Android 14, an app before that). */
    fun available() = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

    suspend fun run(days: Long = 30): Result {
        if (!available()) return Result.NotInstalled
        val client = HealthConnectClient.getOrCreate(context)
        return try {
            if (!client.permissionController.getGrantedPermissions().containsAll(permissions)) return Result.NoPermission
            val end = Instant.now().truncatedTo(ChronoUnit.HOURS).plus(Duration.ofHours(1))
            val start = end.minus(Duration.ofDays(days))
            // Aggregated by hour: Health Connect merges overlapping sources (phone + watch) itself.
            val buckets = client.aggregateGroupByDuration(
                AggregateGroupByDurationRequest(
                    metrics = setOf(StepsRecord.COUNT_TOTAL),
                    timeRangeFilter = TimeRangeFilter.between(start, end),
                    timeRangeSlicer = Duration.ofHours(1),
                )
            )
            val rows = buckets.mapNotNull { b ->
                val n = b.result[StepsRecord.COUNT_TOTAL] ?: return@mapNotNull null
                if (n <= 0) null else ImportedStepsEntity(b.startTime.toEpochMilli(), n)
            }
            db.location().putImportedSteps(rows)
            val zone = ZoneId.systemDefault()
            val dayCount = rows.map { Instant.ofEpochMilli(it.hourStart).atZone(zone).toLocalDate() }.distinct().size
            Result.Done(dayCount, rows.sumOf { it.count })
        } catch (e: Exception) {
            Result.Failed(e.message ?: e.javaClass.simpleName)
        } finally {
            // Done with Health Connect: hand the permission back straight away.
            runCatching { client.permissionController.revokeAllPermissions() }
        }
    }
}
