package app.mollyhub.mcp

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.BatteryManager
import android.util.Base64
import app.mollyhub.AppContainer
import app.mollyhub.notifications.NotificationDedupe
import app.mollyhub.ui.common.Permissions
import app.mollyhub.x.XTools
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class ToolResult(val content: JSONArray, val structured: JSONObject? = null, val isError: Boolean = false) {
    companion object {
        fun text(s: String) = ToolResult(JSONArray().put(JSONObject().put("type", "text").put("text", s)))
        fun json(o: JSONObject) = ToolResult(JSONArray().put(JSONObject().put("type", "text").put("text", o.toString())), o)
        fun error(s: String) = ToolResult(JSONArray().put(JSONObject().put("type", "text").put("text", s)), isError = true)
    }
}

class Tool(
    val name: String,
    val title: String,
    val description: String,
    val inputSchema: JSONObject,
    val handler: suspend (JSONObject) -> ToolResult,
)

/** All MCP tools. Read-only, except that x_tweet_fetch saves tweets, bili_video_save saves Bilibili videos, butler_send messages the user's bots, the takeover_* rule tools edit 通知託管 rules, the ledger_* tools write the 流水賬 and chats_mark marks chats as dealt with and claude_chats_rename renames 老大's claude.ai chats. */
class McpTools(private val context: Context, private val c: AppContainer, private val startedAt: Long) {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private fun t(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).format(fmt)

    /** Accepts "2026-11-21", "2026-11-21 08:30", ISO-8601 with offset, or epoch ms. */
    private fun parseTime(v: String?, default: Long): Long {
        if (v.isNullOrBlank()) return default
        v.toLongOrNull()?.let { return it }
        runCatching { return OffsetDateTime.parse(v).toInstant().toEpochMilli() }
        runCatching { return LocalDateTime.parse(v.replace(' ', 'T')).atZone(zone).toInstant().toEpochMilli() }
        runCatching { return LocalDate.parse(v).atStartOfDay(zone).toInstant().toEpochMilli() }
        throw IllegalArgumentException("看不懂的時間：$v（用 2026-11-21、2026-11-21 08:30 或 ISO-8601）")
    }

