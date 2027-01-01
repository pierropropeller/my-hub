package app.mollyhub.notifications

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import app.mollyhub.MollyHubApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Bound by the system once the user grants notification access. Writes every new notification to the local DB. */
class NotificationLogService : NotificationListenerService() {
    companion object {
        @Volatile var instance: NotificationLogService? = null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Serialize writes so the "is this new?" check and the insert don't race for the same key.
    private val mutex = Mutex()

    private val container get() = (application as MollyHubApp).container

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        scope.launch {
            try {
                mutex.withLock {
                    // 通知託管: decide first, record with the decision, then cancel / re-post.
                    val decision = runCatching { container.takeover.decide(sbn) }
                        .onFailure { Log.w("MollyHub", "takeover decide failed", it) }.getOrNull()
                    // 流水賬 runs before the re-post so the re-post can say whether it was recorded.
                    var ledgerTag: String? = null
                    val row = try {
                        container.notifications.record(sbn, decision)?.also { r ->
                            ledgerTag = runCatching { container.ledger.onNotification(r) }.onFailure { Log.w("MollyHub", "ledger failed", it) }.getOrNull()
                        }
                    } finally {
                        container.takeover.apply(this@NotificationLogService, sbn, decision, ledgerTag)
                    }
                    row?.let { r -> runCatching { container.unreplied.onRecorded(r) }.onFailure { Log.w("MollyHub", "unreplied failed", it) } }
                }
                // Piggy-back the timeline sync on notification traffic (throttled inside).
                container.timeline.sync()
                container.notion.kickIfEnabled()
            } catch (e: Exception) {
                Log.w("MollyHub", "failed to record notification ${sbn.key}", e)
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap, reason: Int) {
        scope.launch { runCatching { container.unreplied.onRemoved(sbn, reason) }.onFailure { Log.w("MollyHub", "unreplied remove failed", it) } }
    }

    private var wifiLoop: kotlinx.coroutines.Job? = null

    override fun onListenerConnected() {
        instance = this
        if (wifiLoop?.isActive != true) wifiLoop = scope.launch {
            while (true) {
                runCatching { AutoClearWifi.tick(this@NotificationLogService) }.onFailure { Log.w("MollyHub", "wifi clear failed", it) }
                runCatching { app.mollyhub.remind.PlaceRemind.tick(this@NotificationLogService) }.onFailure { Log.w("MollyHub", "place remind failed", it) }
                kotlinx.coroutines.delay(60_000)
            }
        }
        scope.launch { runCatching { container.timeline.listenerConnected(); container.timeline.sync() } }
        scope.launch {
            runCatching { container.unreplied.reconcile(activeNotifications?.toList().orEmpty()) }.onFailure { Log.w("MollyHub", "unreplied reconcile failed", it) }
        }
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        scope.launch { runCatching { container.timeline.listenerDisconnected() } }
    }

    /** 定時清除: dismisses what the rule covers from the shade. Records stay. Returns how many went. */
    fun clearFor(pkgs: (String) -> Boolean, olderThan: Long): Int {
        var n = 0
        val all = runCatching { activeNotifications }.getOrNull() ?: return 0
        all.forEach { sbn ->
            if (!sbn.isClearable || sbn.isOngoing || sbn.postTime > olderThan) return@forEach
            // Our own re-posts (通知託管) belong to the app they came from.
            val origin = if (sbn.packageName == packageName)
                sbn.notification.extras.getString(app.mollyhub.takeover.TakeoverEngine.EXTRA_ORIGINAL_KEY)?.split('|')?.getOrNull(1) ?: return@forEach
            else sbn.packageName
            if (!pkgs(origin)) return@forEach
            runCatching { cancelNotification(sbn.key) }.onSuccess { n++ }
        }
        return n
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        scope.cancel()
        super.onDestroy()
    }
}
