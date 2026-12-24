package com.example.dbxcomp

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.util.Log
import android.os.Bundle
import android.provider.DocumentsContract
import android.os.Handler
import android.provider.Settings
import android.database.ContentObserver
import android.os.Looper
import android.text.InputType
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import rikka.shizuku.Shizuku
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

private val C_BG = Color.rgb(16, 20, 24)
private val C_STRIP = Color.rgb(12, 16, 20)
private val C_TEXT = Color.rgb(170, 180, 190)
private val C_BTN = Color.rgb(36, 46, 58)

/** Bar meter horizontal sederhana. */
class MeterView(
    context: Context,
    private val minValue: Float,
    private val maxValue: Float,
    private val baseColor: Int,
    private val redAbove: Float? = null
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    var value: Float = minValue
        set(v) {
            field = v
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        paint.color = Color.rgb(40, 46, 54)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        val frac = ((value - minValue) / (maxValue - minValue)).coerceIn(0f, 1f)
        paint.color =
            if (redAbove != null && value > redAbove) Color.rgb(230, 70, 60) else baseColor
        canvas.drawRect(0f, 0f, width * frac, height.toFloat(), paint)
    }
}

/** Tombol ON/OFF: ON menyala seperti lampu LED, OFF lebih redup. */
class LedToggle(
    context: Context,
    private val onText: String = "ON",
    private val offText: String = "OFF",
    private val onFill: Int = Color.rgb(46, 204, 113),
    private val onStroke: Int = Color.rgb(150, 255, 195),
    private val onTextColor: Int = Color.rgb(4, 40, 20)
) : TextView(context) {
    private val shape = GradientDrawable()
    private var ready = false

    var onChange: ((Boolean) -> Unit)? = null

    var checked: Boolean = false
        set(v) {
            if (field != v) {
                field = v
                refresh()
            }
        }

    init {
        val d = resources.displayMetrics.density
        gravity = Gravity.CENTER
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        isClickable = true
        shape.cornerRadius = 8f * d
        background = shape
        setPadding((10 * d).toInt(), (6 * d).toInt(), (10 * d).toInt(), (6 * d).toInt())
        setOnClickListener {
            if (isEnabled) {
                checked = !checked
                onChange?.invoke(checked)
            }
        }
        ready = true
        refresh()
    }

    private fun refresh() {
        if (!ready) return
        val d = resources.displayMetrics.density
        if (checked) {
            shape.setColor(onFill)
            shape.setStroke((1.5f * d).toInt(), onStroke)
            setTextColor(onTextColor)
            text = onText
        } else {
            shape.setColor(Color.rgb(34, 40, 38))
            shape.setStroke((1f * d).toInt(), Color.rgb(62, 74, 68))
            setTextColor(Color.rgb(112, 128, 120))
            text = offText
        }
        alpha = if (isEnabled) 1f else 0.4f
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        refresh()
    }
}

class MainActivity : Activity() {

    private companion object {
        const val REQ_PERM = 1
        const val REQ_CAPTURE = 2
        const val REQ_IMPORT = 3
        const val REQ_TREE = 4
        const val REQ_TREE_PETA = 5
        const val CHANNEL_HINT =
            "Berlaku saat START. Stereo asli hanya jika HP atau interface memberi 2 channel."
        const val INPUT_IDLE = "Input: belum aktif (tekan START)"
        const val TAB_SOURCE = 0
        const val TAB_STRIP = 1
        const val TAB_TONE = 2
        const val TAB_COMP = 3
        const val TAB_REVERB = 4
        const val TAB_MASTER = 5
        const val TAB_PRESET = 6
        const val TAB_GRAF = 7
    }

    private val handler = Handler(Looper.getMainLooper())
    private val meters = FloatArray(14)  // v4.3: 14 (kerja skala strip A, B, C di indeks 11, 12, 13)

    // Nilai terkini tiap parameter (NaN = belum diset) untuk STRIP TERPILIH + parameter global
    // (bypass, monitor, master), dan fungsi untuk mengubahnya dari preset / ganti strip.
    private val values = FloatArray(AudioEngine.P_COUNT) { Float.NaN }

    // Nilai tersimpan tiap strip (A mic, B internal, C ROOT). `values` adalah salinan kerja
    // untuk strip yang sedang dipilih (curStrip).
    private val stripValues = Array(AudioEngine.STRIPS) { PresetStore.defaultsFor(it) }
    private var curStrip = 0
    private val eqBoxes = ArrayList<View>()  // kotak EQ 15 pita A / B / C: tampil sesuai strip terpilih
    // v4.3: kotak multiband + auto dan skala ada per strip (A, B, C); yang tampil mengikuti strip terpilih.
    private val mbBoxes = arrayOfNulls<View>(AudioEngine.STRIPS)
    // v4.1: tanda jujur kotak multiband (fader mana yang bekerja) dan kelompok fadernya (per strip).
    private val mbStatuses = arrayOfNulls<TextView>(AudioEngine.STRIPS)
    private val mbLiveTexts = arrayOfNulls<TextView>(AudioEngine.STRIPS)  // v4.3: hasil kerja Auto saat ini
    private val mbCommonViews = Array(AudioEngine.STRIPS) { ArrayList<View>() }  // Auto + fader yang dipakai setiap Multiband ON
    private val mbAutoViews = Array(AudioEngine.STRIPS) { ArrayList<View>() }    // hanya saat Auto ON
    private val mbThreshViews = Array(AudioEngine.STRIPS) { ArrayList<View>() }  // v4.3: fader Threshold (Auto ON = mengikuti Auto)
    private val autoState = FloatArray(12)  // v4.3: hasil kerja Auto dari mesin (per strip: rendah, tengah, tinggi, makeup)
    private var mbMigratedNote = false              // v4.1: Compressor A dimatikan saat migrasi
    private val scaleBoxes = arrayOfNulls<View>(AudioEngine.STRIPS)  // kotak skala per strip
    private val scaleLiveTexts = arrayOfNulls<TextView>(AudioEngine.STRIPS)  // angka kerja skala saat ini (dB)
    private var skTick = 0
    private var compBox: LinearLayout? = null  // kotak Compressor (tab Komp)
    private lateinit var compOnToggle: LedToggle
    private val stripButtons = ArrayList<LinearLayout>()
    private val stripLabels = ArrayList<TextView>()
    private lateinit var soloBanner: TextView  // v4.4: tanda Solo reverb, tampil di semua tab
    private val stripMutes = ArrayList<TextView>()
    private val stripNames = listOf("A  Mic", "B  Internal", "C  ROOT")
    private val setters = arrayOfNulls<(Float) -> Unit>(AudioEngine.P_COUNT)

    // Monitor grafik (v3.6): aktif hanya bila tombol ON + START + tab Grafik terbuka + layar depan.
    private lateinit var specToggle: LedToggle
    private lateinit var specView: SpectrumView
    private val specBuf = FloatArray(AudioEngine.SPEC_POINTS * 2)
    private var specActive = false
    private var specTick = 0
    private var currentTab = 0
    private var resumed = false

    // v4.0 Peta suara: sidik karakter per titik intip, tangkapan, perpustakaan, sub preset EQ.
    private lateinit var petaView: PetaView
    private val petaBuf = FloatArray(AudioEngine.SPEC_POINTS)
    private val sidik = PetaStore.Sidik()
    private var petaTitik = 0
    private var capStartMs = 0L
    private lateinit var capButton: Button
    private lateinit var petaSpinner: Spinner
    private var petaFiles: List<String> = emptyList()
    private lateinit var petaFolderStatus: TextView
    private lateinit var eqPresetSpinner: Spinner
    private var eqFiles: List<String> = emptyList()
    private var eqUndo: Pair<Int, FloatArray>? = null  // strip, [on + 15 pita] sebelum "Jadikan EQ"
    private var petaStrength = 0.6f
    private var petaLimit = 6f

    private lateinit var prefs: SharedPreferences
    private lateinit var recorder: WavRecorder

    private lateinit var scroll: ScrollView
    private val tabButtons = HashMap<Int, TextView>()  // indeks tab -> tombolnya (Grafik = meter)
    private var meterBox: LinearLayout? = null
    private val tabPages = ArrayList<LinearLayout>()

    private lateinit var meterIn: MeterView
    private lateinit var meterOut: MeterView
    private lateinit var meterGr: MeterView
    private lateinit var startButton: Button
    private lateinit var recordButton: Button
    private lateinit var abToggle: LedToggle
    private lateinit var splitRecToggle: LedToggle
    private var recSplitNow = false
    private lateinit var stereoToggle: LedToggle
    private lateinit var compToggle: LedToggle
    private lateinit var isolationToggle: LedToggle
    private lateinit var shizukuToggle: LedToggle
    private val shizukuResult = Shizuku.OnRequestPermissionResultListener { code, result ->
        if (code == ShizukuHelper.REQ_CODE) {
            handler.post {
                val ok = result == PackageManager.PERMISSION_GRANTED
                Toast.makeText(
                    this,
                    if (ok) "Izin Shizuku diberikan. Tekan START." else "Izin Shizuku ditolak",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }
    private lateinit var laneSpinner: Spinner
    private val latency = FloatArray(4)
    private var latTick = 0
    private var latShown = false
    private var volObserver: ContentObserver? = null
    private var volToast: Toast? = null
    private var srcMask = 1  // kombinasi SRC_MIC / SRC_INT / SRC_ROOT yang dipilih
    private val srcToggles = ArrayList<LedToggle>()
    private lateinit var channelText: TextView
    private lateinit var statusText: TextView
    // v4.2: perangkat masukan/keluaran = deretan sakelar (bukan satu pilihan).
    private val inToggles = ArrayList<LedToggle>()
    private val outToggles = ArrayList<LedToggle>()
    private lateinit var presetSpinner: Spinner
    private lateinit var summaryText: TextView

    private var presetFiles: List<String> = emptyList()
    private lateinit var folderStatus: TextView
    private var inDevices: List<AudioDeviceInfo?> = emptyList()
    private var outDevices: List<AudioDeviceInfo?> = emptyList()
    private var running = false
    private var activeMask = 0  // sumber yang benar-benar berjalan

    private val ticker = object : Runnable {
        override fun run() {
            AudioEngine.nativeGetMeters(meters)
            // IN dan GR = strip terpilih; MST = output master.
            meterIn.value = max(meters[curStrip * 3], meterIn.value - 2f)
            meterGr.value = max(meters[curStrip * 3 + 2], meterGr.value - 0.8f)
            meterOut.value = max(meters[9], meterOut.value - 2f)
            if (++skTick % 6 == 0) {  // ~5x per detik supaya angka terbaca
                val cs = curStrip
                val skOn = values[AudioEngine.skIdS(cs, AudioEngine.SK_ON)] > 0.5f
                scaleLiveTexts[cs]?.text = if (!skOn) "Kerja skala: mati"
                else {
                    val g = meters[11 + cs]
                    val arah = if (g > 0.5f) "diangkat" else if (g < -0.5f) "diredam" else "di poros"
                    "Kerja skala: ${String.format(Locale.US, "%+.1f", g)} dB ($arah)"
                }
                AudioEngine.nativeGetAutoState(autoState)
                updateMbLive(cs)
            }
            if (specActive && ++specTick % 2 == 0) {  // ~15x per detik
                AudioEngine.nativeGetSpectrum(specBuf)
                specView.update(specBuf)
                AudioEngine.nativeGetSpectrumTap(petaTitik, petaBuf)  // v4.0 Peta suara
                sidik.add(petaBuf)
                if (specTick % 4 == 0) updatePetaView()
            }
            if (recorder.isRecording) {
                recordButton.text = "■ ${formatTime(recorder.elapsedMs)}" + (if (recSplitNow) " · 2" else "")
            }
            if (latTick % 15 == 7) refreshPhysVol()  // ~2x per detik: ikuti tombol fisik
            if (++latTick % 30 == 0) {  // ~1x per detik: ukur latensi, perbarui jahitan rekaman
                AudioEngine.nativeGetLatency(latency)
                if (!latShown && latTick >= 60) {
                    latShown = true
                    fun f(x: Float) = if (x < 0f) "?" else String.format(Locale.US, "%.0f", x)
                    val msg = if (latency[3] > 0.5f)
                        "Jalur mic sendiri: keluar ${f(latency[0])} ms + masuk ${f(latency[2])} ms · jalur B ${f(latency[1])} ms"
                    else "Latensi: keluar ${f(latency[1])} ms + masuk mic ${f(latency[2])} ms"
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                }
            }
            if (running) handler.postDelayed(this, 33)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        prefs = getSharedPreferences("dbxcomp", Context.MODE_PRIVATE)
        try {
            Shizuku.addRequestPermissionResultListener(shizukuResult)
        } catch (_: Throwable) {
        }
        recorder = WavRecorder(this) { location -> onRecordingDone(location) }
        recorder.infoSnapshot = { recordingSnapshot() }

        // Pulihkan pengaturan terakhir tiap strip (data lama "last" masuk ke strip A).
        for (st in 0 until AudioEngine.STRIPS) {
            val csv = prefs.getString("last_s$st", null) ?: if (st == 0) prefs.getString("last", null) else null
            val saved = parseValues(csv) ?: continue
            for (i in saved.indices) if (!saved[i].isNaN()) stripValues[st][i] = saved[i]
            // Setelan dari sebelum v3.9 (belum ada compressor ON/OFF): jaga bunyi Skala lama.
            // (parseValues selalu mengembalikan larik penuh; slot yang tidak ada di data lama = NaN.)
            if (st == 0 && saved[AudioEngine.conId(0)].isNaN()) PresetStore.keepOldScaleSound(stripValues[0])
            // Setelan dari sebelum v4.1 (multiband meminjam fader Compressor A): jaga bunyi lama.
            if (st == 0 && saved[AudioEngine.mbxId(0)].isNaN()) {
                mbMigratedNote = PresetStore.migrateMb(stripValues[0], stripValues[0])
            }
        }
        // Keadaan sesaat tidak dipulihkan: kanal L/R aktif, mute mati, monitor hidup, bypass mati.
        for (st in 0 until AudioEngine.STRIPS) {
            stripValues[st][AudioEngine.P_GATE_L] = 1f
            stripValues[st][AudioEngine.P_GATE_R] = 1f
            stripValues[st][AudioEngine.P_MUTE] = 0f
            stripValues[st][AudioEngine.P_M_MUTE] = 0f
            stripValues[st][AudioEngine.rvId(AudioEngine.RV_SOLO)] = 0f  // v4.4: Solo reverb selalu OFF
        }
        stripValues[0].copyInto(values)
        values[AudioEngine.P_BYPASS] = Float.NaN
        values[AudioEngine.P_GATE_L] = Float.NaN
        values[AudioEngine.P_GATE_R] = Float.NaN
        values[AudioEngine.P_MONITOR] = Float.NaN
        srcMask = prefs.getInt("src_mask", 1) and 7

        val outer = LinearLayout(this)
        outer.orientation = LinearLayout.VERTICAL
        outer.setBackgroundColor(C_BG)

        // Bilah atas yang selalu terlihat: meter + START + REKAM + BYPASS, lalu tab.
        outer.addView(buildStrip(), LinearLayout.LayoutParams(MATCH, WRAP))
        soloBanner = TextView(this)
        soloBanner.setTextColor(Color.WHITE)
        soloBanner.setBackgroundColor(Color.rgb(200, 55, 40))
        soloBanner.textSize = 14f
        soloBanner.typeface = Typeface.DEFAULT_BOLD
        soloBanner.gravity = Gravity.CENTER
        soloBanner.setPadding(dp(10), dp(8), dp(10), dp(8))
        soloBanner.visibility = View.GONE
        soloBanner.setOnClickListener { setters[AudioEngine.rvId(AudioEngine.RV_SOLO)]?.invoke(0f) }
        outer.addView(soloBanner, LinearLayout.LayoutParams(MATCH, WRAP))
        outer.addView(buildTabBar(), LinearLayout.LayoutParams(MATCH, WRAP))
        outer.addView(buildStripSelector(), LinearLayout.LayoutParams(MATCH, WRAP))

        scroll = ScrollView(this)
        val content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.setPadding(dp(12), dp(10), dp(12), dp(28))
        scroll.addView(content)
        outer.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        setContentView(outer)

        val pages = listOf(
            buildSourcePage(), buildStripPage(), buildTonePage(), buildCompPage(),
            buildReverbPage(), buildMasterPage(), buildPresetPage(), buildGraphPage()
        )
        for (p in pages) {
            p.visibility = View.GONE
            content.addView(p, LinearLayout.LayoutParams(MATCH, WRAP))
            tabPages.add(p)
        }
        migrateOldPresets()
        refreshPresets()
        pushAll()
        updateStripButtons()
        ensureActiveStrip()
        selectTab(prefs.getInt("tab", 0).coerceIn(0, tabPages.size - 1))
        if (mbMigratedNote) {
            Toast.makeText(
                this, "v4.1: Compressor A dimatikan karena dulu tidak bekerja saat Multiband ON " +
                    "(bunyi tetap sama). Angka multiband disalin dari Compressor.", Toast.LENGTH_LONG
            ).show()
        }

        // Activity dibuat ulang sistem saat audio masih jalan di latar belakang: sambungkan lagi
        // tombol STOP, meter, dan pemantau volume ke mesin yang masih hidup.
        if (AudioEngine.isRunning) {
            CaptureService.listener = { msg ->
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                if (running && (activeMask and (activeMask - 1)) == 0) stopAudio()
            }
            OuterVolume.onChanged = { db -> setters[AudioEngine.P_M_OUTVOL]?.invoke(db) }
            onStarted(AudioEngine.activeMask)
        }
    }

    // ---------- Susunan layar ----------

    private fun buildStrip(): LinearLayout {
        val strip = LinearLayout(this)
        strip.orientation = LinearLayout.HORIZONTAL
        strip.gravity = Gravity.CENTER_VERTICAL
        strip.setBackgroundColor(C_STRIP)
        strip.setPadding(dp(10), dp(6), dp(10), dp(6))

        meterIn = MeterView(this, -60f, 0f, Color.rgb(60, 200, 120), -3f)
        meterGr = MeterView(this, 0f, 20f, Color.rgb(240, 160, 40))
        meterOut = MeterView(this, -60f, 0f, Color.rgb(60, 200, 120), -3f)

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val names = listOf("IN", "GR", "MST")
        val bars = listOf(meterIn, meterGr, meterOut)
        for (k in names.indices) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            val tv = TextView(this)
            tv.text = names[k]
            tv.textSize = 9f
            tv.setTextColor(Color.rgb(140, 150, 160))
            row.addView(tv, LinearLayout.LayoutParams(dp(26), WRAP))
            row.addView(bars[k], LinearLayout.LayoutParams(0, dp(7), 1f))
            col.addView(row, LinearLayout.LayoutParams(MATCH, dp(11)))
        }
        // v3.9: area meter = tombol tab Grafik (sentuh meter untuk membuka grafik).
        col.isClickable = true
        col.setPadding(dp(4), dp(3), dp(4), dp(3))
        col.setOnClickListener { selectTab(TAB_GRAF) }
        meterBox = col
        strip.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))

        startButton = smallButton("START", Color.rgb(30, 84, 58))
        startButton.setOnClickListener { if (running) stopAudio() else requestAndStart() }
        val lpStart = LinearLayout.LayoutParams(dp(58), dp(36))
        lpStart.leftMargin = dp(6)
        strip.addView(startButton, lpStart)

        recordButton = smallButton("● REK", Color.rgb(104, 36, 36))
        recordButton.setOnClickListener { toggleRecord() }
        val lpRec = LinearLayout.LayoutParams(dp(62), dp(36))
        lpRec.leftMargin = dp(6)
        strip.addView(recordButton, lpRec)

        val bypass = LedToggle(
            this, "BYP ON", "BYP OFF",
            Color.rgb(255, 150, 40), Color.rgb(255, 205, 130), Color.rgb(40, 20, 0)
        )
        bypass.textSize = 10f
        bypass.setPadding(dp(2), 0, dp(2), 0)
        bindToggle(bypass, AudioEngine.P_BYPASS, false)
        // v3.9: kolom BYPASS dibelah dua: BYP di atas, tombol tab Sumber di bawah.
        val side = LinearLayout(this)
        side.orientation = LinearLayout.VERTICAL
        side.addView(bypass, LinearLayout.LayoutParams(MATCH, dp(21)))
        val src = tabLabel("Sumber")
        src.textSize = 10.5f
        src.setPadding(0, 0, 0, 0)
        src.setOnClickListener { selectTab(TAB_SOURCE) }
        tabButtons[TAB_SOURCE] = src
        val lpSrc = LinearLayout.LayoutParams(MATCH, dp(21))
        lpSrc.topMargin = dp(3)
        side.addView(src, lpSrc)
        val lpSide = LinearLayout.LayoutParams(dp(66), WRAP)
        lpSide.leftMargin = dp(6)
        strip.addView(side, lpSide)
        return strip
    }

    private fun tabLabel(text: String): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = 10.5f
        t.gravity = Gravity.CENTER
        t.maxLines = 1
        t.setPadding(0, dp(8), 0, dp(8))
        return t
    }

    /**
     * v3.9: baris tab hanya berisi Tone, Komp, Reverb, Master, Preset. Sumber ada di bilah atas
     * (di bawah BYP), Grafik = sentuh area meter, Strip = tombol di depan A / B / C.
     */
    private fun buildTabBar(): LinearLayout {
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.setBackgroundColor(C_STRIP)
        bar.setPadding(dp(6), 0, dp(6), dp(6))
        val tabs = listOf(TAB_TONE to "Tone", TAB_COMP to "Komp", TAB_REVERB to "Reverb",
            TAB_MASTER to "Master", TAB_PRESET to "Preset")
        for ((idx, name) in tabs) {
            val t = tabLabel(name)
            t.setOnClickListener { selectTab(idx) }
            addPressGlow(t)
            val lp = LinearLayout.LayoutParams(0, WRAP, 1f)
            lp.leftMargin = dp(2)
            lp.rightMargin = dp(2)
            bar.addView(t, lp)
            tabButtons[idx] = t
        }
        return bar
    }

    /** Warna tombol tab. Sumber (hijau toska) dan Master (emas) diberi warna khusus. */
    private fun styleTab(idx: Int, t: TextView, sel: Boolean) {
        val bg = GradientDrawable()
        bg.cornerRadius = dp(8).toFloat()
        when (idx) {
            TAB_SOURCE -> {
                bg.setColor(if (sel) Color.rgb(24, 120, 104) else Color.rgb(16, 58, 52))
                bg.setStroke(dp(1), Color.rgb(60, 170, 150))
                t.setTextColor(if (sel) Color.WHITE else Color.rgb(140, 225, 205))
            }
            TAB_MASTER -> {
                bg.setColor(if (sel) Color.rgb(150, 100, 20) else Color.rgb(66, 46, 14))
                bg.setStroke(dp(1), Color.rgb(200, 150, 60))
                t.setTextColor(if (sel) Color.WHITE else Color.rgb(255, 205, 120))
            }
            else -> {
                bg.setColor(if (sel) Color.rgb(38, 66, 96) else Color.rgb(24, 30, 36))
                t.setTextColor(if (sel) Color.WHITE else Color.rgb(140, 150, 160))
            }
        }
        t.background = bg
    }

