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
    // 顺序很重要：越具体的规则越先匹配
    // 目标是「大体能归对」，归不到就归生活/日用
    private val rules = listOf(
        // 食品餐饮（最先，因为「餐」「饭」容易误配）
        Regex("早餐|午餐|晚餐|夜宵|下午茶|外卖|饭|餐|面|粉|粥|包|馒头|饺子|烧烤|火锅|" +
              "奶茶|咖啡|饮料|果汁|酒|零食|饼干|蛋糕|面包|水果|生鲜|蔬菜|肉|海鲜|" +
              "食堂|麦当劳|肯德基|星巴克|瑞幸|海底捞|西贝|米线|麻辣烫|寿司|披萨") to "食品餐饮",

        // 服饰个护
        Regex("衣|裤|裙|鞋|帽|袜|内衣|外套|羽绒|衬衫|T恤|卫衣|" +
              "护肤|面膜|洗面奶|乳液|精华|口红|化妆|香水|洗护|洗发|沐浴|牙膏|牙刷|" +
              "理发|染发|美妆|穿戴|饰品|项链|耳环|手表带") to "服饰/个护",

        // 医疗保健（放在服饰后面，避免「护手霜」误配「护」）
        Regex("药|医院|挂号|门诊|体检|保健|口罩|体温计|创可贴|消炎|感冒|维生素|钙片|" +
              "血压计|血糖|按摩仪|艾灸|中药|牙科|眼镜") to "医疗保健",

        // 设备设施
        Regex("手机|耳机|电脑|笔记本|充电|充电器|数据线|键盘|鼠标|平板|显示器|" +
              "电器|家电|冰箱|洗衣机|空调|电视|电饭煲|电水壶|路由器|硬盘|U盘|" +
              "Apple Watch|手表|智能手环|电源|插排|插座|灯具|灯泡") to "设备/设施",

        // 出行交通
        Regex("打车|滴滴|出租车|地铁|公交|加油|汽油|停车|高速|过路费|高铁|火车|机票|" +
              "航班|车票|共享单车|哈啰|摩拜|租车|充电桩") to "出行交通",

        // 生活日用
        Regex("纸巾|抽纸|厕纸|卫生纸|湿巾|洗衣|洗衣液|清洁|洗洁精|垃圾袋|扫把|拖把|" +
              "收纳|置物|挂钩|托盘|洞洞板|衣架|锅|碗|盘|筷|杯子|水杯|保温杯|" +
              "床单|被套|枕|毛巾|浴巾|雨伞|钥匙|电池|灯泡|胶带|剪刀|工具") to "生活/日用",

        // 文体教育
        Regex("书|图书|课本|教材|文具|笔|笔记本|打印|复印|课程|教程|学费|培训|" +
              "考试|报名|网课|字帖|画材") to "文体/教育",

        // 运动健康
        Regex("健身|瑜伽|羽毛球|球拍|跑步|游泳|篮球|足球|乒乓球|运动|哑铃|跳绳|" +
              "护膝|运动鞋|健身服|蛋白粉|健身房") to "运动健康",

        // 养宠
        Regex("猫粮|狗粮|猫砂|兔砂|尿砂|宠物|猫|狗|兔|仓鼠|鸟粮|鱼食|猫爬架|" +
              "牵引绳|宠物玩具|驱虫") to "养宠",

        // 休闲娱乐
        Regex("玩具|积木|乐高|手办|盲盒|模型|游戏|点卡|steam|switch|电影|影院|" +
              "KTV|桌游|扑克|麻将|演唱会|门票|旅游|景区") to "休闲娱乐",

        // 应用充值
        Regex("话费|流量|充值|会员|视频会员|音乐会员|订阅|月卡|年卡|" +
              "腾讯视频|爱奇艺|优酷|B站|哔哩|网易云|QQ音乐|百度网盘|云盘") to "应用/充值",

        // 住房物业
        Regex("电费|水费|燃气|煤气|物业|网费|宽带|房租|租金|取暖|暖气|" +
              "电热毯|电褥|保洁|维修") to "住房/物业",

        // 送礼人情
        Regex("礼物|礼盒|鲜花|蛋糕(?!.*吃)|红包|送礼|人情|喜糖|伴手礼") to "送礼人情"
    )

    fun pickFromText(text: String): String {
        if (text.isBlank()) return "生活/日用"
        return rules.firstOrNull { it.first.containsMatchIn(text) }?.second ?: "生活/日用"
    }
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