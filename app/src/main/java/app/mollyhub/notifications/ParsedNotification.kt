package app.mollyhub.notifications

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

data class Msg(val sender: String?, val text: String, val time: Long)

/** What we pull out of a StatusBarNotification, before deciding whether to store it. */
data class ParsedNotification(
    val key: String,
    val packageName: String,
    val postedAt: Long,
    val title: String?,
    val text: String?,
    val bigText: String?,
    val subText: String?,
    val conversationTitle: String?,
    val isGroupConversation: Boolean,
    val messages: List<Msg>,
    val androidCategory: String?,
    val channelId: String?,
)

object NotificationDedupe {
    const val RECENT_WINDOW_MS = 10 * 60_000L

    /** Drops messages (same sender and text) already stored in one of [recentJson]. */
    fun withoutRecent(messages: List<Msg>, recentJson: List<String?>): List<Msg> {
        if (messages.isEmpty()) return messages
        val seen = recentJson.flatMap { fromJson(it) }.map { it.sender to it.text }.toHashSet()
        return messages.filter { (it.sender to it.text) !in seen }
    }

    /** A plain (non-chat) notification showing exactly what an earlier one showed. */
    fun sameText(title: String?, text: String?, bigText: String?, p: ParsedNotification): Boolean =
        (p.text != null || p.bigText != null) && title == p.title && text == p.text && bigText == p.bigText

    /**
     * Chat apps re-post the whole MessagingStyle history every time a new message arrives.
     * Keep only the messages newer than the newest one we already stored for this key.
     */
    fun newMessages(all: List<Msg>, lastStoredTime: Long?): List<Msg> =
        if (lastStoredTime == null) all else all.filter { it.time > lastStoredTime }

    fun hash(p: ParsedNotification, messages: List<Msg>): String {
        val s = buildString {
            append(p.packageName).append('\u0001')
            append(p.title).append('\u0001')
            append(p.text).append('\u0001')
            append(p.bigText).append('\u0001')
            append(p.subText).append('\u0001')
            messages.forEach { append(it.sender).append(':').append(it.text).append('@').append(it.time).append('\u0002') }
        }
        val d = MessageDigest.getInstance("SHA-1").digest(s.toByteArray())
        return d.joinToString("") { "%02x".format(it) }
    }

    fun latestMessageTime(json: String?): Long? {
        if (json.isNullOrEmpty()) return null
        val arr = JSONArray(json)
        var max: Long? = null
        for (i in 0 until arr.length()) {
            val t = arr.getJSONObject(i).optLong("time")
            if (max == null || t > max) max = t
        }
        return max
    }

    fun toJson(messages: List<Msg>): String? {
        if (messages.isEmpty()) return null
        val arr = JSONArray()
        messages.forEach {
            arr.put(JSONObject().put("sender", it.sender ?: JSONObject.NULL).put("text", it.text).put("time", it.time))
        }
        return arr.toString()
    }

    fun fromJson(json: String?): List<Msg> {
        if (json.isNullOrEmpty()) return emptyList()
        val arr = JSONArray(json)
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Msg(if (o.isNull("sender")) null else o.getString("sender"), o.getString("text"), o.getLong("time"))
        }
    }
}
