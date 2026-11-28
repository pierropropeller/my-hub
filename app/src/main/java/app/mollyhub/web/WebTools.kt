package app.mollyhub.web

import app.mollyhub.mcp.Tool
import app.mollyhub.mcp.ToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** MCP tools that read any web page (e.g. QR ordering menus) through the phone's hidden WebView. */
class WebTools(
    private val web: WebCaptures,
    private val t: (Long) -> String,
    private val schema: (Array<out Pair<String, JSONObject>>, List<String>) -> JSONObject,
) {
    private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun int(desc: String) = JSONObject().put("type", "integer").put("description", desc)
    private fun bool(desc: String) = JSONObject().put("type", "boolean").put("description", desc)
    private fun s(vararg p: Pair<String, JSONObject>, required: List<String> = emptyList()) = schema(p, required)
    private fun block(s: String) = JSONObject().put("type", "text").put("text", s)

    /** What a part looks like once shrunk for reading. */
    private fun render(p: WebPart, trim: Boolean, keepImages: Boolean): String =
        if (p.type == "json") WebTrim.shrinkJson(p.body, trim, keepImages) ?: p.body
        else WebTrim.tidyText(if (p.type.contains("html")) WebTrim.htmlToText(p.body) else p.body)

    private fun summary(r: WebCaptureResult, trim: Boolean) = JSONObject()
        .put("capture_id", r.id).put("requested_url", r.requestedUrl).put("final_url", r.finalUrl).put("title", r.title)
        .put("captured_at", t(r.startedAt)).put("seconds", r.durationMs / 1000.0).put("end_reason", r.endReason).put("mode", r.mode)
        .put("page_text_chars", r.pageText.length)
        .put("responses", JSONArray().apply {
            r.parts.forEach { p ->
                put(JSONObject().put("part", p.index.toString()).put("kind", p.kind).put("method", p.method).put("url", p.url.take(300))
                    .put("status", p.status).put("type", p.type).put("raw_chars", p.body.length).put("chars", render(p, trim, false).length))
            }
        })
        .put("embedded", JSONArray().apply {
            r.embedded.forEach { p -> put(JSONObject().put("part", "embedded:${p.index}").put("name", p.url).put("type", p.type).put("raw_chars", p.body.length)) }
        })

    private fun partOf(r: WebCaptureResult, part: String): WebPart? = when {
        part.startsWith("embedded:") -> part.removePrefix("embedded:").toIntOrNull()?.let { r.embedded.getOrNull(it) }
        else -> part.toIntOrNull()?.let { r.parts.getOrNull(it) }
    }

    val tools: List<Tool> = listOf(
        Tool("web_capture_fetch", "Read a web page's data",
            "Opens a URL on the user's phone in a hidden browser (like a QR-code ordering menu: pinme, fnbees, etc.), lets the page's own JavaScript run, " +
                "scrolls it, and records every JSON/text response it loads (fetch, XHR, WebSocket) plus the final page text and embedded JSON. " +
                "No per-site parser: you read the raw data. Returns a summary of all parts plus, within budget_chars, the page text and the biggest JSON parts " +
                "(trimmed: empty fields, image URLs and base64 blobs dropped). Read any part in full with web_capture_read. " +
                "Takes ~10–40 s. Pages that need a tap to enter or a login won't show their data.",
            s("url" to str("網址（或含網址的文字，例如掃 QR 得到的連結）"),
                "max_seconds" to int("最多等幾秒，預設 30，上限 70"),
                "scroll" to bool("自動往下捲讓頁面載入更多，預設 true"),
                "budget_chars" to int("這次回傳最多幾個字元的內容，預設 60000，上限 150000；0 = 只要摘要"),
                required = listOf("url"))) { a ->
            val url = WebTrim.findUrl(a.getString("url")) ?: return@Tool ToolResult.error("找不到網址：${a.getString("url")}")
            val r = web.fetch(url, a.optInt("max_seconds", 30).coerceIn(8, 70), a.optBoolean("scroll", true), "mcp")
            ToolResult(withContext(Dispatchers.Default) { fetchContent(r, a.optInt("budget_chars", 60_000).coerceIn(0, 150_000)) })
        },

        Tool("web_capture_read", "Read part of a captured page",
            "One part of a capture from web_capture_fetch: part = a response number from its summary (\"3\"), \"text\" for the rendered page text, " +
                "or \"embedded:N\". Page with offset/max_chars. trim=false gives the exact raw JSON.",
            s("capture_id" to str("web_capture_fetch / web_captures_list 給的 capture_id"),
                "part" to str("回應編號、text 或 embedded:N。省略 = 只回摘要"),
                "offset" to int("從第幾個字元開始，預設 0"),
                "max_chars" to int("最多幾個字元，預設 60000，上限 150000"),
                "trim" to bool("精簡 JSON（去掉空值、圖片網址、base64），預設 true"),
                "keep_images" to bool("精簡時保留圖片網址，預設 false"),
                required = listOf("capture_id"))) { a ->
            val r = withContext(Dispatchers.IO) { web.get(a.getString("capture_id")) } ?: return@Tool ToolResult.error("沒有這個 capture_id")
            val part = a.optString("part").trim()
            val trim = a.optBoolean("trim", true)
            if (part.isEmpty()) return@Tool ToolResult.json(summary(r, trim))
            val body = withContext(Dispatchers.Default) {
                if (part == "text") r.pageText else partOf(r, part)?.let { render(it, trim, a.optBoolean("keep_images", false)) }
            } ?: return@Tool ToolResult.error("沒有這個 part：$part")
            val off = a.optInt("offset", 0).coerceIn(0, body.length)
            val max = a.optInt("max_chars", 60_000).coerceIn(500, 150_000)
            val chunk = body.substring(off, minOf(body.length, off + max))
            val head = "part $part · 字元 $off–${off + chunk.length} / ${body.length}" +
                (if (off + chunk.length < body.length) " · 還有，下次用 offset=${off + chunk.length}" else "") +
                (partOf(r, part)?.let { " · ${it.method} ${it.url.take(200)}" } ?: "")
            ToolResult(JSONArray().put(block(head)).put(block(chunk)))
        },

        Tool("web_captures_list", "Recent page captures",
            "Pages captured recently (by web_capture_fetch, or links the user shared into MollyHub), newest first.",
            s("limit" to int("最多幾筆，預設 20"))) { a ->
            val rows = withContext(Dispatchers.IO) { web.list(a.optInt("limit", 20).coerceIn(1, 40)) }
            ToolResult.json(JSONObject().put("running", web.running ?: JSONObject.NULL).put("captures", JSONArray().apply {
                rows.forEach { m ->
                    put(JSONObject().put("capture_id", m.optString("id")).put("captured_at", t(m.optLong("started_at")))
                        .put("source", m.optString("source")).put("url", m.optString("requested_url")).put("final_url", m.optString("final_url"))
                        .put("title", m.optString("title")).put("responses", m.optInt("responses")).put("page_text_chars", m.optInt("page_text_chars")))
                }
            }))
        },
    )

    private fun fetchContent(r: WebCaptureResult, budget: Int): JSONArray {
        val out = JSONArray().put(block(summary(r, true).toString()))
        var left = budget
        if (left <= 0) return out
        if (r.pageText.isNotBlank()) {
            val cap = minOf(left, maxOf(8000, budget / 3))
            val txt = r.pageText.take(cap)
            out.put(block("### part text（頁面文字）" + (if (txt.length < r.pageText.length) " · 前 ${txt.length}/${r.pageText.length} 字" else "") + "\n" + txt))
            left -= txt.length
        }
        val ranked = (r.parts + r.embedded).filter { it.type == "json" }
            .map { it to render(it, true, false) }.filter { it.second.length >= 120 }
            .sortedByDescending { it.second.length }
        for ((p, body) in ranked) {
            if (left < 1500) break
            val id = if (p.kind == "embedded") "embedded:${p.index}" else p.index.toString()
            val chunk = body.take(left)
            out.put(block("### part $id · ${p.method} ${p.url.take(200)}" +
                (if (chunk.length < body.length) " · 前 ${chunk.length}/${body.length} 字，其餘用 web_capture_read" else "") + "\n" + chunk))
            left -= chunk.length
        }
        return out
    }
}
