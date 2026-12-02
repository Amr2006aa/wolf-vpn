package com.thewolf.app

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var wolfCanvas: WolfCanvasView
    private val uiHandler = Handler(Looper.getMainLooper())
    private var lastFrameMs = 0L
    private var elapsedSeconds = 0L

    private val animRunnable = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            val dt = if (lastFrameMs > 0L) ((now - lastFrameMs) / 1000f).coerceIn(0.005f, 0.1f) else 0.016f
            lastFrameMs = now
            wolfCanvas.stepAnimation(dt)
            uiHandler.postDelayed(this, 16L)
        }
    }

    private val sessionRunnable = object : Runnable {
        override fun run() {
            if (wolfCanvas.isConnected) {
                elapsedSeconds += 1L
                val hrs = elapsedSeconds / 3600
                val mins = (elapsedSeconds % 3600) / 60
                val secs = elapsedSeconds % 60
                wolfCanvas.sessionText = String.format(Locale.US, "%02d:%02d:%02d", hrs, mins, secs)
            }
            uiHandler.postDelayed(this, 1000L)
        }
    }

    private val statsReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != WolfVpnService.ACTION_STATS) return
            val statusErr = intent.getStringExtra(WolfVpnService.EXTRA_STATUS)
            if (!statusErr.isNullOrBlank()) {
                wolfCanvas.statusMode = "WARN"
                wolfCanvas.isConnected = false
                Toast.makeText(this@MainActivity, statusErr, Toast.LENGTH_LONG).show()
                return
            }
            val dl = intent.getLongExtra(WolfVpnService.EXTRA_DL_SPEED, 0L)
            val ul = intent.getLongExtra(WolfVpnService.EXTRA_UL_SPEED, 0L)
            if (wolfCanvas.isConnected) {
                wolfCanvas.statusMode = "ON"
                wolfCanvas.dlSpeedText = "↓ ${formatSpeed(dl)}"
                wolfCanvas.ulSpeedText = "↑ ${formatSpeed(ul)}"
            }
        }
    }

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            activateVpn()
        } else {
            Toast.makeText(this, "VPN permission denied", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = FrameLayout(this)
        wolfCanvas = WolfCanvasView(this).apply {
            serverLabel = getSavedServerName()
            statusMode = "OFF"
            isConnected = false
        }

        root.addView(
            wolfCanvas,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        )

        wolfCanvas.setOnTouchListener { view, event ->
            if (event.action == MotionEvent.ACTION_UP) {
                view.performClick()
                val x = event.x
                val y = event.y

                if (wolfCanvas.gearRect.contains(x, y)) {
                    showConfigDialog()
                    return@setOnTouchListener true
                }

                val dx = x - wolfCanvas.orbCx
                val dy = y - wolfCanvas.orbCy
                val distSq = dx * dx + dy * dy
                val hitR = wolfCanvas.orbRadius + 36f
                if (distSq <= hitR * hitR) {
                    if (wolfCanvas.isConnected) {
                        disconnectVpn()
                    } else {
                        val link = getSavedLink()
                        if (link.isBlank()) {
                            showConfigDialog()
                        } else {
                            val prep = VpnService.prepare(this)
                            if (prep != null) {
                                vpnPermissionLauncher.launch(prep)
                            } else {
                                activateVpn()
                            }
                        }
                    }
                    return@setOnTouchListener true
                }
            }
            true
        }

        setContentView(root)
    }

    override fun onStart() {
        super.onStart()
        lastFrameMs = System.currentTimeMillis()
        uiHandler.post(animRunnable)
        uiHandler.post(sessionRunnable)

        val filter = IntentFilter(WolfVpnService.ACTION_STATS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(statsReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(statsReceiver, filter)
        }
    }

    override fun onStop() {
        uiHandler.removeCallbacks(animRunnable)
        uiHandler.removeCallbacks(sessionRunnable)
        try {
            unregisterReceiver(statsReceiver)
        } catch (_: Exception) {}
        super.onStop()
    }

    private fun activateVpn() {
        val link = getSavedLink()
        val intent = Intent(this, WolfVpnService::class.java).apply {
            action = WolfVpnService.ACTION_START
            putExtra(WolfVpnService.EXTRA_LINK, link)
        }
        startService(intent)
        elapsedSeconds = 0L
        wolfCanvas.sessionText = "00:00:00"
        wolfCanvas.isConnected = true
        wolfCanvas.statusMode = "WAIT"
    }

    private fun disconnectVpn() {
        val intent = Intent(this, WolfVpnService::class.java).apply {
            action = WolfVpnService.ACTION_STOP
        }
        startService(intent)
        wolfCanvas.isConnected = false
        wolfCanvas.statusMode = "OFF"
        wolfCanvas.dlSpeedText = "↓ 0.0 KB/s"
        wolfCanvas.ulSpeedText = "↑ 0.0 KB/s"
    }

    private fun showConfigDialog() {
        val input = EditText(this).apply {
            hint = "vless:// or vmess://"
            setText(getSavedLink())
            setPadding(32, 32, 32, 32)
        }

        AlertDialog.Builder(this)
            .setTitle("SERVER CONFIG")
            .setView(input)
            .setPositiveButton("SAVE") { _, _ ->
                val raw = input.text.toString().trim()
                getSharedPreferences("wolf_prefs", MODE_PRIVATE)
                    .edit()
                    .putString("vpn_link", raw)
                    .apply()
                wolfCanvas.serverLabel = getSavedServerName()
                wolfCanvas.invalidate()
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun getSavedLink(): String {
        return getSharedPreferences("wolf_prefs", MODE_PRIVATE)
            .getString("vpn_link", "")
            .orEmpty()
    }

    private fun getSavedServerName(): String {
        val link = getSavedLink()
        if (link.isBlank()) return "NONE"
        val hash = link.substringAfter("#", "")
        return if (hash.isNotBlank()) hash.take(18) else link.take(16) + "..."
    }

    private fun formatSpeed(bytesPerSec: Long): String {
        return when {
            bytesPerSec >= 1024 * 1024 -> String.format(Locale.US, "%.2f MB/s", bytesPerSec / (1024.0 * 1024.0))
            bytesPerSec >= 1024 -> String.format(Locale.US, "%.1f KB/s", bytesPerSec / 1024.0)
            else -> "$bytesPerSec B/s"
        }
    }
}
