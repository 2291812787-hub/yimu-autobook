package top.webchangming.yimubook

import android.graphics.Bitmap
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 本地中文 OCR，用 ML Kit。
 * 完全离线：模型打包进 APK，不走网络，图片不上传。
 */
object OcrEngine {

    private const val TAG = "YimuAutoBook"

    private val recognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    fun recognize(bitmap: Bitmap, timeoutSec: Long = 6): String? {
        val latch = CountDownLatch(1)
        var result: String? = null

        try {
            val image = InputImage.fromBitmap(bitmap, 0)
            recognizer.process(image)
                .addOnSuccessListener { text ->
                    // 按行拼，保留版面顺序
                    result = text.textBlocks
                        .sortedWith(compareBy({ it.boundingBox?.top ?: 0 }, { it.boundingBox?.left ?: 0 }))
                        .joinToString("\n") { block ->
                            block.lines.joinToString("\n") { it.text }
                        }
                    latch.countDown()
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "ocr failed", e)
                    latch.countDown()
                }
            latch.await(timeoutSec, TimeUnit.SECONDS)
        } catch (e: Exception) {
            Log.w(TAG, "ocr exception", e)
        }
        return result
    }
}