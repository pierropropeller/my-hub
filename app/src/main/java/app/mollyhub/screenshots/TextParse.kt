package app.mollyhub.screenshots

import java.time.LocalDate
import java.time.LocalTime
import java.time.Month

/**
 * Plain-text helpers for 抓文字 (screens of apps that refuse screenshots): joining the lines read on each
 * screen of a scrolled page, and reading transactions (date · name · amount) out of them.
 * No Android classes here, so it can be unit-tested.
 */
object TextLines {
    /**
     * Joins the lines of several screens of one scrolled page. Lines every screen shares at the top (the app's
     * title bar) are kept once; lines every screen shares at the bottom (a bottom bar) are dropped. The rest is
     * joined where one screen's last lines show up again near the top of the next, so nothing is doubled.
     */
    fun join(screens: List<List<String>>): List<String> {
        val s = screens.filter { it.isNotEmpty() }
        if (s.isEmpty()) return emptyList()
        if (s.size == 1) return s[0]
        val head = commonPrefix(s)
        val foot = commonSuffix(s.map { it.drop(head) }).coerceAtMost(4)
        val bodies = s.map { it.subList(head, it.size - foot) }
        val out = ArrayList<String>(s[0].subList(0, head))
        out += bodies[0]
        var prevBody = bodies[0]
        for (b in bodies.drop(1)) {
            if (b == prevBody) continue // didn't move
            val skip = overlap(out, b)
            out += b.drop(skip)
            prevBody = b
        }
        return out
    }

    /** How many leading lines of [next] are already the tail of [acc] (0 when they don't line up). */
    fun overlap(acc: List<String>, next: List<String>): Int {
        var best = 0
        // The joined part may start a few lines down (a sticky date header, a half-cut row).
        for (start in 0..minOf(next.size - 1, 6)) {
            var k = minOf(acc.size, next.size - start)
            while (k > 0) {
                if (acc.subList(acc.size - k, acc.size) == next.subList(start, start + k)) break
                k--
            }
            val strong = k >= 2 || (k == 1 && next[start].length >= 8)
            if (strong && start + k > best) best = start + k
        }
        return best
    }

    private fun commonPrefix(s: List<List<String>>): Int {
        val min = s.minOf { it.size }
        var n = 0
        while (n < minOf(min - 1, 4) && s.all { it[n] == s[0][n] }) n++
        return n
    }

    private fun commonSuffix(s: List<List<String>>): Int {
        val min = s.minOf { it.size }
        var n = 0
        while (n < min - 1 && s.all { it[it.size - 1 - n] == s[0][s[0].size - 1 - n] }) n++
        return n
    }
}

/** One transaction read from screen text. [line] is the index of the line holding the amount. */
data class TextTxn(
    val line: Int,
    val name: String,
    val amount: Double,
    val currency: String,
    /** out or in */
    val direction: String,
    val date: LocalDate,
    val time: LocalTime?,
)

data class TextParseResult(val txns: List<TextTxn>, val unreadable: List<Int>) {
    val amountLines get() = txns.map { it.line }.toSet() + unreadable
}

object TextParse {
    private val AMOUNT = Regex("""(?<![\d.,])([+\-−–]?)\s*(HK\$|HKD|US\$|USD|RMB|CNY|JPY|¥|￥|\$)?\s*([+\-−–]?)\s*(\d{1,3}(?:,\d{3})+|\d+)\.(\d{2})(?![\d])(\s*(HKD|RMB|CNY|USD|JPY))?""")
    private val CN_DATE = Regex("""(?:(\d{4})\s*年\s*)?(\d{1,2})\s*月\s*(\d{1,2})\s*日""")
    private val ISO_DATE = Regex("""(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})""")
    private val DM_DATE = Regex("""(?<![\d/])(\d{1,2})/(\d{1,2})(?:/(\d{2,4}))?(?![\d/])""")
    private val EN_DATE = Regex("""(?i)\b(\d{1,2})\s+(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?(?:,?\s+(\d{4}))?""")
    private val EN_DATE2 = Regex("""(?i)\b(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?\s+(\d{1,2})(?:,?\s+(\d{4}))?""")
    private val TIME = Regex("""(?<!\d)([01]?\d|2[0-3]):([0-5]\d)(?::[0-5]\d)?(?!\d)""")
    private val TODAY = Regex("""今天|今日|(?i)\btoday\b""")
    private val YESTERDAY = Regex("""昨天|昨日|(?i)\byesterday\b""")
    private val INCOME = Regex("""收款|轉入|转入|退款|退回|入賬|入账|存入|收到|利息|回贈|回赠|(?i)received|refund|deposit|cashback|credit""")
    /** Totals and balances, not transactions. */
    private val NOT_TXN = Regex("""餘額|余额|結餘|结余|可用|總額|总额|合計|合计|總支出|總收入|本月|上限|限額|限额|積分|积分|(?i)balance|available|total|limit""")
    /** A payment word next to an amount makes a line without a nearby date still worth handing to 管家. */
    private val PAY_WORD = Regex("""付款|支付|轉賬|转账|扣賬|扣账|消費|消费|簽賬|签账|收款|退款|(?i)paid|payment|transfer|purchase""")
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    data class Amount(val value: Double, val currency: String, val sign: Int, val range: IntRange)

