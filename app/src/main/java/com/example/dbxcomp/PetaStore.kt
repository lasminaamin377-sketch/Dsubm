package com.example.dbxcomp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * v4.0 Peta suara: hitungan sidik karakter, peta tangkapan, dan sub preset EQ.
 *
 * Data mentah dari mesin (nativeGetSpectrumTap) = SPEC_POINTS titik log 20 Hz - 20 kHz, tiap titik
 * berisi jumlah daya di pitanya sendiri (lebar ~1/16 oktaf). Di sini diubah menjadi "kerapatan per
 * oktaf" (dB), supaya pink noise = datar, lalu diratakan levelnya: yang tersimpan hanya BENTUK
 * nada, bukan keras-pelannya.
 *
 * Semua file (peta dan sub preset EQ) ada di folder Documents/DbxComp/Peta:
 *   "<nama>.peta.json" = peta tangkapan, "<nama>.eq.json" = sub preset EQ 15 pita (v4.3; file 12 pita lama tetap terbaca).
 */
object PetaStore {
    const val SUB = "Peta"
    const val PETA_EXT = ".peta.json"
    const val EQ_EXT = ".eq.json"

    val N = AudioEngine.SPEC_POINTS
    val BANDS = AudioEngine.SEQ_FREQS.size  // 15 (v4.3)

    /** Titik intip: 0..2 = sumber A/B/C asli (sebelum olahan), 3 = hasil master. */
    val TITIK = listOf("A Mic (asli)", "B Internal (asli)", "C ROOT (asli)", "Master (hasil)")
    val TITIK_SHORT = listOf("A", "B", "C", "Master")

    /** Lebar satu titik dalam oktaf. */
    private val pointOct = log2(1000.0) / (N - 1)

    /** dB yang ditambahkan ke data titik supaya menjadi kerapatan per oktaf. */
    private val perOctDb = (10.0 * log10(1.0 / pointOct)).toFloat()

    fun freqOf(i: Int): Float = (20.0 * 1000.0.pow(i.toDouble() / (N - 1))).toFloat()

    /** Batas pita fader [b]: (bawah, atas) dalam Hz; batas = rata-rata geometris pusat tetangga. */
    fun bandEdges(b: Int): Pair<Float, Float> {
        val f = AudioEngine.SEQ_FREQS
        val lo = if (b == 0) 20f else kotlin.math.sqrt(f[b - 1] * f[b])
        val hi = if (b == BANDS - 1) 20000f else kotlin.math.sqrt(f[b] * f[b + 1])
        return lo to hi
    }

    /** Peta jadi: semua angka relatif (dB), 0 = rata-rata pita 40 Hz - 14 kHz. */
    class Peta(
        val name: String,
        val note: String,
        val titik: Int,           // 0..3, lihat TITIK
        val date: String,
        val seconds: Float,       // lama bunyi yang benar-benar terhitung (hening tidak)
        val detail: FloatArray,   // N titik, kerapatan per oktaf, relatif
        val bands: FloatArray,    // 15 pita, kerapatan per oktaf, relatif
        val slope: Float          // dB per oktaf (50 Hz - 12 kHz), 0 = seimbang seperti pink noise
    )

    // ---------- Hitungan ----------

    /** Daya mentah satu bingkai (linear) dari data dB mesin; null bila bingkai dianggap hening. */
    fun framePower(db: FloatArray): DoubleArray? {
        val p = DoubleArray(N)
        var total = 0.0
        for (i in 0 until N) {
            val v = if (db[i].isNaN()) -120f else db[i]
            p[i] = 10.0.pow(v / 10.0)
            total += p[i]
        }
        // Gerbang hening: total di bawah -65 dBFS (setara sinus ~-65 dB) tidak dihitung.
        if (total < 10.0.pow(-6.5)) return null
        return p
    }

