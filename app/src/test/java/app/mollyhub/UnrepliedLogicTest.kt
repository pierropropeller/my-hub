package app.mollyhub

import android.service.notification.NotificationListenerService
import app.mollyhub.data.NotificationEntity
import app.mollyhub.unreplied.ChatThreadEntity
import app.mollyhub.unreplied.ChatView
import app.mollyhub.unreplied.Logic
import app.mollyhub.unreplied.ChatLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class UnrepliedLogicTest {
    private fun n(pkg: String, title: String?, text: String?, json: String? = null, convo: String? = null) = NotificationEntity(
        sbnKey = "k", packageName = pkg, appLabel = "App", postedAt = 1_000, title = title, text = text, bigText = null, subText = null,
        conversationTitle = convo, isGroupConversation = false, messagesJson = json, androidCategory = null, channelId = null,
        categoryId = 1, contentHash = "h",
    )

    @Test fun wechatCountPrefixAndSenderAreSplit() {
        val l = Logic.lines(n("com.tencent.mm", "租壹隅", "[4条]z: 这两个离我都只有十分钟")).single()
        assertEquals("z", l.sender)
        assertEquals("这两个离我都只有十分钟", l.text)
        val plain = Logic.lines(n("com.tencent.mm", "sixtens", "wattt")).single()
        assertEquals("sixtens", plain.sender)
        assertEquals("wattt", plain.text)
    }

    @Test fun linksAreNotTakenForSenders() {
        val l = Logic.lines(n("com.tencent.mm", "A", "https://example.com/x")).single()
        assertEquals("A", l.sender)
        assertEquals("https://example.com/x", l.text)
    }

    @Test fun messagingStyleLinesKeepSenders() {
        val json = """[{"sender":"Alex","text":"hiii","time":5},{"sender":null,"text":"ok","time":6}]"""
        val ls = Logic.lines(n("org.telegram.messenger", "Alex", "hiii", json))
        assertEquals(listOf(ChatLine(5, "Alex", "hiii"), ChatLine(6, null, "ok")), ls)
    }

    @Test fun onlyChatLookingPostsCount() {
        assertFalse(Logic.looksLikeChat(n("com.whatsapp", "Recent WhatsApp login", "You logged in")))
        assertTrue(Logic.looksLikeChat(n("com.whatsapp", "Alex", "hi", "[]")))
        assertTrue(Logic.looksLikeChat(n("com.tencent.mm", "A", "hi")))
        assertEquals("群", Logic.chatOf(n("x", "Alex", "hi", convo = " 群 ")))
    }

    @Test fun removalReasons() {
        assertEquals("click", Logic.handledHow(NotificationListenerService.REASON_CLICK))
        assertEquals("swipe", Logic.handledHow(NotificationListenerService.REASON_CANCEL))
        assertEquals("app", Logic.handledHow(NotificationListenerService.REASON_APP_CANCEL))
        assertNull(Logic.handledHow(NotificationListenerService.REASON_CANCEL_ALL))
        assertNull(Logic.handledHow(NotificationListenerService.REASON_LISTENER_CANCEL))
    }

    @Test fun nextDailyRollsOver() {
        val z = ZoneId.of("Asia/Hong_Kong")
        val now = ZonedDateTime.of(2026, 12, 7, 22, 0, 0, 0, z)
        assertEquals(ZonedDateTime.of(2026, 12, 8, 21, 0, 0, 0, z), Logic.nextDaily("21:00", now))
        assertEquals(ZonedDateTime.of(2026, 12, 7, 23, 30, 0, 0, z), Logic.nextDaily("23:30", now))
        assertNull(Logic.nextDaily("bad", now))
    }

    @Test fun agoReadsNaturally() {
        assertEquals("1 分鐘", Logic.ago(10_000))
        assertEquals("3 小時 12 分", Logic.ago((3 * 60 + 12) * 60_000L))
        assertEquals("2 日 1 小時", Logic.ago((49 * 60) * 60_000L))
    }

    private fun view(chat: String, lines: Int, waiting: Boolean) = ChatView(
        ChatThreadEntity(packageName = "p", appLabel = "Telegram", chat = chat, isGroup = false, lastAt = 0, lastSender = chat, lastText = "x",
            sbnKey = null, waiting = waiting, waitingSince = 0, pendingSince = 0, sentAt = null, handledAt = null, handledHow = if (waiting) null else "app", inShade = true),
        "p", "Telegram", chat, false, List(lines) { ChatLine(it.toLong(), chat, "訊息$it " + "長".repeat(250)) })

    @Test fun messagesStayUnderTheWebhookLimit() {
        val chats = List(40) { view("人$it", 12, it % 2 == 0) }
        val idle = Logic.idleMessage(chats, 3, 3_600_000L * 5, false)
        assertTrue(idle.length <= 8_000)
        assertTrue(idle.contains("放不下"))
        assertTrue(idle.startsWith("【MollyHub・未回覆訊息】以下 40 個對話"))
        val daily = Logic.dailyMessage(chats, 3_600_000L * 5)
        assertTrue(daily.length <= 8_000)
        assertTrue(daily.contains("其中 20 個"))
        assertTrue(daily.contains("已處理：在 app 看了"))
    }

    @Test fun oneToOneLinesSkipTheRepeatedName() {
        val msg = Logic.idleMessage(listOf(view("Alex", 1, true)), 3, 3_600_000L * 5, false)
        assertTrue(msg.contains("① Telegram｜Alex · 等咗 5 小時"))
        assertFalse(msg.contains("Alex：訊息0"))
    }
}
