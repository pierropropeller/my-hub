package app.mollyhub.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.mollyhub.MollyHubApp
import app.mollyhub.data.AutoClearConfig
import app.mollyhub.data.AutoClearRule
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** 定時清除: at the user's times, dismiss notifications of the chosen apps from the shade. Records stay. */
object AutoClear {
    private const val REQ = 41

    /** Next moment any enabled rule fires, with the rules due then. */
    fun next(cfg: AutoClearConfig, now: ZonedDateTime): Pair<ZonedDateTime, List<AutoClearRule>>? {
        val hits = cfg.rules.filter { it.enabled && !it.isWifi && it.days.isNotEmpty() }.mapNotNull { r ->
            val t = runCatching { LocalTime.parse(r.time) }.getOrNull() ?: return@mapNotNull null
            (0..7).asSequence().map { now.toLocalDate().plusDays(it.toLong()).atTime(t).atZone(now.zone) }
                .firstOrNull { it.isAfter(now) && it.dayOfWeek.value in r.days }?.let { it to r }
        }
        val first = hits.minByOrNull { it.first } ?: return null
        return first.first to hits.filter { it.first == first.first }.map { it.second }
    }

    suspend fun schedule(context: Context) {
        val app = context.applicationContext as MollyHubApp
        val cfg = app.container.features.autoClearNow()
        WifiLeave.schedule(context, cfg)
        val am = context.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(context, REQ, Intent(context, AutoClearReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        am.cancel(pi)
        val (at, _) = next(cfg, ZonedDateTime.now(ZoneId.systemDefault())) ?: return
        val ms = at.toInstant().toEpochMilli()
        if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
    }

    /** Packages a rule covers, given the user's chat apps. */
    suspend fun matcher(context: Context, rule: AutoClearRule, cfg: AutoClearConfig): (String) -> Boolean = when (rule.scope) {
        AutoClearRule.SCOPE_ALL -> { _ -> true }
        AutoClearRule.SCOPE_CHAT -> chatApps(context).let { chat -> { p: String -> p in chat } }
        else -> { p -> p in rule.apps }
    }

    /** Turns old 聊天類 times into their own app lists (the chat apps of today), once. */
    suspend fun migrate(context: Context) {
        val c = (context.applicationContext as MollyHubApp).container
        if (c.features.autoClearNow().rules.none { it.scope == AutoClearRule.SCOPE_CHAT }) return
        val chat = chatApps(context)
        c.features.updateAutoClear { cfg ->
            cfg.copy(rules = cfg.rules.map { if (it.scope == AutoClearRule.SCOPE_CHAT) it.copy(scope = AutoClearRule.SCOPE_APPS, apps = chat) else it })
        }
    }

    /** Apps in the 聊天 notification category (or moved there by hand). */
    suspend fun chatApps(context: Context): Set<String> {
        val c = (context.applicationContext as MollyHubApp).container
        val chat = c.db.categories().all().firstOrNull { it.systemKey == "chat" }?.id ?: return emptySet()
        return c.db.apps().all().filter { (it.manualCategoryId ?: it.autoCategoryId) == chat }.map { it.packageName }.toSet()
    }

    /** Runs the rules due now (within a minute). */
    suspend fun runDue(context: Context) {
        val c = (context.applicationContext as MollyHubApp).container
        runCatching { migrate(context) }
        val cfg = c.features.autoClearNow()
        val now = ZonedDateTime.now(ZoneId.systemDefault())
        val due = cfg.rules.filter { r ->
            r.enabled && !r.isWifi && now.dayOfWeek.value in r.days && runCatching {
                val t = LocalDate.now(now.zone).atTime(LocalTime.parse(r.time)).atZone(now.zone)
                kotlin.math.abs(java.time.Duration.between(t, now).toMinutes()) <= 1
            }.getOrDefault(false)
        }
        val svc = NotificationLogService.instance ?: return
        val olderThan = System.currentTimeMillis() - if (cfg.keepRecent) AutoClearConfig.KEEP_RECENT_MS else 0
        due.forEach { r ->
            val n = svc.clearFor(matcher(context, r, cfg), olderThan)
            Log.i("MollyHub", "auto clear ${r.time}: $n")
        }
    }
}

class AutoClearReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as MollyHubApp
        val pending = goAsync()
        app.appScope.launch {
            try {
                runCatching { AutoClear.runDue(context) }
                AutoClear.schedule(context)
            } finally { pending.finish() }
        }
    }
}
