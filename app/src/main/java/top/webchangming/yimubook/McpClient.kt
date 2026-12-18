package top.webchangming.yimubook

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 一木记账 MCP 的最小客户端。
 * 走 Streamable HTTP（JSON-RPC 2.0），同步 POST。
 */
class McpClient(
    private val baseUrl: String = BuildConfig.MCP_URL,
    private val token: String = ""
) {
    private val json = "application/json".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    private var id = 0

    private fun post(method: String, params: JSONObject): JSONObject {
        val body = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", ++id)
            put("method", method)
            put("params", params)
        }.toString()

        val req = Request.Builder()
            .url(baseUrl)
            .post(body.toRequestBody(json))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .apply { if (token.isNotEmpty()) header("Authorization", "Bearer $token") }
            .build()

        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw McpException("HTTP ${resp.code}: ${text.take(200)}")
            }
            // 服务端可能回 SSE 帧，剥掉 data: 前缀取最后一个 JSON
            val payload = if (text.trimStart().startsWith("data:")) {
                text.lines().filter { it.startsWith("data:") }
                    .map { it.removePrefix("data:").trim() }
                    .lastOrNull() ?: text
            } else text

            val root = JSONObject(payload)
            root.optJSONObject("error")?.let {
                throw McpException(it.optString("message", "JSON-RPC error"))
            }
            return root.getJSONObject("result")
        }
    }

    fun initialize(): JSONObject = post("initialize", JSONObject().apply {
        put("protocolVersion", "2024-11-05")
        put("capabilities", JSONObject())
        put("clientInfo", JSONObject().apply {
            put("name", "yimu-autobook")
            put("version", "0.1")
        })
    })

    fun callTool(name: String, args: JSONObject = JSONObject()): JSONObject {
        val result = post("tools/call", JSONObject().apply {
            put("name", name)
            put("arguments", args)
        })
        if (result.optBoolean("isError", false)) {
            val msg = result.optJSONArray("content")?.optJSONObject(0)?.optString("text")
                ?: "工具返回错误"
            throw McpException(msg)
        }
        return result.optJSONObject("structuredContent") ?: result
    }

    /** 探活 + 拉总览，返回可读结果 */
    fun ping(): Boolean = try { initialize(); true } catch (_: Exception) { false }

    fun probe(): ProbeResult {
        return try {
            initialize()
            val overview = callTool("get_overview")
            ProbeResult(
                ok = true,
                message = buildString {
                    append("MCP 连通  ").append(baseUrl).append('\n')
                    append("账本: ").append(overview.optString("book_name")).append('\n')
                    append("今日: ").append(overview.optString("today")).append('\n')
                    val today = overview.optJSONObject("today_summary")
                    if (today != null) {
                        append("支出 ").append(today.optDouble("expense"))
                            .append(" / 收入 ").append(today.optDouble("income")).append('\n')
                    }
                    val month = overview.optJSONObject("this_month")
                    if (month != null) {
                        append("本月支出 ").append(month.optDouble("expense"))
                            .append(" / 收入 ").append(month.optDouble("income"))
                    }
                }.trim(),
                raw = overview.toString()
            )
        } catch (e: Exception) {
            ProbeResult(false, "连接失败: ${e.javaClass.simpleName}: ${e.message}", "")
        }
    }
    companion object {
        /**
         * 自动找到可用的 MCP 地址。
         * 同一台手机上 127.0.0.1 永远有效；换网只需重新探测，不用用户填 IP。
         */
        fun discover(ctx: android.content.Context): Pair<McpClient, String>? {
            val token = McpConfig.token(ctx)
            for (url in McpConfig.candidates(ctx)) {
                val c = McpClient(baseUrl = url, token = token)
                if (c.ping()) {
                    McpConfig.save(ctx, url, token)
                    return c to url
                }
            }
            return null
        }
    }
}

class McpException(message: String) : Exception(message)

data class ProbeResult(val ok: Boolean, val message: String, val raw: String)