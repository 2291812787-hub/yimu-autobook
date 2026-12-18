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

    // 金额：支持 12.34 / 12 / 1,234.56
    private val amountRe = Regex("""(?:¥|￥|RMB)?\s*(\d{1,3}(?:,\d{3})+|\d+)(\.\d{1,2})?""")

    private val incomeWords = listOf(
        "收款", "收入", "入账", "到账", "转账给你", "已收钱", "退款",
        "红包已存入", "收益", "利息", "工资", "返还"
    )

    private val expenseWords = listOf(
        "支付", "付款", "消费", "扣款", "扣费", "已付", "支出",
        "交易成功", "自动扣费", "购买"
    )

    // 商户 → 分类映射（按顺序命中）
    private val merchantRules: List<Triple<Regex, String, String>> = listOf(
        Triple(Regex("美团|饿了么|肯德基|麦当劳|瑞幸|星巴克|餐|饭|food|火锅|奶茶|咖啡"),
            "食品餐饮", "晚餐"),
        Triple(Regex("滴滴|地铁|公交|打车|铁路|12306|加油|停车"),
            "出行交通", "打车"),
        Triple(Regex("淘宝|天猫|拼多多|京东|唯品会|苏宁"),
            "生活/日用", "日用品"),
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
        val body = "$title $text".trim()
        if (body.isEmpty()) return null

        // 至少要有金额，且金额不能是明显无关的数字
        val m = amountRe.find(body) ?: return null
        val amount = (m.groupValues[1].replace(",", "") + m.groupValues[2]).toDoubleOrNull()
            ?: return null
        if (amount <= 0 || amount > 1_000_000) return null

        // 判断方向
        val hasIncome = incomeWords.any { body.contains(it) }
        val hasExpense = expenseWords.any { body.contains(it) }
        val type = when {
            hasIncome && !hasExpense -> "income"
            hasIncome && hasExpense -> if (body.indexOf("收") in 0..3) "income" else "expense"
            else -> "expense"
        }

        // 商户：优先取标题里第一个有意义的片段
        val merchant = extractMerchant(title, text, pkg)

        val (cat, sub) = when (type) {
            "income" -> "营收" to ""
            else -> {
                val hit = merchantRules.firstOrNull { it.first.containsMatchIn(body) }
                if (hit != null) hit.second to hit.third else "生活/日用" to "日用品"
            }
        }

        return Parsed(type, amount, merchant, cat, sub, body)
    }

    private fun extractMerchant(title: String, text: String, pkg: String): String {
        // 形如 "向 XX 付款" / "XX 收款" / "在 XX 消费"
        val patterns = listOf(
            Regex("""向\s*(.{1,20}?)\s*(?:付款|转账)"""),
            Regex("""在\s*(.{1,20}?)\s*(?:消费|支付)"""),
            Regex("""(?:付款给|转账给)\s*(.{1,20})"""),
            Regex("""\[(.{1,20}?)\]""")
        )
        for (p in patterns) {
            p.find(text)?.let { return it.groupValues[1].trim() }
            p.find(title)?.let { return it.groupValues[1].trim() }
        }
        return when (pkg) {
            "com.eg.android.AlipayGphone" -> "支付宝"
            "com.tencent.mm" -> "微信"
            "com.android.mms" -> "银行短信"
            else -> title.take(20)
        }
    }

    /** 去重指纹：金额+分钟级时间+商户 */
    fun fingerprint(p: Parsed, epochMinute: Long): String =
        "${p.type}|${"%.2f".format(p.amount)}|$epochMinute|${p.merchant}"
}