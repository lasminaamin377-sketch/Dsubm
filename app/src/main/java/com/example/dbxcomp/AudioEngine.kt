package com.example.dbxcomp

/** Jembatan JNI ke mesin audio native (Oboe). */
object AudioEngine {
    // ID parameter, harus sama dengan enum ParamId di audio_engine.cpp
    const val P_THRESH = 0
    const val P_RATIO = 1
    const val P_ATTACK = 2
    const val P_RELEASE = 3
    const val P_KNEE = 4
    const val P_MAKEUP = 5
    const val P_CEIL = 6
    const val P_LIM_ON = 7
    const val P_BYPASS = 8
    const val P_IN_GAIN = 9
    const val P_OUT_GAIN = 10
    const val P_LINK = 11
    const val P_GATE_L = 12
    const val P_GATE_R = 13
    const val P_IN_GAIN_INT = 14
    const val P_MONITOR = 15
    const val P_MIC_DYN = 16
    const val P_HPF_FREQ = 17
    const val P_GATE_THRESH = 18
    const val P_GATE_REL = 19
    const val P_REV_ON = 20
    const val P_REV_MIX = 21
    const val P_REV_SIZE = 22
    const val P_REV_DAMP = 23
    const val P_REV_PRE = 24
    const val P_REV_WIDTH = 25
    const val P_REV_LOWCUT = 26
    const val P_MUTE = 27
    const val P_TONE_ON = 28
    const val P_BASS = 29
    const val P_MID = 30
    const val P_TREBLE = 31
    const val P_STRIP = 32  // jumlah parameter per strip (A, B, C)

