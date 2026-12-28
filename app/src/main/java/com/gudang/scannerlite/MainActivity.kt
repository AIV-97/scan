// ... existing code ...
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
// ... existing code ...
    private var pendingPermissionRequest: PermissionRequest? = null
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var currentDownloadId: Long = -1L
    private var updateFileName: String = "Scanner-Gudang-Lite-Update.apk"
    private var downloadReceiver: BroadcastReceiver? = null
// ... existing code ...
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
                            context,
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
                            context,
                            Environment.DIRECTORY_DOWNLOADS,
                            updateFileName
                        )

                    val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                    currentDownloadId = dm.enqueue(request)
                    Toast.makeText(context, "Mengunduh pembaruan di dalam aplikasi...", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(context, "Gagal mengunduh: ${e.message}", Toast.LENGTH_LONG).show()
                    openBrowser(url)
                }
            }
        }
// ... existing code ...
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
