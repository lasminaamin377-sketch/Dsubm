package com.example.dbxcomp

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import java.util.Locale
import kotlin.math.log10

/**
 * v4.0 Peta suara. Satu bidang 20 Hz - 20 kHz (log), sumbu dB RELATIF (0 = rata-rata pita
 * 40 Hz - 14 kHz). Pink noise = datar.
 *
 *  - Sidik (toska): karakter suara titik intip, rata-rata ~3 detik, hening tidak dihitung.
 *    Tampilan luas = 15 batang (sama dengan 15 fader EQ); detail = kurva halus.
 *  - Garis kemiringan (putih putus-putus) + angkanya.
 *  - Peta tumpukan (oranye, ungu): peta tersimpan untuk dibandingkan.
 *  - Bentuk fader EQ (kuning): posisi 15 fader strip itu, di sumbu yang sama (0 = fader di tengah).
 */
class PetaView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val sd = resources.displayMetrics.scaledDensity
    private val n = PetaStore.N
    private val nb = PetaStore.BANDS

    var detailMode = false
        set(v) { field = v; invalidate() }
    var showEq = true
        set(v) { field = v; invalidate() }
    var showSlope = true
        set(v) { field = v; invalidate() }

    /** Sidik hidup (null = belum ada). */
    var live: Triple<FloatArray, FloatArray, Float>? = null
        set(v) { field = v; invalidate() }

    /** Sampai 2 peta tumpukan untuk dibandingkan. */
    val overlays = ArrayList<PetaStore.Peta>()

    /** Posisi 15 fader EQ (dB) atau null = tidak digambar (mis. titik Master). */
    var eq: FloatArray? = null
        set(v) { field = v; invalidate() }
    var eqOn = false

    var message: String? = null
        set(v) { field = v; invalidate() }

    /** Teks kecil di kiri atas (mis. "● Menangkap 0:07"). */
    var badge: String? = null
        set(v) { field = v; invalidate() }

    private val bg = Paint()
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG)
    private val zero = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gridText = Paint(Paint.ANTI_ALIAS_FLAG)
    private val liveFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val liveLine = Paint(Paint.ANTI_ALIAS_FLAG)
    private val slopeLine = Paint(Paint.ANTI_ALIAS_FLAG)
    private val eqLine = Paint(Paint.ANTI_ALIAS_FLAG)
    private val eqDot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ovLine = arrayOf(Paint(Paint.ANTI_ALIAS_FLAG), Paint(Paint.ANTI_ALIAS_FLAG))
    private val msgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val legend = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    private val padL = 30f * d
    private val padR = 8f * d
    private val padT = 22f * d
    private val padB = 18f * d

    init {
        bg.color = Color.rgb(8, 11, 14)
        grid.color = Color.rgb(36, 44, 52)
        grid.strokeWidth = 1f * d
        zero.color = Color.rgb(80, 92, 104)
        zero.strokeWidth = 1.2f * d
        gridText.color = Color.rgb(120, 132, 144)
        gridText.textSize = 9.5f * sd
        liveFill.color = Color.argb(90, 40, 200, 190)
        liveFill.style = Paint.Style.FILL
        liveLine.color = Color.rgb(60, 225, 210)
        liveLine.style = Paint.Style.STROKE
        liveLine.strokeWidth = 2f * d
        slopeLine.color = Color.argb(220, 235, 240, 245)
        slopeLine.style = Paint.Style.STROKE
        slopeLine.strokeWidth = 1.4f * d
        slopeLine.pathEffect = DashPathEffect(floatArrayOf(7f * d, 5f * d), 0f)
        eqLine.color = Color.rgb(255, 205, 60)
        eqLine.style = Paint.Style.STROKE
        eqLine.strokeWidth = 1.8f * d
        eqDot.color = Color.rgb(255, 205, 60)
        eqDot.style = Paint.Style.FILL
        val ovColors = intArrayOf(Color.rgb(255, 140, 60), Color.rgb(200, 120, 255))
        for (k in 0..1) {
            ovLine[k].color = ovColors[k]
            ovLine[k].style = Paint.Style.STROKE
            ovLine[k].strokeWidth = 1.8f * d
        }
        msgPaint.color = Color.rgb(170, 180, 190)
        msgPaint.textSize = 14f * sd
        msgPaint.textAlign = Paint.Align.CENTER
        badgePaint.color = Color.rgb(255, 90, 90)
        badgePaint.textSize = 11.5f * sd
        badgePaint.isFakeBoldText = true
        legend.textSize = 11f * sd
        legend.isFakeBoldText = true
    }

    fun overlayColor(k: Int): Int = ovLine[k.coerceIn(0, 1)].color

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = getDefaultSize(suggestedMinimumWidth, widthMeasureSpec)
        setMeasuredDimension(w, (w * 0.66f).toInt().coerceIn((200 * d).toInt(), (440 * d).toInt()))
    }

    private fun xOfHz(f: Float): Float {
        val frac = (log10(f / 20f) / 3f).coerceIn(0f, 1f)
        return padL + (width - padL - padR) * frac
    }

    private fun yOfDb(db: Float): Float {
        val frac = ((db - MIN_DB) / (MAX_DB - MIN_DB)).coerceIn(0f, 1f)
        return padT + (height - padT - padB) * (1f - frac)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bg)
        // Garis dB (relatif)
        gridText.textAlign = Paint.Align.RIGHT
        var db = MAX_DB
        while (db >= MIN_DB) {
            val y = yOfDb(db)
            canvas.drawLine(padL, y, width - padR, y, if (db == 0f) zero else grid)
            val t = if (db > 0f) "+${db.toInt()}" else db.toInt().toString()
            canvas.drawText(t, padL - 4f * d, y + 3.5f * d, gridText)
            db -= 6f
        }
        // Garis frekuensi: luas = batas pita fader; detail = angka bulat
        gridText.textAlign = Paint.Align.CENTER
        if (detailMode) {
            val fl = floatArrayOf(20f, 50f, 100f, 200f, 500f, 1000f, 2000f, 5000f, 10000f, 20000f)
            val ft = arrayOf("20", "50", "100", "200", "500", "1k", "2k", "5k", "10k", "20k")
            for (k in fl.indices) {
                val x = xOfHz(fl[k])
                canvas.drawLine(x, padT, x, height - padB, grid)
                val half = gridText.measureText(ft[k]) / 2f
                canvas.drawText(ft[k], x.coerceIn(padL + half, width - padR - half), height - 5f * d, gridText)
            }
        } else {
            val names = arrayOf("20", "40", "80", "160", "250", "400", "630", "1k", "1k6", "2k5", "4k", "6k3", "10k", "14k", "20k")
            for (b in 0 until nb) {
                val (lo, hi) = PetaStore.bandEdges(b)
                if (b > 0) canvas.drawLine(xOfHz(lo), padT, xOfHz(lo), height - padB, grid)
                val cx = (xOfHz(lo) + xOfHz(hi)) / 2f
                canvas.drawText(names[b], cx, height - 5f * d, gridText)
            }
        }

        val lv = live
        if (lv != null) {
            if (detailMode) drawDetail(canvas, lv.first, liveLine, liveFill)
            else drawBars(canvas, lv.second)
        }
        for (k in overlays.indices) {
            if (k > 1) break
            val o = overlays[k]
            if (detailMode) drawDetail(canvas, o.detail, ovLine[k], null)
            else drawBandTicks(canvas, o.bands, ovLine[k])
        }
        if (showSlope && lv != null) {
            val s = lv.third
            val x0 = 50f
            val x1 = 12000f
            canvas.drawLine(
                xOfHz(x0), yOfDb(PetaStore.slopeLine(lv.first, s, x0)),
                xOfHz(x1), yOfDb(PetaStore.slopeLine(lv.first, s, x1)), slopeLine
            )
        }
        val e = eq
        if (showEq && e != null) {
            eqLine.alpha = if (eqOn) 255 else 110
            eqDot.alpha = eqLine.alpha
            path.reset()
            for (b in 0 until nb) {
                val x = xOfHz(AudioEngine.SEQ_FREQS[b].coerceAtMost(19000f))
                val y = yOfDb(e[b])
                if (b == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            canvas.drawPath(path, eqLine)
            for (b in 0 until nb) {
                canvas.drawCircle(
                    xOfHz(AudioEngine.SEQ_FREQS[b].coerceAtMost(19000f)), yOfDb(e[b]), 3.2f * d, eqDot
                )
            }
        }

        // Bilah keterangan di atas: kemiringan + tumpukan.
        var x = padL
        val ty = 14f * d
        if (lv != null) {
            legend.color = liveLine.color
            val t = "Miring ${String.format(Locale.US, "%+.1f", lv.third)} dB/okt (${PetaStore.slopeWord(lv.third)})"
            canvas.drawText(t, x, ty, legend)
            x += legend.measureText(t) + 10f * d
        }
        for (k in overlays.indices) {
            if (k > 1) break
            legend.color = ovLine[k].color
            val t = "■ " + overlays[k].name.take(12)
            if (x + legend.measureText(t) > width - padR) break
            canvas.drawText(t, x, ty, legend)
            x += legend.measureText(t) + 8f * d
        }
        badge?.let {
            badgePaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(it, width - padR, padT + 14f * d, badgePaint)
        }
        message?.let {
            canvas.drawText(it, width / 2f, (padT + height - padB) / 2f, msgPaint)
        }
    }

    private fun drawDetail(canvas: Canvas, v: FloatArray, line: Paint, fill: Paint?) {
        val xs = FloatArray(n) { xOfHz(PetaStore.freqOf(it)) }
        if (fill != null) {
            path.reset()
            val base = yOfDb(MIN_DB)
            path.moveTo(xs[0], base)
            for (i in 0 until n) path.lineTo(xs[i], yOfDb(v[i]))
            path.lineTo(xs[n - 1], base)
            path.close()
            canvas.drawPath(path, fill)
        }
        path.reset()
        for (i in 0 until n) {
            val y = yOfDb(v[i])
            if (i == 0) path.moveTo(xs[i], y) else path.lineTo(xs[i], y)
        }
        canvas.drawPath(path, line)
    }

    private fun drawBars(canvas: Canvas, bands: FloatArray) {
        val y0 = yOfDb(0f)
        for (b in 0 until nb) {
            val (lo, hi) = PetaStore.bandEdges(b)
            val l = xOfHz(lo) + 1.5f * d
            val r = xOfHz(hi) - 1.5f * d
            val y = yOfDb(bands[b])
            canvas.drawRect(l, minOf(y, y0), r, maxOf(y, y0), liveFill)
            canvas.drawLine(l, y, r, y, liveLine)
        }
    }

    private fun drawBandTicks(canvas: Canvas, bands: FloatArray, p: Paint) {
        for (b in 0 until nb) {
            val (lo, hi) = PetaStore.bandEdges(b)
            val l = xOfHz(lo) + 3f * d
            val r = xOfHz(hi) - 3f * d
            val y = yOfDb(bands[b])
            canvas.drawLine(l, y, r, y, p)
        }
    }

    private companion object {
        const val MIN_DB = -30f
        const val MAX_DB = 18f
    }
}
