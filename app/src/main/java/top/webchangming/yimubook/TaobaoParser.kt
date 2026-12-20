package top.webchangming.yimubook

/**
 * 淘宝收银台 / 订单页解析。
 *
 * 数据来自实测（淘宝无障碍完整可读）：
 *
 * 【收银台弹窗】
 *   支付金额38.30元
 *   已选中,平安银行信用卡,尾号(6116),支付渠道说明内容: 银行卡渠道
 *   未选中,花呗,支付渠道说明内容: 信贷
 *   付款,付款金额38.30元人民币
 *
 * 【订单列表/详情】
 *   芬汀旗舰店
 *   德绒保暖背心女款秋冬内衣加绒加厚2026新款羊毛打底内搭贴身吊带
 *   ¥35.1
 *   肤粉[（1件装）];XL[（建议体重110-130斤）]
 *   已发货
 *   实付款
 */
object TaobaoParser {

    data class Cashier(
        val amount: Double,
        val account: String,     // 已映射成一木账户名
        val rawAccount: String
    )

    data class Order(
        val shop: String,
        val product: String,
        val amount: Double,
        val spec: String,
        val status: String
    )

    /** 是否是收银台弹窗 */
    fun isCashier(texts: List<String>): Boolean {
        val joined = texts.joinToString(" ")
        val hasAmount = Regex("""支付金额|付款金额|[¥￥]\s*\d+(\.\d{1,2})?""").containsMatchIn(joined)
        val hasPayBtn = texts.any { it.trim() == "付款" || it.startsWith("付款,付款金额") }
        val hasChannel = Regex("""银行卡|花呗|零钱|信用卡|余额""").containsMatchIn(joined)
        return hasAmount && hasPayBtn && hasChannel
    }

    /** 是否是订单详情页（不是列表） */
    fun isOrderPage(texts: List<String>): Boolean {
        val joined = texts.joinToString(" ")
        return joined.contains("实付款") && Regex("""[¥￥]\s*\d""").containsMatchIn(joined)
    }

    // ---------------- 收银台 ----------------

    fun parseCashier(texts: List<String>): Cashier? {
        // 金额：优先「支付金额38.30元」
        val amount = Regex("""(?:支付金额|付款金额)\s*([\d.]+)\s*元""")
            .find(texts.joinToString(" "))?.groupValues?.get(1)?.toDoubleOrNull()
            ?: Regex("""[¥￥]\s*(\d+(?:\.\d{1,2})?)""")
                .find(texts.joinToString(" "))?.groupValues?.get(1)?.toDoubleOrNull()
            ?: return null
        if (amount <= 0) return null

        // 账户：找「已选中」那条
        val selected = texts.firstOrNull { it.contains("已选中") }
            ?: texts.firstOrNull { Regex("""(银行卡|花呗|零钱)""").containsMatchIn(it) }
            ?: return Cashier(amount, "", "")

        val raw = selected.take(80)
        return Cashier(amount, mapAccount(raw), raw)
    }

    /** 界面账户 → 一木账本账户名 */
    private fun mapAccount(text: String): String = when {
        text.contains("花呗") -> "花呗"
        text.contains("平安") -> "平安银行信用卡"
        text.contains("招商") || text.contains("招行") -> "招商银行"
        text.contains("零钱") -> "微信钱包"
        text.contains("余额宝") || text.contains("余额") -> "支付宝"
        text.contains("民商") -> "民商银行"
        else -> ""
    }

    // ---------------- 订单页 ----------------

    fun parseOrder(texts: List<String>): Order? {
        // 金额：「实付款」后面那条，或任意 ¥ 数字
        val idx = texts.indexOfFirst { it.trim() == "实付款" }
        var amount: Double? = null
        if (idx >= 0) {
            texts.drop(idx + 1).take(2).forEach { n ->
                amount = Regex("""[¥￥]?\s*(\d+(?:\.\d{1,2})?)""").find(n.trim())
                    ?.groupValues?.get(1)?.toDoubleOrNull()
                if (amount != null) return@forEach
            }
        }
        if (amount == null) {
            amount = texts.mapNotNull {
                Regex("""[¥￥]\s*(\d+(?:\.\d{1,2})?)""").find(it)?.groupValues?.get(1)?.toDoubleOrNull()
            }.firstOrNull()
        }
        val amt = amount ?: return null
        if (amt <= 0) return null

        // 商品名：最长的中文行，排除状态词和规格
        val skipPrefix = listOf(
            "实付款", "已发货", "待发货", "已签收", "待收货", "退款", "评价",
            "退货宝", "价保", "假一赔", "查看物流", "确认收货", "催物流",
            "更多", "大促价保", "破损包退", "全部订单", "订单管理"
        )
        val product = texts
            .filter { t ->
                t.length in 8..100 &&
                        t.any { c -> c.code in 0x4E00..0x9FFF } &&
                        skipPrefix.none { t.startsWith(it) } &&
                        !t.startsWith("¥") && !t.contains("×")
            }
            .maxByOrNull { it.length } ?: ""

        // 店铺名：商品名前面最近的、像店铺名的那条（排除状态词）
        val shopSkip = listOf("已发货", "待发货", "已签收", "待收货", "待付款",
            "全部订单", "退款", "评价", "实付款", "更多", "返回", "订单管理")
        var shop = ""
        if (product.isNotBlank()) {
            val pi = texts.indexOf(product)
            for (k in pi - 1 downTo 0) {
                val c = texts[k]
                if (c.length in 2..24 && !c.contains("¥") &&
                    shopSkip.none { c.startsWith(it) } && c.any { ch -> ch.code in 0x4E00..0x9FFF }) {
                    shop = c; break
                }
            }
        }

        val spec = texts.firstOrNull { it.contains("×") || it.contains("装）") }?.take(60) ?: ""
        val status = texts.firstOrNull {
            Regex("""^(已发货|待发货|已签收|待收货|待付款|已收货)""").containsMatchIn(it)
        } ?: ""

        return Order(shop, product, amt, spec, status)
    }
}