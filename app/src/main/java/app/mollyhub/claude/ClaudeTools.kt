package app.mollyhub.claude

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

/** MCP tools for 老大's own claude.ai chats: list them (with 老大's message count) and rename them. */
class ClaudeTools(
    private val claude: ClaudeClient,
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
        val date = day(a.optString("date").ifBlank { null })
        val limit = a.optInt("limit", 30).coerceIn(1, 100)
        val withTurns = if (a.has("with_messages")) a.getBoolean("with_messages") else date != null
        val picked = mutableListOf<JSONObject>()
        var offset = a.optInt("offset", 0).coerceAtLeast(0)
        var more = false
        var scanned = 0
        if (date == null) {
            val (items, m) = claude.list(limit, offset)
            picked += items; more = m; offset += items.size
        } else {
            // The list is newest-updated first; a chat made on [date] was updated on or after it, so stop once updates fall before it.
            val start = date.atStartOfDay(zone).toOffsetDateTime()
            while (true) {
                val (items, m) = claude.list(50, offset)
                more = m; offset += items.size; scanned += items.size
                for (item in items) if (ClaudeTitles.localDate(item.optString("created_at"), zone) == date) picked += item
                val oldest = items.lastOrNull()?.optString("updated_at")?.let { ClaudeTitles.parseIso(it) }
                if (!m || items.isEmpty() || (oldest != null && oldest.isBefore(start)) || scanned >= 500 || picked.size >= limit) break
            }
            picked.sortBy { it.optString("created_at") }
        }
        val details = if (withTurns) coroutineScope {
            val gate = Semaphore(4)
            picked.take(60).map { c -> async { gate.withPermit { runCatching { claude.conversation(c.getString("uuid")) } } } }.map { it.await() }
        } else emptyList()
        val maxChars = a.optInt("message_chars", 200).coerceIn(20, 2000)
        val out = JSONArray()
        picked.take(limit).forEachIndexed { i, c ->
            val created = c.optString("created_at")
            val o = JSONObject()
                .put("uuid", c.optString("uuid"))
                .put("name", c.optString("name"))
                .put("created", local(created))
                .put("updated", local(c.optString("updated_at")))
                .put("link", "https://claude.ai/chat/${c.optString("uuid")}")
            if (c.optBoolean("is_starred")) o.put("starred", true)
            c.optJSONObject("project")?.optString("name")?.ifBlank { null }?.let { o.put("project", it) }
            c.optString("summary").ifBlank { null }?.let { o.put("summary", it) }
            val date0 = ClaudeTitles.datePrefix(created, zone)
            val d = details.getOrNull(i)
            if (d != null) d.fold(
                onSuccess = { conv ->
                    val mine = ClaudeTitles.humanMessages(conv)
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
            .apply { if (date == null) put("has_more", more).put("next_offset", offset) else put("date", date.toString()) }
            .put("title_format", "「prefix」緊接文字，例：2026 Dec 8 (1)日本國際工時收入（日期 = 建立日、括號 = 老大發了幾則訊息）"))
    }

    private suspend fun renameTool(a: JSONObject): ToolResult {
        val arr = a.optJSONArray("renames") ?: JSONArray()
        if (arr.length() == 0) return ToolResult.error("renames 是空的")
        if (arr.length() > 60) return ToolResult.error("一次最多 60 個")
        val results = JSONArray()
        var ok = 0
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            val uuid = r.optString("uuid").trim()
            val name = r.optString("name").trim()
            val res = JSONObject().put("uuid", uuid).put("name", name)
            if (uuid.isEmpty() || name.isEmpty()) { results.put(res.put("ok", false).put("error", "uuid 和 name 都要有")); continue }
            runCatching { claude.rename(uuid, name.take(500)) }
                .onSuccess { ok++; res.put("ok", true) }
                .onFailure { res.put("ok", false).put("error", it.message) }
            results.put(res)
        }
        return ToolResult.json(JSONObject().put("renamed", ok).put("failed", arr.length() - ok).put("results", results))
    }

    val tools = listOf(
        Tool("claude_chats_list", "List claude.ai chats",
            "老大's own claude.ai conversations (needs the claude.ai login in MollyHub › 帳號管理). Give date (2026-12-08 / yesterday / today) for every chat CREATED that day in the phone's time zone, oldest first, with turns (= how many messages 老大 sent on the current branch), prefix (e.g. \"2026 Dec 8 (3)\") and my_messages (老大's own messages, trimmed) so you can name them. Without date: newest-updated first, paged with limit/offset. To retitle in 老大's format, call claude_chats_rename with name = prefix + short topic, no space after the bracket: \"2026 Dec 8 (1)日本國際工時收入\".",
            s("date" to str("建立日期：2026-12-08、yesterday 或 today。不填就按最近更新列出"),
                "limit" to int("最多幾個（1–100，預設 30）"),
                "offset" to int("不填 date 時翻頁用"),
                "with_messages" to bool("要不要逐個讀對話算輪數和取老大的訊息（填 date 時預設 true，否則 false；最多 60 個）"),
                "message_chars" to int("每則訊息最多幾字（預設 200）"))) { listTool(it) },
        Tool("claude_chats_rename", "Rename claude.ai chats",
            "Renames 老大's claude.ai conversations (same request as renaming in the sidebar). Pass renames = [{uuid, name}, …], up to 60. Each one reports ok or its error.",
            s("renames" to JSONObject().put("type", "array").put("description", "要改的對話").put("items",
                JSONObject().put("type", "object").put("properties", JSONObject()
                    .put("uuid", str("對話 uuid（claude.ai/chat/ 後面那串）"))
                    .put("name", str("新標題")))
                    .put("required", JSONArray(listOf("uuid", "name"))).put("additionalProperties", false)),
                required = listOf("renames"))) { renameTool(it) },
    )
}
