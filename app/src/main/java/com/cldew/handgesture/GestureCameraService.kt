package com.cldew.handgesture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Matrix
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Display
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 前景服務（type=camera）：在背景持續開前鏡頭 → MediaPipe 手部關鍵點 → GestureEngine。
 * Android 14+ 規定：相機類型的前景服務必須在 App 位於前景時啟動，
 * 所以只能從 MainActivity 按「開始」啟動，之後切到其他 App 仍會繼續執行。
 */
class GestureCameraService : LifecycleService() {

    companion object {
        private const val TAG = "GestureCameraService"
        private const val CHANNEL_ID = "gesture_control"
        private const val NOTIFICATION_ID = 1
        const val ACTION_STOP = "com.cldew.handgesture.STOP"

        @Volatile
        var isRunning = false
            private set
    }

    private lateinit var cameraExecutor: ExecutorService
    private lateinit var displayManager: DisplayManager
    private lateinit var engine: GestureEngine

    @Volatile private var landmarker: HandLandmarker? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var lastTimestamp = 0L
    @Volatile private var frameAspect = 0.75f

    override fun onCreate() {
        super.onCreate()
        cameraExecutor = Executors.newSingleThreadExecutor()
        displayManager = getSystemService(DISPLAY_SERVICE) as DisplayManager
        engine = GestureEngine(GestureActions())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type)
        } catch (e: Exception) {
            Log.e(TAG, "無法啟動前景服務", e)
            stopSelf()
            return START_NOT_STICKY
        }

        if (!isRunning) {
            isRunning = true
            cameraExecutor.execute { setupLandmarker() }
            startCamera()
        }
        // 不用 STICKY：被系統殺掉後在背景重啟相機服務會被 Android 14+ 拒絕
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        imageAnalysis?.clearAnalyzer()
        super.onDestroy() // LifecycleService 會在這裡讓 CameraX 自動解除綁定
        cameraExecutor.execute {
            landmarker?.close()
            landmarker = null
        }
        cameraExecutor.shutdown()
        GestureAccessibilityService.instance?.hideCursor()
    }

    // ---------------- MediaPipe ----------------

    private fun setupLandmarker() {
        try {
            val baseOptions = BaseOptions.builder()
                .setModelAssetPath("hand_landmarker.task")
                .build()
            val options = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.LIVE_STREAM)
                .setNumHands(1)
                .setMinHandDetectionConfidence(0.5f)
                .setMinHandPresenceConfidence(0.5f)
                .setMinTrackingConfidence(0.5f)
                .setResultListener { result: HandLandmarkerResult, _ -> onResult(result) }
                .setErrorListener { e -> Log.e(TAG, "MediaPipe 錯誤", e) }
                .build()
            landmarker = HandLandmarker.createFromOptions(this, options)
        } catch (e: Exception) {
            Log.e(TAG, "載入手部模型失敗（assets 裡有 hand_landmarker.task 嗎？）", e)
        }
    }

    private fun onResult(result: HandLandmarkerResult) {
        val hand = result.landmarks().firstOrNull()
        val points = hand?.map { GestureEngine.Point(it.x(), it.y()) }
        engine.process(points, result.timestampMs(), frameAspect)
    }

    // ---------------- CameraX ----------------

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = providerFuture.get()
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(cameraExecutor) { proxy -> analyze(proxy) }
            imageAnalysis = analysis
            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
            } catch (e: Exception) {
                Log.e(TAG, "相機綁定失敗", e)
                stopSelf()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyze(proxy: ImageProxy) {
        val lm = landmarker
        if (lm == null) {
            proxy.close()
            return
        }
        updateTargetRotation()

        // 轉正 + 左右鏡像：手往右移，游標也往右
        val bitmap: Bitmap = try {
            val raw = proxy.toBitmap()
            val matrix = Matrix().apply {
                postRotate(proxy.imageInfo.rotationDegrees.toFloat())
                postScale(-1f, 1f)
            }
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, false)
        } finally {
            proxy.close()
        }
        frameAspect = bitmap.width.toFloat() / bitmap.height

        var ts = SystemClock.uptimeMillis()
        if (ts <= lastTimestamp) ts = lastTimestamp + 1
        lastTimestamp = ts

        try {
            lm.detectAsync(BitmapImageBuilder(bitmap).build(), ts)
        } catch (e: Exception) {
            Log.w(TAG, "detectAsync 失敗", e)
        }
    }

    /** 手機轉橫向時，更新影像旋轉角度，讓手勢方向和螢幕一致 */
    private fun updateTargetRotation() {
        val rotation = displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: return
        val analysis = imageAnalysis ?: return
        if (analysis.targetRotation != rotation) {
            ContextCompat.getMainExecutor(this).execute { analysis.targetRotation = rotation }
        }
    }

    // ---------------- 通知 ----------------

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "手勢控制", NotificationManager.IMPORTANCE_LOW)
        )
        val stopIntent = PendingIntent.getService(
            this, 0,
            Intent(this, GestureCameraService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openIntent = PendingIntent.getActivity(
            this, 1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("手勢控制執行中")
            .setContentText("前鏡頭正在偵測手勢")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "停止", stopIntent)
            .build()
    }

    // ---------------- 手勢 → 無障礙動作 ----------------

    private inner class GestureActions : GestureEngine.Listener {
        private fun a11y() = GestureAccessibilityService.instance

        override fun onCursor(x: Float, y: Float, state: GestureEngine.CursorState, holdProgress: Float) {
            a11y()?.updateCursor(x, y, state, holdProgress)
        }

        override fun onHandLost() {
            a11y()?.hideCursor()
        }

        override fun onTap(x: Float, y: Float) {
            a11y()?.tap(x, y)
        }

        override fun onLongPress(x: Float, y: Float) {
            a11y()?.longPress(x, y)
        }

        override fun onSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long) {
            a11y()?.swipe(x1, y1, x2, y2, durationMs)
        }

        override fun onBack() {
            a11y()?.back()
        }

        override fun onHome() {
            a11y()?.home()
        }
    }
}
