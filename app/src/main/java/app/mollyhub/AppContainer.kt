package app.mollyhub

import android.content.Context
import app.mollyhub.data.ConfigStore
import app.mollyhub.data.MollyDb
import app.mollyhub.data.NotificationRepository
import app.mollyhub.data.SettingsStore
import app.mollyhub.screenshots.ScreenshotRepository
import app.mollyhub.timeline.TimelineRepository

/** Hand-rolled dependency container; small enough that a DI framework isn't worth it yet. */
class AppContainer(context: Context) {
    val db = MollyDb.build(context)
    val settings = SettingsStore(context)
    val notifications = NotificationRepository(context, db, settings)
    val timeline = TimelineRepository(context, db, settings)
    val config = ConfigStore(context)
    val screenshots = ScreenshotRepository(context, db, config)
    val notionRestore = app.mollyhub.backup.NotionRestore(context, db, config)
    val notionNotifRestore = app.mollyhub.backup.NotionNotifRestore(context, db, config)
    val notionLedgerRestore = app.mollyhub.backup.NotionLedgerRestore(db, config)
    val x = app.mollyhub.x.XRepository(context, db)
    val xReplies = app.mollyhub.x.XReplies(context, db)
    val web = app.mollyhub.web.WebCaptures(context)
    val bili by lazy { app.mollyhub.bili.BiliRepository(context) }
    val claude by lazy { app.mollyhub.claude.ClaudeClient(context) }
    val grok by lazy { app.mollyhub.grok.GrokClient(context) }
    val claudeDays by lazy { app.mollyhub.claude.ClaudeDays(claude) }
    val backup = app.mollyhub.backup.BackupManager(context, this)
    val location = app.mollyhub.location.LocationRepository(context, db, settings)
    val quotes = app.mollyhub.quotes.QuoteTicker(context, settings, config)
    val stepsImport = app.mollyhub.location.StepsImport(context, db)
    val butler = app.mollyhub.butler.Butler(context)
    val takeover = app.mollyhub.takeover.TakeoverEngine(context, db, settings)
    val features = app.mollyhub.data.FeatureStore(context)
    val notion = app.mollyhub.notion.NotionSync(context, db, config, features)
    val ledger = app.mollyhub.ledger.LedgerRepository(context, db, features)
    val screenTexts = app.mollyhub.screenshots.ScreenTextRepository(context, db, ledger)
    val ticker = app.mollyhub.ledger.Ticker(context, features)
    val food = app.mollyhub.food.FoodRepository(context, db, config)
    val period = app.mollyhub.period.PeriodRepository(context, config)
    val checkins = app.mollyhub.checkin.CheckinRepository(context)
    val unreplied = app.mollyhub.unreplied.Unreplied(context, db, features, butler)
    val wishes = app.mollyhub.wish.WishRepository(context, db) { url ->
        val tool = app.mollyhub.taobao.TaobaoTools(context, web, { java.time.Instant.ofEpochMilli(it).toString() }) { _, _ -> org.json.JSONObject() }.tools.first()
        tool.handler(org.json.JSONObject().put("url", url).put("with_image", false)).content.optJSONObject(0)?.optString("text")
            ?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
    }
    val wishNotion = app.mollyhub.wish.WishNotion(context, wishes, config)
}
