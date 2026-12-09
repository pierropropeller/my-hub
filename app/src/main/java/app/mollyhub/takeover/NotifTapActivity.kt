package app.mollyhub.takeover

import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log

/**
 * Tapping a re-posted notification lands here first, then fires the original app's own
 * contentIntent. MollyHub posted the notification, so Android only lets *MollyHub* start
 * activities from that tap; an original intent that is a broadcast/service trampoline (or one
 * fired while MollyHub shares the screen in split mode) was silently blocked. Sending it from a
 * foreground activity with background-start allowed lets the other app open.
 */
class NotifTapActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pi: PendingIntent? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_PI, PendingIntent::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_PI)
        val pkg = intent.getStringExtra(EXTRA_PKG)
        val sent = pi != null && runCatching {
            val opts = ActivityOptions.makeBasic()
            if (Build.VERSION.SDK_INT >= 34) {
                opts.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            }
            pi.send(this, 0, null, null, null, null, opts.toBundle())
        }.onFailure { Log.w("MollyHub", "original contentIntent failed", it) }.isSuccess
        if (!sent && pkg != null) {
            runCatching {
                packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
        }
        finish()
        overridePendingTransition(0, 0)
    }

    companion object {
        const val EXTRA_PI = "pi"
        const val EXTRA_PKG = "pkg"
    }
}
