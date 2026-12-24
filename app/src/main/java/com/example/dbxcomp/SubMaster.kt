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
    private var trackStereo: AudioTrack? = null
    private var trackMono: AudioTrack? = null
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

    private fun buildRule(uidKecuali: IntArray, targetUid: Int): Any {
        val rb = ruleBuilderCls.getConstructor().newInstance()
        val addRuleAttr = ruleBuilderCls.getMethod("addRule", AudioAttributes::class.java, intT)
        val setPreset = AudioAttributes.Builder::class.java.getMethod("setCapturePreset", intT)
        val capRule = ruleCls.getField("RULE_MATCH_ATTRIBUTE_CAPTURE_PRESET").getInt(null)
        val presets = if (Build.VERSION.SDK_INT >= 29) intArrayOf(0, 1, 5, 6, 7, 9, 10)
                      else intArrayOf(1, 5, 6, 7, 9)
        var n = 0
        for (p in presets) {
            runCatching {
                val b = AudioAttributes.Builder()
                setPreset.invoke(b, p)
                addRuleAttr.invoke(rb, b.build(), capRule)
                n++
            }
        }
        check(n > 0) { "tidak ada preset yang diterima" }
        val uidRule = ruleCls.getField("RULE_MATCH_UID").getInt(null)
        if (targetUid > 0) {
            val addMixRule = ruleBuilderCls.getMethod("addMixRule", intT, Any::class.java)
            addMixRule.invoke(rb, uidRule, Integer.valueOf(targetUid))
        } else {
            val exclude = ruleBuilderCls.getMethod("excludeMixRule", intT, Any::class.java)
            for (u in uidKecuali) exclude.invoke(rb, uidRule, Integer.valueOf(u))
        }
        return ruleBuilderCls.getMethod("build").invoke(rb)
    }

    private fun buildLoopMix(rule: Any, channelMask: Int): Any {
        val fmt = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(48000)
            .setChannelMask(channelMask)
            .build()
        val mb = mixBuilderCls.getConstructor(ruleCls).newInstance(rule)
        mixBuilderCls.getMethod("setFormat", AudioFormat::class.java).invoke(mb, fmt)
        val loop = mixCls.getField("ROUTE_FLAG_LOOP_BACK").getInt(null)
        mixBuilderCls.getMethod("setRouteFlags", intT).invoke(mb, loop)
        return mixBuilderCls.getMethod("build").invoke(mb)
    }

    fun mulai(uidKecuali: IntArray, targetUid: Int = -1) {
        if (hidup) return

        val ruleStereo = buildRule(uidKecuali, targetUid)
        val ruleMono = buildRule(uidKecuali, targetUid)
        val mixStereo = buildLoopMix(ruleStereo, AudioFormat.CHANNEL_IN_STEREO)
        val mixMono = buildLoopMix(ruleMono, AudioFormat.CHANNEL_IN_MONO)

        val pb = polBuilderCls.getConstructor(Context::class.java).newInstance(ctx)
        val addMix = polBuilderCls.getMethod("addMix", mixCls)
        addMix.invoke(pb, mixStereo)
        addMix.invoke(pb, mixMono)
        val pol = polBuilderCls.getMethod("build").invoke(pb)
        val rc = AudioManager::class.java.getMethod("registerAudioPolicy", polCls)
            .invoke(audio, pol) as Int
        check(rc == 0) { "registerAudioPolicy gagal, kode $rc" }
        policy = pol

        try {
            val createSrc = polCls.getMethod("createAudioTrackSource", mixCls)
            val ts = createSrc.invoke(pol, mixStereo) as? AudioTrack
                ?: error("createAudioTrackSource stereo null")
            val tm = createSrc.invoke(pol, mixMono) as? AudioTrack
                ?: error("createAudioTrackSource mono null")
            ts.play()
            tm.play()
            trackStereo = ts
            trackMono = tm
            hidup = true
            antrean.clear()
            pekerja = Thread({
                while (hidup) {
                    val blok = antrean.poll(100, TimeUnit.MILLISECONDS) ?: continue
                    val frames = blok.size / 2
                    val mono = ShortArray(frames) { i ->
                        ((blok[i * 2].toInt() + blok[i * 2 + 1].toInt()) / 2).toShort()
                    }
                    var offS = 0
                    while (hidup && offS < blok.size) {
                        val w = ts.write(blok, offS, blok.size - offS, AudioTrack.WRITE_NON_BLOCKING)
                        if (w < 0) { hidup = false; break }
                        if (w == 0) break
                        offS += w
                    }
                    var offM = 0
                    while (hidup && offM < mono.size) {
                        val w = tm.write(mono, offM, mono.size - offM, AudioTrack.WRITE_NON_BLOCKING)
                        if (w < 0) { hidup = false; break }
                        if (w == 0) break
                        offM += w
                    }
                }
            }, "dbx-submaster").also { it.start() }
        } catch (e: Throwable) {
            berhenti()
            throw e
        }
    }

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
        runCatching { trackStereo?.stop() }
        runCatching { trackMono?.stop() }
        runCatching { pekerja?.join(1000) }
        runCatching { trackStereo?.release() }
        runCatching { trackMono?.release() }
        trackStereo = null
        trackMono = null
        pekerja = null
        policy?.let {
            runCatching {
                AudioManager::class.java.getMethod("unregisterAudioPolicy", polCls).invoke(audio, it)
            }
        }
        policy = null
    }
}
