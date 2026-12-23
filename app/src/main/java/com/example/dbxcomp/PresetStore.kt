package com.example.dbxcomp

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Preset disimpan sebagai file JSON dengan NAMA parameter (bukan urutan angka), jadi tetap
 * terbaca walau nanti ada parameter baru. Isinya juga menyertakan versi aplikasi dan model HP.
 */
object PresetStore {
    const val SUB = "Preset"
    const val SUB_REKAMAN = "Rekaman"
    const val NETRAL = "Netral (bawaan)"
    const val NETRAL_FILE = "Netral.json"
    const val FORMAT = "dbxcomp-preset"

    /** Nama kunci untuk tiap ID parameter, urutannya sama dengan AudioEngine.P_*. */
    val KEYS = arrayOf(
        "threshold_db",        // 0  P_THRESH
        "ratio",               // 1  P_RATIO
        "attack_ms",           // 2  P_ATTACK
        "release_ms",          // 3  P_RELEASE
        "knee_db",             // 4  P_KNEE
        "makeup_db",           // 5  P_MAKEUP
        "ceiling_dbfs",        // 6  P_CEIL
        "limiter_on",          // 7  P_LIM_ON
        "bypass",              // 8  P_BYPASS
        "input_gain_mic_db",   // 9  P_IN_GAIN
        "output_gain_db",      // 10 P_OUT_GAIN
        "link_lr",             // 11 P_LINK
        "kanal_l_aktif",       // 12 P_GATE_L
        "kanal_r_aktif",       // 13 P_GATE_R
        "input_gain_internal_db", // 14 P_IN_GAIN_INT
        "monitor_output",      // 15 P_MONITOR
        "mic_dinamis_on",      // 16 P_MIC_DYN
        "highpass_hz",         // 17 P_HPF_FREQ
        "gate_threshold_dbfs", // 18 P_GATE_THRESH
        "gate_release_ms",     // 19 P_GATE_REL
        "reverb_on",           // 20 P_REV_ON
        "reverb_mix_pct",      // 21 P_REV_MIX
        "reverb_size_pct",     // 22 P_REV_SIZE
        "reverb_damping_pct",  // 23 P_REV_DAMP
        "reverb_predelay_ms",  // 24 P_REV_PRE
        "reverb_width_pct",    // 25 P_REV_WIDTH
        "reverb_lowcut_hz",    // 26 P_REV_LOWCUT
        "input_mute",          // 27 P_MUTE
        "tone_on",             // 28 P_TONE_ON
        "tone_bass_db",        // 29 P_BASS
        "tone_mid_db",         // 30 P_MID
        "tone_treble_db"       // 31 P_TREBLE
    )

