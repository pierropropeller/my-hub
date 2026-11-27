package app.mollyhub.data

/**
 * 老大's own app list (from their phone, 2026-11-22), mapped to default categories.
 * Used when the user hasn't moved an app by hand; wins over the system's own category guess.
 * Values are systemKeys from [DefaultCategories].
 */
object PresetPackages {
    private val exact: Map<String, String> = HashMap<String, String>().apply {
        fun add(key: String, vararg pkgs: String) { pkgs.forEach { this[it] = key } }

        add("chat",
            "com.whatsapp", "org.telegram.messenger", "com.tencent.mm", "com.tencent.mobileqq",
            "com.discord", "org.thoughtcrime.securesms", "com.google.android.apps.messaging",
        )
        add("work", "com.microsoft.teams", "com.ifast.chat", "com.intranetmobilenew")
        add("social", "com.twitter.android", "com.xingin.xhs")
        add("finance",
            "com.bochk.app.aos", "com.mox.app", "hk.alipay.wallet", "com.eg.android.AlipayGphone",
            "com.octopuscards.nfc_reader", "hk.org.empf", "com.TownGas", "com.cherrypicks.clp",
            "com.pccw.myhkt", "com.one2free.cs", "com.sinovatech.unicom.ui", "hk.gov.wsd.wsdapp",
            "hk.com.hsbc.paymefromhsbc", "com.google.android.apps.walletnfcrel",
        )
        add("email", "com.google.android.gm")
        add("schedule", "com.google.android.calendar", "com.google.android.apps.tasks")
        add("shopping",
            "com.taobao.taobao", "com.taobao.idlefish", "com.mcdonalds.mobileapp", "com.openrice.android",
            "com.sankuai.meituan", "com.sankuai.sailor.afooddelivery", "com.dianping.v1",
            "com.circlek.loyalty", "com.yuurewards.app", "com.citysuper.crm", "com.aeonstores.app",
            "com.asw.moneyback", "com.tamjai.android", "com.tamjaisamgor.hk", "com.muji.app.dev",
            "com.eatizen.android",
        )
        add("travel",
            "com.ccm.gmb", "com.autonavi.minimap", "com.google.android.apps.maps", "ctrip.english",
            "hk.gov.immd.contactless",
        )
        add("media",
            "com.google.android.youtube", "app.revanced.android.youtube",
            "com.google.android.apps.youtube.music", "app.revanced.android.apps.youtube.music",
            "com.netease.cloudmusic", "tv.danmaku.bili", "com.zoundindustries.marshallbt",
            "com.google.android.apps.photos", "app.revanced.android.photos",
        )
        add("game", "com.boyaa.enginexgxianggangqp.main", "com.nianticlabs.pikmin")
        add("productivity",
            "app.linear", "com.github.android", "com.anthropic.claude", "ai.x.grok", "com.deepseek.chat",
            "com.google.android.apps.docs", "com.google.android.apps.docs.editors.docs",
            "bin.mt.plus", "com.termux", "com.termux.api", "com.termux.tasker", "net.dinglisch.android.taskerm",
            "com.joaomgcd.autoappshub", "com.joaomgcd.autoinput", "com.joaomgcd.autonotification",
            "com.clipboard.easycopy", "jp.takoboto", "com.google.android.calculator",
            // Autosign (老大's own app), Google Fit and other Google apps.
            "app.xiaoweiba", "com.google.android.apps.fitness", "com.google.android.googlequicksearchbox",
            "com.google.android.apps.wellbeing", "com.google.android.deskclock", "com.google.android.keep",
            "com.google.android.apps.bard",
        )
        add("system",
            "com.android.vending", "com.google.android.gms", "app.revanced.android.gms",
            "app.revanced.manager.flutter", "com.coolapk.market", "com.github.metacubex.clash.alpha",
            "com.urbanvpn.android", "dev.bluehouse.enablevolte", "com.blogspot.newapphorizons.fakegps",
            "hk.gov.ogcio.iamsmart", "com.xiaomi.smarthome", "de.dlyt.yanndroid.dualwallpaper",
            "com.vzw.apnlib",
        )
    }

    private val systemPrefixes = listOf(
        "android.", "com.android.", "com.google.android.apps.pixel.", "com.google.android.apps.nexuslauncher",
        "com.google.android.apps.carrier", "com.google.android.apps.privacy", "com.shannon.",
    )

    fun categoryKeyFor(pkg: String): String? =
        exact[pkg] ?: if (systemPrefixes.any { pkg.startsWith(it) }) "system" else null
}
