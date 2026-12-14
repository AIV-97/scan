package com.gudang.scannerlite

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors

// --- KONFIGURASI SUPABASE ---
const val SUPABASE_URL = "https://nbrjiefyiodfansdeckz.supabase.co"
const val SUPABASE_KEY = "sb_publishable_FUW2oVBLXpCMMWIUQXhZ8A_oYbgaLs2"

data class ResiItem(
    val id: String,
    val jam: String,
    val resi: String,
    val kurir: String,
    val toko: String,
    val timestamp: Long
)

class MainActivity : ComponentActivity() {
    private var tts: TextToSpeech? = null
    private val toneGen = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("id", "ID")
            }
        }

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                ScannerGudangApp(
                    onSpeak = { text ->
                        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, null)
                    },
                    onBeepSuccess = {
                        toneGen.startTone(ToneGenerator.TONE_PROP_ACK, 150)
                    },
                    onBeepError = {
                        toneGen.startTone(ToneGenerator.TONE_SUP_ERROR, 350)
                    }
                )
            }
        }
    }

    override fun onDestroy() {
        tts?.shutdown()
        toneGen.release()
        super.onDestroy()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScannerGudangApp(
    onSpeak: (String) -> Unit,
    onBeepSuccess: () -> Unit,
    onBeepError: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val client = remember { OkHttpClient() }

    // State Aplikasi
    var isLocked by remember { mutableStateOf(true) }
    var isAdmin by remember { mutableStateOf(false) }
    var passInput by remember { mutableStateOf("") }
    var loginError by remember { mutableStateOf(false) }

    val storeList = remember {
        listOf(
            "TIKTOK CADDLE", "TIKTOK DELDEL", "TIKTOK ENZY KIDS", "TIKTOK FIORA",
            "TIKTOK KIDDOS", "TIKTOK KIRANA", "TIKTOK LOURES", "TIKTOK PAYPIS",
            "TIKTOK SHEIN KIDS", "TIKTOK TOPKNOT", "TIKTOK VELOCE",
            "SHOPEE BEKIDS", "SHOPEE BUNNIES", "SHOPEE CADDLE", "SHOPEE DIAGON",
            "SHOPEE JENITS", "SHOPEE KEEPER", "SHOPEE KIFA", "SHOPEE LITTLEBEES",
            "SHOPEE LOURES", "SHOPEE MONDAY", "SHOPEE PAYPISS", "SHOPEE PICCALIO",
            "SHOPEE PICKLES", "SHOPEE PICKME", "SHOPEE PUFFIN", "SHOPEE SALLADA",
            "SHOPEE SEEKER", "SHOPEE SONI", "SHOPEE SYMUSS", "SHOPEE THANKMEN",
            "SHOPEE ZOULPAY", "LAZADA LITTLEBEES", "LAZADA WINSTAR"
        )
    }
    var selectedStore by remember { mutableStateOf(storeList[0]) }
    var expandedStoreDropdown by remember { mutableStateOf(false) }

    var scanInput by remember { mutableStateOf("") }
    var searchInput by remember { mutableStateOf("") }
    var statusMessage by remember { mutableStateOf("Sistem Native Siap") }
    var statusColor by remember { mutableStateOf(Color(0xFF60A5FA)) }

    var resiList by remember { mutableStateOf<List<ResiItem>>(emptyList()) }
    var isLoadingData by remember { mutableStateOf(false) }

    // State Kamera Scanner
    var showCamera by remember { mutableStateOf(false) }
    var isTorchOn by remember { mutableStateOf(false) }
    var alertDialogMessage by remember { mutableStateOf<String?>(null) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) showCamera = true
        else alertDialogMessage = "Izin kamera diperlukan untuk memindai barcode."
    }

    // Fungsi Ambil Data dari Supabase
    suspend fun fetchFromSupabase() {
        isLoadingData = true
        withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url("$SUPABASE_URL/rest/v1/gudang_data?select=*&order=timestamp.desc")
                    .addHeader("apikey", SUPABASE_KEY)
                    .addHeader("Authorization", "Bearer $SUPABASE_KEY")
                    .build()

                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val bodyStr = response.body?.string() ?: "[]"
                        val jsonArray = JSONArray(bodyStr)
                        val loaded = mutableListOf<ResiItem>()
                        for (i in 0 until jsonArray.length()) {
                            val obj = jsonArray.getJSONObject(i)
                            loaded.add(
                                ResiItem(
                                    id = obj.optString("id"),
                                    jam = obj.optString("jam"),
                                    resi = obj.optString("resi"),
                                    kurir = obj.optString("kurir"),
                                    toko = obj.optString("toko"),
                                    timestamp = obj.optLong("timestamp", 0L)
                                )
                            )
                        }
                        resiList = loaded
                    }
                }
            } catch (e: Exception) {
                Log.e("Supabase", "Fetch error: ${e.message}")
            } finally {
                isLoadingData = false
            }
        }
    }

    // Fungsi Simpan ke Supabase
    suspend fun insertToSupabase(item: ResiItem) {
        withContext(Dispatchers.IO) {
            try {
                val json = JSONObject().apply {
                    put("id", item.id)
                    put("jam", item.jam)
                    put("resi", item.resi)
                    put("kurir", item.kurir)
                    put("toko", item.toko)
                    put("timestamp", item.timestamp)
                }
                val body = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                val request = Request.Builder()
                    .url("$SUPABASE_URL/rest/v1/gudang_data")
                    .addHeader("apikey", SUPABASE_KEY)
                    .addHeader("Authorization", "Bearer $SUPABASE_KEY")
                    .addHeader("Content-Type", "application/json")
                    .post(body)
                    .build()

                client.newCall(request).execute().close()
            } catch (e: Exception) {
                Log.e("Supabase", "Insert error: ${e.message}")
            }
        }
    }

    // Fungsi Hapus dari Supabase
    suspend fun deleteFromSupabase(id: String) {
        withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url("$SUPABASE_URL/rest/v1/gudang_data?id=eq.$id")
                    .addHeader("apikey", SUPABASE_KEY)
                    .addHeader("Authorization", "Bearer $SUPABASE_KEY")
                    .delete()
                    .build()
                client.newCall(request).execute().close()
            } catch (e: Exception) {
                Log.e("Supabase", "Delete error: ${e.message}")
            }
        }
    }

    LaunchedEffect(Unit) {
        fetchFromSupabase()
    }

    // Deteksi Kurir
    fun getKurir(r: String): String {
        val up = r.uppercase()
        return when {
            up.startsWith("CM") -> "JNE"
            up.startsWith("JP") || up.startsWith("JX") || up.startsWith("JY") -> "J&T"
            up.startsWith("SPX") -> "ShopeeXpress"
            up.startsWith("LX") || up.startsWith("LZ") || up.startsWith("LJ") || up.startsWith("LEX") -> "Lazada"
            else -> "Other"
        }
    }

    // Validasi & Tambah Resi
    fun prosesTambahResi(rawResi: String) {
        val v = rawResi.trim().replace("\\s+".toRegex(), "").uppercase()
        if (v.isEmpty()) return

        val kurir = getKurir(v)
        if (kurir == "Other") {
            onBeepError()
            onSpeak("Format salah")
            scanInput = ""
            return
        }

        // Validasi Panjang Karakter
        if (v.startsWith("SPX") && v.length != 17) {
            onBeepError()
            onSpeak("Karakter tidak sesuai")
            alertDialogMessage = "❌ Resi SPX harus 17 karakter (Terbaca: ${v.length})."
            scanInput = ""
            return
        }
        if ((v.startsWith("JX") || v.startsWith("JP") || v.startsWith("JY")) && v.length != 12) {
            onBeepError()
            onSpeak("Karakter tidak sesuai")
            alertDialogMessage = "❌ Resi J&T harus 12 karakter (Terbaca: ${v.length})."
            scanInput = ""
            return
        }

        // Cek Duplikat
        if (resiList.any { it.resi.equals(v, ignoreCase = true) }) {
            onBeepError()
            onSpeak("Duplikat")
            statusMessage = "⚠️ RESI DUPLIKAT: $v"
            statusColor = Color(0xFFEF4444)
            scanInput = ""
            return
        }

        // Cek Kesesuaian Toko
        val tokoUp = selectedStore.uppercase()
        var isJneShopeeWarning = false

        if (tokoUp.startsWith("TIKTOK") && kurir != "J&T") {
            onBeepError()
            onSpeak("Bukan resi J and T")
            alertDialogMessage = "❌ Toko TIKTOK hanya menerima resi J&T!"
            scanInput = ""
            return
        } else if (tokoUp.startsWith("SHOPEE")) {
            if (kurir == "JNE") {
                isJneShopeeWarning = true
            } else if (kurir != "ShopeeXpress") {
                onBeepError()
                onSpeak("Bukan resi Shopee atau JNE")
                alertDialogMessage = "❌ Toko SHOPEE hanya menerima resi SPX atau JNE!"
                scanInput = ""
                return
            }
        } else if (tokoUp.startsWith("LAZADA") && kurir !in listOf("Lazada", "JNE", "J&T")) {
            onBeepError()
            onSpeak("Bukan resi Lazada")
            alertDialogMessage = "❌ Toko LAZADA hanya menerima LEX, JNE, atau J&T!"
            scanInput = ""
            return
        }

        val now = System.currentTimeMillis()
        val jam = SimpleDateFormat("HH:mm", Locale("id", "ID")).format(Date(now))
        val docId = "${now}_${UUID.randomUUID().toString().take(6)}"
        val newItem = ResiItem(docId, jam, v, kurir, selectedStore, now)

        resiList = listOf(newItem) + resiList
        scanInput = ""

        scope.launch { insertToSupabase(newItem) }

        if (isJneShopeeWarning) {
            onBeepError()
            onSpeak("Pisahkan resi JNE")
            statusMessage = "⚠️ RESI JNE TERSIMPAN - PISAHKAN PAKET!"
            statusColor = Color(0xFFF59E0B)
            alertDialogMessage = "⚠️ RESI JNE TERDETEKSI DI SHOPEE ($v)\n\nHarap PISAHKAN paket ini dari tumpukan SPX!"
        } else {
            onBeepSuccess()
            onSpeak("Berhasil")
            statusMessage = "✅ Berhasil: $v ($kurir)"
            statusColor = Color(0xFF10B981)
        }
    }

    // --- TAMPILAN LAYAR KUNCI (LOGIN) ---
    if (isLocked) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF020617)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    Icons.Default.Lock,
                    contentDescription = "Lock",
                    tint = Color(0xFF60A5FA),
                    modifier = Modifier.size(64.dp)
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text("Akses Gudang Native", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text("Masukkan password admin untuk scan", fontSize = 13.sp, color = Color.Gray)
                Spacer(modifier = Modifier.height(24.dp))

                OutlinedTextField(
                    value = passInput,
                    onValueChange = { passInput = it; loginError = false },
                    label = { Text("Password Admin") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (loginError) {
                    Text("⚠️ Password salah!", color = Color(0xFFEF4444), fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                }
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = {
                        if (passInput == "admin123") {
                            isAdmin = true
                            isLocked = false
                            passInput = ""
                        } else {
                            loginError = true
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Masuk sebagai Admin", fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = {
                        isAdmin = false
                        isLocked = false
                    },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Masuk Mode Guest (Lihat Data)")
                }
            }
        }
        return
    }

    // --- DIALOG PERINGATAN ---
    alertDialogMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { alertDialogMessage = null },
            title = { Text("Informasi") },
            text = { Text(msg) },
            confirmButton = {
                TextButton(onClick = { alertDialogMessage = null }) { Text("Tutup") }
            }
        )
    }

    // --- LAYAR PEMINDAI KAMERA NATIVE (ML KIT) ---
    if (showCamera) {
        NativeCameraScannerDialog(
            isTorchOn = isTorchOn,
            onToggleTorch = { isTorchOn = !isTorchOn },
            onBarcodeDetected = { code ->
                prosesTambahResi(code)
            },
            onClose = {
                showCamera = false
                isTorchOn = false
            }
        )
    }

    // --- TAMPILAN UTAMA APLIKASI ---
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("GUDANG CIBADUYUT 85", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                        Text("Kotlin Native • Supabase Realtime", fontSize = 11.sp, color = Color(0xFF60A5FA))
                    }
                },
                actions = {
                    IconButton(onClick = { scope.launch { fetchFromSupabase() } }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Sync")
                    }
                    IconButton(onClick = { isLocked = true; isAdmin = false }) {
                        Icon(Icons.Default.Lock, contentDescription = "Kunci")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF0F172A))
            )
        },
        containerColor = Color(0xFF020617)
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
        ) {
            // Card Input Toko & Scan
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF0F172A)),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("PILIH TOKO", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF60A5FA))
                    Spacer(modifier = Modifier.height(6.dp))

                    ExposedDropdownMenuBox(
                        expanded = expandedStoreDropdown,
                        onExpandedChange = { expandedStoreDropdown = !expandedStoreDropdown }
                    ) {
                        OutlinedTextField(
                            value = selectedStore,
                            onValueChange = {},
                            readOnly = true,
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expandedStoreDropdown) },
                            modifier = Modifier.menuAnchor().fillMaxWidth()
                        )
                        ExposedDropdownMenu(
                            expanded = expandedStoreDropdown,
                            onDismissRequest = { expandedStoreDropdown = false }
                        ) {
                            storeList.forEach { store ->
                                DropdownMenuItem(
                                    text = { Text(store) },
                                    onClick = {
                                        selectedStore = store
                                        expandedStoreDropdown = false
                                    }
                                )
                            }
                        }
                    }

                    if (isAdmin) {
                        Spacer(modifier = Modifier.height(14.dp))
                        Text("SCAN BARCODE / MANUAL", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF60A5FA))
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = scanInput,
                                onValueChange = { scanInput = it },
                                placeholder = { Text("Ketik / Scan resi...") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { prosesTambahResi(scanInput) }),
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = {
                                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                                        showCamera = true
                                    } else {
                                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                    }
                                },
                                modifier = Modifier.height(56.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.QrCodeScanner, contentDescription = "Scan Kamera")
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = statusMessage,
                        color = statusColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Pencarian Cepat
            OutlinedTextField(
                value = searchInput,
                onValueChange = { searchInput = it },
                placeholder = { Text("Cari nomor resi hari ini...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Cari") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Filter Data Hari Ini
            val startOfDay = remember {
                Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
            }

            val todayList = resiList.filter {
                it.timestamp >= startOfDay && it.resi.contains(searchInput, ignoreCase = true)
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("DATA HARI INI (${todayList.size} Paket)", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.LightGray)
                if (isLoadingData) Text("Memuat...", fontSize = 12.sp, color = Color(0xFF60A5FA))
            }

            // Daftar Resi (LazyColumn Native)
            LazyColumn(modifier = Modifier.weight(1f)) {
                itemsIndexed(todayList) { index, item ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF0F172A)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp).fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${todayList.size - index}. ${item.resi}", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 14.sp)
                                Text("${item.jam} • ${item.toko} (${item.kurir})", fontSize = 12.sp, color = Color(0xFF94A3B8))
                            }
                            if (isAdmin) {
                                IconButton(onClick = {
                                    resiList = resiList.filter { it.id != item.id }
                                    scope.launch { deleteFromSupabase(item.id) }
                                }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Hapus", tint = Color(0xFFEF4444))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun NativeCameraScannerDialog(
    isTorchOn: Boolean,
    onToggleTorch: () -> Unit,
    onBarcodeDetected: (String) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var lastScannedCode by remember { mutableStateOf("") }
    var lastScanTime by remember { mutableLongStateOf(0L) }
    var cameraControl by remember { mutableStateOf<CameraControl?>(null) }

    LaunchedEffect(isTorchOn) {
        cameraControl?.enableTorch(isTorchOn)
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("📷 Pemindai Kamera Native") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp)
                        .background(Color.Black, RoundedCornerShape(16.dp))
                ) {
                    AndroidView(
                        factory = { ctx ->
                            val previewView = PreviewView(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            }
                            val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                            cameraProviderFuture.addListener({
                                val cameraProvider = cameraProviderFuture.get()
                                val preview = Preview.Builder().build().also {
                                    it.setSurfaceProvider(previewView.surfaceProvider)
                                }
                                val barcodeScanner = BarcodeScanning.getClient()
                                val imageAnalysis = ImageAnalysis.Builder()
                                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                    .build()

                                imageAnalysis.setAnalyzer(Executors.newSingleThreadExecutor()) { imageProxy ->
                                    val mediaImage = imageProxy.image
                                    if (mediaImage != null) {
                                        val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
                                        barcodeScanner.process(image)
                                            .addOnSuccessListener { barcodes ->
                                                for (barcode in barcodes) {
                                                    val rawValue = barcode.rawValue ?: continue
                                                    val now = System.currentTimeMillis()
                                                    // Jeda 1.8 detik agar tidak double scan seketika
                                                    if (rawValue != lastScannedCode || (now - lastScanTime) > 1800) {
                                                        lastScannedCode = rawValue
                                                        lastScanTime = now
                                                        onBarcodeDetected(rawValue)
                                                    }
                                                }
                                            }
                                            .addOnCompleteListener { imageProxy.close() }
                                    } else {
                                        imageProxy.close()
                                    }
                                }

                                try {
                                    cameraProvider.unbindAll()
                                    val camera = cameraProvider.bindToLifecycle(
                                        lifecycleOwner,
                                        CameraSelector.DEFAULT_BACK_CAMERA,
                                        preview,
                                        imageAnalysis
                                    )
                                    cameraControl = camera.cameraControl
                                } catch (e: Exception) {
                                    Log.e("CameraX", "Binding failed", e)
                                }
                            }, ContextCompat.getMainExecutor(ctx))
                            previewView
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text("Arahkan kamera ke barcode paket", fontSize = 12.sp, color = Color.Gray)
            }
        },
        confirmButton = {
            Button(onClick = onToggleTorch) {
                Text(if (isTorchOn) "🔦 Matikan Senter" else "🔦 Senter")
            }
        },
        dismissButton = {
            TextButton(onClick = onClose) { Text("Tutup") }
        }
    )
}