    fun amounts(line: String): List<Amount> = AMOUNT.findAll(line).mapNotNull { m ->
        val v = (m.groupValues[4].replace(",", "") + "." + m.groupValues[5]).toDoubleOrNull() ?: return@mapNotNull null
        val signTxt = m.groupValues[1].ifEmpty { m.groupValues[3] }
        val sign = when (signTxt) { "+" -> 1; "" -> 0; else -> -1 }
        val cur = when (m.groupValues[2].ifEmpty { m.groupValues[7] }.uppercase()) {
            "RMB", "CNY", "¥", "￥" -> "CNY"; "USD", "US$" -> "USD"; "JPY" -> "JPY"; else -> "HKD"
        }
        Amount(v, cur, sign, m.range)
    }.toList()

    /** The date written on [line], if any. A date later than [today] without a year is taken as last year's. */
    fun date(line: String, today: LocalDate): LocalDate? {
        fun mk(y: Int?, m: Int, d: Int): LocalDate? {
            val year = y?.let { if (it < 100) 2000 + it else it }
            val dd = runCatching { LocalDate.of(year ?: today.year, m, d) }.getOrNull() ?: return null
            return if (year == null && dd.isAfter(today)) dd.minusYears(1) else dd
        }
        if (TODAY.containsMatchIn(line)) return today
        if (YESTERDAY.containsMatchIn(line)) return today.minusDays(1)
        CN_DATE.find(line)?.let { m -> return mk(m.groupValues[1].toIntOrNull(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }
        ISO_DATE.find(line)?.let { m -> return mk(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }
        EN_DATE.find(line)?.let { m -> return mk(m.groupValues[3].toIntOrNull(), MONTHS.indexOf(m.groupValues[2].lowercase()) + 1, m.groupValues[1].toInt()) }
        EN_DATE2.find(line)?.let { m -> return mk(m.groupValues[3].toIntOrNull(), MONTHS.indexOf(m.groupValues[1].lowercase()) + 1, m.groupValues[2].toInt()) }
        // Hong Kong writes day/month.
        DM_DATE.find(line)?.let { m -> return mk(m.groupValues[3].toIntOrNull(), m.groupValues[2].toInt(), m.groupValues[1].toInt()) }
        return null
    }

    fun time(line: String): LocalTime? = TIME.find(line)?.let { LocalTime.of(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }

    private fun stripDateTime(s: String): String = listOf(CN_DATE, ISO_DATE, EN_DATE, EN_DATE2, DM_DATE, TIME, TODAY, YESTERDAY)
        .fold(s) { acc, r -> r.replace(acc, " ") }

    private fun cleanName(s: String): String = stripDateTime(s).replace(Regex("""[|｜·•]+"""), " ").replace(Regex("""\s+"""), " ").trim(' ', '-', '+', ':', '：')

    /**
     * Reads transactions. An amount (with 2 decimals) counts when a date sits on the same line, a line next to it,
     * or a date header above it. Balances and totals are left out. Amounts with no date anywhere above (promotions,
     * 「簽滿 HK$5,000 送 HK$200」) end up in [TextParseResult.unreadable] only when a payment word is next to them.
     */
    fun parse(lines: List<String>, today: LocalDate): TextParseResult {
        val dates = lines.map { date(it, today) }
        val hasAmount = lines.map { amounts(it).isNotEmpty() }
        fun dateLine(j: Int) = j in lines.indices && dates[j] != null && !hasAmount[j]
        // Some apps put the date under each row (PayMe), others above it as a header (banks). The first row
        // without its own date decides which side is looked at first.
        val firstBare = lines.indices.firstOrNull { hasAmount[it] && dates[it] == null }
        val below = firstBare != null && !dateLine(firstBare - 1) && dateLine(firstBare + 1)
        val txns = ArrayList<TextTxn>()
        val unreadable = ArrayList<Int>()
        var header: LocalDate? = null
        for ((i, line) in lines.withIndex()) {
            val am = amounts(line)
            if (am.isEmpty()) {
                // A line that is only a date (and time) is a header for the rows below it.
                if (dates[i] != null && cleanName(line).length <= 4) header = dates[i]
                continue
            }
            if (NOT_TXN.containsMatchIn(line)) continue
            val a = am.last()
            // Only the row's own side: in a header layout the date line under a row is the next group's header.
            val side = if (below) listOf(i + 1) else listOf(i - 1)
            val nearLine = if (dates[i] != null) i else side.firstOrNull { dateLine(it) }
            val d = nearLine?.let { dates[it] } ?: header
            if (d == null) { if (PAY_WORD.containsMatchIn(line) || am.any { it.sign != 0 }) unreadable += i; continue }
            var name = line
            for (o in am) name = name.replace(line.substring(o.range).trim(), " ")
            name = cleanName(name)
            if (name.isEmpty() && i > 0 && !hasAmount[i - 1] && dates[i - 1] == null) name = cleanName(lines[i - 1])
            if (name.isEmpty()) name = "（沒有名稱）"
            val t = time(line) ?: nearLine?.let { time(lines[it]) }
            val dir = when { a.sign > 0 -> "in"; a.sign < 0 -> "out"; INCOME.containsMatchIn(line) -> "in"; else -> "out" }
            txns += TextTxn(i, name, a.value, a.currency, dir, d, t)
        }
        return TextParseResult(txns, unreadable)
    }
}
