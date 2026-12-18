package top.webchangming.yimubook

import android.app.Notification
import android.os.Bundle

/**
 * 通知内容提取 + 账户/渠道识别。
 *
 * 关键点（来自 AutoAccounting 源码实证）：
 *  - 大文本 EXTRA_BIG_TEXT 优先，它才是完整正文，商品名常在这里
 *  - 短信要从中提取"尾号xxxx"作为付款账户，否则账目对不上
 *  - 支付类通知要识别"零钱/余额/花呗/银行卡"作为账户
 */
object NoticeExtractor {

    /** 一木官方白名单：这些 App 会发带金额的通知，值得监听 */
    val whitelist = setOf(
        // 银行
        "cmb.pb", "com.icbc", "com.unionpay", "cn.gov.pbc.dcep",
        "com.eg.android.AlipayGphone", "com.tencent.mm",
        "com.android.mms", "com.android.phone",
        // 电商
        "com.xunmeng.pinduoduo", "com.taobao.taobao", "com.tmall.wireless",
        "com.jingdong.app.mall", "com.achievo.vipshop",
        "com.ss.android.ugc.aweme", "com.smile.gifmaker",
        // 外卖/本地
        "com.sankuai.meituan", "com.sankuai.waimai", "me.ele",
        "com.sdu.didi.psnger", "com.wudaokou.hippo",
        // 钱包
        "com.mipay.wallet", "com.huawei.wallet", "com.coloros.wallet",
        "com.vivo.wallet", "com.oppo.wallet"
    )

    data class Content(
        val title: String,
        val text: String,
        /** 短信这种 DATA 类型 */
        val isSms: Boolean
    )

    /**
     * 按 AutoAccounting 的优先级取正文：
     * BIG_TEXT > TEXT > SUB_TEXT。
     * 我之前的错误是只看 TEXT，所以拿不到完整商品名。
     */
    fun extract(extras: Bundle?): Content? {
        extras ?: return null
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()

        val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.joinToString("\n") { it.toString() }
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val sub = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()

        // 大文本最完整；多行文本（inbox 样式）次之
        val body = listOf(big, lines, text, sub)
            .filterNotNull()
            .filter { it.isNotBlank() }
            .maxByOrNull { it.length }
            ?: ""

        if (title.isBlank() && body.isBlank()) return null
        return Content(title, body, isSms = false)
    }

    /**
     * 从文本里识别付款账户。
     * 这是账目能对上的关键——空账户的账单没有意义。
     */
    fun extractAccount(text: String, pkg: String): String {
        // 1) 银行卡尾号：尾号6116 / 尾数6116 / (*6116) / 卡号后四位
        Regex("""(?:尾号|尾数为?|卡号后四位|卡号末四位|[*＊]{1,4})\s*[*＊]?\s*(\d{4})""")
            .find(text)?.let { return "银行卡${it.groupValues[1]}" }

        // 2) 完整卡名的显式表达
        Regex("""(?:从|由|使用|扣款账户)[:：]?\s*(.{2,12}?(?:银行|卡|钱包))""")
            .find(text)?.let { return it.groupValues[1].trim() }

        // 3) 支付渠道关键词
        val channels = listOf(
            "零钱通" to "微信零钱通",
            "零钱" to "微信零钱",
            "花呗" to "支付宝花呗",
            "借呗" to "支付宝借呗",
            "余额宝" to "支付宝余额宝",
            "信用卡" to "信用卡",
            "储蓄卡" to "储蓄卡",
            "云闪付" to "云闪付",
            "数字人民币" to "数字人民币"
        )
        channels.firstOrNull { text.contains(it.first) }?.let { return it.second }

        // 4) 按来源 App 兜底
        return when {
            pkg.contains("Alipay") -> "支付宝"
            pkg.contains("tencent.mm") -> "微信"
            pkg.contains("mipay") -> "小米钱包"
            pkg.contains("huawei") -> "华为钱包"
            pkg.contains("cmb.pb") -> "招商银行"
            pkg.contains("icbc") -> "工商银行"
            pkg.contains("unionpay") -> "云闪付"
            pkg.contains("mms") || pkg.contains("phone") -> "银行卡"
            else -> ""
        }
    }

    /** 银行/发信方名称，用作商户线索 */
    fun senderName(title: String, text: String): String {
        Regex("""【(.{2,12}?)】""").find(text)?.let { return it.groupValues[1] }
        return title.take(12)
    }
}