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

    /**
     * 候选地址：同一台手机上永远优先回环，
     * 它不受换网影响，是一木 MCP 最稳的入口。
     */
    fun candidates(ctx: Context): List<String> {
        val saved = prefs(ctx).getString(KEY_URL, "") ?: ""
        val out = mutableListOf<String>()
        if (saved.isNotBlank()) out.add(saved)
        out.add("http://127.0.0.1:8067/mcp")
        out.add("http://localhost:8067/mcp")
        out.add(DEFAULT_URL)
        // 当前网络接口 IP（回环不通时的备选）
        NetworkInfo.allIpv4().forEach { out.add("http://$it:8067/mcp") }
        return out.distinct()
    }

    fun url(ctx: Context): String {
        val saved = prefs(ctx).getString(KEY_URL, "") ?: ""
        return saved.ifBlank { "http://127.0.0.1:8067/mcp" }
    }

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

/** 读取本机 IPv4 列表 */
object NetworkInfo {
    fun localIpv4(): String? = allIpv4().firstOrNull()

    fun allIpv4(): List<String> = try {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<java.net.Inet4Address>()
            .filter { !it.isLoopbackAddress && !it.isAnyLocalAddress }
            .mapNotNull { it.hostAddress }
            .distinct()
    } catch (_: Exception) { emptyList() }
}