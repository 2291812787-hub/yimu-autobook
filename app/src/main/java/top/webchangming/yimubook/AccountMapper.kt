package top.webchangming.yimubook

/**
 * 把识别出的渠道/尾号，映射到一木账本里真实存在的账户名。
 *
 * 这是账目能对上的关键：add_bill 的 account 必须是账本里已有的名字，
 * 否则要么写入失败，要么落成空账户。
 */
object AccountMapper {

    /** 一木当前账本里的可用账户（可被设置覆盖） */
    @Volatile
    var knownAccounts: Set<String> = setOf(
        "支付宝", "微信钱包", "平安银行信用卡", "招商银行",
        "民商银行", "现金", "花呗", "理发vip"
    )

    /** 尾号 → 账户名。用户可自行补充 */
    @Volatile
    var tailMap: Map<String, String> = mapOf(
        "6116" to "平安银行信用卡",
        "1234" to "招商银行"
    )

    /**
     * 电商默认账户：订单缓存里没有卡号，
     * 只能按用户设定的默认卡落账（可在 App 内修改）。
     */
    @Volatile
    var defaultCard: String = "平安银行信用卡"

    /** 电商平台 → 默认账户 */
    fun defaultFor(merchant: String): String {
        val acc = defaultCard
        return if (acc in knownAccounts) acc else ""
    }

    /** 银行名 → 账户名 */
    private val bankMap = mapOf(
        "平安" to "平安银行信用卡",
        "招商" to "招商银行",
        "招行" to "招商银行",
        "民商" to "民商银行",
        "工商" to "工商银行",
        "建设" to "建设银行"
    )

    /**
     * 解析账户：
     * 1) 尾号精确匹配
     * 2) 渠道关键词（支付宝/微信/花呗）
     * 3) 银行名匹配
     * 4) 都不中返回空串——宁可不填，也不乱填错账户
     */
    fun resolve(accountHint: String, rawText: String): String {
        // 1) 尾号
        Regex("""(?:尾号|尾数|[*＊]{1,4})\s*[*＊]?\s*(\d{4})""")
            .find(rawText + " " + accountHint)?.let { m ->
                tailMap[m.groupValues[1]]?.let { return it }
            }

        // 2) 已直接是账本里的名字
        if (accountHint in knownAccounts) return accountHint

        // 3) 渠道关键词
        val text = accountHint + " " + rawText
        when {
            text.contains("零钱") -> return "微信钱包".takeIf { it in knownAccounts } ?: ""
            text.contains("花呗") -> return "花呗".takeIf { it in knownAccounts } ?: ""
            text.contains("微信") -> return "微信钱包".takeIf { it in knownAccounts } ?: ""
            text.contains("支付宝") -> return "支付宝".takeIf { it in knownAccounts } ?: ""
        }

        // 4) 银行名
        bankMap.entries.firstOrNull { text.contains(it.key) }?.let {
            if (it.value in knownAccounts) return it.value
        }

        // 5) 部分匹配已有账户名
        knownAccounts.firstOrNull { it.isNotBlank() && text.contains(it) }?.let { return it }

        return ""
    }
}