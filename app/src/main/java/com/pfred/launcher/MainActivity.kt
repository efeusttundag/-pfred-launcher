package com.pfred.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import okhttp3.*
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    // Sinric Pro bilgilerini buraya gir (portal.sinric.pro)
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
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            webViewClient = WebViewClient()
            addJavascriptInterface(TvBridge(), "AndroidBridge")
            loadUrl("file:///android_asset/index.html")
        }
        setContentView(webView)
        connectSinricPro()
    }

    private fun connectSinricPro() {
        if (SINRIC_APP_KEY.startsWith("BURAYA")) return
        val client = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build()
        val request = Request.Builder()
            .url("wss://ws.sinric.pro")
            .addHeader("appkey", SINRIC_APP_KEY)
            .addHeader("deviceids", SINRIC_DEVICE_ID)
            .addHeader("platform", "android")
            .build()

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(ws: WebSocket, text: String) {
                try {
                    val json = JSONObject(text)
                    val payload = json.optJSONObject("payload") ?: return
                    val action = payload.optString("action")
                    val value = payload.optJSONObject("value")

                    runOnUiThread {
                        when (action) {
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
                                    input.contains("HDMI 1") -> switchHdmi(243)
                                    input.contains("HDMI 2") -> switchHdmi(244)
                                    input.contains("HDMI 3") -> switchHdmi(245)
                                }
                            }
                            "changeChannel" -> {
                                val ch = value?.optJSONObject("channel")?.optString("name", "")?.lowercase() ?: ""
                                when {
                                    ch.contains("youtube") -> launchPackage("com.teamsmart.videomanager.tv", "com.google.android.youtube.tv")
                                    ch.contains("spotify") -> launchPackage("com.spotify.tv.android")
                                    ch.contains("prime") -> launchPackage("com.amazon.amazonvideo.livingroom")
                                    ch.contains("exxen") -> launchPackage("com.exxen.android.tv")
                                    ch.contains("netflix") -> launchPackage("com.netflix.ninja")
                                }
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
        })
    }

    private fun switchHdmi(keyCode: Int) {
        try { Runtime.getRuntime().exec("input keyevent $keyCode") } catch (_: Exception) {}
    }

    private fun launchPackage(primary: String, fallback: String? = null) {
        val pm = packageManager
        val intent = pm.getLeanbackLaunchIntentForPackage(primary)
            ?: pm.getLaunchIntentForPackage(primary)
            ?: fallback?.let { pm.getLeanbackLaunchIntentForPackage(it) ?: pm.getLaunchIntentForPackage(it) }
        intent?.let { startActivity(it) }
    }

    inner class TvBridge {
        @JavascriptInterface
        fun launchApp(primary: String, fallback: String) = runOnUiThread {
            launchPackage(primary, fallback.ifEmpty { null })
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
