package com.example.dbxcomp

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import java.io.File

/**
 * Menyimpan file teks (JSON) di Documents/DbxComp/<sub> supaya terlihat di aplikasi Files
 * dan bisa dibagikan. Android 10+ memakai MediaStore (tanpa izin tambahan); Android 9 ke
 * bawah memakai folder Documents milik aplikasi.
 *
 * Catatan: lewat MediaStore, aplikasi hanya bisa melihat file yang dibuatnya sendiri.
 * Setelah aplikasi dipasang ulang dengan tanda tangan berbeda, file lama tetap ada di folder
 * tetapi tidak muncul di daftar.
 *
 * v3.7.2: folder Preset bisa "dihubungkan" lewat pemilih folder Android (izin folder). Selama
 * terhubung, semua file di folder itu terlihat dan bisa ditimpa, siapa pun yang dulu menulisnya,
 * jadi tidak ada lagi file kembar "nama (1)". Izin ini hilang bila aplikasi dihapus.
 *
 * v4.0: folder Peta (peta suara + sub preset EQ) bisa dihubungkan dengan cara yang sama,
 * terpisah dari folder Preset.
 */
object DocStore {
    private const val TAG = "DbxComp"
    private const val ROOT = "Documents/DbxComp"
    private const val PREFS = "dbxcomp"
    private const val KEY_TREE = "preset_tree"
    private const val KEY_DIR = "preset_dir_doc"
    private const val KEY_TREE_PETA = "peta_tree"
    private const val KEY_DIR_PETA = "peta_dir_doc"
    private const val MIME_FILE = "application/octet-stream"  // nama file dipakai apa adanya

    // ---------- Folder terhubung (izin folder / SAF) ----------

    private class Dir(val tree: Uri, val docId: String)

