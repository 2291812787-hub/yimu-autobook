package top.webchangming.yimubook

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 通过 root 执行 screencap 抓屏。
 *
 * 为什么不用 MediaProjection：需要用户每次授权一个弹窗，无法做到无感。
 * 为什么不用 uiautomator dump：实测单次 4.7–11 秒，抓不住付款瞬间。
 * screencap 实测约 0.8 秒，是唯一来得及的路径。
 */
object ScreenCapture {

    private const val TAG = "YimuAutoBook"
    private const val TMP = "/data/local/tmp/yb_shot.png"

    /** 抓一帧，成功返回 Bitmap */
    fun capture(): Bitmap? {
        val t0 = System.currentTimeMillis()
        val ok = runAsRoot("screencap -p $TMP")
        if (!ok) {
            Log.w(TAG, "screencap failed")
            return null
        }
        val copied = runAsRoot("chmod 644 $TMP")
        val bmp = try {
            BitmapFactory.decodeFile(TMP)
        } catch (e: Exception) {
            Log.w(TAG, "decode failed", e); null
        } ?: run {
            // 权限问题：拷到自己目录再读
            val local = File("/data/local/tmp/yb_copy.png")
            runAsRoot("cp $TMP /sdcard/Download/.yb_shot.png")
            runAsRoot("chmod 644 /sdcard/Download/.yb_shot.png")
            try { BitmapFactory.decodeFile("/sdcard/Download/.yb_shot.png") } catch (_: Exception) { null }
        }
        Log.i(TAG, "capture took ${System.currentTimeMillis() - t0}ms, ok=${bmp != null}")
        return bmp
    }

    /** 当前前台包的包名 */
    fun currentPackage(): String? {
        val out = execAsRoot("dumpsys window | grep mCurrentFocus")
        val m = Regex("""u0\s+([\w\.]+)/""").find(out) ?: return null
        return m.groupValues[1]
    }

    private fun runAsRoot(cmd: String): Boolean =
        execAsRoot("$cmd 2>&1").let { !it.contains("denied") && !it.contains("error") }

    private fun execAsRoot(cmd: String): String {
        return try {
            // 已 root：直接 su -c
            val p = ProcessBuilder("su", "-c", cmd)
                .redirectErrorStream(true)
                .start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor(8, TimeUnit.SECONDS)
            out
        } catch (e: Exception) {
            Log.w(TAG, "root exec failed: $cmd", e)
            ""
        }
    }
}