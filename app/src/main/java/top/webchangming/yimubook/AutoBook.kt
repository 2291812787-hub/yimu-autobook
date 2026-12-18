package top.webchangming.yimubook

import android.util.Log
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * 账单汇聚与落账。
 *
 * 主路径：无障碍读屏（节点文本，准确、无 OCR 误差）
 * 辅路径：通知（商户/账户）+ 银行短信（金额最权威）
 *
 * 三路凑齐 8 秒窗口后落账；账户必填，否则账目对不上。
 */
object AutoBook {

    private const val TAG = "YimuAutoBook"
    private const val WINDOW_SEC = 6L
    private const val COOLDOWN_MS = 8_000L

    @Volatile var lastResult: String = "尚未触发"
    @Volatile var lastDetail: String = ""
    @Volatile var pendingCount: Int = 0

    private val sched = Executors.newSingleThreadScheduledExecutor()
    private val lastFire = AtomicLong(0)

    /** 无障碍读到付款页 */
    fun onScreenText(pkg: String, texts: List<String>) {
        val now = System.currentTimeMillis()
        if (now - lastFire.get() < COOLDOWN_MS) return
        lastFire.set(now)

        val parsed = NodeParser.parse(pkg, texts) ?: return
        // 商品名 / 金额都没有意义时不要
        if (parsed.amount <= 0) return

        val sig = BillFusion.Signal(
            source = "screen",
            amount = parsed.amount,
            merchant = parsed.merchant,
            product = parsed.product,
            type = parsed.type,
            raw = texts.take(40).joinToString(" | ")
        )
        lastResult = "读屏 ¥${parsed.amount} ${parsed.merchant}"
        lastDetail = "商品: ${parsed.product.ifBlank { "(未识别)" }}\n包名: $pkg"

        val merged = BillFusion.add(sig)
        if (merged != null) settle(merged) else scheduleFlush()
    }

    /** 无障碍读不到、靠通知补 */
    fun onNotificationSignal(sig: BillFusion.Signal) {
        val merged = BillFusion.add(sig)
        if (merged != null) settle(merged) else scheduleFlush()
    }

    private fun scheduleFlush() {
        sched.schedule({
            BillFusion.flush()?.let { settle(it) }
        }, WINDOW_SEC, TimeUnit.SECONDS)
    }

    private fun settle(m: BillFusion.Merged) {
        if (m.amount <= 0) return

        val cat = Category.pick(m)
        val acct = AccountMapper.resolve(m.channel, m.raw)

        // 账户找不到就先暂存，绝不写一条无账户的账
        if (acct.isBlank()) {
            PendingStore.add(m, cat)
            pendingCount = PendingStore.size()
            lastResult = "已识别 ¥${m.amount}，账户未匹配 → 暂存待补"
            lastDetail = "商品: ${m.product.ifBlank { "(无)" }}\n渠道: ${m.channel.ifBlank { "(未知)" }}\n" +
                    "需要把尾号/银行映射到账本账户"
            return
        }

        val remark = buildString {
            if (m.product.isNotBlank()) append(m.product)
            if (m.channel.isNotBlank()) { if (isNotEmpty()) append(" · "); append(m.channel) }
            if (isEmpty() && m.merchant.isNotBlank()) append(m.merchant)
        }.take(120)

        val args = JSONObject().apply {
            put("amount", m.amount)
            put("type", m.type)
            put("category", cat)
            put("account", acct)      // 必须有
            put("remark", remark)
        }

        try {
            val r = McpClient(token = BuildConfig.MCP_TOKEN).callTool("add_bill", args)
            if (r.optBoolean("success", false)) {
                val realAcct = r.optString("account").takeIf { it.isNotBlank() && it != "null" } ?: acct
                lastResult = "✓ ¥${m.amount} → $cat / $realAcct"
                lastDetail = "商品: ${m.product.ifBlank { "(无)" }}\n" +
                        "商户: ${m.merchant.ifBlank { "(无)" }}\n" +
                        "账户: $realAcct\n来源: ${m.sources.joinToString("+")}"
            } else {
                lastResult = "写入被拒: ${r.optString("message").take(80)}"
            }
        } catch (e: Exception) {
            PendingStore.add(m, cat)
            pendingCount = PendingStore.size()
            lastResult = "已暂存（${e.javaClass.simpleName}）"
        }
    }

    fun flushPending(): Int {
        val n = PendingStore.drain { m, cat ->
            val acct = AccountMapper.resolve(m.channel, m.raw)
            if (acct.isBlank()) return@drain JSONObject().put("success", false)
            val args = JSONObject().apply {
                put("amount", m.amount)
                put("type", m.type)
                put("category", cat)
                put("account", acct)
                put("remark", (m.product + " · " + m.merchant).trim(' ', '·').take(120))
            }
            McpClient(token = BuildConfig.MCP_TOKEN).callTool("add_bill", args)
        }
        pendingCount = PendingStore.size()
        return n
    }
}