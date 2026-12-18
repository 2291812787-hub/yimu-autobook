package top.webchangming.yimubook

/**
 * 从无障碍节点文本里提取账单要素。
 *
 * 相比截图 OCR 的优势：文本是准确的字符串，没有识别误差；
 * 且节点有层级结构，能判断"哪个数字是总价"。
 */
object NodeParser {

    data class Result(
        val amount: Double,
        val product: String,
        val merchant: String,
        val type: String
    )

    private val payHints = listOf(
        "支付成功", "付款成功", "支付完成", "已付款", "实付款", "应付",
        "确认支付", "立即支付", "订单提交成功", "合计", "去支付"
    )

    fun looksLikePayPage(text: String): Boolean =
        payHints.any { text.contains(it) }

    /** 金额：优先语义前缀，其次 ¥ 标记，最后裸数字 */
    fun extractAmount(texts: List<String>): Double? {
        val num = """(\d{1,3}(?:,\d{3})+|\d+)(\.\d{1,2})?"""

        // 1) 同一节点里带语义词 + 数字（"实付款 ¥14.30"）
        for (t in texts) {
            Regex("""^\s*(?:实付款|合计|应付|支付金额|订单金额|总计)[^\d]{0,6}[¥￥]?\s*$num""")
                .find(t)?.let { g ->
                    val v = (g.groupValues[1].replace(",", "") + g.groupValues[2]).toDoubleOrNull()
                    if (v != null && v > 0) return v
                }
        }

        // 1b) 语义词独占一行，金额在相邻节点
        for ((i, t) in texts.withIndex()) {
            val label = t.trim()
            if (label == "实付款" || label == "合计" || label == "应付" || label == "实付金额") {
                // 只看紧邻的几个节点，避免跨到"商品总价"
                texts.drop(i + 1).take(3).forEach { n ->
                    Regex("""^\s*[¥￥]?\s*$num\s*元?\s*$""").find(n.trim())?.let { g ->
                        val v = (g.groupValues[1].replace(",", "") + g.groupValues[2]).toDoubleOrNull()
                        if (v != null && v > 0) return v
                    }
                }
            }
        }

        // 2) 单独的金额节点："¥49.01" 或 "-¥49.01"
        val withSymbol = texts.mapNotNull { t ->
            Regex("""^[¥￥]?\s*$num\s*元?$""").find(t.trim())?.let { g ->
                (g.groupValues[1].replace(",", "") + g.groupValues[2]).toDoubleOrNull()
            }
        }.filter { it > 0 && it < 1_000_000 }
        if (withSymbol.isNotEmpty()) return withSymbol.max()

        // 3) 文本里嵌着 ¥ 的数字
        val embedded = texts.flatMap { t ->
            Regex("""[¥￥]\s*$num""").findAll(t).mapNotNull { g ->
                (g.groupValues[1].replace(",", "") + g.groupValues[2]).toDoubleOrNull()
            }.filter { it > 0 && it < 1_000_000 }.toList()
        }
        return embedded.maxOrNull()
    }

    /**
     * 商品名：节点里最长的那条商品描述。
     * 电商的商品标题通常长这样："买2件:四提装[臻柔本色纸]最划算 优先发货"
     */
    fun extractProduct(texts: List<String>): String {
        val skip = listOf(
            "支付", "付款", "确认", "取消", "返回", "订单", "合计", "实付", "应付",
            "金额", "优惠", "钱包", "银行", "卡", "余额", "请", "成功", "完成",
            "立即", "查看", "评价", "物流", "客服", "分享"
        )
        return texts
            .map { it.trim() }
            .filter { t ->
                t.length in 6..80 &&
                        t.any { c -> c.code in 0x4E00..0x9FFF } &&
                        skip.none { t.startsWith(it) } &&
                        !Regex("""^[¥￥\d\s.,\-元]+$""").matches(t)
            }
            .maxByOrNull { it.length }
            ?: ""
    }

    fun extractMerchant(texts: List<String>, pkg: String): String = when {
        pkg.contains("pinduoduo") -> "拼多多"
        pkg.contains("taobao") || pkg.contains("tmall") -> "淘宝"
        pkg.contains("jingdong") -> "京东"
        pkg.contains("vipshop") -> "唯品会"
        pkg.contains("waimai") -> "美团外卖"
        pkg.contains("sankuai") -> "美团"
        pkg == "me.ele" || pkg.contains("ele") -> "饿了么"
        pkg.contains("didi") -> "滴滴"
        pkg.contains("Alipay") -> "支付宝"
        pkg.contains("tencent.mm") -> "微信"
        pkg.contains("mipay") -> "小米钱包"
        else -> ""
    }

    fun parse(pkg: String, texts: List<String>): Result? {
        val all = texts.joinToString(" ")
        if (texts.isEmpty()) return null

        val amount = extractAmount(texts) ?: return null
        val type = when {
            all.contains("收款") || all.contains("已到账") || all.contains("收入") -> "income"
            else -> "expense"
        }
        return Result(
            amount = amount,
            product = extractProduct(texts),
            merchant = extractMerchant(texts, pkg),
            type = type
        )
    }
}