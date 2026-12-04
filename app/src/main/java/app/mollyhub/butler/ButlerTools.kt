package app.mollyhub.butler

import app.mollyhub.mcp.Tool
import app.mollyhub.mcp.ToolResult
import org.json.JSONArray
import org.json.JSONObject

/** MCP tools to pass a message to the user's 管家 Bot (Cursor automation webhook) and look back at what was sent. */
class ButlerTools(
    private val butler: Butler,
    private val t: (Long) -> String,
    private val schema: (Array<out Pair<String, JSONObject>>, List<String>) -> JSONObject,
) {
    private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun int(desc: String) = JSONObject().put("type", "integer").put("description", desc)

    private fun json(s: ButlerSent) = JSONObject().put("time", t(s.at)).put("message", s.message).put("via", s.via)
        .put("ok", s.ok).put("http_status", s.status ?: JSONObject.NULL).put("error", s.error ?: JSONObject.NULL)

    val tools: List<Tool> = listOf(
        Tool("butler_send", "Send a message to 管家 Bot",
            "Passes a message to the user's 管家 Bot (a Cursor automation) by POSTing {\"message\": ...} to its webhook from the phone. " +
                "管家 then relays it to the user in Cantonese. Use it when the user asks you to tell 管家 something, or to leave them a note. " +
                "Returns the HTTP status (2xx = delivered to Cursor). The webhook URL and key are set in MollyHub (設定 › 帳號 › 管家 Bot) and are never shown. " +
                "Every send is logged; read it back with butler_history.",
            schema(arrayOf("message" to str("要傳給管家的內容（純文字，最多 8000 字）")), listOf("message"))) { a ->
            val msg = a.optString("message").trim()
            if (msg.isEmpty()) return@Tool ToolResult.error("message 是空的")
            if (msg.length > 8000) return@Tool ToolResult.error("message 太長（${msg.length} 字，上限 8000）")
            val r = butler.send(msg, "mcp")
            val o = json(r)
            if (r.ok) ToolResult.json(o) else ToolResult(JSONArray().put(JSONObject().put("type", "text").put("text", o.toString())), o, isError = true)
        },
        Tool("butler_history", "管家 Bot send log",
            "Messages sent to 管家 Bot through MollyHub (by MCP clients or the app's test button), newest first, with time and HTTP status.",
            schema(arrayOf("limit" to int("最多幾筆，預設 30，上限 ${Butler.MAX_HISTORY}")), emptyList())) { a ->
            val n = a.optInt("limit", 30).coerceIn(1, Butler.MAX_HISTORY)
            val list = butler.history().take(n)
            ToolResult.json(JSONObject().put("configured", butler.configured).put("count", list.size).put("sent", JSONArray(list.map(::json))))
        },
    )
}