    /**
     * Ubah daya per titik menjadi peta relatif: kerapatan per oktaf (dB), 15 pita, dan kemiringan.
     * Mengembalikan Triple(detail, bands, slope).
     */
    fun shape(power: DoubleArray): Triple<FloatArray, FloatArray, Float> {
        val detail = FloatArray(N)
        for (i in 0 until N) detail[i] = (10.0 * log10(power[i] + 1e-14)).toFloat() + perOctDb
        val bands = FloatArray(BANDS)
        for (b in 0 until BANDS) {
            val (lo, hi) = bandEdges(b)
            var sum = 0.0
            var cnt = 0
            for (i in 0 until N) {
                val f = freqOf(i)
                if (f >= lo && (f < hi || (b == BANDS - 1 && f <= hi))) {
                    sum += power[i]
                    cnt++
                }
            }
            val octW = max(pointOct, log2(hi.toDouble() / lo.toDouble()))
            bands[b] = if (cnt == 0) -120f else (10.0 * log10(sum / octW + 1e-14)).toFloat()
        }
        // Ratakan: 0 dB = rata-rata pita 40 Hz .. 14 kHz (indeks 1 .. BANDS - 2).
        var ref = 0f
        for (b in 1..BANDS - 2) ref += bands[b]
        ref /= (BANDS - 2).toFloat()
        for (b in 0 until BANDS) bands[b] = (bands[b] - ref).coerceIn(-60f, 30f)
        for (i in 0 until N) detail[i] = (detail[i] - ref).coerceIn(-60f, 30f)
        return Triple(detail, bands, slopeOf(detail))
    }

    /** Garis lurus terbaik (dB terhadap oktaf) di 50 Hz - 12 kHz: dB per oktaf. */
    fun slopeOf(detail: FloatArray): Float {
        var n = 0
        var sx = 0.0
        var sy = 0.0
        var sxx = 0.0
        var sxy = 0.0
        for (i in 0 until N) {
            val f = freqOf(i)
            if (f < 50f || f > 12000f) continue
            val x = log2(f / 1000.0)
            val y = detail[i].toDouble()
            n++
            sx += x
            sy += y
            sxx += x * x
            sxy += x * y
        }
        if (n < 3) return 0f
        val den = n * sxx - sx * sx
        if (den == 0.0) return 0f
        return ((n * sxy - sx * sy) / den).toFloat()
    }

    /** Nilai garis kemiringan di frekuensi [f] (untuk digambar), memakai titik tengah data. */
    fun slopeLine(detail: FloatArray, slope: Float, f: Float): Float {
        var n = 0
        var sy = 0.0
        var sx = 0.0
        for (i in 0 until N) {
            val fi = freqOf(i)
            if (fi < 50f || fi > 12000f) continue
            sx += log2(fi / 1000.0)
            sy += detail[i]
            n++
        }
        if (n == 0) return 0f
        val mx = sx / n
        val my = sy / n
        return (my + slope * (log2(f / 1000.0) - mx)).toFloat()
    }

    /** Kata untuk kemiringan, supaya terbaca tanpa angka. */
    fun slopeWord(s: Float): String = when {
        s <= -4.5f -> "sangat gelap"
        s <= -2f -> "gelap / hangat"
        s < -0.7f -> "agak hangat"
        s <= 0.7f -> "seimbang"
        s < 2f -> "agak terang"
        s < 4.5f -> "terang"
        else -> "sangat terang"
    }

    /**
     * Pengumpul sidik: rata-rata panjang daya per titik, hening tidak dihitung.
     * [live] = rata-rata bergerak (~3 detik) untuk tampilan; tangkapan = rata-rata seluruhnya.
     */
    class Sidik {
        private val liveP = DoubleArray(N)
        private var liveFrames = 0
        private val capP = DoubleArray(N)
        var capFrames = 0
            private set
        var capturing = false
            private set
        var lastSilent = true
            private set

        /** Bingkai ~15x per detik. */
        private val alpha = 1.0 - exp(-1.0 / (15.0 * 3.0))

        fun reset() {
            liveP.fill(0.0)
            liveFrames = 0
        }

