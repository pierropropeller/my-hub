package app.mollyhub.unreplied

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import app.mollyhub.MollyHubApp
import app.mollyhub.butler.Butler
import app.mollyhub.butler.ButlerSent
import app.mollyhub.data.FeatureStore
import app.mollyhub.data.MollyDb
import app.mollyhub.data.NotificationEntity
import app.mollyhub.data.UnrepliedConfig
import app.mollyhub.notifications.AutoClear
import app.mollyhub.notifications.NotificationDedupe
import app.mollyhub.notifications.NotificationParser
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** One line of a chat, as far as the notification showed it. */
data class ChatLine(val at: Long, val sender: String?, val text: String)

/** A conversation with its recent lines, for the bot message, the MCP tool and the screen. */
data class ChatView(val thread: ChatThreadEntity?, val packageName: String, val appLabel: String, val chat: String, val isGroup: Boolean, val lines: List<ChatLine>) {
    val lastAt get() = lines.lastOrNull()?.at ?: thread?.lastAt ?: 0L
    val waiting get() = thread?.waiting == true
}

/**
 * 未回覆訊息: keeps track of which chats are waiting on the user, passes the ones left too long to a bot
 * (傳話對象) to draft replies, and sends a daily digest of the latest message in every chat.
 */
class Unreplied(private val context: Context, private val db: MollyDb, private val features: FeatureStore, private val butler: Butler) {
    private val dao get() = db.chatThreads()
    private val lock = Mutex()

    /** Apps whose chats count: the 聊天 category, plus apps added, minus apps switched off. */
    suspend fun watchedApps(cfg: UnrepliedConfig? = null): Set<String> {
        val c = cfg ?: features.unrepliedNow()
        return AutoClear.chatApps(context) + c.extraApps - c.offApps
    }

    /** Called for every newly stored notification. */
    suspend fun onRecorded(n: NotificationEntity) {
        val cfg = features.unrepliedNow()
        if (n.packageName !in watchedApps(cfg)) return
        val chat = Logic.chatOf(n) ?: return
        if (cfg.isMuted(n.packageName, chat) || !Logic.looksLikeChat(n)) return
        val lines = Logic.lines(n)
        val last = lines.lastOrNull() ?: return
        lock.withLock {
            val cur = dao.get(n.packageName, chat)
            if (last.sender == null && n.messagesJson != null) {
                // The user's own reply (inline reply, or the app showing what they sent): no longer waiting.
                dao.put(base(cur, n, chat, last).copy(waiting = false, waitingSince = null, pendingSince = null, handledAt = last.at, handledHow = "reply"))
            } else {
                // An app that takes its notification back and posts a new one straight away hasn't been read.
                val resumed = cur != null && !cur.waiting && cur.handledHow == "app" && cur.handledAt != null && n.postedAt - cur.handledAt < 5_000
                val since = when {
                    cur?.waiting == true -> cur.waitingSince ?: last.at
                    resumed -> cur!!.waitingSince ?: last.at
                    else -> lines.first().at
                }
                val pending = if (cur?.waiting == true || resumed) cur!!.pendingSince ?: lines.first().at else lines.first().at
                dao.put(base(cur, n, chat, last).copy(waiting = true, waitingSince = since, pendingSince = pending,
                    handledAt = null, handledHow = null, inShade = true))
            }
        }
        schedule()
    }

    private fun base(cur: ChatThreadEntity?, n: NotificationEntity, chat: String, last: ChatLine) = ChatThreadEntity(
        id = cur?.id ?: 0, packageName = n.packageName, appLabel = n.appLabel, chat = chat, isGroup = n.isGroupConversation,
        lastAt = maxOf(last.at, cur?.lastAt ?: 0), lastSender = last.sender, lastText = last.text.take(500), sbnKey = n.sbnKey,
        waiting = cur?.waiting ?: false, waitingSince = cur?.waitingSince, pendingSince = cur?.pendingSince, sentAt = cur?.sentAt,
        handledAt = cur?.handledAt, handledHow = cur?.handledHow, inShade = true,
    )

