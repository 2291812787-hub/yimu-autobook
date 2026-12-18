package top.webchangming.yimubook

import android.util.Log
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 三路信号进场 → 等待窗口合并 → 写入一木。
 *
 * 为什么要有等待窗口：付款瞬间截图能拿到商品名，但"用什么付"往往
 * 几秒后才在通知/短信里出现。等 8 秒再落账，一次拿全。
 * 超过窗口就只有哪路用哪路，绝不丢数据。
 */
object AutoBook {

    private const val TAG = "YimuAutoBook"
    private const val WINDOW_SEC = 8L
    private const val COOLDOWN_MS = 15_000L

    @Volatile var lastResult: String = "尚未触发"
    @Volatile var lastDetail: String = ""
    @Volatile var pendingCount: Int = 0

    private val sched: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private val seq = AtomicInteger(0)
    private var lastFireAt = 0L

    /** 截图分支 + 等待其他信号 */
    fun onPaySignal(source: String, hint: String) {
        val now = System.currentTimeMillis()
        if (now - lastFireAt < COOLDOWN_MS) return
        lastFireAt = now

        val ticket = seq.incrementAndGet()
        lastResult = "[$source] 收到信号，抓屏中…"

        sched.execute {
            val bmp = ScreenCapture.capture()
            if (bmp != null) {
                val pkg = ScreenCapture.currentPackage() ?: ""
                val p = ScreenParser.parse(bmp, pkg)
                if (p != null) {
                    BillFusion.add(
                        BillFusion.Signal(
                            source = "screen",
                            amount = p.amount,
                            merchant = p.merchant,
                            product = p.product,
                            type = p.type,
                            raw = p.rawText
                        )
                    )
                    lastResult = "已抓屏 ¥${p.amount} ${p.merchant}"
                    lastDetail = "商品: ${p.product.ifBlank { "(未识别)" }}\n前台: $pkg"
                } else {
                    lastResult = "截图无金额，等通知补全"
                }
            }

            // 等窗口结束再落账
            lateFinal(ticket)
        }
    }

    /** 通知/短信分支（不走截图，只提供数据） */
    fun onNotificationSignal(sig: BillFusion.Signal) {
        val merged = BillFusion.add(sig)
        // 已有足够信息就立即落账，不必等
        if (merged != null && merged.sources.size >= 2) {
            settle(merged)
        }
    }

    private fun lateFinal(ticket: Int) {
        sched.schedule({
            if (ticket != seq.get()) return@schedule   // 已有新的付款，让新的负责
            val merged = peekBest()
            if (merged != null) settle(merged)
            else lastResult = "窗口结束仍信息不足，稍后由轮询补记"
        }, WINDOW_SEC, TimeUnit.SECONDS)
    }

    /** 从融合器取当前最完整的一组 */
    private fun peekBest(): BillFusion.Merged? = BillFusion.flush()

    private fun settle(m: BillFusion.Merged) {
        if (m.amount <= 0) return
        val cat = Category.pick(m)
        val remark = buildString {
            if (m.product.isNotBlank()) append(m.product)
            if (m.channel.isNotBlank()) { if (isNotEmpty()) append(" · "); append(m.channel) }
            if (m.product.isBlank() && m.merchant.isNotBlank()) {
                if (isNotEmpty()) append(" · "); append(m.merchant)
            }
        }.ifBlank { m.merchant }

        val args = JSONObject().apply {
            put("amount", m.amount)
            put("type", m.type)
            put("category", cat)
            put("remark", remark.take(120))
            // 账户必填：账户对不上，账目就永远对不上
            val acct = AccountMapper.resolve(m.channel, m.raw)
            if (acct.isNotBlank()) put("account", acct)
        }

        try {
            val r = McpClient(token = BuildConfig.MCP_TOKEN).callTool("add_bill", args)
            if (r.optBoolean("success", false)) {
                lastResult = "✓ 已记账 ¥${m.amount} → $cat"
                lastDetail = "来源: ${m.sources.joinToString("+")}\n商品: ${m.product.ifBlank { "(无)" }}\n商户: ${m.merchant.ifBlank { "(无)" }}\n渠道: ${m.channel.ifBlank { "(未知)" }}\n备注: $remark"
            } else {
                lastResult = "写入被拒: ${r.optString("message")}"
            }
        } catch (e: Exception) {
            PendingStore.add(m, cat)
            pendingCount = PendingStore.size()
            lastResult = "已暂存（${e.javaClass.simpleName}），下次补记"
        }
    }

    /** 联网时补记暂存 */
    fun flushPending(): Int {
        val n = PendingStore.drain { m, cat ->
            val args = JSONObject().apply {
                put("amount", m.amount)
                put("type", m.type)
                put("category", cat)
                put("remark", (m.product + " · " + m.merchant).trim(' ', '·').take(120))
                val acct = AccountMapper.resolve(m.channel, m.raw)
                if (acct.isNotBlank()) put("account", acct)
            }
            McpClient(token = BuildConfig.MCP_TOKEN).callTool("add_bill", args)
        }
        pendingCount = PendingStore.size()
        return n
    }
}

/** 分类推断 */
object Category {
    private val map = listOf(
        Regex("纸|纸巾|洗衣|清洁|日用品|垃圾袋") to "生活/日用",
        Regex("餐|饭|外卖|奶茶|咖啡|水果|零食|火锅") to "食品餐饮",
        Regex("衣|裤|鞋|帽|护肤|洗发|化妆") to "服饰/个护",
        Regex("书|文具|课程|教程|学费|打印") to "文体/教育",
        Regex("药|医院|挂号|保健|口罩") to "医疗保健",
        Regex("手机|耳机|电脑|充电|电器|数据线|键盘") to "设备/设施",
        Regex("打车|地铁|公交|加油|停车|高铁|机票") to "出行交通",
        Regex("猫|狗|宠物|猫粮|狗粮") to "养宠",
        Regex("健身|羽毛球|球拍|运动") to "运动健康",
        Regex("电影|游戏|玩具|茶|香") to "休闲娱乐",
        Regex("话费|会员|充值|流量|视频会员") to "应用/充值",
        Regex("电费|水费|物业|网费|燃气") to "住房/物业",
        Regex("礼物|红包|送礼") to "送礼人情"
    )

    fun pick(m: BillFusion.Merged): String {
        if (m.type == "income") return "营收"
        val text = "${m.product} ${m.merchant} ${m.raw}"
        return map.firstOrNull { it.first.containsMatchIn(text) }?.second ?: "生活/日用"
    }
}

/** 暂存队列：一木没开/断网时先存本地 */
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