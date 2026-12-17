#include <jni.h>
#include <string>
#include <algorithm>
#include <cctype>

// Helper untuk mengubah string menjadi huruf kapital
static std::string toUpper(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(),
                   [](unsigned char c) { return std::toupper(c); });
    return s;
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

    if (r.rfind("CM", 0) == 0) return env->NewStringUTF("JNE");
    if (r.rfind("JP", 0) == 0 || r.rfind("JX", 0) == 0 || r.rfind("JY", 0) == 0) {
        return env->NewStringUTF("J&T");
    }
    if (r.rfind("SPX", 0) == 0) return env->NewStringUTF("ShopeeXpress");
    if (r.rfind("LX", 0) == 0 || r.rfind("LZ", 0) == 0 ||
        r.rfind("LJ", 0) == 0 || r.rfind("LEX", 0) == 0) {
        return env->NewStringUTF("Lazada");
    }
    return env->NewStringUTF("Other");
}

// 2. Validasi panjang & format resi di level Native C++
// Mengembalikan "OK" jika valid, atau pesan error jika tidak valid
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

    if (r.rfind("SPX", 0) == 0 && r.length() != 17) {
        std::string msg = "Resi SPX harus 17 karakter (Saat ini: " + std::to_string(r.length()) + ").";
        return env->NewStringUTF(msg.c_str());
    }
    if ((r.rfind("JX", 0) == 0 || r.rfind("JP", 0) == 0 || r.rfind("JY", 0) == 0) && r.length() != 12) {
        std::string msg = "Resi J&T harus 12 karakter (Saat ini: " + std::to_string(r.length()) + ").";
        return env->NewStringUTF(msg.c_str());
    }
    if ((r.rfind("LX", 0) == 0 || r.rfind("LZ", 0) == 0 ||
         r.rfind("LJ", 0) == 0 || r.rfind("LEX", 0) == 0) && r.length() < 12) {
        return env->NewStringUTF("Resi Lazada terlalu pendek.");
    }

    return env->NewStringUTF("OK");
}

// 3. Verifikasi password admin di dalam binary .so (lebih aman dari inspect HTML)
JNIEXPORT jboolean JNICALL
Java_com_gudang_scannerlite_MainActivity_nativeVerifyAdmin(
        JNIEnv* env,
        jobject /* this */,
        jstring passJStr) {
    const char* raw = env->GetStringUTFChars(passJStr, nullptr);
    if (!raw) return JNI_FALSE;
    std::string input(raw);
    env->ReleaseStringUTFChars(passJStr, raw);

    // Anda bisa mengganti password atau menambahkan enkripsi sederhana di sini
    return (input == "admin123") ? JNI_TRUE : JNI_FALSE;
}

}