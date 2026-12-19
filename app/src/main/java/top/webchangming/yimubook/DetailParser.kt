package top.webchangming.yimubook

/**
 * 账单页解析：认「字段名 → 值」的配对结构，而不是猜哪个数字最大。
 *
 * 依据：一木能在地停留浏览微信「零钱明细」时弹框，是因为它认这套字段：
 *   当前状态   支付成功
 *   支付时间   2026年12月18日 17:11:33
 *   商品       浙CF15999
 *   商户全称   温州市鹿城区府学停车场
 *   支付方式   零钱
 *   交易单号   4500000620202612187872741174
 *
 * 支付宝、拼多多、银行 App 的账单详情页结构类似。
 * 只要凑出「金额 + 任一字段」，就能成账。
 */
object DetailParser {

    data class Detail(
        val amount: Double,
        val merchant: String,     // 商户全称/收单机构/店铺
        val product: String,      // 商品/备注
        val channel: String,      // 支付方式（零钱/花呗/银行卡）
        val status: String,       // 支付成功 等
        val tradeNo: String,      // 交易单号，用于去重
        val timeText: String,
        val type: String          // expense / income
    )

    /** 字段名 → 语义 */
    private val fieldNames = mapOf(
        "当前状态" to "status",
        "支付状态" to "status",
        "交易状态" to "status",
        "支付时间" to "time",
        "交易时间" to "time",
        "创建时间" to "time",
        "商品" to "product",
        "商品名称" to "product",
        "商品说明" to "product",
        "备注" to "product",
        "商户全称" to "merchant",
        "商户名称" to "merchant",
        "收款方" to "merchant",
        "收单机构" to "acquirer",
        "支付方式" to "channel",
        "付款方式" to "channel",
        "交易单号" to "tradeNo",
        "订单号" to "tradeNo",
        "交易号" to "tradeNo",
        "银行卡" to "channel",
        "付款方" to "payer"
    )

    /**
     * 把节点列表转成 字段名→值 映射。
     * 节点通常是：「字段名」「值」相邻排列。
     */
    private fun buildFields(texts: List<String>): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        for (i in texts.indices) {
            val t = texts[i].trim()
            // 形如 "支付时间  2026年..."（同一节点内含字段名+值）
            fieldNames.forEach { (name, key) ->
                if (t.startsWith(name)) {
                    val rest = t.removePrefix(name).trim().trim('：', ':')
                    if (rest.isNotEmpty()) map[key] = rest
                }
            }
            // 形如 "支付时间" 单独一行，值在下一行
            val exact = fieldNames[t]
            if (exact != null && i + 1 < texts.size) {
                val next = texts[i + 1].trim()
                if (next.isNotEmpty() && fieldNames[next] == null && next.length < 60) {
                    if (!map.containsKey(exact)) map[exact] = next
                }
            }
        }
        return map
    }

    /** 金额：详情页大号金额通常是独立节点，带负号或 ¥ */
    private fun extractAmount(texts: List<String>): Double? {
        val num = """(\d{1,3}(?:,\d{3})+|\d+)(\.\d{1,2})?"""

        // 1) 带符号的独立金额节点：「-30.00」「¥49.01」「+5.80」
        val signed = texts.mapNotNull { t ->
            Regex("""^\s*([-+])\s*[¥￥]?\s*$num\s*$""").find(t.trim())?.let { g ->
                val v = (g.groupValues[2].replace(",", "") + g.groupValues[3]).toDoubleOrNull()
                if (v != null && v > 0) Pair(v, g.groupValues[1]) else null
            }
        }
        // 有负号的优先（支出）
        signed.firstOrNull { it.second == "-" }?.let { return it.first }

        // 2) 「实付款/合计/应付 + 数字」
        for (t in texts) {
            Regex("""^\s*(?:实付款|实付|合计|应付|支付金额|订单金额|总计|金额)[^\d]{0,6}[¥￥]?\s*$num""")
                .find(t)?.let { g ->
                    val v = (g.groupValues[1].replace(",", "") + g.groupValues[2]).toDoubleOrNull()
                    if (v != null && v > 0) return v
                }
        }

        // 3) 纯 ¥ 金额
        val yen = texts.mapNotNull { t ->
            Regex("""[¥￥]\s*$num""").find(t)?.let { g ->
                (g.groupValues[1].replace(",", "") + g.groupValues[2]).toDoubleOrNull()
            }
        }.filter { it > 0 && it < 1_000_000 }
        if (yen.isNotEmpty()) return yen.first()

        return signed.firstOrNull()?.first
    }

    /** 判断这是不是账单详情页 */
    fun looksLikeDetail(texts: List<String>): Boolean {
        val joined = texts.joinToString(" ")
        // 有字段名结构，或有多个账单特征词
        val fieldHits = fieldNames.keys.count { joined.contains(it) }
        val strongWords = listOf(
            "支付成功", "交易成功", "当前状态", "交易单号", "商户全称",
            "支付时间", "收单机构", "支付方式", "实付款", "零钱明细",
            "账单详情", "交易详情"
        ).count { joined.contains(it) }
        return fieldHits >= 2 && strongWords >= 2
    }

    fun parse(pkg: String, texts: List<String>): Detail? {
        if (texts.isEmpty()) return null
        val fields = buildFields(texts)
        val amount = extractAmount(texts) ?: return null
        if (amount <= 0) return null

        val joined = texts.joinToString(" ")

        // 收入判断：有「收入」「收款」「入账」且没有「支出」
        val type = when {
            joined.contains("收入") && !joined.contains("支出") -> "income"
            fields["status"]?.contains("退款") == true -> "income"
            Regex("""^\s*\+""").containsMatchIn(texts.joinToString("\n")) -> "income"
            else -> "expense"
        }

        val merchant = fields["merchant"]?.takeIf { it.isNotBlank() }
            ?: fields["acquirer"]?.takeIf { it.isNotBlank() }
            ?: ""

        val product = fields["product"]?.takeIf { it.isNotBlank() }
            ?: pickProductFromNodes(texts)

        val channel = fields["channel"]?.takeIf { it.isNotBlank() } ?: ""

        return Detail(
            amount = amount,
            merchant = merchant,
            product = product,
            channel = channel,
            status = fields["status"] ?: "",
            tradeNo = fields["tradeNo"] ?: "",
            timeText = fields["time"] ?: "",
            type = type
        )
    }

    /** 没有「商品」字段时，从节点里挑标题式的长中文 */
    private fun pickProductFromNodes(texts: List<String>): String {
        val skip = listOf(
            "支付", "交易", "当前状态", "订单", "合计", "实付", "应付",
            "金额", "优惠", "查看", "返回", "完成", "成功", "详情", "明细"
        )
        return texts.map { it.trim() }
            .filter { t ->
                t.length in 6..90 &&
                        t.any { c -> c.code in 0x4E00..0x9FFF } &&
                        skip.none { t.startsWith(it) } &&
                        fieldNames[t] == null &&
                        !Regex("""^[-+¥￥\d\s.,元]+$""").matches(t)
            }
            .maxByOrNull { it.length } ?: ""
    }
}