package app.mollyhub.period

import app.mollyhub.AppContainer
import app.mollyhub.mcp.Tool
import app.mollyhub.mcp.ToolResult
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * MCP tools for 生理期 (so 管家 reads and writes through MollyHub instead of the Notion database).
 * Wording stays neutral: 經期／中段窗／排卵日／黃體期, nothing about pregnancy.
 */
class PeriodTools(private val c: AppContainer, private val schema: (Array<out Pair<String, JSONObject>>, List<String>) -> JSONObject) {
    private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private val repo get() = c.period

    private fun entryJson(e: PeriodEntry) = JSONObject().put("start", e.start.toString()).put("end", e.lastDay.toString())
        .put("days", e.length).put("cycle", e.cycle ?: JSONObject.NULL)

    private fun date(s: String?): LocalDate? = s?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }

    /** Where [d] sits in the cycle, plus the one-day events 管家 mentions in the 早報. */
    private fun dayJson(d: LocalDate, st: PeriodCalc.Status, entries: List<PeriodEntry>): JSONObject {
        val o = JSONObject().put("date", d.toString())
        val inPeriod = entries.lastOrNull { d >= it.start && d <= it.lastDay }
        val next = st.nextStart
        val ov = st.ovulation
        val events = JSONArray()
        val phase = when {
            inPeriod != null -> { o.put("period_day", ChronoUnit.DAYS.between(inPeriod.start, d) + 1); "經期" }
            next == null || ov == null -> null
            d >= next -> "預計經期（未有記錄）"
            d >= ov.minusDays(5) && d <= ov.plusDays(1) -> "中段窗"
            d > ov -> "黃體期"
            else -> "經期後"
        }
        o.put("phase", phase ?: JSONObject.NULL)
        if (ov != null) {
            if (d == ov.minusDays(5)) events.put("中段窗首日")
            if (d == ov) events.put("排卵日")
            if (d == ov.plusDays(1)) events.put("入黃體期首日")
        }
        if (next != null && inPeriod == null) {
            val n = ChronoUnit.DAYS.between(d, next)
            when {
                n in 1..3 -> events.put("預計經期前 $n 日")
                n == 0L -> events.put("預計經期當日")
                n < 0 -> events.put("過咗預計日 ${-n} 日仍未有新記錄")
            }
        }
        return o.put("events", events)
    }

    val tools = listOf(
        Tool("period_status", "Period status and prediction",
            "生理期：最新一次、而家第幾日、預計下次、中段窗／排卵日／黃體期（按下次經期前 14 日推算，只係日曆估算）。" +
                "預測規則：最新 start + cycle；cycle = 剛完成嗰個（21–45 日內），否則其餘最近最多 6 個有效 cycle 嘅中位數，冇就用預設 32。" +
                "date 可以問某一日（預設今日）。記錄以手機為準（Notion Period/Log 只係副本）。",
            schema(arrayOf("date" to str("要問嘅日子 YYYY-MM-DD，預設今日")), emptyList())) { a ->
            runCatching { repo.syncIfStale() }
            val d = date(a.optString("date")) ?: LocalDate.now()
            val entries = repo.visible
            val st = repo.status(d)
            val o = JSONObject()
                .put("latest", st.latest?.let(::entryJson) ?: JSONObject.NULL)
                .put("cycle_used", st.cycle).put("period_length_used", st.length)
                .put("next_start", st.nextStart?.toString() ?: JSONObject.NULL)
                .put("ovulation", st.ovulation?.toString() ?: JSONObject.NULL)
                .put("window", st.ovulation?.let { "${it.minusDays(5)} – ${it.plusDays(1)}" } ?: JSONObject.NULL)
                .put("luteal", if (st.ovulation != null && st.nextStart != null) "${st.ovulation.plusDays(1)} – ${st.nextStart.minusDays(1)}" else JSONObject.NULL)
                .put("today", dayJson(d, st, entries))
                .put("notion_error", repo.error.value ?: JSONObject.NULL)
            ToolResult.json(o)
        },
        Tool("period_list", "List recorded periods",
            "生理期記錄（新到舊）：start、end、日數、cycle（到下一次 start 嘅日數，最新一筆係 null）。",
            schema(arrayOf("limit" to JSONObject().put("type", "integer").put("description", "幾多筆，預設 12")), emptyList())) { a ->
            runCatching { repo.syncIfStale() }
            val n = a.optInt("limit", 12).coerceIn(1, 200)
            ToolResult.json(JSONObject().put("periods", JSONArray().apply { repo.visible.reversed().take(n).forEach { put(entryJson(it)) } })
                .put("notion_error", repo.error.value ?: JSONObject.NULL))
        },
        Tool("period_save", "Record a period (start / end)",
            "記生理期：嚟咗就叫 period_save(start)；完咗再叫 period_save(start, end) 改 end。start 同現有記錄相差 10 日內當係同一次（會改嗰筆）。" +
                "end 預設 start+4。上一筆嘅 Cycle 會自動填，再同步去 Notion Period/Log。",
            schema(arrayOf("start" to str("嚟嘅日子 YYYY-MM-DD，預設今日"), "end" to str("最後一日 YYYY-MM-DD，可留空")), emptyList())) { a ->
            val start = date(a.optString("start")) ?: LocalDate.now()
            val end = date(a.optString("end"))
            if (a.optString("end").isNotBlank() && end == null) return@Tool ToolResult.error("end 要係 YYYY-MM-DD")
            val r = runCatching { repo.save(start, end) }.getOrElse { return@Tool ToolResult.error(it.message ?: "失敗") }
            val notion: Any = if (!repo.configured()) "未設定 Notion，只存喺手機" else
                runCatching { repo.sync() }.exceptionOrNull()?.message?.let { "稍後再同步：$it" } ?: true
            val st = repo.status()
            ToolResult.json(JSONObject().put("ok", true).put("created", r.created).put("saved", entryJson(repo.visible.first { it.start == start }))
                .put("previous", r.previous?.let { p -> repo.visible.firstOrNull { it.start == p.start }?.let(::entryJson) } ?: JSONObject.NULL)
                .put("next_start", st.nextStart?.toString() ?: JSONObject.NULL).put("notion", notion))
        },
        Tool("period_delete", "Delete a period record",
            "刪走一筆生理期記錄（用 start 日期認），Notion 嗰行都會封存。記錯先用。",
            schema(arrayOf("start" to str("嗰筆嘅 start YYYY-MM-DD")), listOf("start"))) { a ->
            val start = date(a.optString("start")) ?: return@Tool ToolResult.error("start 要係 YYYY-MM-DD")
            if (!repo.delete(start)) return@Tool ToolResult.error("搵唔到 $start 開始嘅記錄")
            runCatching { repo.sync() }
            ToolResult.json(JSONObject().put("ok", true).put("notion_error", repo.error.value ?: JSONObject.NULL))
        },
    )
}
