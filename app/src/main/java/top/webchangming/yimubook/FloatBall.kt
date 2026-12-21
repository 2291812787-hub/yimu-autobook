package top.webchangming.yimubook

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 贴边小白条 —— AI 识屏的入口。
 *
 * 形态参考用户截图：
 *   - 平时是一根 8dp 宽、56dp 高的小白条，贴着屏幕右边缘
 *   - 白底、圆角、中间一道细黄线，低调但找得到
 *   - 点一下：展开两个按钮（识屏 / 收起），3 秒自动收回
 *   - 可上下拖动，位置会记住
 */
class FloatBall(private val ctx: Context) {

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val prefs = ctx.getSharedPreferences("ball_pos", Context.MODE_PRIVATE)

    private var barView: View? = null
    private var panelView: View? = null
    private var params: WindowManager.LayoutParams? = null

    @Volatile var expanded = false
        private set

    private var downY = 0f
    private var startY = 0

    companion object {
        private const val BAR_W = 10      // 露出宽度 dp
        private const val BAR_H = 64      // 高度 dp
        private const val PEEK = 5        // 贴边时露出的那一点 dp
    }

    /** 拿当前真实屏幕尺寸（折叠屏展开/旋转后 displayMetrics 会滞后） */
    /**
     * 取当前真实屏幕宽高。
     * 折叠屏展开瞬间 currentWindowMetrics 可能还没刷新，
     * 所以同时参考 realSize 与 displayMetrics，取较大的宽度（展开态）。
     */
    private fun realSize(): Pair<Int, Int> {
        var w = 0
        var h = 0
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val b = wm.currentWindowMetrics.bounds
                w = b.width(); h = b.height()
            }
        } catch (_: Throwable) { }
        try {
            val dm = ctx.resources.displayMetrics
            // displayMetrics 在折叠时更新更快；宽度取两者较大值覆盖展开态
            if (dm.widthPixels > 0) {
                w = maxOf(w, dm.widthPixels)
                h = maxOf(h, dm.heightPixels)
            }
        } catch (_: Throwable) { }
        if (w <= 0 || h <= 0) {
            val dm = ctx.resources.displayMetrics
            w = dm.widthPixels; h = dm.heightPixels
        }
        return w to h
    }

    /** 重新贴到当前屏幕右边缘 */
    fun snapToEdge() {
        val p = params ?: return
        val v = barView ?: return
        val (sw, sh) = realSize()
        // 无条件重新贴右边：折叠屏尺寸变化时 x 可能已超出新宽度
        p.x = sw - p.width
        // y 保持在屏幕范围内，保留用户拖动的位置
        val cy = p.y.coerceIn(0, (sh - p.height).coerceAtLeast(0))
        p.y = cy
        runCatching { wm.updateViewLayout(v, p) }
        HookEntryBridge.log("snap: sw=$sw x=${p.x} y=${p.y}")

        // 系统在尺寸变化后会重新布局窗口，延迟几次再贴一次防止被覆盖
        for (delay in longArrayOf(120, 400, 900)) {
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                runCatching {
                    val (sw2, sh2) = realSize()
                    p.x = sw2 - p.width
                    p.y = p.y.coerceIn(0, (sh2 - p.height).coerceAtLeast(0))
                    wm.updateViewLayout(v, p)
                }
            }, delay)
        }
    }

    fun show() {
        if (barView != null) return
        val dm = ctx.resources.displayMetrics
        val density = dm.density
        val w = (12 * density).toInt()               // touch 区域
        val h = (BAR_H * density).toInt()
        val (screenW, screenH) = realSize()

        val savedY = prefs.getInt("y", screenH / 3)

        val p = WindowManager.LayoutParams(
            w, h,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenW - w
            y = savedY
        }
        params = p

        val bar = object : View(ctx) {
            private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                alpha = 235
            }
            private val yellow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FFC107")
                alpha = 255
            }

            override fun onDraw(canvas: Canvas) {
                val d = resources.displayMetrics.density
                val left = width - (PEEK * d)          // 只露贴边这一点
                val r = RectF(left, 0f, width.toFloat(), height.toFloat())
                val rad = 6f * d
                canvas.drawRoundRect(r, rad, rad, white)

                // 中间黄线
                val cx = left + (PEEK * d) / 2f
                val cy = height / 2f
                val half = 14f * d
                canvas.drawRoundRect(
                    RectF(cx - d, cy - half, cx + d, cy + half),
                    d, d, yellow
                )
            }
        }

        bar.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downY = e.rawY
                    startY = p.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = (e.rawY - downY).toInt()
                    val maxY = screenH - h
                    p.y = (startY + dy).coerceIn(0, maxY)
                    wm.updateViewLayout(bar, p)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val moved = kotlin.math.abs(e.rawY - downY) > 14
                    // 松手后吸附回右边缘
                    val (sw2, _) = realSize()
                    p.x = sw2 - p.width
                    runCatching { wm.updateViewLayout(bar, p) }
                    prefs.edit().putInt("y", p.y).apply()
                    if (!moved) toggle()
                    true
                }
                else -> false
            }
        }

        barView = bar
        runCatching { wm.addView(bar, p) }
            .onFailure { HookEntryBridge.log("bar add failed: ${it.message}") }
    }

    private fun toggle() {
        if (expanded) collapse() else expand()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun expand() {
        if (expanded) return
        expanded = true
        val d = ctx.resources.displayMetrics.density
        val p = params ?: return

        fun btn(text: String, bg: String, fg: String, onClick: () -> Unit): TextView =
            TextView(ctx).apply {
                this.text = text
                setTextColor(Color.parseColor(fg))
                textSize = 12f
                gravity = Gravity.CENTER
                val pad = (8 * d).toInt()
                setPadding(pad, pad, pad, pad)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(bg))
                    cornerRadius = 20 * d
                }
                setOnClickListener { onClick(); collapse() }
            }

        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(btn("识屏", "#FFFFFF", "#333333") { ScanAction.trigger(ctx) })
            addView(View(ctx).also { it.layoutParams = LinearLayout.LayoutParams(1, (8 * d).toInt()) })
            addView(btn("收", "#F5F5F5", "#888888") { collapse() })
        }

        val w = (64 * d).toInt()
        val h = (86 * d).toInt()
        val pp = WindowManager.LayoutParams(
            w, h,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = realSize().first - w - (6 * d).toInt()
            y = p.y
        }

        panelView = panel
        runCatching { wm.addView(panel, pp) }
        barView?.visibility = View.GONE
    }

    private fun collapse() {
        if (!expanded) return
        expanded = false
        panelView?.let { runCatching { wm.removeView(it) } }
        panelView = null
        barView?.visibility = View.VISIBLE
    }

    fun hide() {
        collapse()
        barView?.let { runCatching { wm.removeView(it) } }
        barView = null
    }

    fun destroy() {
        collapse()
        barView?.let { runCatching { wm.removeView(it) } }
        barView = null
    }

    fun isShowing() = barView != null
}

object HookEntryBridge {
    fun log(msg: String) {
        android.util.Log.i("YimuAutoBook", msg)
        runCatching {
            java.io.File("/data/local/tmp/yimuhook.log").appendText("[Ball] $msg\n")
        }
    }
}