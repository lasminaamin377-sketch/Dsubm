package com.example.dbxcomp

import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioFormat
import android.media.AudioRecord
import android.os.Build
import android.os.Looper
import android.os.Process
import java.io.FileDescriptor
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.system.exitProcess

/**
 * Helper yang dijalankan sebagai ROOT lewat `su -c app_process ...` (BUKAN di dalam aplikasi).
 * v3.8: bisa juga dijalankan lewat Shizuku (hak "shell", tanpa root). Di Android 12+ perekam
 * dari proses shell butuh identitas paket "com.android.shell", jadi dibuatkan Context tiruan
 * seperti yang dilakukan scrcpy; sebagai root, cara lama tetap dipakai.
 * Merekam campuran semua suara keluaran HP (AudioSource.REMOTE_SUBMIX) lalu menulis PCM 16-bit
 * stereo little-endian mentah ke stdout. Aplikasi membaca stdout itu di [RootCaptureService].
 * Pesan error ditulis ke stderr dengan awalan "ERR:".
 *
 * "Satpam berakal" (v3.5). Di sebagian HP, saat pemutar (mis. YouTube) pause atau ganti video,
 * sambungan di balik REMOTE_SUBMIX terlepas diam-diam: perekam tetap jalan tapi hanya mengirim
 * hening. Satu-satunya obat dari luar adalah membuat ulang perekam (cabut-colok). Aturannya:
 *
 *  1. Sambungan hanya bisa terlepas saat SESI BERGANTI. Aplikasi mengirim tanda lewat stdin
 *     setiap ada kejadian pemutar (play, pause, ganti video) dari AudioPlaybackCallback Android.
 *  2. Selama pemutar terus berjalan, hening apa pun SAH (jeda dialog, intro lirih, fade-out):
 *     TIDAK ADA cabut-colok.
 *  3. Setelah kejadian, satpam waspada sebentar: kalau hening terus, ia menyambung ulang
 *     (paling banyak 2 kali per kejadian), lalu diam lagi.
 *  4. Kabel tidak pernah putus: selama ganti perekam atau perekam tidak mengirim apa-apa, satpam
 *     tetap mengirim hening yang hidup, sesuai waktu nyata.
 *  5. Pengawas hanya menuduh perekam macet bila satpam benar-benar tertahan saat MEMBACA, bukan
 *     saat aplikasi lambat menerima (sering terjadi di latar belakang).
 *  6. Tidak pernah menyerah: kalau gagal, terus mencoba pelan-pelan sambil mengirim hening.
 *
 * Bila aplikasi tidak bisa mengirim tanda (stdin tidak sampai lewat su), satpam memakai aturan
 * lama (hening 400 ms -> cabut-colok) supaya suara tetap pulih.
 */
object RootCaptureMain {
    private const val SOURCE_REMOTE_SUBMIX = 8  // MediaRecorder.AudioSource.REMOTE_SUBMIX (hidden)

    // Aturan berakal (ada tanda kejadian dari aplikasi)
    private const val ARM_MS = 3000L          // lama waspada setelah kejadian pemutar
    private const val ARM_SILENT_MS = 300L    // hening selama ini saat waspada -> sambung ulang
    private const val ARM_TRIES = 2           // maksimal sambung ulang per kejadian
    private const val SAFETY_SILENT_MS = 15000L  // jaring pengaman bila tanda kejadian terlewat

    // Aturan lama (tanpa tanda dari aplikasi)
    private const val OLD_SILENT_MS = 400L
    private const val OLD_ZERO_MS = 600L

    private const val STALL_MS = 1500L        // tertahan di read selama ini -> pengawas turun tangan
    private const val SILENCE_LEVEL = 8       // |sampel| <= 8 (dari 32768) dianggap senyap

    @Volatile private var rec: AudioRecord? = null
    @Volatile private var inRead = false
    @Volatile private var readStartMs = 0L
    @Volatile private var eventsOk = false     // aplikasi sudah menyapa lewat stdin ('H')
    @Volatile private var eventSeq = 0         // bertambah setiap tanda kejadian ('E')

    private const val SHELL_PKG = "com.android.shell"
    private var shellCtx: Context? = null
    private var shellCtxTried = false

