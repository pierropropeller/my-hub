package app.mollyhub.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import app.mollyhub.timeline.AppSessionEntity
import app.mollyhub.timeline.DeviceEventEntity
import app.mollyhub.timeline.HubGapEntity
import app.mollyhub.timeline.TimelineDao

@Database(
    entities = [
        NotificationEntity::class, CategoryEntity::class, AppEntity::class,
        AppSessionEntity::class, DeviceEventEntity::class, HubGapEntity::class,
    ],
    version = 2,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class MollyDb : RoomDatabase() {
    abstract fun notifications(): NotificationDao
    abstract fun categories(): CategoryDao
    abstract fun apps(): AppDao
    abstract fun timeline(): TimelineDao

    companion object {
        fun build(context: Context): MollyDb =
            Room.databaseBuilder(context, MollyDb::class.java, "mollyhub.db").build()
    }
}