    /** A notification left the shade. Only the user or the app itself count as "dealt with". */
    suspend fun onRemoved(sbn: StatusBarNotification, reason: Int) {
        if (sbn.packageName == context.packageName) return
        val how = Logic.handledHow(reason)
        val p = runCatching { NotificationParser.parse(context, sbn) }.getOrNull()
        val chat = (p?.conversationTitle ?: p?.title)?.trim()?.takeIf { it.isNotEmpty() }
        lock.withLock {
            val hits = buildList {
                chat?.let { dao.get(sbn.packageName, it) }?.let(::add)
                dao.byKey(sbn.key).filter { t -> none { it.id == t.id } && t.packageName == sbn.packageName }.let(::addAll)
            }.filter { it.waiting }
            val now = System.currentTimeMillis()
            hits.forEach { t ->
                dao.put(if (how != null) t.copy(waiting = false, handledAt = now, handledHow = how, inShade = false)
                else t.copy(inShade = false))
            }
        }
        if (how != null) schedule()
    }

    /** When the listener (re)connects: chats that left the shade while MollyHub wasn't listening count as seen; chats still in the shade but unknown start waiting. */
    suspend fun reconcile(active: List<StatusBarNotification>) {
        val cfg = features.unrepliedNow()
        val watched = watchedApps(cfg)
        val shown = active.filter { it.packageName in watched && !it.isOngoing && !NotificationParser.shouldIgnore(context, it, true) }
        val keys = shown.map { it.key }.toSet()
        lock.withLock {
            val now = System.currentTimeMillis()
            dao.waiting().filter { it.inShade && it.sbnKey != null && it.sbnKey !in keys }.forEach {
                dao.put(it.copy(waiting = false, handledAt = now, handledHow = "gone", inShade = false))
            }
            shown.forEach { sbn ->
                val p = runCatching { NotificationParser.parse(context, sbn) }.getOrNull() ?: return@forEach
                val chat = (p.conversationTitle ?: p.title)?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
                if (cfg.isMuted(sbn.packageName, chat) || dao.get(sbn.packageName, chat) != null) return@forEach
                if (p.messages.isEmpty() && sbn.packageName !in Logic.TEXT_CHAT_APPS && sbn.notification.category != "msg") return@forEach
                val last = p.messages.lastOrNull()
                val at = last?.time ?: sbn.postTime
                val label = app.mollyhub.ui.common.appLabel(context, sbn.packageName)
                dao.put(ChatThreadEntity(packageName = sbn.packageName, appLabel = label, chat = chat, isGroup = p.isGroupConversation,
                    lastAt = at, lastSender = last?.sender ?: chat, lastText = Logic.clean(last?.text ?: p.text ?: "").take(500), sbnKey = sbn.key,
                    waiting = true, waitingSince = p.messages.firstOrNull()?.time ?: at, pendingSince = p.messages.firstOrNull()?.time ?: at,
                    sentAt = null, handledAt = null, handledHow = null, inShade = true))
            }
        }
        schedule()
    }

    /** From the screen or MCP: done = dealt with by hand; mute / unmute = never count this chat. */
    suspend fun mark(pkg: String, chat: String, action: String): Boolean {
        when (action) {
            "mute" -> features.updateUnreplied { it.copy(muted = it.muted + "$pkg|$chat") }
            "unmute" -> { features.updateUnreplied { it.copy(muted = it.muted - "$pkg|$chat") }; return true }
        }
        val done = lock.withLock {
            val t = dao.get(pkg, chat) ?: return@withLock false
            if (t.waiting) dao.put(t.copy(waiting = false, handledAt = System.currentTimeMillis(), handledHow = "manual"))
            true
        }
        schedule()
        return done || action == "mute"
    }

    /** Chats waiting on the user, oldest first, with their unanswered lines. Muted chats and apps no longer watched are left out. */
    suspend fun waiting(maxLines: Int = 12): List<ChatView> {
        val cfg = features.unrepliedNow()
        val watched = watchedApps(cfg)
        return dao.waiting().filter { it.packageName in watched && !cfg.isMuted(it.packageName, it.chat) }
            .map { t -> view(t.packageName, t.appLabel, t.chat, t.isGroup, t, linesOf(t.packageName, t.chat, t.waitingSince ?: t.lastAt, maxLines)) }
    }