    /** Context tiruan beridentitas com.android.shell (hanya untuk proses shell, Android 12+). */
    private fun shellContext(): Context? {
        if (shellCtxTried) return shellCtx
        shellCtxTried = true
        shellCtx = try {
            val atClass = Class.forName("android.app.ActivityThread")
            val ctor = atClass.getDeclaredConstructor()
            ctor.isAccessible = true
            val at = ctor.newInstance()
            val cur = atClass.getDeclaredField("sCurrentActivityThread")
            cur.isAccessible = true
            if (cur.get(null) == null) cur.set(null, at)
            val sys = atClass.getDeclaredMethod("getSystemContext").invoke(at) as Context
            object : ContextWrapper(sys) {
                override fun getPackageName(): String = SHELL_PKG
                override fun getOpPackageName(): String = SHELL_PKG
                override fun getAttributionSource(): AttributionSource =
                    AttributionSource.Builder(Process.myUid()).setPackageName(SHELL_PKG).build()
                override fun getApplicationContext(): Context = this
            }
        } catch (e: Throwable) {
            System.err.println("info: context shell tidak bisa dibuat: $e")
            null
        }
        return shellCtx
    }

    /** Buat perekam REMOTE_SUBMIX. Root: cara lama. Shell (Shizuku) Android 12+: pakai identitas shell. */
    private fun create(rate: Int, bytes: Int): AudioRecord {
        if (Process.myUid() != 0 && Build.VERSION.SDK_INT >= 31) {
            val ctx = shellContext()
            if (ctx != null) {
                try {
                    return AudioRecord.Builder()
                        .setContext(ctx)
                        .setAudioSource(SOURCE_REMOTE_SUBMIX)
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(rate)
                                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                                .build()
                        )
                        .setBufferSizeInBytes(bytes)
                        .build()
                } catch (e: Throwable) {
                    System.err.println("info: perekam dengan identitas shell gagal, coba cara biasa: $e")
                }
            }
        }
        return AudioRecord(
            SOURCE_REMOTE_SUBMIX, rate, AudioFormat.CHANNEL_IN_STEREO,
            AudioFormat.ENCODING_PCM_16BIT, bytes
        )
    }

    private fun openRecord(rate: Int, bytes: Int): AudioRecord? {
        return try {
            val r = create(rate, bytes)
            if (r.state != AudioRecord.STATE_INITIALIZED) {
                r.release()
                null
            } else {
                r.startRecording()
                r
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun closeRecord(r: AudioRecord?) {
        try {
            r?.stop()
        } catch (_: Throwable) {
        }
        try {
            r?.release()
        } catch (_: Throwable) {
        }
    }

    private fun isSilent(buf: ByteArray, n: Int): Boolean {
        var i = 0
        while (i + 1 < n) {
            val s = (buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xff)
            if (abs(s.toShort().toInt()) > SILENCE_LEVEL) return false
            i += 2
        }
        return true
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val rate = args.getOrNull(0)?.toIntOrNull() ?: 48000
        try {
            Looper.prepareMainLooper()
        } catch (_: Throwable) {
        }

        // FileOutputStream (bukan System.out) supaya error pipa putus benar-benar dilempar.
        val out = FileOutputStream(FileDescriptor.out)
        val minBytes = AudioRecord.getMinBufferSize(
            rate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT
        )
        val bytes = max(minBytes, rate / 10 * 4)  // >= 100 ms
        val bytesPerMs = rate * 4 / 1000.0

        val first = try {
            create(rate, bytes)
        } catch (e: Throwable) {
            System.err.println("ERR:REMOTE_SUBMIX gagal dibuat: $e")
            exitProcess(2)
        }
        if (first.state != AudioRecord.STATE_INITIALIZED) {
            System.err.println(
                if (Process.myUid() == 0) "ERR:REMOTE_SUBMIX tidak siap (ditolak sistem/pabrikan HP)"
                else "ERR:REMOTE_SUBMIX ditolak untuk hak shell (Shizuku) di HP ini"
            )
            exitProcess(3)
        }
        try {
            first.startRecording()
        } catch (e: Throwable) {
            System.err.println("ERR:startRecording gagal: $e")
            exitProcess(4)
        }
        rec = first

        // Telinga: tanda dari aplikasi lewat stdin. 'H' = aplikasi menyapa, 'E' = kejadian pemutar.
        Thread {
            try {
                val inp = System.`in`
                while (true) {
                    val c = inp.read()
                    if (c < 0) break
                    when (c.toChar()) {
                        'H' -> eventsOk = true
                        'E' -> {
                            eventsOk = true
                            eventSeq++
                        }
                    }
                }
            } catch (_: Throwable) {
            }
            eventsOk = false  // stdin tertutup: kembali ke aturan lama
        }.also { it.isDaemon = true; it.start() }

        // Pengawas: hanya bila tertahan di dalam read (bukan saat menulis ke aplikasi).
        Thread {
            while (true) {
                try {
                    Thread.sleep(500)
                } catch (_: InterruptedException) {
                    return@Thread
                }
                if (inRead && System.currentTimeMillis() - readStartMs > STALL_MS) {
                    try {
                        rec?.stop()
                    } catch (_: Throwable) {
                    }
                }
            }
        }.also { it.isDaemon = true; it.start() }

        val buf = ByteArray(rate / 100 * 4)  // ~10 ms stereo 16-bit
        val zeros = ByteArray(buf.size)

        // Kirim hening hidup sepanjang [ms] (kabel tidak pernah putus).
        fun writeSilence(ms: Long) {
            var left = ((ms.coerceIn(0L, 500L) * bytesPerMs).toLong() / 4) * 4
            while (left > 0) {
                val n = min(left, zeros.size.toLong()).toInt()
                out.write(zeros, 0, n)
                left -= n
            }
        }

        var silentMs = 0.0      // lama hening berturut-turut (dari data yang diterima)
        var zeroSince = 0L      // sejak kapan read mengembalikan 0
        var fails = 0           // gagal berturut-turut (buka/baca)
        var seenSeq = 0
        var armedUntil = 0L
        var triesLeft = 0
        var safetySilentMs = 0.0

        fun reopen() {
            val t0 = System.currentTimeMillis()
            closeRecord(rec)
            rec = null
            val r = openRecord(rate, bytes)
            if (r != null) {
                rec = r
                fails = 0
            } else {
                fails++
            }
            writeSilence(System.currentTimeMillis() - t0)  // isi celah selama ganti perekam
            silentMs = 0.0
            zeroSince = 0L
        }

        try {
            while (true) {
                val now0 = System.currentTimeMillis()
                // Ada kejadian pemutar baru? -> waspada sebentar.
                val seq = eventSeq
                if (seq != seenSeq) {
                    seenSeq = seq
                    armedUntil = now0 + ARM_MS
                    triesLeft = ARM_TRIES
                    silentMs = 0.0
                }
                val armed = now0 < armedUntil && triesLeft > 0
                val smart = eventsOk

                val cur = rec
                val n: Int
                if (cur != null) {
                    readStartMs = now0
                    inRead = true
                    n = try {
                        cur.read(buf, 0, buf.size)
                    } catch (_: Throwable) {
                        -1
                    }
                    inRead = false
                } else {
                    n = -1
                }

                if (n > 0) {
                    out.write(buf, 0, n)  // pipa putus -> IOException -> keluar
                    zeroSince = 0L
                    fails = 0
                    val ms = n / bytesPerMs
                    if (isSilent(buf, n)) {
                        silentMs += ms
                        safetySilentMs += ms
                    } else {
                        silentMs = 0.0
                        safetySilentMs = 0.0
                        if (armed) armedUntil = 0L  // suara hidup: sambungan sehat, berhenti waspada
                    }
                    if (smart) {
                        if (armed && silentMs >= ARM_SILENT_MS) {
                            triesLeft--
                            reopen()
                        } else if (safetySilentMs >= SAFETY_SILENT_MS) {
                            safetySilentMs = 0.0
                            reopen()  // jaring pengaman: tanda kejadian mungkin terlewat
                        }
                    } else if (silentMs >= OLD_SILENT_MS) {
                        reopen()  // aturan lama (tanpa telinga)
                    }
                } else if (n == 0) {
                    // Perekam tidak mengirim apa-apa: tetap kirim hening hidup.
                    val now = System.currentTimeMillis()
                    if (zeroSince == 0L) zeroSince = now
                    Thread.sleep(10)
                    writeSilence(10)
                    val zeroMs = System.currentTimeMillis() - zeroSince
                    val limit = when {
                        !smart -> OLD_ZERO_MS
                        armed -> ARM_SILENT_MS
                        else -> SAFETY_SILENT_MS
                    }
                    if (zeroMs >= limit) {
                        if (smart && armed) triesLeft--
                        reopen()
                    }
                } else {
                    // Error baca (perekam dihentikan pengawas/sistem) atau belum ada perekam:
                    // ini kerusakan sungguhan, buat ulang. Tidak pernah menyerah; makin sering
                    // gagal, makin pelan mencoba (maks 2 detik), sambil tetap mengirim hening.
                    fails++
                    val wait = min(2000L, 50L * fails)
                    Thread.sleep(wait)
                    writeSilence(wait)
                    reopen()
                    if (fails == 20) {
                        System.err.println("ERR:REMOTE_SUBMIX sulit dipulihkan, terus mencoba (error $n)")
                    }
                }
            }
        } catch (_: Throwable) {
            // aplikasi sudah berhenti membaca: selesai
        } finally {
            closeRecord(rec)
        }
        exitProcess(0)
    }
}
