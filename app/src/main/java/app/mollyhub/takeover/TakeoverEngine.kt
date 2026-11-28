package app.mollyhub.takeover

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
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

    suspend fun ensureSeeded() = seedLock.withLock {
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
    suspend fun apply(service: NotificationListenerService, sbn: StatusBarNotification, decision: Decision?) {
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
                    repost(sbn, ch)
                    service.cancelNotification(sbn.key)
                }
                is Decision.Junk -> service.cancelNotification(sbn.key)
                Decision.Pending -> {
                    if (cfg.showPending) {
                        if (!canPost()) return
                        repost(sbn, null)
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

    private fun repost(sbn: StatusBarNotification, ch: TakeoverChannelEntity?) {
        val p = NotificationParser.parse(context, sbn)
        val label = appLabel(sbn.packageName)
        val title = p.conversationTitle ?: p.title ?: label
        val text = p.messages.lastOrNull()?.let { m -> listOfNotNull(m.sender, m.text).joinToString("：") } ?: p.text ?: p.bigText ?: ""
        val b = Notification.Builder(context, ensureChannel(ch))
            .setSmallIcon(Icon.createWithBitmap(iconBitmap(ch?.iconPath ?: TakeoverIcons.HOURGLASS)))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(p.bigText ?: text))
            .setSubText(listOfNotNull(ch?.name ?: "待定", label).joinToString(" · "))
            .setWhen(sbn.postTime).setShowWhen(true)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(sbn.notification.contentIntent ?: launchIntent(sbn.packageName))
        ch?.let { b.setColor(it.color.toInt()) }
        // Right-hand picture: the category's icon on its colour, instead of the source app's icon.
        b.setLargeIcon(Icon.createWithBitmap(badgeBitmap(ch?.iconPath ?: TakeoverIcons.HOURGLASS, ch?.color ?: PENDING_COLOR)))
        if (ch?.key == "otp") b.setTimeoutAfter(10 * 60_000L)
        b.extras.putString(EXTRA_ORIGINAL_KEY, sbn.key)
        nm.notify(TAG, sbn.key.hashCode(), b.build())
    }

    /** A sample notification so the user can see a channel's icon and sound. */
    fun testPost(ch: TakeoverChannelEntity) {
        val b = Notification.Builder(context, ensureChannel(ch))
            .setSmallIcon(Icon.createWithBitmap(iconBitmap(ch.iconPath)))
            .setContentTitle("試發：${ch.name}")
            .setContentText("這是 MollyHub 代發通知的樣子")
            .setSubText("${ch.name} · MollyHub")
            .setColor(ch.color.toInt())
            .setLargeIcon(Icon.createWithBitmap(badgeBitmap(ch.iconPath, ch.color)))
            .setAutoCancel(true)
        nm.notify(TAG, "test:${ch.key}".hashCode(), b.build())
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

    private val badges = LruCache<String, Bitmap>(32)
    private fun badgeBitmap(path: String, color: Long): Bitmap =
        "$color|$path".let { k -> badges.get(k) ?: renderBadge(path, color).also { badges.put(k, it) } }

    companion object {
        const val GROUP = "takeover"
        const val TAG = "takeover"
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

        fun inputOf(n: NotificationEntity) = RuleInput(
            packageName = n.packageName, channelId = n.channelId, title = n.title, text = n.text,
            bigText = n.bigText, subText = n.subText, conversationTitle = n.conversationTitle,
        )
    }
}
