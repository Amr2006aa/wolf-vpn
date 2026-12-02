package com.thewolf.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.MotionEvent
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import kotlin.math.hypot

class MainActivity : Activity() {

    private lateinit var canvasView: WolfCanvasView
    private lateinit var linkFile: File
    private val handler = Handler(Looper.getMainLooper())
    private var lastTickMs = 0L
    private var connectedSinceMs = 0L
    private var isConnecting = false

    companion object {
        private const val REQUEST_VPN = 1001
    }

    private val frameRunnable = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            val dt = if (lastTickMs == 0L) 0.016f else ((now - lastTickMs).coerceAtMost(100L) / 1000f)
            lastTickMs = now

            if (canvasView.isConnected && connectedSinceMs > 0L) {
                val sec = ((now - connectedSinceMs) / 1000L).coerceAtLeast(0L)
                val h = sec / 3600L
                val m = (sec % 3600L) / 60L
                val s = sec % 60L
                canvasView.sessionText = String.format("%02d:%02d:%02d", h, m, s)
            }

            canvasView.stepAnimation(dt)
            handler.postDelayed(this, 16L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        linkFile = File(filesDir, "saved_link.txt")
        canvasView = WolfCanvasView(this)
        refreshServerLabel()

        canvasView.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                handleTouch(event.x, event.y)
                true
            } else {
                false
            }
        }

        setContentView(canvasView)
        lastTickMs = System.currentTimeMillis()
        handler.post(frameRunnable)
    }

    private fun handleTouch(x: Float, y: Float) {
        if (canvasView.gearRect.contains(x, y)) {
            showConfigDialog()
            return
        }

        val distToOrb = hypot((x - canvasView.orbCx).toDouble(), (y - canvasView.orbCy).toDouble())
        if (distToOrb <= canvasView.orbRadius * 1.15) {
            toggleConnection()
        }
    }

    private fun toggleConnection() {
        if (isConnecting) {
            stopVpn()
            return
        }
        if (canvasView.isConnected) {
            stopVpn()
            return
        }

        val link = getSavedLink()
        if (link.isBlank()) {
            canvasView.statusMode = "WARN"
            Toast.makeText(this, "No server link saved. Tap top-left gear.", Toast.LENGTH_SHORT).show()
            handler.postDelayed({
                if (!canvasView.isConnected && !isConnecting) {
                    canvasView.statusMode = "OFF"
                }
            }, 1200L)
            return
        }

        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            startActivityForResult(prepareIntent, REQUEST_VPN)
        } else {
            startVpnWithLink(link)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_VPN) {
            if (resultCode == RESULT_OK) {
                val link = getSavedLink()
                if (link.isNotBlank()) startVpnWithLink(link)
            } else {
                canvasView.statusMode = "WARN"
                Toast.makeText(this, "VPN permission denied", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun startVpnWithLink(link: String) {
        isConnecting = true
        canvasView.statusMode = "WAIT"

        val intent = Intent(this, WolfVpnService::class.java).apply {
            action = WolfVpnService.ACTION_START
            putExtra(WolfVpnService.EXTRA_LINK, link)
        }
        startService(intent)

        handler.postDelayed({
            if (isConnecting) {
                isConnecting = false
                canvasView.isConnected = true
                canvasView.statusMode = "ON"
                connectedSinceMs = System.currentTimeMillis()
                canvasView.sessionText = "00:00:00"
            }
        }, 1200L)
    }

    private fun stopVpn() {
        isConnecting = false
        canvasView.isConnected = false
        canvasView.statusMode = "OFF"
        canvasView.sessionText = "00:00:00"
        connectedSinceMs = 0L

        val intent = Intent(this, WolfVpnService::class.java).apply {
            action = WolfVpnService.ACTION_STOP
        }
        startService(intent)
    }

    private fun showConfigDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 30, 40, 20)
            setBackgroundColor(Color.rgb(18, 20, 27))
        }

        val input = EditText(this).apply {
            setText(getSavedLink())
            hint = "Paste vless:// or vmess:// link"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setBackgroundColor(Color.rgb(24, 27, 36))
            minLines = 3
        }
        container.addView(input)

        val dialog = AlertDialog.Builder(this)
            .setTitle("SERVER CONFIG")
            .setView(container)
            .setNeutralButton("PASTE") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
                if (clip.isNotEmpty()) {
                    input.setText(clip)
                }
            }
            .setPositiveButton("SAVE") { _, _ ->
                val valLink = input.text.toString().trim()
                if (valLink.isEmpty()) {
                    Toast.makeText(this, "Link cannot be empty", Toast.LENGTH_SHORT).show()
                } else {
                    saveLink(valLink)
                    refreshServerLabel()
                    if (canvasView.isConnected) {
                        stopVpn()
                        startVpnWithLink(valLink)
                    }
                }
            }
            .setNegativeButton("CANCEL", null)
            .create()

        dialog.show()
    }

    private fun getSavedLink(): String {
        return if (linkFile.exists()) linkFile.readText(Charsets.UTF_8).trim() else ""
    }

    private fun saveLink(link: String) {
        linkFile.writeText(link.trim(), Charsets.UTF_8)
    }

    private fun refreshServerLabel() {
        val link = getSavedLink()
        canvasView.serverLabel = extractServerLabel(link)
    }

    private fun extractServerLabel(link: String): String {
        if (link.isBlank()) return "NONE"
        val hashIdx = link.indexOf('#')
        if (hashIdx != -1 && hashIdx < link.length - 1) {
            val raw = link.substring(hashIdx + 1)
            val decoded = URLDecoder.decode(raw, "UTF-8").trim().uppercase()
            if (decoded.isNotEmpty()) {
                return if (decoded.length > 18) decoded.take(18) + "..." else decoded
            }
        }
        if (link.startsWith("vmess://")) {
            try {
                var b64 = link.removePrefix("vmess://")
                val mod = b64.length % 4
                if (mod > 0) b64 += "=".repeat(4 - mod)
                val jsonStr = String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
                val ps = JSONObject(jsonStr).optString("ps", "").trim().uppercase()
                if (ps.isNotEmpty()) {
                    return if (ps.length > 18) ps.take(18) + "..." else ps
                }
            } catch (_: Exception) {}
        }
        val atIdx = link.indexOf('@')
        if (atIdx != -1) {
            val afterAt = link.substring(atIdx + 1)
            val host = afterAt.substringBefore(':').substringBefore('/').substringBefore('?').uppercase()
            if (host.isNotEmpty()) return if (host.length > 18) host.take(18) + "..." else host
        }
        return "VLESS NODE"
    }

    override fun onDestroy() {
        handler.removeCallbacks(frameRunnable)
        super.onDestroy()
    }
}
