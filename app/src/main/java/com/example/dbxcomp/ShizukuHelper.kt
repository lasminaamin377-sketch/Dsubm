package com.example.dbxcomp

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

/**
 * v3.8: jalan C tanpa root lewat Shizuku. Shizuku menjalankan perintah dengan hak "shell"
 * (setara ADB). Helper perekam [RootCaptureMain] yang sama dijalankan lewat sini sebagai
 * pengganti `su`.
 *
 * Shizuku harus sudah berjalan (dinyalakan dari aplikasi Shizuku, lewat Wireless debugging
 * setiap kali HP restart) dan DbxComp harus diberi izin di Shizuku.
 */
object ShizukuHelper {
    const val REQ_CODE = 7

    /** true bila layanan Shizuku sedang berjalan dan bisa dihubungi. */
    fun alive(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    fun granted(): Boolean = try {
        alive() && !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    /** Pesan masalah untuk ditampilkan, atau null bila siap dipakai. */
    fun problem(): String? = when {
        !alive() -> "Shizuku belum berjalan: buka aplikasi Shizuku lalu nyalakan (Start)"
        isOld() -> "Versi Shizuku terlalu lama, perbarui aplikasi Shizuku"
        !granted() -> "DbxComp belum diberi izin di Shizuku"
        else -> null
    }

    private fun isOld(): Boolean = try {
        Shizuku.isPreV11()
    } catch (_: Throwable) {
        false
    }

    /** Minta izin Shizuku (muncul dialog dari Shizuku). false bila Shizuku belum berjalan. */
    fun request(): Boolean {
        if (!alive() || isOld()) return false
        return try {
            Shizuku.requestPermission(REQ_CODE)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Jalankan perintah dengan hak shell. Shizuku.newProcess disembunyikan dari API publik sejak
     * versi 12, tetapi masih ada; dipanggil lewat refleksi seperti aplikasi lain melakukannya.
     * Hasilnya java.lang.Process biasa (stdin/stdout/stderr tersambung).
     */
    fun newProcess(cmd: Array<String>): Process {
        val m = Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
        )
        m.isAccessible = true
        return m.invoke(null, cmd, null, null) as Process
    }
}
