package top.webchangming.yimubook

import android.util.Log
import java.io.File
import java.io.InputStream
import kotlin.concurrent.thread

/**
 * 音量键监听 —— 双击音量减键触发识屏。
 *
 * 关键：普通 App 受 SELinux 限制读不了 /dev/input/*，
 * 所以通过 su 起一个 cat 进程，把事件流读进来。
 *
 * 事件格式（实测确认，24 字节一个）：
 *   0-15  timeval
 *   16-17 type   (1 = EV_KEY)
 *   18-19 code   (114 = KEY_VOLUMEDOWN)
 *   20-23 value  (1 按下 / 0 松开)
 *
 * 只监听不拦截：音量调节照常工作。
 */
object VolumeKeyWatcher {

    private const val TAG = "YimuAutoBook"
    private const val DEV = "/dev/input/event2"
    private const val KEY_VOLUMEDOWN = 114
    private const val EV_KEY = 1
    private const val DOUBLE_MS = 400L

    @Volatile private var running = false
    private var worker: Thread? = null
    private var lastDownAt = 0L

    @Volatile var lastTrigger = "未触发"
    @Volatile var triggerCount = 0
    @Volatile var diag = ""

    fun start() {
        if (running) return
        running = true
        worker = thread(name = "vol-key", isDaemon = true) {
            while (running) {
                try {
                    val proc = ProcessBuilder("su", "-c", "cat $DEV")
                        .redirectErrorStream(false)
                        .start()
                    diag = "已连接 $DEV"
                    Log.i(TAG, diag)
                    readLoop(proc.inputStream)
                } catch (e: Exception) {
                    diag = "启动失败: ${e.javaClass.simpleName}"
                    Log.w(TAG, diag, e)
                    Thread.sleep(2000)
                }
            }
        }
    }

    private fun readLoop(input: InputStream) {
        val buf = ByteArray(24)
        while (running) {
            var read = 0
            while (read < 24) {
                val n = input.read(buf, read, 24 - read)
                if (n < 0) return
                read += n
            }
            val type = le16(buf, 16)
            val code = le16(buf, 18)
            val value = le32(buf, 20)

            if (type != EV_KEY || code != KEY_VOLUMEDOWN) continue
            if (value != 1) continue

            val now = System.currentTimeMillis()
            if (now - lastDownAt in 1..DOUBLE_MS) {
                lastDownAt = 0
                triggerCount++
                lastTrigger = "双击触发 #$triggerCount"
                HookEntryBridge.log(lastTrigger)
                runCatching { ScanAction.trigger(App.get()) }
                try { Thread.sleep(600) } catch (_: InterruptedException) { }
            } else {
                lastDownAt = now
            }
        }
    }

    private fun le16(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun le32(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or
                ((b[o + 1].toInt() and 0xFF) shl 8) or
                ((b[o + 2].toInt() and 0xFF) shl 16) or
                ((b[o + 3].toInt() and 0xFF) shl 24)

    fun stop() {
        running = false
        runCatching { ProcessBuilder("su", "-c", "pkill -f 'cat $DEV'").start() }
        worker = null
        lastTrigger = "已停止"
    }

    fun isRunning() = running
}