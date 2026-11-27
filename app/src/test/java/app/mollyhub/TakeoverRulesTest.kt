package app.mollyhub

import app.mollyhub.takeover.Decision
import app.mollyhub.takeover.RuleInput
import app.mollyhub.takeover.TakeoverDefaults
import app.mollyhub.takeover.TakeoverRuleEntity
import app.mollyhub.takeover.TakeoverRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TakeoverRulesTest {
    private val rules = TakeoverDefaults.rules(0).mapIndexed { i, r -> r.copy(id = i + 1L) }
    private val keys = TakeoverDefaults.channels.map { it.key }.toSet()
    private fun classify(text: String, pkg: String = "x.y", channel: String? = null, title: String? = null) =
        TakeoverRules.classify(RuleInput(pkg, channel, title, text), rules, keys)

    @Test fun otpGoesToOtp() {
        assertEquals("otp", classify("你的驗證碼是 123456，5 分鐘內有效").channelKey)
    }

    @Test fun paymentGoesToPay() {
        assertEquals("pay", classify("你已收到 HK\$350.00", title = "PayMe").channelKey)
    }

    @Test fun promoIsJunk() {
        val d = classify("11月27日至30日快閃優惠！經PayMe「消費賺回贈」功能於GigaSports消費，可賺高達11%現金回贈！")
        assertTrue(d is Decision.Junk)
    }

    @Test fun parcelBeatsJunkWords() {
        assertEquals("parcel", classify("你的快件已放入智能櫃，取件碼 123456（限時 48 小時）").channelKey)
    }

    @Test fun unmatchedIsPending() {
        assertEquals(Decision.Pending, classify("請注意：務必提防有關網購的詐騙訊息。"))
    }

    @Test fun wholeAppJunkRule() {
        assertTrue(classify("任何內容", pkg = "com.yuurewards.app") is Decision.Junk)
    }

    @Test fun channelRuleWinsByOrder() {
        val fix = TakeoverRuleEntity(id = 99, kind = "channel", pattern = "payme_tx", packageName = "p", target = "pay", source = "fix", sortOrder = 5, createdAt = 0)
        val d = TakeoverRules.classify(RuleInput("p", "payme_tx", null, "限時優惠"), rules + fix, keys)
        assertEquals(Decision.Reposted("pay", 99), d)
    }

    @Test fun ruleForDeletedChannelIsSkipped() {
        val r = TakeoverRuleEntity(id = 1, kind = "keyword", pattern = "abc", target = "gone", source = "me", sortOrder = 1, createdAt = 0)
        assertEquals(Decision.Pending, TakeoverRules.classify(RuleInput("p", null, null, "abc"), listOf(r), keys))
    }

    @Test fun validation() {
        assertNotNull(TakeoverRules.validate("regex", "(", null))
        assertNull(TakeoverRules.validate("regex", "\\d{6}", null))
        assertNotNull(TakeoverRules.validate("app", "", null))
        assertNull(TakeoverRules.validate("app", "", "com.x"))
    }

    @Test fun whitelistAndBlacklist() {
        assertTrue(TakeoverRules.isManaged("a", TakeoverRules.MODE_WHITELIST, setOf("b"), emptySet()))
        assertTrue(!TakeoverRules.isManaged("b", TakeoverRules.MODE_WHITELIST, setOf("b"), emptySet()))
        assertTrue(!TakeoverRules.isManaged("a", TakeoverRules.MODE_BLACKLIST, emptySet(), setOf("b")))
    }
}
