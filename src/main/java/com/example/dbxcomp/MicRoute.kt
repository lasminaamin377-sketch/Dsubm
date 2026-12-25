package com.example.dbxcomp

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Looper
import kotlin.system.exitProcess

/**
 * Rute khusus mic A (butuh root, Android 12).
 * Preset rekam yang dipakai mic A (VOICE_RECOGNITION) diarahkan ke mic bawaan HP,
 * walau ada input USB (UAC2). Preset MIC milik aplikasi siar tidak disentuh.
 */
object MicRoute {
    private val PRESETS = intArrayOf(6) // VOICE_RECOGNITION

    fun apply(ctx: Context, on: Boolean): String = try {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val intT = Int::class.javaPrimitiveType!!
        val attrCls = Class.forName("android.media.AudioDeviceAttributes")
        if (on) {
            val mic = am.getDevices(AudioManager.GET_DEVICES_INPUTS)
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
                ?: error("mic bawaan tidak ditemukan")
            val attr = attrCls.getConstructor(AudioDeviceInfo::class.java).newInstance(mic)
            val set = AudioManager::class.java
                .getMethod("setPreferredDeviceForCapturePreset", intT, attrCls)
            PRESETS.joinToString { "preset $it=" + set.invoke(am, it, attr) }
        } else {
            val clear = AudioManager::class.java
                .getMethod("clearPreferredDevicesForCapturePreset", intT)
            PRESETS.joinToString { "hapus $it=" + clear.invoke(am, it) }
        }
    } catch (e: Throwable) {
        "gagal: ${e.cause ?: e}"
    }

    /** Uji manual dari Termux; argumen "off" untuk membatalkan. */
    @JvmStatic
    fun main(args: Array<String>) {
        runCatching { Looper.prepareMainLooper() }
        val atClass = Class.forName("android.app.ActivityThread")
        val at = atClass.getMethod("systemMain").invoke(null)
        val ctx = atClass.getMethod("getSystemContext").invoke(at) as Context
        println(apply(ctx, args.firstOrNull() != "off"))
        exitProcess(0)
    }
}
