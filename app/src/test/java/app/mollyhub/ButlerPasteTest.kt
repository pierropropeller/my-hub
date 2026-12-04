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

class ButlerKeyProblemTest {
    private val url = "https://api2.cursor.sh/automations/webhook/7cfab1c7-d11a-5712-bd00-a27f1c10739b"

    @Test fun goodKey() = assertNull(Butler.keyProblem("crsr_abcDEF123456789xyz", url))
    @Test fun blankIsNotAProblem() = assertNull(Butler.keyProblem("  ", url))
    @Test fun webhookIdRejected() = org.junit.Assert.assertNotNull(Butler.keyProblem("7cfab1c7-d11a-5712-bd00-a27f1c10739b", url))
    @Test fun curlRejected() = org.junit.Assert.assertNotNull(Butler.keyProblem("curl -X POST \"$url\" \\\n -H \"Authorization: Bearer 你複製到嘅密鑰\"", url))
    @Test fun placeholderRejected() = org.junit.Assert.assertNotNull(Butler.keyProblem("你複製到嘅密鑰", url))
    @Test fun urlRejected() = org.junit.Assert.assertNotNull(Butler.keyProblem(url, ""))
    @Test fun http401IsFriendly() = org.junit.Assert.assertTrue(Butler.httpError(401, "{}").startsWith("密鑰唔啱"))
}
