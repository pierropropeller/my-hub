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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Serialize writes so the "is this new?" check and the insert don't race for the same key.
    private val mutex = Mutex()

    private val container get() = (application as MollyHubApp).container

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        scope.launch {
            try {
                mutex.withLock { container.notifications.record(sbn) }
                // Piggy-back the timeline sync on notification traffic (throttled inside).
                container.timeline.sync()
                container.notion.kickIfEnabled()
            } catch (e: Exception) {
                Log.w("MollyHub", "failed to record notification ${sbn.key}", e)
            }
        }
    }

    override fun onListenerConnected() {
        scope.launch { runCatching { container.timeline.listenerConnected(); container.timeline.sync() } }
    }

    override fun onListenerDisconnected() {
        scope.launch { runCatching { container.timeline.listenerDisconnected() } }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
