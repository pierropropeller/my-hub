package app.mollyhub

import app.mollyhub.data.AutoClearConfig
import app.mollyhub.data.AutoClearRule
import app.mollyhub.ledger.LedgerException
import app.mollyhub.ledger.LedgerParse
import app.mollyhub.ledger.LedgerRuleEntity
import app.mollyhub.ledger.Ticker
import app.mollyhub.notifications.AutoClear
import app.mollyhub.screenshots.Stitch
import app.mollyhub.ui.timeline.TrackPainter
import app.mollyhub.ui.timeline.TrackPt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class LedgerFeaturesTest {
    private val mox = LedgerRuleEntity(
        name = "Mox 卡簽賬", packageName = "com.mox.app",
        pattern = "於\\s*(?<對手>.+?)\\s*使用\\s*Mox\\s*卡簽賬\\s*(?<幣種>[A-Z]{3})\\s*(?<金額>[\\d,.]+)",
        account = "Mox", exceptionsJson = LedgerException.listToJson(LedgerException.DEFAULTS),
    )

    @Test fun moxRuleReadsHkdSpend() {
        val x = LedgerParse.apply(mox, "你已於 7-Eleven 使用 Mox 卡簽賬 HKD 1,038.50") { false }
        assertNotNull(x); x!!
        assertEquals("7-Eleven", x.party)
        assertEquals("HKD", x.currency)
        assertEquals(1038.5, x.amount, 0.001)
        assertEquals("out", x.direction)
        assertFalse(x.pending); assertFalse(x.internal)
    }

    @Test fun foreignSpendIsPending() {
        val x = LedgerParse.apply(mox, "你已於 Google 使用 Mox 卡簽賬 ARS 29,900") { false }!!
        assertEquals("ARS", x.currency)
        assertTrue(x.pending)
    }

    @Test fun ownAccountIsInternal() {
        val x = LedgerParse.apply(mox, "你已於 ZA Bank 使用 Mox 卡簽賬 HKD 500") { it == "ZA Bank" }!!
        assertTrue(x.internal)
    }

    @Test fun badPatternReported() {
        assertNotNull(LedgerParse.compileError("(?<金額>[\\d"))
        assertNull(LedgerParse.compileError("(?<金額>[\\d.]+)"))
    }

    @Test fun paymentGuess() {
        assertTrue(LedgerParse.looksLikePayment("你收到 HK$350.00 轉賬"))
        assertFalse(LedgerParse.looksLikePayment("今晚 8 點有新優惠"))
    }

    @Test fun tickerParse() {
        val body = """{"chart":{"result":[{"meta":{"currency":"USD","regularMarketPrice":12.5,"shortName":"Anthropic"},
            "indicators":{"quote":[{"close":[10.0,null,11.0,11.5,12.0,12.2,12.5]}]}}],"error":null}}"""
        val q = Ticker.parse("ANT", body, 0)
        assertEquals(12.5, q.price, 0.0)
        assertEquals("Anthropic", q.name)
        assertEquals(6, q.closes.size)
        assertEquals((12.5 - 10.0) / 10.0, q.weekChange!!, 1e-9)
    }

    @Test fun autoClearNextSkipsWeekend() {
        val zone = ZoneId.of("Asia/Hong_Kong")
        val cfg = AutoClearConfig(rules = listOf(
            AutoClearRule("a", "12:30", (1..5).toSet(), AutoClearRule.SCOPE_APPS, apps = setOf("x")),
            AutoClearRule("b", "06:00", (1..7).toSet(), AutoClearRule.SCOPE_CHAT),
        ))
        // Friday 2026-12-04 13:00 → next is Saturday 06:00 (chat only).
        val (at, rules) = AutoClear.next(cfg, ZonedDateTime.of(2026, 12, 4, 13, 0, 0, 0, zone))!!
        assertEquals(ZonedDateTime.of(2026, 12, 5, 6, 0, 0, 0, zone), at)
        assertEquals(listOf("b"), rules.map { it.id })
        // Sunday 07:00 → Monday 06:00.
        val (mon, _) = AutoClear.next(cfg, ZonedDateTime.of(2026, 12, 6, 7, 0, 0, 0, zone))!!
        assertEquals(7, mon.dayOfMonth); assertEquals(6, mon.hour)
    }

    @Test fun chaikinKeepsEnds() {
        val pts = listOf(TrackPt(0f, 0f, 0f), TrackPt(10f, 0f, .5f), TrackPt(10f, 10f, 1f))
        val s = TrackPainter.chaikin(pts, 2)
        assertEquals(pts.first(), s.first()); assertEquals(pts.last(), s.last())
        assertTrue(s.size > pts.size)
        assertEquals(pts, TrackPainter.chaikin(pts, 0))
    }

    @Test fun fadeRunsCoverLineOnce() {
        val pts = (0..200).map { TrackPt(it.toFloat(), 0f, it / 200f) }
        val runs = TrackPainter.fadeRuns(pts, app.mollyhub.data.TrackStyle(fade = true))
        assertTrue(runs.size in 10..20)
        assertEquals(pts.first(), runs.first().second.first()); assertEquals(pts.last(), runs.last().second.last())
        assertTrue(runs.first().first < 80 && runs.last().first > 230)
        for (i in 1 until runs.size) assertEquals(runs[i - 1].second.last(), runs[i].second.first())
    }

    @Test fun appChipHoursOnlyFromTwoHours() {
        assertEquals("2 小時", app.mollyhub.ui.timeline.formatDurationChip(2 * 3_600_000L + 60_000))
        assertEquals("1 小時 59 分", app.mollyhub.ui.timeline.formatDurationChip(119 * 60_000L))
    }

    @Test fun inboxPiecesEndOnce() {
        // A stitched 4096 px piece of a 1080 px wide screen: two pieces, the second ending at the bottom, no repeated tail.
        val r = app.mollyhub.ledger.LedgerTools.pieceRanges(1080, 4096)
        assertEquals(2, r.size)
        assertEquals(0, r[0].first); assertEquals(4096, r.last().second)
        assertEquals(r.size, r.distinct().size)
        // Any height: covers everything, each range taller than a sliver.
        for (h in listOf(2900, 5000, 7777, 12000)) {
            val x = app.mollyhub.ledger.LedgerTools.pieceRanges(1080, h)
            assertEquals(h, x.last().second)
            assertTrue(x.all { it.second - it.first > 600 })
            for (i in 1 until x.size) assertTrue(x[i].first < x[i - 1].second)
        }
    }

    @Test fun ledgerBackupRoundTrips() {
        val e = app.mollyhub.ledger.LedgerEntryEntity(id = 3, at = 1000, name = "7-Eleven", amount = 12.5, category = "Snacks", account = "Mox",
            notificationId = 9, notionPageId = "p1", createdAt = 1, updatedAt = 2)
        assertEquals(e, app.mollyhub.ledger.LedgerBackup.entry(app.mollyhub.ledger.LedgerBackup.entry(e)))
        assertEquals(mox, app.mollyhub.ledger.LedgerBackup.rule(app.mollyhub.ledger.LedgerBackup.rule(mox)))
    }

    @Test fun notionRowReadsBack() {
        fun props(title: String, hkd: Double?) = org.json.JSONObject("""{
            "Name":{"type":"title","title":[{"plain_text":"$title"}]},
            "Date":{"type":"date","date":{"start":"2026-12-03"}},
            "HKD":{"type":"number","number":${hkd ?: "null"}},
            "RMB":{"type":"number","number":null},
            "Kind":{"type":"multi_select","multi_select":[{"name":"課金"}]},
            "Payment Method":{"type":"select","select":{"name":"Mox"}}}""")
        val zone = ZoneId.of("Asia/Hong_Kong")
        val spend = app.mollyhub.ledger.LedgerBackup.fromNotion("pg", props("Google 課金（ARS29,900 ≈）", 260.5), zone, 0)!!
        assertEquals("Google 課金", spend.name); assertEquals("ARS", spend.currency); assertEquals(29900.0, spend.amount, 0.0)
        assertEquals(260.5, spend.hkd!!, 0.0); assertEquals("out", spend.direction); assertEquals("課金", spend.category); assertEquals("Mox", spend.account)
        assertEquals(12, java.time.Instant.ofEpochMilli(spend.at).atZone(zone).hour)
        val income = app.mollyhub.ledger.LedgerBackup.fromNotion("pg2", props("Salary", -30000.0), zone, 0)!!
        assertEquals("in", income.direction); assertEquals(30000.0, income.amount, 0.0); assertEquals("HKD", income.currency)
        assertNull(app.mollyhub.ledger.LedgerBackup.fromNotion("pg3", props("x", null), zone, 0))
    }

    // ---- long screenshot stitching ----

    private val b = Stitch.BANDS

    /** A page row with some detail: varies along the row and from row to row. */
    private fun pageRow(r: Int) = IntArray(b) { i -> ((r * 31 + i * 17 + (r / 7) * 13) % 200) + 20 }

    /** Frame i of a scrolling page: fixed header/footer, content scrolled by [step] each time. */
    private fun frame(i: Int, h: Int, header: Int, footer: Int, step: Int): Pair<IntArray, IntArray> {
        val sig = IntArray(h * b); val src = IntArray(h) { -1 }
        for (y in 0 until h) {
            val row = when {
                y < header -> IntArray(b) { 240 }.also { it[y % b] = 10 }
                y >= h - footer -> IntArray(b) { 30 }.also { it[(y * 3) % b] = 220 }
                else -> pageRow(i * step + y - header).also { src[y] = i * step + y - header }
            }
            row.copyInto(sig, y * b)
        }
        return sig to src
    }

    @Test fun stitchesScrolledFrames() {
        val h = 400; val header = 30; val footer = 20; val step = 130
        val frames = (0 until 4).map { frame(it, h, header, footer, step) }
        val matches = (0 until 3).map { Stitch.match(frames[it].first, frames[it + 1].first, h) }
        matches.forEach { m -> assertNotNull(m); assertEquals(step, m!!.shift); assertEquals(header, m.header); assertEquals(footer, m.footer) }
        val groups = Stitch.plan(h, matches)
        assertEquals(1, groups.size)
        // Page rows come out in order, each once, from 0 to the end of the last frame.
        val rows = groups[0].flatMap { s -> (s.from until s.to).map { frames[s.frame].second[it] } }.filter { it >= 0 }
        assertEquals((0 until 3 * step + (h - header - footer)).toList(), rows)
        assertEquals(h + 3 * step, groups[0].sumOf { it.height })
        // Cut into pieces no taller than the limit, nothing lost.
        val pieces = Stitch.pieces(groups[0], 300)
        assertTrue(pieces.all { p -> p.sumOf { it.height } <= 300 })
        assertEquals(groups[0].sumOf { it.height }, pieces.sumOf { p -> p.sumOf { it.height } })
    }

    @Test fun unrelatedFramesDontMatch() {
        val h = 400
        val a = frame(0, h, 30, 20, 0).first
        val other = IntArray(h * b) { (it * 7919) % 251 }
        assertNull(Stitch.match(a, other, h))
        val groups = Stitch.plan(h, listOf(null))
        assertEquals(2, groups.size)
        assertEquals(h, groups[0].sumOf { it.height }); assertEquals(h, groups[1].sumOf { it.height })
    }
}
