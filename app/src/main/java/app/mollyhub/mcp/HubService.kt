package app.mollyhub.mcp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import app.mollyhub.MainActivity
import app.mollyhub.MollyHubApp
import app.mollyhub.R
import app.mollyhub.location.TrackerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.io.File

data class HubRuntime(val running: Boolean = false, val port: Int = 0, val startedAt: Long = 0, val error: String? = null)

/** Foreground service that keeps the MCP server alive. Shows a quiet ongoing notification. */
class HubService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var server: McpHttpServer? = null
    @Volatile private var hubPort = 8787
    private var netCallback: android.net.ConnectivityManager.NetworkCallback? = null
    @Volatile private var publicUrl = ""
    private val tunnel by lazy {
        TunnelRunner(applicationContext, scope, { hubPort }, { publicUrl }, onLocalDead = { scope.launch { restartServer() } })
    }
    private val serverLock = kotlinx.coroutines.sync.Mutex()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        HubCrashGuard.serverStartedAt = System.currentTimeMillis()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "MCP 伺服器", NotificationManager.IMPORTANCE_MIN).apply {
            description = "MollyHub MCP 伺服器運作中時常駐顯示"
            setShowBadge(false)
        })
        startForeground(1, buildNotification("啟動中…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)

        val container = (application as MollyHubApp).container
        val cm = getSystemService(android.net.ConnectivityManager::class.java)
        netCallback = object : android.net.ConnectivityManager.NetworkCallback() {
            private var current: android.net.Network? = null
            override fun onAvailable(network: android.net.Network) {
                val prev = current
                current = network
                if (prev != null && prev != network) tunnel.networkChanged()
            }
        }.also { cm.registerDefaultNetworkCallback(it) }
        scope.launch { container.config.hub.collect { publicUrl = it.publicBaseUrl } }
        scope.launch {
            container.config.hub.map { it.port to it.tunnelToken }.distinctUntilChanged().collect { (p, t) -> hubPort = p; tunnel.apply(t, force = true) }
        }
        scope.launch { watchScreenshotService(container) }
        scope.launch {
            container.config.ensureHubSecrets()
            container.config.hub.map { it.port }.distinctUntilChanged().collect { port -> serverLock.withLock { startServer(port) } }
        }
    }

    private suspend fun restartServer() = serverLock.withLock { startServer(hubPort) }

    private suspend fun startServer(port: Int) {
        val container = (application as MollyHubApp).container
        run {
                server?.stop()
                server = null
                val startedAt = System.currentTimeMillis()
                if (!portFree(port)) {
                    val msg = "連接埠 $port 已被佔用（舊的 Termux 版還在跑嗎？）"
                    status.value = HubRuntime(false, port, 0, msg)
                    update("MCP 伺服器未啟動：$msg")
                    return
                }
                try {
                    val tools = McpTools(applicationContext, container, startedAt)
                    val oauth = OAuthState(File(filesDir, "oauth-store.json"))
                    var cfg = container.config.hubNow()
                    scope.launch { container.config.hub.collect { cfg = it } }
                    HubCrashGuard.serverStartedAt = startedAt
                    server = McpHttpServer({ cfg }, oauth, tools.tools, versionName()).also { it.start(port) }
                    status.value = HubRuntime(true, port, startedAt)
                    update("MCP 伺服器運作中 · 127.0.0.1:$port")
                } catch (e: Throwable) {
                    Log.w("MollyHub", "MCP server failed to start", e)
                    val msg = HubCrashGuard.describe(e)
                    status.value = HubRuntime(false, port, 0, msg)
                    update("MCP 伺服器啟動失敗：$msg")
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        netCallback?.let { runCatching { getSystemService(android.net.ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
        tunnel.stop()
        server?.stop()
        status.value = HubRuntime()
        scope.cancel()
        super.onDestroy()
    }

    private fun portFree(port: Int): Boolean = try {
        java.net.ServerSocket().use { it.reuseAddress = true; it.bind(java.net.InetSocketAddress("127.0.0.1", port)) }
        true
    } catch (e: Exception) { false }

    private fun versionName() = packageManager.getPackageInfo(packageName, 0).versionName ?: ""

    private fun update(text: String) = getSystemService(NotificationManager::class.java).notify(1, buildNotification(text))

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_hub)
            .setContentTitle("MollyHub")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    /**
     * Android switches accessibility services off after a crash or on some battery savers.
     * When screenshots are on but the service is off, post a reminder that opens the settings.
     */
    private suspend fun watchScreenshotService(container: app.mollyhub.AppContainer) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(ALERT_CHANNEL, "提醒", NotificationManager.IMPORTANCE_DEFAULT))
        var warned = false
        while (true) {
            val on = app.mollyhub.ui.common.Permissions.screenshotServiceEnabled(this)
            val wanted = runCatching { container.config.screenshotsNow().enabled }.getOrDefault(false)
            if (wanted && !on && !warned) {
                val open = PendingIntent.getActivity(this, 3,
                    Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE)
                nm.notify(3, Notification.Builder(this, ALERT_CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat_hub)
                    .setContentTitle("截圖服務被系統關掉了")
                    .setContentText("點這裡到「無障礙」重新開啟 MollyHub，截圖才會繼續")
                    .setContentIntent(open).setAutoCancel(true).build())
                warned = true
            } else if (on && warned) {
                nm.cancel(3); warned = false
            }
            kotlinx.coroutines.delay(10 * 60_000L)
        }
    }

    companion object {
        private const val CHANNEL = "hub"
        private const val ALERT_CHANNEL = "alerts"
        val status = MutableStateFlow(HubRuntime())
        val runtime: StateFlow<HubRuntime> get() = status

        fun start(context: Context) {
            try { context.startForegroundService(Intent(context, HubService::class.java)) }
            catch (e: Exception) { Log.w("MollyHub", "can't start hub service", e); status.value = HubRuntime(error = e.message) }
        }
        fun stop(context: Context) = context.stopService(Intent(context, HubService::class.java))
    }
}

/** Restarts the MCP server after a reboot or an app update, if the user had it on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as MollyHubApp
        val pending = goAsync()
        app.appScope.launch {
            try {
                if (app.container.config.hubNow().serverEnabled) HubService.start(context)
                TrackerService.sync(context)
            } catch (e: Exception) {
                Log.w("MollyHub", "boot start failed", e)
            } finally { pending.finish() }
        }
    }
}
