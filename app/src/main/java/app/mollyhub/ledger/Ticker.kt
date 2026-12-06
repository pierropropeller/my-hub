package app.mollyhub.ledger

import app.mollyhub.data.FeatureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** Daily closes of one stock, for the 流水賬 banner. */
data class Quote(
    val symbol: String,
    val name: String?,
    val price: Double,
    val currency: String?,
    /** Last ~month of daily closes, oldest first. */
    val closes: List<Double>,
    val fetchedAt: Long,
) {
    /** Change over the last 5 trading days (or since listing, if shorter). */
    val weekChange: Double? get() {
        if (closes.size < 2) return null
        val from = closes[maxOf(0, closes.size - 6)]
        return if (from == 0.0) null else (closes.last() - from) / from
    }
}

/**
 * Closing prices from Yahoo Finance's public chart endpoint (no key). Refreshed at most every
 * 6 hours; the last good result is kept so the banner never goes blank offline.
 */
class Ticker(private val context: android.content.Context, private val features: FeatureStore) {
    private val _quotes = MutableStateFlow<Map<String, Quote>>(emptyMap())
    val quotes = _quotes.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    private fun toJson(q: Quote) = JSONObject().put("symbol", q.symbol).put("name", q.name ?: JSONObject.NULL).put("price", q.price)
        .put("currency", q.currency ?: JSONObject.NULL).put("closes", JSONArray(q.closes)).put("at", q.fetchedAt)

    private fun fromJson(o: JSONObject) = Quote(o.getString("symbol"), o.optString("name").takeIf { it.isNotBlank() && it != "null" },
        o.getDouble("price"), o.optString("currency").takeIf { it.isNotBlank() && it != "null" },
        o.getJSONArray("closes").let { a -> List(a.length()) { a.getDouble(it) } }, o.getLong("at"))

    suspend fun load() {
        if (_quotes.value.isNotEmpty()) return
        val raw = features.tickerCacheNow() ?: return
        runCatching {
            val o = JSONObject(raw)
            _quotes.value = o.keys().asSequence().associateWith { fromJson(o.getJSONObject(it)) }
        }
    }

    suspend fun refresh(symbols: List<String>, force: Boolean = false) {
        load()
        val now = System.currentTimeMillis()
        val due = symbols.filter { s -> force || (_quotes.value[s]?.fetchedAt ?: 0L) < now - 6 * 3600_000L }
        if (due.isEmpty()) return
        var err: String? = null
        val got = due.mapNotNull { s -> withContext(Dispatchers.IO) { runCatching { fetch(s) }.onFailure { err = "$s：${it.message}" }.getOrNull() } }
        if (got.isNotEmpty()) {
            _quotes.value = _quotes.value + got.associateBy { it.symbol }
            features.setTickerCache(JSONObject().apply { _quotes.value.forEach { (k, v) -> put(k, toJson(v)) } }.toString())
        }
        _error.value = err
    }

