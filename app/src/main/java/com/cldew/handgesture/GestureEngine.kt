package com.cldew.handgesture

import kotlin.math.hypot

/**
 * 純邏輯：輸入 MediaPipe 的 21 個手部關鍵點，輸出游標位置與手勢事件。
 * 不依賴 Android API，方便單元測試與調參數。
 *
 * 關鍵點編號：0=手腕, 4=拇指尖, 5=食指根, 6=食指 PIP, 8=食指尖,
 *            9=中指根, 10=中指 PIP, 12=中指尖, 14/16=無名指, 18/20=小指
 *
 * 所有輸出座標都是 0..1 的「螢幕比例座標」，由無障礙服務換算成像素。
 */
class GestureEngine(private val listener: Listener) {

    interface Listener {
        fun onCursor(x: Float, y: Float, state: CursorState, holdProgress: Float)
        fun onHandLost()
        fun onTap(x: Float, y: Float)
        fun onLongPress(x: Float, y: Float)
        fun onSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long)
        fun onBack()
        fun onHome()
    }

    enum class CursorState { HOVER, PINCH, POSE }

    data class Point(val x: Float, val y: Float)

    private enum class Pose { NONE, FIST, PEACE }

    companion object {
        // 鏡頭畫面中「有效區域」：手只要在中間 60% 移動就能涵蓋整個螢幕
        const val ACTIVE_MIN = 0.2f
        const val ACTIVE_MAX = 0.8f

        // 游標平滑（0~1，越小越穩但越慢）
        const val SMOOTHING = 0.35f

        // 捏合判定（拇指尖-食指尖距離 / 手掌長度），兩個門檻做遲滯避免抖動
        const val PINCH_ON = 0.30f
        const val PINCH_OFF = 0.45f

        // 捏合放開時移動小於此值 = 點擊，否則 = 滑動（螢幕比例）
        const val TAP_MAX_MOVE = 0.04f
        const val LONG_PRESS_MS = 600L

        const val FIST_HOLD_MS = 500L
        const val PEACE_HOLD_MS = 800L
        const val POSE_COOLDOWN_MS = 700L

        // 連續幾幀沒看到手才算手離開
        const val LOST_FRAMES_LIMIT = 5
    }

    private var aspect = 1f

    private var smoothX = -1f
    private var smoothY = -1f

    private var pinching = false
    private var pinchStartX = 0f
    private var pinchStartY = 0f
    private var pinchStartTime = 0L

    private var pose = Pose.NONE
    private var poseSince = 0L
    private var poseFired = false
    private var lastPoseActionTime = 0L

    private var lostFrames = 0

    /**
     * @param landmarks 21 個正規化座標（已轉正、已鏡像），沒偵測到手時傳 null
     * @param timeMs 單調遞增的時間戳
     * @param frameAspect 影像寬 / 高，用來修正距離計算
     */
    fun process(landmarks: List<Point>?, timeMs: Long, frameAspect: Float) {
        if (landmarks == null || landmarks.size < 21) {
            lostFrames++
            if (lostFrames == LOST_FRAMES_LIMIT) {
                reset()
                listener.onHandLost()
            }
            return
        }
        lostFrames = 0
        aspect = frameAspect

        val lm = landmarks
        val handSize = dist(lm[0], lm[9]).coerceAtLeast(1e-4f)
        val pinchRatio = dist(lm[4], lm[8]) / handSize

        val indexCurled = isCurled(lm, 8, 6)
        val middleCurled = isCurled(lm, 12, 10)
        val ringCurled = isCurled(lm, 16, 14)
        val pinkyCurled = isCurled(lm, 20, 18)

        // ---- 游標：用食指根部（5），捏合時比指尖穩定 ----
        val targetX = mapToScreen(lm[5].x)
        val targetY = mapToScreen(lm[5].y)
        if (smoothX < 0f) {
            smoothX = targetX
            smoothY = targetY
        } else {
            smoothX += (targetX - smoothX) * SMOOTHING
            smoothY += (targetY - smoothY) * SMOOTHING
        }

        // ---- 捏合 ----
        if (pinching) {
            when {
                // 食指捲起來 = 其實是在握拳，取消這次捏合
                indexCurled -> pinching = false
                pinchRatio > PINCH_OFF -> {
                    pinching = false
                    finishPinch(timeMs)
                }
            }
        } else if (pinchRatio < PINCH_ON && !indexCurled) {
            pinching = true
            pinchStartX = smoothX
            pinchStartY = smoothY
            pinchStartTime = timeMs
        }

        // ---- 靜態手勢（握拳 / YA） ----
        val currentPose = when {
            pinching -> Pose.NONE
            indexCurled && middleCurled && ringCurled && pinkyCurled -> Pose.FIST
            !indexCurled && !middleCurled && ringCurled && pinkyCurled -> Pose.PEACE
            else -> Pose.NONE
        }
        if (currentPose != pose) {
            pose = currentPose
            poseSince = timeMs
            poseFired = false
        }

        var progress = 0f
        if (pose != Pose.NONE && !poseFired) {
            val need = if (pose == Pose.FIST) FIST_HOLD_MS else PEACE_HOLD_MS
            progress = ((timeMs - poseSince).toFloat() / need).coerceIn(0f, 1f)
            if (progress >= 1f && timeMs - lastPoseActionTime > POSE_COOLDOWN_MS) {
                poseFired = true
                lastPoseActionTime = timeMs
                if (pose == Pose.FIST) listener.onBack() else listener.onHome()
            }
        }

        val state = when {
            pinching -> CursorState.PINCH
            pose != Pose.NONE -> CursorState.POSE
            else -> CursorState.HOVER
        }
        listener.onCursor(smoothX, smoothY, state, progress)
    }

    private fun finishPinch(timeMs: Long) {
        val moved = hypot(smoothX - pinchStartX, smoothY - pinchStartY)
        val duration = timeMs - pinchStartTime
        when {
            moved < TAP_MAX_MOVE && duration >= LONG_PRESS_MS ->
                listener.onLongPress(pinchStartX, pinchStartY)
            moved < TAP_MAX_MOVE ->
                listener.onTap(pinchStartX, pinchStartY)
            else ->
                listener.onSwipe(
                    pinchStartX, pinchStartY, smoothX, smoothY,
                    duration.coerceIn(100L, 500L)
                )
        }
    }

    private fun reset() {
        smoothX = -1f
        smoothY = -1f
        pinching = false
        pose = Pose.NONE
        poseFired = false
    }

    private fun mapToScreen(v: Float): Float =
        ((v - ACTIVE_MIN) / (ACTIVE_MAX - ACTIVE_MIN)).coerceIn(0f, 1f)

    /** 指尖比 PIP 關節更靠近手腕 = 手指捲起 */
    private fun isCurled(lm: List<Point>, tip: Int, pip: Int): Boolean =
        dist(lm[0], lm[tip]) < dist(lm[0], lm[pip])

    /** 修正寬高比後的距離（MediaPipe 的 x、y 各自以寬、高正規化） */
    private fun dist(a: Point, b: Point): Float =
        hypot((a.x - b.x) * aspect, a.y - b.y)
}
