package top.webchangming.yimubook

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.drawable.GradientDrawable

/**
 * 贴边悬浮球 —— AI 识屏记账的触发入口。
 *
 * 设计要点（尽量不碍事）：
 *  - 收起时只露一个 8dp 小圆点，贴在屏幕边缘，半透明
 *  - 点一下展开成两个按钮（识屏 / 关闭）
 *  - 3 秒无操作自动收回
 *  - 可上下拖动
 */
class FloatBall(private val ctx: Context) {

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var ballView: View? = null
    private var panelView: View? = null
    private var params: WindowManager.LayoutParams? = null

    @Volatile var expanded = false
        private set

    private var downY = 0f
    private var startY = 0

    companion object {
        private const val DOT_SIZE = 44      // 收起时的触摸区域 dp
        private const val VISIBLE = 26       // 实际可见圆点直径 dp
        private const val MARGIN_EDGE = 2
    }

    fun show() {
        if (ballView != null) return
        val density = ctx.resources.displayMetrics.density
        val size = (DOT_SIZE * density).toInt()
        val screenH = ctx.resources.displayMetrics.heightPixels
        val screenW = ctx.resources.displayMetrics.widthPixels

        val p = WindowManager.LayoutParams(
            size, size,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // 靠右边缘，留 2dp 空隙，避免整个球被裁掉
            x = screenW - size - (2 * density).toInt()
            y = screenH / 2
        }
        params = p

        val dot = object : View(ctx) {
            private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FFB300")
                alpha = 235
            }
            private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = 2.5f * density
                alpha = 220
            }
            private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 13f * density
                textAlign = Paint.Align.CENTER
            }

            override fun onDraw(canvas: Canvas) {
                val r = (VISIBLE * density) / 2f
                val cx = width / 2f
                val cy = height / 2f
                canvas.drawCircle(cx, cy, r, fill)
                canvas.drawCircle(cx, cy, r, ring)
                canvas.drawText("记", cx, cy + 4.5f * density, glyph)
            }
        }

        dot.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downY = e.rawY
                    startY = p.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = (e.rawY - downY).toInt()
                    val maxY = ctx.resources.displayMetrics.heightPixels - size
                    p.y = (startY + dy).coerceIn(0, maxY)
                    wm.updateViewLayout(dot, p)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val moved = kotlin.math.abs(e.rawY - downY) > 12
                    if (!moved) toggle()
                    true
                }
                else -> false
            }
        }

        ballView = dot
        runCatching { wm.addView(dot, p) }
            .onFailure { HookEntryBridge.log("floatball add failed: ${it.message}") }
    }

    private fun toggle() {
        if (expanded) collapse() else expand()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun expand() {
        if (expanded) return
        expanded = true
        val density = ctx.resources.displayMetrics.density
        val p = params ?: return

        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 0)
        }

        fun makeBtn(text: String, color: String, onClick: () -> Unit): TextView =
            TextView(ctx).apply {
                this.text = text
                setTextColor(Color.WHITE)
                textSize = 11f
                gravity = Gravity.CENTER
                setPadding(0, (6 * density).toInt(), 0, (6 * density).toInt())
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(color))
                    cornerRadius = 10 * density
                }
                setOnClickListener { onClick(); collapse() }
            }

        panel.addView(makeBtn("识屏", "#FF9800") { ScanAction.trigger(ctx) })
        panel.addView(View(ctx).also {
            it.layoutParams = LinearLayout.LayoutParams(1, (6 * density).toInt())
        })
        panel.addView(makeBtn("藏", "#607D8B") { collapse() })

        val w = (56 * density).toInt()
        val h = (78 * density).toInt()
        val pp = WindowManager.LayoutParams(
            w, h,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val sw = ctx.resources.displayMetrics.widthPixels
            x = sw - w - (10 * density).toInt()
            y = p.y
        }

        panelView = panel
        runCatching { wm.addView(panel, pp) }
        ballView?.visibility = View.GONE
    }

    private fun collapse() {
        if (!expanded) return
        expanded = false
        panelView?.let { runCatching { wm.removeView(it) } }
        panelView = null
        ballView?.visibility = View.VISIBLE
    }

    fun destroy() {
        collapse()
        ballView?.let { runCatching { wm.removeView(it) } }
        ballView = null
    }

    fun isShowing() = ballView != null
}

/** 给悬浮球用的日志桥（模块与 App 都能用） */
object HookEntryBridge {
    fun log(msg: String) {
        android.util.Log.i("YimuAutoBook", msg)
        runCatching {
            java.io.File("/data/local/tmp/yimuhook.log").appendText("[Ball] $msg\n")
        }
    }
}