    private fun fetch(symbol: String): Quote {
        val url = URL("https://query1.finance.yahoo.com/v8/finance/chart/${java.net.URLEncoder.encode(symbol, "UTF-8")}?range=1mo&interval=1d")
        val c = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 15_000
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) MollyHub")
        }
        val body = try {
            if (c.responseCode >= 400) throw java.io.IOException("HTTP ${c.responseCode}")
            c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
        return parse(symbol, body, System.currentTimeMillis())
    }

    // ---- Intraday (banner 行情 / full screen 日) ----

    private val intradayMem = HashMap<String, Intraday>()
    private fun cacheFile(symbol: String, day: LocalDate) =
        java.io.File(context.filesDir, "intraday/${symbol.replace(Regex("[^A-Za-z0-9.^-]"), "_")}_$day.json")

    /**
     * 5-minute prices of the US regular session on [day] (a US date). A finished session is kept on disk for good;
     * today's live session is fetched again when older than two minutes. Null when the market was closed that day.
     */
    suspend fun intraday(symbol: String, day: LocalDate, force: Boolean = false): Intraday? = withContext(Dispatchers.IO) {
        val key = "$symbol@$day"
        val now = System.currentTimeMillis()
        intradayMem[key]?.let { if (it.complete || (!force && now - it.fetchedAt < 120_000)) return@withContext it.takeIf { d -> d.points.isNotEmpty() } }
        val f = cacheFile(symbol, day)
        if (f.exists()) runCatching { Intraday.fromJson(JSONObject(f.readText())) }.getOrNull()?.let {
            if (it.complete) { intradayMem[key] = it; return@withContext it.takeIf { d -> d.points.isNotEmpty() } }
        }
        val (open, close) = Market.session(day)
        if (now < open) return@withContext null
        val url = URL("https://query1.finance.yahoo.com/v8/finance/chart/${java.net.URLEncoder.encode(symbol, "UTF-8")}" +
            "?interval=5m&includePrePost=false&period1=${open / 1000}&period2=${close / 1000 + 60}")
        val body = get(url)
        val d = parseIntraday(body, day, now)
        intradayMem[key] = d
        if (d.complete) runCatching { f.parentFile?.mkdirs(); f.writeText(d.toJson().toString()) }
        d.takeIf { it.points.isNotEmpty() }
    }

    /** Daily closes for the full screen's 週／月／年 (one year, refreshed every 6 hours). */
    suspend fun daily(symbol: String): List<Pair<LocalDate, Double>> = withContext(Dispatchers.IO) {
        val key = "$symbol@1y"
        val now = System.currentTimeMillis()
        dailyMem[key]?.takeIf { now - it.first < 6 * 3600_000L }?.let { return@withContext it.second }
        val body = get(URL("https://query1.finance.yahoo.com/v8/finance/chart/${java.net.URLEncoder.encode(symbol, "UTF-8")}?range=1y&interval=1d"))
        val r = JSONObject(body).getJSONObject("chart").optJSONArray("result")?.optJSONObject(0) ?: return@withContext emptyList()
        val ts = r.optJSONArray("timestamp") ?: return@withContext emptyList()
        val cl = r.optJSONObject("indicators")?.optJSONArray("quote")?.optJSONObject(0)?.optJSONArray("close") ?: return@withContext emptyList()
        val out = (0 until ts.length()).mapNotNull { i ->
            if (cl.isNull(i)) null else java.time.Instant.ofEpochSecond(ts.getLong(i)).atZone(Market.ET).toLocalDate() to cl.getDouble(i)
        }
        dailyMem[key] = now to out
        out
    }
    private val dailyMem = HashMap<String, Pair<Long, List<Pair<LocalDate, Double>>>>()

    private fun get(url: URL): String {
        val c = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 15_000
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) MollyHub")
        }
        return try {
            if (c.responseCode >= 400) throw java.io.IOException("HTTP ${c.responseCode}")
            c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
    }

    companion object {
        fun parseIntraday(body: String, day: LocalDate, now: Long): Intraday {
            val chart = JSONObject(body).getJSONObject("chart")
            val result = chart.optJSONArray("result")?.optJSONObject(0)
                ?: throw java.io.IOException(chart.optJSONObject("error")?.optString("description") ?: "沒有這個代號")
            val meta = result.getJSONObject("meta")
            val ts = result.optJSONArray("timestamp")
            val q = result.optJSONObject("indicators")?.optJSONArray("quote")?.optJSONObject(0)
            val close = q?.optJSONArray("close")
            val (open, end) = Market.session(day)
            val pts = if (ts == null || close == null) emptyList() else (0 until ts.length()).mapNotNull { i ->
                val t = ts.getLong(i) * 1000
                if (close.isNull(i) || t < open || t > end) null else t to close.getDouble(i)
            }
            fun d(k: String) = meta.optDouble(k).takeIf { !it.isNaN() }
            return Intraday(
                day = day, points = pts,
                prevClose = d("chartPreviousClose") ?: d("previousClose"),
                high52 = d("fiftyTwoWeekHigh"), low52 = d("fiftyTwoWeekLow"),
                complete = now > end + 20 * 60_000L, fetchedAt = now,
            )
        }

        fun parse(symbol: String, body: String, now: Long): Quote {
            val chart = JSONObject(body).getJSONObject("chart")
            val result = chart.optJSONArray("result")?.optJSONObject(0)
                ?: throw java.io.IOException(chart.optJSONObject("error")?.optString("description") ?: "沒有這個代號")
            val meta = result.getJSONObject("meta")
            val closesArr = result.optJSONObject("indicators")?.optJSONArray("quote")?.optJSONObject(0)?.optJSONArray("close")
            val closes = closesArr?.let { a -> (0 until a.length()).mapNotNull { i -> if (a.isNull(i)) null else a.getDouble(i) } } ?: emptyList()
            val price = meta.optDouble("regularMarketPrice").takeIf { !it.isNaN() } ?: closes.lastOrNull() ?: throw java.io.IOException("沒有價格")
            val name = meta.optString("shortName").ifBlank { meta.optString("longName") }.ifBlank { null }
            return Quote(symbol, name, price, meta.optString("currency").ifBlank { null }, closes, now)
        }
    }
}

