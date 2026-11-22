package app.mollyhub.notifications

import android.app.Notification
import android.content.Context
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat

object NotificationParser {
    fun parse(context: Context, sbn: StatusBarNotification): ParsedNotification {
        val n = sbn.notification
        val extras = n.extras
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        val messages = style?.messages.orEmpty().mapNotNull { m ->
            val text = m.text?.toString() ?: return@mapNotNull null
            Msg(sender = m.person?.name?.toString(), text = text, time = m.timestamp)
        }
        return ParsedNotification(
            key = sbn.key,
            packageName = sbn.packageName,
            postedAt = sbn.postTime,
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
                ?: extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n"),
            subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            conversationTitle = style?.conversationTitle?.toString(),
            isGroupConversation = style?.isGroupConversation ?: false,
            messages = messages,
            androidCategory = n.category,
            channelId = n.channelId,
        )
    }

    fun shouldIgnore(context: Context, sbn: StatusBarNotification, skipOngoing: Boolean): Boolean {
        val n = sbn.notification
        if (sbn.packageName == context.packageName) return true
        // Group summaries just repeat the children we already record.
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return true
        // Music players, downloads, foreground services: update constantly, carry no messages.
        if (skipOngoing && (sbn.isOngoing || n.flags and Notification.FLAG_FOREGROUND_SERVICE != 0)) return true
        return false
    }
}
