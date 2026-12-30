package app.mollyhub.claude

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

/** One claude.ai chat opened on a day. [mine] = 老大's own messages (null until read), [turns] = their count. */
data class ClaudeChat(
    val uuid: String, val name: String, val createdAt: String, val updatedAt: String,
    val mine: List<String>? = null, val error: String? = null,
) {
    val turns: Int? get() = mine?.size
    val firstLine: String? get() = mine?.firstOrNull()?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()
}

/** A day's chats plus when they were fetched; [fresh] = false while this is the cached copy and a refresh is still running. */
data class ClaudeDay(val date: LocalDate, val chats: List<ClaudeChat>, val fetchedAt: Long, val fresh: Boolean)

/** Cached-first access to "chats opened on a day", shared by the rename page, the nav day view and anything else. */
class ClaudeDays(private val client: ClaudeClient) {
    private val cache get() = client.cache


    /** What the phone already has for [date] (list + cached own messages), without the network. */
    fun cached(date: LocalDate): ClaudeDay? = cache.day(date)?.let { d ->
        ClaudeDay(date, d.chats.map { o -> fromJson(o).let { c -> c.copy(mine = cache.mine(c.uuid, c.updatedAt)) } }, d.fetchedAt, fresh = false)
    }

    /**
     * Fetches [date]'s list again, then 老大's messages for every chat whose updated_at moved (others come from cache).
     * [onChat] is called as each chat's messages arrive, so a UI can fill in counts progressively.
     */
    suspend fun refresh(date: LocalDate, zone: ZoneId, onList: (List<ClaudeChat>) -> Unit = {}, onChat: (ClaudeChat) -> Unit = {}): ClaudeDay {
        val raw = client.createdOn(date, zone)
        cache.putDay(date, raw)
        val list = raw.map { o -> fromJson(o).let { c -> c.copy(mine = cache.mine(c.uuid, c.updatedAt)) } }
        onList(list)
        val gate = Semaphore(4)
        val full = coroutineScope {
            list.map { c ->
                async {
                    if (c.mine != null) c else gate.withPermit {
                        runCatching { ClaudeTitles.humanMessages(client.conversation(c.uuid)) }
                            .map { m -> cache.putMine(c.uuid, c.updatedAt, m); c.copy(mine = m) }
                            .getOrElse { c.copy(error = it.message ?: "讀取失敗") }
                            .also(onChat)
                    }
                }
            }.awaitAll()
        }
        return ClaudeDay(date, full, System.currentTimeMillis(), fresh = true)
    }

    /** Cached copy first (if any), then the refreshed day. Skips the network when [force] is false and a cache exists. */
    fun flow(date: LocalDate, zone: ZoneId, force: Boolean = false): Flow<ClaudeDay> = flow {
        val c = cached(date)
        if (c != null) emit(c)
        if (c == null || force || c.chats.any { it.mine == null }) emit(refresh(date, zone))
    }

    /** Shortcut for one-off callers: cache if present, else fetch. */
    suspend fun chatsOn(date: LocalDate, zone: ZoneId = ZoneId.systemDefault(), force: Boolean = false): List<ClaudeChat> =
        (if (force) null else cached(date)?.takeIf { d -> d.chats.all { it.mine != null } })?.chats ?: refresh(date, zone).chats

    /** Both also update the cache (done inside ClaudeClient, so MCP renames count too). */
    suspend fun rename(uuid: String, name: String) = client.rename(uuid, name)
    suspend fun delete(uuid: String) = client.delete(uuid)

    private fun fromJson(o: JSONObject) = ClaudeChat(o.optString("uuid"), o.optString("name"), o.optString("created_at"), o.optString("updated_at"))
}
