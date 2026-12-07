package app.mollyhub.location

import android.content.Context
import android.location.Geocoder
import android.os.Build
import app.mollyhub.data.MollyDb
import app.mollyhub.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.coroutines.resume

/** A stay with the name it shows: a saved place, else the street address, else coordinates. */
data class NamedStay(val stay: DayAnalysis.Stay, val name: String, val place: SavedPlaceEntity?, val address: String?)

data class DayLocation(
    val day: DayAnalysis.Day,
    val stays: List<NamedStay>,
    val mockAddresses: List<String?>,
    val settings: SettingsStore.Location,
    /** The last stay is still going on (today, and the newest fix is recent and inside it). */
    val stillThere: Boolean,
) {
    val hasAnything get() = day.realPoints.isNotEmpty() || day.totalSteps > 0 || day.mocks.isNotEmpty()
}

@OptIn(ExperimentalCoroutinesApi::class)
class LocationRepository(private val context: Context, private val db: MollyDb, val settings: SettingsStore) {
    private val dao get() = db.location()
    private val zone: ZoneId get() = ZoneId.systemDefault()

    fun observeDay(from: Long, to: Long): Flow<DayLocation> =
        combine(
            dao.observePoints(from, to), dao.observeSteps(from, to), dao.observePlaces(), settings.location,
            dao.observeImportedSteps(from, to),
        ) { p, s, pl, cfg, imp -> Inputs(p, s, pl, cfg, imp) }
            .transformLatest { (p, s, pl, cfg, imp) ->
                // Show the day straight away with cached addresses, then again once new ones are looked up.
                emit(build(from, to, p, s, pl, cfg, imp, lookup = false))
                emit(build(from, to, p, s, pl, cfg, imp, lookup = true))
            }.distinctUntilChanged()

    suspend fun day(from: Long, to: Long): DayLocation =
        build(from, to, dao.points(from, to), dao.steps(from, to), dao.places(), settings.locationNow(), dao.importedSteps(from, to))

    /** Steps per day (same hour merge as the day view, without the location analysis), for week strips and calendars. */
    suspend fun stepsByDay(days: List<java.time.LocalDate>): Map<java.time.LocalDate, Long> = withContext(Dispatchers.Default) {
        if (days.isEmpty()) return@withContext emptyMap()
        val from = days.min().atStartOfDay(zone).toInstant().toEpochMilli()
        val to = days.max().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val samples = dao.steps(from, to).map { it.at to it.total }
        val imported = dao.importedSteps(from, to)
        days.associateWith { d ->
            val a = d.atStartOfDay(zone).toInstant().toEpochMilli()
            val b = d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val byHour = DayAnalysis.stepsByHour(samples.filter { it.first in a until b }, a) { Instant.ofEpochMilli(it).atZone(zone).hour }
            imported.filter { it.hourStart in a until b }.forEach { r ->
                val h = Instant.ofEpochMilli(r.hourStart).atZone(zone).hour
                byHour[h] = maxOf(byHour[h], r.count)
            }
            byHour.sum()
        }.filterValues { it > 0 }
    }

    private data class Inputs(
        val points: List<LocationPointEntity>, val steps: List<StepSampleEntity>, val places: List<SavedPlaceEntity>,
        val cfg: SettingsStore.Location, val imported: List<ImportedStepsEntity>,
    )

    private suspend fun build(
        from: Long, to: Long,
        points: List<LocationPointEntity>, steps: List<StepSampleEntity>, places: List<SavedPlaceEntity>,
        cfg: SettingsStore.Location,
        imported: List<ImportedStepsEntity>,
        lookup: Boolean = true,
    ): DayLocation = withContext(Dispatchers.Default) {
        val samples = steps.map { it.at to it.total }
        val byHour = DayAnalysis.stepsByHour(samples, from) { Instant.ofEpochMilli(it).atZone(zone).hour }
        // Hours imported from Health Connect fill in where the step counter wasn't on yet; where both have
        // a count for the same hour, the larger one wins so nothing is counted twice.
        imported.forEach { r ->
            val h = Instant.ofEpochMilli(r.hourStart).atZone(zone).hour
            byHour[h] = maxOf(byHour[h], r.count)
        }
        val day = DayAnalysis.analyze(
            points.map { DayAnalysis.P(it.at, it.lat, it.lng, it.accuracy, it.mock) },
            byHour, samples, cfg.intervalMin * 60_000L,
        )
        val named = day.stays.map { st ->
            val place = matchPlace(places, st.lat, st.lng)
            val addr = if (place == null) address(st.lat, st.lng, lookup) else null
            NamedStay(st, place?.name ?: addr ?: "%.4f, %.4f".format(st.lat, st.lng), place, addr)
        }
        val mockAddr = day.mocks.map { address(it.lat, it.lng, lookup) }
        val now = System.currentTimeMillis()
        val last = day.realPoints.lastOrNull()
        val still = now in from until to && last != null && now - last.at < 30 * 60_000L &&
            day.stays.lastOrNull()?.end == last.at
        DayLocation(day, named, mockAddr, cfg, still)
    }

    fun matchPlace(places: List<SavedPlaceEntity>, lat: Double, lng: Double): SavedPlaceEntity? =
        places.map { it to DayAnalysis.distance(it.lat, it.lng, lat, lng) }
            .filter { (p, d) -> d <= p.radiusM }
            .minByOrNull { it.second }?.first

