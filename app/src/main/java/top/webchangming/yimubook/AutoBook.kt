package top.webchangming.yimubook

import android.util.Log
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * 账单汇聚与落账。
 *
 * 主路径：无障碍读屏（节点文本，准确、无 OCR 误差）
 * 辅路径：通知（商户/账户）+ 银行短信（金额最权威）
 */
object AutoBook {

    private const val TAG = "YimuAutoBook"
    private const val WINDOW_SEC = 6L
    private const val COOLDOWN_MS = 8_000L

    @Volatile var lastResult: String = "尚未触发"
    @Volatile var lastDetail: String = ""
    @Volatile var pendingCount: Int = 0

    private val sched = Executors.newSingleThreadScheduledExecutor()
    private val lastFire = AtomicLong(0)

    /** 无障碍读到付款页 */
    fun onScreenText(pkg: String, texts: List<String>) {
        val now = System.currentTimeMillis()
        if (now - lastFire.get() < COOLDOWN_MS) return
        lastFire.set(now)

        val parsed = NodeParser.parse(pkg, texts) ?: return
        if (parsed.amount <= 0) return

        val sig = BillFusion.Signal(
            source = "screen",
            amount = parsed.amount,
            merchant = parsed.merchant,
            product = parsed.product,
            type = parsed.type,
            raw = texts.take(40).joinToString(" | ")
        )
        lastResult = "读屏 ¥${parsed.amount} ${parsed.merchant}"
        lastDetail = "商品: ${parsed.product.ifBlank { "(未识别)" }}\n包名: $pkg"

        val merged = BillFusion.add(sig)
        if (merged != null) settle(merged) else scheduleFlush()
    }

    /** 通知提供的信号 */
    fun onNotificationSignal(sig: BillFusion.Signal) {
        val merged = BillFusion.add(sig)
        if (merged != null) settle(merged) else scheduleFlush()
    }

    private fun scheduleFlush() {
        sched.schedule({
            BillFusion.flush()?.let { m ->
                if (m.sources.contains("screen") || m.sources.size >= 2) settle(m)
            }
        }, WINDOW_SEC, TimeUnit.SECONDS)
    }

    private fun settle(m: BillFusion.Merged) {
        if (m.amount <= 0) return

        val cat = Category.pick(m)
        val acct = AccountMapper.resolve(m.channel, m.raw)

        // 账户找不到就暂存，绝不写无账户账单
        if (acct.isBlank()) {
            PendingStore.add(m, cat)
            pendingCount = PendingStore.size()
            lastResult = "已识别 ¥${m.amount}，账户未匹配 → 暂存"
            lastDetail = "商品: ${m.product.ifBlank { "(无)" }}\n" +
                    "渠道: ${m.channel.ifBlank { "(未知)" }}\n需补充尾号映射"
            return
        }

        val remark = buildString {
            if (m.product.isNotBlank()) append(m.product)
            if (m.channel.isNotBlank()) { if (isNotEmpty()) append(" · "); append(m.channel) }
            if (isEmpty() && m.merchant.isNotBlank()) append(m.merchant)
        }.take(120)

        val args = JSONObject().apply {
            put("amount", m.amount)
            put("type", m.type)
            put("category", cat)
            put("account", acct)
            put("remark", remark)
        }

        try {
            val r = McpClient(baseUrl = McpConfig.url(App.get()), token = McpConfig.token(App.get())).callTool("add_bill", args)
            if (r.optBoolean("success", false)) {
                val realAcct = r.optString("account").takeIf { it.isNotBlank() && it != "null" } ?: acct
                lastResult = "✓ ¥${m.amount} → $cat / $realAcct"
                lastDetail = "商品: ${m.product.ifBlank { "(无)" }}\n" +
                        "商户: ${m.merchant.ifBlank { "(无)" }}\n" +
                        "账户: $realAcct\n来源: ${m.sources.joinToString("+")}"
            } else {
                lastResult = "写入被拒: ${r.optString("message").take(80)}"
            }
        } catch (e: Exception) {
            PendingStore.add(m, cat)
            pendingCount = PendingStore.size()
            lastResult = "已暂存（${e.javaClass.simpleName}）"
        }
    }

    fun flushPending(): Int {
        val n = PendingStore.drain { m, cat ->
            val acct = AccountMapper.resolve(m.channel, m.raw)
            if (acct.isBlank()) return@drain JSONObject().put("success", false)
            val args = JSONObject().apply {
                put("amount", m.amount)
                put("type", m.type)
                put("category", cat)
                put("account", acct)
                put("remark", (m.product + " · " + m.merchant).trim(' ', '·').take(120))
            }
            McpClient(baseUrl = McpConfig.url(App.get()), token = McpConfig.token(App.get())).callTool("add_bill", args)
        }
        pendingCount = PendingStore.size()
        return n
    }
}

/** 分类推断：按商品名/商户关键词映射到一木已有分类 */
object Category {
    private val map = listOf(
        Regex("纸|纸巾|洗衣|清洁|日用品|垃圾袋|洞洞板|收纳|置物") to "生活/日用",
        Regex("餐|饭|外卖|奶茶|咖啡|水果|零食|火锅|烧烤") to "食品餐饮",
        Regex("衣|裤|鞋|帽|护肤|洗发|化妆|美妆") to "服饰/个护",
        Regex("书|文具|课程|教程|学费|打印") to "文体/教育",
        Regex("药|医院|挂号|保健|口罩|体检") to "医疗保健",
        Regex("手机|耳机|电脑|充电|电器|数据线|键盘|平板") to "设备/设施",
        Regex("打车|地铁|公交|加油|停车|高铁|机票|滴滴") to "出行交通",
        Regex("猫|狗|宠物|猫粮|狗粮") to "养宠",
        Regex("健身|羽毛球|球拍|运动|瑜伽") to "运动健康",
        Regex("电影|游戏|玩具|茶|香|桌游") to "休闲娱乐",
        Regex("话费|会员|充值|流量|视频会员|订阅") to "应用/充值",
        Regex("电费|水费|物业|网费|燃气") to "住房/物业",
        Regex("礼物|红包|送礼|人情") to "送礼人情"
    )

    fun pick(m: BillFusion.Merged): String {
        if (m.type == "income") return "营收"
        val text = "${m.product} ${m.merchant} ${m.raw}"
        return map.firstOrNull { it.first.containsMatchIn(text) }?.second ?: "生活/日用"
    }
}

/** 暂存队列：账户没匹配上或断网时先存，绝不写空账户账单 */
object PendingStore {
    private val items = mutableListOf<Pair<BillFusion.Merged, String>>()

    @Synchronized fun add(m: BillFusion.Merged, cat: String) { items.add(m to cat) }
    @Synchronized fun size() = items.size

    @Synchronized
    fun drain(writer: (BillFusion.Merged, String) -> JSONObject): Int {
        var n = 0
        val it = items.iterator()
        while (it.hasNext()) {
            val (m, cat) = it.next()
            try {
                val r = writer(m, cat)
                if (r.optBoolean("success", false)) { it.remove(); n++ } else break
            } catch (_: Exception) { break }
        }
        return n
    }
}