package app.mollyhub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/**
 * The one ongoing "MollyHub" notification. Both foreground services (MCP server and the location/step
 * tracker) post under the same id, so the shade shows a single line with whatever is running.
 * Android keeps a shared foreground notification up while any service using that id is still running.
 */
object StatusNotification {
    const val ID = 1
    private const val CHANNEL = "hub"

    @Volatile private var hub: String? = null
    @Volatile private var tracker: String? = null
    /** Whether each part is fine; only parts that are on but not fine show their text. */
    @Volatile private var hubOk = true
    @Volatile private var trackerOk = true
    /** A quote to show instead of the status (status moves to the small header). */
    @Volatile var quote: String? = null
    /** "今日 6,482 步" while walking; takes priority over the quote. */
    @Volatile var steps: String? = null

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "MollyHub 常駐", NotificationManager.IMPORTANCE_MIN).apply {
            description = "MCP 伺服器或位置與步數記錄運作中時常駐顯示"
            setShowBadge(false)
        })
        // Before 0.11.2 the tracker had its own channel.
        nm.deleteNotificationChannel("tracker")
    }

    /** Sets the MCP server's part (null when it stops) and returns the notification to post. */
    fun hub(context: Context, text: String?, ok: Boolean = true): Notification { hub = text; hubOk = ok; return build(context) }

    /** Sets the tracker's part (null when it stops) and returns the notification to post. */
    fun tracker(context: Context, text: String?, ok: Boolean = true): Notification { tracker = text; trackerOk = ok; return build(context) }

    /** Re-posts after a part changed, but only while something is still running. */
    fun refresh(context: Context) {
        if (hub == null && tracker == null) return
        context.getSystemService(NotificationManager::class.java).notify(ID, build(context))
    }

    private fun build(context: Context): Notification {
        // Running fine needs no words; only something switched on but not working is shown.
        val problems = listOfNotNull(hub?.takeIf { !hubOk }, tracker?.takeIf { !trackerOk })
        val status = problems.joinToString(" · ").ifEmpty { null }
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_hub)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        val q = quote
        val walk = steps
        if (walk != null) {
            b.setContentTitle(walk).setContentText(status ?: "走路中")
        } else if (q == null) {
            b.setContentTitle("MollyHub")
            if (status != null) b.setContentText(status).setStyle(Notification.BigTextStyle().bigText(problems.joinToString("\n")))
        } else {
            val next = PendingIntent.getBroadcast(context, 1, Intent(context, app.mollyhub.quotes.QuoteReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
            b.setContentText(q).setSubText(status)
                .setStyle(Notification.BigTextStyle().bigText(q))
                .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "換一句", next).build())
        }
        return b.build()
    }
}
