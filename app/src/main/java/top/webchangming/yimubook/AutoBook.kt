package top.webchangming.yimubook

import android.util.Log
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * 账单落账中枢。
 *
 * 目前主链路：拼多多订单扫描（缓存明文，最可靠）
 * 辅助链路：通知 / 账单详情页读屏 / 银行短信
 */
object AutoBook {

    private const val TAG = "YimuAutoBook"

    @Volatile var lastResult: String = "尚未触发"
    @Volatile var lastDetail: String = ""
    @Volatile var pendingCount: Int = 0
    @Volatile var writtenCount: Int = 0

    private val sched = Executors.newSingleThreadScheduledExecutor()
    private val lastNotifyAt = AtomicLong(0)

    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)

    /** 订单扫描发现的新订单 */
    fun onOrder(amount: Double, merchant: String, product: String, orderSn: String, timeMs: Long) {
        if (amount <= 0) return

        val cat = Category.pickFromText(product)
        val acct = AccountMapper.defaultFor(merchant)

        if (acct.isBlank()) {
            lastResult = "已识别 ¥$amount，未设默认账户 → 暂存"
            lastDetail = "商品: $product\n订单: $orderSn\n需在设置里指定默认银行卡"
            PendingOrderStore.add(amount, merchant, product, orderSn, timeMs, cat)
            pendingCount = PendingOrderStore.size()
            return
        }

        val args = JSONObject().apply {
            put("amount", amount)
            put("type", "expense")
            put("category", cat)
            put("account", acct)
            put("remark", "$product · 单号${orderSn.takeLast(8)}".take(120))
            put("time", fmt.format(Date(timeMs)))
        }

        try {
            val r = McpClient(baseUrl = McpConfig.url(App.get()), token = McpConfig.token(App.get()))
                .callTool("add_bill", args)
            if (r.optBoolean("success", false)) {
                val real = r.optString("account").takeIf { it.isNotBlank() && it != "null" } ?: acct
                writtenCount++
                lastResult = "✓ ¥$amount → $cat / $real"
                lastDetail = "商品: $product\n订单: $orderSn\n时间: ${fmt.format(Date(timeMs))}"
                Log.i(TAG, "written $amount $product")
            } else {
                lastResult = "写入被拒: ${r.optString("message").take(80)}"
                lastDetail = "订单: $orderSn"
            }
        } catch (e: Exception) {
            PendingOrderStore.add(amount, merchant, product, orderSn, timeMs, cat)
            pendingCount = PendingOrderStore.size()
            lastResult = "已暂存（${e.javaClass.simpleName}）"
            lastDetail = "商品: $product\n订单: $orderSn"
        }
    }

    /** 通知信号：暂只记录，落账以订单扫描为准 */
    fun onNotificationSignal(sig: BillFusion.Signal) {
        pendingCount = PendingOrderStore.size()
    }

    /** 淘宝收银台：拿到金额和账户，先记下（商品名后面补） */
    fun onTaobaoCashier(amount: Double, account: String) {
        if (amount <= 0) return
        val now = System.currentTimeMillis()
        // 5 分钟内同金额不重复记（防止刷新重复触发）
        if (lastCashier > 0 && now - lastCashier < 300_000 &&
            kotlin.math.abs(amount - lastCashierAmount) < 0.01) return
        lastCashier = now
        lastCashierAmount = amount

        lastResult = "淘宝收银台 ¥$amount"
        lastDetail = "账户: ${account.ifBlank { "(未识别)" }}"

        // 网络请求不能在主线程，放到后台
        sched.execute {
            val cat = "生活/日用"
            val acct = account.ifBlank { AccountMapper.defaultFor("淘宝") }
            if (acct.isBlank()) {
                lastResult = "淘宝 ¥$amount，账户未识别 → 跳过"
                return@execute
            }
            val args = JSONObject().apply {
                put("amount", amount)
                put("type", "expense")
                put("category", cat)
                put("account", acct)
                put("remark", "淘宝订单")
                put("time", fmt.format(Date()))
            }
            try {
                val r = McpClient(baseUrl = McpConfig.url(App.get()), token = McpConfig.token(App.get()))
                    .callTool("add_bill", args)
                if (r.optBoolean("success", false)) {
                    writtenCount++
                    lastResult = "✓ 淘宝 ¥$amount → $cat / $acct"
                    lastDetail = "账户: $acct\n✅ 已写入一木"
                } else {
                    lastResult = "被拒: ${r.optString("message").take(60)}"
                }
            } catch (e: Exception) {
                lastResult = "写入失败: ${e.javaClass.simpleName}"
                lastDetail = "账户: $acct\n${e.message?.take(80)}"
            }
        }
    }

    /** 淘宝订单页：补商品名（如果刚记过同金额就更新备注） */
    fun onTaobaoOrder(amount: Double, shop: String, product: String, spec: String) {
        lastResult = "淘宝订单 ¥$amount"
        lastDetail = "店铺: ${shop.ifBlank { "(无)" }}\n商品: ${product.ifBlank { "(无)" }}"
    }

    private var lastCashier = 0L
    private var lastCashierAmount = 0.0

    /** 账单详情页识别（支付宝/微信账单页） */
    fun onDetail(pkg: String, d: DetailParser.Detail) {
        val now = System.currentTimeMillis()
        if (now - lastNotifyAt.get() < 3000) return
        lastNotifyAt.set(now)

        val acct = AccountMapper.resolve(d.channel, d.channel + " " + d.merchant)
            .ifBlank { NoticeExtractor.extractAccount(d.channel, pkg) }
        if (acct.isBlank()) {
            lastResult = "详情 ¥${d.amount}，账户未匹配"
            lastDetail = "商户: ${d.merchant}\n商品: ${d.product}\n渠道: ${d.channel.ifBlank { "(无)" }}"
            return
        }

        val cat = Category.pickFromText("${d.product} ${d.merchant}")
        val args = JSONObject().apply {
            put("amount", d.amount)
            put("type", d.type)
            put("category", cat)
            put("account", acct)
            put("remark", listOf(d.product, d.merchant).filter { it.isNotBlank() }
                .distinct().joinToString(" · ").take(120))
        }
        try {
            val r = McpClient(baseUrl = McpConfig.url(App.get()), token = McpConfig.token(App.get()))
                .callTool("add_bill", args)
            if (r.optBoolean("success", false)) {
                writtenCount++
                lastResult = "✓ 详情 ¥${d.amount} → $cat / $acct"
                lastDetail = "商户: ${d.merchant}\n商品: ${d.product}"
            } else {
                lastResult = "被拒: ${r.optString("message").take(70)}"
            }
        } catch (e: Exception) {
            lastResult = "详情暂存（${e.javaClass.simpleName}）"
        }
    }

    fun flushPending(): Int {
        var n = 0
        for (p in PendingOrderStore.all()) {
            val acct = AccountMapper.defaultFor(p.merchant)
            if (acct.isBlank()) continue
            val args = JSONObject().apply {
                put("amount", p.amount)
                put("type", "expense")
                put("category", p.category)
                put("account", acct)
                put("remark", "${p.product} · 单号${p.orderSn.takeLast(8)}".take(120))
                put("time", fmt.format(Date(p.timeMs)))
            }
            try {
                val r = McpClient(baseUrl = McpConfig.url(App.get()), token = McpConfig.token(App.get()))
                    .callTool("add_bill", args)
                if (r.optBoolean("success", false)) {
                    PendingOrderStore.remove(p.orderSn); n++
                }
            } catch (_: Exception) { break }
        }
        pendingCount = PendingOrderStore.size()
        return n
    }
}

