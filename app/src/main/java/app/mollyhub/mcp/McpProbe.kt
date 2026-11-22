package app.mollyhub.mcp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Checks that another MCP server answers `initialize`. Connection test only; its tools aren't proxied. */
object McpProbe {
    suspend fun test(url: String, token: String): String = withContext(Dispatchers.IO) {
        runCatching {
            val c = (URL(url.trim()).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; doOutput = true
                connectTimeout = 10_000; readTimeout = 15_000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json, text/event-stream")
                if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer ${token.trim()}")
            }
            val body = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "initialize").put("params", JSONObject()
                .put("protocolVersion", "2025-06-18").put("capabilities", JSONObject())
                .put("clientInfo", JSONObject().put("name", "mollyhub").put("version", "1")))
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            if (code == 401) return@runCatching "需要授權（401）：請確認存取金鑰"
            if (code >= 400) return@runCatching "連線失敗（HTTP $code）"
            val text = c.inputStream.bufferedReader().readText()
            // Streamable HTTP may answer as SSE: take the first data: line.
            val json = text.lineSequence().firstOrNull { it.startsWith("data:") }?.removePrefix("data:")?.trim() ?: text
            val info = JSONObject(json).optJSONObject("result")?.optJSONObject("serverInfo")
            if (info != null) "已連線：${info.optString("name")} ${info.optString("version")}".trim() else "有回應，但不像 MCP 伺服器"
        }.getOrElse { "連線失敗：${it.message ?: it.javaClass.simpleName}" }
    }
}
