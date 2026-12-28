package com.gudang.scannerlite

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.webkit.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : AppCompatActivity() {

    // Memuat library native libscannercore.so saat aplikasi dijalankan
    companion object {
        init {
            System.loadLibrary("scannercore")
        }
    }

    // Deklarasi fungsi native C++ dari libscannercore.so
    private external fun nativeDetectCourier(resi: String): String
    private external fun nativeValidateResi(resi: String): String
    private external fun nativeVerifyAdmin(password: String): Boolean
    private external fun nativeThermalStartSession()
    private external fun nativeThermalRecordScan()
    private external fun nativeThermalGetTargetFps(): Int
    private external fun nativeThermalGetStatus(): String
    private external fun nativeThermalStopSession()

    private lateinit var webView: WebView
    private var tts: TextToSpeech? = null
    private var toneGen: ToneGenerator? = null
    private var pendingPermissionRequest: PermissionRequest? = null
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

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

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (filePathCallback == null) return@registerForActivityResult
        val results: Array<Uri>? = WebChromeClient.FileChooserParams.parseResult(
            result.resultCode,
            result.data
        )
        filePathCallback?.onReceiveValue(results)
        filePathCallback = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Pastikan tombol volume HP mengontrol volume Media/Suara Aplikasi
        volumeControlStream = AudioManager.STREAM_MUSIC

        // Inisialisasi ToneGenerator pada STREAM_MUSIC mengikuti volume HP/Bluetooth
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
            mediaPlaybackRequiresUserGesture = false
        }

        // Hubungkan jembatan Kotlin + C++ (.so) ke JavaScript sebagai window.AndroidNative
        webView.addJavascriptInterface(AndroidAudioBridge(this), "AndroidNative")
        webView.webViewClient = WebViewClient()

        // Minta izin kamera sejak awal saat aplikasi dibuka di HP agar WebView langsung siap
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestCameraPermission.launch(Manifest.permission.CAMERA)
        }

        // Menangani izin kamera & pemilih file (Galeri / CSV) dari index.html
        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    val isCameraGranted = ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED

                    if (isCameraGranted) {
                        // Berikan izin video capture secara eksplisit untuk kamera HP di WebView
                        request.grant(request.resources)
                    } else {
                        pendingPermissionRequest = request
                        requestCameraPermission.launch(Manifest.permission.CAMERA)
                    }
                }
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest) {
                super.onPermissionRequestCanceled(request)
                if (pendingPermissionRequest == request) {
                    pendingPermissionRequest = null
                }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback

                return try {
                    val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                    fileChooserLauncher.launch(intent)
                    true
                } catch (e: Exception) {
                    this@MainActivity.filePathCallback = null
                    false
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

    // Class Jembatan untuk Suara Voice, Beep, Browser & Native C++
    inner class AndroidAudioBridge(private val context: Context) {

        @JavascriptInterface
        fun speak(text: String) {
            runOnUiThread {
                val params = Bundle().apply {
                    putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
                }
                tts?.setPitch(1.0f)
                tts?.setSpeechRate(1.05f)
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, "gudang_tts")
            }
        }

        @JavascriptInterface
        fun speakWithStyle(text: String, pitch: Float, rate: Float) {
            runOnUiThread {
                val params = Bundle().apply {
                    putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
                }
                tts?.setPitch(pitch.coerceIn(0.5f, 2.0f))
                tts?.setSpeechRate(rate.coerceIn(0.5f, 2.0f))
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, "gudang_tts")
            }
        }

        @JavascriptInterface
        fun beepSuccess() {
            runOnUiThread {
                toneGen?.startTone(ToneGenerator.TONE_PROP_ACK, 180)
            }
        }

        @JavascriptInterface
        fun beepError() {
            runOnUiThread {
                toneGen?.startTone(ToneGenerator.TONE_SUP_ERROR, 400)
            }
        }

        @JavascriptInterface
        fun beepWarning() {
            runOnUiThread {
                toneGen?.startTone(ToneGenerator.TONE_PROP_BEEP2, 300)
            }
        }

        // --- Jembatan untuk membuka link download APK / Browser eksternal ---
        @JavascriptInterface
        fun openBrowser(url: String) {
            runOnUiThread {
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }

        // --- Jembatan ke fungsi C++ (.so) ---
        @JavascriptInterface
        fun detectCourierNative(resi: String): String {
            return nativeDetectCourier(resi)
        }

        @JavascriptInterface
        fun validateResiNative(resi: String): String {
            return nativeValidateResi(resi)
        }

        @JavascriptInterface
        fun verifyAdminNative(password: String): Boolean {
            return nativeVerifyAdmin(password)
        }

        // --- Jembatan Thermal Guard (Anti Panas & Hemat Baterai) ---
        @JavascriptInterface
        fun thermalStartSession() {
            nativeThermalStartSession()
        }

        @JavascriptInterface
        fun thermalRecordScan() {
            nativeThermalRecordScan()
        }

        @JavascriptInterface
        fun thermalGetTargetFps(): Int {
            return nativeThermalGetTargetFps()
        }

        @JavascriptInterface
        fun thermalGetStatus(): String {
            return nativeThermalGetStatus()
        }

        @JavascriptInterface
        fun thermalStopSession() {
            nativeThermalStopSession()
        }
    }

    override fun onDestroy() {
        tts?.shutdown()
        toneGen?.release()
        webView.destroy()
        super.onDestroy()
    }
}