    /** Uri awal pemilih folder: Documents/DbxComp/Preset di memori internal. */
    fun presetInitialUri(): Uri? = try {
        DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents", "primary:$ROOT/${PresetStore.SUB}"
        )
    } catch (e: Exception) {
        null
    }

    private fun hasGrant(context: Context, tree: Uri): Boolean =
        context.contentResolver.persistedUriPermissions.any {
            it.uri == tree && it.isReadPermission && it.isWritePermission
        }

    /** Uri awal pemilih folder Peta: Documents/DbxComp (folder Peta dibuat bila belum ada). */
    fun petaInitialUri(): Uri? = try {
        DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$ROOT")
    } catch (e: Exception) {
        null
    }

    private fun keysFor(sub: String): Pair<String, String> =
        if (sub == PetaStore.SUB) KEY_TREE_PETA to KEY_DIR_PETA else KEY_TREE to KEY_DIR

    private fun presetDir(context: Context): Dir? = folderDir(context, PresetStore.SUB)

    private fun folderDir(context: Context, sub: String): Dir? {
        val (kt, kd) = keysFor(sub)
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val t = sp.getString(kt, null) ?: return null
        val id = sp.getString(kd, null) ?: return null
        return try {
            val tree = Uri.parse(t)
            if (hasGrant(context, tree)) Dir(tree, id) else null
        } catch (e: Exception) {
            null
        }
    }

    private fun dirFor(context: Context, sub: String): Dir? =
        if (sub == PresetStore.SUB || sub == PetaStore.SUB) folderDir(context, sub) else null

    /** true bila folder [sub] (Preset / Peta) sedang terhubung. */
    fun folderConnected(context: Context, sub: String): Boolean = folderDir(context, sub) != null

    /** Nama folder [sub] yang terhubung untuk ditampilkan, atau null. */
    fun folderLabel(context: Context, sub: String): String? {
        val d = folderDir(context, sub) ?: return null
        return d.docId.substringAfter(':', d.docId).ifEmpty { "(akar penyimpanan)" }
    }

    /** true bila folder preset sedang terhubung (izinnya masih ada). */
    fun presetFolderConnected(context: Context): Boolean = presetDir(context) != null

    /** Nama folder yang terhubung untuk ditampilkan, atau null. */
    fun presetFolderLabel(context: Context): String? = folderLabel(context, PresetStore.SUB)

    private class Child(val name: String, val docId: String, val isDir: Boolean)

    private fun children(context: Context, tree: Uri, docId: String): List<Child> {
        val out = ArrayList<Child>()
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val c = context.contentResolver.query(
            uri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            ),
            null, null, null
        ) ?: return out
        c.use {
            while (it.moveToNext()) {
                val id = it.getString(0) ?: continue
                val name = it.getString(1) ?: continue
                val mime = it.getString(2)
                out.add(Child(name, id, mime == DocumentsContract.Document.MIME_TYPE_DIR))
            }
        }
        return out
    }

    /**
     * Simpan izin folder hasil pemilih. Bila yang ditunjuk folder DbxComp atau Documents, folder
     * Preset di dalamnya yang dipakai. Mengembalikan jumlah preset yang terlihat, atau -1 gagal.
     */
    fun connectPresetFolder(context: Context, tree: Uri): Int = connectFolder(context, tree, PresetStore.SUB)

    /**
     * v4.0: hubungkan folder [sub] (Preset atau Peta). Untuk Peta: bila yang ditunjuk folder
     * DbxComp (atau Documents), folder Peta di dalamnya dipakai, dan dibuat bila belum ada.
     * Mengembalikan jumlah file .json yang terlihat, atau -1 bila gagal.
     */
    fun connectFolder(context: Context, tree: Uri, sub: String): Int {
        val (kt, kd) = keysFor(sub)
        return try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(tree, flags)
            var id = DocumentsContract.getTreeDocumentId(tree)
            // Turun ke DbxComp/Preset bila perlu.
            for (step in listOf("DbxComp", sub)) {
                val kids = children(context, tree, id)
                if (kids.any { !it.isDir && it.name.endsWith(".json") }) break
                val next = kids.firstOrNull { it.isDir && it.name.equals(step, ignoreCase = true) }
                if (next != null) id = next.docId
            }
            if (sub == PetaStore.SUB) {
                // Masih di DbxComp / Documents dan folder Peta belum ada: buat.
                val last = id.substringAfter(':', id).substringAfterLast('/')
                if (last.equals("DbxComp", ignoreCase = true) || last.equals("Documents", ignoreCase = true)) {
                    val target: String? = if (last.equals("Documents", ignoreCase = true)) {
                        children(context, tree, id).firstOrNull { it.isDir && it.name.equals("DbxComp", ignoreCase = true) }?.docId
                            ?: DocumentsContract.createDocument(
                                context.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, id),
                                DocumentsContract.Document.MIME_TYPE_DIR, "DbxComp"
                            )?.let { DocumentsContract.getDocumentId(it) }
                    } else id
                    if (target != null) {
                        val peta: String? = children(context, tree, target).firstOrNull {
                            it.isDir && it.name.equals(sub, ignoreCase = true)
                        }?.docId ?: DocumentsContract.createDocument(
                            context.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, target),
                            DocumentsContract.Document.MIME_TYPE_DIR, sub
                        )?.let { DocumentsContract.getDocumentId(it) }
                        id = peta ?: target
                    }
                }
            }
            // Lepas izin folder lama bila beda dan tidak dipakai folder lain.
            val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val old = sp.getString(kt, null)
            val otherKey = if (kt == KEY_TREE) KEY_TREE_PETA else KEY_TREE
            if (old != null && old != tree.toString() && sp.getString(otherKey, null) != old) {
                try {
                    context.contentResolver.releasePersistableUriPermission(Uri.parse(old), flags)
                } catch (e: Exception) {
                }
            }
            sp.edit().putString(kt, tree.toString()).putString(kd, id).apply()
            list(context, sub).size
        } catch (e: Exception) {
            Log.e(TAG, "Gagal menghubungkan folder", e)
            -1
        }
    }

    fun disconnectPresetFolder(context: Context) = disconnectFolder(context, PresetStore.SUB)

    fun disconnectFolder(context: Context, sub: String) {
        val (kt, kd) = keysFor(sub)
        val otherKey = if (kt == KEY_TREE) KEY_TREE_PETA else KEY_TREE
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val old = sp.getString(kt, null)
        if (old != null && sp.getString(otherKey, null) != old) {
            try {
                context.contentResolver.releasePersistableUriPermission(
                    Uri.parse(old),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: Exception) {
            }
        }
        sp.edit().remove(kt).remove(kd).apply()
    }

    private fun treeFind(context: Context, d: Dir, fileName: String): Uri? {
        val ch = children(context, d.tree, d.docId).firstOrNull { !it.isDir && it.name == fileName }
            ?: return null
        return DocumentsContract.buildDocumentUriUsingTree(d.tree, ch.docId)
    }

    // ---------- MediaStore / folder aplikasi ----------

    private fun relPath(sub: String) = "$ROOT/$sub"

    private fun collection(): Uri =
        MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    private fun legacyDir(context: Context, sub: String): File {
        val base = context.getExternalFilesDir("Documents") ?: context.filesDir
        val dir = File(base, "DbxComp/$sub")
        dir.mkdirs()
        return dir
    }

    private fun findUri(context: Context, sub: String, fileName: String): Uri? {
        val c = context.contentResolver.query(
            collection(),
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND " +
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
            arrayOf(relPath(sub) + "%", fileName),
            null
        ) ?: return null
        return c.use {
            if (it.moveToFirst()) ContentUris.withAppendedId(collection(), it.getLong(0)) else null
        }
    }

    /** Menulis (atau menimpa) file teks. Mengembalikan lokasi yang bisa ditampilkan, atau null. */
    fun write(context: Context, sub: String, fileName: String, text: String): String? {
        try {
            val bytes = text.toByteArray(Charsets.UTF_8)
            val d = dirFor(context, sub)
            if (d != null) {
                val resolver = context.contentResolver
                val uri = treeFind(context, d, fileName) ?: DocumentsContract.createDocument(
                    resolver, DocumentsContract.buildDocumentUriUsingTree(d.tree, d.docId), MIME_FILE, fileName
                ) ?: return null
                val out = resolver.openOutputStream(uri, "wt") ?: return null
                out.use { it.write(bytes) }
                return (folderLabel(context, sub) ?: sub) + "/" + fileName
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                var uri = findUri(context, sub, fileName)
                if (uri == null) {
                    val cv = ContentValues()
                    cv.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                    cv.put(MediaStore.MediaColumns.RELATIVE_PATH, relPath(sub))
                    uri = resolver.insert(collection(), cv)
                }
                if (uri == null) return null
                val out = resolver.openOutputStream(uri, "wt") ?: return null
                out.use { it.write(bytes) }
                return relPath(sub) + "/" + fileName
            } else {
                val f = File(legacyDir(context, sub), fileName)
                f.writeBytes(bytes)
                return f.absolutePath
            }
        } catch (e: Exception) {
            Log.e(TAG, "Gagal menulis $fileName", e)
            return null
        }
    }

    fun read(context: Context, sub: String, fileName: String): String? {
        try {
            val d = dirFor(context, sub)
            if (d != null) {
                val uri = treeFind(context, d, fileName) ?: return null
                val input = context.contentResolver.openInputStream(uri) ?: return null
                return input.use { String(it.readBytes(), Charsets.UTF_8) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val uri = findUri(context, sub, fileName) ?: return null
                val input = context.contentResolver.openInputStream(uri) ?: return null
                return input.use { String(it.readBytes(), Charsets.UTF_8) }
            } else {
                val f = File(legacyDir(context, sub), fileName)
                return if (f.exists()) f.readText(Charsets.UTF_8) else null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Gagal membaca $fileName", e)
            return null
        }
    }

    /** Daftar nama file .json di folder [sub], terurut. */
    fun list(context: Context, sub: String): List<String> {
        val out = ArrayList<String>()
        try {
            val d = dirFor(context, sub)
            if (d != null) {
                for (ch in children(context, d.tree, d.docId)) {
                    if (!ch.isDir && ch.name.endsWith(".json")) out.add(ch.name)
                }
                return out.distinct().sorted()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val c = context.contentResolver.query(
                    collection(),
                    arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                    arrayOf(relPath(sub) + "%"),
                    null
                )
                if (c != null) {
                    c.use {
                        while (it.moveToNext()) {
                            val n = it.getString(0)
                            if (n != null && n.endsWith(".json")) out.add(n)
                        }
                    }
                }
            } else {
                val files = legacyDir(context, sub).listFiles()
                if (files != null) {
                    for (f in files) if (f.name.endsWith(".json")) out.add(f.name)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Gagal membaca daftar $sub", e)
        }
        return out.distinct().sorted()
    }

    fun delete(context: Context, sub: String, fileName: String): Boolean {
        try {
            val d = dirFor(context, sub)
            if (d != null) {
                val uri = treeFind(context, d, fileName) ?: return false
                return DocumentsContract.deleteDocument(context.contentResolver, uri)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val uri = findUri(context, sub, fileName) ?: return false
                return context.contentResolver.delete(uri, null, null) > 0
            } else {
                return File(legacyDir(context, sub), fileName).delete()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Gagal menghapus $fileName", e)
            return false
        }
    }

    /**
     * Membuka menu bagikan. Android 10+: file-nya langsung dilampirkan. Android 9 ke bawah:
     * isi JSON dibagikan sebagai teks.
     */
    fun share(context: Context, sub: String, fileName: String, text: String) {
        val send = Intent(Intent.ACTION_SEND)
        var uri: Uri? = null
        val d = try { dirFor(context, sub) } catch (e: Exception) { null }
        if (d != null) {
            uri = try { treeFind(context, d, fileName) } catch (e: Exception) { null }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            uri = findUri(context, sub, fileName)
        }
        if (uri != null) {
            send.type = "application/json"
            send.putExtra(Intent.EXTRA_STREAM, uri)
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else {
            send.type = "text/plain"
            send.putExtra(Intent.EXTRA_TEXT, text)
        }
        send.putExtra(Intent.EXTRA_SUBJECT, fileName)
        context.startActivity(Intent.createChooser(send, "Bagikan $fileName"))
    }
}
