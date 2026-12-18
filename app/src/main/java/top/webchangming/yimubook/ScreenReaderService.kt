package top.webchangming.yimubook

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 实时读屏服务。
 *
 * 设计依据（实测一木的配置）：它监听 WINDOW_STATE_CHANGED + WINDOW_CONTENT_CHANGED，
 * notificationTimeout=10ms。这里照做——靠系统推事件，而不是轮询截图（截图一次要 4.7-11 秒，
 * 付款页早没了）。
 *
 * 我只做"抓文本"这件事，判断交给 BillFusion。
 */
class ScreenReaderService : AccessibilityService() {

    companion object {
        private const val TAG = "YimuAutoBook"

        /** 值得关注的包，其余直接跳过省电省事 */
        private val watched = setOf(
            "com.xunmeng.pinduoduo",
            "com.taobao.taobao", "com.tmall.wireless",
            "com.jingdong.app.mall", "com.achievo.vipshop",
            "com.eg.android.AlipayGphone", "com.tencent.mm",
            "com.sankuai.meituan", "com.sankuai.waimai", "me.ele",
            "com.sdu.didi.psnger", "com.wudaokou.hippo",
            "com.android.mms", "com.mipay.wallet"
        )

        @Volatile var running = false
        @Volatile var lastPkg = ""
        @Volatile var lastTexts: List<String> = emptyList()
        @Volatile var hitCount = 0
        private var lastParseAt = 0L
        private const val MIN_GAP_MS = 600L
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        running = true
        // 注意：不要在这里重建 serviceInfo，capabilities 由 XML 决定，
        // 覆盖后 canRetrieveWindowContent 会丢失（实测会变成 capabilities=1，读不到任何内容）。
        val info = serviceInfo
        Log.i(
            TAG,
            "screen reader connected: caps=${info?.capabilities}, " +
                    "events=${info?.eventTypes}, timeout=${info?.notificationTimeout}"
        )
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        val pkg = e.packageName?.toString() ?: return
        if (pkg !in watched) return

        val root = rootInActiveWindow ?: return
        val texts = collectTexts(root, depth = 0, limit = 220)
        if (texts.isEmpty()) return

        lastPkg = pkg
        lastTexts = texts
        hitCount++

        // 只把"像付款页"的界面往下传，避免聊天/列表页刷屏
        // 内容变化事件很密集，节流避免频繁解析
        val now = System.currentTimeMillis()
        if (now - lastParseAt < MIN_GAP_MS && !NodeParser.looksLikePayPage(texts.joinToString(" "))) return
        lastParseAt = now

        val joined = texts.joinToString(" ")
        Log.i(TAG, "event pkg=$pkg nodes=${texts.size} hasMoney=${hasMoney(joined)}")
        // 有金额就尝试解析（付款页未必带"支付成功"字样）
        if (hasMoney(joined) || NodeParser.looksLikePayPage(joined)) {
            AutoBook.onScreenText(pkg, texts)
        }
    }

    override fun onInterrupt() {
        running = false
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    /** 深度优先收集所有文本节点 */
    private fun collectTexts(node: AccessibilityNodeInfo?, depth: Int, limit: Int): List<String> {
        if (node == null || depth > 25) return emptyList()
        val out = ArrayList<String>(32)

        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            out.addAll(collectTexts(child, depth + 1, limit))
            if (out.size >= limit) break
        }
        return if (out.size > limit) out.subList(0, limit) else out
    }

    private fun hasMoney(text: String) = Regex("""[¥￥]\s*\d""").containsMatchIn(text)
}