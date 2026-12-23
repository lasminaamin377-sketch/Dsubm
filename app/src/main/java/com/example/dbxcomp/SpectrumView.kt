package com.example.dbxcomp

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.log10
import kotlin.math.max

/**
 * Grafik frekuensi (v3.6): dua kurva di satu bidang, 20 Hz - 20 kHz (log), -90..0 dB.
 * Abu-biru terisi = sebelum diolah; hijau = sesudah master. Naik cepat, turun pelan.
 */
class SpectrumView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val sd = resources.displayMetrics.scaledDensity
    private val n = AudioEngine.SPEC_POINTS
    private val pre = FloatArray(n) { MIN_DB }
    private val post = FloatArray(n) { MIN_DB }
    private val preHold = FloatArray(n) { MIN_DB }
    private val postHold = FloatArray(n) { MIN_DB }

    /** Teks di tengah bila tidak ada data (mis. monitor mati). null = sembunyikan. */
    var message: String? = "Monitor mati"
        set(v) {
            field = v
            invalidate()
        }

    var showPre = true
    var showPost = true
    var peakHold = false
        set(v) {
            field = v
            resetHold()
        }

    private val grid = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gridText = Paint(Paint.ANTI_ALIAS_FLAG)
    private val preFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val preLine = Paint(Paint.ANTI_ALIAS_FLAG)
    private val postLine = Paint(Paint.ANTI_ALIAS_FLAG)
    private val holdLine = Paint(Paint.ANTI_ALIAS_FLAG)
    private val msgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bg = Paint()
    private val path = Path()

    private val padL = 30f * d
    private val padR = 8f * d
    private val padT = 8f * d
    private val padB = 18f * d

    init {
        bg.color = Color.rgb(8, 11, 14)
        grid.color = Color.rgb(36, 44, 52)
        grid.strokeWidth = 1f * d
        gridText.color = Color.rgb(120, 132, 144)
        gridText.textSize = 9.5f * sd
        preFill.color = Color.argb(70, 120, 150, 190)
        preFill.style = Paint.Style.FILL
        preLine.color = Color.rgb(140, 168, 205)
        preLine.style = Paint.Style.STROKE
        preLine.strokeWidth = 1.2f * d
        postLine.color = Color.rgb(70, 225, 130)
        postLine.style = Paint.Style.STROKE
        postLine.strokeWidth = 2f * d
        holdLine.color = Color.argb(150, 255, 200, 90)
        holdLine.style = Paint.Style.STROKE
        holdLine.strokeWidth = 1f * d
        msgPaint.color = Color.rgb(170, 180, 190)
        msgPaint.textSize = 14f * sd
        msgPaint.textAlign = Paint.Align.CENTER
    }

    fun clear() {
        pre.fill(MIN_DB)
        post.fill(MIN_DB)
        resetHold()
        invalidate()
    }

    fun resetHold() {
        preHold.fill(MIN_DB)
        postHold.fill(MIN_DB)
        invalidate()
    }

    /** [data] = 2 x SPEC_POINTS dari AudioEngine.nativeGetSpectrum. */
    fun update(data: FloatArray) {
        for (i in 0 until n) {
            pre[i] = smooth(pre[i], data[i])
            post[i] = smooth(post[i], data[n + i])
            if (pre[i] > preHold[i]) preHold[i] = pre[i]
            if (post[i] > postHold[i]) postHold[i] = post[i]
        }
        invalidate()
    }

    private fun smooth(old: Float, nw: Float): Float {
        val v = nw.coerceIn(MIN_DB, 6f)
        return if (v > old) old + (v - old) * 0.7f else max(v, old - 1.5f)  // naik cepat, turun pelan
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = getDefaultSize(suggestedMinimumWidth, widthMeasureSpec)
        setMeasuredDimension(w, (w * 0.62f).toInt().coerceIn((180 * d).toInt(), (420 * d).toInt()))
    }

    private fun xOfHz(f: Float): Float {
        val frac = (log10(f / 20f) / 3f).coerceIn(0f, 1f)
        return padL + (width - padL - padR) * frac
    }

    private fun yOfDb(db: Float): Float {
        val frac = ((db - MIN_DB) / (0f - MIN_DB)).coerceIn(0f, 1f)
        return padT + (height - padT - padB) * (1f - frac)
    }

    private fun xOfPoint(i: Int) = padL + (width - padL - padR) * i / (n - 1).toFloat()

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bg)
        // garis dB
        gridText.textAlign = Paint.Align.RIGHT
        var db = 0f
        while (db >= MIN_DB) {
            val y = yOfDb(db)
            canvas.drawLine(padL, y, width - padR, y, grid)
            canvas.drawText(db.toInt().toString(), padL - 4f * d, y + 3.5f * d, gridText)
            db -= 15f
        }
        // garis frekuensi
        gridText.textAlign = Paint.Align.CENTER
        val fl = floatArrayOf(20f, 50f, 100f, 200f, 500f, 1000f, 2000f, 5000f, 10000f, 20000f)
        val ft = arrayOf("20", "50", "100", "200", "500", "1k", "2k", "5k", "10k", "20k")
        for (k in fl.indices) {
            val x = xOfHz(fl[k])
            canvas.drawLine(x, padT, x, height - padB, grid)
            val half = gridText.measureText(ft[k]) / 2f
            canvas.drawText(ft[k], x.coerceIn(padL + half, width - padR - half), height - 5f * d, gridText)
        }
        val base = yOfDb(MIN_DB)
        if (showPre) {
            path.reset()
            path.moveTo(xOfPoint(0), base)
            for (i in 0 until n) path.lineTo(xOfPoint(i), yOfDb(pre[i]))
            path.lineTo(xOfPoint(n - 1), base)
            path.close()
            canvas.drawPath(path, preFill)
            drawCurve(canvas, pre, preLine)
            if (peakHold) drawCurve(canvas, preHold, holdLine)
        }
        if (showPost) {
            drawCurve(canvas, post, postLine)
            if (peakHold) drawCurve(canvas, postHold, holdLine)
        }
        message?.let {
            canvas.drawText(it, width / 2f, (padT + height - padB) / 2f, msgPaint)
        }
    }

    private fun drawCurve(canvas: Canvas, v: FloatArray, p: Paint) {
        path.reset()
        for (i in 0 until n) {
            val x = xOfPoint(i)
            val y = yOfDb(v[i])
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, p)
    }

    private companion object {
        const val MIN_DB = -90f
    }
}
