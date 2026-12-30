#include <jni.h>
#include <string>
#include <algorithm>
#include <cctype>
#include <chrono>

// Helper untuk mengubah string menjadi huruf kapital
static std::string toUpper(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(),
                   [](unsigned char c) { return std::toupper(c); });
    return s;
}

// --- VARIABEL THERMAL GUARD (ANTI PANAS & HEMAT BATERAI) ---
static long long sessionStartMs = 0;
static int consecutiveScans = 0;

static long long nowMs() {
    using namespace std::chrono;
    return duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count();
}

extern "C" {

// 1. Deteksi Kurir langsung di level Native C++ (super cepat)
JNIEXPORT jstring JNICALL
Java_com_gudang_scannerlite_MainActivity_nativeDetectCourier(
        JNIEnv* env,
        jobject /* this */,
        jstring resiJStr) {
    const char* raw = env->GetStringUTFChars(resiJStr, nullptr);
    if (!raw) return env->NewStringUTF("Other");
    std::string r = toUpper(std::string(raw));
    env->ReleaseStringUTFChars(resiJStr, raw);

    // LEX ID khusus Lazada
    if (r.rfind("LXAD", 0) == 0) return env->NewStringUTF("LEX ID");
    // J&T Cargo (awalan 200 / JC)
    if (r.rfind("JC", 0) == 0 || r.rfind("200", 0) == 0) {
        return env->NewStringUTF("J&T Cargo");
    }
    // JTR JNE (JNE Trucking) & JNE Reguler
    if (r.rfind("JTR", 0) == 0) return env->NewStringUTF("JTR JNE");
    if (r.rfind("CM", 0) == 0) return env->NewStringUTF("JNE");
    // J&T Express
    if (r.rfind("JP", 0) == 0 || r.rfind("JX", 0) == 0 || r.rfind("JY", 0) == 0) {
        return env->NewStringUTF("J&T");
    }
    // Shopee Xpress
    if (r.rfind("SPX", 0) == 0) return env->NewStringUTF("ShopeeXpress");
    // Lazada lainnya
    if (r.rfind("JZ", 0) == 0 || r.rfind("JNAP", 0) == 0 ||
        r.rfind("LX", 0) == 0 || r.rfind("LZ", 0) == 0 ||
        r.rfind("LJ", 0) == 0 || r.rfind("LEX", 0) == 0) {
        return env->NewStringUTF("Lazada");
    }
    return env->NewStringUTF("Other");
}

// 2. Validasi panjang & format resi di level Native C++
JNIEXPORT jstring JNICALL
Java_com_gudang_scannerlite_MainActivity_nativeValidateResi(
        JNIEnv* env,
        jobject /* this */,
        jstring resiJStr) {
    const char* raw = env->GetStringUTFChars(resiJStr, nullptr);
    if (!raw) return env->NewStringUTF("Resi kosong");
    std::string r = toUpper(std::string(raw));
    env->ReleaseStringUTFChars(resiJStr, raw);

    if (r.empty()) return env->NewStringUTF("Resi kosong");

    // Tolak jika mengandung karakter aneh/simbol selain huruf (A-Z) dan angka (0-9)
    for (unsigned char c : r) {
        if (!std::isalnum(c)) {
            std::string msg = "Resi mengandung karakter tidak valid (" + std::string(1, c) + ").";
            return env->NewStringUTF(msg.c_str());
        }
    }

    if (r.rfind("SPX", 0) == 0 && r.length() != 17) {
        std::string msg = "Resi SPX harus 17 karakter (Saat ini: " + std::to_string(r.length()) + ").";
        return env->NewStringUTF(msg.c_str());
    }
    if ((r.rfind("JX", 0) == 0 || r.rfind("JP", 0) == 0 || r.rfind("JY", 0) == 0) && r.length() != 12) {
        std::string msg = "Resi J&T harus 12 karakter (Saat ini: " + std::to_string(r.length()) + ").";
        return env->NewStringUTF(msg.c_str());
    }
    if ((r.rfind("JZ", 0) == 0 || r.rfind("JNAP", 0) == 0 || r.rfind("LXAD", 0) == 0 ||
         r.rfind("LX", 0) == 0 || r.rfind("LZ", 0) == 0 ||
         r.rfind("LJ", 0) == 0 || r.rfind("LEX", 0) == 0) && r.length() < 12) {
        return env->NewStringUTF("Resi Lazada terlalu pendek.");
    }

    return env->NewStringUTF("OK");
}

// 3. Verifikasi password admin di dalam binary .so
JNIEXPORT jboolean JNICALL
Java_com_gudang_scannerlite_MainActivity_nativeVerifyAdmin(
        JNIEnv* env,
        jobject /* this */,
        jstring passJStr) {
    const char* raw = env->GetStringUTFChars(passJStr, nullptr);
    if (!raw) return JNI_FALSE;
    std::string input(raw);
    env->ReleaseStringUTFChars(passJStr, raw);

    return (input == "admin123") ? JNI_TRUE : JNI_FALSE;
}

// 4. Thermal Guard: Mulai sesi kamera
JNIEXPORT void JNICALL
Java_com_gudang_scannerlite_MainActivity_nativeThermalStartSession(JNIEnv*, jobject) {
    sessionStartMs = nowMs();
    consecutiveScans = 0;
}

// 5. Thermal Guard: Catat setiap scan berhasil
JNIEXPORT void JNICALL
Java_com_gudang_scannerlite_MainActivity_nativeThermalRecordScan(JNIEnv*, jobject) {
    consecutiveScans++;
}

// 6. Thermal Guard: Hitung FPS ideal kamera (12 -> 8 -> 5 FPS)
JNIEXPORT jint JNICALL
Java_com_gudang_scannerlite_MainActivity_nativeThermalGetTargetFps(JNIEnv*, jobject) {
    if (sessionStartMs == 0) return 12;
    long long elapsedSec = (nowMs() - sessionStartMs) / 1000;

    if (elapsedSec < 120 && consecutiveScans < 40) return 12; // Normal
    if (elapsedSec < 300 && consecutiveScans < 100) return 8; // Hemat
    return 5; // Dingin (hemat baterai maksimal)
}

// 7. Thermal Guard: Status mode thermal
JNIEXPORT jstring JNICALL
Java_com_gudang_scannerlite_MainActivity_nativeThermalGetStatus(JNIEnv* env, jobject) {
    long long elapsedSec = sessionStartMs == 0 ? 0 : (nowMs() - sessionStartMs) / 1000;
    std::string status = (elapsedSec < 120 && consecutiveScans < 40) ? "NORMAL"
                       : (elapsedSec < 300 && consecutiveScans < 100) ? "HEMAT"
                       : "DINGIN";
    return env->NewStringUTF(status.c_str());
}

// 8. Thermal Guard: Reset saat kamera ditutup
JNIEXPORT void JNICALL
Java_com_gudang_scannerlite_MainActivity_nativeThermalStopSession(JNIEnv*, jobject) {
    sessionStartMs = 0;
    consecutiveScans = 0;
}

}
