package app.mollyhub.usage

import android.content.Context
import app.mollyhub.claude.ClaudeClient
import app.mollyhub.grok.GrokClient
import app.mollyhub.mcp.Tool
import app.mollyhub.mcp.ToolResult
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** MCP tool: 老大's claude.ai and Grok plan usage (same numbers as the ongoing notification). */
class UsageTools(
    private val context: Context,
    private val schema: (Array<out Pair<String, JSONObject>>, List<String>) -> JSONObject,
) {
    private val zone: ZoneId get() = ZoneId.systemDefault()

    private fun win(w: Window?, now: Instant): JSONObject? = w?.let {
        JSONObject().put("percent", it.pct).apply {
            it.resetsAt?.let { r ->
                put("resets_at", r.atZone(zone).toLocalDateTime().toString().replace('T', ' ').substringBefore('.'))
                put("resets_in_minutes", Duration.between(now, r).toMinutes().coerceAtLeast(0))
            }
        }
    }

    private suspend fun usageTool(a: JSONObject): ToolResult {
        val cached = a.has("cached") && a.getBoolean("cached")
        if (!cached) AiUsage.fetch(context)
        val now = Instant.now()
        val claude = JSONObject().put("logged_in", ClaudeClient.loggedIn())
        AiUsage.claude?.let { c ->
            win(c.fiveHour, now)?.let { claude.put("current", it) }
            win(c.week, now)?.let { claude.put("week", it) }
        }
        AiUsage.claudeError?.let { claude.put("error", it) }
        AiUsage.claudeRaw?.let { raw ->
            // The site's own limit list (session / weekly_all / per-model…) and this week's split by product.
            raw.optJSONArray("limits")?.let { arr ->
                val out = JSONArray()
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { l ->
                    out.put(JSONObject().put("kind", l.optString("kind")).put("percent", l.optInt("percent"))
                        .put("severity", l.optString("severity")).put("is_active", l.optBoolean("is_active"))
                        .put("resets_at", l.optString("resets_at").takeIf { it.isNotBlank() && it != "null" }
                            ?.let { runCatching { java.time.OffsetDateTime.parse(it).atZoneSameInstant(zone).toLocalDateTime().toString().replace('T', ' ').substringBefore('.') }.getOrNull() }))
                }
                if (out.length() > 0) claude.put("limits", out)
            }
            raw.optJSONObject("seven_day_breakdown")?.optJSONArray("rows")?.let { rows ->
                val out = JSONArray()
                for (i in 0 until rows.length()) rows.optJSONObject(i)?.let { r ->
                    out.put(JSONObject().put("name", r.optString("display_name")).put("share_percent", r.optInt("percent"))
                        .put("percent_of_limit", r.optInt("percent_of_limit")))
                }
                if (out.length() > 0) claude.put("week_breakdown", out)
            }
            raw.optJSONObject("extra_usage")?.let { e -> claude.put("extra_usage_enabled", e.optBoolean("is_enabled")) }
        }
        val grok = JSONObject().put("logged_in", GrokClient.loggedIn())
        win(AiUsage.grok, now)?.let { grok.put("week", it) }
        AiUsage.grokError?.let { grok.put("error", it) }
        return ToolResult.json(JSONObject()
            .put("claude", claude).put("grok", grok)
            .put("read_at", AiUsage.readAt?.atZone(zone)?.toLocalDateTime()?.toString()?.replace('T', ' ')?.substringBefore('.'))
            .put("note", "percent = 已用掉的百分比。claude.current = 5 小時窗口，week = 本週；grok.week = Grok Bot Plan 本週額度。時間是手機時區。"))
    }

    val tools = listOf(
        Tool("ai_usage", "Claude / Grok usage",
            "老大's claude.ai and Grok plan usage right now, the same numbers as MollyHub's ongoing notification: Claude current (5-hour) and weekly % used with reset times, the site's limit list and this week's split (Claude Code / Chats / Cowork), and Grok's weekly % used with its reset time. Needs the claude.ai / grok.com logins in MollyHub › 帳號管理; a service that isn't logged in or can't be read shows logged_in false or an error.",
            schema(arrayOf("cached" to JSONObject().put("type", "boolean").put("description", "true = 不重新讀，只給上次讀到的（快）；預設 false = 即時讀")), emptyList())) { usageTool(it) },
    )
}
