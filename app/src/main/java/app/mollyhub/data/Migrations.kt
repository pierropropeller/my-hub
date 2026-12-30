package app.mollyhub.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** v14 -> v19, SQL recovered from the 0.25.9 APK. */
val RESTORED_MIGRATIONS: Array<Migration> = arrayOf(
    object : Migration(14, 15) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `wishes` ADD COLUMN `categories` TEXT NOT NULL DEFAULT ''")
        }
    },
    object : Migration(15, 16) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `food_meal` ADD COLUMN `time` TEXT DEFAULT NULL")
        }
    },
    object : Migration(16, 17) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `ledger_entries` ADD COLUMN `screenTextId` INTEGER DEFAULT NULL")
            db.execSQL("ALTER TABLE `ledger_inbox` ADD COLUMN `text` TEXT DEFAULT NULL")
            db.execSQL("CREATE TABLE IF NOT EXISTS `screen_texts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `takenAt` INTEGER NOT NULL, `packageName` TEXT, `appLabel` TEXT, `trigger` TEXT NOT NULL, `text` TEXT NOT NULL, `lineCount` INTEGER NOT NULL, `screens` INTEGER NOT NULL, `openedAt` INTEGER, `booked` INTEGER NOT NULL, `inboxId` INTEGER)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_screen_texts_takenAt` ON `screen_texts` (`takenAt`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_screen_texts_packageName` ON `screen_texts` (`packageName`)")
        }
    },
    object : Migration(17, 18) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `wishes` ADD COLUMN `pulledAt` INTEGER DEFAULT NULL")
        }
    },
    object : Migration(18, 19) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `wishes` ADD COLUMN `notionPageId` TEXT DEFAULT NULL")
            db.execSQL("ALTER TABLE `wishes` ADD COLUMN `notionSyncedAt` INTEGER NOT NULL DEFAULT 0")
        }
    },
)
