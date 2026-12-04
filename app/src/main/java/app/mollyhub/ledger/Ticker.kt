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
class Ticker(private val features: FeatureStore) {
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

    companion object {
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
