package app.mollyhub.taobao

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.mollyhub.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/**
 * Keeps MollyHub's Taobao traffic slow and polite, so the account doesn't get flagged:
 * one request at a time with a gap, answers cached per item, a warm-up visit per session,
 * and a cooldown after Taobao shows its verification (slider) page. Sliders are never solved
 * automatically: the user can open the page and drag it themselves.
 */
object TaobaoGuard {
    const val MIN_GAP_MS = 8_000L
    const val CACHE_MS = 15 * 60_000L
    const val COOLDOWN_MS = 30 * 60_000L
    const val WARM_MS = 30 * 60_000L
    private const val CHANNEL = "taobao_verify"
    private const val NOTIF_ID = 7401

    private val lock = Mutex()
    private var lastHitAt = 0L
    private var warmedAt = 0L
    @Volatile var cooldownUntil = 0L
        private set
    @Volatile var lastVerifyUrl: String? = null
        private set
    private val cache = LinkedHashMap<String, Pair<Long, JSONObject>>()

    fun cached(id: String): JSONObject? = synchronized(cache) {
        cache[id]?.takeIf { System.currentTimeMillis() - it.first < CACHE_MS }?.second
    }

    fun remember(id: String, out: JSONObject) = synchronized(cache) {
        cache[id] = System.currentTimeMillis() to out
        while (cache.size > 50) cache.remove(cache.keys.first())
    }

    fun inCooldown(): Boolean = System.currentTimeMillis() < cooldownUntil

    /** The user passed the slider by hand: Taobao is fine to ask again (still paced). */
    fun clearCooldown() {
        cooldownUntil = 0L
        lastVerifyUrl = null
    }

    fun startCooldown(verifyUrl: String?) {
        cooldownUntil = System.currentTimeMillis() + COOLDOWN_MS
        lastVerifyUrl = verifyUrl
    }

    /** Runs [block] alone, at least [MIN_GAP_MS] after the previous Taobao request, warming up first if needed. */
    suspend fun <T> paced(block: () -> T): T = lock.withLock {
        val wait = lastHitAt + MIN_GAP_MS - System.currentTimeMillis()
        if (wait > 0) delay(wait)
        if (System.currentTimeMillis() - warmedAt > WARM_MS) {
            runCatching { TaobaoApi.warmUp() }
            warmedAt = System.currentTimeMillis()
            delay(2_500)
        }
        try { block() } finally { lastHitAt = System.currentTimeMillis() }
    }

    /** Tells the user Taobao wants a human check; tapping opens the page in MollyHub to drag the slider by hand. */
    fun notifyVerify(context: Context, url: String?) {
        if (!app.mollyhub.remind.NotifAlerts.on(context, app.mollyhub.remind.NotifAlerts.TAOBAO)) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "淘寶驗證", NotificationManager.IMPORTANCE_DEFAULT))
        val i = Intent(context, TaobaoLoginActivity::class.java)
            .putExtra(TaobaoLoginActivity.EXTRA_VERIFY_URL, url ?: "https://main.m.taobao.com/")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(context, NOTIF_ID, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        nm.notify(NOTIF_ID, Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_hub)
            .setContentTitle("淘寶要人手驗證")
            .setContentText("點開親手拖一次滑塊；MollyHub 會停 30 分鐘不碰淘寶")
            .setContentIntent(pi).setAutoCancel(true).build())
    }
}
