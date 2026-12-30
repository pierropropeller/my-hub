package app.mollyhub.grok

import app.mollyhub.claude.ClaudeTitles
import app.mollyhub.mcp.Tool
import app.mollyhub.mcp.ToolResult
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

/** MCP tools for 老大's own grok.com chats: list them (with 老大's message count) and rename them, same title format as Claude's. */
class GrokTools(
    private val grok: GrokClient,
    private val schema: (Array<out Pair<String, JSONObject>>, List<String>) -> JSONObject,
) {
    private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun int(desc: String) = JSONObject().put("type", "integer").put("description", desc)
    private fun bool(desc: String) = JSONObject().put("type", "boolean").put("description", desc)
    private fun s(vararg p: Pair<String, JSONObject>, required: List<String> = emptyList()) = schema(p, required)
    private val zone: ZoneId get() = ZoneId.systemDefault()

    private fun day(v: String?): LocalDate? = when (v?.trim()?.lowercase()) {
        null, "" -> null
        "today", "今天" -> LocalDate.now(zone)
        "yesterday", "昨天" -> LocalDate.now(zone).minusDays(1)
        else -> runCatching { LocalDate.parse(v.trim().take(10)) }.getOrElse { throw IllegalArgumentException("date 要像 2026-12-08、today 或 yesterday") }
    }

    private fun local(iso: String) = ClaudeTitles.parseIso(iso)?.atZoneSameInstant(zone)?.toLocalDateTime()?.toString()?.replace('T', ' ')?.substringBefore('.')

    private suspend fun listTool(a: JSONObject): ToolResult {
        if (!GrokClient.loggedIn()) return ToolResult.error("還沒登入 grok.com（MollyHub › 設定 › 帳號管理 › Grok）")
        val date = day(a.optString("date").ifBlank { null })
        val limit = a.optInt("limit", 30).coerceIn(1, 100)
        val withTurns = if (a.has("with_messages")) a.getBoolean("with_messages") else date != null
        val picked = mutableListOf<JSONObject>()
        var next: String? = null
        if (date == null) {
            val page = grok.chats(limit, a.optString("page_token").ifBlank { null })
            page.optJSONArray("conversations")?.let { arr -> for (i in 0 until arr.length()) picked += arr.getJSONObject(i) }
            next = page.optString("nextPageToken").ifBlank { null }
        } else picked += grok.createdOn(date, zone, limit)
        val details = if (withTurns) coroutineScope {
            val gate = Semaphore(4)
            picked.take(60).map { c -> async { gate.withPermit { runCatching { grok.myMessages(c.getString("conversationId")) } } } }.map { it.await() }
        } else emptyList()
        val maxChars = a.optInt("message_chars", 200).coerceIn(20, 2000)
        val out = JSONArray()
        picked.take(limit).forEachIndexed { i, c ->
            val id = c.optString("conversationId")
            val created = c.optString("createTime")
            val o = JSONObject()
                .put("id", id)
                .put("title", c.optString("title"))
                .put("created", local(created))
                .put("updated", local(c.optString("modifyTime")))
                .put("link", "https://grok.com/c/$id")
            if (c.optBoolean("starred")) o.put("starred", true)
            if (c.optBoolean("temporary")) o.put("temporary", true)
            val date0 = ClaudeTitles.datePrefix(created, zone)
            val d = details.getOrNull(i)
            if (d != null) d.fold(
                onSuccess = { mine ->
                    o.put("turns", mine.size)
                    o.put("prefix", ClaudeTitles.prefix(date0, mine.size))
                    o.put("my_messages", JSONArray(mine.take(8).map { if (it.length > maxChars) it.take(maxChars) + "…" else it }))
                },
                onFailure = { o.put("prefix", ClaudeTitles.prefix(date0, null)).put("turns_error", it.message) },
            ) else o.put("prefix", ClaudeTitles.prefix(date0, null))
            out.put(o)
        }
        return ToolResult.json(JSONObject()
            .put("count", out.length()).put("conversations", out)
            .apply { if (date == null) put("next_page_token", next ?: JSONObject.NULL) else put("date", date.toString()) }
            .put("title_format", "「prefix」緊接文字，例：2026 Dec 8 (1)日本國際工時收入（日期 = 建立日、括號 = 老大發了幾則訊息）"))
    }

    private suspend fun renameTool(a: JSONObject): ToolResult {
        if (!GrokClient.loggedIn()) return ToolResult.error("還沒登入 grok.com（MollyHub › 設定 › 帳號管理 › Grok）")
        val arr = a.optJSONArray("renames") ?: JSONArray()
        if (arr.length() == 0) return ToolResult.error("renames 是空的")
        if (arr.length() > 60) return ToolResult.error("一次最多 60 個")
        // grok.com's rename also sets starred, so keep each chat's current star (looked up in the recent list when not given).
        val stars = HashMap<String, Boolean>()
        suspend fun star(id: String): Boolean {
            stars[id]?.let { return it }
            var token: String? = null
            repeat(5) {
                val page = runCatching { grok.chats(60, token) }.getOrNull() ?: return false
                val list = page.optJSONArray("conversations") ?: return false
                for (i in 0 until list.length()) list.getJSONObject(i).let { stars[it.optString("conversationId")] = it.optBoolean("starred") }
                stars[id]?.let { return it }
                token = page.optString("nextPageToken").ifBlank { null } ?: return false
            }
            return false
        }
        val results = JSONArray()
        var ok = 0
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            val id = r.optString("id").trim()
            val title = r.optString("title").trim()
            val res = JSONObject().put("id", id).put("title", title)
            if (id.isEmpty() || title.isEmpty()) { results.put(res.put("ok", false).put("error", "id 和 title 都要有")); continue }
            runCatching { grok.rename(id, title.take(500), if (r.has("starred")) r.getBoolean("starred") else star(id)) }
                .onSuccess { ok++; res.put("ok", true) }
                .onFailure { res.put("ok", false).put("error", it.message) }
            results.put(res)
        }
        return ToolResult.json(JSONObject().put("renamed", ok).put("failed", arr.length() - ok).put("results", results))
    }

    val tools = listOf(
        Tool("grok_chats_list", "List grok.com chats",
            "老大's own grok.com conversations (needs the Grok login in MollyHub › 帳號管理). Give date (2026-12-08 / yesterday / today) for every chat CREATED that day in the phone's time zone, oldest first, with turns (= how many messages 老大 sent on the current branch), prefix (e.g. \"2026 Dec 8 (3)\") and my_messages (老大's own messages, trimmed) so you can name them. Without date: newest-modified first, paged with limit/page_token. To retitle in 老大's format, call grok_chats_rename with title = prefix + short topic, no space after the bracket: \"2026 Dec 8 (1)日本國際工時收入\".",
            s("date" to str("建立日期：2026-12-08、yesterday 或 today。不填就按最近更新列出"),
                "limit" to int("最多幾個（1–100，預設 30）"),
                "page_token" to str("不填 date 時翻頁用（上一頁的 next_page_token）"),
                "with_messages" to bool("要不要逐個讀對話算輪數和取老大的訊息（填 date 時預設 true，否則 false；最多 60 個）"),
                "message_chars" to int("每則訊息最多幾字（預設 200）"))) { listTool(it) },
        Tool("grok_chats_rename", "Rename grok.com chats",
            "Renames 老大's grok.com conversations (same request as renaming in the sidebar; the star is kept). Pass renames = [{id, title}, …], up to 60. Each one reports ok or its error.",
            s("renames" to JSONObject().put("type", "array").put("description", "要改的對話").put("items",
                JSONObject().put("type", "object").put("properties", JSONObject()
                    .put("id", str("對話 id（grok.com/c/ 後面那串，即 grok_chats_list 的 id）"))
                    .put("title", str("新標題"))
                    .put("starred", bool("可選：順便設星標；不填就保留原本的")))
                    .put("required", JSONArray(listOf("id", "title"))).put("additionalProperties", false)),
                required = listOf("renames"))) { renameTool(it) },
    )
}
