package top.webchangming.yimubook

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * 一木记账的 URL Scheme 写入通道。
 *
 * 官方文档：yimu://api/addbill?type=expense&money=..&asset=..&time=..&remark=..
 *
 * 优点（相对 MCP）：
 *   - 不依赖一木的 MCP 服务常驻
 *   - 不需要鉴权 token
 *   - 只要一木 App 在，就能记账
 *
 * 实测限制：带 category 参数会导致整体写入失败，所以分类靠 MCP 事后补正。
 */
object YimuScheme {

    fun addBill(
        amount: Double,
        account: String,
        category: String,
        remark: String,
        time: String
    ): Boolean {
        val ctx = runCatching { App.get() }.getOrNull() ?: return false
        val money = String.format(java.util.Locale.CHINA, "%.2f", amount)

        val url = buildString {
            append("yimu://api/addbill?")
            append("type=expense")
            append("&money=").append(money)
            if (account.isNotBlank()) append("&asset=").append(enc(account))
            append("&time=").append(enc(time.replace(' ', '+')))
            append("&remark=").append(enc(remark))
        }

        HookEntryBridge.log("scheme: $url")
        return try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(i)
            true
        } catch (e: Exception) {
            HookEntryBridge.log("scheme failed: ${e.javaClass.simpleName} ${e.message}")
            false
        }
    }

    private fun enc(s: String): String =
        java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}