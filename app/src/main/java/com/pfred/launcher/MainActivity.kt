package com.pfred.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import okhttp3.*
import org.json.JSONObject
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
            isFocusable = false
            isFocusableInTouchMode = false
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

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val code = event.keyCode
            val cmd = when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_SYSTEM_NAVIGATION_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> "LEFT"
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_SYSTEM_NAVIGATION_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_NEXT -> "RIGHT"
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_SYSTEM_NAVIGATION_UP, KeyEvent.KEYCODE_CHANNEL_UP -> "UP"
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_SYSTEM_NAVIGATION_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> "DOWN"
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_SPACE -> "OK"
                else -> "KEY_$code"
            }
            webView.post {
                webView.evaluateJavascript("window.onRemoteKey && window.onRemoteKey('$cmd');", null)
            }
            if (!cmd.startsWith("KEY_")) return true
        }
        return super.dispatchKeyEvent(event)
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

    private fun switchHdmi(keyCode: Int) {
        try { Runtime.getRuntime().exec("input keyevent $keyCode") } catch (_: Exception) {}
    }

    private fun launchSmartTube() {
        launchFirstAvailable(
            "com.teamsmart.videomanager.tv",
            "com.liskovsoft.smarttubetv.beta",
            "com.liskovsoft.smarttubetv",
            "com.liskovsoft.videomanager2",
            "com.google.android.youtube.tv"
        )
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
            switchHdmi(keyCode)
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
