package top.webchangming.yimubook

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 用 DeepSeek 把「界面文字」判断成一笔账。
 *
 * 只发文本，不发图片 —— DeepSeek 不支援图片，但读文字足够准。
 * 返回严格 JSON，字段：amount / merchant / category / type / remark
 */
object DeepSeek {

    data class Result(
        val amount: Double,
        val merchant: String,
        val category: String,
        val type: String,
        val account: String,
        val remark: String
    ) {
        val summary: String
            get() = "¥$amount · $merchant · $category"
    }

    private const val URL_API = "https://api.deepseek.com/chat/completions"
    private const val MODEL = "deepseek-chat"

    /** 一木的 14 个一级分类，必须原样返回其中之一 */
    private val CATEGORIES = listOf(
        "食品餐饮", "应用/充值", "生活/日用", "服饰/个护", "文体/教育",
        "出行交通", "运动健康", "养宠", "医疗保健", "休闲娱乐",
        "住房/物业", "送礼人情", "设备/设施", "理财亏损"
    )

    /** 订单状态词，绝不能出现在备注里 */
    private val STATUS_WORDS = listOf(
        "待付款", "待发货", "待收货", "已发货", "已签收", "待评价", "待确认收货",
        "退款", "售后", "确认收货", "交易成功", "已收货", "退货宝", "价保",
        "假一赔四", "15天价保", "破损包退", "查看物流", "催物流", "更多", "全部订单"
    )

    /**
     * 本地从界面文字里取「实付款」金额 —— 比让 AI 算更可靠。
     * 匹配：实付款¥189 / 实付款 ￥189.00 / 实付款189元
     */
    fun extractPaidAmount(text: String): Double? {
        val patterns = listOf(
            Regex("""实付款[^\d¥￥]{0,6}[¥￥]?\s*(\d+(?:\.\d{1,2})?)"""),
            Regex("""实付[^\d¥￥]{0,6}[¥￥]?\s*(\d+(?:\.\d{1,2})?)"""),
            Regex("""支付金额\s*(\d+(?:\.\d{1,2})?)\s*元"""),
            Regex("""付款金额\s*(\d+(?:\.\d{1,2})?)\s*元""")
        )
        for (p in patterns) {
            p.find(text)?.let {
                val v = it.groupValues[1].toDoubleOrNull()
                if (v != null && v > 0) return v
            }
        }
        return null
    }

    fun cleanRemark(text: String): String {
        var t = text
        STATUS_WORDS.forEach { w -> t = t.replace(w, "") }
        return t.replace(Regex("""[,，、\s]+"""), " ").trim()
    }

    fun analyze(screenText: String): Result? {
        val key = DeepSeekKey.get()
        if (key.isBlank()) {
            HookEntryBridge.log("DeepSeek key 未配置")
            return null
        }

        val prompt = """
你是记账助手。下面是一个手机界面的全部文字，请判断这是一笔什么账。

要求：
1. 只返回 JSON，不要任何解释
2. 字段：amount(数字,元) / merchant(商户名) / category(必须是下面列表之一) / type(expense或income) / account(支付方式) / remark(简短备注)
3. category 只能从这些里面选：${CATEGORIES.joinToString("、")}
4. 如果看不出是一笔已经发生的消费，amount 返回 0
5. account 从文字里找支付方式（如"平安银行信用卡(6116)"填"平安银行信用卡"，"零钱"填"微信钱包"，"花呗"填"花呗"）
8. 【金额规则·最重要】只认"实付款"/"实付"/"实付款¥X"/"支付金额X元"后面那个数字。
   禁止自己计算！禁止用"商品总价"、"原价"、"优惠"相减！
   例：页面出现 商品总价¥258、店铺优惠-¥69、实付款¥189 → amount 必须是 189，不是 225.5，不是 258
6. merchant 填店铺或商户名（如"芬汀旗舰店"、"美团"、"肯德基"）
7. remark 只填商品本身，不要带订单状态词
   ✅ 正确：「德绒保暖背心女款」「小米杂粮馒头」
   ❌ 错误：「待发货 德绒保暖背心」「已签收,待确认收货 小米馒头」
   必须剔除这些词：待付款/待发货/待收货/已发货/已签收/待评价/退款/售后/确认收货/交易成功/已收货

界面文字：
$screenText
""".trimIndent()

        return try {
            val body = JSONObject().apply {
                put("model", MODEL)
                put("messages", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "user"); put("content", prompt)
                    })
                })
                put("temperature", 0)
                put("max_tokens", 300)
            }.toString()

            val conn = (URL(URL_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8000
                readTimeout = 20000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $key")
            }
            conn.outputStream.use { it.write(body.toByteArray()) }
            val resp = conn.inputStream.bufferedReader().readText()

            val content = JSONObject(resp)
                .getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content")

            HookEntryBridge.log("DS 原始返回: ${content.take(200)}")

            val json = content.substring(
                content.indexOf('{'),
                content.lastIndexOf('}') + 1
            )
            val o = JSONObject(json)
            // 本地校验：页面里有「实付款」就用本地取的值，覆盖 AI 的判断
            val localPaid = extractPaidAmount(screenText)
            var amount = o.optDouble("amount", 0.0)
            if (localPaid != null && localPaid > 0) {
                if (kotlin.math.abs(amount - localPaid) > 0.01) {
                    HookEntryBridge.log("金额纠正: AI=$amount → 实付款=$localPaid")
                }
                amount = localPaid
            }
            if (amount <= 0) return null

            val cat = o.optString("category").let {
                if (it in CATEGORIES) it else "生活/日用"
            }

            Result(
                amount = amount,
                merchant = o.optString("merchant").take(30),
                category = cat,
                type = o.optString("type", "expense"),
                account = o.optString("account").take(30),
                remark = cleanRemark(o.optString("remark")).ifBlank {
                    cleanRemark(o.optString("merchant")).take(30)
                }
            )
        } catch (e: Exception) {
            HookEntryBridge.log("DS 调用失败: ${e.javaClass.simpleName} ${e.message}")
            null
        }
    }
}

/** DeepSeek key 的读取：优先配置文件，其次环境变量 */
object DeepSeekKey {
    private const val CFG = "/data/local/tmp/yimubook_ds.txt"

    fun get(): String {
        runCatching {
            val f = java.io.File(CFG)
            if (f.exists()) {
                val k = f.readText().trim()
                if (k.isNotBlank()) return k
            }
        }
        return System.getenv("DEEPSEEK_API_KEY").orEmpty()
    }
}
