package com.thewolf.app

import android.content.Intent
import android.net.TrafficStats
import android.net.Uri
import android.net.VpnService
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Base64
import go.Seq
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder

class WolfVpnService : VpnService() {

    private var vpnInterface: ParcelFileDescriptor? = null
    private var coreController: CoreController? = null
    private var tunProcess: Process? = null

    private val handler = Handler(Looper.getMainLooper())
    private var lastRxBytes = 0L
    private var lastTxBytes = 0L
    private var isRunning = false

    companion object {
        const val ACTION_START = "com.thewolf.app.START_VPN"
        const val ACTION_STOP = "com.thewolf.app.STOP_VPN"
        const val ACTION_STATS = "com.thewolf.app.VPN_STATS"
        const val EXTRA_LINK = "extra_link"
        const val EXTRA_DL_SPEED = "extra_dl_speed"
        const val EXTRA_UL_SPEED = "extra_ul_speed"
        const val EXTRA_STATUS = "extra_status"
    }

    private val statsRunnable = object : Runnable {
        override fun run() {
            if (!isRunning) return
            val currentRx = TrafficStats.getTotalRxBytes()
            val currentTx = TrafficStats.getTotalTxBytes()
            val dl = if (lastRxBytes > 0) (currentRx - lastRxBytes).coerceAtLeast(0L) else 0L
            val ul = if (lastTxBytes > 0) (currentTx - lastTxBytes).coerceAtLeast(0L) else 0L
            lastRxBytes = currentRx
            lastTxBytes = currentTx

            val intent = Intent(ACTION_STATS).apply {
                setPackage(packageName)
                putExtra(EXTRA_DL_SPEED, dl)
                putExtra(EXTRA_UL_SPEED, ul)
            }
            sendBroadcast(intent)
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        Seq.setContext(applicationContext)
        Libv2ray.initCoreEnv(filesDir.absolutePath, "")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val link = intent.getStringExtra(EXTRA_LINK).orEmpty()
                if (link.isNotBlank()) {
                    startTunnel(link)
                }
            }
            ACTION_STOP -> {
                stopTunnel()
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun startTunnel(link: String) {
        stopTunnel()

        val configJson = try {
            buildXrayConfig(link)
        } catch (e: Exception) {
            broadcastStatus("CONFIG ERROR: ${e.message}")
            return
        }

        val builder = Builder()
            .setSession("THE WOLF")
            .addAddress("10.66.0.2", 30)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("1.1.1.1")
            .addDnsServer("8.8.8.8")
            .setMtu(1500)

        try {
            builder.addDisallowedApplication(packageName)
        } catch (_: Exception) {}

        vpnInterface = builder.establish() ?: return

        try {
            coreController = Libv2ray.newCoreController(object : CoreCallbackHandler {
                override fun onEmitStatus(p0: Long, p1: String?): Long = 0
                override fun shutdown(): Long = 0
                override fun startup(): Long = 0
            })
            coreController?.startLoop(configJson)
        } catch (e: Exception) {
            broadcastStatus("CORE ERROR: ${e.message}")
            stopTunnel()
            return
        }

        val tunYaml = File(filesDir, "tun.yml")
        tunYaml.writeText(
            """
            tunnel:
              mtu: 1500
              ipv4: 10.66.0.2
            socks5:
              port: 10808
              address: 127.0.0.1
              udp: 'udp'
            misc:
              task-stack-size: 81920
            """.trimIndent(),
            Charsets.UTF_8
        )

        val tunBin = File(applicationInfo.nativeLibraryDir, "libtun2socks.so")
        val fd = vpnInterface?.fd ?: -1
        if (tunBin.exists() && fd >= 0) {
            try {
                tunProcess = ProcessBuilder(
                    tunBin.absolutePath,
                    tunYaml.absolutePath
                ).apply {
                    environment()["TUN_FD"] = fd.toString()
                    directory(filesDir)
                    redirectErrorStream(true)
                }.start()
            } catch (_: Exception) {}
        }

        isRunning = true
        lastRxBytes = TrafficStats.getTotalRxBytes()
        lastTxBytes = TrafficStats.getTotalTxBytes()
        handler.post(statsRunnable)
    }

    private fun stopTunnel() {
        isRunning = false
        handler.removeCallbacks(statsRunnable)

        try {
            tunProcess?.destroy()
        } catch (_: Exception) {}
        tunProcess = null

        try {
            if (coreController?.isRunning == true) {
                coreController?.stopLoop()
            }
        } catch (_: Exception) {}
        coreController = null

        try {
            vpnInterface?.close()
        } catch (_: Exception) {}
        vpnInterface = null
    }

    private fun broadcastStatus(msg: String) {
        val intent = Intent(ACTION_STATS).apply {
            setPackage(packageName)
            putExtra(EXTRA_STATUS, msg)
        }
        sendBroadcast(intent)
    }

    private fun buildXrayConfig(link: String): String {
        val outbound = parseOutbound(link)

        val socksInbound = JSONObject().apply {
            put("tag", "socks-in")
            put("port", 10808)
            put("listen", "127.0.0.1")
            put("protocol", "socks")
            put("settings", JSONObject().put("udp", true).put("auth", "noauth"))
        }

        return JSONObject().apply {
            put("log", JSONObject().put("loglevel", "warning"))
            put("dns", JSONObject().put("servers", JSONArray().put("1.1.1.1").put("8.8.8.8")))
            put("inbounds", JSONArray().put(socksInbound))
            put(
                "outbounds",
                JSONArray()
                    .put(outbound)
                    .put(JSONObject().put("protocol", "freedom").put("tag", "direct"))
                    .put(JSONObject().put("protocol", "blackhole").put("tag", "block"))
            )
        }.toString(2)
    }

    private fun parseOutbound(link: String): JSONObject {
        val trimmed = link.trim()
        if (trimmed.startsWith("vless://")) {
            val uri = Uri.parse(trimmed)
            val uuid = (uri.userInfo ?: "").substringBefore(":")
            val host = uri.host ?: ""
            val port = if (uri.port > 0) uri.port else 443
            val net = uri.getQueryParameter("type") ?: "tcp"
            val sec = uri.getQueryParameter("security") ?: "none"
            val sni = uri.getQueryParameter("sni") ?: (uri.getQueryParameter("host") ?: host)
            val fp = uri.getQueryParameter("fp") ?: "chrome"
            val path = URLDecoder.decode(uri.getQueryParameter("path") ?: "/", "UTF-8")
            val hostHeader = uri.getQueryParameter("host") ?: sni

            val userObj = JSONObject().apply {
                put("id", uuid)
                put("encryption", "none")
                val flow = uri.getQueryParameter("flow")
                if (!flow.isNullOrBlank()) put("flow", flow)
            }
            val vnextItem = JSONObject().apply {
                put("address", host)
                put("port", port)
                put("users", JSONArray().put(userObj))
            }
            val stream = JSONObject().apply {
                put("network", net)
                put("security", sec)
                if (net == "ws") {
                    put(
                        "wsSettings",
                        JSONObject()
                            .put("path", path)
                            .put("headers", JSONObject().put("Host", hostHeader))
                    )
                } else if (net == "grpc") {
                    put(
                        "grpcSettings",
                        JSONObject().put("serviceName", uri.getQueryParameter("serviceName") ?: "")
                    )
                }
                if (sec == "tls") {
                    put(
                        "tlsSettings",
                        JSONObject()
                            .put("serverName", sni)
                            .put("fingerprint", fp)
                            .put("allowInsecure", true)
                    )
                } else if (sec == "reality") {
                    put(
                        "realitySettings",
                        JSONObject()
                            .put("serverName", sni)
                            .put("fingerprint", fp)
                            .put("publicKey", uri.getQueryParameter("pbk") ?: "")
                            .put("shortId", uri.getQueryParameter("sid") ?: "")
                            .put("spiderX", URLDecoder.decode(uri.getQueryParameter("spx") ?: "/", "UTF-8"))
                    )
                }
            }
            return JSONObject().apply {
                put("tag", "proxy")
                put("protocol", "vless")
                put("settings", JSONObject().put("vnext", JSONArray().put(vnextItem)))
                put("streamSettings", stream)
            }
        }

        if (trimmed.startsWith("vmess://")) {
            var b64 = trimmed.removePrefix("vmess://")
            val mod = b64.length % 4
            if (mod > 0) b64 += "=".repeat(4 - mod)
            val obj = JSONObject(String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8))
            val net = obj.optString("net", "tcp")
            val tls = obj.optString("tls", "none")
            val host = obj.optString("add")
            val sni = obj.optString("sni").ifBlank { obj.optString("host").ifBlank { host } }

            val userObj = JSONObject().apply {
                put("id", obj.optString("id"))
                put("alterId", obj.optInt("aid", 0))
                put("security", obj.optString("scy", "auto"))
            }
            val vnextItem = JSONObject().apply {
                put("address", host)
                put("port", obj.optInt("port", 443))
                put("users", JSONArray().put(userObj))
            }
            val stream = JSONObject().apply {
                put("network", net)
                put("security", if (tls == "tls") "tls" else "none")
                if (net == "ws") {
                    put(
                        "wsSettings",
                        JSONObject()
                            .put("path", obj.optString("path", "/"))
                            .put("headers", JSONObject().put("Host", obj.optString("host", sni)))
                    )
                }
                if (tls == "tls") {
                    put(
                        "tlsSettings",
                        JSONObject()
                            .put("serverName", sni)
                            .put("allowInsecure", true)
                    )
                }
            }
            return JSONObject().apply {
                put("tag", "proxy")
                put("protocol", "vmess")
                put("settings", JSONObject().put("vnext", JSONArray().put(vnextItem)))
                put("streamSettings", stream)
            }
        }

        throw IllegalArgumentException("Unsupported config link")
    }

    override fun onDestroy() {
        stopTunnel()
        super.onDestroy()
    }
}
