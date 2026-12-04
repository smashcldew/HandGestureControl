package com.cldew.handgesture

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/** 全螢幕透明 View，只負責畫游標和「按住進度」圓弧。 */
class CursorView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val radius = 14f * density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        color = Color.WHITE
    }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f * density
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#FFC107")
    }

    private var cursorX = 0f
    private var cursorY = 0f
    private var state = GestureEngine.CursorState.HOVER
    private var progress = 0f
    private var showing = false

    private val location = IntArray(2)
    private val arcRect = RectF()

    fun update(x: Float, y: Float, state: GestureEngine.CursorState, progress: Float) {
        cursorX = x
        cursorY = y
        this.state = state
        this.progress = progress
        showing = true
        invalidate()
    }

    fun hide() {
        showing = false
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!showing) return

        // 修正 overlay 本身在螢幕上的偏移（狀態列、瀏海）
        getLocationOnScreen(location)
        val x = cursorX - location[0]
        val y = cursorY - location[1]

        fillPaint.color = when (state) {
            GestureEngine.CursorState.HOVER -> Color.parseColor("#9900BCD4")
            GestureEngine.CursorState.PINCH -> Color.parseColor("#CCFF5252")
            GestureEngine.CursorState.POSE -> Color.parseColor("#99FFC107")
        }
        val r = if (state == GestureEngine.CursorState.PINCH) radius * 0.75f else radius
        canvas.drawCircle(x, y, r, fillPaint)
        canvas.drawCircle(x, y, r, ringPaint)

        if (progress > 0f) {
            val pr = radius + 8f * density
            arcRect.set(x - pr, y - pr, x + pr, y + pr)
            canvas.drawArc(arcRect, -90f, 360f * progress, false, progressPaint)
        }
    }
}