    private fun selectTab(i: Int) {
        for (k in tabPages.indices) {
            val sel = k == i
            tabPages[k].visibility = if (sel) View.VISIBLE else View.GONE
            tabButtons[k]?.let { styleTab(k, it, sel) }
        }
        // Area meter = tombol Grafik: diberi bingkai saat tab Grafik terbuka.
        meterBox?.let {
            val bg = GradientDrawable()
            bg.cornerRadius = dp(6).toFloat()
            if (i == TAB_GRAF) {
                bg.setColor(Color.rgb(20, 34, 48))
                bg.setStroke(dp(1), Color.rgb(64, 168, 255))
            } else {
                bg.setColor(Color.rgb(16, 20, 25))
                bg.setStroke(dp(1), Color.rgb(40, 50, 60))
            }
            it.background = bg
        }
        scroll.scrollTo(0, 0)
        prefs.edit().putInt("tab", i).apply()
        currentTab = i
        if (i == TAB_MASTER) refreshPhysVol()
        if (i == TAB_TONE) refreshEqPresets()
        if (i == TAB_GRAF) refreshPetaList()
        if (i == TAB_PRESET) {
            refreshSummary()
            refreshPresets(selectedFile()?.let { PresetStore.nameFromFile(it) })
            maybeAskPresetFolder()
        }
        updateSpectrumState()
    }

    private fun newPage(): LinearLayout {
        val page = LinearLayout(this)
        page.orientation = LinearLayout.VERTICAL
        return page
    }

