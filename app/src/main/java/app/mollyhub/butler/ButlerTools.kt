package app.mollyhub.butler

import app.mollyhub.mcp.Tool
import app.mollyhub.mcp.ToolResult
import org.json.JSONArray
import org.json.JSONObject

/** MCP tools to pass a message to one of the user's bots (傳話對象: 管家, 郭波, …) and look back at what was sent. */
class ButlerTools(
    private val butler: Butler,
    private val t: (Long) -> String,
    private val schema: (Array<out Pair<String, JSONObject>>, List<String>) -> JSONObject,
) {
    private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun int(desc: String) = JSONObject().put("type", "integer").put("description", desc)

    private fun json(s: ButlerSent) = JSONObject().put("time", t(s.at)).put("to", s.to).put("message", s.message).put("via", s.via)
        .put("ok", s.ok).put("http_status", s.status ?: JSONObject.NULL).put("error", s.error ?: JSONObject.NULL)

    private fun names() = butler.recipients().map { it.name }

    val tools: List<Tool> = listOf(
        Tool("butler_recipients", "List bots you can message",
            "The user's bots that take messages through MollyHub (設定 › 傳話對象), e.g. 管家 or 郭波 (Cursor automations). " +
                "Returns each name and whether it's ready. Webhook URLs and keys are never shown.",
            schema(arrayOf(), emptyList())) {
            ToolResult.json(JSONObject().put("recipients", JSONArray(butler.recipients().map {
                JSONObject().put("name", it.name).put("ready", it.configured)
            })))
        },
        Tool("butler_send", "Send a message to one of the user's bots",
            "Passes a message to one of the user's bots (see butler_recipients, e.g. 管家 or 郭波) by POSTing {\"message\": ...} to its webhook from the phone. " +
                "The bot then relays it to the user. Use it when the user asks you to tell that bot something, or to chat with it. " +
                "Returns the HTTP status (2xx = delivered). Every send is logged; read it back with butler_history.",
            schema(arrayOf(
                "to" to str("對象名稱，例如 管家、郭波（用 butler_recipients 查）。只有一個對象時可省略"),
                "message" to str("要傳的內容（純文字，最多 8000 字）"),
            ), listOf("message"))) { a ->
            val msg = a.optString("message").trim()
            if (msg.isEmpty()) return@Tool ToolResult.error("message 是空的")
            if (msg.length > 8000) return@Tool ToolResult.error("message 太長（${msg.length} 字，上限 8000）")
            val to = a.optString("to").takeIf { it.isNotBlank() }
            val r = butler.find(to) ?: return@Tool ToolResult.error(
                if (names().isEmpty()) "還沒有傳話對象：請老大到 MollyHub 設定 › 傳話對象 新增"
                else (if (to == null) "有多個對象，請用 to 指定：" else "找不到「$to」。可選：") + names().joinToString("、"))
            val sent = butler.send(r, msg, "mcp")
            val o = json(sent)
            if (sent.ok) ToolResult.json(o) else ToolResult(JSONArray().put(JSONObject().put("type", "text").put("text", o.toString())), o, isError = true)
        },
        Tool("butler_history", "Bot message log",
            "Messages sent to the user's bots through MollyHub (by MCP clients or the app's test button), newest first, with time, recipient and HTTP status.",
            schema(arrayOf(
                "to" to str("只看某個對象（可省略）"),
                "limit" to int("最多幾筆，預設 30，上限 ${Butler.MAX_HISTORY}"),
            ), emptyList())) { a ->
            val n = a.optInt("limit", 30).coerceIn(1, Butler.MAX_HISTORY)
            val to = a.optString("to").takeIf { it.isNotBlank() }
            val list = butler.history().filter { to == null || it.to.equals(to, true) }.take(n)
            ToolResult.json(JSONObject().put("count", list.size).put("sent", JSONArray(list.map(::json))))
        },
    )
}