    /**
     * Nilai awal semua ID (sama dengan bawaan mesin native). Strip B dan C mulai dengan
     * input gain -6 dB karena suara internal HP biasanya sudah mendekati 0 dBFS.
     */
    fun defaultsFor(strip: Int): FloatArray {
        val d = FloatArray(AudioEngine.P_COUNT) { 0f }
        d[AudioEngine.P_THRESH] = -20f
        d[AudioEngine.P_RATIO] = 4f
        d[AudioEngine.P_ATTACK] = 10f
        d[AudioEngine.P_RELEASE] = 200f
        d[AudioEngine.P_KNEE] = 6f
        d[AudioEngine.P_CEIL] = -1f
        d[AudioEngine.P_LIM_ON] = 1f
        d[AudioEngine.P_LINK] = 1f
        d[AudioEngine.P_GATE_L] = 1f
        d[AudioEngine.P_GATE_R] = 1f
        d[AudioEngine.P_MONITOR] = 1f
        d[AudioEngine.P_HPF_FREQ] = 100f
        d[AudioEngine.P_GATE_THRESH] = -55f
        d[AudioEngine.P_GATE_REL] = 200f
        d[AudioEngine.P_REV_MIX] = 20f
        d[AudioEngine.P_REV_SIZE] = 60f
        d[AudioEngine.P_REV_DAMP] = 50f
        d[AudioEngine.P_REV_PRE] = 15f
        d[AudioEngine.P_REV_WIDTH] = 100f
        d[AudioEngine.P_REV_LOWCUT] = 200f
        d[AudioEngine.P_IN_GAIN] = if (strip == 0) 0f else -6f
        // v4.4: reverb FDN strip A (bawaan OFF; angka awal sama dengan mesin native).
        d[AudioEngine.rvId(AudioEngine.RV_SIZE)] = 50f
        d[AudioEngine.rvId(AudioEngine.RV_PRE)] = 20f
        d[AudioEngine.rvId(AudioEngine.RV_WET)] = -14f
        d[AudioEngine.rvId(AudioEngine.RV_DAMP)] = 50f
        d[AudioEngine.rvId(AudioEngine.RV_DUCK_DEPTH)] = 12f
        d[AudioEngine.rvId(AudioEngine.RV_DUCK_RECOVER)] = 600f
        d[AudioEngine.P_M_LIM_ON] = 1f
        d[AudioEngine.P_M_CEIL] = -1f
        d[AudioEngine.acId(AudioEngine.AC_MODE)] = 0f
        d[AudioEngine.acId(AudioEngine.AC_AUTO)] = 1f
        d[AudioEngine.acId(AudioEngine.AC_TARGET)] = -18f
        d[AudioEngine.acId(AudioEngine.AC_AMOUNT)] = 50f
        d[AudioEngine.acId(AudioEngine.AC_SIBILANCE)] = 50f
        d[AudioEngine.acId(AudioEngine.AC_LOW_HZ)] = 200f
        d[AudioEngine.acId(AudioEngine.AC_HIGH_HZ)] = 4500f
        d[AudioEngine.acId(AudioEngine.AC_NOISE)] = -50f
        d[AudioEngine.skId(AudioEngine.SK_ON)] = 0f
        d[AudioEngine.skId(AudioEngine.SK_RATIO)] = 2.7f
        d[AudioEngine.skId(AudioEngine.SK_PIVOT)] = -6f
        d[AudioEngine.skId(AudioEngine.SK_FLOOR)] = -75f
        d[AudioEngine.skId(AudioEngine.SK_SMOOTH)] = 60f
        d[AudioEngine.skId(AudioEngine.SK_MAXBOOST)] = 18f
        for (st in 0 until AudioEngine.STRIPS) d[AudioEngine.conId(st)] = 1f
        d[AudioEngine.mbxId(AudioEngine.MBX_THRESH)] = -20f
        d[AudioEngine.mbxId(AudioEngine.MBX_RATIO)] = 4f
        d[AudioEngine.mbxId(AudioEngine.MBX_ATTACK)] = 10f
        d[AudioEngine.mbxId(AudioEngine.MBX_RELEASE)] = 200f
        d[AudioEngine.mbxId(AudioEngine.MBX_KNEE)] = 6f
        d[AudioEngine.mbxId(AudioEngine.MBX_MAKEUP)] = 0f
        // v4.3: Skala, Multiband+Auto, dan fader multiband strip B dan C (bawaan sama dengan A).
        for (b in 1 until AudioEngine.STRIPS) {
            d[AudioEngine.skIdS(b, AudioEngine.SK_ON)] = 0f
            d[AudioEngine.skIdS(b, AudioEngine.SK_RATIO)] = 2.7f
            d[AudioEngine.skIdS(b, AudioEngine.SK_PIVOT)] = -6f
            d[AudioEngine.skIdS(b, AudioEngine.SK_FLOOR)] = -75f
            d[AudioEngine.skIdS(b, AudioEngine.SK_SMOOTH)] = 60f
            d[AudioEngine.skIdS(b, AudioEngine.SK_MAXBOOST)] = 18f
            d[AudioEngine.acIdS(b, AudioEngine.AC_MODE)] = 0f
            d[AudioEngine.acIdS(b, AudioEngine.AC_AUTO)] = 1f
            d[AudioEngine.acIdS(b, AudioEngine.AC_TARGET)] = -18f
            d[AudioEngine.acIdS(b, AudioEngine.AC_AMOUNT)] = 50f
            d[AudioEngine.acIdS(b, AudioEngine.AC_SIBILANCE)] = 50f
            d[AudioEngine.acIdS(b, AudioEngine.AC_LOW_HZ)] = 200f
            d[AudioEngine.acIdS(b, AudioEngine.AC_HIGH_HZ)] = 4500f
            d[AudioEngine.acIdS(b, AudioEngine.AC_NOISE)] = -50f
            d[AudioEngine.mbxIdS(b, AudioEngine.MBX_THRESH)] = -20f
            d[AudioEngine.mbxIdS(b, AudioEngine.MBX_RATIO)] = 4f
            d[AudioEngine.mbxIdS(b, AudioEngine.MBX_ATTACK)] = 10f
            d[AudioEngine.mbxIdS(b, AudioEngine.MBX_RELEASE)] = 200f
            d[AudioEngine.mbxIdS(b, AudioEngine.MBX_KNEE)] = 6f
            d[AudioEngine.mbxIdS(b, AudioEngine.MBX_MAKEUP)] = 0f
        }
        return d
    }

