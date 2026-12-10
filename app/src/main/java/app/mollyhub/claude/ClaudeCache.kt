package app.mollyhub.claude

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/**
 * What the Claude rename page fetched before, kept on the phone so a revisit shows at once:
 * each day's chat list, and 老大's own messages per chat (reused while the chat's updated_at hasn't moved).
 */
class ClaudeCache(context: Context) {
    private val dir = File(context.filesDir, "claude_cache").apply { mkdirs() }

    data class Day(val chats: List<JSONObject>, val fetchedAt: Long)

    fun day(date: LocalDate): Day? = runCatching {
        val o = JSONObject(File(dir, "day_$date.json").readText())
        val a = o.getJSONArray("chats")
        Day((0 until a.length()).map { a.getJSONObject(it) }, o.optLong("fetched_at"))
    }.getOrNull()

    fun putDay(date: LocalDate, chats: List<JSONObject>) {
        val slim = JSONArray(chats.map { c ->
            JSONObject().put("uuid", c.optString("uuid")).put("name", c.optString("name"))
                .put("created_at", c.optString("created_at")).put("updated_at", c.optString("updated_at"))
        })
        File(dir, "day_$date.json").writeText(JSONObject().put("fetched_at", System.currentTimeMillis()).put("chats", slim).toString())
        prune()
    }

    /** 老大's messages for [uuid], only if cached for the same [updatedAt]. */
    fun mine(uuid: String, updatedAt: String): List<String>? = runCatching {
        val o = JSONObject(File(dir, "conv_$uuid.json").readText())
        if (o.optString("updated_at") != updatedAt) return null
        val a = o.getJSONArray("mine")
        (0 until a.length()).map { a.getString(it) }
    }.getOrNull()

    fun putMine(uuid: String, updatedAt: String, mine: List<String>) {
        File(dir, "conv_$uuid.json").writeText(JSONObject().put("updated_at", updatedAt).put("mine", JSONArray(mine)).toString())
    }

    /** Keeps every cached day in step after a rename (MCP renames too, which don't know the day). */
    fun rename(uuid: String, name: String) = edit(uuid) { a -> a.forEach { if (it.optString("uuid") == uuid) it.put("name", name) }; a }

    fun remove(uuid: String) {
        edit(uuid) { a -> a.filter { it.optString("uuid") != uuid } }
        File(dir, "conv_$uuid.json").delete()
    }

    private fun edit(uuid: String, change: (List<JSONObject>) -> List<JSONObject>) {
        for (f in dir.listFiles().orEmpty()) {
            if (!f.name.startsWith("day_")) continue
            val text = runCatching { f.readText() }.getOrNull() ?: continue
            if (!text.contains(uuid)) continue
            runCatching {
                val o = JSONObject(text)
                val a = o.getJSONArray("chats")
                val list = change((0 until a.length()).map { a.getJSONObject(it) })
                f.writeText(o.put("chats", JSONArray(list)).toString())
            }
        }
    }

    /** Keeps the newest 400 files (~a year of days plus their chats). */
    private fun prune() {
        val files = dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }
        files.drop(400).forEach { it.delete() }
    }

    fun clear() { dir.listFiles().orEmpty().forEach { it.delete() } }
}