/** 分类推断 */
object Category {
    private val map = listOf(
        Regex("纸巾|厕纸|卫生纸|洗衣|清洁|垃圾袋|收纳|置物架|挂钩|托盘|洞洞板|配件|固定器|理线|卡扣") to "生活/日用",
        Regex("餐|饭|外卖|奶茶|咖啡|水果|零食|火锅|烧烤") to "食品餐饮",
        Regex("衣|裤|鞋|帽|护肤|洗发|化妆|美妆") to "服饰/个护",
        Regex("书|文具|课程|教程|学费|打印") to "文体/教育",
        Regex("药|医院|挂号|保健|口罩|体检") to "医疗保健",
        Regex("手机|耳机|电脑|充电|电器|数据线|键盘|平板|Apple Watch|充电器") to "设备/设施",
        Regex("打车|地铁|公交|加油|停车|高铁|机票|滴滴") to "出行交通",
        Regex("猫|狗|宠物|兔|鸟粮|兔砂|尿砂") to "养宠",
        Regex("健身|羽毛球|球拍|运动|瑜伽") to "运动健康",
        Regex("玩具|积木|手办|盲盒|乐高|磁力片|拼装") to "休闲娱乐",
        Regex("话费|会员|充值|流量|视频会员|订阅") to "应用/充值",
        Regex("电费|水费|物业|网费|燃气|电热毯|电褥") to "住房/物业",
        Regex("礼物|红包|送礼|人情") to "送礼人情"
    )

    fun pickFromText(text: String): String =
        map.firstOrNull { it.first.containsMatchIn(text) }?.second ?: "生活/日用"
}

data class PendingOrder(
    val amount: Double,
    val merchant: String,
    val product: String,
    val orderSn: String,
    val timeMs: Long,
    val category: String
)

/** 账户未匹配时暂存的订单 */
object PendingOrderStore {
    private val items = mutableListOf<PendingOrder>()

    @Synchronized fun add(a: Double, m: String, p: String, sn: String, t: Long, c: String) {
        if (items.any { it.orderSn == sn }) return
        items.add(PendingOrder(a, m, p, sn, t, c))
    }
    @Synchronized fun remove(sn: String) { items.removeAll { it.orderSn == sn } }
    @Synchronized fun all() = items.toList()
    @Synchronized fun size() = items.size
}