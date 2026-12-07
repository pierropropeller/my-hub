package app.mollyhub.unreplied

import app.mollyhub.mcp.Tool
import app.mollyhub.mcp.ToolResult
import org.json.JSONArray
import org.json.JSONObject

/** MCP tools for 未回覆訊息: the latest lines of every chat, which chats wait on the user, and marking them. */
class UnrepliedTools(
    private val u: Unreplied,
    private val parseTime: (String?, Long) -> Long,
    private val t: (Long) -> String,
    private val schema: (Array<out Pair<String, JSONObject>>, List<String>) -> JSONObject,
) {
    private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun int(desc: String) = JSONObject().put("type", "integer").put("description", desc)
    private fun bool(desc: String) = JSONObject().put("type", "boolean").put("description", desc)

    private fun json(v: ChatView, now: Long) = JSONObject()
        .put("app", v.appLabel).put("package", v.packageName).put("chat", v.chat).put("group", v.isGroup)
        .put("last_time", t(v.lastAt))
        .put("waiting", v.waiting)
        .put("waiting_since", v.thread?.takeIf { v.waiting }?.waitingSince?.let(t) ?: JSONObject.NULL)
        .put("waiting_minutes", v.thread?.takeIf { v.waiting }?.waitingSince?.let { (now - it) / 60_000 } ?: JSONObject.NULL)
        .put("handled", if (v.waiting) JSONObject.NULL else Logic.howLabel(v.thread?.handledHow).ifEmpty { JSONObject.NULL })
        .put("sent_to_bot_at", v.thread?.sentAt?.let(t) ?: JSONObject.NULL)
        .put("messages", JSONArray(v.lines.map { JSONObject().put("time", t(it.at)).put("sender", it.sender ?: "我").put("text", it.text) }))

    val tools: List<Tool> = listOf(
        Tool("chats_latest", "Latest message in every chat",
            "The latest lines of every chat conversation (WhatsApp, Telegram, WeChat, Signal… — the apps in 未回覆訊息 settings), one entry per chat, newest first. " +
                "Each says whether the chat is still waiting on the user: it waits from an incoming message until the user taps or swipes " +
                "its notification, reads it in the app (the app takes the notification back), or replies. Use it to see what needs a reply and draft answers. " +
                "Only what notifications showed is known (no full history, no photos).",
            schema(arrayOf(
                "since" to str("開始時間，例如 2026-12-07 或 2026-12-07 08:00。預設 24 小時前"),
                "app" to str("只看某個 app（名稱或套件名，可省略）"),
                "waiting_only" to bool("只回傳仍在等老大回覆的對話，預設 false"),
                "messages" to int("每個對話最多幾句，預設 3，上限 30"),
            ), emptyList())) { a ->
            val now = System.currentTimeMillis()
            val since = parseTime(a.optString("since").ifBlank { null }, now - Unreplied.DAY_MS)
            val per = a.optInt("messages", 3).coerceIn(1, 30)
            val list = u.latest(since, per, a.optString("app").ifBlank { null }, a.optBoolean("waiting_only"))
            ToolResult.json(JSONObject().put("since", t(since)).put("count", list.size).put("waiting", list.count { it.waiting })
                .put("chats", JSONArray(list.map { json(it, now) })))
        },
        Tool("chats_unreplied", "Chats waiting for a reply",
            "Chats still waiting on the user right now, oldest first, with every unanswered line (up to 30 per chat). Same rule as chats_latest's waiting flag.",
            schema(arrayOf(
                "min_hours" to int("只看等了至少幾小時的（可省略）"),
            ), emptyList())) { a ->
            val now = System.currentTimeMillis()
            val min = a.optInt("min_hours", 0).coerceAtLeast(0) * 3_600_000L
            val list = u.waiting(30).filter { now - (it.thread?.waitingSince ?: it.lastAt) >= min }
            ToolResult.json(JSONObject().put("count", list.size).put("chats", JSONArray(list.map { json(it, now) })))
        },
        Tool("chats_mark", "Mark a chat as dealt with, or mute it",
            "done = the user has dealt with this chat (stops it waiting until the next message); mute = never count this chat again; unmute = undo mute. " +
                "Use the app and chat values from chats_latest.",
            schema(arrayOf(
                "app" to str("套件名（chats_latest 的 package）"),
                "chat" to str("對話名稱（chats_latest 的 chat）"),
                "action" to str("done、mute 或 unmute"),
            ), listOf("app", "chat", "action"))) { a ->
            val action = a.optString("action")
            if (action !in setOf("done", "mute", "unmute")) return@Tool ToolResult.error("action 要用 done、mute 或 unmute")
            val ok = u.mark(a.optString("app"), a.optString("chat"), action)
            if (ok) ToolResult.json(JSONObject().put("ok", true)) else ToolResult.error("找不到這個對話（app 要用套件名，chat 要一字不差）")
        },
    )
}
