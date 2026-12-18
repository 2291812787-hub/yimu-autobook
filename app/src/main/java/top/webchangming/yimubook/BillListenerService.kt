package top.webchangming.yimubook

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 三路信号的来源之一：通知监听。
 *
 * 只做"供料"，不做判断——解析出的结果交给 BillFusion 合并。
 * 付款信号同时会触发截图抓商品名。
 */
class BillListenerService : NotificationListenerService() {

    companion object {
        private const val TAG = "YimuAutoBook"

        /** 支付类：既供数据，也触发截图 */
        private val payApps = setOf(
            "com.eg.android.AlipayGphone",
            "com.tencent.mm"
        )
        /** 短信：银行消费通知，金额最权威 */
        private const val SMS = "com.android.mms"
        /** 电商：偶尔也会有"订单已完成"类通知 */
        private val shopApps = setOf(
            "com.xunmeng.pinduoduo",
            "com.taobao.taobao",
            "com.jingdong.app.mall"
        )

        val recent = CopyOnWriteArrayList<String>()
        @Volatile var lastStatus: String = "服务未启动"
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        lastStatus = "已连接，三路信号在线"
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        lastStatus = "连接已断开"
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val sbn = sbn ?: return
        val pkg = sbn.packageName ?: return
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val body = listOf(text, big).filter { it.isNotBlank() }.joinToString(" ")

        when (pkg) {
            SMS -> {
                val p = BillParser.parse(title, body, pkg) ?: return
                val channel = Regex("""尾号(\d{4})""").find(body)?.groupValues?.get(1)
                    ?.let { "银行卡$it" } ?: "银行卡"
                addSignal(
                    BillFusion.Signal(
                        source = "sms",
                        amount = p.amount,
                        merchant = p.merchant,
                        channel = channel,
                        type = p.type,
                        raw = "$title | $body"
                    ), label = "短信¥${p.amount}"
                )
                // 银行短信到 = 付款确实完成，此时抓屏可能还看得到订单页
                AutoBook.onPaySignal("sms", body)
            }

            in payApps -> {
                val p = BillParser.parse(title, body, pkg) ?: return
                val source = if (pkg.contains("Alipay")) "alipay" else "wechat"
                addSignal(
                    BillFusion.Signal(
                        source = source,
                        amount = p.amount,
                        merchant = p.merchant,
                        type = p.type,
                        raw = "$title | $body"
                    ), label = "$source¥${p.amount}"
                )
                AutoBook.onPaySignal(source, body)
            }

            in shopApps -> {
                // 电商通知通常是发货/物流，不一定有金额，有就收
                val p = BillParser.parse(title, body, pkg) ?: return
                addSignal(
                    BillFusion.Signal(
                        source = "screen",
                        amount = p.amount,
                        merchant = when {
                            pkg.contains("pinduoduo") -> "拼多多"
                            pkg.contains("taobao") -> "淘宝"
                            else -> "京东"
                        },
                        raw = "$title | $body"
                    ), label = "shop¥${p.amount}"
                )
            }
        }
    }

    private fun addSignal(sig: BillFusion.Signal, label: String) {
        AutoBook.onNotificationSignal(sig)
        recent.add(0, "$label · ${sig.merchant}")
        while (recent.size > 60) recent.removeAt(recent.size - 1)
    }
}