package top.webchangming.yimubook

import android.util.Log
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 拼多多订单扫描器。
 *
 * 实测确认的数据结构（cache/pdd_cache 下的 .0 文件，明文 JSON）：
 *   display_amount        金额，单位分
 *   pay_status            2=已付款 0=待支付 4=已退款
 *   order_status_prompt   "拼单成功，打包中" / "退款成功"
 *   order_time            Unix 秒
 *   order_goods[0].goods_name / spec
 *   order_sn              订单号，天然去重
 *
 * 记账规则：
 *   pay_status == 2 → 记支出
 *   pay_status == 4 → 跳过（退款由用户自行处理）
 *   pay_status == 0 → 跳过（未付款）
 */
object OrderScanner {

    private const val TAG = "YimuAutoBook"
    private const val CACHE_DIR = "/data/data/com.xunmeng.pinduoduo/cache/pdd_cache"
    private const val SEEN_FILE = "seen_orders.txt"
    private const val BASELINE_FLAG = "baseline_done.txt"

    @Volatile var running = false
    @Volatile var lastStatus = "未启动"
    @Volatile var scannedFiles = 0
    @Volatile var lastFound = 0

    private val exec = Executors.newSingleThreadScheduledExecutor()
    private val seen = LinkedHashSet<String>()

    /** 首次运行的时间点：早于它的订单一律不记，避免把历史账重复灌进去 */
    @Volatile private var baselineMs = 0L

    fun start() {
        if (running) return
        running = true
        loadSeen()
        ensureBaseline()
        lastStatus = "开始扫描"
        exec.scheduleWithFixedDelay({ safeScan() }, 2, 25, TimeUnit.SECONDS)
        Log.i(TAG, "scanner started, baseline=$baselineMs")
    }

    /** 第一次启动时把当前所有订单标记为已见，并且只记之后产生的 */
    private fun ensureBaseline() {
        val flag = File(App.get().filesDir, BASELINE_FLAG)
        if (flag.exists()) {
            baselineMs = flag.readText().trim().toLongOrNull() ?: 0L
            return
        }
        baselineMs = System.currentTimeMillis()
        // 把现存订单全部登记为"已处理"
        for (path in listCacheFiles()) {
            val raw = readFile(path) ?: continue
            if (!raw.contains("\"order_sn\"")) continue
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            if (start < 0 || end <= start) continue
            runCatching {
                val root = JSONObject(raw.substring(start, end + 1))
                val arr = root.optJSONArray("orders") ?: return@runCatching
                for (i in 0 until arr.length()) {
                    val sn = arr.optJSONObject(i)?.optString("order_sn").orEmpty()
                    if (sn.isNotBlank()) {
                        seen.add(sn)
                        markSeen(sn)
                    }
                }
            }
        }
        runCatching { flag.writeText(baselineMs.toString()) }
        lastStatus = "已建立基线（${seen.size} 笔历史订单跳过）"
    }

    private fun safeScan() {
        try {
            scan()
        } catch (e: Exception) {
            Log.w(TAG, "scan error", e)
            lastStatus = "扫描出错: ${e.message}"
        }
    }

    private fun scan() {
        val files = listCacheFiles()
        if (files.isEmpty()) {
            lastStatus = "无缓存文件（拼多多未运行过？）"
            return
        }
        scannedFiles = files.size
        var fresh = 0
        for (path in files) {
            val raw = readFile(path) ?: continue
            if (!raw.contains("\"order_sn\"")) continue
            fresh += parse(raw)
        }
        lastFound = fresh
        lastStatus = if (fresh > 0) "发现 $fresh 笔新订单" else "监控中（${files.size} 文件）"
    }

    private fun parse(raw: String): Int {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return 0
        val root = try { JSONObject(raw.substring(start, end + 1)) } catch (_: Exception) { return 0 }
        val arr = root.optJSONArray("orders") ?: return 0

        var n = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sn = o.optString("order_sn")
            if (sn.isBlank() || sn in seen) continue

            // 只记已付款
            if (o.optInt("pay_status", 0) != 2) continue

            val cents = o.optLong("display_amount", 0L)
            if (cents <= 0) continue
            val amount = cents / 100.0

            val ts = o.optLong("order_time", 0L)
            val timeMs = if (ts > 10_000_000_000L) ts else ts * 1000

            // 基线之前的历史订单不记
            if (baselineMs > 0 && timeMs < baselineMs) {
                markSeen(sn); continue
            }

            val goods = o.optJSONArray("order_goods")?.optJSONObject(0)
            val name = goods?.optString("goods_name").orEmpty()
            val spec = goods?.optString("spec").orEmpty()
            val product = listOf(name, spec).filter { it.isNotBlank() }
                .joinToString(" ").trim().take(110)

            markSeen(sn)
            AutoBook.onOrder(
                amount = amount,
                merchant = "拼多多",
                product = product,
                orderSn = sn,
                timeMs = timeMs
            )
            n++
        }
        return n
    }

    // ---- root ----

    private fun listCacheFiles(): List<String> {
        val out = root("ls $CACHE_DIR 2>/dev/null")
        if (out.isBlank()) return emptyList()
        return out.lines().map { it.trim() }
            .filter { it.endsWith(".0") }
            .map { "$CACHE_DIR/$it" }
    }

    private fun readFile(path: String): String? =
        root("cat $path 2>/dev/null").ifBlank { null }

    private fun root(cmd: String): String = try {
        val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor(6, TimeUnit.SECONDS)
        out
    } catch (_: Exception) { "" }

    // ---- 去重 ----

    private fun seenFile() = File(App.get().filesDir, SEEN_FILE)

    private fun loadSeen() {
        runCatching {
            val f = seenFile()
            if (f.exists()) f.readLines().forEach { if (it.isNotBlank()) seen.add(it.trim()) }
        }
    }

    private fun markSeen(sn: String) {
        if (seen.add(sn)) {
            runCatching { seenFile().appendText("$sn\n") }
        }
        if (seen.size > 3000) {
            val it = seen.iterator()
            it.next(); it.remove()
        }
    }

    fun recentSeenCount() = seen.size
}