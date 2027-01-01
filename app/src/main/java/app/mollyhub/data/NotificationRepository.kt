package app.mollyhub.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.service.notification.StatusBarNotification
import androidx.room.withTransaction
import app.mollyhub.notifications.NotificationDedupe
import app.mollyhub.notifications.NotificationParser
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class NotificationRepository(
    private val context: Context,
    private val db: MollyDb,
    private val settings: SettingsStore,
) {
    private val notifications = db.notifications()
    private val categories = db.categories()
    private val apps = db.apps()

    private val seedLock = Mutex()

    /**
     * Creates the built-in categories on first run, and adds any built-in ones introduced by a
     * later version (e.g. 工作) without touching the user's renames or deletions of existing ones.
     */
    suspend fun ensureDefaultCategories() = seedLock.withLock {
        val existing = categories.all()
        val haveKeys = existing.mapNotNull { it.systemKey }.toSet()
        if (existing.isEmpty()) {
            categories.insertAll(
                DefaultCategories.all.mapIndexed { i, (key, name) ->
                    CategoryEntity(name = name, sortOrder = i * 10, systemKey = key)
                }
            )
            return@withLock
        }
        val seeded = haveKeys.isNotEmpty()
        DefaultCategories.all.forEachIndexed { i, (key, name) ->
            if (seeded && key !in haveKeys && key in addedLater) {
                categories.insert(CategoryEntity(name = name, sortOrder = i * 10 - 5, systemKey = key))
            }
        }
    }

    /** Built-in categories added after the first release; only these get back-filled on upgrade. */
    private val addedLater = setOf("work")

    /**
     * Re-runs the preset package list over apps already seen, so apps recorded before a preset
     * existed move to their preset category. Apps the user moved by hand are left alone.
     */
    suspend fun applyPresets() = db.withTransaction {
        val byKey = categories.all().associateBy { it.systemKey }
        apps.all().filter { it.manualCategoryId == null }.forEach { a ->
            val key = PresetPackages.categoryKeyFor(a.packageName) ?: return@forEach
            val cat = byKey[key] ?: return@forEach
            if (cat.id != a.autoCategoryId) {
                apps.upsert(a.copy(autoCategoryId = cat.id))
                notifications.setCategoryForPackage(a.packageName, cat.id)
            }
        }
    }

    /** Called from the listener service for every posted notification. Returns the stored row, or null if nothing new. */
    suspend fun record(sbn: StatusBarNotification, decision: app.mollyhub.takeover.Decision? = null): NotificationEntity? {
        if (NotificationParser.shouldIgnore(context, sbn, settings.skipOngoingNow())) return null
        ensureDefaultCategories()
        val p = NotificationParser.parse(context, sbn)

        val last = notifications.latestForKey(p.key)
        // Some apps (X) re-post the same message under a new key or with fresh timestamps,
        // so also compare against what this app posted in the last few minutes.
        val recent = notifications.recentForPackage(p.packageName, p.postedAt - NotificationDedupe.RECENT_WINDOW_MS)
        val messages = NotificationDedupe.withoutRecent(
            NotificationDedupe.newMessages(p.messages, NotificationDedupe.latestMessageTime(last?.messagesJson)),
            recent.map { it.messagesJson },
        )
        // A messaging update whose messages we've all seen already: nothing new.
        if (p.messages.isNotEmpty() && messages.isEmpty()) return null
        val hash = NotificationDedupe.hash(p, messages)
        if (last != null && last.contentHash == hash) return null
        if (p.messages.isEmpty() && recent.any { NotificationDedupe.sameText(it.title, it.text, it.bigText, p) }) return null

        val (label, appInfo) = appInfo(p.packageName)
        val autoKey = CategoryMapping.resolve(
            p.packageName,
            p.androidCategory,
            appInfo?.category ?: ApplicationInfo.CATEGORY_UNDEFINED,
            appInfo != null && appInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0,
        )
        val all = categories.all()
        val byKey = all.associateBy { it.systemKey }
        val uncategorized = byKey[DefaultCategories.UNCATEGORIZED] ?: all.last()
        val autoCategory = byKey[autoKey] ?: uncategorized
        val now = System.currentTimeMillis()

        return db.withTransaction {
            apps.touch(p.packageName, label, autoCategory.id, now)
            val categoryId = apps.get(p.packageName)?.manualCategoryId ?: autoCategory.id
            if (categoryId == uncategorized.id && !settings.recordUncategorizedNow()) return@withTransaction null
            val row = NotificationEntity(
                    sbnKey = p.key,
                    packageName = p.packageName,
                    appLabel = label,
                    postedAt = p.postedAt,
                    title = p.title,
                    text = if (messages.isNotEmpty()) messages.joinToString("\n") { m -> m.text } else p.text,
                    bigText = p.bigText,
                    subText = p.subText,
                    conversationTitle = p.conversationTitle,
                    isGroupConversation = p.isGroupConversation,
                    messagesJson = NotificationDedupe.toJson(messages),
                    androidCategory = p.androidCategory,
                    channelId = p.channelId,
                    categoryId = categoryId,
                    contentHash = hash,
                    route = decision?.route,
                    takeoverChannel = decision?.channelKey,
                    ruleId = decision?.ruleId,
                )
            row.copy(id = notifications.insert(row))
        }
    }

    private fun appInfo(pkg: String): Pair<String, ApplicationInfo?> = try {
        val info = context.packageManager.getApplicationInfo(pkg, 0)
        context.packageManager.getApplicationLabel(info).toString() to info
    } catch (e: PackageManager.NameNotFoundException) {
        pkg to null
    }

    /** Every notification whose text matches, newest first (search in the 通知 tab). */
    /** 通知 search: any part of title/body/conversation, optionally inside one app (all dates). */
    suspend fun searchAll(text: String?, pkg: String? = null) =
        notifications.search(0, Long.MAX_VALUE, pkg, null, text?.takeIf { it.isNotBlank() }?.let { "%$it%" }, 300)
    /** Apps by notification count since [from], for the search App chips. */
    suspend fun appCounts(from: Long) = notifications.appCounts(from)
    fun observeRange(from: Long, to: Long) = notifications.observeRange(from, to)
    fun observeCategoryCounts(from: Long, to: Long) = notifications.observeCategoryCounts(from, to)
    fun observeDayCounts(from: Long, to: Long, offsetMs: Long) = notifications.observeDayCounts(from, to, offsetMs)
    fun observeCategories(): Flow<List<CategoryEntity>> = categories.observeAll()
    fun observeApps(): Flow<List<AppEntity>> = apps.observeAll()

    /** Deletes and returns the rows, so the caller can offer undo. */
    suspend fun delete(ids: List<Long>): List<NotificationEntity> = db.withTransaction {
        val rows = notifications.byIds(ids)
        notifications.deleteIds(ids)
        rows
    }

    suspend fun restore(rows: List<NotificationEntity>) = notifications.insertAll(rows)

    /** Move an app to a category (null = back to automatic). Past notifications follow. */
    suspend fun setAppCategory(pkg: String, categoryId: Long?) = db.withTransaction {
        apps.setManual(pkg, categoryId)
        val app = apps.get(pkg) ?: return@withTransaction
        notifications.setCategoryForPackage(pkg, categoryId ?: app.autoCategoryId)
    }

    suspend fun addCategory(name: String) {
        val max = categories.all().maxOfOrNull { it.sortOrder } ?: 0
        categories.insert(CategoryEntity(name = name, sortOrder = max + 1, systemKey = null))
    }

    suspend fun updateCategory(c: CategoryEntity) = categories.update(c)

    /** Deleting a category moves its apps and notifications to 未分類. 未分類 itself can't be deleted. */
    suspend fun deleteCategory(c: CategoryEntity) = db.withTransaction {
        if (c.systemKey == DefaultCategories.UNCATEGORIZED) return@withTransaction
        val unc = categories.all().first { it.systemKey == DefaultCategories.UNCATEGORIZED }
        apps.clearManualFor(c.id)
        apps.moveAuto(c.id, unc.id)
        notifications.moveCategory(c.id, unc.id)
        categories.delete(c.id)
    }
}
