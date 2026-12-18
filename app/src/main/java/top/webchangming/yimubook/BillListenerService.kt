package top.webchangming.yimubook

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 通知监听：按 AutoAccounting 的方式取内容（大文本优先），
 * 并识别付款账户，避免出现空账户账单。
 */
class BillListenerService : NotificationListenerService() {

    companion object {
        private const val TAG = "YimuAutoBook"
        val recent = CopyOnWriteArrayList<String>()
        @Volatile var lastStatus: String = "服务未启动"
        @Volatile var lastRaw: String = ""
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        lastStatus = "已连接，白名单 ${NoticeExtractor.whitelist.size} 个应用"
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        lastStatus = "连接已断开"
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val sbn = sbn ?: return
        val pkg = sbn.packageName ?: return
        if (pkg !in NoticeExtractor.whitelist) return

        val content = NoticeExtractor.extract(sbn.notification?.extras) ?: return
        val isSms = pkg == "com.android.mms" || pkg == "com.android.phone"
        val full = "${content.title} ${content.text}".trim()

        // 原始内容始终留档，方便核对识别偏差
        lastRaw = "[$pkg] T=${content.title} | B=${content.text}"

        val parsed = BillParser.parse(content.title, content.text, pkg) ?: return
        val account = NoticeExtractor.extractAccount(full, pkg)
        val merchant = when {
            isSms -> NoticeExtractor.senderName(content.title, content.text) + "(商户待定)"
            pkg.contains("pinduoduo") -> "拼多多"
            pkg.contains("taobao") || pkg.contains("tmall") -> "淘宝"
            pkg.contains("jingdong") -> "京东"
            pkg.contains("meituan") && pkg.contains("waimai") -> "美团外卖"
            pkg.contains("sankuai") -> "美团"
            pkg.contains("ele") -> "饿了么"
            pkg.contains("didi") -> "滴滴"
            pkg.contains("Alipay") -> "支付宝"
            pkg.contains("tencent.mm") -> "微信"
            else -> parsed.merchant
        }

        val source = when {
            isSms -> "sms"
            pkg.contains("Alipay") -> "alipay"
            pkg.contains("tencent.mm") -> "wechat"
            else -> "notice"   // 电商/钱包类
        }

        val sig = BillFusion.Signal(
            source = source,
            amount = parsed.amount,
            merchant = merchant,
            // 电商通知的大文本里常带商品名，先当商品候选
            product = if (source == "notice") content.text.take(60) else "",
            channel = account,
            type = parsed.type,
            raw = full
        )

        addSignal(sig, "$source ¥${parsed.amount} $account")

        // 支付类通知同时触发截图，补商品名
        if (source == "sms" || source == "alipay" || source == "wechat") {
            AutoBook.onPaySignal(source, content.text)
        }
    }

    private fun addSignal(sig: BillFusion.Signal, label: String) {
        AutoBook.onNotificationSignal(sig)
        recent.add(0, label)
        while (recent.size > 60) recent.removeAt(recent.size - 1)
        Log.i(TAG, "signal $label")
    }
}