    private fun buildSourcePage(): LinearLayout {
        val page = newPage()
        page.addView(
            label(
                "Pakai headphone atau audio interface. Mic HP + speaker HP = feedback.",
                12f, Color.rgb(240, 180, 80)
            )
        )

        val g1 = group(
            page, "Sumber & perangkat",
            "Suara internal: Android tidak bisa membisukan aplikasi sumber, jadi suara aslinya " +
                "tetap keluar normal. Agar tidak tumpang tindih dengan hasil olahan: matikan " +
                "\"Monitor output\" lalu REKAM, atau arahkan Output ke perangkat lain. " +
                "Aplikasi yang memblokir penangkapan (mis. Spotify, DRM) tidak bisa ditangkap.\n\n" +
                "Suara internal ROOT: butuh HP ter-root (izinkan akses su untuk DbxComp), atau " +
                "tanpa root lewat Shizuku (sakelar \"C lewat Shizuku\"). " +
                "Menangkap SEMUA aplikasi, dan suara asli biasanya dibisukan (hanya hasil olahan " +
                "yang terdengar). Pilih Output ke perangkat tertentu (speaker HP / kabel), " +
                "jangan Default. Hasil bergantung pada HP dan versi Android.\n\n" +
                "Mic HP + speaker HP di ruangan yang sama menyebabkan feedback (howling). " +
                "Bluetooth = latensi tinggi."
        )
        g1.addView(label("Sumber input (boleh lebih dari satu sekaligus)"))
        val srcDefs = listOf(
            Triple(AudioEngine.SRC_MIC, "A  Mic / line-in / USB",
                "Strip A. Memakai pilihan Input di bawah."),
            Triple(AudioEngine.SRC_INT, "B  Suara internal HP",
                "Strip B. Android 10+, lewat izin tangkap layar/suara. Aplikasi yang memblokir " +
                    "penangkapan (mis. Spotify, DRM) tidak masuk."),
            Triple(AudioEngine.SRC_ROOT, "C  Suara internal ROOT / Shizuku",
                "Strip C. Butuh HP ter-root, atau Shizuku (lihat sakelar \"C lewat Shizuku\"). " +
                    "Menangkap semua aplikasi. Biasanya suara asli dibisukan sehingga hanya hasil " +
                    "olahan yang terdengar.")
        )
        for ((bit, title, info) in srcDefs) {
            val t = LedToggle(this)
            t.checked = (srcMask and bit) != 0
            t.onChange = { on ->
                srcMask = if (on) srcMask or bit else srcMask and bit.inv()
                prefs.edit().putInt("src_mask", srcMask).apply()
                applySourceUi()
                updateStripButtons()
                ensureActiveStrip()
            }
            addToggleRow(g1, title, t, info)
            srcToggles.add(t)
        }
        shizukuToggle = LedToggle(this)
        shizukuToggle.checked = prefs.getBoolean("c_shizuku", false)
        shizukuToggle.onChange = { on ->
            prefs.edit().putBoolean("c_shizuku", on).apply()
            if (on) checkShizuku(askPermission = true)
        }
        addToggleRow(
            g1, "C lewat Shizuku (tanpa root)", shizukuToggle,
            "ON: perekam C dijalankan lewat Shizuku (hak shell, setara ADB), bukan su. Syarat: " +
                "aplikasi Shizuku terpasang dan sudah dinyalakan (Start lewat Wireless debugging, " +
                "perlu tersambung Wi-Fi; ulangi setiap HP restart), lalu izinkan DbxComp di dialog " +
                "Shizuku. Berlaku saat START. Belum tentu diizinkan di semua HP; bila ditolak, " +
                "pesan error-nya ditampilkan. OFF: cara root (su) seperti sebelumnya."
        )
        g1.addView(
            label(
                "B dan C menangkap suara yang sama, jadi kalau dinyalakan bersamaan akan terdengar " +
                    "dobel. Bisukan salah satunya dengan tombol MUTE di tab Strip.",
                12f, Color.rgb(240, 180, 80)
            )
        )

        compToggle = LedToggle(this)
        compToggle.checked = prefs.getBoolean("vol_comp", true)
        compToggle.onChange = { on ->
            prefs.edit().putBoolean("vol_comp", on).apply()
            updateVolumeComp()
        }
        addToggleRow(
            g1, "Kunci level dari volume sistem (B dan C)", compToggle,
            "Saat tombol volume sistem berubah, penguatan masuk strip B dan C disesuaikan " +
                "otomatis (maks +30 dB) agar olahan dalam dan meter tetap stabil. Perkiraan " +
                "dari kurva volume HP; matikan kalau suara malah makin keras saat volume " +
                "diturunkan. Strip A (mic) tidak terpengaruh."
        )

        isolationToggle = LedToggle(this)
        isolationToggle.checked = prefs.getBoolean("isolate_internal", true)
        isolationToggle.onChange = { on ->
            prefs.edit().putBoolean("isolate_internal", on).apply()
        }
        addToggleRow(
            g1, "Isolasi suara asli (non-root, eksperimental)", isolationToggle,
            "Bila B internal HP aktif, output DbxComp memakai jalur komunikasi dan sementara " +
                "membisukan STREAM_MUSIC agar YouTube tidak terdengar dua kali. Volume media " +
                "dipulihkan saat STOP. Hanya berlaku untuk B; ROOT tidak memakai mode ini."
        )
        g1.addView(label("Pintu keluar mic saat isolasi (berlaku saat START)"))
        laneSpinner = Spinner(this)
        styleSpinner(laneSpinner)
        laneSpinner.adapter = spinnerAdapter(AudioEngine.MIC_LANES)
        laneSpinner.setSelection(prefs.getInt("mic_lane", 1).coerceIn(0, AudioEngine.MIC_LANES.size - 1))
        laneSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) {
                prefs.edit().putInt("mic_lane", pos).apply()
            }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        }
        g1.addView(laneSpinner)
        g1.addView(label(
            "Jalur telepon (isolasi) lambat. Mic diberi pintu keluar sendiri yang cepat dan " +
                "bertemu B di mixer HP. Keras mic di telinga ikut volume jalur yang dipilih " +
                "(atur sekali lewat panel volume HP). Rekaman tetap utuh: mic + B dijahit " +
                "otomatis sesuai yang terdengar.", 11f
        ))

        inDevices = deviceList(true)
        outDevices = deviceList(false)
        g1.addView(label("Input (untuk A)"))
        buildDeviceToggles(g1, inDevices, inToggles, "in_sel", false)
        g1.addView(label(
            "Android hanya mengizinkan satu mic aktif untuk aplikasi ini pada satu waktu, " +
                "jadi menyalakan input baru otomatis mematikan yang lama. Satu input selalu menyala.", 11f
        ))
        g1.addView(label("Output (boleh lebih dari satu)"))
        buildDeviceToggles(g1, outDevices, outToggles, "out_sel", true)
        g1.addView(label(
            "Output pertama adalah jalur utama (rekaman dan semua pengukuran mengikuti jalur ini). " +
                "Output lain mendapat salinan hasil akhir yang sama lewat stream terpisah; jam " +
                "tiap perangkat berbeda, jadi salinan bisa terlambat sedikit dan beda latensi " +
                "(Bluetooth paling telat). Dengan Rekam terpisah atau jalur mic sendiri, " +
                "salinan hanya membawa jalur utama. Berlaku saat START.", 11f
        ))

        // Input stereo asli (2 channel). Berlaku saat START.
        stereoToggle = LedToggle(this)
        stereoToggle.checked = prefs.getBoolean("stereo_in", false)
        stereoToggle.onChange = { c -> prefs.edit().putBoolean("stereo_in", c).apply() }
        addToggleRow(g1, "Input stereo (2 channel)", stereoToggle, CHANNEL_HINT)
        channelText = label(INPUT_IDLE, 12f)
        g1.addView(channelText)

        applySourceUi()

        val g2 = group(page, "Kanal & monitor (L/R dan Link: strip terpilih)")
        addToggle(
            g2, "Monitor output", AudioEngine.P_MONITOR, true,
            "Dengar hasil olahan di output. Matikan untuk hanya merekam."
        )
        val lr = LinearLayout(this)
        lr.orientation = LinearLayout.HORIZONTAL
        g2.addView(lr, LinearLayout.LayoutParams(MATCH, WRAP))
        addToggle(lr, "L aktif", AudioEngine.P_GATE_L, true)
        addToggle(lr, "R aktif", AudioEngine.P_GATE_R, true)
        addToggle(
            g2, "Link L/R", AudioEngine.P_LINK, true,
            "Gain reduction sama di kiri dan kanan, jadi gambar stereo tidak bergeser saat " +
                "salah satu sisi lebih keras."
        )

        val g4 = group(page, "Rekam")
        abToggle = LedToggle(this)
        addToggleRow(
            g4, "Rekam A/B", abToggle,
            "Kiri = asli, kanan = hasil. Untuk dibuka di editor, bukan didengar di headphone. " +
                "Hanya untuk input mono; switch L/R diabaikan."
        )
        splitRecToggle = LedToggle(this)
        splitRecToggle.checked = prefs.getBoolean("rec_split", false)
        splitRecToggle.onChange = { on ->
            prefs.edit().putBoolean("rec_split", on).apply()
            AudioEngine.nativeSetDualMaster(on)
        }
        AudioEngine.nativeSetDualMaster(splitRecToggle.checked)
        addToggleRow(
            g4, "Rekam terpisah (vokal + musik)", splitRecToggle,
            "Satu tekan REK = dua file sekaligus, mulai dan berhenti di sampel yang sama:\n" +
                "• …_vokal.wav = mic setelah seluruh olahan strip A dan master jalur mic\n" +
                "• …_musik.wav = suara internal setelah strip B/C dan master utama\n" +
                "Kalau keduanya dijajarkan di editor, hasilnya sama dengan rekaman campuran biasa.\n\n" +
                "Berlaku saat Mic + suara internal (B atau C) sama-sama ON. Selain itu rekaman " +
                "tetap satu file seperti biasa. Saat merekam, tombol REK menampilkan \"· 2\".\n\n" +
                "Catatan: saat sakelar ini ON, vokal dan musik masing-masing lewat master " +
                "sendiri (setelan master sama), lalu dijumlah di keluaran. Untuk A + B dengan " +
                "jalur mic sendiri memang sudah begitu. Untuk A + C (atau jalur mic = gabung), " +
                "limiter master jadi bekerja terpisah untuk vokal dan musik, jadi bunyinya bisa " +
                "sedikit beda dibanding sakelar OFF. Sakelar terkunci selama merekam."
        )
        g4.addView(label("Rekam terpisah: saat Mic + Internal (B atau C) ON.", 11f))
        statusText = label(
            "WAV: Music/DbxComp. Info pendamping: Documents/DbxComp/Rekaman.", 12f
        )
        g4.addView(statusText)
        return page
    }

    private fun redToggle(): LedToggle = LedToggle(
        this, "MUTE", "OFF", Color.rgb(220, 60, 50), Color.rgb(255, 150, 140), Color.WHITE
    )

    private fun buildStripPage(): LinearLayout {
        val page = newPage()
        val g1 = group(
            page, "Input strip",
            "Semua kontrol di tab Strip, Tone, Komp, dan Reverb berlaku untuk strip yang dipilih " +
                "di bilah A / B / C. Tiap strip punya setelan sendiri-sendiri dan baru bertemu di Master."
        )
        val mute = redToggle()
        bindToggle(mute, AudioEngine.P_MUTE, false)
        val inner = mute.onChange
        mute.onChange = { on ->
            inner?.invoke(on)
            saveCurrentToStrip()
            updateStripButtons()
        }
        addToggleRow(g1, "Mute input strip", mute, "Membisukan input strip ini (reverb yang sedang menggema ikut habis).")
        addSlider(
            g1, "Input gain", AudioEngine.P_IN_GAIN, -60f, 48f, 0f, false, "dB", 1,
            "Mic/line-in: naikkan sampai puncak suara bicara sekitar -12 sampai -6 dBFS (meter IN). " +
                "Suara internal HP sudah keras dari sananya: biarkan di sekitar -6 dB dan jangan " +
                "dinaikkan sampai meter IN merah. Ujung bawah fader = senyap sungguhan.",
            minIsOff = true
        )

        val g = group(
            page, "Gate & high-pass (anti-feedback)",
            "High-pass memotong dengung dan bunyi pegangan, noise gate menutup saat tidak ada " +
                "suara. Paling berguna untuk mic."
        )
        addToggle(g, "Mode dinamis (high-pass + gate)", AudioEngine.P_MIC_DYN, false)
        addSlider(g, "High-pass", AudioEngine.P_HPF_FREQ, 40f, 300f, 100f, true, "Hz", 0)
        addSlider(
            g, "Gate threshold", AudioEngine.P_GATE_THRESH, -80f, -20f, -55f, false, "dBFS", 0,
            "Atur sedikit di atas desis saat diam. Terlalu tinggi akan memotong ujung kata."
        )
        addSlider(g, "Gate release", AudioEngine.P_GATE_REL, 20f, 1000f, 200f, true, "ms", 0)
        return page
    }

    private fun buildTonePage(): LinearLayout {
        val page = newPage()
        val g = group(
            page, "Tone control",
            "EQ 3 band untuk strip terpilih, dipasang sebelum compressor: Bass (shelf 120 Hz), " +
                "Mid (1 kHz), Treble (shelf 6 kHz). Rentang -12 sampai +12 dB."
        )
        addToggle(g, "Tone aktif", AudioEngine.P_TONE_ON, false)
        addSlider(g, "Bass", AudioEngine.P_BASS, -12f, 12f, 0f, false, "dB", 1)
        addSlider(g, "Mid", AudioEngine.P_MID, -12f, 12f, 0f, false, "dB", 1)
        addSlider(g, "Treble", AudioEngine.P_TREBLE, -12f, 12f, 0f, false, "dB", 1)

        // EQ 15 pita (v4.3; sebelumnya 12 pita): satu kotak per strip (A, B, C), tampil sesuai strip terpilih.
        val eqTitles = listOf("EQ vokal 15 pita (A Mic)", "EQ 15 pita (B Internal)", "EQ 15 pita (C ROOT)")
        val eqInfo = "EQ 15 pita, 20 Hz sampai 20 kHz, untuk strip ini saja; 1 kHz tepat di tengah " +
            "(7 pita di bawah, 7 di atas). Dipasang di akhir strip, " +
            "tepat sebelum Limiter strip (tab Komp), lalu ke Master; jadi ikut terekam dan ikut ke " +
            "keluaran global, dan angkatannya dijaga limiter. 20 Hz dan 20 kHz berupa shelf (mengangkat/" +
            "menurunkan semua di bawah/di atasnya); pita lain peaking (di bawah 160 Hz berjarak satu " +
            "oktaf, 250 Hz sampai 10 kHz berjarak 2/3 oktaf). Rentang -12 sampai +12 dB. " +
            "Mati saat BYP aktif. Setelan EQ 12 pita lama dipindah ke pita terdekat (315 Hz ke 250 Hz, " +
            "1,25 kHz ke 1 kHz, 5 kHz ke 4 kHz); pita 400 Hz, 1,6 kHz, dan 6,3 kHz mulai dari 0 dB."
        val bandNames = AudioEngine.SEQ_NAMES.toList()
        for (st in 0 until AudioEngine.STRIPS) {
            val gq = group(page, eqTitles[st], eqInfo)
            addToggle(gq, "EQ aktif", AudioEngine.seqId(st, 0), false)
            for (b in bandNames.indices) {
                addSlider(gq, bandNames[b], AudioEngine.seqId(st, b + 1), -12f, 12f, 0f, false, "dB", 1)
            }
            gq.visibility = if (curStrip == st) View.VISIBLE else View.GONE
            eqBoxes.add(gq)
        }
        buildEqPresetGroup(page)
        return page
    }

    private fun buildMasterPage(): LinearLayout {
        val page = newPage()
        val g = group(
            page, "Master",
            "Semua strip aktif dijumlahkan di sini, lalu melewati gain master dan limiter " +
                "lookahead (gain sudah turun sebelum puncak tiba, jadi tidak pecah). " +
                "Meter MST di bilah atas menunjukkan level akhir."
        )
        val mute = redToggle()
        bindToggle(mute, AudioEngine.P_M_MUTE, false)
        addToggleRow(g, "Mute master", mute)
        addSlider(
            g, "Master gain", AudioEngine.P_M_GAIN, -60f, 12f, 0f, false, "dB", 1,
            "Ujung bawah fader = senyap sungguhan.", minIsOff = true
        )
        addToggle(g, "Limiter master aktif", AudioEngine.P_M_LIM_ON, true)
        addSlider(g, "Ceiling master", AudioEngine.P_M_CEIL, -12f, 0f, -1f, false, "dBFS", 1)

        val gv = group(
            page, "Volume luar",
            "Level yang didengar saja, diterapkan SETELAH titik rekam: tidak mengubah olahan " +
                "dalam, meter, atau hasil rekam. Tombol volume fisik HP mengatur slider ini " +
                "selama START aktif (volume sistem tidak berubah). Ujung bawah = senyap."
        )
        addSlider(
            gv, "Volume luar", AudioEngine.P_M_OUTVOL, -60f, 0f, 0f, false, "dB", 1,
            null, minIsOff = true
        )

        addEqGroup(
            page, 0, "EQ pre-master",
            "Dipasang pada jumlah semua strip, sebelum gain master dan limiter."
        )
        addEqGroup(
            page, 1, "EQ pre-limiter",
            "Dipasang setelah gain master, tepat sebelum limiter. Menaikkan pita di sini " +
                "akan ditahan oleh limiter, jadi aman dari pecah."
        )
        addEqGroup(
            page, 2, "EQ keluaran (hanya untuk telinga)",
            "Dipasang SETELAH titik rekam: tidak ikut terekam dan tidak memengaruhi olahan " +
                "dalam; murni mempermanis suara luar. Pengaman lembut di output mencegah " +
                "pecah, tetapi sebaiknya pakai untuk memotong atau menaikkan secukupnya."
        )
        buildPhysVolGroup(page)
        buildSubMasterGroup(page)
        return page
    }

    // ---------- v4.5: Sub master (master -> mic virtual) ----------

    private var subToggle: LedToggle? = null
    private var subStatus: TextView? = null

    private fun buildSubMasterGroup(page: LinearLayout) {
        val g = group(
            page, "Sub master (mic virtual)",
            "Mengirim keluaran master (titik rekam: sesudah limiter, sebelum EQ keluaran dan " +
                "volume luar) ke mic virtual, supaya TikTok Live dan aplikasi lain yang memakai mic " +
                "menerima hasil olahan DbxComp. Butuh Shizuku berjalan dengan backend Root Magisk " +
                "(UID 0) dan izin untuk DbxComp. Mic DbxComp sendiri dikecualikan, jadi tidak " +
                "terjadi feedback. Keluaran monitor/headset tetap milik DbxComp. Selalu OFF saat " +
                "aplikasi dibuka; berhenti sendiri saat STOP."
        )
        g.addView(label("Aplikasi siar (eksklusif Sub master & jalur interaksi)", 12f))
        val appSpinner = Spinner(this)
        styleSpinner(appSpinner)
        val pm = packageManager
        val populer = listOf("com.ss.android.ugc.trill", "com.zhiliaoapp.musically", "com.instagram.android", "sg.bigo.live", "com.shopee.id", "com.google.android.youtube")
        val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { it.uid > 10000 && it.packageName != packageName && pm.getLaunchIntentForPackage(it.packageName) != null }
            .sortedWith(compareBy({ val i = populer.indexOf(it.packageName); if (i >= 0) i else 999 }, { pm.getApplicationLabel(it).toString().lowercase(Locale.US) }))
        val appNames = listOf("Semua aplikasi (mode v4.5)") + apps.map { "${pm.getApplicationLabel(it)} (${it.packageName})" }
        appSpinner.adapter = spinnerAdapter(appNames)
        val savedPkg = prefs.getString("broadcast_pkg", "") ?: ""
        val savedIdx = if (savedPkg.isEmpty()) 0 else (apps.indexOfFirst { it.packageName == savedPkg } + 1).coerceAtLeast(0)
        appSpinner.setSelection(savedIdx)
        fun updateTargetUid(pos: Int) {
            val info = if (pos > 0) apps.getOrNull(pos - 1) else null
            prefs.edit().putString("broadcast_pkg", info?.packageName ?: "").apply()
            SubMasterClient.targetUid = info?.uid ?: -1
        }
        updateTargetUid(savedIdx)
        appSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = updateTargetUid(pos)
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        g.addView(appSpinner, LinearLayout.LayoutParams(MATCH, WRAP))

        val tg = LedToggle(this)
        subToggle = tg
        tg.checked = SubMasterClient.aktif
        tg.isEnabled = true
        tg.onChange = { on ->
            appSpinner.isEnabled = !on
            if (on) {
                SubMasterClient.start(this)
            } else {
                SubMasterClient.stop()
            }
        }
        addToggleRow(g, "Sub master ON", tg)
        val pillTg = LedToggle(this)
        pillTg.checked = FloatingPillService.isEnabled(this) && FloatingPillService.canDraw(this)
        pillTg.onChange = { on ->
            if (on && !FloatingPillService.canDraw(this)) {
                pillTg.checked = false
                FloatingPillService.setEnabled(this, true)
                Toast.makeText(
                    this,
                    "Izinkan \"Tampilkan di atas aplikasi lain\" untuk DbxComp lalu nyalakan lagi",
                    Toast.LENGTH_LONG
                ).show()
                try {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            android.net.Uri.parse("package:$packageName")
                        )
                    )
                } catch (_: Exception) {
                }
            } else {
                FloatingPillService.setEnabled(this, on)
            }
        }
        addToggleRow(
            g, "Utusan layar depan (pil mini)", pillTg,
            "Menampilkan pil kecil (● DBX LIVE) di sudut layar saat Sub master ON dan DbxComp " +
                "ditinggalkan ke aplikasi siar (TikTok Live). Memberi DbxComp status layar depan " +
                "resmi agar Android tidak membungkam akses mic fisik, tanpa menguras baterai. " +
                "Ketuk pil = Mute/Unmute Mic cepat; tahan pil = kembali ke DbxComp."
        )
        addSlider(
            g, "Volume Sub master", AudioEngine.P_SUB_VOL, -60f, 6f, 0f, false, "dB", 1,
            "Level yang masuk ke mic virtual saja; olahan dalam, meter, dan rekaman tidak berubah. " +
                "Ujung bawah = senyap.", minIsOff = true
        )
        addSlider(
            g, "Volume interaksi (direct monitor)", AudioEngine.P_INTER_VOL, -60f, 6f, 0f, false, "dB", 1,
            "Suara dari aplikasi siar (tamu live / notifikasi) langsung ke telinga monitor tanpa efek " +
                "dan tidak pernah bocor kembali ke Sub master maupun rekaman. Ujung bawah = senyap.", minIsOff = true
        )
        val st = TextView(this)
        st.textSize = 12f
        st.setTextColor(Color.rgb(139, 149, 167))
        st.setPadding(0, dp(6), 0, 0)
        st.text = "Status: " + SubMasterClient.pesan
        subStatus = st
        g.addView(st)
        SubMasterClient.onStatus = { msg ->
            st.text = "Status: $msg"
            // Gagal atau berhenti dari sisi lain: tombol ikut OFF (tanpa memicu stop lagi).
            if (!SubMasterClient.aktif && tg.checked) tg.checked = false
        }
    }

    // ---------- v4.2: fader volume fisik ----------

    private var physSeek: SeekBar? = null
    private var physText: TextView? = null
    private var physDragging = false
    private var physUpdating = false

    /** Volume sistem yang digerakkan tombol fisik HP: saat isolasi aktif = volume panggilan, selain itu = media. */
    private fun physStream(): Int =
        if (AudioIsolation.active) AudioManager.STREAM_VOICE_CALL else AudioManager.STREAM_MUSIC

    private fun physMin(am: AudioManager, stream: Int): Int =
        if (Build.VERSION.SDK_INT >= 28) am.getStreamMinVolume(stream)
        else if (stream == AudioManager.STREAM_VOICE_CALL) 1 else 0

    private fun buildPhysVolGroup(page: LinearLayout) {
        val g = group(
            page, "Volume fisik (tombol HP)",
            "Menggeser fungsi tombol volume fisik saja, sama seperti menekan tombol itu di luar " +
                "aplikasi. BEDA dengan Volume luar di atas (itu level di dalam mesin). Saat START " +
                "dengan Isolasi ON, suara keluar lewat jalur komunikasi, jadi yang digerakkan adalah " +
                "volume panggilan; kalau tidak, volume media. Langkahnya bulat (jumlah langkah " +
                "ditentukan Android), nama jalur dan nomor langkah tertulis di bawah. Berguna untuk " +
                "menyamakan titik level START dan STOP: catat nomor langkahnya."
        )
        val txt = TextView(this)
        txt.setTextColor(Color.WHITE)
        txt.textSize = 14f
        txt.setPadding(0, dp(6), 0, dp(2))
        g.addView(txt, LinearLayout.LayoutParams(MATCH, WRAP))
        val sb = SeekBar(this)
        sb.setPadding(dp(14), dp(10), dp(14), dp(10))
        g.addView(sb, LinearLayout.LayoutParams(MATCH, dp(48)))
        physSeek = sb
        physText = txt
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (physUpdating || !fromUser) return
                try {
                    val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val st = physStream()
                    am.setStreamVolume(st, physMin(am, st) + progress, 0)
                } catch (e: Exception) {
                    Log.w("DbxComp", "Volume fisik gagal diubah", e)
                }
                refreshPhysVol()
            }

            override fun onStartTrackingTouch(bar: SeekBar) { physDragging = true }
            override fun onStopTrackingTouch(bar: SeekBar) { physDragging = false; refreshPhysVol() }
        })
        refreshPhysVol()
    }

    /** Samakan fader dengan volume sistem sekarang (juga bila tombol fisik ditekan di luar aplikasi). */
    private fun refreshPhysVol() {
        val sb = physSeek ?: return
        val tv = physText ?: return
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val st = physStream()
            val mn = physMin(am, st)
            val mx = am.getStreamMaxVolume(st)
            val cur = am.getStreamVolume(st).coerceIn(mn, mx)
            if (!physDragging) {
                physUpdating = true
                sb.max = (mx - mn).coerceAtLeast(1)
                sb.progress = cur - mn
                physUpdating = false
            }
            var db = ""
            if (Build.VERSION.SDK_INT >= 28) {
                val dev = checkedDevices(outDevices, outToggles).firstOrNull { it != null }?.type
                    ?: AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                val d = am.getStreamVolumeDb(st, cur, dev)
                val d0 = am.getStreamVolumeDb(st, mx, dev)
                if (!d.isNaN() && !d0.isNaN()) db = "  (" + String.format(Locale.US, "%.1f", d - d0) + " dB dari penuh)"
            }
            val name = if (st == AudioManager.STREAM_VOICE_CALL) "volume panggilan" else "volume media"
            tv.text = "Langkah " + cur + " dari " + mx + " · " + name + db
        } catch (e: Exception) {
            tv.text = "Volume fisik tidak terbaca"
        }
    }

    private fun addEqGroup(page: LinearLayout, k: Int, title: String, info: String) {
        val g = group(page, title, info)
        addToggle(g, "EQ aktif", AudioEngine.eqId(k, 0), false)
        val bands = listOf("80 Hz (shelf rendah)", "250 Hz", "1 kHz", "4 kHz", "10 kHz (shelf tinggi)")
        for (b in bands.indices) {
            addSlider(g, bands[b], AudioEngine.eqId(k, b + 1), -12f, 12f, 0f, false, "dB", 1)
        }
    }

    private fun buildCompPage(): LinearLayout {
        val page = newPage()
        // v4.3: Skala dan Multiband + Auto ada untuk strip A, B, dan C (setelan sendiri per strip);
        // satu kotak per strip, yang tampil mengikuti strip terpilih (seperti kotak EQ).
        val scaleTitles = listOf("Skala vokal (ala dbx, A Mic)", "Skala (B Internal)", "Skala (C ROOT)")
        for (st in 0 until AudioEngine.STRIPS) buildScaleBox(page, st, scaleTitles[st])

        val g1 = group(
            page, "Compressor",
            "Tombol BYP di bilah atas mematikan semua efek sekaligus: high-pass, gate, " +
                "compressor, reverb, dan limiter. Compressor aktif = tombol ON/OFF per strip, tidak " +
                "terikat Skala. Fader di kotak ini HANYA untuk compressor ini.\n\n" +
                "v4.1: bila Multiband strip ini aktif, suara melewati compressor ini DULU lalu multiband " +
                "(berurutan). Compressor OFF + Multiband ON = multiband saja; Compressor ON + Multiband " +
                "ON = keduanya bekerja (atur Ratio lebih lembut supaya tidak tertekan dua kali terlalu dalam)."
        )
        compBox = g1
        compOnToggle = LedToggle(this)
        compOnToggle.checked = values[AudioEngine.conId(curStrip)].let { it.isNaN() || it > 0.5f }
        compOnToggle.onChange = { on -> setCompOn(curStrip, on) }
        for (st in 0 until AudioEngine.STRIPS) {
            val id = AudioEngine.conId(st)
            setters[id] = { v -> setCompOn(st, v > 0.5f) }
            if (values[id].isNaN()) values[id] = 1f
            AudioEngine.setParam(0, id, values[id])
        }
        addToggleRow(
            g1, "Compressor aktif", compOnToggle,
            "OFF = compressor dBFS strip ini lurus (tidak menekan, tanpa makeup), perpindahan " +
                "dihaluskan. Setelan slider tetap tersimpan."
        )
        addSlider(g1, "Threshold", AudioEngine.P_THRESH, -60f, 0f, -20f, false, "dB", 1)
        addSlider(g1, "Ratio", AudioEngine.P_RATIO, 1f, 20f, 4f, false, ": 1", 1)
        addSlider(g1, "Attack", AudioEngine.P_ATTACK, 0.1f, 100f, 10f, true, "ms", 1)
        addSlider(g1, "Release", AudioEngine.P_RELEASE, 10f, 2000f, 200f, true, "ms", 0)
        addSlider(g1, "Knee (0 = hard)", AudioEngine.P_KNEE, 0f, 24f, 6f, false, "dB", 1)
        addSlider(g1, "Makeup gain", AudioEngine.P_MAKEUP, 0f, 24f, 0f, false, "dB", 1)

        val mbTitles = listOf(
            "Multiband + Auto (vokal nyanyi, A Mic)", "Multiband + Auto (B Internal)", "Multiband + Auto (C ROOT)"
        )
        for (st in 0 until AudioEngine.STRIPS) buildMbBox(page, st, mbTitles[st])

        val g2 = group(
            page, "Limiter",
            "Penjaga terakhir strip ini. EQ 15 pita strip ini ada tepat sebelum limiter ini, " +
                "jadi angkatan EQ juga dijaga ceiling. Meter GR = redaman Skala + compressor/" +
                "multiband + limiter."
        )
        addToggle(g2, "Limiter aktif", AudioEngine.P_LIM_ON, true)
        addSlider(g2, "Ceiling", AudioEngine.P_CEIL, -12f, 0f, -1f, false, "dBFS", 1)
        addSlider(
            g2, "Fader keluaran strip", AudioEngine.P_OUT_GAIN, -60f, 12f, 0f, false, "dB", 1,
            "Level strip ini sebelum masuk Master. Ujung bawah fader = senyap sungguhan.",
            minIsOff = true
        )
        return page
    }

    /** v4.3: kotak Skala strip [st] (A, B, atau C), setelan sendiri; tampil bila strip itu terpilih. */
    private fun buildScaleBox(page: LinearLayout, st: Int, title: String) {
        val gs = group(
            page, title,
            "Urutan kotak di tab ini = urutan suara di mesin: Skala -> Compressor -> Multiband -> " +
                "Limiter. Skala merapatkan seluruh dinamika dari titik poros, tanpa threshold: bisikan " +
                "naik, teriakan turun, bentuk frasa tetap utuh. Skala, Compressor, dan Multiband masing-" +
                "masing punya tombol ON/OFF dan fader sendiri; yang OFF dilewati. " +
                "Limiter tetap jadi pengaman terakhir. Meter IN di atas membaca suara yang masuk ke Skala, " +
                "jadi bisa dipakai sebagai patokan Titik poros. Sejak v4.3 Skala ada di strip A, B, dan C " +
                "dengan setelan masing-masing; tiap strip ditunda sekitar 6 ms supaya skala bisa membaca " +
                "sedikit ke depan. Mati saat BYP aktif."
        )
        addToggle(
            gs, "Skala aktif", AudioEngine.skIdS(st, AudioEngine.SK_ON), false,
            "Bandingkan ON/OFF sambil bernyanyi atau memutar musik; perpindahan dihaluskan, tanpa klik."
        )
        val live = TextView(this)
        live.setTextColor(C_TEXT)
        live.textSize = 13f
        live.setPadding(0, dp(4), 0, 0)
        live.text = "Kerja skala: -"
        gs.addView(live, LinearLayout.LayoutParams(MATCH, WRAP))
        scaleLiveTexts[st] = live
        addSlider(
            gs, "Skala", AudioEngine.skIdS(st, AudioEngine.SK_RATIO),
            1f, 4f, 2.7f, false, ": 1", 2,
            "2:1 artinya jarak 40 dB antara bisikan dan teriakan menjadi 20 dB. 1:1 = tidak diubah."
        )
        addSlider(
            gs, "Titik poros", AudioEngine.skIdS(st, AudioEngine.SK_PIVOT),
            -50f, -3f, -6f, false, "dBFS", 1,
            "Level yang diam. Di bawahnya suara naik, di atasnya turun. Makin tinggi poros, makin " +
                "keras suara keluar secara keseluruhan."
        )
        addSlider(
            gs, "Kehalusan pembaca", AudioEngine.skIdS(st, AudioEngine.SK_SMOOTH),
            5f, 300f, 60f, true, "ms", 0,
            "Kecil: skala ikut tiap huruf (bisa menumpulkan bright). Besar: ikut frasa, lebih alami."
        )
        addSlider(
            gs, "Lantai", AudioEngine.skIdS(st, AudioEngine.SK_FLOOR),
            -80f, -30f, -75f, false, "dBFS", 0,
            "Di bawah level ini suara tidak diangkat lagi. Naikkan kalau jeda antar frasa mendesis."
        )
        addSlider(
            gs, "Batas angkatan", AudioEngine.skIdS(st, AudioEngine.SK_MAXBOOST),
            0f, 40f, 18f, false, "dB", 0,
            "Pengaman feedback: suara pelan tidak diangkat lebih dari ini. Naikkan pelan-pelan " +
                "hanya kalau speaker dan mic aman dari dengung."
        )
        scaleBoxes[st] = gs
        gs.visibility = if (curStrip == st) View.VISIBLE else View.GONE
    }

    /** v4.3: kotak Multiband + Auto strip [st] (A, B, atau C), setelan sendiri; tampil bila strip itu terpilih. */
    private fun buildMbBox(page: LinearLayout, st: Int, title: String) {
        val gm = group(
            page, title,
            "v4.1: Multiband bekerja SETELAH Compressor di atas (berurutan, seperti dua alat di rak). " +
                "Compressor ON + Multiband ON = keduanya bekerja. Kotak ini punya fader sendiri; " +
                "tidak ada lagi fader yang dipinjam dari kotak Compressor. Sejak v4.3 kotak ini ada untuk " +
                "strip A, B, dan C dengan setelan masing-masing (B dan C memproses kiri dan kanan " +
                "sendiri-sendiri, tanpa saling mengikat).\n\n" +
                "Compressor 3 pita: rendah (di bawah Crossover rendah), tengah, dan tinggi (di atas " +
                "Crossover tinggi, bertindak seperti de-esser). Ratio, Attack, Release, dan Knee kotak " +
                "ini dipakai apa adanya untuk pita tengah; pita rendah lebih lembut dan lambat (ratio " +
                "0,6x minimal 1,5, attack 2x, release 1,5x), pita tinggi lebih tegas dan cepat (ratio " +
                "1,5x maksimal 20, attack 0,3x, release 0,4x). Makeup = trim manual setelah ketiga pita " +
                "dijumlah. Mati saat BYP aktif. Tidak terikat Skala.\n\n" +
                "Tulisan kuning di bawah judul = fader mana yang sedang bekerja. Fader yang redup sedang " +
                "tidak dipakai (tetap tampil, bisa digeser, dan tersimpan). Tulisan di bawahnya = hasil kerja " +
                "Auto saat ini (threshold tiap pita dan makeup otomatis)."
        )
        val mbSt = TextView(this)
        mbSt.textSize = 12.5f
        mbSt.typeface = Typeface.DEFAULT_BOLD
        mbSt.setTextColor(Color.rgb(240, 190, 70))
        mbSt.setPadding(0, dp(4), 0, dp(4))
        gm.addView(mbSt, 1, LinearLayout.LayoutParams(MATCH, WRAP))
        mbStatuses[st] = mbSt
        val mbLive = TextView(this)
        mbLive.textSize = 12.5f
        mbLive.setTextColor(C_TEXT)
        mbLive.setPadding(0, 0, 0, dp(4))
        mbLive.text = "Hasil kerja: -"
        gm.addView(mbLive, 2, LinearLayout.LayoutParams(MATCH, WRAP))
        mbLiveTexts[st] = mbLive

        val idMode = AudioEngine.acIdS(st, AudioEngine.AC_MODE)
        val tgMode = LedToggle(this)
        bindToggle(tgMode, idMode, false)
        hookMb(tgMode, idMode, st)
        addToggleRow(
            gm, "Multiband aktif", tgMode,
            "ON = multiband bekerja setelah Compressor. OFF = dilewati: semua fader di kotak ini " +
                "tidak dipakai. Perpindahan dihaluskan 15 ms, bisa dibandingkan langsung sambil bernyanyi."
        )
        val idAuto = AudioEngine.acIdS(st, AudioEngine.AC_AUTO)
        mbCommonViews[st].clear()
        mbAutoViews[st].clear()
        mbThreshViews[st].clear()
        mbCommonViews[st] += viewsAdded(gm) {
            val tgAuto = LedToggle(this)
            bindToggle(tgAuto, idAuto, true)
            hookMb(tgAuto, idAuto, st)
            addToggleRow(
                gm, "Auto (threshold + makeup otomatis)", tgAuto,
                "Hanya bekerja bila Multiband aktif.\nON: threshold tiap pita mengikuti level rata-rata " +
                    "suara, jadi tidak perlu diubah saat jarak mic atau kerasnya suara berubah; " +
                    "makeup otomatis menarik hasil ke Target level. Saat tidak ada suara (di bawah Noise " +
                    "floor) semua adaptasi dibekukan supaya desis tidak diangkat. Fader Threshold multiband " +
                    "bergerak sendiri mengikuti hasil Auto; sentuh atau geser fader itu = Auto mati dan " +
                    "fader tetap di posisi itu (kamu mengambil alih).\nOFF: threshold dari " +
                    "fader Threshold multiband di bawah, makeup hanya dari fader Makeup multiband."
            )
        }
        mbThreshViews[st] += viewsAdded(gm) {
            addSlider(
                gm, "Threshold multiband", AudioEngine.mbxIdS(st, AudioEngine.MBX_THRESH),
                -60f, 0f, -20f, false, "dB", 1,
                "Auto OFF: dipakai langsung. Pita tengah tepat di angka ini, pita rendah 2 dB di atasnya, " +
                    "pita tinggi 2 dB di bawahnya.\nAuto ON: fader ini mengikuti threshold pita tengah " +
                    "hasil Auto (bergerak sendiri). Sentuh atau geser = Auto mati dan fader tetap di " +
                    "posisi terakhirnya, jadi kamu melanjutkan dari angka yang tadi dipilih Auto.",
                onTouch = { takeOverMb(st) }
            )
        }
        mbCommonViews[st] += viewsAdded(gm) {
            addSlider(gm, "Ratio multiband", AudioEngine.mbxIdS(st, AudioEngine.MBX_RATIO), 1f, 20f, 4f, false, ": 1", 1)
            addSlider(gm, "Attack multiband", AudioEngine.mbxIdS(st, AudioEngine.MBX_ATTACK), 0.1f, 100f, 10f, true, "ms", 1)
            addSlider(gm, "Release multiband", AudioEngine.mbxIdS(st, AudioEngine.MBX_RELEASE), 10f, 2000f, 200f, true, "ms", 0)
            addSlider(gm, "Knee multiband (0 = hard)", AudioEngine.mbxIdS(st, AudioEngine.MBX_KNEE), 0f, 24f, 6f, false, "dB", 1)
            addSlider(
                gm, "Makeup multiband", AudioEngine.mbxIdS(st, AudioEngine.MBX_MAKEUP), 0f, 24f, 0f, false, "dB", 1,
                "Trim manual setelah ketiga pita dijumlah. Saat Auto ON, ditambahkan di atas makeup otomatis."
            )
        }
        mbAutoViews[st] += viewsAdded(gm) {
            addSlider(
                gm, "Target level (RMS)", AudioEngine.acIdS(st, AudioEngine.AC_TARGET),
                -30f, -10f, -18f, false, "dBFS", 1,
                "Hanya saat Auto ON. Level rata-rata hasil yang dikejar auto. Fader Makeup multiband " +
                    "tetap berfungsi sebagai trim tambahan di atasnya."
            )
            addSlider(
                gm, "Kekuatan kompresi", AudioEngine.acIdS(st, AudioEngine.AC_AMOUNT),
                0f, 100f, 50f, false, "%", 0,
                "Hanya saat Auto ON. Makin tinggi, threshold makin rendah relatif terhadap level " +
                    "rata-rata (lebih rata, lebih padat). 30-50% natural untuk nyanyi; 70%+ gaya padat."
            )
            addSlider(
                gm, "Kontrol sibilance (s/sy)", AudioEngine.acIdS(st, AudioEngine.AC_SIBILANCE),
                0f, 100f, 50f, false, "%", 0,
                "Tetap tampil walau Auto OFF, tetapi hanya berpengaruh saat Auto ON (redup = tidak dipakai). " +
                    "Ini kekuatan tekanan pita tinggi terhadap desis huruf s: angkanya setelanmu sendiri, " +
                    "Auto tidak menggesernya (yang digeser Auto: threshold tiap pita dan makeup, lihat " +
                    "tulisan hasil kerja di atas). Naikkan kalau s terdengar tajam."
            )
        }
        mbCommonViews[st] += viewsAdded(gm) {
            addSlider(
                gm, "Crossover rendah", AudioEngine.acIdS(st, AudioEngine.AC_LOW_HZ),
                80f, 400f, 200f, true, "Hz", 0,
                "Titik potong pertama: di bawah angka ini = pita rendah."
            )
            addSlider(
                gm, "Crossover tinggi", AudioEngine.acIdS(st, AudioEngine.AC_HIGH_HZ),
                2000f, 9000f, 4500f, true, "Hz", 0,
                "Titik potong kedua: di atas angka ini = pita tinggi (de-esser). Turunkan (mis. 3,5 kHz) " +
                    "bila sibilance suara kamu ada di area lebih rendah."
            )
        }
        mbAutoViews[st] += viewsAdded(gm) {
            addSlider(
                gm, "Noise floor (diam)", AudioEngine.acIdS(st, AudioEngine.AC_NOISE),
                -70f, -30f, -50f, false, "dBFS", 0,
                "Hanya saat Auto ON. Di bawah level ini dianggap diam: auto berhenti belajar dan tidak " +
                    "menaikkan gain. Atur sedikit di atas desis saat diam, mirip Gate threshold."
            )
        }
        refreshMbDim(st)
        mbBoxes[st] = gm
        gm.visibility = if (curStrip == st) View.VISIBLE else View.GONE
    }

    private fun buildReverbPage(): LinearLayout {
        val page = newPage()
        // Reverb: di antara compressor dan limiter, jadi ekornya tidak melewati ceiling.
        val g1 = group(
            page, "Reverb",
            "Reverb berada di antara compressor dan limiter, jadi ekornya tidak melewati ceiling."
        )
        addToggle(g1, "Reverb aktif", AudioEngine.P_REV_ON, false)
        addSlider(g1, "Mix", AudioEngine.P_REV_MIX, 0f, 100f, 20f, false, "%", 0)
        addSlider(
            g1, "Ukuran ruang / decay", AudioEngine.P_REV_SIZE, 0f, 100f, 60f, false, "%", 0
        )
        addSlider(
            g1, "Damping (meredam treble ekor)", AudioEngine.P_REV_DAMP, 0f, 100f, 50f, false,
            "%", 0
        )
        addSlider(g1, "Pre-delay", AudioEngine.P_REV_PRE, 0f, 100f, 15f, false, "ms", 0)
        addSlider(g1, "Lebar stereo", AudioEngine.P_REV_WIDTH, 0f, 100f, 100f, false, "%", 0)
        addSlider(
            g1, "Low-cut reverb (kurangi bass)", AudioEngine.P_REV_LOWCUT, 20f, 600f, 200f, true,
            "Hz", 0
        )

        val g2 = group(page, "Preset reverb")
        // Urutan nilai: mix, ukuran, damping, pre-delay, lebar, low-cut
        val revIds = intArrayOf(
            AudioEngine.P_REV_MIX, AudioEngine.P_REV_SIZE, AudioEngine.P_REV_DAMP,
            AudioEngine.P_REV_PRE, AudioEngine.P_REV_WIDTH, AudioEngine.P_REV_LOWCUT
        )
        val revPresets = listOf(
            "Ruang" to floatArrayOf(15f, 35f, 60f, 5f, 80f, 150f),
            "Hall" to floatArrayOf(20f, 85f, 40f, 25f, 100f, 200f),
            "Plate" to floatArrayOf(20f, 65f, 20f, 10f, 100f, 250f),
            "Vokal" to floatArrayOf(12f, 55f, 50f, 20f, 90f, 300f)
        )
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        for (k in revPresets.indices) {
            val v = revPresets[k].second
            val b = smallButton(revPresets[k].first, C_BTN)
            b.setOnClickListener {
                for (i in revIds.indices) setters[revIds[i]]?.invoke(v[i])
            }
            val lp = LinearLayout.LayoutParams(0, dp(40), 1f)
            if (k > 0) lp.leftMargin = dp(6)
            row.addView(b, lp)
        }
        row.setPadding(0, dp(6), 0, 0)
        g2.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
        buildFdnGroups(page)
        return page
    }

    /** v4.4: toggle yang ikut memperbarui tanda Solo (Solo dan ON reverb saling terkait di tanda). */
    private fun addSoloLinkedToggle(parent: LinearLayout, name: String, id: Int, solo: Boolean, info: String) {
        val tg = if (solo) LedToggle(
            this, "SOLO", "OFF", Color.rgb(220, 60, 50), Color.rgb(255, 150, 140), Color.WHITE
        ) else LedToggle(this)
        bindToggle(tg, id, false)
        val oc = tg.onChange
        tg.onChange = { on ->
            oc?.invoke(on)
            updateSoloBanner()
        }
        val os = setters[id]
        setters[id] = { v ->
            os?.invoke(v)
            updateSoloBanner()
        }
        addToggleRow(parent, name, tg, info)
    }

    /** v4.4: tanda jelas di atas semua tab selama Solo reverb ON. Ketuk tanda = Solo OFF. */
    private fun updateSoloBanner() {
        if (!::soloBanner.isInitialized) return
        val ai = AudioEngine
        val solo = values[ai.rvId(ai.RV_SOLO)] > 0.5f
        if (!solo) {
            soloBanner.visibility = View.GONE
            return
        }
        val rvOn = values[ai.rvId(ai.RV_ON)] > 0.5f
        soloBanner.text = if (rvOn)
            "SOLO REVERB ON  -  hanya gema yang terdengar (ketuk di sini untuk mematikan)"
        else
            "SOLO REVERB ON  -  reverb OFF, jadi keluaran SENYAP (ketuk di sini untuk mematikan)"
        soloBanner.visibility = View.VISIBLE
    }

    /** v4.4: reverb FDN strip A: fader, ducking, EQ jalur gema, Solo. Tidak ikut ganti strip. */
    private fun buildFdnGroups(page: LinearLayout) {
        val ai = AudioEngine
        val g = group(
            page, "Reverb FDN (khusus A Mic)",
            "Reverb jenis FDN (feedback delay network, 8 garis) yang ringan untuk HP. Gema dihitung " +
                "dari suara A Mic sesudah rantai strip (sebelum Solo), lalu dijumlahkan ke suara asli " +
                "A Mic tanpa mengubahnya. Strip B dan C menyusul. Kontrol di sini berlaku untuk A Mic " +
                "walau strip lain sedang dipilih. Mati saat BYP aktif. Bawaan OFF."
        )
        addSoloLinkedToggle(g, "Reverb FDN aktif", ai.rvId(ai.RV_ON), false, "ON/OFF reverb FDN A Mic. " +
            "OFF menutup masukan reverb dengan halus; ekor yang sedang menggema habis sendiri.")
        addSlider(
            g, "Ukuran ruang", ai.rvId(ai.RV_SIZE), 0f, 100f, 50f, false, "%", 0,
            "Makin besar: ruang makin luas dan gema makin panjang (sekitar 0,4 detik sampai 6 detik)."
        )
        addSlider(
            g, "Pre-delay", ai.rvId(ai.RV_PRE), 0f, 200f, 20f, false, "ms", 0,
            "Jeda sebelum gema mulai terdengar. Makin besar, vokal makin jelas terpisah dari gema."
        )
        addSlider(
            g, "Jumlah gema (wet)", ai.rvId(ai.RV_WET), -40f, 6f, -14f, false, "dB", 1,
            "Seberapa keras gema dijumlahkan ke suara asli. Ujung bawah = senyap.", minIsOff = true
        )
        addSlider(
            g, "Peredam (damping)", ai.rvId(ai.RV_DAMP), 0f, 100f, 50f, false, "%", 0,
            "Meredam treble di dalam loop gema: makin besar, ekor makin gelap dan lembut."
        )

        val gd = group(
            page, "Ducking reverb (bernapas)",
            "Ekor reverb menipis otomatis saat vokal A Mic bunyi, lalu mekar lagi di jeda. " +
                "Gerakannya halus (tanpa saklar): menipis dalam sekitar 20 ms, mekar sesuai fader Pulih. " +
                "Pendeteksi memakai suara A Mic: di bawah sekitar -50 dBFS dianggap jeda, " +
                "di atas sekitar -30 dBFS dianggap vokal penuh, di antaranya bertahap."
        )
        addSlider(
            gd, "Kedalaman", ai.rvId(ai.RV_DUCK_DEPTH), 0f, 30f, 12f, false, "dB", 1,
            "Seberapa menipis ekor saat vokal bunyi. 0 = ducking mati."
        )
        addSlider(
            gd, "Pulih", ai.rvId(ai.RV_DUCK_RECOVER), 50f, 3000f, 600f, true, "ms", 0,
            "Waktu ekor mekar kembali setelah vokal berhenti. Kecil = cepat naik, besar = pelan dan lega."
        )

        val ge = group(
            page, "EQ reverb 15 pita (hanya gema)",
            "EQ 15 pita (1 kHz di tengah, sama dengan EQ strip) yang dipasang hanya di jalur gema: " +
                "sesudah reverb, sebelum dijumlahkan ke suara asli. Suara asli tidak tersentuh. " +
                "Rendah mengatur ketebalan ekor, tinggi mengatur kilap atau redupnya. -12 sampai +12 dB."
        )
        addSoloLinkedToggle(ge, "EQ reverb aktif", ai.rvId(ai.RV_EQ_ON), false, "OFF = EQ lurus (0 dB semua pita).")
        for (b in ai.SEQ_NAMES.indices) {
            addSlider(ge, ai.SEQ_NAMES[b], ai.rvEqId(b), -12f, 12f, 0f, false, "dB", 1)
        }

        val gs = group(
            page, "Solo reverb",
            "ON: semua suara input (A, B, C asli) dibisukan di keluaran strip, hanya hasil reverb yang " +
                "terdengar. Masukan reverb tetap mengalir (jalur input tidak dicabut), jadi ekor tetap hidup. " +
                "Selama ON ada tanda merah di atas layar. Karena dibisukan sebelum Master, rekaman yang " +
                "berjalan ikut hanya berisi gema. Tidak disimpan di preset; selalu OFF saat aplikasi dibuka."
        )
        addSoloLinkedToggle(gs, "Solo reverb", ai.rvId(ai.RV_SOLO), true, "Ketuk tanda merah di atas layar untuk mematikan dari tab mana pun.")
    }

    private fun buildPresetPage(): LinearLayout {
        val page = newPage()
        val g = group(
            page, "Preset",
            "Preset bersifat GLOBAL: satu file menyimpan semua setelan sekaligus (strip A, B, C, " +
                "master, tiga EQ master, EQ 15 pita A/B/C, Skala dan Multiband A/B/C, dan pilihan sumber). Memuatnya menerapkan semuanya; pilihan " +
                "sumber hanya berubah saat START tidak aktif. Preset lama (satu strip) tetap " +
                "bisa dimuat ke strip yang sedang dipilih.\n\n" +
                "File JSON di Documents/DbxComp/Preset, berisi nama parameter, " +
                "versi aplikasi, dan model HP.\n\n" +
                "Folder preset: Android hanya mengizinkan aplikasi melihat file yang ditulis oleh " +
                "instalasi aplikasi itu sendiri. Setelah aplikasi dihapus lalu dipasang lagi, preset " +
                "lama tidak terlihat dan menyimpan dengan nama yang sama menghasilkan file \"nama (1)\". " +
                "Tekan \"Hubungkan folder\", lalu pada pemilih folder pilih folder Preset (atau DbxComp) " +
                "dan tekan \"Gunakan folder ini\" + \"Izinkan\". Sejak itu semua preset di folder itu " +
                "terlihat dan Simpan menimpa file yang sama. Perlu diulang sekali setiap kali aplikasi " +
                "dipasang ulang setelah dihapus.\n\n" +
                "Setiap rekaman juga dibuatkan file info di " +
                "Documents/DbxComp/Rekaman (setelan, perangkat, dan statistik level) dengan " +
                "nama yang sama dengan file WAV-nya.\n\n" +
                "Netral = semua efek mati dan semua gain 0 dB di semua strip, dipakai sebagai pembanding.\n" +
                "Bagikan = kirim file preset lewat aplikasi lain. Impor = ambil file preset dari " +
                "penyimpanan. Pengaturan terakhir otomatis kembali saat aplikasi dibuka " +
                "(kecuali Bypass, kanal, dan monitor)."
        )
        folderStatus = TextView(this)
        folderStatus.textSize = 12f
        folderStatus.setPadding(0, dp(2), 0, dp(4))
        g.addView(folderStatus)
        buttonRow(
            g,
            "Hubungkan folder" to { pickPresetFolder() },
            "Lepas folder" to { onDisconnectFolder() }
        )
        presetSpinner = Spinner(this)
        styleSpinner(presetSpinner)
        g.addView(presetSpinner)
        buttonRow(
            g,
            "Muat" to { onLoadClicked() },
            "Simpan" to { onSaveClicked() },
            "Hapus" to { onDeleteClicked() }
        )
        buttonRow(
            g,
            "Bagikan" to { onShareClicked() },
            "Impor" to { onImportClicked() }
        )

        val gs = group(
            page, "Setelan saat ini",
            "Ringkasan posisi fader dan tombol semua strip, master, dan EQ."
        )
        summaryText = TextView(this)
        summaryText.typeface = Typeface.MONOSPACE
        summaryText.textSize = 11f
        summaryText.setTextColor(Color.rgb(200, 210, 220))
        summaryText.setTextIsSelectable(true)
        gs.addView(summaryText)
        return page
    }

    private fun valOf(st: Int, id: Int): Float {
        val v = if (st == curStrip) values[id] else stripValues[st][id]
        return if (v.isNaN()) stripValues[st][id] else v
    }

    private fun gv(id: Int): Float {
        val v = values[id]
        return if (v.isNaN()) stripValues[0][id] else v
    }

    private fun onOff(v: Float) = if (v > 0.5f) "ON" else "OFF"
    private fun f1(v: Float) = String.format(Locale.US, "%.1f", v)
    private fun sg(v: Float) = String.format(Locale.US, "%+.1f", v)
    private fun dbTxt(v: Float) = if (v <= -89f) "senyap" else f1(v) + " dB"

    private fun refreshSummary() {
        if (!::summaryText.isInitialized) return
        val sb = StringBuilder()
        val ai = AudioEngine
        for (st in 0 until ai.STRIPS) {
            val on = (srcMask and (1 shl st)) != 0
            sb.append(stripNames[st].replace("  ", " ")).append(" | sumber ")
                .append(if (on) "ON" else "OFF")
                .append(if (isMuted(st)) " | MUTE" else "").append('\n')
            sb.append("  Gain in ").append(dbTxt(valOf(st, ai.P_IN_GAIN)))
                .append(" | Fader out ").append(dbTxt(valOf(st, ai.P_OUT_GAIN))).append('\n')
            sb.append("  HPF/Gate ").append(onOff(valOf(st, ai.P_MIC_DYN)))
                .append(": HPF ").append(valOf(st, ai.P_HPF_FREQ).toInt()).append(" Hz, gate ")
                .append(f1(valOf(st, ai.P_GATE_THRESH))).append(" dBFS, rel ")
                .append(valOf(st, ai.P_GATE_REL).toInt()).append(" ms\n")
            sb.append("  Tone ").append(onOff(valOf(st, ai.P_TONE_ON)))
                .append(": bass ").append(sg(valOf(st, ai.P_BASS)))
                .append(" mid ").append(sg(valOf(st, ai.P_MID)))
                .append(" treble ").append(sg(valOf(st, ai.P_TREBLE))).append(" dB\n")
            sb.append("  Komp ").append(onOff(gv(ai.conId(st)))).append(": thr ").append(f1(valOf(st, ai.P_THRESH)))
                .append(" dB, ratio ").append(f1(valOf(st, ai.P_RATIO)))
                .append(":1, atk ").append(f1(valOf(st, ai.P_ATTACK)))
                .append(" ms, rel ").append(valOf(st, ai.P_RELEASE).toInt())
                .append(" ms, knee ").append(f1(valOf(st, ai.P_KNEE)))
                .append(", makeup ").append(f1(valOf(st, ai.P_MAKEUP)))
                .append(" dB, link ").append(onOff(valOf(st, ai.P_LINK))).append('\n')
            sb.append("  Limiter ").append(onOff(valOf(st, ai.P_LIM_ON)))
                .append(", ceiling ").append(f1(valOf(st, ai.P_CEIL))).append(" dBFS\n")
            sb.append("  Reverb ").append(onOff(valOf(st, ai.P_REV_ON)))
                .append(": mix ").append(valOf(st, ai.P_REV_MIX).toInt())
                .append("%, size ").append(valOf(st, ai.P_REV_SIZE).toInt())
                .append("%, damp ").append(valOf(st, ai.P_REV_DAMP).toInt())
                .append("%, pre ").append(valOf(st, ai.P_REV_PRE).toInt())
                .append(" ms, width ").append(valOf(st, ai.P_REV_WIDTH).toInt())
                .append("%, lowcut ").append(valOf(st, ai.P_REV_LOWCUT).toInt()).append(" Hz\n")
            sb.append("  Kanal L ").append(onOff(valOf(st, ai.P_GATE_L)))
                .append(" | R ").append(onOff(valOf(st, ai.P_GATE_R))).append("\n\n")
        }
        sb.append("MASTER\n")
        sb.append("  Gain ").append(dbTxt(gv(ai.P_M_GAIN)))
            .append(" | mute ").append(onOff(gv(ai.P_M_MUTE))).append('\n')
        sb.append("  Limiter ").append(onOff(gv(ai.P_M_LIM_ON)))
            .append(", ceiling ").append(f1(gv(ai.P_M_CEIL))).append(" dBFS\n")
        sb.append("  Volume luar ").append(dbTxt(gv(ai.P_M_OUTVOL))).append("\n\n")
        val eqTitles = listOf("EQ pre-master", "EQ pre-limiter", "EQ keluaran")
        for (k in 0 until ai.EQ_COUNT) {
            sb.append(eqTitles[k]).append(' ').append(onOff(gv(ai.eqId(k, 0)))).append('\n')
            sb.append("  80Hz ").append(sg(gv(ai.eqId(k, 1))))
                .append(" | 250Hz ").append(sg(gv(ai.eqId(k, 2))))
                .append(" | 1k ").append(sg(gv(ai.eqId(k, 3)))).append('\n')
            sb.append("  4k ").append(sg(gv(ai.eqId(k, 4))))
                .append(" | 10k ").append(sg(gv(ai.eqId(k, 5)))).append(" dB\n\n")
        }
        val eqNames = listOf("EQ vokal (A mic)", "EQ B internal", "EQ C root")
        val vb = listOf("20", "40", "80", "160", "250", "400", "630", "1k", "1.6k", "2.5k", "4k", "6.3k", "10k", "14k", "20k")
        for (st in 0 until ai.STRIPS) {
            sb.append(eqNames[st]).append(' ').append(onOff(gv(ai.seqId(st, 0)))).append('\n')
            sb.append("  ")
            for (b in vb.indices) {
                sb.append(vb[b]).append(' ').append(sg(gv(ai.seqId(st, b + 1))))
                sb.append(if (b == 7) "\n  " else if (b < vb.size - 1) " | " else " dB\n\n")
            }
        }
        sb.append("Reverb FDN (A mic) ").append(onOff(gv(ai.rvId(ai.RV_ON)))).append('\n')
        sb.append("  ukuran ").append(gv(ai.rvId(ai.RV_SIZE)).toInt()).append("% | pre ")
            .append(gv(ai.rvId(ai.RV_PRE)).toInt()).append(" ms | wet ").append(dbTxt(gv(ai.rvId(ai.RV_WET))))
            .append(" | peredam ").append(gv(ai.rvId(ai.RV_DAMP)).toInt()).append("%\n")
        sb.append("  ducking ").append(f1(gv(ai.rvId(ai.RV_DUCK_DEPTH))))
            .append(" dB | pulih ").append(gv(ai.rvId(ai.RV_DUCK_RECOVER)).toInt()).append(" ms | EQ reverb ")
            .append(onOff(gv(ai.rvId(ai.RV_EQ_ON)))).append("\n\n")
        sb.append("Skala vokal (A mic) ").append(onOff(gv(ai.skId(ai.SK_ON)))).append('\n')
        sb.append("  skala ").append(String.format(Locale.US, "%.2f", gv(ai.skId(ai.SK_RATIO))))
            .append(":1 | poros ").append(f1(gv(ai.skId(ai.SK_PIVOT))))
            .append(" | lantai ").append(gv(ai.skId(ai.SK_FLOOR)).toInt())
            .append(" | halus ").append(gv(ai.skId(ai.SK_SMOOTH)).toInt())
            .append(" ms | batas ").append(gv(ai.skId(ai.SK_MAXBOOST)).toInt()).append(" dB\n\n")
        sb.append("Multiband vokal (A mic) ").append(onOff(gv(ai.acId(ai.AC_MODE))))
            .append(", auto ").append(onOff(gv(ai.acId(ai.AC_AUTO)))).append('\n')
        sb.append("  target ").append(f1(gv(ai.acId(ai.AC_TARGET))))
            .append(" dBFS | kekuatan ").append(gv(ai.acId(ai.AC_AMOUNT)).toInt())
            .append("% | sibilance ").append(gv(ai.acId(ai.AC_SIBILANCE)).toInt())
            .append("% | xover ").append(gv(ai.acId(ai.AC_LOW_HZ)).toInt())
            .append("/").append(gv(ai.acId(ai.AC_HIGH_HZ)).toInt())
            .append(" Hz | noise ").append(gv(ai.acId(ai.AC_NOISE)).toInt()).append(" dBFS\n")
        sb.append("  sendiri: thr ").append(f1(gv(ai.mbxId(ai.MBX_THRESH))))
            .append(" | ratio ").append(f1(gv(ai.mbxId(ai.MBX_RATIO))))
            .append(" | att ").append(f1(gv(ai.mbxId(ai.MBX_ATTACK))))
            .append(" | rel ").append(gv(ai.mbxId(ai.MBX_RELEASE)).toInt())
            .append(" | knee ").append(f1(gv(ai.mbxId(ai.MBX_KNEE))))
            .append(" | makeup ").append(f1(gv(ai.mbxId(ai.MBX_MAKEUP)))).append("\n\n")
        for (st in 1 until ai.STRIPS) {  // v4.3: Skala dan Multiband strip B dan C
            val nm = if (st == 1) "B internal" else "C root"
            sb.append("Skala ($nm) ").append(onOff(gv(ai.skIdS(st, ai.SK_ON))))
                .append(" | skala ").append(String.format(Locale.US, "%.2f", gv(ai.skIdS(st, ai.SK_RATIO))))
                .append(":1 | poros ").append(f1(gv(ai.skIdS(st, ai.SK_PIVOT)))).append('\n')
            sb.append("Multiband ($nm) ").append(onOff(gv(ai.acIdS(st, ai.AC_MODE))))
                .append(", auto ").append(onOff(gv(ai.acIdS(st, ai.AC_AUTO))))
                .append(" | target ").append(f1(gv(ai.acIdS(st, ai.AC_TARGET))))
                .append(" dBFS | kekuatan ").append(gv(ai.acIdS(st, ai.AC_AMOUNT)).toInt())
                .append("% | sibilance ").append(gv(ai.acIdS(st, ai.AC_SIBILANCE)).toInt()).append("%\n\n")
        }
        sb.append("GLOBAL: Bypass ").append(onOff(gv(ai.P_BYPASS)))
            .append(" | Monitor ").append(onOff(gv(ai.P_MONITOR)))
        summaryText.text = sb.toString()
    }

    // ---------- Pembangun komponen ----------

    private fun smallButton(caption: String, fill: Int): Button {
        val b = Button(this)
        b.text = caption
        b.transformationMethod = null  // jangan huruf besar semua
        b.textSize = 12f
        b.setTextColor(Color.WHITE)
        b.minWidth = 0
        b.minHeight = 0
        b.minimumWidth = 0
        b.minimumHeight = 0
        b.setPadding(dp(4), dp(4), dp(4), dp(4))
        val bg = GradientDrawable()
        bg.cornerRadius = dp(8).toFloat()
        bg.setColor(fill)
        bg.setStroke(dp(1), Color.rgb(70, 82, 94))
        b.background = bg
        return b
    }

    private fun buttonRow(parent: LinearLayout, vararg items: Pair<String, () -> Unit>) {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(0, dp(6), 0, 0)
        for (idx in items.indices) {
            val action = items[idx].second
            val b = smallButton(items[idx].first, C_BTN)
            b.setOnClickListener { action() }
            val lp = LinearLayout.LayoutParams(0, dp(40), 1f)
            if (idx > 0) lp.leftMargin = dp(6)
            row.addView(b, lp)
        }
        parent.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    private fun infoText(s: String): TextView {
        val t = TextView(this)
        t.text = s
        t.textSize = 12f
        t.setTextColor(C_TEXT)
        t.setPadding(0, dp(4), 0, dp(6))
        t.visibility = View.GONE
        return t
    }

    private fun infoButton(target: View): TextView {
        val b = TextView(this)
        b.text = "i"
        b.textSize = 13f
        b.typeface = Typeface.DEFAULT_BOLD
        b.gravity = Gravity.CENTER
        b.setTextColor(Color.rgb(150, 200, 255))
        val bg = GradientDrawable()
        bg.shape = GradientDrawable.OVAL
        bg.setStroke(dp(1), Color.rgb(80, 120, 170))
        b.background = bg
        b.setOnClickListener {
            target.visibility = if (target.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        return b
    }

    /** Kotak berbingkai untuk satu kelompok kontrol, dengan judul dan tombol info opsional. */
    private fun group(parent: LinearLayout, title: String, info: String? = null): LinearLayout {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val bg = GradientDrawable()
        bg.cornerRadius = dp(10).toFloat()
        bg.setColor(Color.rgb(20, 25, 30))
        bg.setStroke(dp(1), Color.rgb(58, 68, 78))
        box.background = bg
        box.setPadding(dp(12), dp(8), dp(12), dp(10))

        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        val tv = TextView(this)
        tv.text = title
        tv.textSize = 14f
        tv.typeface = Typeface.DEFAULT_BOLD
        tv.setTextColor(Color.WHITE)
        head.addView(tv, LinearLayout.LayoutParams(0, WRAP, 1f))
        val infoView: TextView? = if (info != null) infoText(info) else null
        if (infoView != null) {
            head.addView(infoButton(infoView), LinearLayout.LayoutParams(dp(28), dp(28)))
        }
        box.addView(head, LinearLayout.LayoutParams(MATCH, WRAP))
        if (infoView != null) box.addView(infoView, LinearLayout.LayoutParams(MATCH, WRAP))

        val lp = LinearLayout.LayoutParams(MATCH, WRAP)
        lp.bottomMargin = dp(10)
        parent.addView(box, lp)
        return box
    }

    /** Baris: nama di kiri, tombol ON/OFF di kanan, tombol info opsional. */
    private fun addToggleRow(parent: LinearLayout, name: String, tg: LedToggle, info: String? = null) {
        val cell = LinearLayout(this)
        cell.orientation = LinearLayout.VERTICAL
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(6), 0, dp(2))
        val tv = TextView(this)
        tv.text = name
        tv.textSize = 14f
        tv.setTextColor(Color.WHITE)
        row.addView(tv, LinearLayout.LayoutParams(0, WRAP, 1f))
        val infoView: TextView? = if (info != null) infoText(info) else null
        if (infoView != null) {
            val lpI = LinearLayout.LayoutParams(dp(28), dp(28))
            lpI.rightMargin = dp(8)
            row.addView(infoButton(infoView), lpI)
        }
        row.addView(tg, LinearLayout.LayoutParams(dp(64), dp(34)))
        cell.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
        if (infoView != null) cell.addView(infoView, LinearLayout.LayoutParams(MATCH, WRAP))

        val lp: LinearLayout.LayoutParams
        if (parent.orientation == LinearLayout.HORIZONTAL) {
            lp = LinearLayout.LayoutParams(0, WRAP, 1f)
            lp.rightMargin = dp(8)
        } else {
            lp = LinearLayout.LayoutParams(MATCH, WRAP)
        }
        parent.addView(cell, lp)
    }

    /** Hubungkan tombol ON/OFF ke satu parameter mesin audio. */
    private fun bindToggle(tg: LedToggle, id: Int, def: Boolean) {
        val start = if (values[id].isNaN()) (if (def) 1f else 0f) else values[id]
        fun push(on: Boolean) {
            values[id] = if (on) 1f else 0f
            AudioEngine.setParam(curStrip, id, values[id])
        }
        tg.checked = start > 0.5f
        push(tg.checked)
        tg.onChange = { on -> push(on) }
        setters[id] = { v ->
            tg.checked = v > 0.5f
            push(v > 0.5f)
        }
    }

    /** v4.1: jalankan [add] lalu kembalikan view yang ditambahkan ke [parent] olehnya. */
    private fun viewsAdded(parent: LinearLayout, add: () -> Unit): List<View> {
        val a = parent.childCount
        add()
        return (a until parent.childCount).map { parent.getChildAt(it) }
    }

    /** v4.1: tombol multiband/auto ikut memperbarui tanda jujur kotak multiband strip [st]. */
    private fun hookMb(tg: LedToggle, id: Int, st: Int) {
        val oc = tg.onChange
        tg.onChange = { on ->
            oc?.invoke(on)
            refreshMbDim(st)
        }
        val os = setters[id]
        setters[id] = { v ->
            os?.invoke(v)
            refreshMbDim(st)
        }
    }

    /** v4.1: redupkan fader multiband yang sedang tidak dipakai dan tulis yang bekerja (strip [st]). */
    private fun refreshMbDim(st: Int) {
        val tv = mbStatuses[st] ?: return
        val mb = values[AudioEngine.acIdS(st, AudioEngine.AC_MODE)] > 0.5f
        val au = values[AudioEngine.acIdS(st, AudioEngine.AC_AUTO)].let { it.isNaN() || it > 0.5f }
        fun dim(vs: List<View>, active: Boolean) {
            for (v in vs) v.alpha = if (active) 1f else 0.55f
        }
        dim(mbCommonViews[st], mb)
        dim(mbAutoViews[st], mb && au)
        dim(mbThreshViews[st], mb)  // v4.3: selalu tampil; saat Auto ON bergerak mengikuti Auto
        tv.text = when {
            !mb -> "Multiband OFF: semua fader di kotak ini tidak dipakai. Suara hanya melewati " +
                "Compressor (bila ON)."
            au -> "Bekerja (Auto ON): Ratio, Attack, Release, Knee, Makeup, Target, Kekuatan, " +
                "Sibilance, Crossover, Noise floor. Threshold multiband bergerak mengikuti Auto " +
                "(sentuh = ambil alih, Auto mati)."
            else -> "Bekerja (Auto OFF): Threshold, Ratio, Attack, Release, Knee, Makeup, Crossover. " +
                "Tidak dipakai (redup): Target, Kekuatan, Sibilance, Noise floor."
        }
    }

    /**
     * v4.3: fader Threshold multiband strip [st] disentuh saat Multiband dan Auto ON -> Auto mati dan
     * fader tetap di posisinya (nilainya sudah ikut threshold pita tengah hasil Auto).
     */
    private fun takeOverMb(st: Int) {
        val idAuto = AudioEngine.acIdS(st, AudioEngine.AC_AUTO)
        val mb = values[AudioEngine.acIdS(st, AudioEngine.AC_MODE)] > 0.5f
        val au = values[idAuto].let { it.isNaN() || it > 0.5f }
        if (mb && au) setters[idAuto]?.invoke(0f)
    }

    /**
     * v4.3: tulis hasil kerja Auto strip [st] (threshold tiap pita, makeup otomatis) dan, saat Auto ON
     * dan sumber strip itu berjalan, gerakkan fader Threshold multiband mengikuti threshold pita tengah.
     */
    private fun updateMbLive(st: Int) {
        val live = mbLiveTexts[st] ?: return
        val mb = values[AudioEngine.acIdS(st, AudioEngine.AC_MODE)] > 0.5f
        val au = values[AudioEngine.acIdS(st, AudioEngine.AC_AUTO)].let { it.isNaN() || it > 0.5f }
        val sourceOn = running && (activeMask and (1 shl st)) != 0
        if (!mb) {
            live.text = "Hasil kerja: Multiband OFF"
            return
        }
        if (!sourceOn) {
            live.text = "Hasil kerja: sumber strip ini belum berjalan"
            return
        }
        val o = st * 4
        val lo = autoState[o]
        val mid = autoState[o + 1]
        val hi = autoState[o + 2]
        val mk = autoState[o + 3]
        fun d(x: Float) = String.format(Locale.US, "%.1f", x)
        live.text = (if (au) "Auto sekarang" else "Threshold sekarang") +
            ": rendah ${d(lo)} | tengah ${d(mid)} | tinggi ${d(hi)} dB" +
            (if (au) " · makeup otomatis " + String.format(Locale.US, "%+.1f", mk) + " dB" else "")
        if (au) {
            val id = AudioEngine.mbxIdS(st, AudioEngine.MBX_THRESH)
            val v = (mid.coerceIn(-60f, 0f) * 10f).roundToInt() / 10f
            val cur = values[id]
            if (cur.isNaN() || abs(cur - v) >= 0.1f) setters[id]?.invoke(v)
        }
    }

    /** Tanda kuning di bawah judul kotak: muncul saat kotak ini digantikan Skala vokal. */
    private fun pausedMark(box: LinearLayout, text: String): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = 13f
        t.typeface = Typeface.DEFAULT_BOLD
        t.setTextColor(Color.rgb(240, 190, 70))
        t.setPadding(0, dp(4), 0, dp(4))
        t.visibility = View.GONE
        box.addView(t, 1, LinearLayout.LayoutParams(MATCH, WRAP))  // tepat di bawah judul
        return t
    }

    /** Compressor ON/OFF strip [st] (v3.9, parameter global per strip). */
    private fun setCompOn(st: Int, on: Boolean) {
        val id = AudioEngine.conId(st)
        values[id] = if (on) 1f else 0f
        stripValues[0][id] = values[id]
        AudioEngine.setParam(0, id, values[id])
        if (st == curStrip && ::compOnToggle.isInitialized) compOnToggle.checked = on
    }

    private fun addToggle(
        parent: LinearLayout, name: String, id: Int, def: Boolean, info: String? = null
    ) {
        val tg = LedToggle(this)
        bindToggle(tg, id, def)
        addToggleRow(parent, name, tg, info)
    }

    private fun addSlider(
        parent: LinearLayout, name: String, id: Int,
        lo: Float, hi: Float, def: Float, log: Boolean, unit: String, decimals: Int,
        info: String? = null, minIsOff: Boolean = false, onTouch: (() -> Unit)? = null
    ) {
        val tv = TextView(this)
        tv.setTextColor(Color.WHITE)
        tv.textSize = 14f
        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.setPadding(0, dp(8), 0, 0)
        head.addView(tv, LinearLayout.LayoutParams(0, WRAP, 1f))
        val infoView: TextView? = if (info != null) infoText(info) else null
        if (infoView != null) {
            head.addView(infoButton(infoView), LinearLayout.LayoutParams(dp(28), dp(28)))
        }
        val fader = FaderView(this)

        fun toValue(p: Int): Float =
            if (minIsOff && p == 0) -90f  // ujung bawah fader = senyap sungguhan
            else if (log) (lo * (hi / lo).toDouble().pow(p / 1000.0)).toFloat()
            else lo + (hi - lo) * p / 1000f

        fun toProgress(v: Float): Int {
            if (minIsOff && v <= -89f) return 0
            val p = if (log) 1000.0 * ln((v / lo).toDouble()) / ln((hi / lo).toDouble())
            else ((v - lo) / (hi - lo) * 1000f).toDouble()
            return p.roundToInt().coerceIn(0, 1000)
        }

        fun fmt(v: Float): String =
            if (minIsOff && v <= -89f) "−∞" else String.format(Locale.US, "%.${decimals}f", v)

        fun applyValue(v: Float) {
            values[id] = v
            tv.text = if (minIsOff && v <= -89f) "$name: senyap (−∞)" else "$name: ${fmt(v)} $unit"
            fader.valueText = fmt(v)
            AudioEngine.setParam(curStrip, id, v)
            if (id == AudioEngine.P_M_OUTVOL) OuterVolume.sync(v)
        }

        // Skala angka di bawah rel; label yang terlalu rapat dibuang supaya tidak bertumpuk.
        val raw = faderTicks(lo, hi, log).map { (v, t) -> toProgress(v) / 1000f to t }
        val ticks = ArrayList<Pair<Float, String>>()
        if (minIsOff) ticks.add(0f to "−∞")
        for (t in raw) {
            if (ticks.isEmpty() || t.first - ticks.last().first >= 0.09f) ticks.add(t)
        }
        fader.ticks = ticks
        if (!log && lo < 0f && abs(lo + hi) < 1e-3f) fader.centerFrac = toProgress(0f) / 1000f

        val start = if (values[id].isNaN()) def else values[id]
        fader.progress = toProgress(start)
        applyValue(start)
        fader.onUserChange = { p ->
            onTouch?.invoke()  // v4.3: mis. fader yang mengikuti Auto: disentuh = ambil alih
            applyValue(toValue(p))
        }

        // Tombol − / +: satu ketuk = langkah terkecil yang tampil (0,1 dB, 0,01, 1 Hz, ...).
        // Tahan = berulang, makin lama makin cepat.
        val step = 10.0.pow(-decimals.toDouble()).toFloat()
        fun nudge(dir: Int) {
            val cur = if (values[id].isNaN()) def else values[id]
            var v: Float
            if (minIsOff && cur <= -89f) {
                if (dir <= 0) return
                v = lo
            } else {
                v = ((cur + dir * step) / step).roundToInt() * step
                if (v < lo) v = if (minIsOff) -90f else lo
                if (v > hi) v = hi
            }
            onTouch?.invoke()
            fader.progress = toProgress(v)
            applyValue(v)
        }
        setters[id] = { v ->
            fader.progress = toProgress(v)
            applyValue(v)  // nilai persis, menimpa pembulatan posisi fader
        }
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.TOP
        val lpB = LinearLayout.LayoutParams(dp(40), dp(36))
        lpB.topMargin = dp(3)
        row.addView(nudgeButton("−") { m -> nudge(-m) }, lpB)
        val lpF = LinearLayout.LayoutParams(0, WRAP, 1f)
        lpF.leftMargin = dp(4)
        lpF.rightMargin = dp(4)
        row.addView(fader, lpF)
        val lpB2 = LinearLayout.LayoutParams(dp(40), dp(36))
        lpB2.topMargin = dp(3)
        row.addView(nudgeButton("+") { m -> nudge(m) }, lpB2)

        parent.addView(head, LinearLayout.LayoutParams(MATCH, WRAP))
        if (infoView != null) parent.addView(infoView, LinearLayout.LayoutParams(MATCH, WRAP))
        parent.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    /**
     * Tombol langkah halus. Ketuk = 1 langkah (dijalankan saat jari diangkat, jadi menggulung
     * halaman yang kebetulan dimulai di tombol ini tidak mengubah nilai). Tahan = berulang;
     * setelah beberapa saat langkahnya x10.
     */
    private fun nudgeButton(caption: String, action: (Int) -> Unit): TextView {
        val b = TextView(this)
        b.text = caption
        b.textSize = 20f
        b.typeface = Typeface.DEFAULT_BOLD
        b.gravity = Gravity.CENTER
        b.setTextColor(Color.WHITE)
        val bg = GradientDrawable()
        bg.cornerRadius = dp(8).toFloat()
        bg.setColor(C_BTN)
        bg.setStroke(dp(1), Color.rgb(70, 82, 94))
        b.background = bg
        var count = 0
        val repeat = object : Runnable {
            override fun run() {
                count++
                action(if (count > 25) 10 else 1)
                handler.postDelayed(this, if (count > 6) 45L else 100L)
            }
        }
        b.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    count = 0
                    bg.setColor(Color.rgb(60, 90, 124))
                    handler.postDelayed(repeat, 450L)
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(repeat)
                    bg.setColor(C_BTN)
                    if (count == 0) action(1)
                    v.performClick()
                }
                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(repeat)
                    bg.setColor(C_BTN)
                }
            }
            true
        }
        return b
    }

    /** Angka skala yang "bulat" untuk rentang fader: (nilai, teks). */
    private fun faderTicks(lo: Float, hi: Float, log: Boolean): List<Pair<Float, String>> {
        val out = ArrayList<Float>()
        if (log && lo > 0f) {
            fun withMant(m: FloatArray): ArrayList<Float> {
                val c = ArrayList<Float>()
                var dec = 10.0.pow(floor(log10(lo.toDouble()))).toFloat()
                while (dec <= hi * 1.0001f) {
                    for (x in m) {
                        val v = x * dec
                        if (v >= lo * 0.9999f && v <= hi * 1.0001f) c.add(v)
                    }
                    dec *= 10f
                }
                return c
            }
            val a = withMant(floatArrayOf(1f, 2f, 5f))
            val pick = when {
                a.size in 3..7 -> a
                a.size < 3 -> withMant(floatArrayOf(1f, 2f, 3f, 5f, 7f)).let { if (it.size <= 8) it else a }
                else -> withMant(floatArrayOf(1f)).let { if (it.size >= 2) it else a }
            }
            out.addAll(pick)
        } else {
            val range = hi - lo
            if (range <= 0f) return emptyList()
            val mag = 10.0.pow(floor(log10(range / 4.0))).toFloat()
            var step = 10f * mag
            for (m in floatArrayOf(1f, 2f, 2.5f, 5f, 10f)) {
                if (range / (m * mag) <= 6.001f) {
                    step = m * mag
                    break
                }
            }
            val k0 = ceil(lo / step - 1e-4f).toInt()
            val k1 = floor(hi / step + 1e-4f).toInt()
            for (k in k0..k1) out.add(k * step)
        }
        return out.map { it to tickLabel(it) }
    }

    private fun tickLabel(v: Float): String {
        fun trim(x: Float): String {
            val r = String.format(Locale.US, "%.2f", x).trimEnd('0').trimEnd('.')
            return if (r == "-0") "0" else r
        }
        val s = if (abs(v) >= 1000f) trim(v / 1000f) + "k" else trim(v)
        return s.replace('-', '−')
    }

    // ---------- Monitor grafik ----------

    private fun buildGraphPage(): LinearLayout {
        val page = newPage()
        val g = group(
            page, "Monitor grafik frekuensi",
            "Melihat isi frekuensi (Hz) suara di dua titik sekaligus, 20 Hz sampai 20 kHz.\n\n" +
                "Abu-biru (terisi) = SEBELUM diolah: jumlah semua sumber aktif tepat setelah Input gain " +
                "dan Mute, sebelum high-pass, tone, skala, compressor, EQ, dan limiter.\n" +
                "Hijau = SESUDAH master: hasil akhir di titik rekam (setelah limiter master), sama " +
                "dengan yang masuk rekaman. EQ keluaran dan Volume luar tidak ikut.\n\n" +
                "Hemat: monitor hanya bekerja saat tombol ON, START aktif, dan tab ini sedang dibuka. " +
                "Pindah tab, layar mati, atau tombol OFF = monitor berhenti total. Saat mati, mesin " +
                "suara tidak menyalin apa pun untuk grafik."
        )
        specToggle = LedToggle(this)
        specToggle.checked = false
        specToggle.onChange = { updateSpectrumState() }
        addToggleRow(g, "Monitor grafik", specToggle)
        specView = SpectrumView(this)
        val lpV = LinearLayout.LayoutParams(MATCH, WRAP)
        lpV.topMargin = dp(8)
        g.addView(specView, lpV)
        g.addView(label("Abu-biru = sebelum diolah · Hijau = sesudah master · Kuning tipis = tahan puncak", 11f))

        val pre = LedToggle(this)
        pre.checked = true
        pre.onChange = { on -> specView.showPre = on; specView.invalidate() }
        addToggleRow(g, "Tampilkan sebelum diolah", pre)
        val post = LedToggle(this)
        post.checked = true
        post.onChange = { on -> specView.showPost = on; specView.invalidate() }
        addToggleRow(g, "Tampilkan sesudah master", post)
        val hold = LedToggle(this)
        hold.checked = false
        hold.onChange = { on -> specView.peakHold = on }
        addToggleRow(
            g, "Tahan puncak", hold,
            "Garis kuning tipis menyimpan level tertinggi tiap frekuensi sejak dinyalakan. Berguna " +
                "untuk melihat frekuensi yang sesekali menonjol (mis. dengung atau desis s)."
        )
        buttonRow(g, "Hapus tahan puncak" to { specView.resetHold() })
        buildPetaGroups(page)
        return page
    }

    /** Monitor grafik hidup hanya bila semua syarat terpenuhi; selain itu mati total. */
    private fun updateSpectrumState() {
        if (!::specToggle.isInitialized) return
        val want = specToggle.checked && running && resumed && currentTab == TAB_GRAF
        if (want != specActive) {
            specActive = want
            AudioEngine.nativeSetSpectrum(want)
            if (want) {
                specView.clear()
                sidik.reset()
            }
        }
        specView.message = when {
            !specToggle.checked -> "Monitor mati (tekan ON)"
            !running -> "Tekan START dulu"
            else -> null
        }
        if (::petaView.isInitialized) updatePetaView()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        FloatingPillService.appInForeground = true
        FloatingPillService.sync(this)
        if (FloatingPillService.micMuted != isMuted(0)) {
            setStripMute(0, FloatingPillService.micMuted)
        }
        updateSpectrumState()
    }

    override fun onPause() {
        resumed = false
        FloatingPillService.appInForeground = false
        FloatingPillService.micMuted = isMuted(0)
        FloatingPillService.sync(this)
        updateSpectrumState()
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        // Simpan pengaturan terakhir tiap strip (master ikut tersimpan lewat strip A).
        saveCurrentToStrip()
        for (id in AudioEngine.P_STRIP until AudioEngine.P_COUNT) {
            if (!values[id].isNaN()) stripValues[0][id] = values[id]
        }
        val ed = prefs.edit()
        for (st in 0 until AudioEngine.STRIPS) {
            ed.putString(
                "last_s$st",
                stripValues[st].joinToString(",") { String.format(Locale.US, "%.4f", it) }
            )
        }
        ed.apply()
        // Mic/line-in dan suara internal sama-sama berjalan lewat layanan foreground
        // (MicService / CaptureService), jadi audio boleh lanjut di latar belakang.
    }

    override fun onDestroy() {
        if (running && isFinishing) stopAudio()
        try {
            Shizuku.removeRequestPermissionResultListener(shizukuResult)
        } catch (_: Throwable) {
        }
        // Activity ini mati tetapi audio boleh lanjut: lepaskan hanya yang menempel ke Activity ini.
        SubMasterClient.onStatus = null  // Sub master boleh lanjut; hanya lepaskan tampilan Activity ini
        handler.removeCallbacks(ticker)
        if (specActive) {
            specActive = false
            AudioEngine.nativeSetSpectrum(false)
        }
        volObserver?.let {
            try {
                contentResolver.unregisterContentObserver(it)
            } catch (_: Exception) {
            }
        }
        volObserver = null
        super.onDestroy()
    }

    /**
     * Saat START aktif dan aplikasi di depan, tombol volume fisik diambil alih untuk "Volume luar"
     * (volume sistem tidak berubah). Di latar belakang, kompensasi otomatis yang menjaga olahan.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (running && (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                OuterVolume.adjust(if (code == KeyEvent.KEYCODE_VOLUME_UP) 1 else -1)
                val db = OuterVolume.currentDb()
                volToast?.cancel()
                volToast = Toast.makeText(
                    this,
                    if (db <= -89f) "Volume luar: senyap" else "Volume luar: ${f1(db)} dB",
                    Toast.LENGTH_SHORT
                )
                volToast?.show()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** Hitung penguatan pengganti strip B dan C dari volume sistem saat ini. */
    private fun updateVolumeComp() {
        var gain = 1f
        val needed = (activeMask and (AudioEngine.SRC_INT or AudioEngine.SRC_ROOT)) != 0
        if (running && needed && compToggle.checked && Build.VERSION.SDK_INT >= 28) {
            try {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                if (AudioIsolation.active && am.getStreamVolume(AudioManager.STREAM_MUSIC) != 0) {
                    // Selama isolasi, jangan biarkan volume media menghidupkan kembali playback asli.
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
                }
                val sel = checkedDevices(outDevices, outToggles).firstOrNull { it != null }
                val id = when {
                    sel != null -> sel.id
                    (activeMask and AudioEngine.SRC_ROOT) != 0 -> pickRootOutputId()
                    else -> 0
                }
                val type = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .firstOrNull { it.id == id }?.type ?: AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                val idx = AudioIsolation.effectiveMusicVolume(this, am)
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val dbNow = am.getStreamVolumeDb(AudioManager.STREAM_MUSIC, idx, type)
                val dbMax = am.getStreamVolumeDb(AudioManager.STREAM_MUSIC, max, type)
                val compDb = (dbMax - dbNow).coerceIn(0f, 30f)
                if (!compDb.isNaN()) gain = 10.0.pow(compDb / 20.0).toFloat()
            } catch (e: Exception) {
                Log.w("DbxComp", "Kompensasi volume gagal dihitung", e)
            }
        }
        AudioEngine.nativeSetCaptureComp(gain)
    }

    // ---------- Audio ----------

    private fun applySourceUi() {
        val micOn = (srcMask and AudioEngine.SRC_MIC) != 0
        for (t in srcToggles) t.isEnabled = !running
        if (::shizukuToggle.isInitialized) shizukuToggle.isEnabled = !running
        for (t in inToggles) t.isEnabled = micOn && !running
        for (t in outToggles) t.isEnabled = !running
        stereoToggle.isEnabled = micOn && !running
    }

    /** Periksa Shizuku; tampilkan pesan bila belum siap. true = siap dipakai. */
    private fun checkShizuku(askPermission: Boolean): Boolean {
        val problem = ShizukuHelper.problem() ?: return true
        if (askPermission && ShizukuHelper.alive() && !ShizukuHelper.granted() && ShizukuHelper.request()) {
            Toast.makeText(this, "Izinkan DbxComp di dialog Shizuku", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, problem, Toast.LENGTH_LONG).show()
        }
        return false
    }

    private fun micPermNeeded() = (srcMask and (AudioEngine.SRC_MIC or AudioEngine.SRC_INT)) != 0

    private fun requestAndStart() {
        if (srcMask == 0) {
            Toast.makeText(this, "Nyalakan minimal satu sumber di tab Sumber", Toast.LENGTH_LONG).show()
            return
        }
        if ((srcMask and AudioEngine.SRC_INT) != 0 && Build.VERSION.SDK_INT < 29) {
            Toast.makeText(this, "Suara internal butuh Android 10 ke atas", Toast.LENGTH_LONG).show()
            return
        }
        if ((srcMask and AudioEngine.SRC_ROOT) != 0 && shizukuToggle.checked &&
            !checkShizuku(askPermission = true)
        ) {
            return
        }
        val need = ArrayList<String>()
        // Mic dan penangkap suara internal (AudioPlaybackCapture) butuh izin mikrofon; mode ROOT tidak.
        if (micPermNeeded() &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            need.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            need.add(Manifest.permission.POST_NOTIFICATIONS)  // opsional: untuk notifikasi layanan
        }
        if (need.isEmpty()) startAudio() else requestPermissions(need.toTypedArray(), REQ_PERM)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERM) return
        if (!micPermNeeded() ||
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) {
            startAudio()
        } else {
            Toast.makeText(this, "Izin mikrofon diperlukan", Toast.LENGTH_LONG).show()
        }
    }

    private fun startAudio() {
        if ((srcMask and AudioEngine.SRC_INT) != 0) {
            // Sumber B butuh izin tangkap suara (MediaProjection); mesin dimulai di onActivityResult.
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            @Suppress("DEPRECATION")
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
            return
        }
        startEngine(0, null)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_IMPORT) {
            handleImport(resultCode, data)
            return
        }
        if (requestCode == REQ_TREE) {
            handlePresetFolder(resultCode, data)
            return
        }
        if (requestCode == REQ_TREE_PETA) {
            handlePetaFolder(resultCode, data)
            return
        }
        if (requestCode != REQ_CAPTURE) return
        if (resultCode != RESULT_OK || data == null) {
            Toast.makeText(this, "Izin tangkap suara internal ditolak", Toast.LENGTH_LONG).show()
            return
        }
        startEngine(resultCode, data)
    }

    /** Output untuk sumber ROOT: harus perangkat tertentu agar tidak ikut dialihkan ke submix. */
    private fun pickRootOutputId(): Int {
        val chosen = checkedOutIds().firstOrNull { it != 0 } ?: 0
        if (chosen != 0) return chosen
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val prefer = intArrayOf(
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        )
        for (t in prefer) outs.firstOrNull { it.type == t }?.let { return it.id }
        return 0
    }

    private fun stopServices(mask: Int) {
        if ((mask and AudioEngine.SRC_MIC) != 0) stopService(Intent(this, MicService::class.java))
        if ((mask and AudioEngine.SRC_INT) != 0) stopService(Intent(this, CaptureService::class.java))
        if ((mask and AudioEngine.SRC_ROOT) != 0) stopService(Intent(this, RootCaptureService::class.java))
    }

    /** Mulai layanan latar untuk tiap sumber terpilih, lalu mesin audio dengan semua strip sekaligus. */
    private fun startEngine(projCode: Int, projData: Intent?) {
        val mask = srcMask
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val rate = am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 48000
        val inId = checkedInId()
        // Output: jalur utama = yang pertama menyala (sumber ROOT wajib perangkat tertentu);
        // sisanya (selain Default) menjadi cermin.
        val outIds = checkedOutIds()
        val outId = if ((mask and AudioEngine.SRC_ROOT) != 0) pickRootOutputId()
        else outIds.firstOrNull() ?: 0
        val mirrors = outIds.filter { it != 0 && it != outId }.take(3).toIntArray()

        // Pesan dari layanan tangkap. Kalau hanya satu sumber aktif dan sumber itu gagal, berhenti;
        // kalau ada sumber lain yang masih jalan, cukup beri tahu.
        CaptureService.listener = { msg ->
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            if (running && (activeMask and (activeMask - 1)) == 0) stopAudio()
        }

        try {
            if ((mask and AudioEngine.SRC_MIC) != 0) {
                // Layanan foreground bertipe microphone: syarat Android agar mic tetap aktif di latar.
                val micSvc = Intent(this, MicService::class.java)
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(micSvc) else startService(micSvc)
            }
            if ((mask and AudioEngine.SRC_INT) != 0) {
                val svc = Intent(this, CaptureService::class.java)
                    .putExtra(CaptureService.EXTRA_CODE, projCode)
                    .putExtra(CaptureService.EXTRA_DATA, projData)
                    .putExtra(CaptureService.EXTRA_RATE, rate)
                    .putExtra(CaptureService.EXTRA_TARGET_UID, SubMasterClient.targetUid)
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc) else startService(svc)
            }
            if ((mask and AudioEngine.SRC_ROOT) != 0) {
                val svc = Intent(this, RootCaptureService::class.java)
                    .putExtra(CaptureService.EXTRA_RATE, rate)
                    .putExtra(RootCaptureService.EXTRA_SHIZUKU, shizukuToggle.checked)
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc) else startService(svc)
            }
        } catch (e: Exception) {
            Log.w("DbxComp", "Layanan latar gagal dimulai", e)
        }

        val isolate = (mask and AudioEngine.SRC_INT) != 0 &&
            (mask and AudioEngine.SRC_ROOT) == 0 && isolationToggle.checked

        // v3.5.3: mode komunikasi dipasang SEBELUM stream dibuka, supaya tiap jalur (utama dan
        // jalur mic sendiri) langsung dibuka di rute akhirnya, bukan dipindah sistem di tengah jalan.
        var isolateOn = isolate
        if (isolateOn && !AudioIsolation.start(this)) {
            isolateOn = false
            Toast.makeText(this, "Isolasi suara asli gagal; mode biasa dipakai", Toast.LENGTH_LONG).show()
        }
        val lane = laneSpinner.selectedItemPosition.coerceAtLeast(0)
        latTick = 0
        latShown = false
        if (AudioEngine.nativeStart(inId, outId, stereoToggle.checked, mask, rate, isolateOn, lane, mirrors)) {
            if (mirrors.isNotEmpty()) {
                val ok = AudioEngine.nativeGetMirrorCount()
                if (ok < mirrors.size) {
                    Toast.makeText(
                        this, "Output tambahan: " + ok + " dari " + mirrors.size + " berhasil dibuka",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            // Tombol volume fisik HP -> "volume luar" (setelah titik rekam), bukan volume sistem.
            OuterVolume.onChanged = { db -> setters[AudioEngine.P_M_OUTVOL]?.invoke(db) }
            OuterVolume.start(this, gv(AudioEngine.P_M_OUTVOL))
            onStarted(mask)
        } else {
            if (AudioIsolation.active) AudioIsolation.stop(this)
            stopServices(mask)
            CaptureService.listener = null
            Toast.makeText(this, "Gagal membuka perangkat audio", Toast.LENGTH_LONG).show()
        }
    }

    private fun onStarted(mask: Int) {
        running = true
        activeMask = mask
        AudioEngine.isRunning = true
        AudioEngine.activeMask = mask
        KeepAlive.acquire(this)
        startButton.text = "STOP"
        handler.postDelayed({ refreshPhysVol() }, 700L)  // jalur volume berganti ke volume panggilan
        val micOn = (mask and AudioEngine.SRC_MIC) != 0
        val ch = if (micOn) AudioEngine.nativeGetInputChannels() else 2
        // Rekam A/B hanya bila mic mono adalah satu-satunya sumber.
        abToggle.isEnabled = mask == AudioEngine.SRC_MIC && ch < 2
        val parts = ArrayList<String>()
        if (micOn) {
            parts.add(
                when {
                    ch >= 2 -> "A mic stereo asli"
                    stereoToggle.checked -> "A mic mono (perangkat tidak memberi 2 channel)"
                    else -> "A mic mono"
                }
            )
        }
        if ((mask and AudioEngine.SRC_INT) != 0) parts.add("B internal HP")
        if ((mask and AudioEngine.SRC_ROOT) != 0) parts.add("C internal ROOT")
        channelText.text = "Input aktif: " + parts.joinToString(" + ")
        applySourceUi()
        // Pantau volume sistem untuk kompensasi strip B dan C.
        volObserver?.let { contentResolver.unregisterContentObserver(it) }
        volObserver = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                updateVolumeComp()
            }
        }
        contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, volObserver!!)
        updateVolumeComp()
        handler.removeCallbacks(ticker)
        handler.post(ticker)
        updateSpectrumState()
        askBatteryExemption()
    }

    /** Sekali saja: minta izin bebas pembatasan baterai agar sistem tidak mematikan audio di latar. */
    private fun askBatteryExemption() {
        try {
            if (prefs.getBoolean("battery_asked", false)) return
            val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            if (pm.isIgnoringBatteryOptimizations(packageName)) return
            prefs.edit().putBoolean("battery_asked", true).apply()
            android.app.AlertDialog.Builder(this)
                .setTitle("Agar audio tidak mati di latar belakang")
                .setMessage(
                    "Izinkan DbxComp berjalan tanpa pembatasan baterai. Tanpa ini, sistem " +
                        "kadang menghentikan input internal atau meter saat layar mati."
                )
                .setPositiveButton("Izinkan") { _, _ ->
                    try {
                        startActivity(
                            Intent(
                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                android.net.Uri.parse("package:$packageName")
                            )
                        )
                    } catch (_: Exception) {
                    }
                }
                .setNegativeButton("Nanti", null)
                .show()
        } catch (_: Exception) {
        }
    }

    private fun stopAudio() {
        recorder.stop()  // rekaman diselesaikan dulu di thread latar
        SubMasterClient.stop()  // v4.5: cabut mic virtual saat STOP supaya mic aplikasi lain kembali normal
        AudioEngine.nativeStop()
        if (AudioIsolation.active) AudioIsolation.stop(this)
        OuterVolume.onChanged = null
        OuterVolume.stop()
        handler.postDelayed({ refreshPhysVol() }, 300L)
        volObserver?.let { contentResolver.unregisterContentObserver(it) }
        volObserver = null
        AudioEngine.nativeSetCaptureComp(1f)
        stopServices(activeMask)
        CaptureService.listener = null
        running = false
        activeMask = 0
        AudioEngine.isRunning = false
        AudioEngine.activeMask = 0
        KeepAlive.release()
        startButton.text = "START"
        abToggle.isEnabled = true
        channelText.text = INPUT_IDLE
        applySourceUi()
        updateSpectrumState()
    }

    private fun activeSourceText(): String {
        val p = ArrayList<String>()
        if ((activeMask and AudioEngine.SRC_MIC) != 0) p.add("mikrofon / line-in / USB")
        if ((activeMask and AudioEngine.SRC_INT) != 0) p.add("suara internal HP")
        if ((activeMask and AudioEngine.SRC_ROOT) != 0) p.add("suara internal ROOT")
        return p.joinToString(" + ")
    }

    // ---------- Rekam ----------

    private fun toggleRecord() {
        if (recorder.isRecording) {
            recorder.stop()
            recordButton.text = "Simpan…"
            return
        }
        if (!running) {
            Toast.makeText(this, "Tekan START dulu, baru REKAM", Toast.LENGTH_SHORT).show()
            return
        }
        val rate = AudioEngine.nativeGetSampleRate()
        // Rekam terpisah hanya bila jalur mic benar-benar terpisah dari suara internal.
        val micOn = (activeMask and AudioEngine.SRC_MIC) != 0
        val internalOn = (activeMask and AudioEngine.SRC_MIC.inv()) != 0
        val split = splitRecToggle.checked && micOn && internalOn
        if (splitRecToggle.checked && !split) {
            Toast.makeText(
                this, "Rekam terpisah butuh Mic + suara internal (B atau C) ON. " +
                    "Direkam satu file.", Toast.LENGTH_LONG
            ).show()
        }
        recSplitNow = split
        AudioEngine.nativeSetRecordSplit(split)
        // Selalu WAV stereo: normal = (L, R) hasil; A/B (input mono) = (asli, hasil).
        AudioEngine.nativeSetRecordAB(!split && abToggle.checked && abToggle.isEnabled)
        if (recorder.start(rate, true, split)) {
            recordButton.text = if (split) "■ 00:00 · 2" else "■ 00:00"
            splitRecToggle.isEnabled = false  // jangan berubah di tengah rekaman
        } else {
            Toast.makeText(this, "Gagal membuat file rekaman", Toast.LENGTH_LONG).show()
        }
    }

    private fun onRecordingDone(location: String?) {
        recordButton.text = "● REK"
        splitRecToggle.isEnabled = true
        if (location != null) {
            val info = recorder.lastInfoLocation
            statusText.text = "Tersimpan: $location" + (if (info != null) "\nInfo: $info" else "")
            Toast.makeText(
                this, if (recSplitNow) "Rekaman tersimpan (2 file: vokal + musik)" else "Rekaman tersimpan",
                Toast.LENGTH_LONG
            ).show()
        } else {
            Toast.makeText(this, "Rekaman gagal disimpan", Toast.LENGTH_LONG).show()
        }
    }

    /** Potret setelan dan perangkat saat rekaman dimulai, untuk file info pendamping. */
    private fun recordingSnapshot(): JSONObject {
        val o = JSONObject()
        val app = JSONObject()
        app.put("nama", "DbxComp")
        app.put("versi", PresetStore.appVersion(this))
        o.put("app", app)
        o.put("device", PresetStore.deviceJson())

        val ch = AudioEngine.nativeGetInputChannels()
        val ab = abToggle.checked && abToggle.isEnabled
        val audio = JSONObject()
        audio.put("sumber", activeSourceText())
        audio.put("sampleRate", AudioEngine.nativeGetSampleRate())
        audio.put("inputChannel", ch)
        audio.put(
            "inputPerangkat",
            if ((activeMask and AudioEngine.SRC_MIC) != 0)
                describe(checkedDevices(inDevices, inToggles).firstOrNull())
            else "-"
        )
        audio.put("outputPerangkat", outputText())
        audio.put("rekamAB", ab)
        audio.put(
            "isiWav",
            if (recSplitNow) "rekam terpisah: file _vokal (mic olahan + master jalur mic) dan file _musik (suara internal setelah master utama)"
            else if (ab) "kiri = suara asli (setelah input gain), kanan = hasil olahan"
            else if (activeMask != AudioEngine.SRC_MIC) "kiri dan kanan = hasil Master (jumlah semua strip aktif)"
            else if (ch >= 2) "kiri dan kanan = hasil olahan stereo"
            else "mono: kiri dan kanan = hasil olahan"
        )
        o.put("audio", audio)
        o.put("params", PresetStore.paramsJson(values))
        // Setelan tiap strip dan master saat rekaman dimulai.
        val strips = JSONObject()
        val names = listOf("A_mic", "B_internal", "C_root")
        for (st in 0 until AudioEngine.STRIPS) {
            strips.put(names[st], PresetStore.paramsJson(if (st == curStrip) values else stripValues[st]))
        }
        o.put("strips", strips)
        val master = JSONObject()
        fun putM(key: String, id: Int) {
            val v = values[id]
            if (!v.isNaN()) master.put(key, v.toDouble())
        }
        putM("gain_db", AudioEngine.P_M_GAIN)
        putM("mute", AudioEngine.P_M_MUTE)
        putM("limiter_on", AudioEngine.P_M_LIM_ON)
        putM("ceiling_dbfs", AudioEngine.P_M_CEIL)
        o.put("master", master)
        return o
    }

    private fun formatTime(ms: Long): String {
        val s = ms / 1000
        return String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
    }

    // ---------- Preset ----------

    private fun parseValues(csv: String?): FloatArray? {
        if (csv == null) return null
        val parts = csv.split(",")
        // Toleran terhadap versi lama (parameter lebih sedikit): sisanya tetap default.
        if (parts.size > values.size) return null
        val out = FloatArray(values.size) { Float.NaN }
        for (i in parts.indices) {
            out[i] = parts[i].toFloatOrNull() ?: return null
        }
        return out
    }

    private fun formatValues(): String =
        values.joinToString(",") { String.format(Locale.US, "%.4f", it) }

    /** Pindahkan preset lama (tersimpan di dalam aplikasi) ke file, sekali saja. */
    private fun migrateOldPresets() {
        if (prefs.getBoolean("presets_migrated", false)) return
        val existing = DocStore.list(this, PresetStore.SUB)
        var ok = true
        for (key in prefs.all.keys.filter { it.startsWith("p_") }) {
            val name = key.removePrefix("p_")
            val vals = parseValues(prefs.getString(key, null)) ?: continue
            val fileName = PresetStore.fileNameFor(name)
            if (fileName in existing) continue
            val json = PresetStore.toJsonSingle(this, name, "dipindahkan dari penyimpanan lama", vals)
            if (DocStore.write(this, PresetStore.SUB, fileName, json.toString(2)) == null) ok = false
        }
        if (ok) prefs.edit().putBoolean("presets_migrated", true).apply()
    }

    private fun updateFolderStatus() {
        val label = DocStore.presetFolderLabel(this)
        if (label != null) {
            folderStatus.text = "Folder preset terhubung: $label"
            folderStatus.setTextColor(Color.rgb(110, 220, 140))
        } else {
            folderStatus.text = "Folder preset belum terhubung: preset dari instalasi lama tidak " +
                "terlihat. Tekan \"Hubungkan folder\"."
            folderStatus.setTextColor(Color.rgb(255, 190, 90))
        }
    }

    private fun pickPresetFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        intent.addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            DocStore.presetInitialUri()?.let { intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_TREE)
        } catch (e: Exception) {
            Toast.makeText(this, "Pemilih folder tidak tersedia di HP ini", Toast.LENGTH_LONG).show()
        }
    }

    private fun handlePresetFolder(resultCode: Int, data: Intent?) {
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) {
            Toast.makeText(this, "Folder tidak dipilih", Toast.LENGTH_SHORT).show()
            return
        }
        val n = DocStore.connectPresetFolder(this, uri)
        if (n < 0) {
            Toast.makeText(this, "Gagal menghubungkan folder", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(
                this, "Folder terhubung: ${DocStore.presetFolderLabel(this)} ($n preset)", Toast.LENGTH_LONG
            ).show()
        }
        refreshPresets()
    }

    private fun onDisconnectFolder() {
        if (!DocStore.presetFolderConnected(this)) {
            Toast.makeText(this, "Folder memang belum terhubung", Toast.LENGTH_SHORT).show()
            return
        }
        DocStore.disconnectPresetFolder(this)
        refreshPresets()
        Toast.makeText(this, "Folder dilepas (file tidak dihapus)", Toast.LENGTH_SHORT).show()
    }

    /** Sekali per instalasi: tawarkan menghubungkan folder saat tab Preset pertama dibuka. */
    private fun maybeAskPresetFolder() {
        if (DocStore.presetFolderConnected(this) || prefs.getBoolean("tree_asked", false)) return
        prefs.edit().putBoolean("tree_asked", true).apply()
        AlertDialog.Builder(this)
            .setTitle("Hubungkan folder preset?")
            .setMessage(
                "Supaya semua preset di Documents/DbxComp/Preset terlihat (termasuk buatan " +
                    "instalasi lama) dan Simpan menimpa file yang sama, bukan membuat \"nama (1)\".\n\n" +
                    "Di pemilih folder: buka folder Preset, tekan \"Gunakan folder ini\", lalu \"Izinkan\"."
            )
            .setPositiveButton("Hubungkan") { _, _ -> pickPresetFolder() }
            .setNegativeButton("Nanti", null)
            .show()
    }

    private fun refreshPresets(select: String? = null) {
        updateFolderStatus()
        presetFiles = DocStore.list(this, PresetStore.SUB).filter {
            it != PresetStore.NETRAL_FILE && !it.endsWith(PetaStore.PETA_EXT) && !it.endsWith(PetaStore.EQ_EXT)
        }
        val shown = listOf(PresetStore.NETRAL) + presetFiles.map { PresetStore.nameFromFile(it) }
        presetSpinner.adapter = spinnerAdapter(shown)
        if (select != null) presetSpinner.setSelection(shown.indexOf(select).coerceAtLeast(0))
    }

    /** Nama file preset terpilih, atau null untuk Netral bawaan. */
    private fun selectedFile(): String? =
        presetFiles.getOrNull(presetSpinner.selectedItemPosition - 1)

    private fun applyPreset(vals: FloatArray) {
        for (id in vals.indices) {
            if (id == AudioEngine.P_BYPASS || id == AudioEngine.P_GATE_L ||
                id == AudioEngine.P_GATE_R || id == AudioEngine.P_MONITOR || vals[id].isNaN()
            ) continue
            setters[id]?.invoke(vals[id])
        }
        saveCurrentToStrip()
        updateStripButtons()
        refreshSummary()
    }

    /** Terapkan preset global: semua strip, master, EQ, dan (bila START tidak aktif) sumber. */
    private fun applyScene(p: PresetStore.Parsed) {
        saveCurrentToStrip()
        for (st in 0 until AudioEngine.STRIPS) {
            for (id in 0 until AudioEngine.P_STRIP) {
                if (AudioEngine.isGlobal(id) || id == AudioEngine.P_GATE_L || id == AudioEngine.P_GATE_R) continue
                val v = p.strips[st][id]
                if (v.isNaN()) continue
                stripValues[st][id] = v
                if (st == curStrip) setters[id]?.invoke(v) else AudioEngine.setParam(st, id, v)
            }
        }
        for (id in AudioEngine.P_STRIP until AudioEngine.P_COUNT) {
            val v = p.globals[id]
            if (!v.isNaN()) setters[id]?.invoke(v)
        }
        if (p.mask >= 0 && !running) {
            srcMask = p.mask
            prefs.edit().putInt("src_mask", srcMask).apply()
            for (i in srcToggles.indices) srcToggles[i].checked = (srcMask and (1 shl i)) != 0
            applySourceUi()
            ensureActiveStrip()
        }
        saveCurrentToStrip()
        updateStripButtons()
        refreshSummary()
    }

    private fun applyParsed(p: PresetStore.Parsed) {
        if (p.scene) applyScene(p) else applyPreset(p.strips[0])
    }

    private fun onLoadClicked() {
        val file = selectedFile()
        if (file == null) {
            applyScene(PresetStore.neutralScene())
            Toast.makeText(this, "Preset Netral dimuat (semua strip)", Toast.LENGTH_SHORT).show()
            return
        }
        val text = DocStore.read(this, PresetStore.SUB, file)
        val parsed = if (text != null) PresetStore.parse(text) else null
        if (parsed == null) {
            Toast.makeText(this, "Preset rusak atau tidak cocok", Toast.LENGTH_SHORT).show()
            return
        }
        applyParsed(parsed)
        val note = if (parsed.scene && running && parsed.mask >= 0 && parsed.mask != srcMask) {
            " (pilihan sumber tidak diubah karena START aktif)"
        } else if (!parsed.scene) {
            " (preset lama: dimuat ke strip terpilih)"
        } else ""
        Toast.makeText(this, "Preset dimuat: ${PresetStore.nameFromFile(file)}$note", Toast.LENGTH_LONG).show()
    }

    private fun onSaveClicked() {
        val current = selectedFile()?.let { PresetStore.nameFromFile(it) }
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        val nameIn = EditText(this)
        nameIn.inputType = InputType.TYPE_CLASS_TEXT
        nameIn.hint = "Nama preset"
        nameIn.setText(current ?: "Preset 1")
        val noteIn = EditText(this)
        noteIn.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        noteIn.hint = "Catatan (opsional): mic, jarak, tujuan"
        box.addView(nameIn)
        box.addView(noteIn)
        AlertDialog.Builder(this)
            .setTitle("Simpan preset")
            .setView(box)
            .setPositiveButton("Simpan") { _, _ ->
                val name = nameIn.text.toString().trim()
                if (name.isEmpty()) {
                    Toast.makeText(this, "Nama tidak boleh kosong", Toast.LENGTH_SHORT).show()
                } else if (name == PresetStore.NETRAL || name == "Netral") {
                    Toast.makeText(this, "Nama itu dipakai preset bawaan", Toast.LENGTH_SHORT).show()
                } else {
                    saveCurrentToStrip()
                    val json = PresetStore.toJson(
                        this, name, noteIn.text.toString().trim(), stripValues, values, srcMask
                    )
                    val fileName = PresetStore.fileNameFor(name)
                    val loc = DocStore.write(this, PresetStore.SUB, fileName, json.toString(2))
                    if (loc == null) {
                        Toast.makeText(this, "Gagal menyimpan preset", Toast.LENGTH_LONG).show()
                    } else {
                        refreshPresets(PresetStore.nameFromFile(fileName))
                        Toast.makeText(this, "Preset disimpan: $loc", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun onDeleteClicked() {
        val file = selectedFile()
        if (file == null) {
            Toast.makeText(this, "Preset Netral bawaan tidak bisa dihapus", Toast.LENGTH_SHORT).show()
            return
        }
        val name = PresetStore.nameFromFile(file)
        AlertDialog.Builder(this)
            .setTitle("Hapus preset?")
            .setMessage(name)
            .setPositiveButton("Hapus") { _, _ ->
                if (DocStore.delete(this, PresetStore.SUB, file)) {
                    refreshPresets()
                    Toast.makeText(this, "Preset dihapus: $name", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Gagal menghapus preset", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun onShareClicked() {
        val file = selectedFile()
        val fileName: String
        val text: String
        if (file == null) {
            // Netral bawaan: buat filenya dulu supaya bisa dibagikan.
            val n = PresetStore.neutralScene()
            val json = PresetStore.toJson(this, "Netral", n.note, n.strips, n.globals, -1)
            text = json.toString(2)
            fileName = PresetStore.NETRAL_FILE
            DocStore.write(this, PresetStore.SUB, fileName, text)
        } else {
            val read = DocStore.read(this, PresetStore.SUB, file)
            if (read == null) {
                Toast.makeText(this, "Preset tidak bisa dibaca", Toast.LENGTH_SHORT).show()
                return
            }
            text = read
            fileName = file
        }
        try {
            DocStore.share(this, PresetStore.SUB, fileName, text)
        } catch (e: Exception) {
            Toast.makeText(this, "Tidak ada aplikasi untuk berbagi", Toast.LENGTH_LONG).show()
        }
    }

    private fun onImportClicked() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "*/*"
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_IMPORT)
    }

    private fun handleImport(resultCode: Int, data: Intent?) {
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        val text: String? = try {
            val input = contentResolver.openInputStream(uri)
            if (input == null) null else input.use { String(it.readBytes(), Charsets.UTF_8) }
        } catch (e: Exception) {
            null
        }
        val parsed = if (text != null) PresetStore.parse(text) else null
        if (text == null || parsed == null) {
            Toast.makeText(this, "File itu bukan preset DbxComp yang valid", Toast.LENGTH_LONG).show()
            return
        }
        var name = parsed.name.trim()
        if (name.isEmpty()) name = "Preset impor"
        if (name == PresetStore.NETRAL || name == "Netral") name = "Netral impor"
        val fileName = PresetStore.fileNameFor(name)
        // Isi file asli disimpan apa adanya, termasuk catatan dan info perangkat.
        val loc = DocStore.write(this, PresetStore.SUB, fileName, text)
        if (loc == null) {
            Toast.makeText(this, "Gagal menyimpan preset impor", Toast.LENGTH_LONG).show()
        } else {
            refreshPresets(PresetStore.nameFromFile(fileName))
            Toast.makeText(this, "Preset diimpor: $name", Toast.LENGTH_LONG).show()
        }
    }

    // ---------- Strip A / B / C ----------

    /**
     * v3.9: baris ketiga = tombol tab Strip lalu A / B / C. Tiap A / B / C punya tombol mute mini
     * (M). Strip yang sumbernya tidak dinyalakan di tab Sumber tidak bisa disentuh.
     */
    /**
     * v4.2: tombol menyala lebih terang selama disentuh (lapisan putih tembus pandang di atas
     * tombol, warna asli tombol tidak diubah). Tidak menelan sentuhan: klik tetap jalan.
     */
    private fun addPressGlow(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> view.foreground = ColorDrawable(Color.argb(90, 255, 255, 255))
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.foreground = null
            }
            false
        }
    }

    private fun buildStripSelector(): LinearLayout {
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setBackgroundColor(C_STRIP)
        bar.setPadding(dp(6), 0, dp(6), dp(6))
        val stripTab = tabLabel("Strip")
        stripTab.textSize = 11f
        stripTab.setOnClickListener { selectTab(TAB_STRIP) }
        tabButtons[TAB_STRIP] = stripTab
        addPressGlow(stripTab)
        val lpTab = LinearLayout.LayoutParams(dp(54), dp(46))
        lpTab.rightMargin = dp(4)
        bar.addView(stripTab, lpTab)
        for (i in 0 until AudioEngine.STRIPS) {
            val box = LinearLayout(this)
            box.orientation = LinearLayout.HORIZONTAL
            box.gravity = Gravity.CENTER_VERTICAL
            box.isClickable = true
            box.setOnClickListener { if (stripActive(i)) switchStrip(i) }
            val t = TextView(this)
            t.textSize = 11f
            t.gravity = Gravity.CENTER
            t.typeface = Typeface.DEFAULT_BOLD
            t.maxLines = 2
            t.setLineSpacing(0f, 0.92f)
            box.addView(t, LinearLayout.LayoutParams(0, MATCH, 1f))
            val m = TextView(this)
            m.text = "M"
            m.textSize = 11f
            m.gravity = Gravity.CENTER
            m.typeface = Typeface.DEFAULT_BOLD
            m.setOnClickListener { if (stripActive(i)) setStripMute(i, !isMuted(i)) }
            m.textSize = 13f
            addPressGlow(m)
            addPressGlow(box)
            val lpM = LinearLayout.LayoutParams(dp(40), dp(38))
            lpM.rightMargin = dp(3)
            box.addView(m, lpM)
            val lp = LinearLayout.LayoutParams(0, dp(46), 1f)
            lp.leftMargin = dp(2)
            lp.rightMargin = dp(2)
            bar.addView(box, lp)
            stripButtons.add(box)
            stripLabels.add(t)
            stripMutes.add(m)
        }
        updateStripButtons()
        return bar
    }

    private fun stripActive(st: Int) = (srcMask and (1 shl st)) != 0

    private fun isMuted(st: Int): Boolean {
        val v = if (st == curStrip) values[AudioEngine.P_MUTE] else stripValues[st][AudioEngine.P_MUTE]
        return !v.isNaN() && v > 0.5f
    }

    /** Mute strip [st] dari tombol mini, termasuk strip yang tidak sedang dipilih. */
    private fun setStripMute(st: Int, on: Boolean) {
        val v = if (on) 1f else 0f
        if (st == curStrip) {
            setters[AudioEngine.P_MUTE]?.invoke(v)  // ikut memperbarui tombol MUTE di tab Strip
            saveCurrentToStrip()
        } else {
            stripValues[st][AudioEngine.P_MUTE] = v
            AudioEngine.setParam(st, AudioEngine.P_MUTE, v)
        }
        updateStripButtons()
    }

    /** Bila strip terpilih sumbernya dimatikan, pindah ke strip pertama yang aktif. */
    private fun ensureActiveStrip() {
        if (stripActive(curStrip)) return
        for (st in 0 until AudioEngine.STRIPS) {
            if (stripActive(st)) {
                switchStrip(st)
                return
            }
        }
    }

    /** Tanda tiap tombol strip: terpilih, sumbernya dinyalakan (bingkai hijau), atau di-mute. */
    private fun updateStripButtons() {
        for (i in stripButtons.indices) {
            val box = stripButtons[i]
            val t = stripLabels[i]
            val m = stripMutes[i]
            val sel = i == curStrip
            val on = stripActive(i)
            val muted = isMuted(i)
            t.text = stripNames[i].replace("  ", "\n")  // huruf di atas, nama di bawah: tidak berdesakan
            t.setTextColor(
                when {
                    !on -> Color.rgb(90, 100, 110)
                    sel -> Color.WHITE
                    else -> Color.rgb(200, 210, 220)
                }
            )
            val bg = GradientDrawable()
            bg.cornerRadius = dp(8).toFloat()
            bg.setColor(if (sel) Color.rgb(38, 66, 96) else Color.rgb(24, 30, 36))
            bg.setStroke(
                dp(if (on) 2 else 1),
                if (on) Color.rgb(46, 204, 113) else Color.rgb(50, 60, 70)
            )
            box.background = bg
            box.alpha = if (on) 1f else 0.45f
            box.isEnabled = on
            m.isEnabled = on
            val mb = GradientDrawable()
            mb.cornerRadius = dp(5).toFloat()
            if (muted) {
                mb.setColor(Color.rgb(220, 60, 50))
                mb.setStroke(dp(1), Color.rgb(255, 150, 140))
                m.setTextColor(Color.WHITE)
            } else {
                mb.setColor(Color.rgb(34, 40, 38))
                mb.setStroke(dp(1), Color.rgb(80, 92, 86))
                m.setTextColor(Color.rgb(150, 160, 155))
            }
            m.background = mb
        }
    }

    /** Salin nilai kerja (strip terpilih) ke penyimpanan strip itu. Parameter global dilewati. */
    private fun saveCurrentToStrip() {
        for (id in 0 until AudioEngine.P_STRIP) {
            if (AudioEngine.isGlobal(id) || values[id].isNaN()) continue
            stripValues[curStrip][id] = values[id]
        }
    }

    private fun switchStrip(n: Int) {
        if (n == curStrip) return
        saveCurrentToStrip()
        curStrip = n
        for (k in eqBoxes.indices) eqBoxes[k].visibility = if (k == n) View.VISIBLE else View.GONE
        for (k in 0 until AudioEngine.STRIPS) {  // v4.3: Skala dan Multiband per strip
            mbBoxes[k]?.visibility = if (k == n) View.VISIBLE else View.GONE
            scaleBoxes[k]?.visibility = if (k == n) View.VISIBLE else View.GONE
        }
        compOnToggle.checked = values[AudioEngine.conId(n)] > 0.5f
        for (id in 0 until AudioEngine.P_STRIP) {
            if (AudioEngine.isGlobal(id)) continue
            val v = stripValues[n][id]
            if (v.isNaN()) continue
            setters[id]?.invoke(v)  // memperbarui kontrol di layar dan strip native yang sama
        }
        updateStripButtons()
        refreshSummary()
        meterIn.value = -60f
        meterGr.value = 0f
    }

    /** Kirim semua nilai tiap strip dan parameter global ke mesin native (sekali, saat dibuka). */
    private fun pushAll() {
        for (st in 0 until AudioEngine.STRIPS) {
            for (id in 0 until AudioEngine.P_STRIP) {
                if (AudioEngine.isGlobal(id)) continue
                val v = if (st == curStrip) values[id] else stripValues[st][id]
                if (!v.isNaN()) AudioEngine.setParam(st, id, v)
            }
        }
        for (id in 0 until AudioEngine.P_COUNT) {
            if (AudioEngine.isGlobal(id) && !values[id].isNaN()) AudioEngine.setParam(0, id, values[id])
        }
    }

    // ---------- v4.0 Peta suara ----------

    private fun buildPetaGroups(page: LinearLayout) {
        val gp = group(
            page, "Peta suara",
            "Peta = karakter nada suara (tebal di mana, tipis di mana), bukan keras-pelannya.\n\n" +
                "Titik intip: A / B / C (asli) = suara sumber itu tepat setelah Input gain dan Mute, " +
                "SEBELUM semua olahan (high-pass, tone, skala, compressor, EQ, limiter). Master (hasil) " +
                "= hasil akhir di titik rekam.\n\n" +
                "Toska = sidik: rata-rata sekitar 3 detik terakhir; saat hening tidak dihitung, jadi " +
                "jeda tidak merusak sidik. Sumbu dB RELATIF: garis 0 = rata-rata pita 40 Hz - 14 kHz. " +
                "Pink noise (desis yang seimbang di telinga) tampil datar.\n" +
                "Tampilan luas = 15 batang, persis pembagian 15 fader EQ. Tampilan detail = kurva halus " +
                "untuk melihat lekuk kecil di antara fader.\n" +
                "Putih putus-putus = garis kemiringan: turun ke kanan = gelap/hangat, naik = terang. " +
                "Angkanya dalam dB per oktaf (50 Hz - 12 kHz).\n" +
                "Kuning = bentuk 15 fader EQ strip itu di sumbu yang sama (0 = fader di tengah). Pudar " +
                "bila EQ strip itu OFF. Tidak tampil untuk titik Master.\n" +
                "Oranye / ungu = peta tersimpan yang ditumpuk (Perpustakaan, tombol Tumpuk).\n\n" +
                "Tangkap: tekan untuk mulai, tekan lagi untuk selesai, lalu beri nama. Yang tersimpan = " +
                "rata-rata seluruh bunyi selama menangkap (hening tidak dihitung). Peta hanya bekerja " +
                "selama Monitor grafik ON dan tab ini terbuka; pindah tab = tangkapan berhenti sementara."
        )
        gp.addView(label("Titik intip", 12f))
        val titikSpinner = Spinner(this)
        styleSpinner(titikSpinner)
        titikSpinner.adapter = spinnerAdapter(PetaStore.TITIK)
        petaTitik = prefs.getInt("peta_titik", 0).coerceIn(0, 3)
        titikSpinner.setSelection(petaTitik)
        titikSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (pos == petaTitik) return
                if (sidik.capturing) {
                    sidik.cancelCapture()
                    capButton.text = "● Tangkap"
                    Toast.makeText(this@MainActivity, "Titik intip diganti: tangkapan dibatalkan", Toast.LENGTH_SHORT).show()
                }
                petaTitik = pos
                prefs.edit().putInt("peta_titik", pos).apply()
                sidik.reset()
                updatePetaView()
            }

            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        gp.addView(titikSpinner, LinearLayout.LayoutParams(MATCH, WRAP))

        petaView = PetaView(this)
        petaView.detailMode = prefs.getBoolean("peta_detail", false)
        petaView.showEq = prefs.getBoolean("peta_eq", true)
        petaView.showSlope = prefs.getBoolean("peta_slope", true)
        val lpV = LinearLayout.LayoutParams(MATCH, WRAP)
        lpV.topMargin = dp(8)
        gp.addView(petaView, lpV)
        gp.addView(label("Toska = sidik · Putih = kemiringan · Kuning = fader EQ · Oranye/ungu = tumpukan", 11f))

        val det = LedToggle(this)
        det.checked = petaView.detailMode
        det.onChange = { on -> petaView.detailMode = on; prefs.edit().putBoolean("peta_detail", on).apply() }
        addToggleRow(gp, "Tampilan detail", det)
        val eqT = LedToggle(this)
        eqT.checked = petaView.showEq
        eqT.onChange = { on -> petaView.showEq = on; prefs.edit().putBoolean("peta_eq", on).apply() }
        addToggleRow(gp, "Bentuk fader EQ", eqT)
        val slT = LedToggle(this)
        slT.checked = petaView.showSlope
        slT.onChange = { on -> petaView.showSlope = on; prefs.edit().putBoolean("peta_slope", on).apply() }
        addToggleRow(gp, "Garis kemiringan", slT)

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(0, dp(6), 0, 0)
        capButton = smallButton("● Tangkap", Color.rgb(110, 30, 34))
        capButton.textSize = 14f
        capButton.setOnClickListener { onCaptureClicked() }
        row.addView(capButton, LinearLayout.LayoutParams(0, dp(44), 1f))
        val rs = smallButton("Ulang sidik", C_BTN)
        rs.setOnClickListener { sidik.reset(); updatePetaView() }
        val lpR = LinearLayout.LayoutParams(0, dp(44), 1f)
        lpR.leftMargin = dp(6)
        row.addView(rs, lpR)
        gp.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))

        // ---- Perpustakaan ----
        val gl = group(
            page, "Perpustakaan peta",
            "Peta tersimpan di folder Documents/DbxComp/Peta (file \"nama.peta.json\"), terpisah dari " +
                "folder Preset. Sub preset EQ (tab Tone) juga disimpan di folder ini (\"nama.eq.json\").\n\n" +
                "Hubungkan folder Peta supaya semua file di sana terlihat walau aplikasi dipasang ulang, " +
                "dan menyimpan dengan nama sama menimpa file yang sama (bukan \"nama (1)\"). Di pemilih " +
                "folder pilih folder DbxComp (folder Peta dibuat otomatis bila belum ada) atau folder Peta, " +
                "lalu \"Gunakan folder ini\" + \"Izinkan\".\n\n" +
                "Tumpuk = tampilkan peta terpilih di atas sidik untuk dibandingkan (maksimal 2; ketuk lagi " +
                "untuk melepas). Info = isi peta dalam angka."
        )
        petaFolderStatus = TextView(this)
        petaFolderStatus.textSize = 12f
        petaFolderStatus.setPadding(0, dp(2), 0, dp(4))
        gl.addView(petaFolderStatus)
        buttonRow(
            gl,
            "Hubungkan folder Peta" to { pickPetaFolder() },
            "Lepas" to { onDisconnectPetaFolder() }
        )
        petaSpinner = Spinner(this)
        styleSpinner(petaSpinner)
        gl.addView(petaSpinner, LinearLayout.LayoutParams(MATCH, WRAP))
        buttonRow(
            gl,
            "Tumpuk" to { onOverlayClicked() },
            "Kosongkan tumpukan" to { petaView.overlays.clear(); petaView.invalidate() }
        )
        buttonRow(
            gl,
            "Info" to { onPetaInfo() },
            "Bagikan" to { onPetaShare() },
            "Hapus" to { onPetaDelete() }
        )

        // ---- Jadikan EQ ----
        val ge = group(
            page, "Jadikan EQ",
            "Mengubah fader EQ 15 pita strip titik intip (A, B, atau C) supaya karakter sumber itu " +
                "MENDEKATI peta acuan yang dipilih di Perpustakaan.\n\n" +
                "Cara hitung: selisih acuan dikurangi sidik saat ini, per pita. Selisih rata-ratanya " +
                "dibuang (keras total tidak berubah), dikali Kekuatan, dibatasi Batas per pita, lalu " +
                "ditambahkan ke posisi fader sekarang. EQ strip itu dinyalakan.\n\n" +
                "Putar suara sumber itu dulu minimal 10 detik supaya sidiknya mantap. Sebelum dipasang " +
                "muncul daftar perubahan per pita untuk diperiksa. Urungkan = kembalikan fader ke posisi " +
                "sebelum Jadikan EQ terakhir.\n\n" +
                "Ini hanya keseimbangan nada; gerak dinamis dan rasa tetap urusan telinga."
        )
        petaStrength = prefs.getFloat("peta_strength", 0.6f).coerceIn(0f, 1f)
        petaLimit = prefs.getFloat("peta_limit", 6f).coerceIn(1f, 12f)
        localSlider(ge, "Kekuatan", 0f, 100f, petaStrength * 100f, "%", 0) { v ->
            petaStrength = v / 100f
            prefs.edit().putFloat("peta_strength", petaStrength).apply()
        }
        localSlider(ge, "Batas per pita", 1f, 12f, petaLimit, "dB", 1) { v ->
            petaLimit = v
            prefs.edit().putFloat("peta_limit", v).apply()
        }
        buttonRow(
            ge,
            "Jadikan EQ" to { onMakeEq() },
            "Urungkan" to { onUndoEq() }
        )
    }

    /** Fader lokal (tidak terikat parameter mesin) untuk setelan Peta. */
    private fun localSlider(
        parent: LinearLayout, name: String, lo: Float, hi: Float, start: Float, unit: String,
        decimals: Int, onChange: (Float) -> Unit
    ) {
        val tv = TextView(this)
        tv.setTextColor(Color.WHITE)
        tv.textSize = 14f
        tv.setPadding(0, dp(8), 0, 0)
        val fader = FaderView(this)
        fun fmt(v: Float) = String.format(Locale.US, "%.${decimals}f", v)
        fun show(v: Float) {
            tv.text = "$name: ${fmt(v)} $unit"
            fader.valueText = fmt(v)
        }
        val raw = faderTicks(lo, hi, false).map { (v, t) -> (v - lo) / (hi - lo) to t }
        val ticks = ArrayList<Pair<Float, String>>()
        for (t in raw) if (ticks.isEmpty() || t.first - ticks.last().first >= 0.09f) ticks.add(t)
        fader.ticks = ticks
        fader.progress = ((start - lo) / (hi - lo) * 1000f).roundToInt()
        show(start)
        fader.onUserChange = { p ->
            val step = 10.0.pow(-decimals.toDouble()).toFloat()
            val v = ((lo + (hi - lo) * p / 1000f) / step).roundToInt() * step
            show(v)
            onChange(v)
        }
        parent.addView(tv, LinearLayout.LayoutParams(MATCH, WRAP))
        parent.addView(fader, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    /** Posisi fader EQ 15 pita strip [st] saat ini (NaN = 0). */
    private fun eqBandsOf(st: Int): FloatArray = FloatArray(PetaStore.BANDS) { b ->
        val v = values[AudioEngine.seqId(st, b + 1)]
        if (v.isNaN()) 0f else v
    }

    private fun eqOnOf(st: Int): Boolean = values[AudioEngine.seqId(st, 0)] > 0.5f

    private fun setEq(st: Int, on: Boolean, bands: FloatArray) {
        for (b in 0 until PetaStore.BANDS) {
            setters[AudioEngine.seqId(st, b + 1)]?.invoke(bands[b].coerceIn(-12f, 12f))
        }
        setters[AudioEngine.seqId(st, 0)]?.invoke(if (on) 1f else 0f)
    }

    private fun updatePetaView() {
        if (!::petaView.isInitialized) return
        val lv = sidik.live()
        petaView.live = lv
        if (petaTitik in 0..2) {
            petaView.eqOn = eqOnOf(petaTitik)
            petaView.eq = eqBandsOf(petaTitik)
        } else {
            petaView.eq = null
        }
        petaView.badge = if (sidik.capturing) {
            "● TANGKAP ${formatTime(System.currentTimeMillis() - capStartMs)} · bunyi ${sidik.capFrames / 15} dtk"
        } else null
        petaView.message = when {
            !specToggle.checked -> "Nyalakan Monitor grafik (kotak di atas)"
            !running -> "Tekan START dulu"
            petaTitik in 0..2 && !stripActive(petaTitik) -> "Sumber ${PetaStore.TITIK_SHORT[petaTitik]} tidak aktif"
            lv == null -> "Menunggu bunyi..."
            else -> null
        }
    }

    private fun onCaptureClicked() {
        if (!sidik.capturing) {
            if (!specActive) {
                Toast.makeText(this, "Nyalakan Monitor grafik dan START dulu", Toast.LENGTH_LONG).show()
                return
            }
            sidik.startCapture()
            capStartMs = System.currentTimeMillis()
            capButton.text = "■ Selesai"
            updatePetaView()
            return
        }
        val seconds = sidik.capFrames / 15f
        val res = sidik.stopCapture()
        capButton.text = "● Tangkap"
        updatePetaView()
        if (res == null) {
            Toast.makeText(this, "Tidak ada bunyi yang tertangkap", Toast.LENGTH_LONG).show()
            return
        }
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        val info = TextView(this)
        info.text = String.format(
            Locale.US, "Titik %s · bunyi %.0f dtk · miring %+.1f dB/okt (%s)",
            PetaStore.TITIK_SHORT[petaTitik], seconds, res.third, PetaStore.slopeWord(res.third)
        )
        info.textSize = 12f
        box.addView(info)
        val nameIn = EditText(this)
        nameIn.inputType = InputType.TYPE_CLASS_TEXT
        nameIn.hint = "Nama peta (mis. vokal keroncong lama)"
        val noteIn = EditText(this)
        noteIn.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        noteIn.hint = "Catatan (opsional): lagu, penyanyi, rasa"
        box.addView(nameIn)
        box.addView(noteIn)
        val titik = petaTitik
        AlertDialog.Builder(this)
            .setTitle("Simpan peta")
            .setView(box)
            .setPositiveButton("Simpan") { _, _ ->
                val name = nameIn.text.toString().trim()
                if (name.isEmpty()) {
                    Toast.makeText(this, "Nama kosong: peta tidak disimpan", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val peta = PetaStore.Peta(
                    name, noteIn.text.toString().trim(), titik, PresetStore.nowIso(), seconds,
                    res.first, res.second, res.third
                )
                val file = PetaStore.petaFile(name)
                fun doSave() {
                    val loc = DocStore.write(this, PetaStore.SUB, file, PetaStore.petaJson(this, peta).toString(2))
                    if (loc == null) {
                        Toast.makeText(this, "Gagal menyimpan peta", Toast.LENGTH_LONG).show()
                    } else {
                        refreshPetaList(file)
                        Toast.makeText(this, "Peta disimpan: $loc", Toast.LENGTH_LONG).show()
                    }
                }
                if (petaFiles.contains(file)) {
                    AlertDialog.Builder(this)
                        .setTitle("Timpa peta \"$name\"?")
                        .setPositiveButton("Timpa") { _, _ -> doSave() }
                        .setNegativeButton("Batal", null)
                        .show()
                } else doSave()
            }
            .setNegativeButton("Buang", null)
            .show()
    }

    private fun refreshPetaList(select: String? = null) {
        if (!::petaSpinner.isInitialized) return
        val label = DocStore.folderLabel(this, PetaStore.SUB)
        if (label != null) {
            petaFolderStatus.text = "Folder Peta terhubung: $label"
            petaFolderStatus.setTextColor(Color.rgb(110, 220, 140))
        } else {
            petaFolderStatus.text = "Folder Peta belum terhubung (peta tetap tersimpan, tapi tidak " +
                "terlihat lagi setelah pasang ulang). Tekan \"Hubungkan folder Peta\"."
            petaFolderStatus.setTextColor(Color.rgb(255, 190, 90))
        }
        val keep = select ?: selectedPeta()
        petaFiles = PetaStore.listPeta(this)
        val shown = if (petaFiles.isEmpty()) listOf("(belum ada peta)") else petaFiles.map { PetaStore.nameOfPeta(it) }
        petaSpinner.adapter = spinnerAdapter(shown)
        val idx = if (keep == null) -1 else petaFiles.indexOf(keep)
        if (idx >= 0) petaSpinner.setSelection(idx)
    }

    private fun selectedPeta(): String? =
        if (!::petaSpinner.isInitialized) null else petaFiles.getOrNull(petaSpinner.selectedItemPosition)

    private fun readSelectedPeta(): PetaStore.Peta? {
        val f = selectedPeta()
        if (f == null) {
            Toast.makeText(this, "Belum ada peta terpilih", Toast.LENGTH_SHORT).show()
            return null
        }
        val p = PetaStore.readPeta(this, f)
        if (p == null) Toast.makeText(this, "Peta tidak bisa dibaca", Toast.LENGTH_LONG).show()
        return p
    }

    private fun onOverlayClicked() {
        val p = readSelectedPeta() ?: return
        val ov = petaView.overlays
        val i = ov.indexOfFirst { it.name == p.name && it.date == p.date }
        if (i >= 0) {
            ov.removeAt(i)
        } else {
            if (ov.size >= 2) ov.removeAt(0)
            ov.add(p)
        }
        petaView.invalidate()
    }

    private fun onPetaInfo() {
        val p = readSelectedPeta() ?: return
        val sb = StringBuilder()
        sb.append("Titik: ${PetaStore.TITIK[p.titik.coerceIn(0, 3)]}\n")
        sb.append("Tanggal: ${p.date}\n")
        sb.append(String.format(Locale.US, "Bunyi terhitung: %.0f dtk\n", p.seconds))
        sb.append(String.format(Locale.US, "Kemiringan: %+.1f dB/okt (%s)\n", p.slope, PetaStore.slopeWord(p.slope)))
        if (p.note.isNotEmpty()) sb.append("Catatan: ${p.note}\n")
        sb.append("\n15 pita (relatif, 0 = rata-rata):\n")
        val names = listOf("20", "40", "80", "160", "250", "400", "630", "1k", "1k6", "2k5", "4k", "6k3", "10k", "14k", "20k")
        for (b in 0 until PetaStore.BANDS) {
            sb.append(String.format(Locale.US, "%6s Hz  %+6.1f dB\n", names[b], p.bands[b]))
        }
        val tv = TextView(this)
        tv.text = sb.toString()
        tv.typeface = Typeface.MONOSPACE
        tv.textSize = 12f
        tv.setTextIsSelectable(true)
        tv.setPadding(dp(20), dp(8), dp(20), 0)
        AlertDialog.Builder(this).setTitle(p.name).setView(tv).setPositiveButton("Tutup", null).show()
    }

    private fun onPetaShare() {
        val f = selectedPeta() ?: run {
            Toast.makeText(this, "Belum ada peta terpilih", Toast.LENGTH_SHORT).show()
            return
        }
        val text = DocStore.read(this, PetaStore.SUB, f) ?: run {
            Toast.makeText(this, "Peta tidak bisa dibaca", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            DocStore.share(this, PetaStore.SUB, f, text)
        } catch (e: Exception) {
            Toast.makeText(this, "Tidak ada aplikasi untuk berbagi", Toast.LENGTH_LONG).show()
        }
    }

    private fun onPetaDelete() {
        val f = selectedPeta() ?: run {
            Toast.makeText(this, "Belum ada peta terpilih", Toast.LENGTH_SHORT).show()
            return
        }
        val name = PetaStore.nameOfPeta(f)
        AlertDialog.Builder(this)
            .setTitle("Hapus peta?")
            .setMessage(name)
            .setPositiveButton("Hapus") { _, _ ->
                if (DocStore.delete(this, PetaStore.SUB, f)) {
                    petaView.overlays.removeAll { it.name == name }
                    petaView.invalidate()
                    refreshPetaList()
                    Toast.makeText(this, "Peta dihapus: $name", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Gagal menghapus peta", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun onMakeEq() {
        val st = petaTitik
        if (st !in 0..2) {
            Toast.makeText(this, "Pilih titik intip A, B, atau C (EQ milik strip itu yang diubah)", Toast.LENGTH_LONG).show()
            return
        }
        val ref = readSelectedPeta() ?: return
        val now = sidik.live()
        if (now == null) {
            Toast.makeText(this, "Belum ada sidik: putar suara sumber ${PetaStore.TITIK_SHORT[st]} dulu (Monitor ON)", Toast.LENGTH_LONG).show()
            return
        }
        val cur = eqBandsOf(st)
        val next = PetaStore.suggestEq(ref.bands, now.second, cur, petaStrength, petaLimit)
        val names = listOf("20", "40", "80", "160", "250", "400", "630", "1k", "1k6", "2k5", "4k", "6k3", "10k", "14k", "20k")
        val sb = StringBuilder()
        sb.append("Strip ${PetaStore.TITIK_SHORT[st]} menuju \"${ref.name}\"\n")
        sb.append(String.format(Locale.US, "Kekuatan %.0f%% · batas %.1f dB\n\n", petaStrength * 100f, petaLimit))
        sb.append("  pita     lama     baru\n")
        for (b in 0 until PetaStore.BANDS) {
            sb.append(String.format(Locale.US, "%6s  %+6.1f → %+6.1f\n", names[b], cur[b], next[b]))
        }
        val tv = TextView(this)
        tv.text = sb.toString()
        tv.typeface = Typeface.MONOSPACE
        tv.textSize = 12f
        tv.setPadding(dp(20), dp(8), dp(20), 0)
        AlertDialog.Builder(this)
            .setTitle("Jadikan EQ?")
            .setView(tv)
            .setPositiveButton("Pasang") { _, _ ->
                val undo = FloatArray(PetaStore.BANDS + 1)
                undo[0] = if (eqOnOf(st)) 1f else 0f
                for (b in 0 until PetaStore.BANDS) undo[b + 1] = cur[b]
                eqUndo = st to undo
                setEq(st, true, next)
                updatePetaView()
                Toast.makeText(this, "EQ strip ${PetaStore.TITIK_SHORT[st]} diubah (lihat tab Tone)", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun onUndoEq() {
        val u = eqUndo ?: run {
            Toast.makeText(this, "Belum ada yang bisa diurungkan", Toast.LENGTH_SHORT).show()
            return
        }
        val bands = FloatArray(PetaStore.BANDS) { u.second[it + 1] }
        setEq(u.first, u.second[0] > 0.5f, bands)
        eqUndo = null
        updatePetaView()
        Toast.makeText(this, "EQ strip ${PetaStore.TITIK_SHORT[u.first]} dikembalikan", Toast.LENGTH_SHORT).show()
    }

    private fun pickPetaFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        intent.addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            DocStore.petaInitialUri()?.let { intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_TREE_PETA)
        } catch (e: Exception) {
            Toast.makeText(this, "Pemilih folder tidak tersedia di HP ini", Toast.LENGTH_LONG).show()
        }
    }

    private fun handlePetaFolder(resultCode: Int, data: Intent?) {
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) {
            Toast.makeText(this, "Folder tidak dipilih", Toast.LENGTH_SHORT).show()
            return
        }
        val n = DocStore.connectFolder(this, uri, PetaStore.SUB)
        if (n < 0) {
            Toast.makeText(this, "Gagal menghubungkan folder Peta", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(
                this, "Folder Peta terhubung: ${DocStore.folderLabel(this, PetaStore.SUB)} ($n file)",
                Toast.LENGTH_LONG
            ).show()
        }
        refreshPetaList()
        refreshEqPresets()
    }

    private fun onDisconnectPetaFolder() {
        if (!DocStore.folderConnected(this, PetaStore.SUB)) {
            Toast.makeText(this, "Folder Peta memang belum terhubung", Toast.LENGTH_SHORT).show()
            return
        }
        DocStore.disconnectFolder(this, PetaStore.SUB)
        refreshPetaList()
        refreshEqPresets()
        Toast.makeText(this, "Folder Peta dilepas (file tidak dihapus)", Toast.LENGTH_SHORT).show()
    }

    // ---------- v4.0 Sub preset EQ (per strip) ----------

    private fun buildEqPresetGroup(page: LinearLayout) {
        val g = group(
            page, "Sub preset EQ (strip terpilih)",
            "Menyimpan dan memuat EQ 15 pita SAJA (tombol EQ aktif + 15 fader; file 12 pita lama tetap bisa dimuat), tanpa mengubah " +
                "setelan lain. Berlaku untuk strip yang sedang dipilih (A, B, atau C); sub preset dari " +
                "strip mana pun boleh dimuat ke strip lain.\n\n" +
                "File \"nama.eq.json\" di folder Documents/DbxComp/Peta (hubungkan foldernya di tab " +
                "Grafik, kotak Perpustakaan peta). Nolkan = semua fader strip ini ke 0 dB."
        )
        eqPresetSpinner = Spinner(this)
        styleSpinner(eqPresetSpinner)
        g.addView(eqPresetSpinner, LinearLayout.LayoutParams(MATCH, WRAP))
        buttonRow(
            g,
            "Muat" to { onEqLoad() },
            "Simpan" to { onEqSave() },
            "Hapus" to { onEqDelete() }
        )
        buttonRow(g, "Nolkan EQ strip ini" to {
            setEq(curStrip, eqOnOf(curStrip), FloatArray(PetaStore.BANDS))
            Toast.makeText(this, "EQ strip ${PetaStore.TITIK_SHORT[curStrip]} dinolkan", Toast.LENGTH_SHORT).show()
        })
    }

    private fun refreshEqPresets(select: String? = null) {
        if (!::eqPresetSpinner.isInitialized) return
        val keep = select ?: eqFiles.getOrNull(eqPresetSpinner.selectedItemPosition)
        eqFiles = PetaStore.listEq(this)
        val shown = if (eqFiles.isEmpty()) listOf("(belum ada sub preset EQ)") else eqFiles.map { PetaStore.nameOfEq(it) }
        eqPresetSpinner.adapter = spinnerAdapter(shown)
        val idx = if (keep == null) -1 else eqFiles.indexOf(keep)
        if (idx >= 0) eqPresetSpinner.setSelection(idx)
    }

    private fun selectedEqFile(): String? = eqFiles.getOrNull(eqPresetSpinner.selectedItemPosition)

    private fun onEqLoad() {
        val f = selectedEqFile() ?: run {
            Toast.makeText(this, "Belum ada sub preset EQ", Toast.LENGTH_SHORT).show()
            return
        }
        val e = DocStore.read(this, PetaStore.SUB, f)?.let { PetaStore.parseEq(it) }
        if (e == null) {
            Toast.makeText(this, "Sub preset EQ tidak bisa dibaca", Toast.LENGTH_LONG).show()
            return
        }
        setEq(curStrip, e.on, e.bands)
        Toast.makeText(
            this, "EQ \"${e.name}\" (dari ${PetaStore.TITIK_SHORT[e.fromStrip]}) dimuat ke strip ${PetaStore.TITIK_SHORT[curStrip]}",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun onEqSave() {
        val current = selectedEqFile()?.let { PetaStore.nameOfEq(it) }
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        val nameIn = EditText(this)
        nameIn.inputType = InputType.TYPE_CLASS_TEXT
        nameIn.hint = "Nama sub preset EQ"
        nameIn.setText(current ?: "EQ ${PetaStore.TITIK_SHORT[curStrip]} 1")
        val noteIn = EditText(this)
        noteIn.inputType = InputType.TYPE_CLASS_TEXT
        noteIn.hint = "Catatan (opsional)"
        box.addView(nameIn)
        box.addView(noteIn)
        val st = curStrip
        AlertDialog.Builder(this)
            .setTitle("Simpan EQ strip ${PetaStore.TITIK_SHORT[st]}")
            .setView(box)
            .setPositiveButton("Simpan") { _, _ ->
                val name = nameIn.text.toString().trim()
                if (name.isEmpty()) {
                    Toast.makeText(this, "Nama tidak boleh kosong", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val e = PetaStore.EqPreset(name, st, eqOnOf(st), eqBandsOf(st), noteIn.text.toString().trim())
                val file = PetaStore.eqFile(name)
                val loc = DocStore.write(this, PetaStore.SUB, file, PetaStore.eqJson(this, e).toString(2))
                if (loc == null) {
                    Toast.makeText(this, "Gagal menyimpan sub preset EQ", Toast.LENGTH_LONG).show()
                } else {
                    refreshEqPresets(file)
                    Toast.makeText(this, "Sub preset EQ disimpan: $loc", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun onEqDelete() {
        val f = selectedEqFile() ?: run {
            Toast.makeText(this, "Belum ada sub preset EQ", Toast.LENGTH_SHORT).show()
            return
        }
        val name = PetaStore.nameOfEq(f)
        AlertDialog.Builder(this)
            .setTitle("Hapus sub preset EQ?")
            .setMessage(name)
            .setPositiveButton("Hapus") { _, _ ->
                if (DocStore.delete(this, PetaStore.SUB, f)) {
                    refreshEqPresets()
                    Toast.makeText(this, "Dihapus: $name", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Gagal menghapus", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // ---------- UI helper ----------

    /** Kotak pilihan dengan teks terang di atas latar gelap (teks bawaan sama warna dengan latar). */
    private fun spinnerAdapter(items: List<String>): ArrayAdapter<String> {
        val a = object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                v.setTextColor(Color.WHITE)
                v.textSize = 14f
                return v
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getDropDownView(position, convertView, parent) as TextView
                v.setTextColor(Color.WHITE)
                v.setBackgroundColor(Color.rgb(28, 36, 46))
                v.textSize = 14f
                v.setPadding(dp(14), dp(12), dp(14), dp(12))
                return v
            }
        }
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        return a
    }

    private fun styleSpinner(sp: Spinner) {
        val bg = GradientDrawable()
        bg.cornerRadius = dp(8).toFloat()
        bg.setColor(Color.rgb(28, 36, 46))
        bg.setStroke(dp(1), Color.rgb(90, 108, 126))
        sp.background = bg
        sp.setPadding(dp(8), dp(10), dp(8), dp(10))
        sp.setPopupBackgroundDrawable(ColorDrawable(Color.rgb(28, 36, 46)))
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(s: String, size: Float = 13f, color: Int = C_TEXT): TextView {
        val t = TextView(this)
        t.text = s
        t.textSize = size
        t.setTextColor(color)
        t.setPadding(0, dp(10), 0, dp(2))
        return t
    }

    private fun deviceKey(d: AudioDeviceInfo?): String =
        if (d == null) "default" else "${d.type}:${d.productName}"

    /**
     * v4.2: satu sakelar per perangkat. [multi] = boleh lebih dari satu menyala (output);
     * kalau tidak, menyalakan satu mematikan yang lain (input). Selalu ada minimal satu yang nyala.
     */
    private fun buildDeviceToggles(
        parent: LinearLayout, devices: List<AudioDeviceInfo?>, toggles: ArrayList<LedToggle>,
        prefKey: String, multi: Boolean
    ) {
        toggles.clear()
        val saved = prefs.getString(prefKey, null)?.split("|")?.toSet() ?: setOf("default")
        var any = devices.any { saved.contains(deviceKey(it)) }
        for ((k, d) in devices.withIndex()) {
            val tg = LedToggle(this)
            tg.checked = if (any) saved.contains(deviceKey(d)) else k == 0
            toggles.add(tg)
        }
        if (!any) any = true
        if (!multi && toggles.count { it.checked } > 1) {
            val first = toggles.indexOfFirst { it.checked }
            toggles.forEachIndexed { k, t -> t.checked = k == first }
        }
        fun save() {
            val keys = devices.filterIndexed { k, _ -> toggles[k].checked }.joinToString("|") { deviceKey(it) }
            prefs.edit().putString(prefKey, keys).apply()
        }
        for ((k, d) in devices.withIndex()) {
            val tg = toggles[k]
            tg.onChange = { c ->
                if (!c && toggles.none { it.checked }) {
                    tg.checked = true  // minimal satu perangkat harus menyala
                } else if (c && !multi) {
                    toggles.forEachIndexed { j, t -> if (j != k && t.checked) t.checked = false }
                }
                save()
            }
            addToggleRow(parent, describe(d), tg)
        }
    }

    private fun checkedDevices(devices: List<AudioDeviceInfo?>, toggles: List<LedToggle>): List<AudioDeviceInfo?> =
        devices.filterIndexed { k, _ -> toggles.getOrNull(k)?.checked == true }

    private fun checkedOutIds(): List<Int> = checkedDevices(outDevices, outToggles).map { it?.id ?: 0 }

    private fun checkedInId(): Int = checkedDevices(inDevices, inToggles).firstOrNull()?.id ?: 0

    private fun outputText(): String {
        val l = checkedDevices(outDevices, outToggles)
        return if (l.isEmpty()) describe(null) else l.joinToString(" + ") { describe(it) }
    }

    private fun deviceList(input: Boolean): List<AudioDeviceInfo?> {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val flag = if (input) AudioManager.GET_DEVICES_INPUTS else AudioManager.GET_DEVICES_OUTPUTS
        return listOf<AudioDeviceInfo?>(null) + am.getDevices(flag).toList()
    }

    private fun describe(d: AudioDeviceInfo?): String {
        if (d == null) return "Default"
        val kind = when (d.type) {
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> "mic HP"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker HP"
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "kabel"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth"
            else -> "tipe ${d.type}"
        }
        return "${d.productName} ($kind)"
    }
}
