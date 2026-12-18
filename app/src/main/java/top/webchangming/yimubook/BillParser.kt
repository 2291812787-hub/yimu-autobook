package top.webchangming.yimubook

/**
 * 从支付通知文本里提取账单要素。
 * 纯函数，不依赖 Android，方便单独测试。
 */
object BillParser {

    data class Parsed(
        val type: String,        // expense / income
        val amount: Double,
        val merchant: String,
        val category: String,    // 一级分类
        val subCategory: String, // 二级分类，可为空
        val raw: String
    )

    /** 清理系统拼接的噪音：[6条]、[2条] 前缀、重复段落 */
    private fun clean(text: String): String {
        var t = text
        // 去掉 [6条] 这类计数标记
        t = Regex("""\[\d+条\]""").replace(t, " ")
        // 去掉重复拼接：如果后半段完全等于前半段，只留一份
        val half = t.length / 2
        if (t.length > 20) {
            val a = t.substring(0, half).trim()
            val b = t.substring(half).trim()
            if (a == b) t = a
        }
        // 多个连续空白压成一个
        return t.replace(Regex("\\s+"), " ").trim()
    }

    /**
     * 金额提取，按可信度分级：
     * 1. 带货币标记（¥ ￥ RMB CNY $ 元）的数字 —— 最可信
     * 2. "消费/付款/支出/收入 + 数字" 结构
     * 3. 任意数字（兜底）
     * 明确排除"可用额度/余额/尾号/日期/时间"附近的数字。
     */
    private fun extractAmount(text: String): Double? {
        val num = """(\d{1,3}(?:,\d{3})+|\d+)(\.\d{1,2})?"""

        // 1) 带货币标记的数字最可信，先找它（屏蔽会被破坏，所以放最前）
        Regex("""(?:¥|￥|RMB|CNY)\s*$num""", RegexOption.IGNORE_CASE)
            .find(text)?.let { g ->
                val v = (g.groupValues[1].replace(",", "") + g.groupValues[2]).toDoubleOrNull()
                if (v != null && v > 0) return v
            }

        // 2) 数字 + 元
        Regex("""$num\s*元""").find(text)?.let { g ->
            val v = (g.groupValues[1].replace(",", "") + g.groupValues[2]).toDoubleOrNull()
            if (v != null && v > 0) return v
        }

        // 3) 动词 + 数字
        Regex("""(?:消费|付款|支付|扣款|扣费|支出|收入|入账|到账|收款|转出|转入)\s*[^\d]{0,6}$num""")
            .find(text)?.let { g ->
                val v = (g.groupValues[1].replace(",", "") + g.groupValues[2]).toDoubleOrNull()
                if (v != null && v > 0) return v
            }

        // 4) 兜底：挖掉额度/余额等干扰项，但只挖到最近的标点，绝不跨句
        val masked = Regex(
            """(?:可用额度|余额|积分|额度)[^，。；,;\d]{0,10}\d+(?:\.\d{1,2})?"""
        ).replace(text, " ")

        val cleaned = Regex("""\d{1,2}:\d{2}""").replace(masked, " ")
            .let { Regex("""\d{4}-\d{1,2}-\d{1,2}""").replace(it, " ") }
            .let { Regex("""\d{1,2}[月日]""").replace(it, " ") }

        Regex(num).find(cleaned)?.let { g ->
            val v = (g.groupValues[1].replace(",", "") + g.groupValues[2]).toDoubleOrNull()
            if (v != null && v > 0 && v < 1_000_000) return v
        }
        return null
    }

    private val incomeWords = listOf(
        "收款", "收入", "入账", "到账", "转账给你", "已收钱", "退款",
        "红包已存入", "收益", "利息", "工资", "返还", "存入"
    )

    private val expenseWords = listOf(
        "支付", "付款", "消费", "扣款", "扣费", "已付", "支出",
        "交易成功", "自动扣费", "购买", "刷卡"
    )

