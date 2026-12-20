package top.webchangming.yimubook

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 实时读屏服务。
 *
 * 关键（实测一木的配置 + 它能在浏览账单页时弹框这个事实）：
 *  1. 事件用 WINDOW_STATE_CHANGED + WINDOW_CONTENT_CHANGED，notificationTimeout=10ms
 *  2. 不靠"付款完成"这个动作触发，而是认「账单详情页的字段结构」
 *     —— 所以你在微信「零钱明细」页停留时也能识别
 *  3. capabilities 由 XML 决定，绝不能在这里重写 serviceInfo（否则读不到内容）
 */
class ScreenReaderService : AccessibilityService() {

    companion object {
        private const val TAG = "YimuAutoBook"
        private const val MIN_GAP_MS = 500L

        @Volatile var running = false
        @Volatile var lastPkg = ""
        @Volatile var lastTexts: List<String> = emptyList()
        @Volatile var hitCount = 0
        @Volatile var lastDetailText: String = ""

        private var lastParseAt = 0L

        /** 最近处理过的交易单号，避免同一笔重复弹 */
        private val seenTrades = LinkedHashSet<String>()

        fun rememberTrade(no: String): Boolean {
            if (no.isBlank()) return false
            synchronized(seenTrades) {
                if (no in seenTrades) return false
                seenTrades.add(no)
                if (seenTrades.size > 200) {
                    val it = seenTrades.iterator()
                    it.next(); it.remove()
                }
                return true
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        running = true
        val info = serviceInfo
        Log.i(
            TAG,
            "connected cap=${info?.capabilities} events=${info?.eventTypes} to=${info?.notificationTimeout}"
        )
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        val pkg = e.packageName?.toString() ?: return

        val root = rootInActiveWindow ?: return
        val texts = collectTexts(root, 0, 260)
        if (texts.isEmpty()) return

        lastPkg = pkg
        lastTexts = texts
        hitCount++

        // 节流：内容变化很密集
        val now = System.currentTimeMillis()
        if (now - lastParseAt < MIN_GAP_MS) return

        // ===== 淘宝：收银台 / 订单页 =====
        if (pkg == "com.taobao.taobao" || pkg == "com.tmall.wireless") {
            if (TaobaoParser.isCashier(texts)) {
                lastParseAt = now
                val c = TaobaoParser.parseCashier(texts) ?: return
                lastDetailText = "淘宝收银台 ¥${c.amount} ${c.account}"
                Log.i(TAG, "tb cashier: $lastDetailText")
                AutoBook.onTaobaoCashier(c.amount, c.account)
                return
            }
            if (TaobaoParser.isOrderPage(texts)) {
                lastParseAt = now
                val o = TaobaoParser.parseOrder(texts) ?: return
                lastDetailText = "淘宝订单 ¥${o.amount} ${o.product.take(20)}"
                Log.i(TAG, "tb order: $lastDetailText")
                AutoBook.onTaobaoOrder(o.amount, o.shop, o.product, o.spec)
                return
            }
        }

        // 只处理"账单详情页"（字段结构齐全），聊天列表之类直接跳过
        if (!DetailParser.looksLikeDetail(texts)) return
        lastParseAt = now

        val d = DetailParser.parse(pkg, texts) ?: return
        if (d.amount <= 0) return

        lastDetailText = buildString {
            append("¥").append(d.amount)
            if (d.merchant.isNotBlank()) append(" · ").append(d.merchant)
            if (d.product.isNotBlank()) append(" · ").append(d.product)
            if (d.channel.isNotBlank()) append(" · ").append(d.channel)
        }
        Log.i(TAG, "detail: $lastDetailText")

        // 有交易单号时用它去重，同一页反复刷新不重复记账
        if (d.tradeNo.isNotBlank() && !rememberTrade(d.tradeNo)) return

        AutoBook.onDetail(pkg, d)
    }

    override fun onInterrupt() { running = false }
    override fun onDestroy() { running = false; super.onDestroy() }

    private fun collectTexts(node: AccessibilityNodeInfo?, depth: Int, limit: Int): List<String> {
        if (node == null || depth > 30) return emptyList()
        val out = ArrayList<String>(48)

        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            out.addAll(collectTexts(child, depth + 1, limit))
            if (out.size >= limit) break
        }
        return if (out.size > limit) out.subList(0, limit) else out
    }
}