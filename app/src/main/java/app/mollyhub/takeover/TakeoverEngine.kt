package app.mollyhub.takeover

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Icon
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import android.util.LruCache
import androidx.core.graphics.PathParser
import androidx.core.graphics.drawable.toBitmap
import app.mollyhub.MainActivity
import app.mollyhub.data.MollyDb
import app.mollyhub.data.NotificationEntity
import app.mollyhub.data.SettingsStore
import app.mollyhub.notifications.NotificationParser
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 通知託管: decides what happens to each notification of a taken-over app, cancels the
 * original and re-posts the important ones under MollyHub's own per-category channels.
 */
class TakeoverEngine(private val context: Context, private val db: MollyDb, private val settings: SettingsStore) {
    private val dao = db.takeover()
    private val nm = context.getSystemService(NotificationManager::class.java)
    private val seedLock = Mutex()

    @Volatile private var iconsRepaired = false

    suspend fun ensureSeeded() = seedLock.withLock {
        if (!iconsRepaired) { iconsRepaired = true; runCatching { repairLucideIcons() } }
        if (settings.takeoverSeeded()) return@withLock
        dao.insertChannels(TakeoverDefaults.channels)
        if (dao.rules().isEmpty()) dao.insertRules(TakeoverDefaults.rules(System.currentTimeMillis()))
        settings.setTakeoverSeeded()
    }

    /** Whether MollyHub may post notifications at all. Without it nothing is cancelled except junk. */
    fun canPost(): Boolean = nm.areNotificationsEnabled()