    // Parameter master (global, bukan per strip).
    const val P_M_GAIN = 32
    const val P_M_MUTE = 33
    const val P_M_LIM_ON = 34
    const val P_M_CEIL = 35
    const val P_M_OUTVOL = 36  // "volume luar" (tombol volume HP): setelah titik rekam
    // 3 EQ master x 6 parameter [on, 5 gain dB]; urutan: pre-master, pre-limiter, keluaran.
    const val P_EQ_BASE = 37
    const val EQ_COUNT = 3
    const val EQ_PARAMS = 6
    // EQ vokal (khusus strip A mic, global): [on, 10 gain dB]; pita 20 Hz - 20 kHz.
    const val P_VEQ_BASE = P_EQ_BASE + EQ_COUNT * EQ_PARAMS
    const val VEQ_BANDS = 10
    const val VEQ_PARAMS = VEQ_BANDS + 1
    // Compressor multiband + auto untuk vokal (khusus strip A mic, global); urutan = enum AcId di C++.
    const val P_AC_BASE = P_VEQ_BASE + VEQ_PARAMS
    const val AC_MODE = 0       // 0 = dBFS biasa, 1 = multiband
    const val AC_AUTO = 1       // 1 = threshold dan makeup otomatis
    const val AC_TARGET = 2     // dBFS RMS target
    const val AC_AMOUNT = 3     // % kekuatan kompresi
    const val AC_SIBILANCE = 4  // % kontrol sibilance
    const val AC_LOW_HZ = 5
    const val AC_HIGH_HZ = 6
    const val AC_NOISE = 7      // dBFS noise floor
    const val AC_PARAMS = 8
    // Skala vokal (ala companding dbx, khusus strip A mic, global); urutan = enum SkId di C++.
    const val P_SK_BASE = P_AC_BASE + AC_PARAMS
    const val SK_ON = 0         // 1 = skala aktif (v3.9: tidak lagi menetralkan compressor)
    const val SK_RATIO = 1      // skala, 1 = tidak diubah
    const val SK_PIVOT = 2      // dBFS titik poros
    const val SK_FLOOR = 3      // dBFS lantai
    const val SK_SMOOTH = 4     // ms kehalusan pembaca
    const val SK_MAXBOOST = 5   // dB batas angkatan
    const val SK_PARAMS = 6
    // v3.6: EQ 12 pita (20 Hz .. 20 kHz) untuk strip A, B, C. Strip A memakai slot lama
    // P_VEQ_BASE (on + 40 Hz..14 kHz) plus 2 slot tambahan (20 Hz, 20 kHz) supaya setelan lama
    // tidak bergeser. Strip B dan C: blok sendiri [on, 12 pita]. Urutan = audio_engine.cpp.
    // v4.3: EQ jadi 15 pita (1 kHz di tengah). 12 slot lama dipakai ulang (tiap slot ke pita baru
    // dengan frekuensi terdekat) dan 3 pita baru per strip memakai slot di P_NEQ_BASE; indeks lama
    // tidak bergeser sehingga setelan tersimpan tetap terbaca.
    const val P_VEQX_BASE = P_SK_BASE + SK_PARAMS
    const val SEQ_BANDS = 15
    const val SEQ_PARAMS = SEQ_BANDS + 1      // [on, 15 pita]
    const val SEQ_OLD_PARAMS = 13             // ukuran blok lama strip B dan C: [on, 12 pita]
    const val P_SEQ_BASE = P_VEQX_BASE + 2
    // v3.9: compressor ON/OFF per strip (A, B, C), bawaan ON. Ditaruh di akhir supaya setelan lama
    // tidak bergeser.
    const val P_CON_BASE = P_SEQ_BASE + 2 * SEQ_OLD_PARAMS
    // v4.1: fader multiband sendiri (strip A), tidak lagi meminjam fader Compressor.
    // Ditaruh di akhir supaya setelan lama tidak bergeser. Urutan = enum MbxId di C++.
    const val P_MBX_BASE = P_CON_BASE + 3  // 3 = STRIPS
    const val MBX_THRESH = 0   // dB, dipakai saat Auto OFF
    const val MBX_RATIO = 1
    const val MBX_ATTACK = 2   // ms
    const val MBX_RELEASE = 3  // ms
    const val MBX_KNEE = 4     // dB
    const val MBX_MAKEUP = 5   // dB
    const val MBX_PARAMS = 6
    // v4.3: ditaruh paling akhir supaya setelan lama tidak bergeser. Urutan = audio_engine.cpp.
    // 3 pita EQ baru x 3 strip (A, B, C), lalu Skala / Multiband+Auto / fader multiband strip B dan C.
    const val P_NEQ_BASE = P_MBX_BASE + MBX_PARAMS
    const val NEQ_PER_STRIP = 3
    const val P_SKX_BASE = P_NEQ_BASE + 3 * NEQ_PER_STRIP      // strip B lalu C, masing-masing SK_PARAMS
    const val P_ACX_BASE = P_SKX_BASE + 2 * SK_PARAMS          // strip B lalu C, masing-masing AC_PARAMS
    const val P_MBXX_BASE = P_ACX_BASE + 2 * AC_PARAMS         // strip B lalu C, masing-masing MBX_PARAMS
    // v4.4: reverb FDN strip A (ditaruh paling akhir supaya setelan lama tidak bergeser).
    // Urutan = enum RvId di audio_engine.cpp: 9 kontrol lalu EQ 15 pita jalur gema.
    const val P_RVB_BASE = P_MBXX_BASE + 2 * MBX_PARAMS
    const val RV_ON = 0
    const val RV_SIZE = 1            // persen, ukuran ruang
    const val RV_PRE = 2             // ms, pre-delay
    const val RV_WET = 3             // dB, jumlah gema (<= -89 = senyap)
    const val RV_DAMP = 4            // persen, peredam treble
    const val RV_DUCK_DEPTH = 5      // dB, seberapa menipis saat vokal
    const val RV_DUCK_RECOVER = 6    // ms, waktu mekar lagi setelah vokal berhenti
    const val RV_EQ_ON = 7
    const val RV_SOLO = 8            // TIDAK disimpan di preset, selalu OFF saat aplikasi dibuka
    const val RV_EQ0 = 9             // 15 pita (urut SEQ_FREQS)
    const val RVB_PARAMS = RV_EQ0 + 15
    // v4.5: Sub master (keluaran master ke mic virtual). Hanya volume yang berupa parameter
    // (dB, ujung bawah = senyap); ON/OFF diatur lewat SubMasterClient dan tidak disimpan.
    const val P_SUB_VOL = P_RVB_BASE + RVB_PARAMS
    const val P_INTER_VOL = P_SUB_VOL + 1
    const val P_COUNT = P_INTER_VOL + 1