    /**
     * Preset Netral: semua efek mati dan semua gain 0 dB. NaN = tidak disentuh
     * (kanal, monitor, bypass, dan link dibiarkan seperti keadaan sekarang).
     */
    val NEUTRAL: FloatArray = FloatArray(AudioEngine.P_COUNT) { Float.NaN }.also {
        it[AudioEngine.P_THRESH] = 0f
        it[AudioEngine.P_RATIO] = 1f
        it[AudioEngine.P_ATTACK] = 10f
        it[AudioEngine.P_RELEASE] = 200f
        it[AudioEngine.P_KNEE] = 0f
        it[AudioEngine.P_MAKEUP] = 0f
        it[AudioEngine.P_CEIL] = 0f
        it[AudioEngine.P_LIM_ON] = 0f
        it[AudioEngine.P_IN_GAIN] = 0f
        it[AudioEngine.P_OUT_GAIN] = 0f
        it[AudioEngine.P_IN_GAIN_INT] = 0f
        it[AudioEngine.P_MIC_DYN] = 0f
        it[AudioEngine.P_HPF_FREQ] = 100f
        it[AudioEngine.P_GATE_THRESH] = -55f
        it[AudioEngine.P_GATE_REL] = 200f
        it[AudioEngine.P_REV_ON] = 0f
        it[AudioEngine.P_REV_MIX] = 0f
        it[AudioEngine.P_REV_SIZE] = 60f
        it[AudioEngine.P_REV_DAMP] = 50f
        it[AudioEngine.P_REV_PRE] = 15f
        it[AudioEngine.P_REV_WIDTH] = 100f
        it[AudioEngine.P_REV_LOWCUT] = 200f
        it[AudioEngine.P_MUTE] = 0f
        it[AudioEngine.P_TONE_ON] = 0f
        it[AudioEngine.P_BASS] = 0f
        it[AudioEngine.P_MID] = 0f
        it[AudioEngine.P_TREBLE] = 0f
    }

