package com.example.dbxcomp

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import kotlin.math.abs

/**
 * v4.6: Utusan layar depan (Floating Pill) yang sangat ringan dan hemat baterai.
 *
 * Tugasnya memberi DbxComp status "visible window" resmi di mata Android ketika pengguna
 * membuka aplikasi siar (TikTok Live, dll.), sehingga hak akses mikrofon fisik DbxComp tidak
 * dibungkam oleh aturan prioritas latar belakang Android 10+.
 */
class FloatingPillService : Service() {

    companion object {
        const val ACTION_SYNC = "com.example.dbxcomp.PILL_SYNC"
        private const val PREF = "dbxcomp"
        private const val KEY_ENABLED = "floating_pill_enabled"
        private const val KEY_X = "pill_x"
        private const val KEY_Y = "pill_y"

        @Volatile
        var appInForeground = false

        @Volatile
        var micMuted = false

        fun isEnabled(ctx: Context): Boolean =
            ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

        fun setEnabled(ctx: Context, on: Boolean) {
            ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, on).apply()
            sync(ctx)
        }

        fun canDraw(ctx: Context): Boolean =
            Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(ctx)

        /** Perbarui keadaan pil: tampil hanya bila Sub master aktif, fitur ON, izin ada, dan app di latar. */
        fun sync(ctx: Context) {
            val want = SubMasterClient.aktif && isEnabled(ctx) && canDraw(ctx) && !appInForeground
            val intent = Intent(ctx, FloatingPillService::class.java).setAction(ACTION_SYNC)
            if (want) {
                try {
                    ctx.startService(intent)
                } catch (_: Throwable) {
                }
            } else {
                try {
                    ctx.stopService(intent)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private var wm: WindowManager? = null
    private var pill: TextView? = null
    private var lp: WindowManager.LayoutParams? = null
    private val bg = GradientDrawable()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val want = SubMasterClient.aktif && isEnabled(this) && canDraw(this) && !appInForeground
        if (!want) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (pill == null) showPill() else refreshStyle()
        return START_NOT_STICKY
    }

    private fun showPill() {
        val manager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        wm = manager
        val d = resources.displayMetrics.density
        val prefs = getSharedPreferences(PREF, Context.MODE_PRIVATE)

        val tv = TextView(this)
        tv.textSize = 11f
        tv.typeface = Typeface.DEFAULT_BOLD
        tv.gravity = Gravity.CENTER
        tv.setPadding((10 * d).toInt(), (5 * d).toInt(), (10 * d).toInt(), (5 * d).toInt())
        bg.cornerRadius = 14f * d
        tv.background = bg

        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.x = prefs.getInt(KEY_X, (12 * d).toInt())
        params.y = prefs.getInt(KEY_Y, (120 * d).toInt())

        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var downTime = 0L
        var moved = false

        tv.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = e.rawX
                    downRawY = e.rawY
                    startX = params.x
                    startY = params.y
                    downTime = System.currentTimeMillis()
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downRawX
                    val dy = e.rawY - downRawY
                    if (!moved && (abs(dx) > slop || abs(dy) > slop)) moved = true
                    if (moved) {
                        params.x = (startX + dx).toInt()
                        params.y = (startY + dy).toInt()
                        try {
                            manager.updateViewLayout(tv, params)
                        } catch (_: Throwable) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        prefs.edit().putInt(KEY_X, params.x).putInt(KEY_Y, params.y).apply()
                    } else if (System.currentTimeMillis() - downTime >= 450L) {
                        // Tahan >= 0,45 detik: buka kembali layar utama DbxComp
                        val open = Intent(this, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        startActivity(open)
                    } else {
                        // Ketuk singkat: toggle Mute Mic (strip A) langsung di native
                        val nextMute = !micMuted
                        micMuted = nextMute
                        AudioEngine.setParam(0, AudioEngine.P_MUTE, if (nextMute) 1f else 0f)
                        refreshStyle()
                        v.performClick()
                    }
                    true
                }
                else -> false
            }
        }

        pill = tv
        lp = params
        refreshStyle()
        try {
            manager.addView(tv, params)
        } catch (_: Throwable) {
            pill = null
            stopSelf()
        }
    }

    private fun refreshStyle() {
        val tv = pill ?: return
        val d = resources.displayMetrics.density
        if (micMuted) {
            bg.setColor(Color.argb(215, 195, 45, 40))
            bg.setStroke((1.5f * d).toInt(), Color.rgb(255, 175, 170))
            tv.setTextColor(Color.WHITE)
            tv.text = "● DBX MUTE"
        } else {
            bg.setColor(Color.argb(195, 18, 36, 30))
            bg.setStroke((1.5f * d).toInt(), Color.rgb(55, 215, 130))
            tv.setTextColor(Color.rgb(185, 255, 215))
            tv.text = "● DBX LIVE"
        }
    }

    override fun onDestroy() {
        pill?.let {
            try {
                wm?.removeView(it)
            } catch (_: Throwable) {
            }
        }
        pill = null
        wm = null
        super.onDestroy()
    }
}
