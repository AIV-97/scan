package com.gudang.scannerlite

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.webkit.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var tts: TextToSpeech? = null
    private var toneGen: ToneGenerator? = null
    private var pendingPermissionRequest: PermissionRequest? = null

    private val requestCameraPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            pendingPermissionRequest?.grant(pendingPermissionRequest?.resources)
        } else {
            pendingPermissionRequest?.deny()
        }
        pendingPermissionRequest = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Pastikan tombol volume HP mengontrol volume Media/Suara Aplikasi
        volumeControlStream = AudioManager.STREAM_MUSIC

        // Inisialisasi ToneGenerator pada STREAM_MUSIC dengan volume 100% (Maksimal)
        toneGen = ToneGenerator(AudioManager.STREAM_MUSIC, 100)

        // Inisialisasi Text-To-Speech Bahasa Indonesia
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("id", "ID")
                tts?.setSpeechRate(1.05f)
                tts?.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
            }
        }

        webView = WebView(this)
        setContentView(webView)

        @Suppress("DEPRECATION")
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            allowFileAccessFromFileURLs = true
            allowUniversalAccessFromFileURLs = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            useWideViewPort = true
            loadWithOverviewMode = true
        }

        // Jembatan Native agar suara di index.html keluar lantang lewat speaker Android
        webView.addJavascriptInterface(AndroidAudioBridge(this), "AndroidNative")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                return false
            }
        }

        // Menangani izin kamera dari html5-qrcode di dalam index.html
        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    if (ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.CAMERA
                        ) == PackageManager.PERMISSION_GRANTED
                    ) {
                        request.grant(request.resources)
                    } else {
                        pendingPermissionRequest = request
                        requestCameraPermission.launch(Manifest.permission.CAMERA)
                    }
                }
            }
        }

        // Muat file index.html bawaan dari folder assets
        webView.loadUrl("file:///android_asset/index.html")

        // Tombol Back HP kembali ke halaman sebelumnya di WebView, bukan langsung keluar aplikasi
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    finish()
                }
            }
        })
    }

    // Class Jembatan untuk Suara Voice & Beep Maksimal
    inner class AndroidAudioBridge(private val context: Context) {

        private fun maximizeMediaVolumeIfLow() {
            try {
                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val currentVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                if (currentVol < (maxVol * 0.8)) {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (maxVol * 0.9).toInt(), 0)
                }
            } catch (_: Exception) {}
        }

        @JavascriptInterface
        fun speak(text: String) {
            runOnUiThread {
                maximizeMediaVolumeIfLow()
                val params = Bundle().apply {
                    putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
                }
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, "gudang_tts")
            }
        }

        @JavascriptInterface
        fun beepSuccess() {
            runOnUiThread {
                maximizeMediaVolumeIfLow()
                toneGen?.startTone(ToneGenerator.TONE_PROP_ACK, 180)
            }
        }

        @JavascriptInterface
        fun beepError() {
            runOnUiThread {
                maximizeMediaVolumeIfLow()
                toneGen?.startTone(ToneGenerator.TONE_SUP_ERROR, 400)
            }
        }

        @JavascriptInterface
        fun beepWarning() {
            runOnUiThread {
                maximizeMediaVolumeIfLow()
                toneGen?.startTone(ToneGenerator.TONE_PROP_BEEP2, 300)
            }
        }
    }

    override fun onDestroy() {
        tts?.shutdown()
        toneGen?.release()
        webView.destroy()
        super.onDestroy()
    }
}