    /** Kunci parameter master (global) di file preset. */
    val MASTER_KEYS = arrayOf(
        AudioEngine.P_M_GAIN to "master_gain_db",
        AudioEngine.P_M_MUTE to "master_mute",
        AudioEngine.P_M_LIM_ON to "master_limiter_on",
        AudioEngine.P_M_CEIL to "master_ceiling_dbfs",
        AudioEngine.P_M_OUTVOL to "volume_luar_db"
    )
    val EQ_NAMES = arrayOf("eq_pre_master", "eq_pre_limiter", "eq_keluaran")
    val EQ_KEYS = arrayOf("on", "hz80_db", "hz250_db", "hz1000_db", "hz4000_db", "hz10000_db")
    /**
     * v4.3: EQ 15 pita semua strip. Objek EQ strip A = "eq_vokal", B = "eq_strip_b", C = "eq_strip_c";
     * isinya "on" + satu kunci per pita (urut AudioEngine.SEQ_FREQS).
     */
    val EQ_STRIP_OBJECTS = arrayOf("eq_vokal", "eq_strip_b", "eq_strip_c")
    val NEQ_KEYS = arrayOf(
        "hz20_shelf_db", "hz40_db", "hz80_db", "hz160_db", "hz250_db", "hz400_db", "hz630_db",
        "hz1000_db", "hz1600_db", "hz2500_db", "hz4000_db", "hz6300_db", "hz10000_db",
        "hz14000_db", "hz20000_shelf_db"
    )
    /**
     * Kunci preset lama (EQ 12 pita, sebelum v4.3) untuk tiap pita baru. Dipakai hanya bila kunci
     * barunya tidak ada: pita lama dipindah ke pita baru berfrekuensi terdekat (315 -> 250,
     * 1250 -> 1000, 5000 -> 4000). Pita 400, 1600, 6300 Hz tidak punya padanan lama (jadi 0 dB).
     * Strip A dulu memakai nama "hz40_shelf_db" dan "hz14000_shelf_db", strip B/C "hz40_db" dan
     * "hz14000_db".
     */
    val NEQ_LEGACY_KEYS = arrayOf(
        arrayOf("hz20_shelf_db"), arrayOf("hz40_db", "hz40_shelf_db"), arrayOf("hz80_db"),
        arrayOf("hz160_db"), arrayOf("hz315_db"), arrayOf(), arrayOf("hz630_db"),
        arrayOf("hz1250_db"), arrayOf(), arrayOf("hz2500_db"), arrayOf("hz5000_db"), arrayOf(),
        arrayOf("hz10000_db"), arrayOf("hz14000_db", "hz14000_shelf_db"), arrayOf("hz20000_shelf_db")
    )
    /** v4.3: Skala dan Multiband+Auto strip B dan C (objek terpisah; strip A tetap objek lama). */
    val SK_OBJECTS = arrayOf("skala_vokal", "skala_vokal_b", "skala_vokal_c")
    val AC_OBJECTS = arrayOf("compressor_vokal", "compressor_vokal_b", "compressor_vokal_c")
    val AC_KEYS = arrayOf(
        "multiband_on", "auto_on", "target_rms_dbfs", "kekuatan_pct", "sibilance_pct",
        "crossover_rendah_hz", "crossover_tinggi_hz", "noise_floor_dbfs"
    )
    /** v4.1: fader multiband sendiri, disimpan di objek "compressor_vokal". Urutan = MBX_*. */
    val MBX_KEYS = arrayOf(
        "mb_threshold_db", "mb_ratio", "mb_attack_ms", "mb_release_ms", "mb_knee_db", "mb_makeup_db"
    )
    val SK_KEYS = arrayOf(
        "skala_on", "skala_ratio", "poros_dbfs", "lantai_dbfs", "kehalusan_ms", "batas_angkat_db"
    )
    /**
     * v4.4: reverb FDN strip A. Objek "reverb_fdn_a" berisi kontrol (kunci di bawah, urut RV_ON ..
     * RV_EQ_ON; Solo TIDAK ikut), dan objek "eq_reverb_a" berisi "on" + satu kunci per pita
     * (nama kunci = NEQ_KEYS). Preset sebelum v4.4 tidak punya objek ini -> reverb FDN dimatikan.
     */
    const val RVB_OBJECT = "reverb_fdn_a"
    const val RVB_EQ_OBJECT = "eq_reverb_a"
    val RVB_KEYS = arrayOf(
        "on", "ukuran_pct", "predelay_ms", "wet_db", "peredam_pct",
        "ducking_kedalaman_db", "ducking_pulih_ms", "eq_on"
    )  // urut RV_ON .. RV_EQ_ON (8 kunci; RV_SOLO sengaja tidak ada)
    val STRIP_NAMES = arrayOf("A_mic", "B_internal", "C_root")
    /** v3.9: compressor ON/OFF, disimpan di objek tiap strip. */
    const val COMP_ON_KEY = "compressor_on"

    /**
     * v3.9: sebelum versi ini, Skala ON meluruskan compressor strip A dan menjeda multiband.
     * Setelan lama (tanpa data compressor_on) yang Skala-nya ON diubah supaya bunyinya tetap
     * sama: compressor A OFF dan mode multiband OFF. [v] = larik berisi parameter global.
     */
    fun keepOldScaleSound(v: FloatArray) {
        if (v[AudioEngine.skId(AudioEngine.SK_ON)] > 0.5f) {
            v[AudioEngine.conId(0)] = 0f
            v[AudioEngine.acId(AudioEngine.AC_MODE)] = 0f
        }
    }