    /** v4.4: ID parameter reverb FDN: [i] = RV_*. */
    fun rvId(i: Int) = P_RVB_BASE + i

    /** v4.4: ID gain pita [b] (0..14, urut SEQ_FREQS) EQ khusus jalur gema. */
    fun rvEqId(b: Int) = P_RVB_BASE + RV_EQ0 + b

    /** v4.3: ID fader multiband milik [strip] (A memakai blok lama, B dan C blok sendiri). */
    fun mbxIdS(strip: Int, i: Int) =
        if (strip == 0) P_MBX_BASE + i else P_MBXX_BASE + (strip - 1) * MBX_PARAMS + i

    /** v4.3: ID parameter Multiband+Auto milik [strip]: [i] = AC_*. */
    fun acIdS(strip: Int, i: Int) =
        if (strip == 0) P_AC_BASE + i else P_ACX_BASE + (strip - 1) * AC_PARAMS + i

    /** v4.3: ID parameter Skala milik [strip]: [i] = SK_*. */
    fun skIdS(strip: Int, i: Int) =
        if (strip == 0) P_SK_BASE + i else P_SKX_BASE + (strip - 1) * SK_PARAMS + i

    /** ID fader multiband sendiri: [i] = MBX_*. */
    fun mbxId(i: Int) = P_MBX_BASE + i

    /** ID compressor ON/OFF untuk [strip]. */
    fun conId(strip: Int) = P_CON_BASE + strip

    /**
     * Frekuensi tiap pita EQ 15 pita (Hz), urut dari rendah; 1 kHz (indeks 7) TEPAT di tengah:
     * 7 pita di bawah dan 7 pita di atasnya. 20 Hz dan 20 kHz berupa shelf.
     */
    val SEQ_FREQS = floatArrayOf(
        20f, 40f, 80f, 160f, 250f, 400f, 630f, 1000f, 1600f, 2500f, 4000f, 6300f, 10000f, 14000f, 20000f
    )

    /** Nama pita EQ untuk tampilan, urut SEQ_FREQS. */
    val SEQ_NAMES = arrayOf(
        "20 Hz (shelf rendah)", "40 Hz", "80 Hz", "160 Hz", "250 Hz", "400 Hz", "630 Hz",
        "1 kHz (tengah)", "1,6 kHz", "2,5 kHz", "4 kHz", "6,3 kHz", "10 kHz", "14 kHz", "20 kHz (shelf tinggi)"
    )

    /**
     * v4.3: 12 slot EQ lama (urutan frekuensi lama 20, 40, 80, 160, 315, 630, 1250, 2500, 5000,
     * 10000, 14000, 20000) -> nomor pita baru di SEQ_FREQS (frekuensi terdekat). Pita baru 5, 8, 11
     * (400, 1600, 6300 Hz) memakai slot tambahan P_NEQ_BASE. HARUS sama dengan kEqOldToNew dan
     * kEqExtra di audio_engine.cpp.
     */
    val SEQ_OLD_TO_NEW = intArrayOf(0, 1, 2, 3, 4, 6, 7, 9, 10, 12, 13, 14)
    val SEQ_EXTRA_BANDS = intArrayOf(5, 8, 11)

