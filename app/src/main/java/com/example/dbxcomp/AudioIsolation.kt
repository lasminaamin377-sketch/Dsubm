package com.example.dbxcomp

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.util.Log

/**
 * Eksperimen non-root untuk menghindari audio YouTube terdengar dua kali.
 *
 * Android AudioPlaybackCapture hanya MENYALIN playback. Kelas ini memakai jalur
 * komunikasi untuk output DbxComp, lalu sementara menurunkan STREAM_MUSIC ke 0.
 * Audio hasil capture tetap diproses oleh engine dan keluar lewat jalur komunikasi.
 * Volume asli pengguna dipulihkan saat stop.
 *
 * Ini sengaja dibuat opsional karena routing Samsung dapat berbeda antar perangkat.
 */
object AudioIsolation {
    private const val PREF = "dbxcomp_isolation"
    private const val KEY_ACTIVE = "active"
    private const val KEY_VOLUME = "music_volume"
    private const val KEY_MODE = "audio_mode"
    private const val TAG = "DbxComp"

    @Volatile var active = false
        private set

    fun start(context: Context): Boolean {
        if (active) return true
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        return try {
            val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            // Recovery: jika proses sebelumnya mati sebelum stop, pulihkan volume yang tersimpan.
            if (prefs.getBoolean(KEY_ACTIVE, false)) {
                val old = prefs.getInt(KEY_VOLUME, -1)
                if (old >= 0) am.setStreamVolume(AudioManager.STREAM_MUSIC, old, 0)
                val oldMode = prefs.getInt(KEY_MODE, AudioManager.MODE_NORMAL)
                am.mode = oldMode
                prefs.edit().clear().apply()
            }
            val old = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val oldMode = am.mode
            prefs.edit().putBoolean(KEY_ACTIVE, true).putInt(KEY_VOLUME, old).putInt(KEY_MODE, oldMode).apply()

            if (Build.VERSION.SDK_INT >= 21) {
                am.mode = AudioManager.MODE_IN_COMMUNICATION
            }
            // Hanya mute jalur media asli; output DbxComp memakai USAGE_VOICE_COMMUNICATION.
            am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
            active = true
            true
        } catch (e: Exception) {
            Log.e(TAG, "Gagal mengaktifkan isolasi playback", e)
            false
        }
    }

    fun stop(context: Context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        try {
            val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val old = prefs.getInt(KEY_VOLUME, -1)
            if (old >= 0) am.setStreamVolume(AudioManager.STREAM_MUSIC, old, 0)
            val oldMode = prefs.getInt(KEY_MODE, AudioManager.MODE_NORMAL)
            prefs.edit().clear().apply()
            am.mode = oldMode
        } catch (e: Exception) {
            Log.e(TAG, "Gagal memulihkan audio setelah isolasi", e)
        } finally {
            active = false
        }
    }

    /** Volume media yang harus dipakai untuk kompensasi input saat isolasi aktif. */
    fun effectiveMusicVolume(context: Context, am: AudioManager): Int {
        if (!active) return am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_VOLUME, am.getStreamVolume(AudioManager.STREAM_MUSIC))
    }
}