    /**
     * v4.1: sebelum versi ini multiband MEMINJAM fader Compressor strip A (threshold, ratio,
     * attack, release, knee, makeup), dan saat Multiband ON compressor biasa tidak bekerja walau
     * tombolnya ON. Setelan lama diubah supaya bunyinya tetap sama:
     *  - fader multiband sendiri diisi dari angka Compressor A ([compSrc], larik strip A);
     *  - bila Multiband ON dan Compressor A ON, Compressor A dimatikan (dulu memang tidak bekerja).
     * [v] = larik berisi parameter global. Mengembalikan true bila Compressor A dimatikan.
     */
    fun migrateMb(v: FloatArray, compSrc: FloatArray): Boolean {
        val d = defaultsFor(0)
        val pairs = arrayOf(
            AudioEngine.P_THRESH to AudioEngine.MBX_THRESH,
            AudioEngine.P_RATIO to AudioEngine.MBX_RATIO,
            AudioEngine.P_ATTACK to AudioEngine.MBX_ATTACK,
            AudioEngine.P_RELEASE to AudioEngine.MBX_RELEASE,
            AudioEngine.P_KNEE to AudioEngine.MBX_KNEE,
            AudioEngine.P_MAKEUP to AudioEngine.MBX_MAKEUP
        )
        for ((src, m) in pairs) {
            val x = compSrc[src]
            v[AudioEngine.mbxId(m)] = if (x.isNaN()) d[src] else x
        }
        val mbOn = v[AudioEngine.acId(AudioEngine.AC_MODE)] > 0.5f
        val con = v[AudioEngine.conId(0)]
        if (mbOn && (con.isNaN() || con > 0.5f)) {
            v[AudioEngine.conId(0)] = 0f
            return true
        }
        return false
    }

    /**
     * Isi preset. [scene] = true: preset global (formatVersion 2) berisi ketiga strip, master,
     * EQ, dan sumber aktif. false: preset lama (satu strip) yang nilainya ada di strips[0] dan
     * diterapkan ke strip yang sedang dipilih. [mask] = -1 bila tidak tercatat.
     */
    class Parsed(
        val name: String, val note: String,
        val strips: Array<FloatArray>, val globals: FloatArray,
        val mask: Int, val scene: Boolean
    )

    /** Preset Netral (global): semua efek mati, semua gain 0 dB, limiter master tetap aktif. */
    fun neutralScene(): Parsed {
        val strips = Array(AudioEngine.STRIPS) { NEUTRAL.copyOf() }
        val g = FloatArray(AudioEngine.P_COUNT) { Float.NaN }
        g[AudioEngine.P_M_GAIN] = 0f
        g[AudioEngine.P_M_MUTE] = 0f
        g[AudioEngine.P_M_LIM_ON] = 1f
        g[AudioEngine.P_M_CEIL] = -1f
        g[AudioEngine.P_M_OUTVOL] = 0f
        for (k in 0 until AudioEngine.EQ_COUNT) {
            for (i in 0 until AudioEngine.EQ_PARAMS) g[AudioEngine.eqId(k, i)] = 0f
        }
        for (i in 0 until AudioEngine.VEQ_PARAMS) g[AudioEngine.veqId(i)] = 0f
        for (i in AudioEngine.P_VEQX_BASE until AudioEngine.P_MBX_BASE) g[i] = 0f  // EQ v3.6 + compressor OFF
        // v4.3: EQ 15 pita (semua strip) nol dan mati; Skala dan multiband B/C mati juga.
        for (st in 0 until AudioEngine.STRIPS) {
            for (i in 0 until AudioEngine.SEQ_PARAMS) g[AudioEngine.seqId(st, i)] = 0f
            g[AudioEngine.acIdS(st, AudioEngine.AC_MODE)] = 0f  // multiband mati; setelan lain dibiarkan
            g[AudioEngine.skIdS(st, AudioEngine.SK_ON)] = 0f    // skala mati; setelan lain dibiarkan
        }
        g[AudioEngine.rvId(AudioEngine.RV_ON)] = 0f  // v4.4: reverb FDN mati juga (setelan lain dibiarkan)
        return Parsed("Netral", "Semua efek mati, semua gain 0 dB (pembanding)", strips, g, -1, true)
    }

    fun fileNameFor(name: String): String {
        val sb = StringBuilder()
        for (ch in name.trim()) {
            val ok = ch.isLetterOrDigit() || ch == ' ' || ch == '-' || ch == '_' ||
                ch == '.' || ch == '(' || ch == ')'
            sb.append(if (ok) ch else '_')
        }
        var s = sb.toString().trim().trimEnd('.')
        if (s.isEmpty()) s = "Preset"
        return "$s.json"
    }

