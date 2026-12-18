package top.webchangming.yimubook

import android.app.Application
import android.content.Context

/**
 * 全局 Context 持有者，供非 UI 组件读取配置。
 * 在 Manifests 的 application 里注册。
 */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        @Volatile private var instance: App? = null
        fun get(): Context = instance ?: throw IllegalStateException("App not initialized")
    }
}