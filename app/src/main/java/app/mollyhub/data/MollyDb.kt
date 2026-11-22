package app.mollyhub.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [NotificationEntity::class, CategoryEntity::class, AppEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class MollyDb : RoomDatabase() {
    abstract fun notifications(): NotificationDao
    abstract fun categories(): CategoryDao
    abstract fun apps(): AppDao

    companion object {
        fun build(context: Context): MollyDb =
            Room.databaseBuilder(context, MollyDb::class.java, "mollyhub.db").build()
    }
}
