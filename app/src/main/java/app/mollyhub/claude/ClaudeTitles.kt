package app.mollyhub.claude

import org.json.JSONArray
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 老大's claude.ai chat title format: "2026 Dec 8 (1)日本國際工時收入"
 * = creation date in the phone's time zone, then (number of messages 老大 sent), then the hand-typed text.
 */
object ClaudeTitles {
    private val DATE = DateTimeFormatter.ofPattern("yyyy MMM d", Locale.ENGLISH)

    /** Old prefix at the start of a name, so renaming twice doesn't stack prefixes. */
    private val PREFIX = Regex("""^\s*(?:\d{4} [A-Z][a-z]{2} \d{1,2}\s*)?(?:\(\d+\)\s*)?""")

    fun parseIso(iso: String): OffsetDateTime? = runCatching { OffsetDateTime.parse(iso) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(iso.replace(Regex("""(\.\d{1,9})?Z$"""), "Z")) }.getOrNull()

    fun datePrefix(createdAt: String, zone: ZoneId): String? = parseIso(createdAt)?.atZoneSameInstant(zone)?.format(DATE)

    fun localDate(createdAt: String, zone: ZoneId) = parseIso(createdAt)?.atZoneSameInstant(zone)?.toLocalDate()

    /** "2026 Dec 8 (3)" — the part Claude or the app puts in front of the typed text. */
    fun prefix(date: String?, turns: Int?): String = buildString {
        if (date != null) append(date)
        if (turns != null) { if (isNotEmpty()) append(' '); append('(').append(turns).append(')') }
    }

    fun build(date: String?, turns: Int?, text: String): String {
        val p = prefix(date, turns)
        val t = text.trim()
        return when {
            p.isEmpty() -> t
            turns == null && t.isNotEmpty() -> "$p $t"
            else -> p + t
        }
    }

    private val DATED = Regex("""^\s*\d{4} [A-Z][a-z]{2} \d{1,2}\b""")
    fun hasDatePrefix(name: String) = DATED.containsMatchIn(name)

    fun stripPrefix(name: String): String = name.replaceFirst(PREFIX, "").trim()

    private fun messageText(m: JSONObject): String {
        m.optString("text").takeIf { it.isNotBlank() }?.let { return it }
        val parts = m.optJSONArray("content") ?: JSONArray()
        return (0 until parts.length()).mapNotNull { i ->
            parts.optJSONObject(i)?.takeIf { it.optString("type") == "text" }?.optString("text")?.ifBlank { null }
        }.joinToString("\n")
    }

    /** Texts of the messages 老大 sent on the conversation's current branch, oldest first. */
    fun humanMessages(conversation: JSONObject): List<String> {
        val ms = conversation.optJSONArray("chat_messages") ?: return emptyList()
        return (0 until ms.length()).mapNotNull { ms.optJSONObject(it) }
            .filter { it.optString("sender") == "human" }
            .sortedBy { it.optInt("index", 0) }
            .map { messageText(it).trim() }
    }
}
