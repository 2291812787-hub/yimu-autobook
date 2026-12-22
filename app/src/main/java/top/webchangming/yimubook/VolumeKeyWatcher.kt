package top.webchangming.yimubook

import android.util.Log
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import kotlin.concurrent.thread

/**
 * 音量键监听 —— 双击音量减键触发识屏。
 *
 * 原理（已实测）：
 *   /dev/input/event2 (volumedown) 权限 crw-rw-rw-，任何进程都能读。
 *   每个事件 24 字节：timeval(16) + type(2) + code(2) + value(4)
 *   code=114 (KEY_VOLUMEDOWN)，value=1 按下 / 0 松开
 *
 * 只监听不拦截：音量调节功能完全不受影响。
 */
object VolumeKeyWatcher {

    private const val TAG = "YimuAutoBook"
    private const val DEV = "/dev/input/event2"
    private const val KEY_VOLUMEDOWN = 114
    private const val EV_KEY = 1

    /** 双击判定窗口 */
    private const val DOUBLE_MS = 400L

    @Volatile private var running = false
    private var worker: Thread? = null
    private var lastDownAt = 0L

    @Volatile var lastTrigger = "未触发"
    @Volatile var triggerCount = 0

    fun start() {
        if (running) return
        val f = File(DEV)
        if (!f.exists()) {
            lastTrigger = "设备不存在: $DEV"
            Log.w(TAG, lastTrigger)
            return
        }
        running = true
        worker = thread(name = "vol-key", isDaemon = true) {
            Log.i(TAG, "volume watcher started")
            while (running) {
                try {
                    FileInputStream(DEV).use { fis ->
                        val din = DataInputStream(fis)
                        val buf = ByteArray(24)
                        var fired = false
                        while (running) {
                            // 阻塞读满 24 字节
                            var read = 0
                            while (read < 24) {
                                val n = din.read(buf, read, 24 - read)
                                if (n < 0) break
                                read += n
                            }
                            if (read < 24) break

                            // 解析 little-endian: timeval(8+8) + type(2) + code(2) + value(4)
                            val type = ((buf[16].toInt() and 0xFF) or
                                    ((buf[17].toInt() and 0xFF) shl 8))
                            val code = ((buf[18].toInt() and 0xFF) or
                                    ((buf[19].toInt() and 0xFF) shl 8))
                            val value = (buf[20].toInt() and 0xFF) or
                                    ((buf[21].toInt() and 0xFF) shl 8) or
                                    ((buf[22].toInt() and 0xFF) shl 16) or
                                    ((buf[23].toInt() and 0xFF) shl 24)

                            if (type != EV_KEY || code != KEY_VOLUMEDOWN) continue
                            if (value != 1) continue   // 只看按下

                            val now = System.currentTimeMillis()
                            if (now - lastDownAt <= DOUBLE_MS) {
                                lastDownAt = 0
                                if (!fired) {
                                    fired = true
                                    triggerCount++
                                    lastTrigger = "双击触发 #$triggerCount"
                                    HookEntryBridge.log("VOL 双击触发")
                                    App.get().let { ScanAction.trigger(it) }
                                    // 500ms 内不再重复触发
                                    Thread.sleep(500)
                                    fired = false
                                }
                            } else {
                                lastDownAt = now
                            }
                        }
                    }
                } catch (e: Exception) {
                    lastTrigger = "读取出错: ${e.javaClass.simpleName}"
                    Log.w(TAG, "vol read error", e)
                    Thread.sleep(1500)
                }
            }
        }
    }

    fun stop() {
        running = false
        worker = null
        lastTrigger = "已停止"
    }

    fun isRunning() = running
}