    /** Notifications that are never taken over, whatever the app lists say. */
    fun isExempt(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification
        if (sbn.packageName == context.packageName) return true
        if (sbn.packageName in TakeoverRules.EXEMPT_PACKAGES) return true
        if (sbn.isOngoing || !sbn.isClearable) return true
        if (n.flags and Notification.FLAG_FOREGROUND_SERVICE != 0) return true
        if (n.fullScreenIntent != null) return true
        if (n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return true
        return n.category in setOf(
            Notification.CATEGORY_CALL, Notification.CATEGORY_MISSED_CALL, Notification.CATEGORY_ALARM,
            Notification.CATEGORY_NAVIGATION, Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_STOPWATCH,
            Notification.CATEGORY_PROGRESS,
        )
    }

    private fun isSummary(sbn: StatusBarNotification) = sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0

    /** Null when takeover is off. */
    suspend fun decide(sbn: StatusBarNotification): Decision? {
        val cfg = settings.takeoverNow()
        if (!cfg.enabled) return null
        if (isExempt(sbn) || isSummary(sbn)) return Decision.Native
        if (!TakeoverRules.isManaged(sbn.packageName, cfg.mode, cfg.nativeApps, cfg.managedApps)) return Decision.Native
        ensureSeeded()
        val p = NotificationParser.parse(context, sbn)
        val input = RuleInput(
            packageName = p.packageName, channelId = p.channelId, title = p.title,
            text = p.text ?: p.messages.lastOrNull()?.text, bigText = p.bigText, subText = p.subText,
            conversationTitle = p.conversationTitle,
        )
        val channels = dao.channels()
        return TakeoverRules.classify(input, dao.rules(), channels.map { it.key }.toSet())
    }

    /** Does what [decide] said: re-post and/or cancel the original. */
    suspend fun apply(service: NotificationListenerService, sbn: StatusBarNotification, decision: Decision?, ledgerTag: String? = null) {
        if (decision == null) return
        val cfg = settings.takeoverNow()
        try {
            if (decision == Decision.Native) {
                // A managed app's group summary would otherwise linger as an empty bundle.
                if (isSummary(sbn) && !isExempt(sbn) && canPost() &&
                    TakeoverRules.isManaged(sbn.packageName, cfg.mode, cfg.nativeApps, cfg.managedApps)
                ) service.cancelNotification(sbn.key)
                return
            }
            when (decision) {
                is Decision.Reposted -> {
                    val ch = dao.channel(decision.channel)
                    // Never lose a notification: if we can't show ours, keep the original.
                    if (ch == null || !canPost()) return
                    repost(sbn, ch, cfg, ledgerTag)
                    service.cancelNotification(sbn.key)
                }
                is Decision.Junk -> service.cancelNotification(sbn.key)
                Decision.Pending -> {
                    if (cfg.showPending) {
                        if (!canPost()) return
                        repost(sbn, null, cfg)
                    }
                    service.cancelNotification(sbn.key)
                }
                Decision.Native -> Unit
            }
        } catch (e: Exception) {
            Log.w("MollyHub", "takeover failed for ${sbn.key}", e)
        }
    }

    // ---- Android channels and posting ----

    private fun androidChannelId(ch: TakeoverChannelEntity) = "th_${ch.key}_v${ch.version}"
    private val pendingChannelId = "th_pending"

    private fun ensureGroup() {
        nm.createNotificationChannelGroup(NotificationChannelGroup(GROUP, "通知託管"))
    }

    private fun ensureChannel(ch: TakeoverChannelEntity?): String {
        ensureGroup()
        if (ch == null) {
            nm.createNotificationChannel(NotificationChannel(pendingChannelId, "待定", NotificationManager.IMPORTANCE_MIN).apply {
                group = GROUP; description = "規則都沒命中的通知（靜音）"
            })
            return pendingChannelId
        }
        val id = androidChannelId(ch)
        val importance = when (ch.level) {
            "pop" -> NotificationManager.IMPORTANCE_HIGH
            "ring" -> NotificationManager.IMPORTANCE_DEFAULT
            else -> NotificationManager.IMPORTANCE_LOW
        }
        nm.createNotificationChannel(NotificationChannel(id, ch.name, importance).apply { group = GROUP })
        return id
    }

    /** Call after editing a channel: renames it, or recreates it under a new id when the level changed. */
    /**
     * 0.18.2 joined Lucide's parts so that a part starting with a relative "m" was placed relative to the
     * previous part (strokes drawn off to the side). Channels saved with such a path get the fixed one.
     */
    private suspend fun repairLucideIcons() {
        val channels = dao.channels()
        if (channels.isEmpty()) return
        val fixed = LucideIcons.all(context).filter { "M0 0 " in it.path }.associate { it.path.replace("M0 0 ", "") to it.path }
        channels.forEach { ch -> fixed[ch.iconPath]?.let { saveChannel(ch.copy(iconPath = it)) } }
    }

    suspend fun saveChannel(new: TakeoverChannelEntity) {
        val old = dao.channel(new.key)
        val saved = if (old != null && old.level != new.level) {
            nm.deleteNotificationChannel(androidChannelId(old))
            new.copy(version = old.version + 1)
        } else new.copy(version = old?.version ?: new.version)
        dao.upsertChannel(saved)
        ensureChannel(saved)
    }

    suspend fun deleteChannel(key: String) {
        dao.channel(key)?.let { nm.deleteNotificationChannel(androidChannelId(it)) }
        dao.deleteRulesFor(key)
        dao.channelDeleted(key)
        dao.deleteChannel(key)
    }

    private fun repost(sbn: StatusBarNotification, ch: TakeoverChannelEntity?, cfg: SettingsStore.Takeover, ledgerTag: String? = null) {
        val p = NotificationParser.parse(context, sbn)
        val label = appLabel(sbn.packageName)
        val title = p.conversationTitle ?: p.title ?: label
        // 流水賬 status in front, e.g. 「【已標記✓課金】HK$229.80 …」.
        val tag = ledgerTag?.let { "【$it】" }.orEmpty()
        val text = tag + (p.messages.lastOrNull()?.let { m -> listOfNotNull(m.sender, m.text).joinToString("：") } ?: p.text ?: p.bigText ?: "")
        val big = p.bigText?.let { tag + it }
        val b = Notification.Builder(context, ensureChannel(ch))
            .setSmallIcon(Icon.createWithBitmap(iconBitmap(ch?.iconPath ?: TakeoverIcons.HOURGLASS)))
            .setSubText(listOfNotNull(ch?.name ?: "待定", label).joinToString(" · "))
            .setWhen(sbn.postTime).setShowWhen(true)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(tapIntent(sbn))
        ch?.let { b.setColor(it.color.toInt()) }
        val useApp = cfg.iconKind == SettingsStore.ICON_APP
        val avatar = (if (useApp) appIconBitmap(sbn.packageName) else null)
            ?: badgeBitmap(ch?.iconPath ?: TakeoverIcons.HOURGLASS, ch?.color ?: PENDING_COLOR)
        if (cfg.iconSide == SettingsStore.SIDE_LEFT) {
            val id = if (useApp) "th_app_${sbn.packageName}" else "th_${ch?.key ?: "pending"}"
            asConversation(b, id, if (useApp) label else ch?.name ?: "待定", title, big ?: text, sbn.postTime, avatar)
        } else {
            b.setContentTitle(title).setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(big ?: text))
                .setLargeIcon(Icon.createWithBitmap(avatar))
        }
        if (ch?.key == "otp") b.setTimeoutAfter(10 * 60_000L)
        // No Android-guessed buttons (it read the footer address as "Open map"); ours instead.
        b.setAllowSystemGeneratedContextualActions(false)
        val haystack = listOfNotNull(p.title, p.text, p.bigText, p.subText).joinToString("\n")
        findCode(haystack)?.let { code ->
            val pi = PendingIntent.getBroadcast(context, ("code:" + sbn.key).hashCode(),
                Intent(context, CopyCodeReceiver::class.java).putExtra(CopyCodeReceiver.EXTRA_CODE, code),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            b.addAction(Notification.Action.Builder(null as Icon?, "複製驗證碼 $code", pi).build())
        }
        findLink(haystack)?.let { url ->
            val pi = PendingIntent.getActivity(context, ("link:" + sbn.key).hashCode(),
                Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            b.addAction(Notification.Action.Builder(null as Icon?, "打開連結", pi).build())
        }
        b.extras.putString(EXTRA_ORIGINAL_KEY, sbn.key)
        val groupKey = groupKeyFor(ch, cfg)
        if (groupKey != null) b.setGroup(groupKey).setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
        nm.notify(TAG, sbn.key.hashCode(), b.build())
        if (groupKey != null) runCatching { postSummary(groupKey, ch, cfg) }.onFailure { Log.w("MollyHub", "group summary failed", it) }
    }

    // ---- Grouping: one swipe on the group header clears every re-post in it ----

    private fun groupKeyFor(ch: TakeoverChannelEntity?, cfg: SettingsStore.Takeover): String? = when (cfg.groupMode) {
        SettingsStore.GROUP_NONE -> null
        SettingsStore.GROUP_CATEGORY -> "mh_takeover_${ch?.key ?: "pending"}"
        else -> "mh_takeover_all"
    }

    private val summaryChannelId = "th_summary"

    /** Header of the group. It never alerts itself (children alert per their own channel). */
    private fun postSummary(groupKey: String, ch: TakeoverChannelEntity?, cfg: SettingsStore.Takeover) {
        val children = nm.activeNotifications.filter {
            it.tag == TAG && it.notification.group == groupKey && it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0
        }.sortedByDescending { it.notification.`when` }
        if (children.isEmpty()) return
        val all = cfg.groupMode != SettingsStore.GROUP_CATEGORY
        val channelId = if (all) {
            ensureGroup()
            nm.createNotificationChannel(NotificationChannel(summaryChannelId, "代發通知分組", NotificationManager.IMPORTANCE_DEFAULT).apply {
                group = GROUP; description = "把代發通知收在一起的標題列，本身不響也不彈出"
                setSound(null, null); enableVibration(false)
            })
            summaryChannelId
        } else ensureChannel(ch)
        val name = if (all) "代發通知" else ch?.name ?: "待定"
        val style = Notification.InboxStyle().setSummaryText("${children.size} 則")
        children.take(6).forEach { n ->
            val e = n.notification.extras
            val t = e.getCharSequence(Notification.EXTRA_TITLE) ?: e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
            val x = e.getCharSequence(Notification.EXTRA_TEXT)
            style.addLine(listOfNotNull(t, x).joinToString("："))
        }
        val icon = if (all) TakeoverIcons.ARCHIVE else ch?.iconPath ?: TakeoverIcons.HOURGLASS
        val b = Notification.Builder(context, channelId)
            .setSmallIcon(Icon.createWithBitmap(iconBitmap(icon)))
            .setContentTitle("$name · ${children.size} 則")
            .setContentText(children.mapNotNull { it.notification.extras.getCharSequence(Notification.EXTRA_TITLE) }.distinct().take(3).joinToString("、"))
            .setStyle(style)
            .setGroup(groupKey).setGroupSummary(true)
            .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        if (!all) ch?.let { b.setColor(it.color.toInt()) }
        nm.notify(SUMMARY_TAG, groupKey.hashCode(), b.build())
    }

    /**
     * Conversation layout: Android shows the shortcut's icon as a big avatar on the left, with the
     * small icon as a badge. That needs MessagingStyle plus a long-lived shortcut for the conversation.
     */
    private fun asConversation(b: Notification.Builder, shortcutId: String, shortcutLabel: String, title: String, text: String, time: Long, avatar: Bitmap) {
        val icon = Icon.createWithBitmap(avatar)
        val sender = Person.Builder().setName(title).setIcon(icon).setKey(shortcutId).build()
        val stamp = "${avatar.generationId}|$shortcutLabel"
        if (pushedShortcuts.get(shortcutId) != stamp) {
            runCatching {
                sm.pushDynamicShortcut(
                    ShortcutInfo.Builder(context, shortcutId)
                        .setShortLabel(shortcutLabel)
                        .setLongLived(true)
                        .setIcon(icon)
                        .setPerson(Person.Builder().setName(shortcutLabel).setIcon(icon).setKey(shortcutId).build())
                        .setIntent(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW))
                        .build(),
                )
                pushedShortcuts.put(shortcutId, stamp)
            }.onFailure { Log.w("MollyHub", "shortcut push failed", it) }
        }
        b.setShortcutId(shortcutId)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(
                Notification.MessagingStyle(Person.Builder().setName("我").build())
                    .setConversationTitle(title)
                    .setGroupConversation(false)
                    .addMessage(Notification.MessagingStyle.Message(text, time, sender)),
            )
    }

    /** A sample notification so the user can see a channel's icon and sound. */
    suspend fun testPost(ch: TakeoverChannelEntity) {
        val cfg = settings.takeoverNow()
        val avatar = (if (cfg.iconKind == SettingsStore.ICON_APP) appIconBitmap(context.packageName) else null) ?: badgeBitmap(ch.iconPath, ch.color)
        val title = "試發：${ch.name}"
        val text = "這是 MollyHub 代發通知的樣子"
        val b = Notification.Builder(context, ensureChannel(ch))
            .setSmallIcon(Icon.createWithBitmap(iconBitmap(ch.iconPath)))
            .setSubText("${ch.name} · MollyHub")
            .setColor(ch.color.toInt())
            .setAutoCancel(true)
        if (cfg.iconSide == SettingsStore.SIDE_LEFT) {
            val useApp = cfg.iconKind == SettingsStore.ICON_APP
            asConversation(b, if (useApp) "th_app_${context.packageName}" else "th_${ch.key}", if (useApp) "MollyHub" else ch.name, title, text, System.currentTimeMillis(), avatar)
        } else {
            b.setContentTitle(title).setContentText(text).setLargeIcon(Icon.createWithBitmap(avatar))
        }
        nm.notify(TAG, "test:${ch.key}".hashCode(), b.build())
    }

    /** Wraps the original tap action in [NotifTapActivity] so it still opens from split screen. */
    private fun tapIntent(sbn: StatusBarNotification): PendingIntent? {
        val original = sbn.notification.contentIntent ?: return launchIntent(sbn.packageName)
        val i = Intent(context, NotifTapActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_HISTORY or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            .putExtra(NotifTapActivity.EXTRA_PI, original)
            .putExtra(NotifTapActivity.EXTRA_PKG, sbn.packageName)
        return PendingIntent.getActivity(context, sbn.key.hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun launchIntent(pkg: String): PendingIntent? {
        val i = context.packageManager.getLaunchIntentForPackage(pkg) ?: return null
        return PendingIntent.getActivity(context, pkg.hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun appLabel(pkg: String): String = runCatching {
        context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    private val icons = LruCache<String, Bitmap>(32)
    private fun iconBitmap(path: String): Bitmap = icons.get(path) ?: renderIcon(path).also { icons.put(path, it) }

    private val sm = context.getSystemService(ShortcutManager::class.java)
    private val pushedShortcuts = LruCache<String, String>(64)

    private val appIcons = LruCache<String, Bitmap>(64)
    private fun appIconBitmap(pkg: String): Bitmap? = appIcons.get(pkg) ?: runCatching {
        context.packageManager.getApplicationIcon(pkg).toBitmap(192, 192)
    }.getOrNull()?.also { appIcons.put(pkg, it) }

    private val badges = LruCache<String, Bitmap>(32)
    private fun badgeBitmap(path: String, color: Long): Bitmap =
        "$color|$path".let { k -> badges.get(k) ?: renderBadge(path, color).also { badges.put(k, it) } }

    companion object {
        const val GROUP = "takeover"
        const val TAG = "takeover"
        const val SUMMARY_TAG = "takeover_summary"
        const val EXTRA_ORIGINAL_KEY = "mollyhub.original_key"

        /** Draws 24×24 path data as a white stroke on a transparent 96×96 bitmap (status-bar icon). */
        fun renderIcon(path: String, sizePx: Int = 96): Bitmap {
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val p = runCatching { PathParser.createPathFromPathData(path) }.getOrNull() ?: return bmp
            val canvas = Canvas(bmp)
            val s = sizePx / 24f
            canvas.scale(s, s)
            canvas.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; color = android.graphics.Color.WHITE; strokeWidth = 2f
                strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            })
            return bmp
        }

        /** Grey used for pending (no category) badges. */
        const val PENDING_COLOR = 0xFF6E6875

        /** The category icon as a white stroke centred on a filled circle of [color] (notification large icon). */
        fun renderBadge(path: String, color: Long, sizePx: Int = 192): Bitmap {
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val r = sizePx / 2f
            canvas.drawCircle(r, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.toInt() })
            val p = runCatching { PathParser.createPathFromPathData(path) }.getOrNull() ?: return bmp
            // Icon takes ~55% of the circle so it sits comfortably inside.
            val icon = sizePx * 0.55f
            canvas.translate((sizePx - icon) / 2f, (sizePx - icon) / 2f)
            canvas.scale(icon / 24f, icon / 24f)
            canvas.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; this.color = android.graphics.Color.WHITE; strokeWidth = 2f
                strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            })
            return bmp
        }

        private val CODE_HINT = Regex("(?i)驗證碼|验证码|認證碼|密碼|密码|校驗碼|動態碼|otp|one[- ]time|verification|security code|passcode|\\bcode\\b|確認碼|認証コード|確認コード")
        private val CODE = Regex("(?<![\\d\\-:/.,$])(\\d{4,8})(?![\\d\\-:/.,%])")

        /** A one-time code: only when the text talks about a code; a 4–8 digit number not part of a date, time or amount. */
        fun findCode(text: String): String? {
            if (!CODE_HINT.containsMatchIn(text)) return null
            return CODE.findAll(text).map { it.groupValues[1] }
                .firstOrNull { !(it.length == 4 && it.toInt() in 1990..2099) }
        }

        private val LINK = Regex("https?://[^\\s<>\"'）)]+")

        fun findLink(text: String): String? = LINK.find(text)?.value?.trimEnd('.', ',', '。', '，')

        fun inputOf(n: NotificationEntity) = RuleInput(
            packageName = n.packageName, channelId = n.channelId, title = n.title, text = n.text,
            bigText = n.bigText, subText = n.subText, conversationTitle = n.conversationTitle,
        )
    }
}