    /**
     * ID parameter EQ 15 pita strip [strip]: [i] 0 = on/off, 1..15 = gain pita (urut SEQ_FREQS).
     * Pita lama dipetakan ke slot lama (strip A: slot EQ vokal lama + 2 slot tambahan), pita baru
     * ke P_NEQ_BASE.
     */
    fun seqId(strip: Int, i: Int): Int {
        if (i == 0) {
            return if (strip == 0) veqId(0) else P_SEQ_BASE + (strip - 1) * SEQ_OLD_PARAMS
        }
        val b = i - 1
        for (e in SEQ_EXTRA_BANDS.indices) {
            if (SEQ_EXTRA_BANDS[e] == b) return P_NEQ_BASE + strip * NEQ_PER_STRIP + e
        }
        var o = 0
        while (o < SEQ_OLD_TO_NEW.size && SEQ_OLD_TO_NEW[o] != b) o++
        if (strip == 0) {
            return when (o) {
                0 -> P_VEQX_BASE              // 20 Hz
                SEQ_OLD_TO_NEW.size - 1 -> P_VEQX_BASE + 1  // 20 kHz
                else -> veqId(o)              // 40 Hz .. 14 kHz = slot lama 1..10
            }
        }
        return P_SEQ_BASE + (strip - 1) * SEQ_OLD_PARAMS + 1 + o
    }

    /** Monitor grafik: jumlah titik frekuensi (log 20 Hz - 20 kHz) per kurva. */
    const val SPEC_POINTS = 160

    /** Nyalakan/matikan penyalinan sampel untuk monitor grafik (mati = tanpa beban). */
    external fun nativeSetSpectrum(on: Boolean)

    /** Isi [out] (2 x SPEC_POINTS): sebelum diolah lalu sesudah master, dalam dB. */
    external fun nativeGetSpectrum(out: FloatArray)

    /**
     * v4.0 Peta suara: isi [out] (SPEC_POINTS) dari satu titik intip, dalam dB jumlah daya per
     * pita titik. [which] 0..2 = sumber A/B/C asli (sebelum olahan), 3 = hasil master.
     */
    external fun nativeGetSpectrumTap(which: Int, out: FloatArray)

    /** ID parameter skala vokal: [i] = SK_*. */
    fun skId(i: Int) = P_SK_BASE + i

    /** ID parameter multiband/auto: [i] = AC_*. */
    fun acId(i: Int) = P_AC_BASE + i

    /** ID parameter EQ vokal: [i] 0 = on/off, 1..10 = gain tiap pita. */
    fun veqId(i: Int) = P_VEQ_BASE + i

    /** Benar selama mesin audio dijalankan; bertahan walau Activity dibuat ulang sistem. */
    @Volatile
    var isRunning = false

    /** Sumber (mask) yang berjalan saat [isRunning]. */
    @Volatile
    var activeMask = 0

    /** ID parameter EQ [k] (0..2); [i] 0 = on/off, 1..5 = gain tiap pita. */
    fun eqId(k: Int, i: Int) = P_EQ_BASE + k * EQ_PARAMS + i

    const val STRIPS = 3  // 0 = A mic, 1 = B internal HP, 2 = C internal ROOT
    const val SRC_MIC = 1
    const val SRC_INT = 2
    const val SRC_ROOT = 4

    /** ID yang tidak per strip: bypass, monitor, dan semua parameter master. */
    fun isGlobal(id: Int) = id == P_BYPASS || id == P_MONITOR || id >= P_STRIP

    /** Indeks parameter di mesin native; harus sama dengan enum ParamId/GlobalId di C++. */
    fun nativeIndex(strip: Int, id: Int): Int {
        val g = STRIPS * P_STRIP
        return when (id) {
            P_BYPASS -> g
            P_MONITOR -> g + 1
            P_M_GAIN -> g + 2
            P_M_MUTE -> g + 3
            P_M_LIM_ON -> g + 4
            P_M_CEIL -> g + 5
            P_M_OUTVOL -> g + 6
            else -> if (id >= P_EQ_BASE) g + 7 + (id - P_EQ_BASE) else strip * P_STRIP + id
        }
    }

    fun setParam(strip: Int, id: Int, value: Float) = nativeSetParam(nativeIndex(strip, id), value)

    init {
        System.loadLibrary("dbxcomp")
    }