        fun add(db: FloatArray) {
            val p = framePower(db)
            lastSilent = p == null
            if (p == null) return
            val a = if (liveFrames < 15) 1.0 / (liveFrames + 1) else alpha  // awal: rata-rata biasa
            for (i in 0 until N) liveP[i] += (p[i] - liveP[i]) * a
            liveFrames++
            if (capturing) {
                for (i in 0 until N) capP[i] += p[i]
                capFrames++
            }
        }

        fun hasLive() = liveFrames > 0

        fun live(): Triple<FloatArray, FloatArray, Float>? = if (liveFrames == 0) null else shape(liveP)

        fun startCapture() {
            capP.fill(0.0)
            capFrames = 0
            capturing = true
        }

        /** Selesai menangkap; null bila tidak ada bunyi yang terhitung. */
        fun stopCapture(): Triple<FloatArray, FloatArray, Float>? {
            capturing = false
            if (capFrames == 0) return null
            val m = DoubleArray(N) { capP[it] / capFrames }
            return shape(m)
        }

        fun cancelCapture() {
            capturing = false
        }
    }

    /**
     * v4.3: hitung ulang 15 pita dari kurva detail (dipakai untuk peta lama yang menyimpan 12 pita).
     * Kebalikan dari hitungan di [shape]: kerapatan per oktaf -> daya per titik -> jumlah per pita.
     */
    fun bandsFromDetail(detail: FloatArray): FloatArray {
        val bands = FloatArray(BANDS)
        for (b in 0 until BANDS) {
            val (lo, hi) = bandEdges(b)
            var sum = 0.0
            var cnt = 0
            for (i in 0 until N) {
                val f = freqOf(i)
                if (f >= lo && (f < hi || (b == BANDS - 1 && f <= hi))) {
                    sum += 10.0.pow((detail[i] - perOctDb) / 10.0)
                    cnt++
                }
            }
            val octW = max(pointOct, log2(hi.toDouble() / lo.toDouble()))
            bands[b] = if (cnt == 0) -60f else (10.0 * log10(sum / octW + 1e-14)).toFloat().coerceIn(-60f, 30f)
        }
        return bands
    }

    /**
     * Usulan EQ: acuan - sekarang per pita, selisih rata-ratanya dibuang (level total tidak
     * berubah), dikali [strength] (0..1), dibatasi +-[limit] dB, dibulatkan 0,1 dB.
     * [current] = posisi fader saat ini; hasil = posisi fader baru (tetap di -12..+12).
     */
    fun suggestEq(
        reference: FloatArray, now: FloatArray, current: FloatArray, strength: Float, limit: Float
    ): FloatArray {
        val diff = FloatArray(BANDS) { reference[it] - now[it] }
        var mean = 0f
        for (b in 1..BANDS - 2) mean += diff[b]
        mean /= (BANDS - 2).toFloat()
        return FloatArray(BANDS) { b ->
            val d = ((diff[b] - mean) * strength).coerceIn(-limit, limit)
            val v = (current[b] + d).coerceIn(-12f, 12f)
            (v * 10f).roundToInt() / 10f
        }
    }

    // ---------- File ----------

    private fun fileBase(name: String): String = PresetStore.fileNameFor(name).removeSuffix(".json")

    fun petaFile(name: String) = fileBase(name) + PETA_EXT
    fun eqFile(name: String) = fileBase(name) + EQ_EXT
    fun nameOfPeta(file: String) = file.removeSuffix(PETA_EXT)
    fun nameOfEq(file: String) = file.removeSuffix(EQ_EXT)

    fun listPeta(context: Context): List<String> =
        DocStore.list(context, SUB).filter { it.endsWith(PETA_EXT) }

    fun listEq(context: Context): List<String> =
        DocStore.list(context, SUB).filter { it.endsWith(EQ_EXT) }

    private fun r1(v: Float): Double = (v * 10f).roundToInt() / 10.0

    private fun arr(v: FloatArray): JSONArray {
        val a = JSONArray()
        for (x in v) a.put(r1(x))
        return a
    }

    private fun readArr(a: JSONArray?, n: Int): FloatArray? {
        if (a == null || a.length() != n) return null
        return FloatArray(n) { a.optDouble(it, 0.0).toFloat() }
    }

