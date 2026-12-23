package com.example.dbxcomp

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.Process
import rikka.shizuku.Shizuku

/**
 * Sub master (v4.5), sisi aplikasi: mengirim master DbxComp ke mic virtual.
 *
 * Alur: mesin native menyalin master (titik rekam) ke cincin -> thread pengirim di sini membaca
 * cincin (sudah dikali volume Sub master), mengubah ke 48000 Hz / 16-bit / stereo selang-seling,
 * lalu mengirim lewat Binder ke [SubMasterService] (UID 0) yang menulis ke mic virtual.
 *
 * ON/OFF tidak disimpan: selalu OFF saat aplikasi dibuka. Tidak mengubah fitur lain; bila gagal,
 * hanya Sub master yang berhenti dan alasannya ditampilkan.
 */
object SubMasterClient {
    private const val TARGET_RATE = 48000
    private const val TICK_MS = 5L
    private const val SEPI_NOL_MS = 50L  // cincin kosong selama ini -> kirim hening agar mic virtual tetap berdetak

    @Volatile var aktif = false
        private set
    @Volatile var pesan = "Mati"
        private set

    /** Dipanggil di thread utama tiap status berubah. */
    @Volatile var onStatus: ((String) -> Unit)? = null

    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var remote: IBinder? = null
    private var args: Shizuku.UserServiceArgs? = null
    @Volatile private var pengirim: Thread? = null
    @Volatile private var pengirimJalan = false

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (!aktif) return
            if (binder == null || !binder.pingBinder()) {
                gagal("Binder service tidak valid")
                return
            }
            remote = binder
            // registerAudioPolicy bisa memakan waktu: jangan di thread utama.
            Thread({ sambung(binder) }, "dbx-submaster-start").start()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            if (aktif) gagal("Service terputus")
        }

        override fun onBindingDied(name: ComponentName?) {
            if (aktif) gagal("Service mati")
        }
    }

    fun start(ctx: Context) {
        if (aktif) return
        ShizukuHelper.problem()?.let {
            set(it)
            return
        }
        aktif = true
        set("Menyambung ke Shizuku (backend root)...")
        val a = Shizuku.UserServiceArgs(ComponentName(ctx.packageName, SubMasterService::class.java.name))
            .daemon(false)  // mati bersama aplikasi: routing tidak boleh tertinggal membajak mic
            .processNameSuffix("submaster")
            .debuggable(false)
            .version(kodeVersi(ctx))
        args = a
        try {
            Shizuku.bindUserService(a, conn)
        } catch (e: Throwable) {
            gagal("Gagal bind Shizuku: $e")
        }
    }

    fun stop() {
        val wasActive = aktif
        aktif = false
        pengirimJalan = false
        runCatching { AudioEngine.nativeSetSubMaster(false) }
        val b = remote
        remote = null
        Thread({
            pengirim?.let { runCatching { it.join(500) } }
            if (b != null) kirimBerhenti(b)
            lepas()
        }, "dbx-submaster-stop").start()
        if (wasActive) set("Mati")
    }

    private fun sambung(binder: IBinder) {
        val d = Parcel.obtain()
        val r = Parcel.obtain()
        val hasil = try {
            d.writeIntArray(intArrayOf(Process.myUid()))  // UID DbxComp: mic asli (Oboe) ada di proses ini
            binder.transact(SubMasterService.KODE_MULAI, d, r, 0)
            r.readException()
            r.readString() ?: "error: service tidak menjawab"
        } catch (e: Throwable) {
            "error: $e"
        } finally {
            d.recycle()
            r.recycle()
        }
        if (!aktif) {  // dimatikan selagi menunggu
            if (hasil == "ok") kirimBerhenti(binder)
            return
        }
        if (hasil != "ok") {
            gagal(hasil)
            return
        }
        AudioEngine.nativeSetSubMaster(true)
        pengirimJalan = true
        pengirim = Thread({ kirimLoop(binder) }, "dbx-submaster-kirim").also {
            it.priority = Thread.MAX_PRIORITY
            it.start()
        }
        set("Aktif: master dikirim ke mic virtual")
    }

    private fun kirimLoop(binder: IBinder) {
        val buf = FloatArray(4096)  // 2048 frame
        // pengubah laju (linear) bila mesin tidak berjalan di 48 kHz
        var prevL = 0f
        var prevR = 0f
        var fase = 1.0
        var lastNs = System.nanoTime()
        var kosongSejak = 0L
        var out = ByteArray(0)
        while (pengirimJalan && aktif) {
            val n = AudioEngine.nativeReadSubMaster(buf)
            val frames = n / 2
            var bytes = 0
            if (frames > 0) {
                kosongSejak = 0L
                val rate = AudioEngine.nativeGetSampleRate().let { if (it > 0) it else TARGET_RATE }
                val maxOut = if (rate == TARGET_RATE) frames else (frames.toLong() * TARGET_RATE / rate + 2).toInt()
                if (out.size < maxOut * 4) out = ByteArray(maxOut * 4)
                if (rate == TARGET_RATE) {
                    for (i in 0 until frames) {
                        putFrame(out, i * 4, buf[2 * i], buf[2 * i + 1])
                    }
                    bytes = frames * 4
                } else {
                    val rasio = rate.toDouble() / TARGET_RATE  // frame masukan per frame keluaran
                    var o = 0
                    for (i in 0 until frames) {
                        val cl = buf[2 * i]
                        val cr = buf[2 * i + 1]
                        while (fase < 1.0 && o < maxOut) {
                            val f = fase.toFloat()
                            putFrame(out, o * 4, prevL + (cl - prevL) * f, prevR + (cr - prevR) * f)
                            o++
                            fase += rasio
                        }
                        fase -= 1.0
                        prevL = cl
                        prevR = cr
                    }
                    bytes = o * 4
                }
                lastNs = System.nanoTime()
            } else {
                val now = System.nanoTime()
                if (kosongSejak == 0L) kosongSejak = now
                if ((now - kosongSejak) / 1_000_000L >= SEPI_NOL_MS) {
                    // Mesin berhenti / tidak ada audio: kirim hening sesuai waktu nyata.
                    val fr = ((now - lastNs) * TARGET_RATE / 1_000_000_000L).toInt().coerceIn(0, TARGET_RATE / 5)
                    if (fr > 0) {
                        if (out.size < fr * 4) out = ByteArray(fr * 4)
                        java.util.Arrays.fill(out, 0, fr * 4, 0.toByte())
                        bytes = fr * 4
                        lastNs = now
                    }
                }
            }
            if (bytes > 0 && !kirim(binder, out, bytes)) break
            try {
                Thread.sleep(TICK_MS)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    private fun putFrame(dst: ByteArray, off: Int, l: Float, r: Float) {
        val a = (l * 32767f).coerceIn(-32768f, 32767f).toInt()
        val b = (r * 32767f).coerceIn(-32768f, 32767f).toInt()
        dst[off] = a.toByte()
        dst[off + 1] = (a shr 8).toByte()
        dst[off + 2] = b.toByte()
        dst[off + 3] = (b shr 8).toByte()
    }

    private fun kirim(binder: IBinder, data: ByteArray, len: Int): Boolean {
        val d = Parcel.obtain()
        return try {
            d.writeByteArray(data, 0, len)
            val ok = binder.transact(SubMasterService.KODE_TULIS, d, null, IBinder.FLAG_ONEWAY)
            if (!ok) gagal("Kirim ke service gagal")
            ok
        } catch (e: Throwable) {
            gagal("Service tidak terjangkau: $e")
            false
        } finally {
            d.recycle()
        }
    }

    private fun kirimBerhenti(binder: IBinder) {
        val d = Parcel.obtain()
        val r = Parcel.obtain()
        try {
            binder.transact(SubMasterService.KODE_BERHENTI, d, r, 0)
        } catch (_: Throwable) {
        } finally {
            d.recycle()
            r.recycle()
        }
    }

    private fun lepas() {
        val a = args
        args = null
        if (a != null) {
            try {
                Shizuku.unbindUserService(a, conn, true)
            } catch (_: Throwable) {
            }
        }
    }

    private fun gagal(alasan: String) {
        val wasActive = aktif
        aktif = false
        pengirimJalan = false
        runCatching { AudioEngine.nativeSetSubMaster(false) }
        remote = null
        Thread({ lepas() }, "dbx-submaster-lepas").start()
        if (wasActive || pesan.startsWith("Menyambung")) set("Gagal: $alasan") else set(alasan)
    }

    private fun set(teks: String) {
        pesan = teks
        ui.post { onStatus?.invoke(teks) }
    }

    private fun kodeVersi(ctx: Context): Int = try {
        @Suppress("DEPRECATION")
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode
    } catch (_: Throwable) {
        1
    }
}
