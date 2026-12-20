package top.webchangming.yimubook

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 点悬浮球后的「识屏」流程：
 *   1. 抓当前界面的全部文字（无障碍优先，读不到再用 root dump）
 *   2. 把文字交给 DeepSeek 判断：这笔是什么、多少钱、什么分类
 *   3. 直接写入一木（不弹确认）
 */
object ScanAction {

    @Volatile var lastResult = "尚未识屏"

    fun trigger(ctx: Context) {
        HookEntryBridge.log("=== 识屏触发 ===")
        Thread {
            try {
                val pkg = ScreenReaderService.lastPkg
                var texts = ScreenReaderService.lastTexts

                if (texts.isEmpty()) {
                    texts = dumpViaRoot() ?: emptyList()
                }
                if (texts.isEmpty()) {
                    lastResult = "读不到界面文字"
                    HookEntryBridge.log(lastResult)
                    return@Thread
                }

                val joined = texts.joinToString("\n").take(3000)
                HookEntryBridge.log("界面包名=$pkg 文字数=${texts.size}")
                HookEntryBridge.log("内容前200字: ${joined.take(200)}")

                val parsed = DeepSeek.analyze(joined)
                if (parsed == null) {
                    lastResult = "AI 判断失败"
                    HookEntryBridge.log(lastResult)
                    return@Thread
                }

                HookEntryBridge.log("AI 结果: $parsed")
                lastResult = parsed.summary

                writeToYimu(parsed, ctx)
            } catch (e: Exception) {
                lastResult = "识屏出错: ${e.javaClass.simpleName}"
                HookEntryBridge.log("$lastResult ${e.message}")
            }
        }.start()
    }

    private fun writeToYimu(p: DeepSeek.Result, ctx: Context) {
        val acct = AccountMapper.resolve(p.account, p.account)
            .ifBlank { AccountMapper.defaultFor(p.merchant) }
            .ifBlank { AccountMapper.defaultCard }

        val args = JSONObject().apply {
            put("amount", p.amount)
            put("type", if (p.type == "income") "income" else "expense")
            put("category", p.category)
            if (acct.isNotBlank()) put("account", acct)
            put("remark", p.remark.take(120))
            put("time", SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date()))
        }

        try {
            val r = McpClient(baseUrl = McpConfig.url(App.get()), token = McpConfig.token(App.get()))
                .callTool("add_bill", args)
            if (r.optBoolean("success", false)) {
                val real = r.optString("account").takeIf { it.isNotBlank() && it != "null" } ?: acct
                lastResult = "✓ ¥${p.amount} → ${p.category} / $real"
                HookEntryBridge.log(lastResult)
            } else {
                lastResult = "写入被拒: ${r.optString("message").take(60)}"
                HookEntryBridge.log(lastResult)
            }
        } catch (e: Exception) {
            lastResult = "写入失败: ${e.javaClass.simpleName}"
            HookEntryBridge.log("$lastResult ${e.message}")
        }
    }

    /** 无障碍读不到时，用 root 的 uiautomator dump 兜底 */
    private fun dumpViaRoot(): List<String>? = try {
        val p = ProcessBuilder("su", "-c",
            "uiautomator dump /data/local/tmp/scan.xml >/dev/null 2>&1; cat /data/local/tmp/scan.xml")
            .redirectErrorStream(true).start()
        val xml = p.inputStream.bufferedReader().readText()
        p.waitFor()
        Regex("""text="([^"]{1,80})"""").findAll(xml)
            .map { it.groupValues[1] }
            .filter { it.isNotBlank() }
            .toList()
            .ifEmpty { null }
    } catch (_: Exception) { null }
}