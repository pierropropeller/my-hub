package app.mollyhub.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** One captured notification post. Updates of the same notification that add nothing new are not stored. */
@Entity(
    tableName = "notifications",
    indices = [Index("postedAt"), Index("packageName"), Index("categoryId"), Index("sbnKey"), Index("route")],
)
data class NotificationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sbnKey: String,
    val packageName: String,
    val appLabel: String,
    val postedAt: Long,
    val title: String?,
    val text: String?,
    val bigText: String?,
    val subText: String?,
    /** MessagingStyle conversation title (group chat name), if any. */
    val conversationTitle: String?,
    val isGroupConversation: Boolean,
    /** JSON array of {sender, text, time} — only the messages that were new in this post. */
    val messagesJson: String?,
    /** Notification.category as posted by the app (e.g. "msg", "email"). */
    val androidCategory: String?,
    val channelId: String?,
    val categoryId: Long,
    val contentHash: String,
    val notionSyncedAt: Long? = null,
    /** 通知託管: native, reposted, junk or pending. Null = recorded before takeover existed or while it was off. */
    val route: String? = null,
    /** Takeover channel key when route = reposted. */
    val takeoverChannel: String? = null,
    /** The rule that decided the route. */
    val ruleId: Long? = null,
)

@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val sortOrder: Int,
    /** Stable key for built-in categories, used by the automatic mapping. Null for user-made ones. */
    val systemKey: String?,
    val syncToNotion: Boolean = true,
)

/** Every app that has posted a notification, plus the user's manual category choice. */
@Entity(tableName = "apps")
data class AppEntity(
    @PrimaryKey val packageName: String,
    val label: String,
    /** Set when the user moved this app by hand; wins over automatic mapping. */
    val manualCategoryId: Long?,
    /** Result of the automatic mapping the last time this app posted. */
    val autoCategoryId: Long,
    val lastSeenAt: Long,
    val notificationCount: Int,
)

data class CategoryCount(val categoryId: Long, val count: Int)
data class AppCount(val packageName: String, val appLabel: String, val count: Int)
data class DayCount(val day: Long, val count: Int)
