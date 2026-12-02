package app.mollyhub

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MollyHubApp : Application() {
    lateinit var container: AppContainer
        private set

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        app.mollyhub.mcp.HubCrashGuard.install(this)
        container = AppContainer(this)
        container.quotes.start(appScope)
        val crashed = app.mollyhub.mcp.HubCrashGuard.takeCrash(this)
        appScope.launch {
            if (crashed != null) {
                container.config.updateHub { it.copy(serverEnabled = false) }
                app.mollyhub.mcp.HubService.status.value = app.mollyhub.mcp.HubRuntime(error = "上次啟動時讓 App 當掉，已自動關閉：$crashed")
            }
            container.notifications.ensureDefaultCategories()
            container.notifications.applyPresets()
            container.takeover.ensureSeeded()
            container.timeline.recordProcessGaps()
            container.timeline.sync(force = true)
            if (container.config.notionNow().enabled) container.notion.schedule()
            container.screenshots.ocrBacklog()
        }
    }
}
