package top.webchangming.yimubook

import android.content.Context

/**
 * 全局 Context + 悬浮球的生命周期。
 *
 * 折叠屏注意：onConfigurationChanged 在展开→折叠时不一定回调，
 * 所以改用轮询屏幕尺寸，变了就重新贴边。
 */
class App : android.app.Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this

        // 音量键双击触发识屏（默认开启，不占屏幕）
        if (getSharedPreferences("ball", MODE_PRIVATE).getBoolean("volkey", true)) {
            runCatching { top.webchangming.yimubook.VolumeKeyWatcher.start() }
        }
        // 悬浮条（默认关闭，用音量键就不需要它了）
        if (getSharedPreferences("ball", MODE_PRIVATE).getBoolean("on", false)) {
            runCatching { startBall() }
        }
    }

    /** 兼容：实例方法转发到静态 */
    private fun startBall() = Companion.startBall()

    companion object {
        @Volatile private var instance: App? = null
        @Volatile var ball: FloatBall? = null
        private var lastW = -1
        private var lastH = -1
        private var poller: Thread? = null

        fun get(): Context = instance ?: throw IllegalStateException("App not initialized")

        fun startBall() {
            val ctx = instance ?: return
            ball = FloatBall(ctx).also { it.show() }
            startPoller()
        }

        fun stopBall() {
            runCatching { ball?.hide() }
            ball = null
        }

        /** 每 500ms 检查屏幕尺寸，变了就让悬浮条重新贴边 */
        private fun startPoller() {
            if (poller != null) return
            poller = Thread {
                while (true) {
                    try {
                        Thread.sleep(300)
                        val ctx = instance ?: continue
                        val (w, h) = realSize(ctx)
                        if (w != lastW || h != lastH) {
                            lastW = w
                            lastH = h
                            runCatching { ball?.snapToEdge() }
                        }
                    } catch (_: InterruptedException) {
                        break
                    } catch (_: Throwable) { }
                }
            }.apply { isDaemon = true }.also { it.start() }
        }

        fun realSize(ctx: Context): Pair<Int, Int> {
            var w = 0; var h = 0
            try {
                val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
                val b = wm.currentWindowMetrics.bounds
                w = b.width(); h = b.height()
            } catch (_: Throwable) { }
            try {
                val dm = ctx.resources.displayMetrics
                w = maxOf(w, dm.widthPixels); h = maxOf(h, dm.heightPixels)
            } catch (_: Throwable) { }
            return w to h
        }
    }
}