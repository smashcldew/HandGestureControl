package com.cldew.handgesture

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class MainActivity : ComponentActivity() {

    private lateinit var statusText: TextView

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refreshStatus() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        statusText = TextView(this).apply { textSize = 16f }
        root.addView(statusText)
        root.addView(makeButton("1. 授予相機／通知權限") { requestPermissions() })
        root.addView(makeButton("2. 開啟無障礙服務") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(makeButton("3. 開始手勢控制") { startControl() })
        root.addView(makeButton("停止") { stopControl() })
        root.addView(TextView(this).apply {
            text = getString(R.string.usage)
            textSize = 14f
            setPadding(0, pad, 0, 0)
        })

        val scroll = ScrollView(this).apply { addView(root) }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun makeButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun hasCamera() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun isA11yOn() = GestureAccessibilityService.instance != null

    private fun requestPermissions() {
        val perms = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms += Manifest.permission.POST_NOTIFICATIONS
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    private fun startControl() {
        when {
            !hasCamera() -> toast("請先授予相機權限")
            !isA11yOn() -> toast("請先在無障礙設定中開啟「手勢控制」")
            else -> {
                ContextCompat.startForegroundService(this, Intent(this, GestureCameraService::class.java))
                toast("已開始，可以切換到其他 App 了")
                statusText.postDelayed({ refreshStatus() }, 500)
            }
        }
    }

    private fun stopControl() {
        stopService(Intent(this, GestureCameraService::class.java))
        statusText.postDelayed({ refreshStatus() }, 300)
    }

    private fun refreshStatus() {
        fun mark(ok: Boolean) = if (ok) "✅" else "❌"
        statusText.text = buildString {
            appendLine("${mark(hasCamera())} 相機權限")
            appendLine("${mark(isA11yOn())} 無障礙服務")
            append("${mark(GestureCameraService.isRunning)} 手勢控制執行中")
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