    /** Street address from Android's free geocoder, cached per ~100 m cell. Null when offline or unknown. */
    suspend fun address(lat: Double, lng: Double, lookup: Boolean = true): String? {
        val cell = "%.3f,%.3f".format(Locale.US, lat, lng)
        dao.geocode(cell)?.let { return it.address.ifBlank { null } }
        if (!lookup || !Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.getDefault())
        val result = withTimeoutOrNull(8_000) {
            withContext(Dispatchers.IO) {
                runCatching {
                    if (Build.VERSION.SDK_INT >= 33) {
                        suspendCancellableCoroutine { cont ->
                            geocoder.getFromLocation(lat, lng, 1, object : Geocoder.GeocodeListener {
                                override fun onGeocode(addresses: MutableList<android.location.Address>) { cont.resume(addresses.firstOrNull()) }
                                override fun onError(errorMessage: String?) { cont.resume(null) }
                            })
                        }
                    } else {
                        @Suppress("DEPRECATION")
                        geocoder.getFromLocation(lat, lng, 1)?.firstOrNull()
                    }
                }.getOrNull()
            }
        } ?: return null
        val text = shortAddress(result)
        // Cache misses too (as blank), so a place the geocoder doesn't know isn't asked every time.
        dao.putGeocode(GeocodeEntity(cell, text ?: "", System.currentTimeMillis()))
        return text
    }

    private fun shortAddress(a: android.location.Address): String? {
        val street = listOfNotNull(a.thoroughfare, a.subThoroughfare).joinToString(" ").trim()
        val feature = a.featureName?.takeIf { it != a.subThoroughfare && it.any { c -> !c.isDigit() } }
        return when {
            feature != null && street.isNotBlank() -> "$feature · $street"
            street.isNotBlank() -> listOfNotNull(a.subLocality ?: a.locality, street).joinToString(" ")
            else -> a.getAddressLine(0)?.substringBefore(',')
        }?.takeIf { it.isNotBlank() }
    }

    fun observePlaces() = dao.observePlaces()

    /** Names a place. Renaming a stay that's inside a saved place renames that place (and it stops being a guess). */
    suspend fun nameStay(stay: DayAnalysis.Stay, name: String) {
        val existing = matchPlace(dao.places(), stay.lat, stay.lng)
        if (existing != null) dao.upsertPlace(existing.copy(name = name, auto = false))
        else dao.upsertPlace(SavedPlaceEntity(name = name, lat = stay.lat, lng = stay.lng))
    }
    suspend fun renamePlace(p: SavedPlaceEntity, name: String) = dao.upsertPlace(p.copy(name = name, auto = false))
    suspend fun deletePlace(p: SavedPlaceEntity) = dao.deletePlace(p.id)

    /**
     * Guesses 家 (most time 00:00–06:00) and 公司 (most weekday time 10:00–17:00, not home) from the
     * last 14 days. Needs the same spot on at least 3 different days. A place the user renamed is left alone.
     */
    suspend fun guessHomeWork() = withContext(Dispatchers.Default) {
        val now = System.currentTimeMillis()
        val from = now - 14 * 86_400_000L
        val pts = dao.points(from, now).map { DayAnalysis.P(it.at, it.lat, it.lng, it.accuracy, it.mock) }
        if (pts.size < 50) return@withContext
        val stays = DayAnalysis.analyze(pts, LongArray(24)).stays

        data class Bucket(var lat: Double, var lng: Double, var ms: Long = 0, val days: MutableSet<Long> = mutableSetOf())
        fun score(window: (Long, Long) -> List<Pair<Long, Long>>): List<Bucket> {
            val buckets = mutableListOf<Bucket>()
            for (s in stays) {
                val parts = window(s.start, s.end)
                val ms = parts.sumOf { it.second - it.first }
                if (ms <= 0) continue
                val b = buckets.firstOrNull { DayAnalysis.distance(it.lat, it.lng, s.lat, s.lng) < 200 }
                    ?: Bucket(s.lat, s.lng).also { buckets += it }
                b.ms += ms
                parts.forEach { b.days += Instant.ofEpochMilli(it.first).atZone(zone).toLocalDate().toEpochDay() }
            }
            return buckets.filter { it.days.size >= 3 }.sortedByDescending { it.ms }
        }
        fun hours(fromH: Int, toH: Int, weekdaysOnly: Boolean) = { a: Long, b: Long ->
            val out = mutableListOf<Pair<Long, Long>>()
            var d = Instant.ofEpochMilli(a).atZone(zone).toLocalDate().minusDays(1)
            val last = Instant.ofEpochMilli(b).atZone(zone).toLocalDate()
            while (!d.isAfter(last)) {
                if (!weekdaysOnly || d.dayOfWeek !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)) {
                    val ws = d.atTime(fromH, 0).atZone(zone).toInstant().toEpochMilli()
                    val we = d.atTime(toH, 0).atZone(zone).toInstant().toEpochMilli()
                    val s = maxOf(a, ws); val e = minOf(b, we)
                    if (e > s) out += s to e
                }
                d = d.plusDays(1)
            }
            out
        }
        val home = score(hours(0, 6, false)).firstOrNull()
        val work = score(hours(10, 17, true)).firstOrNull { h ->
            home == null || DayAnalysis.distance(h.lat, h.lng, home.lat, home.lng) > 300
        }
        val places = dao.places()
        suspend fun put(kind: String, name: String, b: Bucket?) {
            b ?: return
            val mine = places.firstOrNull { it.autoKind == kind }
            if (mine != null && !mine.auto) return // the user took it over
            // Don't add a guess on top of a place the user already named there.
            if (mine == null && places.any { !it.auto && DayAnalysis.distance(it.lat, it.lng, b.lat, b.lng) < it.radiusM }) return
            dao.upsertPlace((mine ?: SavedPlaceEntity(name = name, lat = b.lat, lng = b.lng, auto = true, autoKind = kind))
                .copy(lat = b.lat, lng = b.lng))
        }
        put("home", "家", home)
        put("work", "公司", work)
    }
}
