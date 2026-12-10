package app.mollyhub.usage

import android.content.Context
import android.util.Log
import app.mollyhub.MollyHubApp
import app.mollyhub.StatusNotification
import app.mollyhub.claude.ClaudeClient
import app.mollyhub.claude.ClaudeException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.time.Instant
import kotlin.math.roundToInt

/** One usage window: percent used and when it resets. */
data class Window(val pct: Int, val resetsAt: Instant?)

data class ClaudeUsage(val fiveHour: Window?, val week: Window?)

/** Reads claude.ai usage for the ongoing notification, at most once every few minutes. */
object AiUsage {
    private const val TAG = "MollyHub"
    const val MIN_GAP_MS = 5 * 60_000L

    @Volatile var claude: ClaudeUsage? = null; private set
    /** Short problem text ("要重新登入"), null when fine or not tried. */
    @Volatile var claudeError: String? = null; private set
    @Volatile private var lastAt = 0L

    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Parses the site's /usage answer. Pure, for tests. */
    fun parseClaude(o: JSONObject): ClaudeUsage {
        fun win(key: String): Window? = o.optJSONObject(key)?.let { w ->
            if (w.isNull("utilization")) return@let null
            val reset = w.optString("resets_at").takeIf { it.isNotBlank() && it != "null" }
                ?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant() }.getOrNull() }
            Window(w.optDouble("utilization", 0.0).roundToInt().coerceIn(0, 100), reset)
        }
        return ClaudeUsage(win("five_hour"), win("seven_day"))
    }

    /** Fetches in the background (skipped if fresh) and re-posts the notification when done. */
    fun refresh(context: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastAt < MIN_GAP_MS) return
        if (!enabled(context)) return
        lastAt = now
        val app = context.applicationContext
        scope.launch {
            lock.withLock {
                if (ClaudeClient.loggedIn()) {
                    runCatching { parseClaude((app as MollyHubApp).container.claude.usage()) }
                        .onSuccess { claude = it; claudeError = null }
                        .onFailure {
                            Log.w(TAG, "claude usage: $it")
                            claudeError = if (it is ClaudeException && it.status in listOf(401, 403)) "要重新登入" else "讀不到"
                        }
                } else { claude = null; claudeError = null }
            }
            StatusNotification.refresh(app)
        }
    }

    fun enabled(context: Context) =
        context.getSharedPreferences("ai_usage", Context.MODE_PRIVATE).getBoolean("claude", true)
}
