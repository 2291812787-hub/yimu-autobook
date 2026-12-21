package top.webchangming.yimubook

import android.app.Application
import android.content.ComponentCallbacks
import android.content.Context

/**
 * 全局 Context 持有者，供非 UI 组件读取配置。
 * 在 Manifests 的 application 里注册。
 */
class App : Application() {

    /** 悬浮球实例（全局单例） */
    var ball: FloatBall? = null
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        // 监听折叠屏展开 / 旋转，让悬浮条重新贴边
        registerComponentCallbacks(object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
                runCatching { ball?.snapToEdge() }
            }
            override fun onLowMemory() { }
        })
        // 启动悬浮球（如果之前开启过）
        if (getSharedPreferences("ball", MODE_PRIVATE).getBoolean("on", true)) {
            runCatching { startBall() }
        }
    }

    fun startBall() {
        ball = FloatBall(this).also { it.show() }
    }

    fun stopBall() {
        ball?.destroy()
        ball = null
    }

    companion object {
        @Volatile private var instance: App? = null
        fun get(): Context = instance ?: throw IllegalStateException("App not initialized")
    }
}