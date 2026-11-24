package app.mollyhub.mcp

import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Single-user OAuth 2.1 authorization server, ported from the old Termux spike so the existing
 * claude.ai custom connector (same URL, same client ID/secret) keeps working.
 * One pre-shared confidential client; authorization_code (+PKCE) and refresh_token grants.
 * The hub token is only typed on the consent page; claude.ai only ever holds opaque tokens.
 */
class OAuthState(private val storeFile: File, private val accessTtlSeconds: Long = 3600) {
    private data class Code(val clientId: String, val redirectUri: String, val challenge: String?, val expiresAt: Long, var used: Boolean = false)

    private val codes = HashMap<String, Code>()
    private val access = HashMap<String, Long>() // token -> expiresAt
    private val refresh = HashSet<String>()
    private val rng = SecureRandom()

    init { load() }

    @Synchronized private fun load() {
        if (!storeFile.exists()) return
        runCatching {
            val o = JSONObject(storeFile.readText())
            val a = o.optJSONObject("access") ?: JSONObject()
            a.keys().forEach { access[it] = a.getLong(it) }
            val r = o.optJSONArray("refresh") ?: JSONArray()
            for (i in 0 until r.length()) refresh += r.getString(i)
        }
    }

    @Synchronized private fun persist() {
        val a = JSONObject(); access.forEach { (k, v) -> a.put(k, v) }
        storeFile.writeText(JSONObject().put("access", a).put("refresh", JSONArray(refresh.toList())).toString())
    }

    private fun random(): String {
        val b = ByteArray(32).also { rng.nextBytes(it) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    }

    @Synchronized fun isValidAccessToken(t: String): Boolean {
        val exp = access[t] ?: return false
        if (exp < System.currentTimeMillis()) { access.remove(t); persist(); return false }
        return true
    }

    @Synchronized fun createCode(clientId: String, redirectUri: String, challenge: String?): String {
        val c = random()
        codes[c] = Code(clientId, redirectUri, challenge?.takeIf { it.isNotEmpty() }, System.currentTimeMillis() + 5 * 60_000)
        return c
    }

    data class Tokens(val access: String, val refresh: String, val expiresIn: Long)

    @Synchronized fun exchangeCode(code: String, redirectUri: String, verifier: String?): Tokens? {
        val rec = codes[code] ?: return null
        if (rec.used || rec.expiresAt < System.currentTimeMillis() || rec.redirectUri != redirectUri) return null
        if (rec.challenge != null) {
            if (verifier.isNullOrEmpty()) return null
            val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())
            val computed = Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
            if (computed != rec.challenge) return null
        }
        rec.used = true
        return issue()
    }

    @Synchronized fun exchangeRefresh(token: String): Tokens? {
        if (!refresh.remove(token)) return null
        return issue()
    }

    /** Drops every issued token, e.g. after the user regenerates credentials. */
    @Synchronized fun revokeAll() { access.clear(); refresh.clear(); codes.clear(); persist() }

    private fun issue(): Tokens {
        val a = random(); val r = random()
        access[a] = System.currentTimeMillis() + accessTtlSeconds * 1000
        refresh += r
        // Keep the store from growing forever.
        val now = System.currentTimeMillis()
        access.entries.removeIf { it.value < now }
        persist()
        return Tokens(a, r, accessTtlSeconds)
    }

    companion object {
        /** Sites allowed to receive a login code: Claude and Grok (xAI), https only. */
        val ALLOWED_HOSTS = listOf("claude.ai", "claude.com", "grok.com", "x.ai", "x.com")

        fun isAllowedRedirect(uri: String): Boolean = runCatching {
            val u = URI(uri)
            val host = u.host?.lowercase() ?: return false
            u.scheme == "https" && u.userInfo == null && ALLOWED_HOSTS.any { host == it || host.endsWith(".$it") }
        }.getOrDefault(false)

        fun constantTimeEquals(a: String, b: String): Boolean =
            MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
    }
}
