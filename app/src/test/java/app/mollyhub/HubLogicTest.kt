package app.mollyhub

import app.mollyhub.mcp.OAuthState
import app.mollyhub.notion.NotionClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.Base64

class HubLogicTest {
    @Test fun notionLinkParsing() {
        val id = "1a2b3c4d5e6f40718293a4b5c6d7e8f9"
        val view = "ffffffffffffffffffffffffffffffff"
        val dashed = "1a2b3c4d-5e6f-4071-8293-a4b5c6d7e8f9"
        assertEquals(dashed, NotionClient.parseId("https://www.notion.so/me/Log-$id?v=$view"))
        assertEquals(dashed, NotionClient.parseId(dashed))
        assertEquals(dashed, NotionClient.parseId("https://notion.so/$id#abc"))
        assertNull(NotionClient.parseId("https://example.com/nothing"))
    }

    @Test fun onlyClaudeRedirectsAllowed() {
        assertTrue(OAuthState.isAllowedRedirect("https://claude.ai/api/mcp/auth_callback"))
        assertTrue(OAuthState.isAllowedRedirect("https://claude.com/api/mcp/auth_callback"))
        assertFalse(OAuthState.isAllowedRedirect("http://claude.ai/api/mcp/auth_callback"))
        assertFalse(OAuthState.isAllowedRedirect("https://claude.ai.evil.com/cb"))
        assertTrue(OAuthState.isAllowedRedirect("https://grok.com/oauth/callback"))
        assertTrue(OAuthState.isAllowedRedirect("https://accounts.x.ai/callback"))
        assertFalse(OAuthState.isAllowedRedirect("https://notgrok.com/cb"))
        assertFalse(OAuthState.isAllowedRedirect("https://evil@grok.com/cb"))
    }

    @Test fun pkceCodeExchange() {
        val f = File.createTempFile("oauth", ".json").apply { delete() }
        val s = OAuthState(f)
        val verifier = "verifier-1234567890-abcdefghijklmnopqrstuvwxyz"
        val challenge = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val redirect = "https://claude.ai/api/mcp/auth_callback"
        val code = s.createCode("cid", redirect, challenge)
        assertNull(s.exchangeCode(code, redirect, "wrong-verifier"))
        val code2 = s.createCode("cid", redirect, challenge)
        val t = s.exchangeCode(code2, redirect, verifier)
        assertNotNull(t)
        assertTrue(s.isValidAccessToken(t!!.access))
        assertNull(s.exchangeCode(code2, redirect, verifier)) // single use
        val r = s.exchangeRefresh(t.refresh)
        assertNotNull(r)
        assertTrue(OAuthState(f).isValidAccessToken(r!!.access)) // persisted
    }

    @Test fun tunnelTokenFromPastedCommand() {
        val tok = "eyJhIjoiYWJjZGVmZ2hpamtsbW5vcHFyc3R1dnd4eXoiLCJ0IjoiMTIzIn0="
        assertEquals(tok, app.mollyhub.data.ConfigStore.extractTunnelToken("sudo cloudflared service install $tok"))
        assertEquals(tok, app.mollyhub.data.ConfigStore.extractTunnelToken("cloudflared tunnel run --token $tok\n"))
        assertEquals(tok, app.mollyhub.data.ConfigStore.extractTunnelToken("  $tok "))
    }
}
