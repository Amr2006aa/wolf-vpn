package com.thewolf.app

import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder

class WolfVpnService : VpnService() {

    private var vpnInterface: ParcelFileDescriptor? = null
    private var coreProcess: Process? = null

    companion object {
        const val ACTION_START = "com.thewolf.app.START_VPN"
        const val ACTION_STOP = "com.thewolf.app.STOP_VPN"
        const val EXTRA_LINK = "extra_link"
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

        val configFile = File(filesDir, "config.json")
        configFile.writeText(buildXrayConfig(link), Charsets.UTF_8)

        val builder = Builder()
            .setSession("THE WOLF")
            .addAddress("10.66.0.2", 32)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("1.1.1.1")
            .addDnsServer("8.8.8.8")
            .setMtu(1500)

        vpnInterface = builder.establish() ?: return

        val nativeLibDir = applicationInfo.nativeLibraryDir
        val xrayBin = File(nativeLibDir, "libxray.so")
        if (xrayBin.exists()) {
            try {
                coreProcess = ProcessBuilder(
                    xrayBin.absolutePath,
                    "run",
                    "-c",
                    configFile.absolutePath
                )
                    .directory(filesDir)
                    .redirectErrorStream(true)
                    .start()
            } catch (_: Exception) {
                coreProcess = null
            }
        }
    }

    private fun stopTunnel() {
        try {
            coreProcess?.destroy()
            coreProcess?.waitFor()
        } catch (_: Exception) {}
        coreProcess = null

        try {
            vpnInterface?.close()
        } catch (_: Exception) {}
        vpnInterface = null
    }

    private fun buildXrayConfig(link: String): String {
        val outbound = parseOutbound(link)

        val httpInbound = JSONObject().apply {
            put("tag", "http-in")
            put("port", 10809)
            put("listen", "127.0.0.1")
            put("protocol", "http")
        }
        val socksInbound = JSONObject().apply {
            put("tag", "socks-in")
            put("port", 10808)
            put("listen", "127.0.0.1")
            put("protocol", "socks")
        }

        return JSONObject().apply {
            put("log", JSONObject().put("loglevel", "warning"))
            put("dns", JSONObject().put("servers", JSONArray().put("1.1.1.1").put("8.8.8.8")))
            put("inbounds", JSONArray().put(httpInbound).put(socksInbound))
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
            val userObj = JSONObject().apply {
                put("id", obj.optString("id"))
                put("alterId", obj.optInt("aid", 0))
                put("security", "auto")
            }
            val vnextItem = JSONObject().apply {
                put("address", obj.optString("add"))
                put("port", obj.optInt("port", 443))
                put("users", JSONArray().put(userObj))
            }
            val stream = JSONObject().apply {
                put("network", obj.optString("net", "tcp"))
                put("security", obj.optString("tls", "none"))
            }
            return JSONObject().apply {
                put("tag", "proxy")
                put("protocol", "vmess")
                put("settings", JSONObject().put("vnext", JSONArray().put(vnextItem)))
                put("streamSettings", stream)
            }
        }

        throw IllegalArgumentException("Unsupported link format")
    }

    override fun onDestroy() {
        stopTunnel()
        super.onDestroy()
    }
}
