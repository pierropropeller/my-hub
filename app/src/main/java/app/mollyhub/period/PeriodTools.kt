package app.mollyhub.period

import app.mollyhub.mcp.Tool
import app.mollyhub.mcp.ToolResult
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import org.json.JSONArray
import org.json.JSONObject

class PeriodTools(private val store: PeriodStore, private val schema: (Array<out Pair<String, JSONObject>>, List<String>) -> JSONObject) {
    private fun str(d: String) = JSONObject().put("type", "string").put("description", d)
    private fun date(a: JSONObject, k: String) = a.optString(k).takeIf { it.isNotBlank() }?.let { LocalDate.parse(it) }

    private fun json(e: PeriodEntry) = JSONObject().put("start", e.start.toString()).put("end", e.lastDay.toString())
        .put("days", ChronoUnit.DAYS.between(e.start, e.lastDay) + 1).put("cycle", e.cycle ?: JSONObject.NULL)

    private fun status(d: LocalDate): JSONObject {
        val s = store.status(d)
        return JSONObject().put("date", d.toString()).put("latest", s.latest?.let(::json) ?: JSONObject.NULL).put("cycle", s.cycle)
            .put("next_start", s.nextStart?.toString() ?: JSONObject.NULL).put("ovulation", s.ovulation?.toString() ?: JSONObject.NULL)
            .put("period_day", s.periodDay ?: JSONObject.NULL).put("days_to_next", s.daysToNext ?: JSONObject.NULL)
            .put("note", "只係日曆估算")
    }

    val tools = listOf(
        Tool("period_status", "Period status and prediction", "生理期：最新一次、而家第幾日、預計下次、排卵日（日曆估算）。date 可以問某一日。",
            schema(arrayOf("date" to str("YYYY-MM-DD，預設今日")), emptyList())) { a ->
            ToolResult.json(status(date(a, "date") ?: LocalDate.now()))
        },
        Tool("period_list", "List recorded periods", "生理期記錄（新到舊）。",
            schema(arrayOf("limit" to JSONObject().put("type", "integer").put("description", "幾多筆，預設 12")), emptyList())) { a ->
            ToolResult.json(JSONObject().put("periods", JSONArray().apply { store.list().take(a.optInt("limit", 12).coerceAtLeast(1)).forEach { put(json(it)) } }))
        },
        Tool("period_save", "Record a period (start / end)",
            "記生理期：嚟咗叫 period_save(start)；完咗再叫 period_save(start, end)。start 同現有記錄相差 10 日內當係同一次。end 預設 start+4。",
            schema(arrayOf("start" to str("嚟嘅日子 YYYY-MM-DD，預設今日"), "end" to str("最後一日 YYYY-MM-DD，可留空")), emptyList())) { a ->
            val start = date(a, "start") ?: LocalDate.now()
            val end = date(a, "end")
            if (end != null && end < start) return@Tool ToolResult.error("end 早過 start")
            store.save(start, end)
            store.syncAll()
            ToolResult.json(status(LocalDate.now()))
        },
        Tool("period_delete", "Delete a period record", "刪走一筆生理期記錄（用 start 日期認），Notion 嗰行都會封存。",
            schema(arrayOf("start" to str("嗰筆嘅 start YYYY-MM-DD")), listOf("start"))) { a ->
            val start = date(a, "start") ?: return@Tool ToolResult.error("要 start")
            if (!store.delete(start)) return@Tool ToolResult.error("沒有這筆")
            store.syncAll()
            ToolResult.json(JSONObject().put("ok", true))
        },
    )
}
