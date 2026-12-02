package com.thewolf.app

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var wolfCanvas: WolfCanvasView
    private lateinit var statusText: TextView
    private lateinit var speedText: TextView
    private lateinit var serverText: TextView
    private var isConnected = false

    private val statsReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != WolfVpnService.ACTION_STATS) return
            val statusErr = intent.getStringExtra(WolfVpnService.EXTRA_STATUS)
            if (!statusErr.isNullOrBlank()) {
                statusText.text = statusErr
                statusText.setTextColor(Color.parseColor("#FF1744"))
                return
            }
            val dl = intent.getLongExtra(WolfVpnService.EXTRA_DL_SPEED, 0L)
            val ul = intent.getLongExtra(WolfVpnService.EXTRA_UL_SPEED, 0L)
            if (isConnected) {
                speedText.text = "↓ ${formatSpeed(dl)}   |   ↑ ${formatSpeed(ul)}"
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

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#07080D"))
        }

        wolfCanvas = WolfCanvasView(this)
        root.addView(
            wolfCanvas,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(48, 84, 48, 24)
        }

        val gearBtn = TextView(this).apply {
            text = "⚙"
            textSize = 26f
            setTextColor(Color.parseColor("#FF2A4B"))
            setPadding(16, 8, 24, 8)
            setOnClickListener { showConfigDialog() }
        }

        val titleText = TextView(this).apply {
            text = "THE WOLF"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.25f
            setTextColor(Color.WHITE)
        }

        topBar.addView(gearBtn)
        topBar.addView(titleText)
        root.addView(
            topBar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        )

        val bottomPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(48, 24, 48, 96)
        }

        statusText = TextView(this).apply {
            text = "DISCONNECTED"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.2f
            setTextColor(Color.parseColor("#FF2A4B"))
            gravity = Gravity.CENTER
        }

        speedText = TextView(this).apply {
            text = "↓ 0.0 KB/s   |   ↑ 0.0 KB/s"
            textSize = 14f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#00E5FF"))
            gravity = Gravity.CENTER
            setPadding(0, 14, 0, 10)
        }

        serverText = TextView(this).apply {
            text = "ACTIVE SERVER: ${getSavedServerName()}"
            textSize = 12f
            setTextColor(Color.parseColor("#8A93A6"))
            gravity = Gravity.CENTER
        }

        bottomPanel.addView(statusText)
        bottomPanel.addView(speedText)
        bottomPanel.addView(serverText)

        root.addView(
            bottomPanel,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        )

        wolfCanvas.setOnClickListener {
            if (isConnected) {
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
        }

        setContentView(root)
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(WolfVpnService.ACTION_STATS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(statsReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(statsReceiver, filter)
        }
    }

    override fun onStop() {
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
        isConnected = true
        wolfCanvas.setConnected(true)
        statusText.text = "PROTECTED"
        statusText.setTextColor(Color.parseColor("#00E676"))
    }

    private fun disconnectVpn() {
        val intent = Intent(this, WolfVpnService::class.java).apply {
            action = WolfVpnService.ACTION_STOP
        }
        startService(intent)
        isConnected = false
        wolfCanvas.setConnected(false)
        statusText.text = "DISCONNECTED"
        statusText.setTextColor(Color.parseColor("#FF2A4B"))
        speedText.text = "↓ 0.0 KB/s   |   ↑ 0.0 KB/s"
    }

    private fun showConfigDialog() {
        val input = EditText(this).apply {
            hint = "vless:// or vmess://"
            setText(getSavedLink())
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setBackgroundColor(Color.parseColor("#141824"))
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
                serverText.text = "ACTIVE SERVER: ${getSavedServerName()}"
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
        return if (hash.isNotBlank()) hash.take(24) else link.take(22) + "..."
    }

    private fun formatSpeed(bytesPerSec: Long): String {
        return when {
            bytesPerSec >= 1024 * 1024 -> String.format(Locale.US, "%.2f MB/s", bytesPerSec / (1024.0 * 1024.0))
            bytesPerSec >= 1024 -> String.format(Locale.US, "%.1f KB/s", bytesPerSec / 1024.0)
            else -> "$bytesPerSec B/s"
        }
    }
}