    /**
     * [stereo] = minta input mic 2 channel; kalau perangkat menolak, otomatis turun ke mono.
     * [sourceMask] = kombinasi SRC_MIC, SRC_INT, SRC_ROOT (boleh lebih dari satu sekaligus);
     * [rate] = laju sampel tangkap internal (output Oboe disamakan).
     */
    external fun nativeStart(
        inputDeviceId: Int, outputDeviceId: Int, stereo: Boolean, sourceMask: Int, rate: Int,
        isolateInternalPlayback: Boolean, micLane: Int, extraOutputs: IntArray
    ): Boolean

    /** v4.2: jumlah output tambahan (cermin) yang berhasil dibuka. */
    external fun nativeGetMirrorCount(): Int

    /**
     * Ukur latensi (dipanggil dari thread UI, ~1x per detik; juga memperbarui tunda jahitan
     * rekaman). [out] minimal 4 float: keluaran jalur mic ms, keluaran utama ms, masukan mic ms,
     * 1 bila jalur mic terpisah aktif. Nilai < 0 = tidak terbaca.
     */
    external fun nativeGetLatency(out: FloatArray)

    /** Pintu keluar mic saat isolasi aktif: 0 = gabung jalur utama (lama), 1..3 = jalur sendiri. */
    val MIC_LANES = listOf(
        "Gabung jalur utama (lama, mic ikut telat)",
        "Jalur alarm (volume alarm)",
        "Jalur notifikasi (volume notifikasi)",
        "Jalur suara sistem (volume sistem)"
    )

    /**
     * Dari thread tangkap: [source] 1 = B (MediaProjection), 2 = C (root);
     * [count] float stereo interleaved (L, R, L, R, ...).
     */
    external fun nativePushCapture(source: Int, data: FloatArray, count: Int)
    external fun nativePushInteraction(data: FloatArray, count: Int)

    /** Mode rekam A/B (hanya sumber mono). Panggil sebelum rekaman dimulai. */
    external fun nativeSetRecordAB(ab: Boolean)

    /** Rekam terpisah (v3.7): pasang sebelum rekaman dimulai; 4 nilai per frame (vokal L/R, musik L/R). */
    external fun nativeSetRecordSplit(on: Boolean)

    /** v3.7.1: dua master (vokal / musik) di jalur utama saat sakelar Rekam terpisah ON. */
    external fun nativeSetDualMaster(on: Boolean)

    /** Penguatan linear tambahan untuk strip B dan C (kompensasi volume sistem); 1.0 = mati. */
    external fun nativeSetCaptureComp(gain: Float)
    external fun nativeStop()
    external fun nativeSetParam(index: Int, value: Float)

    /**
     * Mengisi [out] (minimal 14 float): untuk tiap strip A, B, C: input peak dB, output peak dB,
     * gain reduction dB (positif); lalu output master peak dB dan gain reduction master, lalu
     * (v4.3) kerja skala strip A, B, C (dB, + diangkat / - diredam) di indeks 11, 12, 13.
     */
    external fun nativeGetMeters(out: FloatArray)

    /**
     * v4.3: hasil kerja Auto multiband. Isi [out] (12 float): untuk tiap strip A, B, C:
     * threshold pita rendah, tengah, tinggi (dB) dan makeup otomatis (dB).
     */
    external fun nativeGetAutoState(out: FloatArray)

    /** Aktif/nonaktifkan penangkapan audio (pasangan asli+hasil) ke ring buffer. */
    external fun nativeSetRecording(on: Boolean)

    /** Mengambil data rekaman terkumpul ke [out]; mengembalikan jumlah float (genap). */
    external fun nativeReadRecorded(out: FloatArray): Int

    /** v4.5: Sub master ON/OFF di mesin (menyalakan penyalinan master ke cincin Sub master). */
    external fun nativeSetSubMaster(on: Boolean)

    /** v4.5: baca master (L,R selang-seling, float, sudah dikali volume Sub master). Jumlah float. */
    external fun nativeReadSubMaster(out: FloatArray): Int

    external fun nativeGetSampleRate(): Int

    /** Jumlah channel input yang benar-benar diberikan perangkat (1 atau 2). */
    external fun nativeGetInputChannels(): Int
}
