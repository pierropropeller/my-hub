package app.mollyhub.usage

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.mollyhub.MollyHubApp
import app.mollyhub.StatusNotification
import app.mollyhub.claude.ClaudeClient
import app.mollyhub.claude.ClaudeException
import app.mollyhub.grok.GrokClient
import app.mollyhub.grok.GrokException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** One usage window: percent used and when it resets. */
data class Window(val pct: Int, val resetsAt: Instant?)

data class ClaudeUsage(val fiveHour: Window?, val week: Window?)

/**
 * claude.ai and Grok usage for the ongoing notification (board 52 A). Read whenever the notification is
 * rebuilt, at most once every [MIN_GAP_MS]; 「刷新用量」 forces a read.
 */
object AiUsage {
    private const val TAG = "MollyHub"
    const val MIN_GAP_MS = 5 * 60_000L

    @Volatile var claude: ClaudeUsage? = null; private set
    @Volatile var claudeError: String? = null; private set
    @Volatile var grok: Window? = null; private set
    @Volatile var grokError: String? = null; private set
    @Volatile private var lastAt = 0L

    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun iso(s: String?): Instant? = s?.takeIf { it.isNotBlank() && it != "null" }
        ?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant() }.getOrNull() }

    /** Parses claude.ai's /usage answer. Pure, for tests. */
    fun parseClaude(o: JSONObject): ClaudeUsage {
        fun win(key: String): Window? = o.optJSONObject(key)?.let { w ->
            if (w.isNull("utilization")) return@let null
            Window(w.optDouble("utilization", 0.0).roundToInt().coerceIn(0, 100), iso(w.optString("resets_at")))
        }
        return ClaudeUsage(win("five_hour"), win("seven_day"))
    }

    /** Parses grok.com's get-sand-usage-status answer. Pure, for tests. */
    fun parseGrok(o: JSONObject): Window? {
        if (!o.has("usagePercent")) return null
        return Window(o.optDouble("usagePercent", 0.0).roundToInt().coerceIn(0, 100), iso(o.optString("nextResetTimestampUtc")))
    }

    fun claudeOn(context: Context) = prefs(context).getBoolean("claude", true)
    fun grokOn(context: Context) = prefs(context).getBoolean("grok", true)
    fun set(context: Context, key: String, on: Boolean) {
        prefs(context).edit().putBoolean(key, on).apply()
        if (key == "claude" && !on) { claude = null; claudeError = null }
        if (key == "grok" && !on) { grok = null; grokError = null }
        refresh(context, force = true)
    }
    private fun prefs(context: Context) = context.getSharedPreferences("ai_usage", Context.MODE_PRIVATE)

    /** Fetches in the background (skipped if read recently) and re-posts the notification when done. */
    fun refresh(context: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastAt < MIN_GAP_MS) return
        lastAt = now
        val app = context.applicationContext
        val wantClaude = claudeOn(app)
        val wantGrok = grokOn(app)
        if (!wantClaude && !wantGrok) { if (force) StatusNotification.refresh(app); return }
        scope.launch {
            lock.withLock {
                if (wantClaude && ClaudeClient.loggedIn()) {
                    runCatching { parseClaude((app as MollyHubApp).container.claude.usage()) }
                        .onSuccess { claude = it; claudeError = null }
                        .onFailure {
                            Log.w(TAG, "claude usage: $it")
                            claudeError = if (it is ClaudeException && it.status in listOf(401, 403)) "要重新登入" else "讀不到"
                        }
                } else { claude = null; claudeError = null }
                if (wantGrok && GrokClient.loggedIn()) {
                    runCatching { parseGrok(GrokClient(app).usage()) ?: throw GrokException("沒有用量") }
                        .onSuccess { grok = it; grokError = null }
                        .onFailure {
                            Log.w(TAG, "grok usage: $it")
                            grokError = when {
                                it is GrokException && it.status == 401 -> "要重新登入"
                                it is GrokException && it.status > 0 -> "讀不到（${it.status}）"
                                else -> "讀不到"
                            }
                        }
                } else { grok = null; grokError = null }
            }
            StatusNotification.refresh(app)
        }
    }

    /** "C 13% · G 100%" for the small header; null when there is nothing to show. */
    fun short(): String? = listOfNotNull(
        claude?.fiveHour?.let { "C ${it.pct}%" } ?: claudeError?.let { "C $it" },
        grok?.let { "G ${it.pct}%" } ?: grokError?.let { "G $it" },
    ).joinToString(" · ").ifEmpty { null }

    /** The expanded lines, e.g. "Claude 5 小時 13%（17:59 重置）· 本週 49%（12/15 週一）". */
    fun detail(zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now(zone)): String? {
        val lines = mutableListOf<String>()
        claude?.let { c ->
            val parts = listOfNotNull(
                c.fiveHour?.let { "當前 ${it.pct}%" + (it.resetsAt?.let { r -> "（${whenLabel(r, zone, today, true)} 重置）" } ?: "") },
                c.week?.let { "本週 ${it.pct}%" },
            )
            if (parts.isNotEmpty()) lines += "Claude " + parts.joinToString(" · ")
        } ?: claudeError?.let { lines += "Claude $it" }
        grok?.let { g -> lines += "Grok 本週 ${g.pct}%" + (g.resetsAt?.let { "（${whenLabel(it, zone, today, true)} 重置）" } ?: "") }
            ?: grokError?.let { lines += "Grok $it" }
        return lines.joinToString("\n").ifEmpty { null }
    }

    private val WEEK = arrayOf("週一", "週二", "週三", "週四", "週五", "週六", "週日")

    /** Today → "17:59"; other days → "12/13 週六" (+ " 00:20" when withTime). */
    fun whenLabel(at: Instant, zone: ZoneId, today: LocalDate, withTime: Boolean): String {
        val t = at.atZone(zone)
        val hm = t.format(DateTimeFormatter.ofPattern("HH:mm"))
        if (t.toLocalDate() == today) return hm
        val d = "${t.monthValue}/${t.dayOfMonth} ${WEEK[t.dayOfWeek.value - 1]}"
        return if (withTime) "$d $hm" else d
    }
}

/** 刷新用量 on the notification. */
class UsageRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = AiUsage.refresh(context, force = true)
}
