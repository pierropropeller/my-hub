package app.mollyhub

import android.content.Context
import app.mollyhub.data.MollyDb
import app.mollyhub.data.NotificationRepository
import app.mollyhub.data.SettingsStore
import app.mollyhub.timeline.TimelineRepository

/** Hand-rolled dependency container; small enough that a DI framework isn't worth it yet. */
class AppContainer(context: Context) {
    val db = MollyDb.build(context)
    val settings = SettingsStore(context)
    val notifications = NotificationRepository(context, db, settings)
    val timeline = TimelineRepository(context, db, settings)
}