    // 商户 → 分类映射（按顺序命中）
    private val merchantRules: List<Triple<Regex, String, String>> = listOf(
        Triple(Regex("拼多多|淘宝|天猫|京东|唯品会|苏宁|抖音商城"),
            "生活/日用", "日用品"),
        Triple(Regex("美团|饿了么|肯德基|麦当劳|瑞幸|星巴克|餐|饭|火锅|奶茶|咖啡"),
            "食品餐饮", "晚餐"),
        Triple(Regex("滴滴|地铁|公交|打车|铁路|12306|加油|停车"),
            "出行交通", "打车"),
        Triple(Regex("话费|移动|联通|电信"),
            "应用/充值", "话费"),
        Triple(Regex("bilibili|哔哩|爱奇艺|腾讯视频|网易云|QQ音乐|会员"),
            "应用/充值", "会员(定期)"),
        Triple(Regex("药|医院|挂号|诊所"),
            "医疗保健", "买药"),
        Triple(Regex("影院|电影|游戏|KTV"),
            "休闲娱乐", "玩具"),
        Triple(Regex("电费|水费|燃气|物业|网费"),
            "住房/物业", "电费"),
        Triple(Regex("快递|顺丰|菜鸟|中通|圆通"),
            "生活/日用", "快递")
    )

    fun parse(title: String, text: String, pkg: String): Parsed? {
        val body = clean("$title $text")
        if (body.isEmpty()) return null

        val amount = extractAmount(body) ?: return null
        if (amount <= 0 || amount > 1_000_000) return null

        val hasIncome = incomeWords.any { body.contains(it) }
        val hasExpense = expenseWords.any { body.contains(it) }
        val type = when {
            hasIncome && !hasExpense -> "income"
            hasIncome && hasExpense -> {
                // 两者都有时不能只看谁在前：
                // "微信支付收款" 里"支付"是品牌词，真正的语义是"收款"。
                // 强信号优先：明确的收/支动词比品牌词可信。
                val strongIncome = listOf("收款", "入账", "到账", "已收钱", "退款", "返还", "存入")
                    .any { body.contains(it) }
                val strongExpense = listOf("消费", "扣款", "扣费", "支出", "转出", "刷卡")
                    .any { body.contains(it) }
                when {
                    strongIncome && !strongExpense -> "income"
                    strongExpense && !strongIncome -> "expense"
                    else -> {
                        val i = incomeWords.map { body.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: Int.MAX_VALUE
                        val e = expenseWords.map { body.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: Int.MAX_VALUE
                        if (i < e) "income" else "expense"
                    }
                }
            }
            else -> "expense"
        }

        val merchant = extractMerchant(title, text, pkg, body)

        val (cat, sub) = when (type) {
            "income" -> "营收" to ""
            else -> {
                val hit = merchantRules.firstOrNull { it.first.containsMatchIn(body) }
                if (hit != null) hit.second to hit.third else "生活/日用" to "日用品"
            }
        }

        return Parsed(type, amount, merchant, cat, sub, body)
    }

    private fun extractMerchant(title: String, text: String, pkg: String, body: String): String {
        // 短信/推送常见的商户表达
        val patterns = listOf(
            Regex("""向\s*(.{1,20}?)\s*(?:付款|转账|支付)"""),
            Regex("""在\s*(.{1,20}?)\s*(?:消费|支付|购买)"""),
            Regex("""(?:付款给|转账给|收款方[:：]?)\s*(.{1,20})"""),
            Regex("""【(.{1,20}?)】""")
        )
        for (p in patterns) {
            p.find(body)?.let {
                val v = it.groupValues[1].trim()
                // 【】里如果是银行名，说明是渠道不是商户
                if (v.isNotEmpty() && !v.contains("银行") && !Regex("""\d+条""").matches(v)) return v
            }
        }
        // 银行短信：标题就是银行名，商户未知
        return when (pkg) {
            "com.eg.android.AlipayGphone" -> "支付宝"
            "com.tencent.mm" -> "微信"
            "com.android.mms" -> {
                // 短信里的【银行名】是渠道不是商户，商户留空待用户补
                val bank = Regex("""【(.{2,10}?银行)】""").find(body)?.groupValues?.get(1)
                    ?: title.take(10)
                if (bank.isNotBlank() && bank != "银行短信") "$bank(商户待定)" else "商户待定"
            }
            else -> title.take(20)
        }
    }

    /** 去重指纹：金额+分钟级时间+商户 */
    fun fingerprint(p: Parsed, epochMinute: Long): String =
        "${p.type}|${"%.2f".format(p.amount)}|$epochMinute|${p.merchant}"
}