    fun nameFromFile(fileName: String): String = fileName.removeSuffix(".json")

    private fun round4(v: Float): Double = String.format(Locale.US, "%.4f", v).toDouble()

    fun paramsJson(values: FloatArray): JSONObject {
        val p = JSONObject()
        for (i in KEYS.indices) {
            if (i < values.size && !values[i].isNaN()) p.put(KEYS[i], round4(values[i]))
        }
        return p
    }

    @Suppress("DEPRECATION")
    fun appVersion(context: Context): String {
        return try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
        } catch (e: Exception) {
            "?"
        }
    }

    fun deviceJson(): JSONObject {
        val d = JSONObject()
        d.put("merek", Build.MANUFACTURER)
        d.put("model", Build.MODEL)
        d.put("android_sdk", Build.VERSION.SDK_INT)
        return d
    }

    fun nowIso(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date())

    /** Preset global: ketiga strip, master, ketiga EQ, dan sumber aktif. */
    fun toJson(
        context: Context, name: String, note: String,
        strips: Array<FloatArray>, globals: FloatArray, mask: Int
    ): JSONObject {
        val o = JSONObject()
        o.put("format", FORMAT)
        o.put("formatVersion", 2)
        o.put("name", name)
        o.put("note", note)
        o.put("createdAt", nowIso())
        val app = JSONObject()
        app.put("nama", "DbxComp")
        app.put("versi", appVersion(context))
        o.put("app", app)
        o.put("device", deviceJson())

        val sj = JSONObject()
        for (st in 0 until AudioEngine.STRIPS) {
            val pj = paramsJson(strips[st])
            val con = globals[AudioEngine.conId(st)]
            if (!con.isNaN()) pj.put(COMP_ON_KEY, round4(con))
            sj.put(STRIP_NAMES[st], pj)
        }
        o.put("strips", sj)

        val m = JSONObject()
        for ((id, key) in MASTER_KEYS) if (!globals[id].isNaN()) m.put(key, round4(globals[id]))
        o.put("master", m)

        val e = JSONObject()
        for (k in 0 until AudioEngine.EQ_COUNT) {
            val q = JSONObject()
            for (i in 0 until AudioEngine.EQ_PARAMS) {
                val v = globals[AudioEngine.eqId(k, i)]
                if (!v.isNaN()) q.put(EQ_KEYS[i], round4(v))
            }
            e.put(EQ_NAMES[k], q)
        }
        o.put("eq", e)

        // v4.3: EQ 15 pita strip A, B, C ("on" + satu kunci per pita).
        for (st in 0 until AudioEngine.STRIPS) {
            val q = JSONObject()
            val on = globals[AudioEngine.seqId(st, 0)]
            if (!on.isNaN()) q.put("on", round4(on))
            for (b in NEQ_KEYS.indices) {
                val v = globals[AudioEngine.seqId(st, b + 1)]
                if (!v.isNaN()) q.put(NEQ_KEYS[b], round4(v))
            }
            o.put(EQ_STRIP_OBJECTS[st], q)
        }

        // v4.3: Multiband+Auto dan Skala tiap strip. Strip A tetap di objek lama.
        for (st in 0 until AudioEngine.STRIPS) {
            val ac = JSONObject()
            for (i in 0 until AudioEngine.AC_PARAMS) {
                val v = globals[AudioEngine.acIdS(st, i)]
                if (!v.isNaN()) ac.put(AC_KEYS[i], round4(v))
            }
            for (i in 0 until AudioEngine.MBX_PARAMS) {
                val v = globals[AudioEngine.mbxIdS(st, i)]
                if (!v.isNaN()) ac.put(MBX_KEYS[i], round4(v))
            }
            o.put(AC_OBJECTS[st], ac)

            val sk = JSONObject()
            for (i in 0 until AudioEngine.SK_PARAMS) {
                val v = globals[AudioEngine.skIdS(st, i)]
                if (!v.isNaN()) sk.put(SK_KEYS[i], round4(v))
            }
            o.put(SK_OBJECTS[st], sk)
        }

        // v4.4: reverb FDN strip A + EQ jalur gema. Status Solo tidak disimpan (sengaja).
        val rv = JSONObject()
        for (i in RVB_KEYS.indices) {
            val v = globals[AudioEngine.rvId(i)]
            if (!v.isNaN()) rv.put(RVB_KEYS[i], round4(v))
        }
        o.put(RVB_OBJECT, rv)
        val rq = JSONObject()
        for (b in NEQ_KEYS.indices) {
            val v = globals[AudioEngine.rvEqId(b)]
            if (!v.isNaN()) rq.put(NEQ_KEYS[b], round4(v))
        }
        o.put(RVB_EQ_OBJECT, rq)

        if (mask >= 0) {
            val a = org.json.JSONArray()
            if (mask and AudioEngine.SRC_MIC != 0) a.put("A")
            if (mask and AudioEngine.SRC_INT != 0) a.put("B")
            if (mask and AudioEngine.SRC_ROOT != 0) a.put("C")
            o.put("sumber_aktif", a)
        }
        return o
    }

    /** Format lama (satu strip), dipakai untuk memigrasi preset dari penyimpanan lama. */
    fun toJsonSingle(context: Context, name: String, note: String, values: FloatArray): JSONObject {
        val o = JSONObject()
        o.put("format", FORMAT)
        o.put("formatVersion", 1)
        o.put("name", name)
        o.put("note", note)
        o.put("createdAt", nowIso())
        val app = JSONObject()
        app.put("nama", "DbxComp")
        app.put("versi", appVersion(context))
        o.put("app", app)
        o.put("device", deviceJson())
        o.put("params", paramsJson(values))
        return o
    }

    private fun readParams(p: JSONObject, out: FloatArray) {
        for (i in KEYS.indices) {
            if (i < out.size && p.has(KEYS[i])) out[i] = p.getDouble(KEYS[i]).toFloat()
        }
    }

    /**
     * v4.3: baca satu objek EQ strip [st] (A = "eq_vokal", B/C = "eq_strip_b/c") ke [globals].
     * Kunci pita baru dipakai bila ada; kalau tidak, kunci lama (EQ 12 pita) lewat
     * NEQ_LEGACY_KEYS; pita yang tidak punya padanan lama diisi 0 dB (supaya sisa setelan
     * sebelumnya tidak ikut terbawa ke preset yang dimuat).
     */
    private fun readEqObject(q: JSONObject, st: Int, globals: FloatArray) {
        if (q.has("on")) globals[AudioEngine.seqId(st, 0)] = q.getDouble("on").toFloat()
        for (b in NEQ_KEYS.indices) {
            var key: String? = if (q.has(NEQ_KEYS[b])) NEQ_KEYS[b] else null
            if (key == null) {
                for (k in NEQ_LEGACY_KEYS[b]) {
                    if (q.has(k)) {
                        key = k
                        break
                    }
                }
            }
            globals[AudioEngine.seqId(st, b + 1)] = if (key != null) q.getDouble(key).toFloat() else 0f
        }
    }

    fun parse(text: String): Parsed? {
        try {
            val o = JSONObject(text)
            if (o.optString("format") != FORMAT) return null
            val strips = Array(AudioEngine.STRIPS) { FloatArray(AudioEngine.P_COUNT) { Float.NaN } }
            val globals = FloatArray(AudioEngine.P_COUNT) { Float.NaN }
            val sj = o.optJSONObject("strips")
            if (sj != null) {
                var hasCompOn = false
                for (st in 0 until AudioEngine.STRIPS) {
                    val p = sj.optJSONObject(STRIP_NAMES[st]) ?: continue
                    readParams(p, strips[st])
                    if (p.has(COMP_ON_KEY)) {
                        globals[AudioEngine.conId(st)] = p.getDouble(COMP_ON_KEY).toFloat()
                        hasCompOn = true
                    }
                }
                o.optJSONObject("master")?.let { m ->
                    for ((id, key) in MASTER_KEYS) if (m.has(key)) globals[id] = m.getDouble(key).toFloat()
                }
                o.optJSONObject("eq")?.let { e ->
                    for (k in 0 until AudioEngine.EQ_COUNT) {
                        val q = e.optJSONObject(EQ_NAMES[k]) ?: continue
                        for (i in 0 until AudioEngine.EQ_PARAMS) {
                            if (q.has(EQ_KEYS[i])) globals[AudioEngine.eqId(k, i)] = q.getDouble(EQ_KEYS[i]).toFloat()
                        }
                    }
                }
                // v4.3: EQ 15 pita; preset lama (12 pita) dipetakan lewat NEQ_LEGACY_KEYS.
                for (st in 0 until AudioEngine.STRIPS) {
                    val q = o.optJSONObject(EQ_STRIP_OBJECTS[st]) ?: continue
                    readEqObject(q, st, globals)
                }
                var hasMbx = false
                for (st in 0 until AudioEngine.STRIPS) {
                    o.optJSONObject(AC_OBJECTS[st])?.let { ac ->
                        for (i in 0 until AudioEngine.AC_PARAMS) {
                            if (ac.has(AC_KEYS[i])) globals[AudioEngine.acIdS(st, i)] = ac.getDouble(AC_KEYS[i]).toFloat()
                        }
                        for (i in 0 until AudioEngine.MBX_PARAMS) {
                            if (ac.has(MBX_KEYS[i])) {
                                globals[AudioEngine.mbxIdS(st, i)] = ac.getDouble(MBX_KEYS[i]).toFloat()
                                if (st == 0) hasMbx = true
                            }
                        }
                    }
                    o.optJSONObject(SK_OBJECTS[st])?.let { sk ->
                        for (i in 0 until AudioEngine.SK_PARAMS) {
                            if (sk.has(SK_KEYS[i])) globals[AudioEngine.skIdS(st, i)] = sk.getDouble(SK_KEYS[i]).toFloat()
                        }
                    }
                }
                // v4.4: reverb FDN strip A dan EQ jalur gema. Solo tidak dibaca dari file mana pun.
                o.optJSONObject(RVB_OBJECT)?.let { rv ->
                    for (i in RVB_KEYS.indices) {
                        if (rv.has(RVB_KEYS[i])) globals[AudioEngine.rvId(i)] = rv.getDouble(RVB_KEYS[i]).toFloat()
                    }
                }
                o.optJSONObject(RVB_EQ_OBJECT)?.let { rq ->
                    for (b in NEQ_KEYS.indices) {
                        if (rq.has(NEQ_KEYS[b])) globals[AudioEngine.rvEqId(b)] = rq.getDouble(NEQ_KEYS[b]).toFloat()
                    }
                }
                // Preset sebelum v4.4 tidak punya reverb FDN (dulu tidak ada = sama dengan OFF).
                if (!o.has(RVB_OBJECT)) globals[AudioEngine.rvId(AudioEngine.RV_ON)] = 0f
                // Preset sebelum v4.3 tidak punya Skala / Multiband strip B dan C (dulu tidak ada,
                // jadi sama dengan OFF): matikan supaya bunyinya sama dengan dulu.
                for (st in 1 until AudioEngine.STRIPS) {
                    if (!o.has(SK_OBJECTS[st])) globals[AudioEngine.skIdS(st, AudioEngine.SK_ON)] = 0f
                    if (!o.has(AC_OBJECTS[st])) globals[AudioEngine.acIdS(st, AudioEngine.AC_MODE)] = 0f
                }
                if (!hasCompOn) {
                    // Preset sebelum v3.9: compressor selalu aktif (kecuali diluruskan Skala).
                    for (st in 0 until AudioEngine.STRIPS) globals[AudioEngine.conId(st)] = 1f
                    keepOldScaleSound(globals)
                }
                // Preset sebelum v4.1: multiband meminjam fader Compressor A (lihat migrateMb).
                if (!hasMbx) migrateMb(globals, strips[0])
                var mask = -1
                o.optJSONArray("sumber_aktif")?.let { a ->
                    var m = 0
                    for (i in 0 until a.length()) {
                        when (a.getString(i)) {
                            "A" -> m = m or AudioEngine.SRC_MIC
                            "B" -> m = m or AudioEngine.SRC_INT
                            "C" -> m = m or AudioEngine.SRC_ROOT
                        }
                    }
                    if (m != 0) mask = m
                }
                return Parsed(o.optString("name"), o.optString("note"), strips, globals, mask, true)
            }
            val p = o.optJSONObject("params") ?: return null
            readParams(p, strips[0])
            return Parsed(o.optString("name"), o.optString("note"), strips, globals, -1, false)
        } catch (e: Exception) {
            return null
        }
    }
}
