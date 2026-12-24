package com.example.dbxcomp

import android.content.Context
import android.os.Binder
import android.os.Parcel
import android.os.Process

/**
 * Sub master (v4.5), sisi service. Dijalankan Shizuku sebagai UserService di proses TERPISAH
 * ber-UID 0 (backend Root Magisk). Shizuku memberi [ctx] lewat konstruktor.
 *
 * Perintah (Binder transaction, seperti ProbeService di DBX PoC):
 *  1 MULAI  : data = IntArray uidKecuali -> jawab "ok" atau "error: ..."
 *  2 TULIS  : data = ByteArray PCM 16-bit little-endian, stereo selang-seling, 48000 Hz (satu arah)
 *  3 BERHENTI
 *  4 STATUS : jawab teks ringkas
 *
 * Pengaman: bila tidak ada kiriman TULIS selama [BATAS_SEPI_MS] saat aktif, routing dicabut
 * sendiri supaya mic virtual tidak tertinggal membajak mic aplikasi lain bila DbxComp mati.
 */
class SubMasterService(private val ctx: Context?) : Binder() {

    constructor() : this(null)

    private val kunci = Any()
    private var sub: SubMaster? = null
    @Volatile private var blok = 0L
    @Volatile private var terakhirMs = 0L
    @Volatile private var pesan = "belum mulai"
    private var jaga: Thread? = null

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code == KODE_TULIS) {
            tulis(data)
            return true
        }
        if (code in KODE_MULAI..KODE_STATUS) {
            // Pemanggil = proses Shizuku sendiri, bukan app (cek izin MODIFY_AUDIO_ROUTING), seperti ProbeService.
            val token = Binder.clearCallingIdentity()
            val hasil = try {
                when (code) {
                    KODE_MULAI -> mulai(data.createIntArray() ?: IntArray(0), data.readInt())
                    KODE_BERHENTI -> berhenti("dihentikan aplikasi")
                    else -> status()
                }
            } catch (e: Throwable) {
                "error: ${unwrap(e)}"
            } finally {
                Binder.restoreCallingIdentity(token)
            }
            reply?.writeNoException()
            reply?.writeString(hasil)
            return true
        }
        return super.onTransact(code, data, reply, flags)
    }

    private fun unwrap(e: Throwable): Throwable = (e as? java.lang.reflect.InvocationTargetException)?.cause ?: e

    private fun mulai(uidKecuali: IntArray, targetUid: Int = -1): String = synchronized(kunci) {
        if (Process.myUid() != 0) {
            return "error: UID service ${Process.myUid()}, bukan 0. Jalankan Shizuku dengan backend Root Magisk."
        }
        val c = ctx ?: return "error: Shizuku tidak memberi Context ke service"
        sub?.let { runCatching { it.berhenti() } }
        sub = null
        val s = SubMaster(c)
        try {
            // UID aplikasi DbxComp (dari aplikasi) + UID 0 service ini dikecualikan dari pengalihan mic.
            s.mulai((uidKecuali.toList() + Process.myUid()).distinct().toIntArray(), targetUid)
        } catch (e: Throwable) {
            runCatching { s.berhenti() }
            pesan = "gagal: ${unwrap(e)}"
            return "error: ${unwrap(e)}"
        }
        sub = s
        blok = 0
        terakhirMs = System.currentTimeMillis()
        pesan = "aktif"
        mulaiPenjaga()
        return "ok"
    }

    private fun tulis(data: Parcel) {
        val s = sub ?: return
        val b = data.createByteArray() ?: return
        val n = b.size / 2
        if (n == 0) return
        val pcm = ShortArray(n)
        for (i in 0 until n) {
            pcm[i] = ((b[2 * i + 1].toInt() shl 8) or (b[2 * i].toInt() and 0xFF)).toShort()
        }
        terakhirMs = System.currentTimeMillis()
        blok++
        s.tulis(pcm, n)
    }

    private fun berhenti(alasan: String): String = synchronized(kunci) {
        val s = sub
        sub = null
        if (s != null) runCatching { s.berhenti() }
        pesan = "berhenti: $alasan"
        return "ok"
    }

    private fun status(): String = "aktif=${if (sub != null) 1 else 0} blok=$blok pesan=$pesan"

    private fun mulaiPenjaga() {
        if (jaga?.isAlive == true) return
        jaga = Thread({
            while (true) {
                try {
                    Thread.sleep(1000)
                } catch (_: InterruptedException) {
                    return@Thread
                }
                if (sub != null && System.currentTimeMillis() - terakhirMs > BATAS_SEPI_MS) {
                    berhenti("tidak ada kiriman dari aplikasi ${BATAS_SEPI_MS / 1000} detik")
                }
            }
        }, "dbx-submaster-penjaga").also {
            it.isDaemon = true
            it.start()
        }
    }

    companion object {
        const val KODE_MULAI = 1
        const val KODE_TULIS = 2
        const val KODE_BERHENTI = 3
        const val KODE_STATUS = 4
        const val BATAS_SEPI_MS = 5000L
    }
}
