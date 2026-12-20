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
            val amount = o.optDouble("amount", 0.0)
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
                remark = o.optString("remark").ifBlank {
                    o.optString("merchant").take(30)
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
