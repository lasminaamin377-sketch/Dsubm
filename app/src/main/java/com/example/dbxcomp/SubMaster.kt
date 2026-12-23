// Sub master (v4.5): keluaran master DbxComp ke mic virtual lewat AudioPolicy LOOP_BACK, supaya
// aplikasi lain (TikTok Live, perekam suara) menerima hasil olahan. Kode ini disarikan dari DBX PoC
// (ProbeService) dan harus berjalan di proses UID 0 (Shizuku UserService, backend Root Magisk):
// lihat SubMasterService. Panggilan routing tidak diubah dari sumbernya.
package com.example.dbxcomp

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

class SubMaster(private val ctx: Context) {

    @Volatile var volume = 1f
    @Volatile private var hidup = false
    private var policy: Any? = null
    private var track: AudioTrack? = null
    private var pekerja: Thread? = null
    private val antrean = ArrayBlockingQueue<ShortArray>(4)

    private val audio get() = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val ruleCls = Class.forName("android.media.audiopolicy.AudioMixingRule")
    private val ruleBuilderCls = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
    private val mixCls = Class.forName("android.media.audiopolicy.AudioMix")
    private val mixBuilderCls = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
    private val polCls = Class.forName("android.media.audiopolicy.AudioPolicy")
    private val polBuilderCls = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
    private val intT = Int::class.javaPrimitiveType!!

    /** Melempar exception bila gagal; tampilkan pesannya di layar. */
    fun mulai(uidKecuali: IntArray) {
        if (hidup) return

        // 1. rekaman mana yang dibelokkan
        val rb = ruleBuilderCls.getConstructor().newInstance()
        val addRule = ruleBuilderCls.getMethod("addRule", AudioAttributes::class.java, intT)
        val setPreset = AudioAttributes.Builder::class.java.getMethod("setCapturePreset", intT)
        val capRule = ruleCls.getField("RULE_MATCH_ATTRIBUTE_CAPTURE_PRESET").getInt(null)
        val presets = if (Build.VERSION.SDK_INT >= 29) intArrayOf(0, 1, 5, 6, 7, 9, 10)
                      else intArrayOf(1, 5, 6, 7, 9)
        var n = 0
        for (p in presets) {
            runCatching {
                val b = AudioAttributes.Builder()
                setPreset.invoke(b, p)
                addRule.invoke(rb, b.build(), capRule)
                n++
            }
        }
        check(n > 0) { "tidak ada preset yang diterima" }
        val uidRule = ruleCls.getField("RULE_MATCH_UID").getInt(null)
        val exclude = ruleBuilderCls.getMethod("excludeMixRule", intT, Any::class.java)
        for (u in uidKecuali) exclude.invoke(rb, uidRule, Integer.valueOf(u))
        val rule = ruleBuilderCls.getMethod("build").invoke(rb)

        // 2. mix loopback
        val fmt = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(48000)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val mb = mixBuilderCls.getConstructor(ruleCls).newInstance(rule)
        mixBuilderCls.getMethod("setFormat", AudioFormat::class.java).invoke(mb, fmt)
        val loop = mixCls.getField("ROUTE_FLAG_LOOP_BACK").getInt(null)
        mixBuilderCls.getMethod("setRouteFlags", intT).invoke(mb, loop)
        val mix = mixBuilderCls.getMethod("build").invoke(mb)

        // 3. daftarkan policy
        val pb = polBuilderCls.getConstructor(Context::class.java).newInstance(ctx)
        polBuilderCls.getMethod("addMix", mixCls).invoke(pb, mix)
        val pol = polBuilderCls.getMethod("build").invoke(pb)
        val rc = AudioManager::class.java.getMethod("registerAudioPolicy", polCls)
            .invoke(audio, pol) as Int
        check(rc == 0) { "registerAudioPolicy gagal, kode $rc" }
        policy = pol

        // 4. track sumber mic virtual
        try {
            val t = polCls.getMethod("createAudioTrackSource", mixCls).invoke(pol, mix) as? AudioTrack
                ?: error("createAudioTrackSource mengembalikan null")
            t.play()
            track = t
            hidup = true
            antrean.clear()
            pekerja = Thread({
                while (hidup) {
                    val blok = antrean.poll(100, TimeUnit.MILLISECONDS) ?: continue
                    var off = 0
                    while (hidup && off < blok.size) {
                        val w = t.write(blok, off, blok.size - off, AudioTrack.WRITE_BLOCKING)
                        if (w < 0) { hidup = false } else off += w
                    }
                }
            }, "dbx-submaster").also { it.start() }
        } catch (e: Throwable) {
            berhenti()
            throw e
        }
    }

    /** Panggil dari thread mixer tiap blok. Tidak pernah menahan mixer. */
    fun tulis(master: ShortArray, n: Int = master.size) {
        if (!hidup) return
        val v = volume
        val salin = ShortArray(n) { (master[it] * v).toInt().coerceIn(-32768, 32767).toShort() }
        if (!antrean.offer(salin)) {
            antrean.poll()
            antrean.offer(salin)
        }
    }

    fun berhenti() {
        hidup = false
        runCatching { track?.stop() }
        runCatching { pekerja?.join(1000) }
        runCatching { track?.release() }
        track = null
        pekerja = null
        policy?.let {
            runCatching {
                AudioManager::class.java.getMethod("unregisterAudioPolicy", polCls).invoke(audio, it)
            }
        }
        policy = null
    }
}
