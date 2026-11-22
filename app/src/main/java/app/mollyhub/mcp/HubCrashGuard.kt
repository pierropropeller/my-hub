package app.mollyhub.mcp

import android.content.Context
import android.os.Looper
import android.util.Log
import java.net.BindException

/**
 * Keeps a server problem from taking the whole app down.
 * - Errors thrown on Ktor's own worker threads (e.g. the port is taken) are reported on the Hub page instead of crashing.
 * - If the app still crashes shortly after the server started, the switch is turned off on next launch,
 *   so a bad server can never lock the user out of the app.
 */
object HubCrashGuard {
    private const val PREFS = "hub_guard"
    @Volatile var serverStartedAt = 0L

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            if (thread != Looper.getMainLooper().thread && isServerError(e)) {
                Log.w("MollyHub", "MCP server error swallowed", e)
                HubService.status.value = HubRuntime(false, 0, 0, describe(e))
                return@setDefaultUncaughtExceptionHandler
            }
            if (serverStartedAt > 0 && System.currentTimeMillis() - serverStartedAt < 60_000) {
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString("crash", "${e.javaClass.simpleName}: ${e.message}").commit()
            }
            previous?.uncaughtException(thread, e)
        }
    }

    /** Returns the crash message from last run (and forgets it), if the server crashed the app. */
    fun takeCrash(context: Context): String? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val msg = p.getString("crash", null) ?: return null
        p.edit().remove("crash").commit()
        return msg
    }

    private fun isServerError(e: Throwable): Boolean {
        var t: Throwable? = e
        while (t != null) {
            if (t is BindException) return true
            if (t.stackTrace.any { it.className.startsWith("io.ktor.") }) return true
            t = t.cause
        }
        return false
    }

    fun describe(e: Throwable): String {
        var t: Throwable? = e
        while (t != null) { if (t is BindException) return "連接埠已被佔用（舊的 Termux 版還在跑嗎？）"; t = t.cause }
        return e.message ?: e.javaClass.simpleName
    }
}
