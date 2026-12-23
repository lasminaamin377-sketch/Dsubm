package com.example.dbxcomp

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Fader v3.6: pengganti SeekBar.
 * - Area sentuh setinggi seluruh fader: sentuh DI MANA SAJA lalu geser ke samping, kenop ikut
 *   bergerak dari posisinya sekarang (tidak meloncat ke titik jari, tidak perlu tepat di kenop).
 * - Geser ke atas/bawah tetap menggulung halaman (fader baru "mengunci" jari setelah gerakan
 *   jelas ke samping).
 * - Angka nilai tertulis di kenop, skala angka di bawah rel.
 * Posisi memakai [progress] 0..1000 (sama dengan SeekBar lama).
 */
class FaderView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val sd = resources.displayMetrics.scaledDensity

    /** Teks di kenop (nilai saat ini), diisi dari luar. */
    var valueText: String = ""
        set(v) {
            field = v
            invalidate()
        }

    /** Skala: pasangan (posisi 0..1, teks). */
    var ticks: List<Pair<Float, String>> = emptyList()
        set(v) {
            field = v
            invalidate()
        }

    /** Posisi nol untuk isian dari tengah (mis. EQ -12..+12); null = isian dari kiri. */
    var centerFrac: Float? = null

    var progress: Int = 0
        set(v) {
            val c = v.coerceIn(0, 1000)
            if (field != c) {
                field = c
                invalidate()
            }
        }

    /** Dipanggil hanya saat diubah oleh jari. */
    var onUserChange: ((Int) -> Unit)? = null

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tickText = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knobEdge = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knobText = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gripPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var startProgress = 0
    private var dragging = false

    private val trackH = 6f * d
    private val knobH = 30f * d
    private val knobMinW = 52f * d
    private val railTop = 6f * d        // ruang di atas kenop
    private val labelH = 14f * d        // ruang angka skala di bawah

    init {
        trackPaint.color = Color.rgb(10, 13, 16)
        fillPaint.color = Color.rgb(64, 168, 255)
        tickPaint.color = Color.rgb(90, 102, 114)
        tickPaint.strokeWidth = 1f * d
        tickText.color = Color.rgb(130, 142, 154)
        tickText.textSize = 9.5f * sd
        tickText.textAlign = Paint.Align.CENTER
        knobEdge.style = Paint.Style.STROKE
        knobEdge.strokeWidth = 1f * d
        knobEdge.color = Color.rgb(230, 236, 242)
        shadowPaint.color = Color.argb(110, 0, 0, 0)
        knobText.color = Color.rgb(16, 22, 28)
        knobText.textSize = 12f * sd
        knobText.typeface = Typeface.DEFAULT_BOLD
        knobText.textAlign = Paint.Align.CENTER
        gripPaint.color = Color.rgb(64, 168, 255)
        gripPaint.strokeWidth = 2f * d
        isClickable = true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = (railTop + knobH + 4f * d + labelH).roundToInt()
        setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), h)
    }

    private fun knobWidth(): Float =
        maxOf(knobMinW, knobText.measureText(valueText) + 16f * d)

    // Rel untuk pusat kenop, supaya kenop tidak keluar layar di kedua ujung.
    private fun railLeft() = knobMinW / 2f + 2f * d
    private fun railRight() = width - knobMinW / 2f - 2f * d
    private fun xOf(frac: Float) = railLeft() + (railRight() - railLeft()) * frac

    override fun onDraw(canvas: Canvas) {
        val cy = railTop + knobH / 2f
        val l = railLeft()
        val r = railRight()
        // rel
        rect.set(l - 3f * d, cy - trackH / 2f, r + 3f * d, cy + trackH / 2f)
        canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, trackPaint)
        // garis skala + angka
        val ty = railTop + knobH + 4f * d + labelH - 3f * d
        for ((f, txt) in ticks) {
            val x = xOf(f)
            canvas.drawLine(x, cy + trackH / 2f + 2f * d, x, cy + knobH / 2f + 2f * d, tickPaint)
            val half = tickText.measureText(txt) / 2f
            val tx = x.coerceIn(half, width - half)
            canvas.drawText(txt, tx, ty, tickText)
        }
        // isian
        val frac = progress / 1000f
        val x = xOf(frac)
        val from = centerFrac?.let { xOf(it) } ?: (l - 3f * d)
        rect.set(minOf(from, x), cy - trackH / 2f, maxOf(from, x), cy + trackH / 2f)
        canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, fillPaint)
        // kenop: bayangan, badan bergradasi, garis tengah, angka
        val kw = knobWidth()
        val kl = (x - kw / 2f).coerceIn(0f, width - kw)
        rect.set(kl + 1.5f * d, railTop + 2.5f * d, kl + kw + 1.5f * d, railTop + knobH + 2.5f * d)
        canvas.drawRoundRect(rect, 7f * d, 7f * d, shadowPaint)
        rect.set(kl, railTop, kl + kw, railTop + knobH)
        knobPaint.shader = LinearGradient(
            0f, rect.top, 0f, rect.bottom,
            if (dragging) Color.rgb(255, 255, 255) else Color.rgb(236, 240, 244),
            if (dragging) Color.rgb(190, 214, 236) else Color.rgb(160, 170, 182),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, 7f * d, 7f * d, knobPaint)
        canvas.drawRoundRect(rect, 7f * d, 7f * d, knobEdge)
        // garis penunjuk posisi tepat (di atas dan bawah angka)
        canvas.drawLine(x, rect.top + 2f * d, x, rect.top + 6f * d, gripPaint)
        canvas.drawLine(x, rect.bottom - 6f * d, x, rect.bottom - 2f * d, gripPaint)
        val textY = cy - (knobText.descent() + knobText.ascent()) / 2f
        canvas.drawText(valueText, kl + kw / 2f, textY, knobText)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                startProgress = progress
                dragging = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) {
                    val dx = e.x - downX
                    val dy = e.y - downY
                    if (abs(dx) > slop && abs(dx) > abs(dy)) {
                        dragging = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                        downX = e.x  // mulai dari sini: kenop tidak meloncat
                        startProgress = progress
                        invalidate()
                    }
                } else {
                    val span = (railRight() - railLeft()).coerceAtLeast(1f)
                    val p = (startProgress + (e.x - downX) / span * 1000f).roundToInt()
                        .coerceIn(0, 1000)
                    if (p != progress) {
                        progress = p
                        onUserChange?.invoke(p)
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    dragging = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    invalidate()
                }
                return true
            }
        }
        return super.onTouchEvent(e)
    }
}
