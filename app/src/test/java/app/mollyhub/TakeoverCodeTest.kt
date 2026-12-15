package app.mollyhub

import app.mollyhub.takeover.TakeoverEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TakeoverCodeTest {
    @Test fun anthropicSignInMailHasNoCode() {
        val t = "Your secure link to Claude is here | 2026-12-16 07:00:31\nSign in to Claude\nClick the button below to finish signing in. This link expires in 10 minutes.\n548 Market St, PMB 90375, San Francisco, CA 94104"
        assertNull(TakeoverEngine.findCode(t))
        assertNull(TakeoverEngine.findLink(t))
    }
    @Test fun hktOtp() {
        assertEquals("294520", TakeoverEngine.findCode("My HKT 一次性密碼：294520。此碼將於200秒後失效。"))
    }
    @Test fun englishCode() {
        assertEquals("8812", TakeoverEngine.findCode("Your verification code is 8812"))
        assertNull(TakeoverEngine.findCode("You paid HK$1234.50 at 2026-12-01"))
    }
    @Test fun link() {
        assertEquals("https://example.com/a?b=1", TakeoverEngine.findLink("打開 https://example.com/a?b=1。"))
    }
}