    private fun dayRange(date: String?): Pair<Long, Long> {
        val d = if (date.isNullOrBlank()) LocalDate.now(zone) else LocalDate.parse(date)
        return d.atStartOfDay(zone).toInstant().toEpochMilli() to d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    private fun locationJson(l: app.mollyhub.location.DayLocation): Any {
        if (!l.hasAnything && !l.settings.enabled && !l.settings.steps) return JSONObject.NULL
        val d = l.day
        return JSONObject()
            .put("recording", JSONObject().put("location", l.settings.enabled).put("steps", l.settings.steps))
            .put("steps_total", d.totalSteps)
            .put("steps_by_hour", JSONArray().apply { d.stepsByHour.forEach { put(it) } })
            .put("distance_km", Math.round(d.distanceM / 10.0) / 100.0)
            .put("places", JSONArray().apply {
                l.stays.forEachIndexed { i, s ->
                    put(JSONObject().put("name", s.name).put("from", t(s.stay.start)).put("to", t(s.stay.end))
                        .put("minutes", (s.stay.end - s.stay.start) / 60_000)
                        .put("named_by", when { s.place == null -> "address"; s.place.auto -> "guess"; else -> "user" })
                        .apply { if (l.stillThere && i == l.stays.lastIndex) put("still_there", true) })
                }
            })
            .put("moves", JSONArray().apply {
                d.moves.forEach { m ->
                    put(JSONObject().put("from", t(m.start)).put("to", t(m.end)).put("mode", m.mode)
                        .put("distance_km", Math.round(m.distanceM / 10.0) / 100.0).put("steps", m.steps))
                }
            })
            .put("mock_location", JSONArray().apply {
                d.mocks.forEachIndexed { i, m ->
                    put(JSONObject().put("from", t(m.start)).put("to", t(m.end)).put("kind", if (m.suspicious) "teleport" else "mock")
                        .put("fake_place", l.mockAddresses.getOrNull(i) ?: JSONObject.NULL)
                        .put("km_from_real", m.fromRealM?.let { Math.round(it / 100.0) / 10.0 } ?: JSONObject.NULL))
                }
            })
    }

    private fun schema(vararg props: Pair<String, JSONObject>, required: List<String> = emptyList()) =
        JSONObject().put("type", "object").put("properties", JSONObject().apply { props.forEach { (k, v) -> put(k, v) } })
            .put("required", JSONArray(required)).put("additionalProperties", false)

    private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun int(desc: String) = JSONObject().put("type", "integer").put("description", desc)
    private fun bool(desc: String) = JSONObject().put("type", "boolean").put("description", desc)

    private val sinceP = "since" to str("開始時間（含）。例：2026-11-21 或 2026-11-21 08:00。預設：24 小時前")
    private val untilP = "until" to str("結束時間（不含）。預設：現在")

    val tools: List<Tool> = listOf(
        Tool("hub_ping", "Hub Ping", "Liveness check: when the MollyHub server started, uptime, and the phone's current time and time zone.", schema()) {
            val now = System.currentTimeMillis()
            ToolResult.json(JSONObject().put("server_started_at", t(startedAt)).put("uptime_seconds", (now - startedAt) / 1000)
                .put("now", t(now)).put("time_zone", zone.id))
        },

        Tool("hub_status", "Hub Status",
            "What MollyHub can see right now: granted permissions, record counts, latest notification time, battery, and MollyHub downtime gaps in the last 7 days. Call this first when something seems missing.",
            schema()) {
            val now = System.currentTimeMillis()
            val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
            val gaps = c.db.timeline().gaps(now - 7 * 86_400_000L, now)
            val shot = c.config.screenshotsNow()
            ToolResult.json(JSONObject()
                .put("now", t(now)).put("time_zone", zone.id)
                .put("permissions", JSONObject()
                    .put("notification_access", Permissions.notificationAccessGranted(context))
                    .put("usage_access", Permissions.usageAccessGranted(context))
                    .put("screenshot_accessibility_service", Permissions.screenshotServiceEnabled(context))
                    .put("location", app.mollyhub.location.TrackerService.hasLocation(context))
                    .put("location_always", app.mollyhub.location.TrackerService.hasBackgroundLocation(context))
                    .put("activity_recognition_steps", app.mollyhub.location.TrackerService.hasActivity(context)))
                .put("app_version", runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: JSONObject.NULL)
                .put("location_recording", c.settings.locationNow().let { JSONObject().put("location", it.enabled).put("steps", it.steps).put("interval_minutes", it.intervalMin) })
                .put("tracker", JSONObject().put("gear", app.mollyhub.location.TrackerService.gear())
                    .put("last_fix_at", app.mollyhub.location.TrackerService.lastFixAt().takeIf { it > 0 }?.let(::t) ?: JSONObject.NULL)
                    .put("battery_unrestricted", context.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName))
                    .put("power_save", context.getSystemService(android.os.PowerManager::class.java).isPowerSaveMode)
                    .put("recent_events", JSONArray(app.mollyhub.location.TrackerService.recentEvents())))
                .put("location_points_stored", c.db.location().pointCount())
                .put("notifications_stored", c.db.notifications().count())
                .put("latest_notification_at", c.db.notifications().lastPostedAt()?.let(::t) ?: JSONObject.NULL)
                .put("screenshots_stored", c.db.screenshots().count())
                .put("tweets_saved", c.db.x().tweetCount())
                .put("shares_saved", c.db.x().shareCount())
                .put("x_logged_in", app.mollyhub.x.XWebSession.loggedIn())
                .put("x_replies_saved", c.db.xReplies().total())
                .put("screenshot_rules", JSONObject().put("enabled", shot.enabled).put("on_open_apps", JSONArray(shot.onOpenApps.toList()))
                    .put("interval_minutes", shot.intervalMinutes).put("daily_times", JSONArray(shot.dailyTimes.toList())).put("ocr", shot.ocrEnabled))
                .put("battery_percent", if (level >= 0) level * 100 / scale else JSONObject.NULL).put("charging", plugged)
                .put("gaps_last_7_days", JSONArray().apply {
                    gaps.forEach { put(JSONObject().put("from", t(it.startAt)).put("to", t(it.endAt)).put("reason", it.reason)) }
                }))
        },

        Tool("notifications_search", "Search notifications",
            "Notifications MollyHub recorded (it can't see ones from before it was installed or while it was stopped — see hub_status gaps). " +
                "Chat apps store only the new messages of each post. Newest first.",
            schema(sinceP, untilP,
                "app" to str("App 名稱或套件名，例如 WhatsApp 或 com.whatsapp"),
                "category" to str("分類名稱，例如 聊天、帳單與金融"),
                "text" to str("在標題／內文中搜尋的文字"),
                "route" to str("通知託管去向：native（原生放行）、reposted（MollyHub 代發）、junk（垃圾，只存不顯示）、pending（規則未命中的待定）。Day end 拿垃圾就用 junk"),
                "takeover_channel" to str("代發分類的 key 或名稱，例如 pay 或 收付款（只對 reposted 有意義）"),
                "limit" to int("最多幾筆，預設 50，上限 500"))) { a ->
            val now = System.currentTimeMillis()
            val from = parseTime(a.optString("since"), now - 86_400_000L)
            val to = parseTime(a.optString("until"), now + 1)
            val cats = c.db.categories().all()
            val catName = cats.associate { it.id to it.name }
            val catId = a.optString("category").takeIf { it.isNotBlank() }?.let { n ->
                cats.firstOrNull { it.name == n }?.id ?: return@Tool ToolResult.error("沒有這個分類：$n。可用：${cats.joinToString("、") { it.name }}")
            }
            val app = a.optString("app").takeIf { it.isNotBlank() }
            val text = a.optString("text").takeIf { it.isNotBlank() }?.let { "%$it%" }
            val route = a.optString("route").takeIf { it.isNotBlank() }?.also { r ->
                if (r !in listOf("native", "reposted", "junk", "pending")) return@Tool ToolResult.error("route 只可以是 native、reposted、junk、pending")
            }
            val tChannels = c.db.takeover().channels()
            val channel = a.optString("takeover_channel").takeIf { it.isNotBlank() }?.let { n ->
                tChannels.firstOrNull { it.key == n || it.name == n }?.key
                    ?: return@Tool ToolResult.error("沒有這個代發分類：$n。可用：${tChannels.joinToString("、") { "${it.name}(${it.key})" }}")
            }
            val chName = tChannels.associate { it.key to it.name }
            val rows = c.db.notifications().search(from, to, app, catId, text, a.optInt("limit", 50).coerceIn(1, 500), route, channel)
            ToolResult.json(JSONObject().put("count", rows.size).put("notifications", JSONArray().apply {
                rows.forEach { n ->
                    put(JSONObject().put("id", n.id).put("time", t(n.postedAt)).put("app", n.appLabel).put("package", n.packageName)
                        .put("category", catName[n.categoryId] ?: JSONObject.NULL)
                        .apply {
                            n.route?.let { put("route", it) }
                            n.takeoverChannel?.let { put("takeover_channel", chName[it] ?: it) }
                        }
                        .put("title", n.conversationTitle ?: n.title ?: JSONObject.NULL)
                        .put("text", n.bigText ?: n.text ?: JSONObject.NULL)
                        .apply {
                            val msgs = NotificationDedupe.fromJson(n.messagesJson)
                            if (msgs.isNotEmpty()) put("messages", JSONArray().apply {
                                msgs.forEach { m -> put(JSONObject().put("sender", m.sender ?: "我").put("text", m.text).put("time", t(m.time))) }
                            })
                            if (n.isGroupConversation) put("group_chat", true)
                        })
                }
            }))
        },

        Tool("notification_categories", "Notification categories", "The notification categories and which apps are in each.", schema()) {
            val cats = c.db.categories().all()
            val apps = c.db.apps().all()
            ToolResult.json(JSONObject().put("categories", JSONArray().apply {
                cats.forEach { cat ->
                    put(JSONObject().put("name", cat.name).put("sync_to_notion", cat.syncToNotion).put("apps", JSONArray(
                        apps.filter { (it.manualCategoryId ?: it.autoCategoryId) == cat.id }.map { it.label })))
                }
            }))
        },

        Tool("timeline_day", "Timeline for a day",
            "One day as MollyHub recorded it: screen time, unlock count, per-app totals, every foreground session, lock/unlock events, MollyHub downtime gaps, and (when location/steps recording is on) `location`: steps (total and per hour, from the phone's step sensor), distance, places stayed 10+ min (name = the user's name for it, else street address), moves between them (walk/vehicle) and fake-GPS stretches (left out of everything else). For today, the app in front right now is included as a session with ongoing=true (until now), and counts toward the totals.",
            schema("date" to str("日期 YYYY-MM-DD，預設今天"))) { a ->
            c.timeline.sync(force = true)
            val (from, to) = dayRange(a.optString("date"))
            val nowMs = System.currentTimeMillis()
            val live = c.timeline.ongoing?.takeIf { it.startAt < to && nowMs > from }?.copy(endAt = nowMs)
            // One row per app and start second, in case an old sync stored the same session twice.
            val sessions = (c.db.timeline().sessions(from, to).distinctBy { it.packageName to it.startAt / 1000 } + listOfNotNull(live))
                .sortedBy { it.startAt }
            val events = c.db.timeline().events(from, to)
            fun clip(s: app.mollyhub.timeline.AppSessionEntity) = (minOf(s.endAt, to) - maxOf(s.startAt, from)).coerceAtLeast(0)
            val totals = sessions.groupBy { it.label }.mapValues { (_, l) -> l.sumOf(::clip) }.entries.sortedByDescending { it.value }
            ToolResult.json(JSONObject()
                .put("date", Instant.ofEpochMilli(from).atZone(zone).toLocalDate().toString())
                .put("screen_time_minutes", totals.sumOf { it.value } / 60_000)
                .put("unlocks", events.count { it.type == "unlock" })
                .put("per_app_minutes", JSONObject().apply { totals.forEach { (k, v) -> put(k, v / 60_000.0) } })
                .put("sessions", JSONArray().apply {
                    sessions.forEach { put(JSONObject().put("app", it.label).put("package", it.packageName).put("from", t(it.startAt)).put("to", t(it.endAt)).put("seconds", (it.endAt - it.startAt) / 1000).apply { if (it === live) put("ongoing", true) }) }
                })
                .put("device_events", JSONArray().apply { events.forEach { put(JSONObject().put("time", t(it.at)).put("type", it.type)) } })
                .put("gaps", JSONArray().apply {
                    c.db.timeline().gaps(from, to).forEach { put(JSONObject().put("from", t(it.startAt)).put("to", t(it.endAt)).put("reason", it.reason)) }
                })
                .put("location", locationJson(c.location.day(from, to))))
        },

        Tool("location_track", "Location track for a day",
            "The day's GPS track as [time, lat, lng] points (thinned to max_points), plus the places stayed. Fake-GPS (mock location) fixes are left out unless include_mock=true, and then flagged. Use for questions like 'where did I go today' or 'what route did I walk'.",
            schema("date" to str("日期 YYYY-MM-DD，預設今天"), "max_points" to int("最多幾點，預設 300，上限 3000"), "include_mock" to bool("連模擬定位一起回傳（會標 mock），預設否"))) { a ->
            val (from, to) = dayRange(a.optString("date"))
            val max = a.optInt("max_points", 300).coerceIn(2, 3000)
            val loc = c.location.day(from, to)
            val real = app.mollyhub.location.DayAnalysis.thin(loc.day.realPoints, max)
            ToolResult.json(JSONObject()
                .put("date", Instant.ofEpochMilli(from).atZone(zone).toLocalDate().toString())
                .put("points", JSONArray().apply { real.forEach { put(JSONArray().put(t(it.at)).put(it.lat).put(it.lng)) } })
                .put("total_fixes", loc.day.realPoints.size)
                .put("places", JSONArray().apply {
                    loc.stays.forEach { put(JSONObject().put("name", it.name).put("from", t(it.stay.start)).put("to", t(it.stay.end)).put("lat", it.stay.lat).put("lng", it.stay.lng)) }
                })
                .apply {
                    if (a.optBoolean("include_mock")) put("mock_points", JSONArray().apply {
                        loc.day.mockSegments.flatten().let { app.mollyhub.location.DayAnalysis.thin(it, max) }
                            .forEach { put(JSONArray().put(t(it.at)).put(it.lat).put(it.lng).put("mock")) }
                    })
                })
        },

        Tool("usage_stats_system", "System usage totals",
            "Android's own per-app foreground totals (the numbers behind Digital Wellbeing) for a day, straight from UsageStatsManager. Use to cross-check timeline_day.",
            schema("date" to str("日期 YYYY-MM-DD，預設今天"))) { a ->
            val (from, to) = dayRange(a.optString("date"))
            val usm = context.getSystemService(UsageStatsManager::class.java)
            val stats = usm.queryAndAggregateUsageStats(from, to)
            val pm = context.packageManager
            val rows = stats.values.filter { it.totalTimeVisible > 0 }.sortedByDescending { it.totalTimeVisible }
            ToolResult.json(JSONObject().put("note", "Aggregated from system buckets, which may not align exactly with local midnight.")
                .put("apps", JSONArray().apply {
                    rows.forEach { s ->
                        val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(s.packageName, 0)).toString() }.getOrDefault(s.packageName)
                        put(JSONObject().put("app", label).put("package", s.packageName)
                            .put("visible_minutes", s.totalTimeVisible / 60_000.0)
                            .put("foreground_minutes", s.totalTimeInForeground / 60_000.0)
                            .put("last_used", if (s.lastTimeUsed > 0) t(s.lastTimeUsed) else JSONObject.NULL))
                    }
                }))
        },

        Tool("usage_events_raw", "Raw usage events",
            "Raw UsageStatsManager events, one per line as 'time,type,package,class'. Types: 1 resumed, 2 paused, 23 stopped, 15 screen on, 16 screen off, 17 lock shown, 18 lock hidden (unlock), 26 shutdown, 27 startup. For debugging the timeline.",
            schema(sinceP, untilP,
                "package" to str("只看這個套件（可省略）"),
                "types" to str("只看這些事件類型，逗號分隔，例如 15,16,17,18（可省略）"),
                "limit" to int("最多幾行，預設 3000，上限 20000"))) { a ->
            val now = System.currentTimeMillis()
            val from = parseTime(a.optString("since"), now - 86_400_000L)
            val to = parseTime(a.optString("until"), now)
            val pkg = a.optString("package").takeIf { it.isNotBlank() }
            val types = a.optString("types").split(',').mapNotNull { it.trim().toIntOrNull() }.toSet()
            val limit = a.optInt("limit", 3000).coerceIn(1, 20_000)
            val usm = context.getSystemService(UsageStatsManager::class.java)
            val it = usm.queryEvents(from, to)
            val e = UsageEvents.Event()
            val sb = StringBuilder("time,type,package,class\n")
            var n = 0; var total = 0
            while (it.hasNextEvent()) {
                it.getNextEvent(e)
                if (pkg != null && e.packageName != pkg) continue
                if (types.isNotEmpty() && e.eventType !in types) continue
                total++
                if (n >= limit) continue
                sb.append(t(e.timeStamp)).append('.').append("%03d".format(e.timeStamp % 1000)).append(',')
                    .append(e.eventType).append(',').append(e.packageName ?: "").append(',').append(e.className ?: "").append('\n')
                n++
            }
            if (total > n) sb.append("… truncated: $total events matched, $n shown\n")
            ToolResult.text(sb.toString())
        },

        Tool("screenshots_list", "List screenshots",
            "Screenshots MollyHub took, newest first, with on-device OCR text and the screen's own text (accessibility tree) when available. Shots taken when an app opened come in a short burst; opened_offset_s says how many seconds after opening each was taken (the earliest ones show the feed before the app refreshed it). Read the text first; fetch the image with screenshot_get only when needed.",
            schema(sinceP, untilP, "app" to str("App 名稱或套件名"), "text" to str("只要畫面文字或 OCR 包含這段字的截圖（可省略）"), "limit" to int("最多幾張，預設 30，上限 200"))) { a ->
            val now = System.currentTimeMillis()
            val from = parseTime(a.optString("since"), now - 86_400_000L)
            val to = parseTime(a.optString("until"), now + 1)
            val app = a.optString("app").takeIf { it.isNotBlank() }
            val q = a.optString("text").takeIf { it.isNotBlank() }
            val rows = c.db.screenshots().range(from, to, 2000)
                .filter { app == null || it.packageName == app || it.appLabel?.contains(app, true) == true }
                .filter { s -> q == null || s.ocrText?.contains(q, true) == true || s.screenText?.contains(q, true) == true }
                .take(a.optInt("limit", 30).coerceIn(1, 200))
            ToolResult.json(JSONObject().put("count", rows.size).put("screenshots", JSONArray().apply {
                rows.forEach { s ->
                    put(JSONObject().put("id", s.id).put("time", t(s.takenAt)).put("app", s.appLabel ?: JSONObject.NULL)
                        .put("trigger", s.trigger).put("on_phone", s.path != null).put("ocr_text", s.ocrText ?: JSONObject.NULL)
                        .put("screen_text", s.screenText ?: JSONObject.NULL)
                        .put("opened_offset_s", s.openedAt?.let { o -> (s.takenAt - o) / 1000.0 } ?: JSONObject.NULL))
                }
            }))
        },

        Tool("screen_texts_list", "List screen text captures",
            "Text read from apps that refuse screenshots (bank / wallet apps with FLAG_SECURE), 截圖 › 文字. Newest first; each item gives " +
                "a preview, how many ledger entries the phone booked from it and whether it went to the 截圖收件匣. Full text with screen_text_get.",
            schema(sinceP, untilP, "app" to str("App 名稱或套件名"), "text" to str("只要包含這段字的（可省略）"), "limit" to int("最多幾條，預設 30，上限 200"))) { a ->
            val now = System.currentTimeMillis()
            val from = parseTime(a.optString("since"), now - 86_400_000L)
            val to = parseTime(a.optString("until"), now + 1)
            val app = a.optString("app").takeIf { it.isNotBlank() }
            val q = a.optString("text").takeIf { it.isNotBlank() }
            val rows = c.screenTexts.dao.range(from, to, 2000)
                .filter { app == null || it.packageName == app || it.appLabel?.contains(app, true) == true }
                .filter { q == null || it.text.contains(q, true) }
                .take(a.optInt("limit", 30).coerceIn(1, 200))
            ToolResult.json(JSONObject().put("count", rows.size).put("texts", JSONArray().apply {
                rows.forEach { s ->
                    put(JSONObject().put("id", s.id).put("time", t(s.takenAt)).put("app", s.appLabel ?: s.packageName ?: JSONObject.NULL)
                        .put("trigger", s.trigger).put("lines", s.lineCount).put("screens", s.screens).put("booked", s.booked)
                        .put("inbox_id", s.inboxId ?: JSONObject.NULL).put("preview", s.lines.take(6).joinToString("\n")))
                }
            }))
        },

        Tool("screen_text_get", "Get a screen text capture", "The full text of one capture from screen_texts_list, top to bottom.",
            schema("id" to int("文字記錄 id"), required = listOf("id"))) { a ->
            val s = c.screenTexts.dao.get(a.getLong("id")) ?: return@Tool ToolResult.error("沒有這條文字記錄")
            ToolResult.text("${t(s.takenAt)} · ${s.appLabel ?: "?"} · ${s.trigger} · ${s.screens} 屏 · 已記 ${s.booked} 筆\n\n${s.text}")
        },

        Tool("screenshot_get", "Get a screenshot", "One screenshot as an image (downscaled), plus its OCR text.",
            schema("id" to int("截圖 id（從 screenshots_list 取得）"), "max_side" to int("長邊像素上限，預設 1000"), required = listOf("id"))) { a ->
            val s = c.db.screenshots().get(a.getLong("id")) ?: return@Tool ToolResult.error("沒有這張截圖")
            val path = s.path ?: return@Tool ToolResult.error("這張截圖已從手機刪除（可能還在 Notion）")
            val bmp = BitmapFactory.decodeFile(path) ?: return@Tool ToolResult.error("讀不到圖片檔")
            val max = a.optInt("max_side", 1000).coerceIn(256, 2400)
            val scale = minOf(1f, max.toFloat() / maxOf(bmp.width, bmp.height))
            val out = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
            // Keep the reply small: large bodies came back as 502 through the tunnel.
            var quality = 80
            var bytes: ByteArray
            do {
                bytes = ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
                quality -= 15
            } while (bytes.size > 250_000 && quality >= 35)
            val content = JSONArray()
                .put(JSONObject().put("type", "text").put("text", "${t(s.takenAt)} · ${s.appLabel ?: "?"} · ${s.trigger}" + (s.ocrText?.let { "\n\nOCR:\n$it" } ?: "")))
                .put(JSONObject().put("type", "image").put("mimeType", "image/jpeg").put("data", Base64.encodeToString(bytes, Base64.NO_WRAP)))
            ToolResult(content)
        },
    ) + XTools(context, c, ::parseTime) { p, r -> schema(*p, required = r) }.tools +
        app.mollyhub.takeover.TakeoverTools(c, ::parseTime, ::t) { p, r -> schema(*p, required = r) }.tools +
        app.mollyhub.web.WebTools(c.web, ::t) { p, r -> schema(*p, required = r) }.tools +
        app.mollyhub.butler.ButlerTools(c.butler, ::t) { p, r -> schema(*p, required = r) }.tools +
        app.mollyhub.taobao.TaobaoTools(context, c.web, ::t) { p, r -> schema(*p, required = r) }.tools +
        app.mollyhub.bili.BiliTools(c.bili, ::t) { p, r -> schema(*p, required = r) }.tools +
        app.mollyhub.ledger.LedgerTools(c, ::parseTime, ::t) { p, r -> schema(*p, required = r) }.tools +
        app.mollyhub.food.FoodTools(c) { p, r -> schema(*p, required = r) }.tools +
        app.mollyhub.period.PeriodTools(c) { p, r -> schema(*p, required = r) }.tools +
        app.mollyhub.checkin.CheckinTools(context, c.checkins, ::t) { p, r -> schema(*p, required = r) }.tools +
        app.mollyhub.unreplied.UnrepliedTools(c.unreplied, ::parseTime, ::t) { p, r -> schema(*p, required = r) }.tools +
        app.mollyhub.wish.WishTools(c.wishes, ::t) { p, r -> schema(*p, required = r) }.tools +
        app.mollyhub.claude.ClaudeTools(c.claude) { p, r -> schema(*p, required = r) }.tools +
        app.mollyhub.grok.GrokTools(c.grok) { p, r -> schema(*p, required = r) }.tools +
        app.mollyhub.usage.UsageTools(context) { p, r -> schema(*p, required = r) }.tools
}
