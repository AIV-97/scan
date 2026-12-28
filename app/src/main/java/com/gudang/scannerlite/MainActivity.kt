package com.gudang.scannerlite

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.webkit.*
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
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

    // Variabel untuk In-App Update (DownloadManager + BroadcastReceiver)
    private var currentDownloadId: Long = -1L
    private var updateFileName: String = "Scanner-Gudang-Lite-Update.apk"
    private var downloadReceiver: BroadcastReceiver? = null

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

    // Class Jembatan untuk Suara Voice, Beep, Browser, In-App Update & Native C++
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

        // --- Jembatan In-App Update: Unduh & Install APK langsung di dalam aplikasi ---
        @JavascriptInterface
        fun downloadAndInstallApk(url: String) {
            runOnUiThread {
                try {
                    // Cek izin "Install dari sumber tidak dikenal" (Android 8+)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
                        Toast.makeText(
                            this@MainActivity,
                            "Izinkan pemasangan aplikasi, lalu tekan Unduh kembali.",
                            Toast.LENGTH_LONG
                        ).show()
                        val permIntent = Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:$packageName")
                        )
                        startActivity(permIntent)
                        return@runOnUiThread
                    }

                    // Hapus file update lama jika ada
                    val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                    val targetFile = File(dir, updateFileName)
                    if (targetFile.exists()) targetFile.delete()

                    // Daftarkan receiver saat unduhan selesai
                    if (downloadReceiver == null) {
                        downloadReceiver = object : BroadcastReceiver() {
                            override fun onReceive(ctx: Context?, intent: Intent?) {
                                val id = intent?.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L) ?: -1L
                                if (id == currentDownloadId) {
                                    installDownloadedApk(targetFile)
                                }
                            }
                        }
                        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            registerReceiver(downloadReceiver, filter, Context.RECEIVER_EXPORTED)
                        } else {
                            @Suppress("UnspecifiedRegisterReceiverFlag")
                            registerReceiver(downloadReceiver, filter)
                        }
                    }

                    // Mulai unduhan APK di dalam aplikasi
                    val request = DownloadManager.Request(Uri.parse(url))
                        .setTitle("Memperbarui Scanner Gudang Lite")
                        .setDescription("Mengunduh versi terbaru...")
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        .setMimeType("application/vnd.android.package-archive")
                        .setDestinationInExternalFilesDir(
                            this@MainActivity,
                            Environment.DIRECTORY_DOWNLOADS,
                            updateFileName
                        )

                    val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                    currentDownloadId = dm.enqueue(request)
                    Toast.makeText(this@MainActivity, "Mengunduh pembaruan di dalam aplikasi...", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "Gagal mengunduh: ${e.message}", Toast.LENGTH_LONG).show()
                    openBrowser(url)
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

    private fun installDownloadedApk(apkFile: File) {
        try {
            if (!apkFile.exists()) {
                Toast.makeText(this, "File update tidak ditemukan.", Toast.LENGTH_SHORT).show()
                return
            }
            val apkUri: Uri = FileProvider.getUriForFile(
                this,
                "$packageName.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(installIntent)
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal membuka installer: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onDestroy() {
        downloadReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Exception) {}
        }
        tts?.shutdown()
        toneGen?.release()
        webView.destroy()
        super.onDestroy()
    }
}
