package app.mollyhub.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import app.mollyhub.screenshots.ScreenshotDao
import app.mollyhub.screenshots.ScreenshotEntity
import app.mollyhub.timeline.AppSessionEntity
import app.mollyhub.timeline.DeviceEventEntity
import app.mollyhub.timeline.HubGapEntity
import app.mollyhub.timeline.TimelineDao

@Database(
    entities = [
        NotificationEntity::class, CategoryEntity::class, AppEntity::class,
        AppSessionEntity::class, DeviceEventEntity::class, HubGapEntity::class,
        ScreenshotEntity::class, app.mollyhub.screenshots.ScreenTextEntity::class,
        app.mollyhub.x.TweetEntity::class, app.mollyhub.x.ShareEntity::class,
        app.mollyhub.takeover.TakeoverChannelEntity::class, app.mollyhub.takeover.TakeoverRuleEntity::class,
        app.mollyhub.x.ReplyEntity::class, app.mollyhub.x.ReplyJobEntity::class,
        app.mollyhub.location.LocationPointEntity::class, app.mollyhub.location.StepSampleEntity::class,
        app.mollyhub.location.SavedPlaceEntity::class, app.mollyhub.location.GeocodeEntity::class,
        app.mollyhub.location.ImportedStepsEntity::class,
        app.mollyhub.ledger.LedgerEntryEntity::class, app.mollyhub.ledger.LedgerRuleEntity::class,
        app.mollyhub.ledger.LedgerPendingEntity::class, app.mollyhub.ledger.LedgerInboxEntity::class, app.mollyhub.ledger.LedgerRuleHitEntity::class,
        app.mollyhub.food.FoodMealEntity::class, app.mollyhub.food.FoodItemEntity::class, app.mollyhub.food.FoodContactEntity::class,
        app.mollyhub.unreplied.ChatThreadEntity::class,
        app.mollyhub.wish.WishEntity::class,
    ],
    version = 19,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6), AutoMigration(from = 6, to = 7), AutoMigration(from = 7, to = 8), AutoMigration(from = 8, to = 9), AutoMigration(from = 9, to = 10), AutoMigration(from = 10, to = 11), AutoMigration(from = 11, to = 12), AutoMigration(from = 12, to = 13), AutoMigration(from = 13, to = 14), AutoMigration(from = 14, to = 15), AutoMigration(from = 15, to = 16), AutoMigration(from = 16, to = 17), AutoMigration(from = 17, to = 18), AutoMigration(from = 18, to = 19)],
)
abstract class MollyDb : RoomDatabase() {
    abstract fun notifications(): NotificationDao
    abstract fun categories(): CategoryDao
    abstract fun apps(): AppDao
    abstract fun timeline(): TimelineDao
    abstract fun screenshots(): ScreenshotDao
    abstract fun screenTexts(): app.mollyhub.screenshots.ScreenTextDao
    abstract fun x(): app.mollyhub.x.XDao
    abstract fun xReplies(): app.mollyhub.x.XReplyDao
    abstract fun takeover(): app.mollyhub.takeover.TakeoverDao
    abstract fun location(): app.mollyhub.location.LocationDao
    abstract fun ledger(): app.mollyhub.ledger.LedgerDao
    abstract fun food(): app.mollyhub.food.FoodDao
    abstract fun chatThreads(): app.mollyhub.unreplied.ChatThreadDao
    abstract fun wishes(): app.mollyhub.wish.WishDao

    companion object {
        fun build(context: Context): MollyDb =
            Room.databaseBuilder(context, MollyDb::class.java, "mollyhub.db").build()
    }
}
