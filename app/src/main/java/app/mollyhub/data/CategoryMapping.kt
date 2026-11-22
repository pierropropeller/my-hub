package app.mollyhub.data

import android.app.Notification
import android.content.pm.ApplicationInfo

/** Built-in categories, created on first launch. The user can rename, reorder, add or delete them afterwards. */
object DefaultCategories {
    const val UNCATEGORIZED = "uncategorized"

    val all: List<Pair<String, String>> = listOf(
        "chat" to "聊天",
        "work" to "工作",
        "social" to "社交",
        "email" to "郵件",
        "finance" to "帳單與金融",
        "schedule" to "行程與提醒",
        "shopping" to "購物與推廣",
        "media" to "影音",
        "news" to "新聞",
        "travel" to "出行",
        "game" to "遊戲",
        "productivity" to "效率",
        "system" to "系統",
        UNCATEGORIZED to "未分類",
    )
}

/**
 * Automatic category mapping, in this order:
 *  0. the user's manual choice — handled by the caller,
 *  1. the preset package list ([PresetPackages]),
 *  2. the notification's own category (Notification.category),
 *  3. the app's category from the Play Store manifest (ApplicationInfo.category),
 *  4. otherwise 未分類.
 * Returns a systemKey from [DefaultCategories].
 */
object CategoryMapping {
    fun fromNotificationCategory(category: String?): String? = when (category) {
        Notification.CATEGORY_MESSAGE, Notification.CATEGORY_CALL, Notification.CATEGORY_MISSED_CALL -> "chat"
        Notification.CATEGORY_SOCIAL -> "social"
        Notification.CATEGORY_EMAIL -> "email"
        Notification.CATEGORY_EVENT, Notification.CATEGORY_REMINDER, Notification.CATEGORY_ALARM,
        Notification.CATEGORY_STOPWATCH -> "schedule"
        Notification.CATEGORY_PROMO, Notification.CATEGORY_RECOMMENDATION -> "shopping"
        Notification.CATEGORY_TRANSPORT -> "media"
        Notification.CATEGORY_NAVIGATION, Notification.CATEGORY_LOCATION_SHARING -> "travel"
        Notification.CATEGORY_WORKOUT -> "productivity"
        Notification.CATEGORY_SYSTEM, Notification.CATEGORY_SERVICE, Notification.CATEGORY_STATUS,
        Notification.CATEGORY_ERROR, Notification.CATEGORY_PROGRESS -> "system"
        else -> null
    }

    fun fromAppCategory(appCategory: Int): String? = when (appCategory) {
        ApplicationInfo.CATEGORY_SOCIAL -> "social"
        ApplicationInfo.CATEGORY_NEWS -> "news"
        ApplicationInfo.CATEGORY_MAPS -> "travel"
        ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_IMAGE -> "media"
        ApplicationInfo.CATEGORY_GAME -> "game"
        ApplicationInfo.CATEGORY_PRODUCTIVITY -> "productivity"
        ApplicationInfo.CATEGORY_ACCESSIBILITY -> "system"
        else -> null
    }

    fun resolve(pkg: String, notificationCategory: String?, appCategory: Int, isSystemApp: Boolean): String =
        PresetPackages.categoryKeyFor(pkg)
            ?: fromNotificationCategory(notificationCategory)
            ?: fromAppCategory(appCategory)
            ?: if (isSystemApp) "system" else DefaultCategories.UNCATEGORIZED
}