    fun petaJson(context: Context, p: Peta): JSONObject {
        val o = JSONObject()
        o.put("type", "peta")
        o.put("name", p.name)
        o.put("note", p.note)
        o.put("titik", TITIK_SHORT[p.titik.coerceIn(0, 3)])
        o.put("date", p.date)
        o.put("seconds", r1(p.seconds))
        o.put("slope_db_per_octave", r1(p.slope))
        o.put("slope_word", slopeWord(p.slope))
        val bf = JSONArray()
        for (f in AudioEngine.SEQ_FREQS) bf.put(f.toDouble())
        o.put("band_hz", bf)
        o.put("bands", arr(p.bands))
        o.put("detail_from_hz", 20)
        o.put("detail_to_hz", 20000)
        o.put("detail", arr(p.detail))
        o.put("app", PresetStore.appVersion(context))
        o.put("device", PresetStore.deviceJson())
        return o
    }

    fun parsePeta(text: String): Peta? = try {
        val o = JSONObject(text)
        if (o.optString("type") != "peta") null
        else {
            val detail = readArr(o.optJSONArray("detail"), N)
            // v4.3: peta lama (12 pita) -> hitung ulang 15 pita dari kurva detailnya.
            val bands = readArr(o.optJSONArray("bands"), BANDS)
                ?: (if (detail != null && o.optJSONArray("bands")?.length() == 12) bandsFromDetail(detail) else null)
            if (detail == null || bands == null) null
            else Peta(
                o.optString("name", "?"),
                o.optString("note", ""),
                TITIK_SHORT.indexOf(o.optString("titik", "A")).coerceAtLeast(0),
                o.optString("date", ""),
                o.optDouble("seconds", 0.0).toFloat(),
                detail, bands,
                o.optDouble("slope_db_per_octave", slopeOf(detail).toDouble()).toFloat()
            )
        }
    } catch (e: Exception) {
        null
    }

    fun readPeta(context: Context, file: String): Peta? =
        DocStore.read(context, SUB, file)?.let { parsePeta(it) }

    /** Sub preset EQ: [on] + 15 pita (dB), [fromStrip] 0..2 asalnya. */
    class EqPreset(val name: String, val fromStrip: Int, val on: Boolean, val bands: FloatArray, val note: String)

    fun eqJson(context: Context, e: EqPreset): JSONObject {
        val o = JSONObject()
        o.put("type", "eq")
        o.put("name", e.name)
        o.put("note", e.note)
        o.put("from_strip", TITIK_SHORT[e.fromStrip.coerceIn(0, 2)])
        o.put("on", e.on)
        val bf = JSONArray()
        for (f in AudioEngine.SEQ_FREQS) bf.put(f.toDouble())
        o.put("band_hz", bf)
        o.put("bands_db", arr(e.bands))
        o.put("date", PresetStore.nowIso())
        o.put("app", PresetStore.appVersion(context))
        return o
    }

    fun parseEq(text: String): EqPreset? = try {
        val o = JSONObject(text)
        val raw = o.optJSONArray("bands_db")
        var bands = readArr(raw, BANDS)
        if (bands == null) {
            // v4.3: sub preset EQ lama (12 pita): tiap pita pindah ke pita baru terdekat, sisanya 0 dB.
            val old = readArr(raw, 12)
            if (old != null) {
                val conv = FloatArray(BANDS)
                for (k in 0 until 12) conv[AudioEngine.SEQ_OLD_TO_NEW[k]] = old[k]
                bands = conv
            }
        }
        if (o.optString("type") != "eq" || bands == null) null
        else EqPreset(
            o.optString("name", "?"),
            TITIK_SHORT.indexOf(o.optString("from_strip", "A")).coerceIn(0, 2),
            o.optBoolean("on", true),
            FloatArray(BANDS) { bands[it].coerceIn(-12f, 12f) },
            o.optString("note", "")
        )
    } catch (e: Exception) {
        null
    }
}
