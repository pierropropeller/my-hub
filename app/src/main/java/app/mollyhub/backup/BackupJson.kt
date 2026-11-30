package app.mollyhub.backup

import app.mollyhub.data.AppEntity
import app.mollyhub.data.CategoryEntity
import app.mollyhub.data.NotificationEntity
import app.mollyhub.screenshots.ScreenshotEntity
import app.mollyhub.timeline.AppSessionEntity
import app.mollyhub.timeline.DeviceEventEntity
import app.mollyhub.timeline.HubGapEntity
import org.json.JSONObject

/** Row ⇄ JSON for the export file. Field names are the entity's, so the format reads like the database. */
object BackupJson {
    const val FORMAT = 1

    private fun JSONObject.str(k: String): String? = if (isNull(k) || !has(k)) null else getString(k)
    private fun JSONObject.lng(k: String): Long? = if (isNull(k) || !has(k)) null else getLong(k)
    private fun JSONObject.n(k: String, v: Any?) = put(k, v ?: JSONObject.NULL)

    fun notification(n: NotificationEntity) = JSONObject().put("id", n.id).put("sbnKey", n.sbnKey).put("packageName", n.packageName)
        .put("appLabel", n.appLabel).put("postedAt", n.postedAt).n("title", n.title).n("text", n.text).n("bigText", n.bigText)
        .n("subText", n.subText).n("conversationTitle", n.conversationTitle).put("isGroupConversation", n.isGroupConversation)
        .n("messagesJson", n.messagesJson).n("androidCategory", n.androidCategory).n("channelId", n.channelId)
        .put("categoryId", n.categoryId).put("contentHash", n.contentHash).n("notionSyncedAt", n.notionSyncedAt)

    fun notification(o: JSONObject) = NotificationEntity(
        id = o.getLong("id"), sbnKey = o.getString("sbnKey"), packageName = o.getString("packageName"),
        appLabel = o.getString("appLabel"), postedAt = o.getLong("postedAt"), title = o.str("title"), text = o.str("text"),
        bigText = o.str("bigText"), subText = o.str("subText"), conversationTitle = o.str("conversationTitle"),
        isGroupConversation = o.optBoolean("isGroupConversation"), messagesJson = o.str("messagesJson"),
        androidCategory = o.str("androidCategory"), channelId = o.str("channelId"), categoryId = o.getLong("categoryId"),
        contentHash = o.getString("contentHash"), notionSyncedAt = o.lng("notionSyncedAt"),
    )

    fun category(c: CategoryEntity) = JSONObject().put("id", c.id).put("name", c.name).put("sortOrder", c.sortOrder)
        .n("systemKey", c.systemKey).put("syncToNotion", c.syncToNotion)
    fun category(o: JSONObject) = CategoryEntity(o.getLong("id"), o.getString("name"), o.getInt("sortOrder"), o.str("systemKey"), o.optBoolean("syncToNotion", true))

    fun app(a: AppEntity) = JSONObject().put("packageName", a.packageName).put("label", a.label).n("manualCategoryId", a.manualCategoryId)
        .put("autoCategoryId", a.autoCategoryId).put("lastSeenAt", a.lastSeenAt).put("notificationCount", a.notificationCount)
    fun app(o: JSONObject) = AppEntity(o.getString("packageName"), o.getString("label"), o.lng("manualCategoryId"),
        o.getLong("autoCategoryId"), o.getLong("lastSeenAt"), o.getInt("notificationCount"))

    fun session(s: AppSessionEntity) = JSONObject().put("packageName", s.packageName).put("label", s.label).put("startAt", s.startAt).put("endAt", s.endAt)
    fun session(o: JSONObject) = AppSessionEntity(packageName = o.getString("packageName"), label = o.getString("label"), startAt = o.getLong("startAt"), endAt = o.getLong("endAt"))

    fun event(e: DeviceEventEntity) = JSONObject().put("at", e.at).put("type", e.type)
    fun event(o: JSONObject) = DeviceEventEntity(at = o.getLong("at"), type = o.getString("type"))

    fun gap(g: HubGapEntity) = JSONObject().put("startAt", g.startAt).put("endAt", g.endAt).put("reason", g.reason)
    fun gap(o: JSONObject) = HubGapEntity(startAt = o.getLong("startAt"), endAt = o.getLong("endAt"), reason = o.getString("reason"))

    /** [packed]: the JPEG is in the file; [onPhone]: it was on the old phone (not deleted there). */
    fun screenshot(s: ScreenshotEntity, packed: Boolean, withOcr: Boolean) = JSONObject().put("id", s.id).put("takenAt", s.takenAt)
        .n("packageName", s.packageName).n("appLabel", s.appLabel).put("trigger", s.trigger).put("width", s.width).put("height", s.height)
        .n("ocrText", if (withOcr) s.ocrText else null).n("notionSyncedAt", s.notionSyncedAt).n("notionBlockId", s.notionBlockId)
        .put("packed", packed).put("onPhone", s.path != null).n("openedAt", s.openedAt).n("screenText", if (withOcr) s.screenText else null)
    fun screenshot(o: JSONObject) = ScreenshotEntity(
        takenAt = o.getLong("takenAt"), packageName = o.str("packageName"), appLabel = o.str("appLabel"), trigger = o.getString("trigger"),
        path = null, width = o.getInt("width"), height = o.getInt("height"), ocrText = o.str("ocrText"),
        notionSyncedAt = o.lng("notionSyncedAt"), notionBlockId = o.str("notionBlockId"),
        openedAt = o.lng("openedAt"), screenText = o.str("screenText"),
    )
}
