package app.mollyhub.remind

import android.content.Context

/** 設定 › 通知 › 出問題時通知我: one switch per MollyHub alert (all on by default). */
object NotifAlerts {
    const val SCREENSHOT = "screenshot"
    const val TAOBAO = "taobao"
    const val X_REPLIES = "x_replies"

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("notif_alerts", Context.MODE_PRIVATE)
    fun on(c: Context, key: String) = prefs(c).getBoolean(key, true)
    fun set(c: Context, key: String, v: Boolean) = prefs(c).edit().putBoolean(key, v).apply()
}
