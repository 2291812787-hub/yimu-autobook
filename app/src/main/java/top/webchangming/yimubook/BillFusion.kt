package top.webchangming.yimubook

import org.json.JSONObject

/**
 * 多源账单融合。
 *
 * 三路信号各有短板，必须合起来用：
 *  - 截图：能拿到商品名，但看不到"用什么付的"，且可能截到不完整页面
 *  - 微信/支付宝通知：有商户名和金额、有支付渠道，但没有商品名
 *  - 银行短信：金额最权威、渠道明确（哪张卡），但没有商品名
 *
 * 融合规则：同一笔（时间相近 + 金额相同）合并成一条，
 * 金额以银行短信 > 支付通知 > 截图 为优先，
 * 商品名只在截图里有，商户名优先取通知里的。
 */
object BillFusion {

    data class Signal(
        val source: String,        // screen / alipay / wechat / sms
        val amount: Double?,
        val merchant: String = "",
        val product: String = "",
        val channel: String = "",  // 银行卡尾号 / 微信余额 等
        val type: String = "expense",
        val timeMs: Long = System.currentTimeMillis(),
        val raw: String = ""
    )

    data class Merged(
        val amount: Double,
        val merchant: String,
        val product: String,
        val channel: String,
        val type: String,
        val sources: Set<String>,
        val raw: String
    )

    // 60 秒内的信号视作可能同一笔
    private const val WINDOW_MS = 60_000L
    private val pending = mutableListOf<Signal>()

    /** 加一路信号，若凑够可判定就返回合并结果 */
    @Synchronized
    fun add(sig: Signal): Merged? {
        pending.add(sig)

        // 按最新到来的信号倒推过期，而不是用系统时钟——
        // 这样测试里传入的固定时间戳也能正常工作
        val newest = pending.maxOfOrNull { it.timeMs } ?: sig.timeMs
        pending.removeAll { it.timeMs < newest - 5 * WINDOW_MS }

        val a = sig.amount ?: return null
        // 金额相同 + 时间邻近，才算同一笔（不按固定时间片分桶，
        // 否则付款恰好跨过边界会把两路信号劈开）
        val group = pending.filter {
            it.amount != null &&
                    kotlin.math.abs(it.amount!! - a) < 0.01 &&
                    kotlin.math.abs(it.timeMs - sig.timeMs) <= WINDOW_MS
        }
        if (group.isEmpty()) return null

        val merged = merge(group) ?: return null

        // 至少两路、或截图带金额，才认为可落账
        val enough = merged.sources.size >= 2 || merged.sources.contains("screen")
        return if (enough) merged else null
    }

    private fun merge(group: List<Signal>): Merged? {
        // 金额优先银行短信（最权威）
        fun byOrder(sources: List<String>) = group.filter { it.source in sources }
        val amount = byOrder(listOf("sms", "alipay", "wechat", "screen"))
            .mapNotNull { it.amount }.firstOrNull() ?: return null

        // 商户名优先支付通知，其次短信标题，最后截图推断
        val merchant = byOrder(listOf("alipay", "wechat", "sms", "screen"))
            .map { it.merchant }.firstOrNull { it.isNotBlank() && it != "商户待定" }
            ?: byOrder(listOf("screen")).map { it.merchant }.firstOrNull { it.isNotBlank() }
            ?: ""

        // 商品名只有截图有
        val product = byOrder(listOf("screen"))
            .map { it.product }.firstOrNull { it.isNotBlank() } ?: ""

        // 渠道：短信的卡号 / 通知的支付方式
        val channel = group.map { it.channel }.firstOrNull { it.isNotBlank() } ?: ""

        val type = group.firstOrNull { it.type == "income" }?.type ?: "expense"

        return Merged(
            amount = amount,
            merchant = merchant,
            product = product,
            channel = channel,
            type = type,
            sources = group.map { it.source }.toSet(),
            raw = group.joinToString(" ‖ ") { "${it.source}:${it.raw.take(80)}" }
        )
    }

    fun clearOld() {
        val cutoff = System.currentTimeMillis() - 5 * WINDOW_MS
        synchronized(this) { pending.removeAll { it.timeMs < cutoff } }
    }

    /** 测试用：清空所有待合并信号 */
    @Synchronized
    fun clearAll() = pending.clear()

    /** 窗口结束时取出当前最完整的一组，并移除 */
    @Synchronized
    fun flush(): Merged? {
        var best: List<Signal>? = null
        for (sig in pending) {
            val a = sig.amount ?: continue
            val group = pending.filter {
                it.amount != null &&
                        kotlin.math.abs(it.amount!! - a) < 0.01 &&
                        kotlin.math.abs(it.timeMs - sig.timeMs) <= WINDOW_MS
            }
            if (group.size > (best?.size ?: 0)) best = group
        }
        val g = best ?: return null
        val merged = merge(g) ?: return null
        pending.removeAll(g.toSet())
        return merged
    }
}