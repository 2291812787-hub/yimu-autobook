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

        if (getSharedPreferences("ball", MODE_PRIVATE).getBoolean("on", true)) {
            runCatching { startBall() }
        }
    }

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
                        Thread.sleep(500)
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

        fun realSize(ctx: Context): Pair<Int, Int> = try {
            val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } catch (_: Throwable) {
            val dm = ctx.resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
    }
}