package top.webchangming.yimubook

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 读取支付类应用的通知，解析成待记账条目。
 * 第一步只记录和展示，不写入账本。
 */
class BillListenerService : NotificationListenerService() {

    companion object {
        private const val TAG = "YimuAutoBook"
        val watched = setOf(
            "com.eg.android.AlipayGphone",   // 支付宝
            "com.tencent.mm",                // 微信
            "com.android.mms",               // 银行短信
            "com.unionpay",                  // 云闪付
            "cmb.pb"                         // 招行
        )
        private const val LOG_FILE = "captured.jsonl"

        /** 最近捕获（供界面展示） */
        val recent = CopyOnWriteArrayList<JSONObject>()
        @Volatile var lastStatus: String = "服务未启动"
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        lastStatus = "已连接，正在监听"
        Log.i(TAG, "listener connected")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        lastStatus = "连接已断开"
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val sbn = sbn ?: return
        val pkg = sbn.packageName ?: return
        if (pkg !in watched) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val body = listOf(text, big).filter { it.isNotBlank() }.joinToString(" ")

        val parsed = BillParser.parse(title, body, pkg) ?: return
        val minute = System.currentTimeMillis() / 60000
        val fp = BillParser.fingerprint(parsed, minute)

        val rec = JSONObject().apply {
            put("pkg", pkg)
            put("title", title)
            put("text", body)
            put("type", parsed.type)
            put("amount", parsed.amount)
            put("merchant", parsed.merchant)
            put("category", parsed.category)
            put("subCategory", parsed.subCategory)
            put("fingerprint", fp)
            put("time", sbn.postTime)
        }

        // 同一指纹（同分钟）只留一条
        if (recent.any { it.optString("fingerprint") == fp }) return
        recent.add(0, rec)
        while (recent.size > 50) recent.removeAt(recent.size - 1)

        appendToLog(rec)
        lastStatus = "已捕获 ${recent.size} 条"
    }

    private fun appendToLog(rec: JSONObject) {
        try {
            File(applicationContext.filesDir, LOG_FILE).appendText(rec.toString() + "\n")
        } catch (e: Exception) {
            Log.w(TAG, "append log failed", e)
        }
    }

    fun readLog(context: Context): JSONArray {
        val arr = JSONArray()
        try {
            val f = File(context.filesDir, LOG_FILE)
            if (f.exists()) {
                f.readLines().takeLast(100).forEach { line ->
                    runCatching { arr.put(JSONObject(line)) }
                }
            }
        } catch (_: Exception) {
        }
        return arr
    }
}