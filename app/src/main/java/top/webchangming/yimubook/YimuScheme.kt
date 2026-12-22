package top.webchangming.yimubook

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.net.URLEncoder

/**
 * 用一木记账的 URL Scheme 直接记账。
 *
 * 参数（部分未在官方文档里，靠实测确认）：
 *   type=expense|income
 *   money=12.34
 *   asset=账户名
 *   parentCategory=一级分类     ← 关键，之前误用 category 所以不生效
 *   childCategory=二级分类
 *   time=yyyy-MM-dd HH:mm
 *   remark=备注
 *
 * 优点：不依赖 MCP 服务常驻、不需要鉴权，只要一木 App 在就能写。
 */
object YimuScheme {

    fun addBill(
        ctx: Context,
        amount: Double,
        account: String = "",
        parentCategory: String = "",
        childCategory: String = "",
        remark: String = "",
        type: String = "expense",
        time: String = ""
    ): Boolean {
        val money = String.format(java.util.Locale.CHINA, "%.2f", amount)
        val q = buildString {
            append("yimu://api/addbill?")
            append("type=").append(enc(type))
            append("&money=").append(enc(money))
            if (account.isNotBlank()) append("&asset=").append(enc(account))
            if (parentCategory.isNotBlank()) append("&parentCategory=").append(enc(parentCategory))
            if (childCategory.isNotBlank()) append("&childCategory=").append(enc(childCategory))
            if (time.isNotBlank()) append("&time=").append(enc(time))
            if (remark.isNotBlank()) append("&remark=").append(enc(remark))
        }
        return try {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(q)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            HookEntryBridge.log("scheme ok: $q")
            true
        } catch (e: Exception) {
            HookEntryBridge.log("scheme fail: ${e.message}")
            false
        }
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}