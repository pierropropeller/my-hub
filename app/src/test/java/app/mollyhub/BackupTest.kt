package app.mollyhub

import app.mollyhub.backup.BackupCrypto
import app.mollyhub.backup.BackupJson
import app.mollyhub.backup.WrongPasswordException
import app.mollyhub.data.NotificationEntity
import app.mollyhub.screenshots.ScreenshotEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {
    @Test fun secretsRoundTripAndWrongPassword() {
        // A long secret: a short one like "abc" can turn up by chance in the random base64 salt/ciphertext.
        val plain = """{"hubToken":"hub-token-plaintext-0123456789"}"""
        val box = BackupCrypto.encrypt(plain.toByteArray(), "password12", iterations = 1_000)
        assertFalse(box.toString().contains("hub-token-plaintext"))
        assertEquals(plain, BackupCrypto.decrypt(box, "password12").decodeToString())
        try { BackupCrypto.decrypt(box, "nope"); throw AssertionError("should fail") } catch (_: WrongPasswordException) {}
    }

    @Test fun notificationRowRoundTrips() {
        val n = NotificationEntity(7, "k", "org.telegram.messenger", "Telegram", 1000, "Ann", "hi", null, null, "群組", true,
            """[{"sender":"Ann","text":"hi","time":1}]""", "msg", "ch", 3, "hash", null)
        assertEquals(n, BackupJson.notification(BackupJson.notification(n)))
    }

    @Test fun screenshotRowKeepsNotionLinkButNotPath() {
        val s = ScreenshotEntity(5, 1000, "com.x", "X", "open", "/data/x.jpg", 1080, 2400, "文字", 2000, "block-1")
        val o = BackupJson.screenshot(s, packed = false, withOcr = false)
        assertTrue(o.getBoolean("onPhone"))
        assertTrue(o.isNull("ocrText"))
        val back = BackupJson.screenshot(o)
        assertEquals(null, back.path)
        assertEquals("block-1", back.notionBlockId)
    }
}
