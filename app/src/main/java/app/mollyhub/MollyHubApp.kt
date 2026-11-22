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
        container = AppContainer(this)
        appScope.launch {
            container.notifications.ensureDefaultCategories()
            container.notifications.applyPresets()
            container.timeline.recordProcessGaps()
            container.timeline.sync(force = true)
        }
    }
}
