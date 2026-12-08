package app.mollyhub.takeover

import android.content.Context

/**
 * The whole Lucide icon set (ISC licence, assets/lucide-LICENSE.txt), flattened to one SVG path per icon
 * (circles, rects and lines turned into path commands) so it draws with the same white stroke as the presets.
 */
object LucideIcons {
    data class Icon(val name: String, val tags: String, val path: String)

    @Volatile private var cache: List<Icon>? = null

    fun all(c: Context): List<Icon> = cache ?: synchronized(this) {
        cache ?: c.assets.open("lucide.tsv").bufferedReader().useLines { lines ->
            lines.mapNotNull { l -> l.split('\t').takeIf { it.size == 3 }?.let { Icon(it[0], it[1], it[2]) } }.toList()
        }.also { cache = it }
    }

    /** A few Chinese words mapped to Lucide's English names and tags. */
    private val zh = mapOf(
        "貨車" to "truck", "車" to "car", "物流" to "truck", "包裹" to "package", "箱" to "box", "鈴" to "bell", "通知" to "bell",
        "錢" to "wallet", "銀包" to "wallet", "錢包" to "wallet", "信用卡" to "credit-card", "卡" to "card", "銀行" to "landmark",
        "飛機" to "plane", "火車" to "train", "巴士" to "bus", "單車" to "bike", "地圖" to "map", "位置" to "map-pin",
        "家" to "house", "公司" to "building", "購物" to "shopping", "訂單" to "receipt", "收據" to "receipt", "帳單" to "receipt",
        "食" to "utensils", "餐" to "utensils", "咖啡" to "coffee", "外賣" to "bike", "鎖" to "lock", "鑰匙" to "key", "盾" to "shield",
        "安全" to "shield", "郵件" to "mail", "信" to "mail", "訊息" to "message", "聊天" to "message", "電話" to "phone",
        "日曆" to "calendar", "時間" to "clock", "鬧鐘" to "alarm", "心" to "heart", "星" to "star", "遊戲" to "gamepad",
        "音樂" to "music", "相機" to "camera", "相片" to "image", "影片" to "video", "新聞" to "newspaper", "天氣" to "cloud",
        "健康" to "heart-pulse", "藥" to "pill", "醫院" to "hospital", "工具" to "wrench", "設定" to "settings", "電池" to "battery",
        "電腦" to "laptop", "手機" to "smartphone", "書" to "book", "禮物" to "gift", "貓" to "cat", "狗" to "dog", "植物" to "leaf",
    )

    /** Icons whose name or tags contain every word of [q]; name matches first. */
    fun search(c: Context, q: String, limit: Int = 60): List<Icon> {
        val words = q.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }.map { w -> zh[w] ?: zh.entries.firstOrNull { w.contains(it.key) }?.value ?: w }
        if (words.isEmpty()) return emptyList()
        return all(c).filter { i -> words.all { w -> i.name.contains(w) || i.tags.contains(w) } }
            .sortedWith(compareBy({ i -> if (words.all { i.name.contains(it) }) 0 else 1 }, { it.name.length }))
            .take(limit)
    }
}