/** One US regular session: 5-minute closes (epoch ms → price). */
data class Intraday(
    val day: LocalDate,
    val points: List<Pair<Long, Double>>,
    val prevClose: Double?,
    val high52: Double?,
    val low52: Double?,
    val complete: Boolean,
    val fetchedAt: Long,
) {
    val last get() = points.lastOrNull()?.second
    val high get() = points.maxOfOrNull { it.second }
    val low get() = points.minOfOrNull { it.second }
    val change get() = last?.let { l -> prevClose?.takeIf { it != 0.0 }?.let { (l - it) to (l - it) / it } }

    fun toJson(): JSONObject = JSONObject().put("day", day.toString()).put("prev", prevClose ?: JSONObject.NULL)
        .put("h52", high52 ?: JSONObject.NULL).put("l52", low52 ?: JSONObject.NULL).put("complete", complete).put("at", fetchedAt)
        .put("t", JSONArray(points.map { it.first })).put("p", JSONArray(points.map { it.second }))

    companion object {
        fun fromJson(o: JSONObject): Intraday {
            val t = o.getJSONArray("t"); val p = o.getJSONArray("p")
            fun d(k: String) = if (o.isNull(k)) null else o.optDouble(k).takeIf { !it.isNaN() }
            return Intraday(LocalDate.parse(o.getString("day")), List(t.length()) { t.getLong(it) to p.getDouble(it) },
                d("prev"), d("h52"), d("l52"), o.optBoolean("complete"), o.optLong("at"))
        }
    }
}

/** US market hours (regular session 09:30–16:00 New York time). Holidays are only known when Yahoo returns no prices. */
object Market {
    val ET: ZoneId = ZoneId.of("America/New_York")

    /** Session open and close of [day] in epoch ms. */
    fun session(day: LocalDate): Pair<Long, Long> =
        ZonedDateTime.of(day, java.time.LocalTime.of(9, 30), ET).toInstant().toEpochMilli() to
            ZonedDateTime.of(day, java.time.LocalTime.of(16, 0), ET).toInstant().toEpochMilli()

    fun weekend(day: LocalDate) = day.dayOfWeek == java.time.DayOfWeek.SATURDAY || day.dayOfWeek == java.time.DayOfWeek.SUNDAY

    /** Next session open after [now] that is on or after [day] (weekends skipped). */
    fun nextOpen(day: LocalDate, now: Long): Long {
        var d = day
        repeat(10) {
            if (!weekend(d)) { val (o, _) = session(d); if (o > now) return o }
            d = d.plusDays(1)
        }
        return session(d).first
    }
}
