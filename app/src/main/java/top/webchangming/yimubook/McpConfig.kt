package top.webchangming.yimubook

import android.content.Context

/**
 * MCP 配置：地址和令牌可在 App 内修改并持久化。
 *
 * 为什么不能写死：手机换网（WiFi/热点/流量）IP 就变，
 * 写死会导致每次换网都得重新打包。
 */
object McpConfig {
    private const val PREF = "mcp"
    private const val KEY_URL = "url"
    private const val KEY_TOKEN = "token"

    /** 构建时注入的默认值 */
    private const val DEFAULT_URL = BuildConfig.MCP_URL
    private const val DEFAULT_TOKEN = BuildConfig.MCP_TOKEN

    fun url(ctx: Context): String = prefs(ctx).getString(KEY_URL, DEFAULT_URL) ?: DEFAULT_URL
    fun token(ctx: Context): String = prefs(ctx).getString(KEY_TOKEN, DEFAULT_TOKEN) ?: DEFAULT_TOKEN

    fun save(ctx: Context, url: String, token: String) {
        prefs(ctx).edit().putString(KEY_URL, url.trim()).putString(KEY_TOKEN, token.trim()).apply()
    }

    fun port(url: String): String =
        Regex("""(\d{2,5})(/|$)""").find(url.substringAfter("://", ""))?.groupValues?.get(1) ?: ""

    /** 常见候选地址：当前 WiFi 网关段 + 回环 */
    fun suggest(ctx: Context): List<String> {
        val out = mutableListOf<String>()
        out.add(url(ctx))
        out.add("http://127.0.0.1:8067/mcp")
        // 从当前 IP 推导同网段
        NetworkInfo.localIpv4()?.let { ip ->
            val prefix = ip.substringBeforeLast('.', "")
            if (prefix.isNotEmpty()) out.add("http://$prefix.1:8067/mcp")
        }
        return out.distinct()
    }

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
}

/** 读取本机 IPv4 */
object NetworkInfo {
    fun localIpv4(): String? = try {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<java.net.Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
            ?.hostAddress
    } catch (_: Exception) { null }
}