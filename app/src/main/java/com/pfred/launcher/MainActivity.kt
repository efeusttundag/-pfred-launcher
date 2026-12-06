package com.pfred.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.tv.TvContract
import android.media.tv.TvInputManager
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import okhttp3.*
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    // Kendi Sinric Pro kodlarını tırnakların içine yapıştır
    private val SINRIC_APP_KEY = "5c045f9a-faa7-4def-870e-6df09d3f95ee"
    private val SINRIC_DEVICE_ID = "6b157be97d04ce9fd67ebd94"

    private lateinit var webView: WebView
    private lateinit var audioManager: AudioManager
    private var webSocket: WebSocket? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        webView = WebView(this).apply {
            setBackgroundColor(0xFF0A0A0A.toInt())
            isFocusable = true
            isFocusableInTouchMode = true
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    view?.requestFocus()
                }
            }
            addJavascriptInterface(TvBridge(), "AndroidBridge")
            loadUrl("file:///android_asset/index.html")
        }
        setContentView(webView)
        webView.requestFocus()
        connectSinricPro()
    }

    override fun onResume() {
        super.onResume()
        if (::webView.isInitialized) webView.requestFocus()
        sendPowerStateEvent("On")
    }

    private fun sendPowerStateEvent(state: String) {
        val ws = webSocket ?: return
        try {
            val now = System.currentTimeMillis() / 1000
            val eventJson = JSONObject().apply {
                put("header", JSONObject().apply {
                    put("payloadVersion", 2)
                    put("signatureVersion", 1)
                })
                put("payload", JSONObject().apply {
                    put("action", "setPowerState")
                    put("cause", JSONObject().put("type", "PHYSICAL_INTERACTION"))
                    put("createdAt", now)
                    put("deviceId", SINRIC_DEVICE_ID)
                    put("replyToken", UUID.randomUUID().toString())
                    put("type", "event")
                    put("value", JSONObject().put("state", state))
                })
            }
            ws.send(eventJson.toString())
        } catch (_: Exception) {}
    }

    private fun connectSinricPro() {
        if (SINRIC_APP_KEY.startsWith("BURAYA")) return
        val client = OkHttpClient.Builder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(25, TimeUnit.SECONDS)
            .build()
        val request = Request.Builder()
            .url("wss://ws.sinric.pro")
            .addHeader("appkey", SINRIC_APP_KEY)
            .addHeader("deviceids", SINRIC_DEVICE_ID)
            .addHeader("platform", "android")
            .build()

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                // Bağlanır bağlanmaz TV'nin AÇIK (On) olduğunu Sinric Pro ve Alexa'ya bildir
                sendPowerStateEvent("On")
            }

            override fun onMessage(ws: WebSocket, text: String) {
                try {
                    val json = JSONObject(text)
                    val payload = json.optJSONObject("payload") ?: return
                    val action = payload.optString("action")
                    val value = payload.optJSONObject("value")

                    runOnUiThread {
                        when (action) {
                            "setPowerState" -> {
                                val st = value?.optString("state", "On") ?: "On"
                                sendPowerStateEvent(st)
                            }
                            "adjustVolume" -> {
                                val vol = value?.optInt("volume", 0) ?: 0
                                val dir = if (vol >= 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
                            }
                            "setMute" -> {
                                val mute = value?.optBoolean("mute", false) ?: false
                                val dir = if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
                                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
                            }
                            "selectInput" -> {
                                val input = value?.optString("input", "")?.uppercase() ?: ""
                                when {
                                    input.contains("HDMI 1") -> switchHdmiByIndex(1)
                                    input.contains("HDMI 2") -> switchHdmiByIndex(2)
                                    input.contains("HDMI 3") -> switchHdmiByIndex(3)
                                }
                            }
                            "changeChannel" -> {
                                val ch = value?.optJSONObject("channel")?.optString("name", "")?.lowercase() ?: ""
                                when {
                                    ch.contains("youtube") || ch.contains("smart") -> launchSmartTube()
                                    ch.contains("spotify") -> launchFirstAvailable("com.spotify.tv.android")
                                    ch.contains("prime") -> launchFirstAvailable("com.amazon.amazonvideo.livingroom")
                                    ch.contains("exxen") -> launchFirstAvailable("com.exxen.android.tv")
                                    ch.contains("netflix") -> launchFirstAvailable("com.netflix.ninja")
                                }
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
        })
    }

    private fun switchHdmiByIndex(hdmiNumber: Int) {
        try {
            val tvManager = getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
            val inputs = tvManager?.tvInputList ?: emptyList()
            val hdmiInputs = inputs.filter {
                val label = it.loadLabel(this).toString().uppercase()
                val id = it.id.uppercase()
                label.contains("HDMI") || id.contains("HDMI")
            }
            val target = hdmiInputs.firstOrNull {
                val label = it.loadLabel(this).toString().uppercase()
                label.contains("HDMI $hdmiNumber") || label.contains("HDMI$hdmiNumber")
            } ?: hdmiInputs.getOrNull(hdmiNumber - 1)

            if (target != null) {
                val uri = TvContract.buildChannelUriForPassthroughInput(target.id)
                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
                return
            }
        } catch (_: Exception) {}

        val keyCode = when (hdmiNumber) {
            1 -> 243
            2 -> 244
            else -> 245
        }
        try { Runtime.getRuntime().exec("input keyevent $keyCode") } catch (_: Exception) {}
    }

    private fun launchSmartTube() {
        val pm = packageManager
        val installed = pm.getInstalledApplications(0)
        val smartPkg = installed.map { it.packageName }.firstOrNull { pkg ->
            val lower = pkg.lowercase()
            lower.contains("smarttube") || lower.contains("teamsmart") || lower.contains("liskovsoft")
        }
        if (smartPkg != null) {
            launchFirstAvailable(smartPkg)
            return
        }
        launchFirstAvailable("com.google.android.youtube.tv")
    }

    private fun launchFirstAvailable(vararg packages: String) {
        val pm = packageManager
        for (pkg in packages) {
            if (pkg.isBlank()) continue
            val intent = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                startActivity(intent)
                return
            }
        }
    }

    inner class TvBridge {
        @JavascriptInterface
        fun launchApp(pkgList: String) = runOnUiThread {
            if (pkgList == "SMARTTUBE") launchSmartTube()
            else launchFirstAvailable(*pkgList.split(",").toTypedArray())
        }

        @JavascriptInterface
        fun setHdmi(keyCode: Int) = runOnUiThread {
            val index = when (keyCode) {
                243 -> 1
                244 -> 2
                245 -> 3
                else -> keyCode
            }
            switchHdmiByIndex(index)
        }

        @JavascriptInterface
        fun openSettings() = runOnUiThread {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    override fun onBackPressed() {
        // Ana ekranda geri tuşu uygulamadan çıkmasın
    }
}
