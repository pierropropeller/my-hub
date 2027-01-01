package app.mollyhub.mcp

import android.util.Log
import app.mollyhub.data.HubConfig
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.parseQueryString
import io.ktor.server.application.ApplicationCall
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.header
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Streamable-HTTP MCP server (stateless JSON responses) plus the small OAuth server claude.ai needs.
 * Listens on 127.0.0.1 only; the public URL comes from the user's Cloudflare tunnel pointing here.
 */
class McpHttpServer(
    private val config: () -> HubConfig,
    private val oauth: OAuthState,
    private val tools: List<Tool>,
    private val version: String,
) {
    private var server: EmbeddedServer<*, *>? = null

    fun start(port: Int) {
        stop()
        server = embeddedServer(CIO, port = port, host = "127.0.0.1") { routes(this) }.start(wait = false)
    }

    fun stop() {
        server?.stop(200, 1000)
        server = null
    }

    private fun base(): String = config().publicBaseUrl.ifBlank { "http://127.0.0.1:${config().port}" }

    private fun routes(app: io.ktor.server.application.Application) = app.routing {
        get("/healthz") { call.respondText("""{"ok":true}""", ContentType.Application.Json) }

        get("/.well-known/oauth-protected-resource") {
            call.json(JSONObject().put("resource", "${base()}/mcp").put("authorization_servers", JSONArray().put(base())))
        }
        get("/.well-known/oauth-protected-resource/mcp") {
            call.json(JSONObject().put("resource", "${base()}/mcp").put("authorization_servers", JSONArray().put(base())))
        }
        get("/.well-known/oauth-authorization-server") {
            val b = base()
            call.json(JSONObject().put("issuer", b)
                .put("authorization_endpoint", "$b/authorize").put("token_endpoint", "$b/token")
                .put("response_types_supported", JSONArray().put("code"))
                .put("grant_types_supported", JSONArray().put("authorization_code").put("refresh_token"))
                .put("token_endpoint_auth_methods_supported", JSONArray().put("client_secret_post").put("client_secret_basic"))
                .put("code_challenge_methods_supported", JSONArray().put("S256")))
        }

        get("/authorize") {
            val q = call.request.queryParameters
            val err = checkClient(q["client_id"], q["redirect_uri"])
            if (q["response_type"] != "code") return@get call.respondText("unsupported response_type", status = HttpStatusCode.BadRequest)
            if (err != null) return@get call.respondText(err, status = HttpStatusCode.BadRequest)
            call.respondText(consentPage(q, null), ContentType.Text.Html)
        }
        post("/authorize") {
            val f = formOf(call.receiveText())
            val err = checkClient(f["client_id"], f["redirect_uri"])
            if (err != null) return@post call.respondText(err, status = HttpStatusCode.BadRequest)
            val token = f["hub_token"] ?: ""
            if (config().hubToken.isEmpty() || !OAuthState.constantTimeEquals(token, config().hubToken)) {
                return@post call.respondText(consentPage(f, "密碼錯誤，請再試一次。"), ContentType.Text.Html, HttpStatusCode.Unauthorized)
            }
            val code = oauth.createCode(f["client_id"]!!, f["redirect_uri"]!!, f["code_challenge"])
            val redirect = f["redirect_uri"]!!
            val sep = if ('?' in redirect) '&' else '?'
            val state = f["state"].orEmpty()
            call.respondRedirect(redirect + sep + "code=" + enc(code) + (if (state.isNotEmpty()) "&state=" + enc(state) else ""))
        }

        post("/token") {
            val f = formOf(call.receiveText())
            var id = f["client_id"]; var secret = f["client_secret"]
            call.request.header("Authorization")?.takeIf { it.startsWith("Basic ") }?.let { h ->
                val dec = String(java.util.Base64.getDecoder().decode(h.removePrefix("Basic ").trim()))
                val i = dec.indexOf(':')
                if (i > 0) { id = id ?: dec.substring(0, i); secret = secret ?: dec.substring(i + 1) }
            }
            val cfg = config()
            if (id != cfg.clientId || secret == null || !OAuthState.constantTimeEquals(secret, cfg.clientSecret)) {
                return@post call.json(JSONObject().put("error", "invalid_client"), HttpStatusCode.Unauthorized)
            }
            val tokens = when (f["grant_type"]) {
                "authorization_code" -> oauth.exchangeCode(f["code"] ?: "", f["redirect_uri"] ?: "", f["code_verifier"])
                "refresh_token" -> oauth.exchangeRefresh(f["refresh_token"] ?: "")
                else -> return@post call.json(JSONObject().put("error", "unsupported_grant_type"), HttpStatusCode.BadRequest)
            } ?: return@post call.json(JSONObject().put("error", "invalid_grant"), HttpStatusCode.BadRequest)
            call.json(JSONObject().put("access_token", tokens.access).put("token_type", "Bearer")
                .put("expires_in", tokens.expiresIn).put("refresh_token", tokens.refresh))
        }

        get("/mcp") { call.respondText("Use POST", status = HttpStatusCode.MethodNotAllowed) }
        post("/mcp") {
            if (!authorized(call)) {
                call.response.header("WWW-Authenticate", "Bearer error=\"invalid_token\", resource_metadata=\"${base()}/.well-known/oauth-protected-resource\"")
                return@post call.json(JSONObject().put("error", "unauthorized"), HttpStatusCode.Unauthorized)
            }
            val body = call.receiveText().trim()
            if (body.startsWith("[")) {
                val arr = JSONArray(body)
                val out = JSONArray()
                for (i in 0 until arr.length()) handle(arr.getJSONObject(i))?.let { out.put(it) }
                if (out.length() == 0) call.respondText("", status = HttpStatusCode.Accepted)
                else call.respondText(out.toString(), ContentType.Application.Json)
            } else {
                val res = handle(JSONObject(body))
                if (res == null) call.respondText("", status = HttpStatusCode.Accepted)
                else call.respondText(res.toString(), ContentType.Application.Json)
            }
        }
    }

    private fun authorized(call: ApplicationCall): Boolean {
        val h = call.request.header("Authorization") ?: return false
        if (!h.startsWith("Bearer ")) return false
        val t = h.removePrefix("Bearer ").trim()
        val hub = config().hubToken
        return oauth.isValidAccessToken(t) || (hub.isNotEmpty() && OAuthState.constantTimeEquals(t, hub))
    }

    /** JSON-RPC dispatch. Returns null for notifications (no id). */
    private suspend fun handle(req: JSONObject): JSONObject? {
        val id = req.opt("id")
        val method = req.optString("method")
        if (id == null || id == JSONObject.NULL) return null
        fun ok(result: JSONObject) = JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result)
        fun err(code: Int, msg: String) = JSONObject().put("jsonrpc", "2.0").put("id", id).put("error", JSONObject().put("code", code).put("message", msg))
        return when (method) {
            "initialize" -> {
                val asked = req.optJSONObject("params")?.optString("protocolVersion").orEmpty()
                val supported = setOf("2024-11-05", "2025-03-26", "2025-06-18")
                ok(JSONObject()
                    .put("protocolVersion", if (asked in supported) asked else "2025-06-18")
                    .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false)))
                    .put("serverInfo", JSONObject().put("name", "mollyhub").put("version", version))
                    .put("instructions", "MollyHub：老大手機上的長期記錄（通知、時間線〔App 使用、位置軌跡、步數〕、截圖與 OCR）。除了通知託管規則（takeover_rule_*、takeover_reclassify）可以改，其餘唯讀；另外 butler_send 可以替你傳話給老大的 bot（管家、郭波…，用 butler_recipients 查）。想知道哪些聊天還沒回、每個對話最後說了甚麼，用 chats_latest / chats_unreplied。有人貼 B站 連結（b23.tv、bili2233.cn、BV 號）就用 bili_* 工具「看」影片：bili_video_fetch（資料）、bili_subtitles（字幕／AI字幕／語音轉文字）、bili_danmaku（彈幕）、bili_video_frames（畫面）、bili_video_save（存原片），不要去讀網頁。X／Twitter 連結用 x_tweet_fetch、x_video_frames；淘寶連結用 taobao_item_fetch。老大要整理 claude.ai 對話標題時用 claude_chats_list（給日期，會附輪數、前綴和老大自己的訊息）再 claude_chats_rename；Grok 對話一樣，用 grok_chats_list 再 grok_chats_rename。問老大 Claude／Grok 用量（用了幾 %、幾時重置）用 ai_usage。時間都是手機的本地時區。資料缺漏時先叫 hub_status 看權限和空檔。"))
            }
            "ping" -> ok(JSONObject())
            "tools/list" -> ok(JSONObject().put("tools", JSONArray().apply {
                tools.forEach { t ->
                    put(JSONObject().put("name", t.name).put("title", t.title).put("description", t.description)
                        .put("inputSchema", t.inputSchema)
                        .put("annotations", JSONObject().put("readOnlyHint", true).put("destructiveHint", false).put("openWorldHint", false)))
                }
            }))
            "tools/call" -> {
                val p = req.optJSONObject("params") ?: JSONObject()
                val tool = tools.firstOrNull { it.name == p.optString("name") } ?: return err(-32602, "Unknown tool")
                val r = try { tool.handler(p.optJSONObject("arguments") ?: JSONObject()) } catch (e: Exception) {
                    Log.w("MollyHub", "tool ${tool.name} failed", e)
                    ToolResult.error("出錯了：${e.message}")
                }
                ok(JSONObject().put("content", r.content).put("isError", r.isError).apply { r.structured?.let { put("structuredContent", it) } })
            }
            "resources/list" -> ok(JSONObject().put("resources", JSONArray()))
            "prompts/list" -> ok(JSONObject().put("prompts", JSONArray()))
            else -> err(-32601, "Method not found: $method")
        }
    }

    private fun checkClient(clientId: String?, redirect: String?): String? = when {
        clientId == null || clientId != config().clientId -> "unknown client_id"
        redirect == null || !OAuthState.isAllowedRedirect(redirect) -> "redirect_uri not allowed: ${redirect ?: "(missing)"}"
        else -> null
    }

    private fun formOf(body: String): Parameters = parseQueryString(body)
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun esc(s: String?) = (s ?: "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

    private fun consentPage(p: Parameters, error: String?): String = """<!doctype html>
<html><head><meta charset="utf-8"><title>MollyHub</title><meta name="viewport" content="width=device-width, initial-scale=1">
<style>body{font:16px system-ui,sans-serif;background:#0D0B0E;color:#EDE6EC;max-width:420px;margin:48px auto;padding:0 16px}
h2{color:#F27BB0}input{width:100%;padding:12px;font-size:16px;box-sizing:border-box;border-radius:10px;border:1px solid #3A3040;background:#17131A;color:#EDE6EC}
button{width:100%;padding:12px;font-size:16px;margin-top:12px;border:0;border-radius:10px;background:#F27BB0;color:#3B0A24}
.e{color:#FFB86B}.r{color:#A89BA6;font-size:13px;word-break:break-all}</style></head>
<body><h2>MollyHub</h2><p>${esc(runCatching { java.net.URI(p["redirect_uri"]).host }.getOrNull() ?: "AI")} 想連接到你的手機。請輸入 MollyHub 連線密碼（在 App 的「設定 › MCP 伺服器」）。</p>
<form method="POST" action="/authorize">
<input type="hidden" name="client_id" value="${esc(p["client_id"])}">
<input type="hidden" name="redirect_uri" value="${esc(p["redirect_uri"])}">
<input type="hidden" name="state" value="${esc(p["state"])}">
<input type="hidden" name="code_challenge" value="${esc(p["code_challenge"])}">
<input type="hidden" name="code_challenge_method" value="${esc(p["code_challenge_method"])}">
<input type="password" name="hub_token" placeholder="連線密碼" autofocus required>
<button type="submit">允許</button></form>
${if (error != null) "<p class=\"e\">${esc(error)}</p>" else ""}
<p class="r">將返回：${esc(p["redirect_uri"])}</p></body></html>"""

    private suspend fun ApplicationCall.json(o: JSONObject, status: HttpStatusCode = HttpStatusCode.OK) =
        respondText(o.toString(), ContentType.Application.Json, status)
}
