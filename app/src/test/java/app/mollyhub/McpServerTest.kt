package app.mollyhub

import app.mollyhub.data.HubConfig
import app.mollyhub.mcp.McpHttpServer
import app.mollyhub.mcp.OAuthState
import app.mollyhub.mcp.Tool
import app.mollyhub.mcp.ToolResult
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64

/** Runs the real embedded server on localhost and walks through what claude.ai does. */
class McpServerTest {
    private val port = 18787
    private val cfg = HubConfig(serverEnabled = true, port = port, publicBaseUrl = "https://hub.example.com",
        hubToken = "hub-secret", clientId = "cid", clientSecret = "csecret")
    private lateinit var server: McpHttpServer

    @Before fun start() {
        val oauth = OAuthState(File.createTempFile("oauth", ".json").apply { delete() })
        val echo = Tool("echo", "Echo", "returns its input", JSONObject().put("type", "object")) { ToolResult.json(JSONObject().put("got", it)) }
        server = McpHttpServer({ cfg }, oauth, listOf(echo), "test").also { it.start(port) }
    }

    @After fun stop() = server.stop()

    private data class Resp(val code: Int, val body: String, val location: String?)

    private fun req(method: String, path: String, body: String? = null, type: String = "application/json", auth: String? = null): Resp {
        val c = (URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method; instanceFollowRedirects = false
            auth?.let { setRequestProperty("Authorization", it) }
            if (body != null) { doOutput = true; setRequestProperty("Content-Type", type); outputStream.use { it.write(body.toByteArray()) } }
        }
        val code = c.responseCode
        val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
        return Resp(code, text, c.getHeaderField("Location"))
    }

    private fun rpc(method: String, auth: String, params: JSONObject = JSONObject()) =
        req("POST", "/mcp", JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", method).put("params", params).toString(), auth = auth)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    @Test fun rejectsMissingToken() {
        val r = rpc("tools/list", "Bearer nope")
        assertEquals(401, r.code)
    }

    @Test fun hubTokenWorksDirectly() {
        val init = JSONObject(rpc("initialize", "Bearer hub-secret", JSONObject().put("protocolVersion", "2025-06-18")).body)
        assertEquals("mollyhub", init.getJSONObject("result").getJSONObject("serverInfo").getString("name"))
        val list = JSONObject(rpc("tools/list", "Bearer hub-secret").body)
        assertEquals("echo", list.getJSONObject("result").getJSONArray("tools").getJSONObject(0).getString("name"))
        val call = JSONObject(rpc("tools/call", "Bearer hub-secret", JSONObject().put("name", "echo").put("arguments", JSONObject().put("x", 1))).body)
        assertEquals(1, call.getJSONObject("result").getJSONObject("structuredContent").getJSONObject("got").getInt("x"))
        val note = req("POST", "/mcp", """{"jsonrpc":"2.0","method":"notifications/initialized"}""", auth = "Bearer hub-secret")
        assertEquals(202, note.code)
    }

    @Test fun oauthFlowLikeClaudeAi() {
        val meta = JSONObject(req("GET", "/.well-known/oauth-authorization-server").body)
        assertEquals("https://hub.example.com/token", meta.getString("token_endpoint"))
        val redirect = "https://claude.ai/api/mcp/auth_callback"
        val verifier = "v".repeat(50)
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val q = "response_type=code&client_id=cid&redirect_uri=${enc(redirect)}&state=xyz&code_challenge=$challenge&code_challenge_method=S256"
        assertEquals(200, req("GET", "/authorize?$q").code)
        assertEquals(400, req("GET", "/authorize?" + q.replace(enc(redirect), enc("https://evil.example/cb"))).code)

        val form = "application/x-www-form-urlencoded"
        assertEquals(401, req("POST", "/authorize", "$q&hub_token=wrong", form).code)
        val ok = req("POST", "/authorize", "$q&hub_token=hub-secret", form)
        assertTrue(ok.code in 300..399)
        val loc = ok.location!!
        assertTrue(loc.startsWith(redirect) && "state=xyz" in loc)
        val code = java.net.URLDecoder.decode(loc.substringAfter("code=").substringBefore('&'), "UTF-8")

        val tok = req("POST", "/token", "grant_type=authorization_code&code=${enc(code)}&redirect_uri=${enc(redirect)}&code_verifier=$verifier&client_id=cid&client_secret=csecret", form)
        assertEquals(200, tok.code)
        val access = JSONObject(tok.body).getString("access_token")
        assertEquals(200, rpc("ping", "Bearer $access").code)

        val basic = "Basic " + Base64.getEncoder().encodeToString("cid:csecret".toByteArray())
        val refreshed = req("POST", "/token", "grant_type=refresh_token&refresh_token=${enc(JSONObject(tok.body).getString("refresh_token"))}", form, basic)
        assertEquals(200, refreshed.code)
        assertEquals(401, req("POST", "/token", "grant_type=refresh_token&refresh_token=x&client_id=cid&client_secret=bad", form).code)
    }
}