    /** Every chat with a message since [since], newest first, each with its last [perChat] lines. */
    suspend fun latest(since: Long, perChat: Int = 3, app: String? = null, waitingOnly: Boolean = false): List<ChatView> {
        val cfg = features.unrepliedNow()
        val pkgs = watchedApps(cfg).filter { app == null || it.equals(app, true) || app.equals(appLabelOf(it), true) || appLabelOf(it).contains(app, true) }
        if (pkgs.isEmpty()) return emptyList()
        val rows = db.notifications().forPackages(pkgs, since, System.currentTimeMillis() + 1)
        val threads = dao.since(0).associateBy { it.packageName to it.chat }
        return rows.filter { Logic.looksLikeChat(it) }.groupBy { it.packageName to (Logic.chatOf(it) ?: "") }
            .filterKeys { (p, c) -> c.isNotEmpty() && !cfg.isMuted(p, c) }
            .map { (k, list) ->
                val t = threads[k]
                view(k.first, list.last().appLabel, k.second, list.any { it.isGroupConversation }, t, list.flatMap(Logic::lines).sortedBy { it.at }.takeLast(perChat))
            }
            .filter { !waitingOnly || it.waiting }
            .sortedByDescending { it.lastAt }
    }

    private fun view(pkg: String, label: String, chat: String, group: Boolean, t: ChatThreadEntity?, lines: List<ChatLine>) =
        ChatView(t, pkg, label, chat, group, lines)

    private fun appLabelOf(pkg: String) = app.mollyhub.ui.common.appLabel(context, pkg)

    private suspend fun linesOf(pkg: String, chat: String, from: Long, max: Int): List<ChatLine> =
        db.notifications().forPackages(listOf(pkg), from - 1_000, System.currentTimeMillis() + 1)
            .filter { Logic.chatOf(it) == chat }.flatMap(Logic::lines).filter { it.at >= from - 1_000 }.sortedBy { it.at }.takeLast(max)

    // ---- sending ----

    /** After a failed send (bot down, no recipient) the idle check waits this long instead of firing again at once. */
    @Volatile private var retryAfter = 0L

    /** Chats whose oldest not-yet-sent message is older than the idle threshold (and not older than 3 days). */
    suspend fun dueIdle(now: Long = System.currentTimeMillis()): List<ChatView> {
        val cfg = features.unrepliedNow()
        val cut = now - cfg.idleHours * 3_600_000L
        return waiting().filter { v -> v.thread?.pendingSince?.let { it <= cut && it >= now - MAX_AGE_MS } == true }
    }

    /** Sends the overdue chats to the idle recipient. [force] sends every waiting chat now (the 「而家傳」 button). */
    suspend fun sendIdle(force: Boolean = false, via: String = "unreplied"): ButlerSent? {
        val cfg = features.unrepliedNow()
        val r = recipient(cfg.idleTo) ?: run { if (!force) retryAfter = System.currentTimeMillis() + RETRY_MS; return null }
        val chats = if (force) waiting() else dueIdle()
        if (chats.isEmpty()) return null
        val sent = butler.send(r, Logic.idleMessage(chats, cfg.idleHours, System.currentTimeMillis(), force), via)
        retryAfter = if (sent.ok) 0 else sent.at + RETRY_MS
        if (sent.ok) lock.withLock {
            chats.mapNotNull { it.thread }.forEach { t -> dao.get(t.packageName, t.chat)?.let { dao.put(it.copy(pendingSince = null, sentAt = sent.at)) } }
        }
        return sent
    }

    /** The daily digest: the latest lines of every chat in the last 24 hours. Null when there's nothing to send or no recipient. */
    suspend fun sendDaily(via: String = "daily"): ButlerSent? {
        val cfg = features.unrepliedNow()
        val r = recipient(cfg.dailyTo) ?: return null
        val now = System.currentTimeMillis()
        val chats = latest(now - DAY_MS, perChat = 3, waitingOnly = cfg.dailyWaitingOnly)
        val msg = Logic.dailyMessage(chats, now)
        return butler.send(r, msg, via)
    }

    fun recipient(id: String?) = butler.recipients().firstOrNull { it.id == id } ?: butler.recipients().singleOrNull()?.takeIf { id == null }

    // ---- alarms ----

