package app.mollyhub

import android.app.Notification
import android.content.pm.ApplicationInfo
import app.mollyhub.data.CategoryMapping
import app.mollyhub.data.DefaultCategories
import app.mollyhub.data.PresetPackages
import app.mollyhub.notifications.Msg
import app.mollyhub.notifications.NotificationDedupe
import app.mollyhub.notifications.ParsedNotification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class NotificationLogicTest {
    private fun parsed(text: String, msgs: List<Msg> = emptyList()) = ParsedNotification(
        key = "k", packageName = "com.tencent.mm", postedAt = 0, title = "群組", text = text,
        bigText = null, subText = null, conversationTitle = null, isGroupConversation = false,
        messages = msgs, androidCategory = null, channelId = null,
    )

    @Test fun onlyNewMessagesAreKept() {
        val all = listOf(Msg("A", "早", 100), Msg("B", "安", 200), Msg("A", "吃飯沒", 300))
        assertEquals(all, NotificationDedupe.newMessages(all, null))
        assertEquals(listOf(Msg("A", "吃飯沒", 300)), NotificationDedupe.newMessages(all, 200))
        assertEquals(emptyList<Msg>(), NotificationDedupe.newMessages(all, 300))
    }

    @Test fun messagesRoundTripThroughJson() {
        val msgs = listOf(Msg(null, "我自己", 1), Msg("小明", "你好\n第二行", 2))
        val json = NotificationDedupe.toJson(msgs)
        assertEquals(msgs, NotificationDedupe.fromJson(json))
        assertEquals(2L, NotificationDedupe.latestMessageTime(json))
        assertEquals(null, NotificationDedupe.toJson(emptyList()))
    }

    @Test fun hashChangesWithContent() {
        assertEquals(NotificationDedupe.hash(parsed("a"), emptyList()), NotificationDedupe.hash(parsed("a"), emptyList()))
        assertNotEquals(NotificationDedupe.hash(parsed("a"), emptyList()), NotificationDedupe.hash(parsed("b"), emptyList()))
    }

    @Test fun mappingOrder() {
        // Notification's own category wins over the app's store category.
        assertEquals("chat", CategoryMapping.resolve("x.y", Notification.CATEGORY_MESSAGE, ApplicationInfo.CATEGORY_GAME, false))
        assertEquals("game", CategoryMapping.resolve("x.y", null, ApplicationInfo.CATEGORY_GAME, false))
        assertEquals("system", CategoryMapping.resolve("x.y", null, ApplicationInfo.CATEGORY_UNDEFINED, true))
        assertEquals(DefaultCategories.UNCATEGORIZED, CategoryMapping.resolve("x.y", null, ApplicationInfo.CATEGORY_UNDEFINED, false))
    }

    @Test fun presetListWinsOverSystemGuess() {
        assertEquals("chat", CategoryMapping.resolve("com.whatsapp", Notification.CATEGORY_SYSTEM, ApplicationInfo.CATEGORY_UNDEFINED, false))
        assertEquals("finance", CategoryMapping.resolve("com.mox.app", null, ApplicationInfo.CATEGORY_UNDEFINED, false))
        assertEquals("system", CategoryMapping.resolve("com.android.chrome", null, ApplicationInfo.CATEGORY_UNDEFINED, false))
        assertEquals(DefaultCategories.UNCATEGORIZED, CategoryMapping.resolve("io.molly.drawer", null, ApplicationInfo.CATEGORY_UNDEFINED, false))
    }

    @Test fun everyMappedKeyHasADefaultCategory() {
        val all = DefaultCategories.all.map { it.first }.toSet()
        listOf("com.whatsapp", "com.microsoft.teams", "com.mox.app", "com.taobao.taobao", "ctrip.english",
            "tv.danmaku.bili", "com.nianticlabs.pikmin", "app.linear", "com.android.vending")
            .forEach { p -> PresetPackages.categoryKeyFor(p)?.let { assert(it in all) { p } } }

        val keys = DefaultCategories.all.map { it.first }.toSet()
        val cats = listOf(
            Notification.CATEGORY_MESSAGE, Notification.CATEGORY_EMAIL, Notification.CATEGORY_SOCIAL,
            Notification.CATEGORY_EVENT, Notification.CATEGORY_PROMO, Notification.CATEGORY_TRANSPORT,
            Notification.CATEGORY_NAVIGATION, Notification.CATEGORY_WORKOUT, Notification.CATEGORY_SYSTEM,
        )
        cats.forEach { assert(CategoryMapping.fromNotificationCategory(it) in keys) { it } }
        (0..8).forEach { c -> CategoryMapping.fromAppCategory(c)?.let { assert(it in keys) { it } } }
    }

    @Test fun xRepostUnderNewKeyIsDropped() {
        val stored = NotificationDedupe.toJson(listOf(Msg("Ann", "我由於現實太忙了", 1_000)))
        val again = listOf(Msg("Ann", "我由於現實太忙了", 5_000), Msg("Ann", "新的一句", 5_001))
        assertEquals(listOf(Msg("Ann", "新的一句", 5_001)), NotificationDedupe.withoutRecent(again, listOf(stored, null)))
        val p = ParsedNotification("k2", "com.twitter.android", 0, "Ann", "我由於現實太忙了", null, null, null, false, emptyList(), null, null)
        assertEquals(true, NotificationDedupe.sameText("Ann", "我由於現實太忙了", null, p))
        assertEquals(false, NotificationDedupe.sameText("Ann", "別的", null, p))
    }
}
