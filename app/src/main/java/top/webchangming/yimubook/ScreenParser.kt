package top.webchangming.yimubook

import android.graphics.Bitmap
import android.util.Log

/**
 * 从截图中提取账单信息。
 *
 * 关键设计：付款页面有很强的结构特征（"¥49.01"、"支付成功"、"实付款"），
 * 用规则 + 版面位置定位比通用 OCR 可靠。
 * OCR 引擎优先用系统自带的（无网络、无云依赖），失败再走其他。
 */
object ScreenParser {

    private const val TAG = "YimuAutoBook"

    data class Result(
        val amount: Double,
        val merchant: String,
        val product: String,
        val type: String,
        val rawText: String
    )

    /** 画面里出现这些词，说明很可能在支付/订单页 */
    private val payHints = listOf(
        "支付成功", "付款成功", "支付完成", "已付款", "实付款", "应付",
        "确认支付", "立即支付", "订单提交成功", "待发货", "合计"
    )

    fun looksLikePaymentPage(text: String): Boolean =
        payHints.any { text.contains(it) }

    /**
     * 金额优先级：
     * 1. "实付款 ¥49.01" / "合计 ¥49.01"
     * 2. 页面里最大的、带 ¥ 的数字（付款页上总金额最显眼）
     * 3. 任意 ¥ 数字
     */
    fun extractAmount(text: String): Double? {
        val num = """(\d{1,3}(?:,\d{3})+|\d+)(\.\d{1,2})?"""

        // 1) 强语义前缀
        Regex("""(?:实付款|合计|应付|支付金额|订单金额)[^\d¥￥]{0,8}[¥￥]?\s*$num""")
            .find(text)?.let { g ->
                return (g.groupValues[1].replace(",", "") + g.groupValues[2])
                    .toDoubleOrNull()?.takeIf { it > 0 }
            }

        // 2) 所有 ¥ 开头的数字，取最大的（付款页总价最大）
        val all = Regex("""[¥￥]\s*$num""").findAll(text).mapNotNull { g ->
            (g.groupValues[1].replace(",", "") + g.groupValues[2]).toDoubleOrNull()
        }.filter { it > 0 && it < 1_000_000 }.toList()

        if (all.isNotEmpty()) return all.max()
        return null
    }

    /**
     * 商品名：付款页里最长的那行中文，
     * 排除"支付成功""确认支付"这类按钮和提示语。
     */
    fun extractProduct(text: String): String {
        val skipWords = listOf(
            "支付", "付款", "确认", "取消", "返回", "订单", "合计", "实付",
            "金额", "优惠", "钱包", "银行卡", "余额", "请", "成功", "完成"
        )
        return text.lines()
            .map { it.trim() }
            .filter { line ->
                line.length in 4..60 &&
                        line.any { it.code in 0x4E00..0x9FFF } &&
                        skipWords.none { line.startsWith(it) } &&
                        !line.all { it.isDigit() || it in "¥￥.元 " }
            }
            .maxByOrNull { it.length }
            ?: ""
    }

    fun extractMerchant(pkgName: String, text: String): String = when {
        pkgName.startsWith("com.xunmeng.pinduoduo") -> "拼多多"
        pkgName.startsWith("com.taobao") || pkgName.startsWith("com.tmall") -> "淘宝"
        pkgName.startsWith("com.jingdong") -> "京东"
        pkgName.startsWith("com.eg.android.AlipayGphone") -> "支付宝"
        pkgName.startsWith("com.tencent.mm") -> "微信"
        pkgName.startsWith("com.sankuai") || pkgName.startsWith("me.ele") -> "外卖"
        text.contains("美团") -> "美团"
        text.contains("饿了么") -> "饿了么"
        else -> "商户待定"
    }

    fun parse(bitmap: Bitmap, pkgName: String): Result? {
        val text = OcrEngine.recognize(bitmap) ?: return null
        if (text.isBlank()) return null

        val amount = extractAmount(text) ?: return null
        return Result(
            amount = amount,
            merchant = extractMerchant(pkgName, text),
            product = extractProduct(text),
            type = if (text.contains("收款") || text.contains("到账")) "income" else "expense",
            rawText = text
        )
    }
}