    suspend fun schedule() = runCatching {
        val cfg = features.unrepliedNow()
        val am = context.getSystemService(AlarmManager::class.java)
        fun pi(req: Int, action: String) = PendingIntent.getBroadcast(context, req, Intent(context, UnrepliedReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun set(ms: Long, p: PendingIntent) =
            if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, p)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, p)

        val idle = pi(REQ_IDLE, ACTION_IDLE)
        am.cancel(idle)
        if (cfg.idleOn) {
            val now = System.currentTimeMillis()
            val watched = watchedApps(cfg)
            val next = dao.waiting().filter { it.packageName in watched && !cfg.isMuted(it.packageName, it.chat) }
                .mapNotNull { it.pendingSince }.filter { it >= now - MAX_AGE_MS }.minOrNull()
            next?.let { set(maxOf(now + 30_000, retryAfter, it + cfg.idleHours * 3_600_000L), idle) }
        }
        val daily = pi(REQ_DAILY, ACTION_DAILY)
        am.cancel(daily)
        if (cfg.dailyOn) Logic.nextDaily(cfg.dailyTime, ZonedDateTime.now(ZoneId.systemDefault()))?.let { set(it.toInstant().toEpochMilli(), daily) }
    }.onFailure { Log.w("MollyHub", "unreplied schedule failed", it) }

    companion object {
        const val REQ_IDLE = 42
        const val REQ_DAILY = 43
        const val ACTION_IDLE = "app.mollyhub.unreplied.IDLE"
        const val ACTION_DAILY = "app.mollyhub.unreplied.DAILY"
        const val DAY_MS = 86_400_000L
        const val MAX_AGE_MS = 3 * DAY_MS
        const val RETRY_MS = 30 * 60_000L
    }
}

/** Pure rules, kept apart so they can be unit tested. */
object Logic {
    /** Apps that put chat lines in plain text instead of MessagingStyle. */
    val TEXT_CHAT_APPS = setOf("com.tencent.mm", "com.tencent.mobileqq")
    private val COUNT_PREFIX = Regex("^\\[\\d+[条條]\\]\\s*")

    fun chatOf(n: NotificationEntity): String? = (n.conversationTitle ?: n.title)?.trim()?.takeIf { it.isNotEmpty() }

    /** A message from a person, not a login alert or a "checking for messages" line. */
    fun looksLikeChat(n: NotificationEntity) = n.messagesJson != null || n.packageName in TEXT_CHAT_APPS || n.androidCategory == "msg"

    fun clean(text: String) = text.replace(COUNT_PREFIX, "").trim()

    fun lines(n: NotificationEntity): List<ChatLine> {
        val msgs = NotificationDedupe.fromJson(n.messagesJson)
        if (msgs.isNotEmpty()) return msgs.map { ChatLine(it.time, it.sender, it.text) }
        val text = clean(n.text ?: n.bigText ?: return emptyList())
        if (text.isEmpty()) return emptyList()
        // WeChat group lines read "name: text".
        val m = Regex("^([^:：\n]{1,40})(?:: |：)\\s*(.+)$", RegexOption.DOT_MATCHES_ALL).find(text)
        return if (m != null) listOf(ChatLine(n.postedAt, m.groupValues[1].trim(), m.groupValues[2].trim()))
        else listOf(ChatLine(n.postedAt, chatOf(n), text))
    }

    /** NotificationListenerService removal reasons that mean the user (or the app, after the user read it) dealt with the chat. */
    fun handledHow(reason: Int): String? = when (reason) {
        NotificationListenerService.REASON_CLICK -> "click"
        NotificationListenerService.REASON_CANCEL, NotificationListenerService.REASON_GROUP_SUMMARY_CANCELED -> "swipe"
        NotificationListenerService.REASON_APP_CANCEL, NotificationListenerService.REASON_APP_CANCEL_ALL -> "app"
        else -> null // 全部清除, MollyHub's own clearing, timeouts, snoozes
    }

    fun howLabel(how: String?) = when (how) {
        "click" -> "點開了"; "swipe" -> "滑走了"; "app" -> "在 app 看了"; "reply" -> "回覆了"; "gone" -> "通知不見了"; "manual" -> "標了已回"; else -> ""
    }

    fun nextDaily(time: String, now: ZonedDateTime): ZonedDateTime? {
        val t = runCatching { LocalTime.parse(time) }.getOrNull() ?: return null
        val today = now.toLocalDate().atTime(t).atZone(now.zone)
        return if (today.isAfter(now)) today else today.plusDays(1)
    }

    fun ago(ms: Long): String {
        val m = ms / 60_000
        return when {
            m < 60 -> "${maxOf(m, 1)} 分鐘"
            m < 24 * 60 -> "${m / 60} 小時" + (if (m % 60 >= 10) " ${m % 60} 分" else "")
            else -> "${m / (24 * 60)} 日" + (if ((m / 60) % 24 > 0) " ${(m / 60) % 24} 小時" else "")
        }
    }

