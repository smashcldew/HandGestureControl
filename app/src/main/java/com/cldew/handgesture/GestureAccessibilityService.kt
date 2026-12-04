package com.cldew.handgesture

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * 無障礙服務：
 * 1. 用 dispatchGesture 模擬點擊 / 長按 / 滑動
 * 2. 用 performGlobalAction 做返回、回主畫面
 * 3. 用 TYPE_ACCESSIBILITY_OVERLAY 畫游標（不需要「懸浮窗」權限，且不擋觸控）
 */
class GestureAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: GestureAccessibilityService? = null
            private set
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var windowManager: WindowManager
    private var cursorView: CursorView? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        removeCursor()
        super.onDestroy()
    }

    // ---------------- 游標 ----------------

    fun updateCursor(nx: Float, ny: Float, state: GestureEngine.CursorState, progress: Float) {
        mainHandler.post {
            val view = cursorView ?: addCursor()
            val (x, y) = toPixels(nx, ny)
            view.update(x, y, state, progress)
        }
    }

    fun hideCursor() {
        mainHandler.post { cursorView?.hide() }
    }

    private fun addCursor(): CursorView {
        val view = CursorView(this)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        windowManager.addView(view, params)
        cursorView = view
        return view
    }

    private fun removeCursor() {
        cursorView?.let { runCatching { windowManager.removeView(it) } }
        cursorView = null
    }

    // ---------------- 動作 ----------------

    fun tap(nx: Float, ny: Float) = mainHandler.post {
        val (x, y) = toPixels(nx, ny)
        dispatch(Path().apply { moveTo(x, y) }, 50L)
    }

    fun longPress(nx: Float, ny: Float) = mainHandler.post {
        val (x, y) = toPixels(nx, ny)
        dispatch(Path().apply { moveTo(x, y) }, 700L)
    }

    fun swipe(nx1: Float, ny1: Float, nx2: Float, ny2: Float, durationMs: Long) = mainHandler.post {
        val (x1, y1) = toPixels(nx1, ny1)
        val (x2, y2) = toPixels(nx2, ny2)
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        dispatch(path, durationMs)
    }

    fun back() = mainHandler.post { performGlobalAction(GLOBAL_ACTION_BACK) }

    fun home() = mainHandler.post { performGlobalAction(GLOBAL_ACTION_HOME) }

    private fun dispatch(path: Path, durationMs: Long) {
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            .build()
        dispatchGesture(gesture, null, null)
    }

    // ---------------- 座標 ----------------

    private fun screenBounds(): Rect {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.maximumWindowMetrics.bounds
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(dm)
            Rect(0, 0, dm.widthPixels, dm.heightPixels)
        }
    }

    private fun toPixels(nx: Float, ny: Float): Pair<Float, Float> {
        val b = screenBounds()
        val x = (nx * b.width()).coerceIn(0f, b.width() - 1f)
        val y = (ny * b.height()).coerceIn(0f, b.height() - 1f)
        return x to y
    }
}
