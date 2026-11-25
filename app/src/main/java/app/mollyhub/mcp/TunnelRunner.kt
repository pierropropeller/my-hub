package app.mollyhub.mcp

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class TunnelState(val state: String = "off", val detail: String? = null, val log: List<String> = emptyList())

/**
 * Runs the bundled cloudflared (shipped as libcloudflared.so so Android allows executing it)
 * with the user's tunnel token, and restarts it with backoff if it exits.
 */
class TunnelRunner(
    private val context: Context,
    private val scope: CoroutineScope,
    private val port: () -> Int,
    /** Public base URL (https://…), used to check the whole path from the outside. Blank = skip that check. */
    private val publicUrl: () -> String = { "" },
    /** The local MCP server stopped answering. */
    private val onLocalDead: () -> Unit = {},
) {
    private var dnsNoise = 0
    @Volatile private var metricsPort = 0
    private var job: Job? = null
    @Volatile private var process: Process? = null
    private var token: String? = null
    @Volatile private var kicked = false

    fun apply(newToken: String, force: Boolean = false) {
        if (newToken == token && !force) return
        stop()
        token = newToken
        if (newToken.isBlank()) { state.value = TunnelState(); return }
        job = scope.launch(Dispatchers.IO) { loop(newToken) }
    }

    private suspend fun loop(token: String) {
        val port = port()
        val bin = File(context.applicationInfo.nativeLibraryDir, "libcloudflared.so")
        if (!bin.exists()) { state.value = TunnelState("error", "這個版本沒有內建 cloudflared"); return }
        var backoff = 5_000L
        while (scope.isActive) {
            val started = System.currentTimeMillis()
            state.value = TunnelState("connecting", "連線中…", state.value.log)
            try {
                // Android has no /etc/resolv.conf, so cloudflared's own DNS lookups fail.
                // Resolve Cloudflare's edge with the phone's resolver and hand over the addresses.
                val edges = edgeAddresses()
                if (edges.isEmpty()) throw java.io.IOException("查不到 Cloudflare 的位址（網路沒通？）")
                metricsPort = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
                val args = mutableListOf(bin.absolutePath, "tunnel", "--no-autoupdate", "--metrics", "127.0.0.1:$metricsPort",
                    "--url", "http://127.0.0.1:$port")
                edges.forEach { args += listOf("--edge", it) }
                // HTTP/2 over TCP survives VPNs and network switches better than QUIC (UDP).
                args += listOf("--protocol", "http2")
                args += "run"
                val pb = ProcessBuilder(args)
                    .redirectErrorStream(true)
                    .directory(context.filesDir)
                pb.environment().apply {
                    put("TUNNEL_TOKEN", token)
                    put("HOME", context.filesDir.absolutePath)
                    put("TMPDIR", context.cacheDir.absolutePath)
                }
                val p = pb.start()
                process = p
                val watchdog = scope.launch(Dispatchers.IO) { watch(p, port) }
                p.inputStream.bufferedReader().forEachLine { line -> onLine(line) }
                val code = p.waitFor()
                watchdog.cancel()
                append("cloudflared 結束（$code）")
            } catch (e: Exception) {
                Log.w("MollyHub", "cloudflared failed", e)
                append("無法啟動 cloudflared：${e.message}")
            }
            process = null
            if (!scope.isActive || this.token != token) return
            if (System.currentTimeMillis() - started > 120_000) backoff = 5_000L
            state.value = state.value.copy(state = "error", detail = state.value.detail?.takeIf { state.value.state == "error" } ?: "連線中斷，${backoff / 1000} 秒後重試")
            var waited = 0L
            while (waited < backoff && !kicked) { delay(1_000); waited += 1_000 }
            if (kicked) { backoff = 5_000L; kicked = false; continue }
            backoff = (backoff * 2).coerceAtMost(300_000L)
        }
    }

    /** GET with short timeouts; returns the HTTP status and body, or null when unreachable. */
    private fun probe(url: String): Pair<Int, String>? = runCatching {
        (java.net.URL(url).openConnection() as java.net.HttpURLConnection).run {
            connectTimeout = 10_000; readTimeout = 15_000; useCaches = false
            setRequestProperty("Cache-Control", "no-cache")
            val code = responseCode
            code to ((if (code < 400) inputStream else errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty())
        }
    }.getOrNull()

    /**
     * cloudflared's own log can say "connected" while nothing gets through (e.g. its connections died
     * and it can't look anything up on Android). Check for real every 30 s: open edge connections
     * (metrics /ready), the local server, and — every 2 minutes — the public URL from the outside.
     * Restart cloudflared when the tunnel is really down.
     */
    private suspend fun watch(p: Process, port: Int) {
        delay(20_000)
        var zeroReady = 0; var outsideFails = 0; var localFails = 0; var tick = 0
        val hm = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
        while (scope.isActive && p.isAlive) {
            val ready = probe("http://127.0.0.1:$metricsPort/ready")?.second
                ?.let { Regex("\"readyConnections\"\\s*:\\s*(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: 0
            val localOk = probe("http://127.0.0.1:$port/healthz")?.first == 200
            val url = publicUrl().trim().trimEnd('/')
            val checkOutside = url.startsWith("https://") && (tick % 4 == 0 || outsideFails > 0)
            val outside = if (checkOutside && ready > 0 && localOk) probe("$url/healthz") else null
            tick++
            localFails = if (localOk) 0 else localFails + 1
            zeroReady = if (ready > 0) 0 else zeroReady + 1
            if (checkOutside && ready > 0 && localOk) outsideFails = if (outside?.first == 200) 0 else outsideFails + 1
            val now = java.time.LocalTime.now().format(hm)
            when {
                localFails >= 2 -> {
                    state.value = state.value.copy(state = "error", detail = "本機伺服器沒回應，重新啟動中")
                    append("$now 本機伺服器沒回應，重新啟動")
                    localFails = 0
                    onLocalDead()
                }
                zeroReady >= 3 -> {
                    append("$now Cloudflare 連線都斷了，重新啟動通道")
                    state.value = state.value.copy(state = "connecting", detail = "Cloudflare 連線斷了，重新連線中…")
                    kicked = true; p.destroy(); return
                }
                outsideFails >= 2 -> {
                    append("$now 從外面連不到 $url（${outside?.first ?: "逾時"}），重新啟動通道")
                    state.value = state.value.copy(state = "connecting", detail = "外面連不到，重新連線中…")
                    kicked = true; p.destroy(); return
                }
                ready == 0 -> state.value = state.value.copy(state = "connecting", detail = "Cloudflare 連線斷了，等它重連…")
                else -> state.value = state.value.copy(state = "connected",
                    detail = "已連上 · $ready 條連線 · $now " + if (url.startsWith("https://")) (if (outsideFails == 0) "外部檢查正常" else "外部檢查失敗一次") else "（填公開網址才會檢查外部）")
            }
            delay(30_000)
        }
    }

    private fun edgeAddresses(): List<String> {
        val all = listOf("region1.v2.argotunnel.com", "region2.v2.argotunnel.com").flatMap { host ->
            runCatching { java.net.InetAddress.getAllByName(host).toList() }.getOrDefault(emptyList())
        }
        val v4 = all.filterIsInstance<java.net.Inet4Address>().map { "${it.hostAddress}:7844" }
        val v6 = all.filterIsInstance<java.net.Inet6Address>().map { "[${it.hostAddress?.substringBefore('%')}]:7844" }
        return (v4.ifEmpty { v6 }).distinct().take(8)
    }

    private fun onLine(raw: String) {
        // cloudflared logs: "2026-11-22T16:00:00Z INF Registered tunnel connection connIndex=0 …"
        val line = raw.replace(Regex("^\\S+Z\\s+"), "")
        // Android has no system DNS for cloudflared; these background refreshes always fail and are harmless
        // because the edge addresses are handed over with --edge. Show it once instead of flooding the log.
        if ("Failed to refresh DNS local resolver" in line || "Failed to refresh feature selector" in line) {
            if (dnsNoise++ == 0) append("（略過）cloudflared 在 Android 上查不到 DNS 的背景更新錯誤，不影響連線，之後不再顯示")
            return
        }
        append(line)
        when {
            "Registered tunnel connection" in line -> state.value = state.value.copy(state = "connected", detail = "已連上 Cloudflare")
            "Connection terminated" in line || "Unregistered tunnel connection" in line || "Retrying connection" in line ->
                state.value = state.value.copy(state = "connecting", detail = "重新連線中…")
            "Unauthorized" in line || "Invalid tunnel secret" in line || "token" in line.lowercase() && "invalid" in line.lowercase() ->
                state.value = state.value.copy(state = "error", detail = "通道金鑰無效，請重新貼上")
            line.startsWith("ERR") && state.value.state != "connected" ->
                state.value = state.value.copy(detail = line.removePrefix("ERR").trim().take(160))
        }
    }

    private fun append(line: String) {
        state.value = state.value.copy(log = (state.value.log + line).takeLast(40))
    }

    /** The phone switched networks (Wi-Fi ↔ data, VPN on/off): reconnect right away. */
    fun networkChanged() {
        if (token.isNullOrBlank()) return
        append("網路切換，重新連線")
        kicked = true
        process?.destroy()
    }

    fun stop() {
        job?.cancel(); job = null
        process?.destroy(); process = null
        token = null
        state.value = TunnelState()
    }

    companion object {
        val state = MutableStateFlow(TunnelState())
    }
}