    private val HM = DateTimeFormatter.ofPattern("HH:mm")
    private val MDHM = DateTimeFormatter.ofPattern("M/d HH:mm")
    private fun hm(ms: Long, now: Long): String {
        val z = ZoneId.systemDefault()
        val d = Instant.ofEpochMilli(ms).atZone(z)
        return if (d.toLocalDate() == LocalDate.ofInstant(Instant.ofEpochMilli(now), z)) d.format(HM) else d.format(MDHM)
    }

    private val CIRCLED = "①②③④⑤⑥⑦⑧⑨⑩⑪⑫⑬⑭⑮⑯⑰⑱⑲⑳"
    private fun num(i: Int) = if (i < CIRCLED.length) CIRCLED[i].toString() else "${i + 1}."

    private fun block(i: Int, v: ChatView, head: String, now: Long, budget: Int): String = buildString {
        append(num(i)).append(' ').append(v.appLabel).append("｜").append(v.chat).append(if (v.isGroup) "（群組）" else "").append(" · ").append(head).append('\n')
        v.lines.forEach { l ->
            append(hm(l.at, now)).append(' ')
            if (v.isGroup || l.sender != v.chat) append(l.sender ?: "我").append("：")
            append(l.text.replace('\n', ' ').take(300)).append('\n')
        }
    }.let { if (it.length > budget) it.take(budget) + "…\n" else it }

    private fun fit(head: String, blocks: List<String>, tail: String, cap: Int = 7_800): String {
        val out = StringBuilder(head)
        var used = head.length + tail.length
        var shown = 0
        for (b in blocks) {
            if (used + b.length + 1 > cap) break
            out.append('\n').append(b); used += b.length + 1; shown++
        }
        if (shown < blocks.size) out.append("\n（還有 ${blocks.size - shown} 個對話放不下，可用 MollyHub MCP 的 chats_latest 查）\n")
        return out.append(tail).toString()
    }

    fun idleMessage(chats: List<ChatView>, hours: Int, now: Long, force: Boolean): String {
        val head = if (force) "【MollyHub・未回覆訊息】老大而家有 ${chats.size} 個對話未回，請逐個幫佢 draft 回覆。\n"
        else "【MollyHub・未回覆訊息】以下 ${chats.size} 個對話已經等咗老大超過 $hours 個鐘，請逐個幫佢 draft 回覆。\n"
        val blocks = chats.mapIndexed { i, v -> block(i, v, "等咗 ${ago(now - (v.thread?.waitingSince ?: v.lastAt))}", now, 2_500) }
        return fit(head, blocks, "\n要求：跟返對方嘅語言同語氣，每個對話一段，直接俾可以複製嘅回覆；唔肯定嘅地方用［ ］標出嚟問老大。老大會自己睇完再發。")
    }

    fun dailyMessage(chats: List<ChatView>, now: Long): String {
        if (chats.isEmpty()) return "【MollyHub・每日聊天摘要】過去 24 小時冇新聊天訊息，唔使做嘢 (´-ω-`)"
        val waiting = chats.count { it.waiting }
        val head = "【MollyHub・每日聊天摘要】過去 24 小時有 ${chats.size} 個對話有新訊息，其中 $waiting 個老大仲未處理。以下係每個對話最後幾句。\n"
        val blocks = chats.mapIndexed { i, v ->
            val state = if (v.waiting) "未回（等咗 ${ago(now - (v.thread?.waitingSince ?: v.lastAt))}）" else "已處理" + howLabel(v.thread?.handledHow).let { if (it.isEmpty()) "" else "：$it" }
            block(i, v, state, now, 1_200)
        }
        return fit(head, blocks, "\n請睇吓邊啲需要老大回（問題、約時間、要佢做嘢嘅優先），幫佢 draft 回覆；唔使回嘅列個名就得。")
    }
}

class UnrepliedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as MollyHubApp
        val pending = goAsync()
        app.appScope.launch {
            try {
                val u = app.container.unreplied
                val cfg = app.container.features.unrepliedNow()
                when (intent.action) {
                    Unreplied.ACTION_IDLE -> if (cfg.idleOn) runCatching { u.sendIdle() }.onFailure { Log.w("MollyHub", "unreplied idle send failed", it) }
                    Unreplied.ACTION_DAILY -> if (cfg.dailyOn) runCatching { u.sendDaily() }.onFailure { Log.w("MollyHub", "unreplied daily send failed", it) }
                }
                u.schedule()
            } finally { pending.finish() }
        }
    }
}
