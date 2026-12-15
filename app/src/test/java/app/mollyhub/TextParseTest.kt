package app.mollyhub

import app.mollyhub.screenshots.TextLines
import app.mollyhub.screenshots.TextParse
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextParseTest {
    private val today = LocalDate.of(2026, 12, 15)

    @Test fun dateBelowRows() {
        val r = TextParse.parse(listOf(
            "PayMe", "交易紀錄",
            "Coffee Shop  -HK$45.00", "14 Dec  13:02",
            "陳大文  +HK$200.00", "13 Dec  09:15",
            "可用餘額  HK$1,234.50",
        ), today)
        assertEquals(2, r.txns.size)
        val (a, b) = r.txns
        assertEquals("Coffee Shop", a.name); assertEquals(45.0, a.amount, 0.001); assertEquals("out", a.direction)
        assertEquals(LocalDate.of(2026, 12, 14), a.date); assertEquals(LocalTime.of(13, 2), a.time)
        assertEquals("陳大文", b.name); assertEquals("in", b.direction); assertEquals(LocalDate.of(2026, 12, 13), b.date)
        assertTrue(r.unreadable.isEmpty())
    }

    @Test fun dateHeaders() {
        val r = TextParse.parse(listOf(
            "12月14日 星期日",
            "八達通自動增值  HKD 500.00",
            "超市  HKD 1,088.50",
            "12月13日",
            "退款 XX店  HKD 30.00",
        ), today)
        assertEquals(listOf("八達通自動增值", "超市", "退款 XX店"), r.txns.map { it.name })
        assertEquals(listOf(14, 14, 13), r.txns.map { it.date.dayOfMonth })
        assertEquals(1088.5, r.txns[1].amount, 0.001)
        assertEquals("in", r.txns[2].direction)
    }

    @Test fun promosWithoutDateAreNotTransactions() {
        val r = TextParse.parse(listOf("信用卡優惠", "簽滿 HK$5,000.00 送 HK$200.00", "立即登記"), today)
        assertTrue(r.txns.isEmpty()); assertTrue(r.unreadable.isEmpty())
    }

    @Test fun paymentWithoutDateGoesToButler() {
        val r = TextParse.parse(listOf("轉賬給 陳大文  HK$300.00"), today)
        assertTrue(r.txns.isEmpty()); assertEquals(listOf(0), r.unreadable)
    }

    @Test fun futureDateWithoutYearIsLastYear() {
        assertEquals(LocalDate.of(2025, 12, 20), TextParse.date("20 Dec", today))
        assertEquals(LocalDate.of(2026, 3, 4), TextParse.date("4/3/2026", today))
        assertEquals(today.minusDays(1), TextParse.date("昨天 18:20", today))
    }

    @Test fun amountsAndCurrency() {
        val a = TextParse.amounts("淘寶 ¥128.00 -HK$140.50")
        assertEquals(listOf("CNY", "HKD"), a.map { it.currency })
        assertEquals(listOf(0, -1), a.map { it.sign })
        assertTrue(TextParse.amounts("訂單 12345").isEmpty())
    }

    @Test fun joinScreensDropsOverlapAndBars() {
        val s1 = listOf("PayMe", "A  -HK$1.00", "1 Dec", "B  -HK$2.00", "2 Dec", "首頁  轉賬")
        val s2 = listOf("PayMe", "B  -HK$2.00", "2 Dec", "C  -HK$3.00", "3 Dec", "首頁  轉賬")
        val s3 = listOf("PayMe", "C  -HK$3.00", "3 Dec", "D  -HK$4.00", "4 Dec", "首頁  轉賬")
        assertEquals(listOf("PayMe", "A  -HK$1.00", "1 Dec", "B  -HK$2.00", "2 Dec", "C  -HK$3.00", "3 Dec", "D  -HK$4.00", "4 Dec"),
            TextLines.join(listOf(s1, s2, s3)))
    }
}
