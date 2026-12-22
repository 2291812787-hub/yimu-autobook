package top.webchangming.yimubook

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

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

    /** 最近写入指纹：金额+商户，5 分钟内不重复 */
    private val recentWrites = HashMap<String, Long>()
    private const val DEDUP_MS = 300_000L

    private fun writeToYimu(p: DeepSeek.Result, ctx: Context) {
        val fp = "%.2f|%s".format(p.amount, p.merchant)
        val now = System.currentTimeMillis()
        val last = recentWrites[fp]
        if (last != null && now - last < DEDUP_MS) {
            lastResult = "重复跳过（5分钟内已记过 ${p.amount}）"
            HookEntryBridge.log(lastResult)
            return
        }
        recentWrites[fp] = now
        val acct = AccountMapper.resolve(p.account, p.account)
            .ifBlank { AccountMapper.defaultFor(p.merchant) }
            .ifBlank { AccountMapper.defaultCard }
        val timeStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date())

        // ① 主路径：URL Scheme —— 不依赖 MCP 服务常驻，只要一木 App 在就能记
        // 分类拆成一级 / 二级
        val (parentCat, childCat) = splitCategory(p.category)
        val schemeOk = YimuScheme.addBill(
            ctx = ctx,
            amount = p.amount,
            account = acct,
            parentCategory = parentCat,
            childCategory = childCat,
            remark = p.remark.take(100),
            type = if (p.type == "income") "income" else "expense",
            time = timeStr
        )
        HookEntryBridge.log("scheme=$schemeOk acct=$acct")

        if (schemeOk) {
            lastResult = "✓ ¥${p.amount} → ${p.remark.take(16)}"
            HookEntryBridge.log(lastResult)
            toast(lastResult)
            // ② 补分类：MCP 若在线，把刚记的这笔分类改对（失败也不影响已入账）
            if (parentCat.isBlank()) HookEntryBridge.log("分类为空，记为其他")
            else fixCategory(p, timeStr)
        } else {
            // ③ Scheme 失败再退回 MCP
            val args = JSONObject().apply {
                put("amount", p.amount)
                put("type", if (p.type == "income") "income" else "expense")
                put("category", p.category)
                if (acct.isNotBlank()) put("account", acct)
                put("remark", p.remark.take(100))
                put("time", timeStr)
            }
            try {
                val r = McpClient(baseUrl = McpConfig.url(App.get()), token = McpConfig.token(App.get()))
                    .callTool("add_bill", args)
                lastResult = if (r.optBoolean("success", false))
                    "✓ ¥${p.amount} → ${p.category}" else "✗ ${r.optString("message").take(50)}"
            } catch (e: Exception) {
                lastResult = "✗ 两种写入都失败: ${e.javaClass.simpleName}"
            }
            HookEntryBridge.log(lastResult)
            toast(lastResult)
        }
    }

    /** 用 MCP 把刚写入的账单分类改正（可选增强） */
    /** "服饰/个护-护肤美妆" → ("服饰/个护", "护肤美妆")；"服饰/个护" → ("服饰/个护","") */
    private fun splitCategory(full: String): Pair<String, String> {
        if (full.isBlank()) return "" to ""
        val i = full.indexOf('-')
        return if (i > 0) full.substring(0, i).trim() to full.substring(i + 1).trim()
        else full.trim() to ""
    }

    private fun fixCategory(p: DeepSeek.Result, timeStr: String) {
        runCatching {
            val mcp = McpClient(baseUrl = McpConfig.url(App.get()), token = McpConfig.token(App.get()))
            val q = mcp.callTool("query_bills", JSONObject().apply {
                put("limit", 5); put("sort", "time_desc")
            })
            val bills = q.optJSONArray("bills") ?: return
            for (i in 0 until bills.length()) {
                val b = bills.optJSONObject(i) ?: continue
                if (kotlin.math.abs(b.optDouble("amount", 0.0) - p.amount) < 0.01) {
                    mcp.callTool("update_bill", JSONObject().apply {
                        put("id", b.optLong("id"))
                        put("category", p.category)
                    })
                    HookEntryBridge.log("分类已补正: ${p.category}")
                    break
                }
            }
        }
    }

    /** 在屏幕上弹提示，让用户立刻知道结果 */
    private fun toast(msg: String) {
        runCatching {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                android.widget.Toast.makeText(
                    App.get(), msg, android.widget.Toast.LENGTH_LONG
                ).show()
            }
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

/**
 * 音量键监听 —— 双击音量减键触发识屏。
 *
 * 关键：普通 App 受 SELinux 限制读不了 /dev/input 目录，
 * 所以通过 su 起一个 cat 进程，把事件流读进来。
 *
 * 事件格式（实测确认，24 字节一个）：
 *   0-15  timeval
 *   16-17 type   (1 = EV_KEY)
 *   18-19 code   (114 = KEY_VOLUMEDOWN)
 *   20-23 value  (1 按下 / 0 松开)
 *
 * 只监听不拦截：音量调节照常工作。
 */
object VolumeKeyWatcher {

    private const val TAG = "YimuAutoBook"
    private const val DEV = "/dev/input/event2"
    private const val KEY_VOLUMEDOWN = 114
    private const val EV_KEY = 1
    private const val DOUBLE_MS = 400L

    @Volatile private var running = false
    private var worker: Thread? = null
    private var lastDownAt = 0L

    @Volatile var lastTrigger = "未触发"
    @Volatile var triggerCount = 0
    @Volatile var diag = ""

    fun start() {
        if (running) return
        running = true
        worker = thread(name = "vol-key", isDaemon = true) {
            while (running) {
                try {
                    val proc = ProcessBuilder("su", "-c", "cat $DEV")
                        .redirectErrorStream(false)
                        .start()
                    diag = "已连接 $DEV"
                    Log.i(TAG, diag)
                    readLoop(proc.inputStream)
                } catch (e: Exception) {
                    diag = "启动失败: ${e.javaClass.simpleName}"
                    Log.w(TAG, diag, e)
                    Thread.sleep(2000)
                }
            }
        }
    }

    private fun readLoop(input: InputStream) {
        val buf = ByteArray(24)
        while (running) {
            var read = 0
            while (read < 24) {
                val n = input.read(buf, read, 24 - read)
                if (n < 0) return
                read += n
            }
            val type = le16(buf, 16)
            val code = le16(buf, 18)
            val value = le32(buf, 20)

            if (type != EV_KEY || code != KEY_VOLUMEDOWN) continue
            if (value != 1) continue

            val now = System.currentTimeMillis()
            if (now - lastDownAt in 1..DOUBLE_MS) {
                lastDownAt = 0
                triggerCount++
                lastTrigger = "双击触发 #$triggerCount"
                HookEntryBridge.log(lastTrigger)
                runCatching { ScanAction.trigger(App.get()) }
                try { Thread.sleep(600) } catch (_: InterruptedException) { }
            } else {
                lastDownAt = now
            }
        }
    }

    private fun le16(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun le32(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or
                ((b[o + 1].toInt() and 0xFF) shl 8) or
                ((b[o + 2].toInt() and 0xFF) shl 16) or
                ((b[o + 3].toInt() and 0xFF) shl 24)

    fun stop() {
        running = false
        runCatching { ProcessBuilder("su", "-c", "pkill -f 'cat $DEV'").start() }
        worker = null
        lastTrigger = "已停止"
    }

    fun isRunning() = running
}
