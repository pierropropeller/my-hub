package app.mollyhub

import app.mollyhub.butler.Butler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ButlerPasteTest {
    private val curl = """curl -X POST "https://api2.cursor.sh/automations/webhook/99cfd03b-760d" \
  -H "Authorization: Bearer abcDEF123456789xyz" \
  -H "Content-Type: application/json" \
  -d '{"message":"hi"}'"""

    @Test fun curlGivesUrlAndKey() {
        val (u, k) = Butler.parsePaste(curl)
        assertEquals("https://api2.cursor.sh/automations/webhook/99cfd03b-760d", u)
        assertEquals("abcDEF123456789xyz", k)
    }

    @Test fun placeholderKeyIgnored() {
        assertNull(Butler.parsePaste(curl.replace("abcDEF123456789xyz", "你複製到嘅密鑰")).second)
    }

    @Test fun bareUrl() {
        assertEquals("https://example.com/hook" to null, Butler.parsePaste("  https://example.com/hook "))
    }
}
