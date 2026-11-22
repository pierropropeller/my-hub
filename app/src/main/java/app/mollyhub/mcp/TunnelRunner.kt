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
class TunnelRunner(private val context: Context, private val scope: CoroutineScope, private val port: () -> Int) {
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
                val args = mutableListOf(bin.absolutePath, "tunnel", "--no-autoupdate", "--metrics", "127.0.0.1:0",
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
                p.inputStream.bufferedReader().forEachLine { line -> onLine(line) }
                val code = p.waitFor()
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
