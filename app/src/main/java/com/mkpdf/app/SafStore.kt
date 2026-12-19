package com.mkpdf.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.result.contract.ActivityResultContracts
import java.io.File
import java.io.IOException
import java.util.UUID

/** Same as the normal file picker, but also asks Android for permission to write back to the chosen file. */
class OpenPdfWithWrite : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        )
}

class SafStore(private val context: Context) {
    val root = File(context.filesDir,"workspace").apply { mkdirs() }
    val recovery get() = File(root,"recovery.pdf")
    /** Private copies of files handed over by other apps, so they can be reopened later. */
    val recentDir = File(root, "recent").apply { mkdirs() }
    private val maxCacheBytes = 100L * 1024 * 1024      // 100 MB total
    private val maxAgeMillis = 30L * 24 * 60 * 60 * 1000 // 30 days unused
    private val resolver get() = context.contentResolver
    private val prefs = context.getSharedPreferences("documents",Context.MODE_PRIVATE)
    // ---------------------------------------------------------------------
    // Recent files. A list of up to 15 persistable grants, newest first.
    // A grant is released only when its file leaves the list or history is cleared.
    // The actual files on disk are NEVER touched here.
    // ---------------------------------------------------------------------
    private val readWrite = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    private val maxRecents = 15

    fun persistRead(uri: Uri) {
        try { resolver.takePersistableUriPermission(uri, readWrite) }
        catch (_: SecurityException) {
            try { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            catch (_: SecurityException) { /* This provider remains usable for this session. */ }
        }
        val key = uri.toString()
        val n = name(uri); val s = size(uri)
        val list = dedupe(recents(), n, s, key).toMutableList()
        list.add(0, RecentFile(key, n, System.currentTimeMillis(), s))
        list.drop(maxRecents).forEach { release(it.uri); deleteLocalCopy(it.uri) }
        saveRecents(list.take(maxRecents))
    }

    fun recents(): List<RecentFile> {
        val raw = prefs.getString("recents", null) ?: return runCatching { migrateOldRecent() }.getOrDefault(emptyList())
        return try {
            val arr = org.json.JSONArray(raw)
            val out = mutableListOf<RecentFile>()
            val seen = HashSet<String>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val u = o.getString("uri")
                if (seen.add(u)) out.add(RecentFile(u, o.getString("name"), o.getLong("openedAt"), o.optLong("size", 0L)))
            }
            out
        } catch (_: Exception) {
            prefs.edit().remove("recents").apply()   // corrupt store: start clean instead of crashing
            emptyList()
        }
    }

    /** Older builds stored a single "recent" Uri. Keep it as the first entry once. */
    private fun migrateOldRecent(): List<RecentFile> {
        val old = prefs.getString("recent", null) ?: return emptyList()
        val uri = runCatching { Uri.parse(old) }.getOrNull() ?: return emptyList()
        val one = listOf(RecentFile(old, runCatching { name(uri) }.getOrDefault("Document.pdf"), System.currentTimeMillis(), runCatching { size(uri) }.getOrDefault(0L)))
        saveRecents(one)
        prefs.edit().remove("recent").apply()
        return one
    }

    private fun saveRecents(list: List<RecentFile>) {
        val arr = org.json.JSONArray()
        list.forEach { arr.put(org.json.JSONObject().put("uri", it.uri).put("name", it.name).put("openedAt", it.openedAt).put("size", it.size)) }
        prefs.edit().putString("recents", arr.toString()).apply()
    }

    private fun release(uri: String) {
        val u = runCatching { Uri.parse(uri) }.getOrNull() ?: return
        try { resolver.releasePersistableUriPermission(u, readWrite) } catch (_: SecurityException) {}
        try { resolver.releasePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: SecurityException) {}
    }
    /** Drop older entries that point to the same document (same name and size), removing their private copies. */
    private fun dedupe(list: List<RecentFile>, name: String, size: Long, keepUri: String): List<RecentFile> {
        val kept = mutableListOf<RecentFile>()
        for (e in list) {
            val sameDoc = e.uri != keepUri && e.name == name &&
                (size <= 0L || e.size <= 0L || e.size == size)
            if (sameDoc) { release(e.uri); deleteLocalCopy(e.uri) } else kept.add(e)
        }
        return kept
    }

    /** Forget one entry. Deletes only MKpdf's own private copy, never the user's file. */
    fun removeRecent(uri: String) {
        saveRecents(recents().filter { it.uri != uri })
        release(uri)
        deleteLocalCopy(uri)
    }

    /** Refresh the last-opened time so frequently used files stay in the cache. */
    fun touchRecent(uri: String) {
        saveRecents(recents().map { if (it.uri == uri) it.copy(openedAt = System.currentTimeMillis()) else it }
            .sortedByDescending { it.openedAt })
    }

    /** Forget the whole history. Deletes only MKpdf's own private copies. */
    fun clearRecents() {
        recents().forEach { release(it.uri); deleteLocalCopy(it.uri) }
        saveRecents(emptyList())
    }

    private fun deleteLocalCopy(uri: String) {
        if (!uri.startsWith("file://")) return
        runCatching { File(Uri.parse(uri).path ?: return).delete() }
    }

    /** File size in bytes, or 0 when the provider does not report it. Does not open the file. */
    fun size(uri: Uri): Long = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L
        } ?: 0L
    }.getOrDefault(0L)
    /** Last-modified time reported by the provider, or 0. Does not open the file. */
    fun modified(uri: Uri): Long = runCatching {
        resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L
        } ?: 0L
    }.getOrDefault(0L)

    /** Human-readable location of a history entry, without opening the file. */
    fun location(entry: RecentFile): String {
        if (entry.uri.startsWith("file://")) return "MKpdf private copy (from another app)"
        val u = runCatching { Uri.parse(entry.uri) }.getOrNull() ?: return "Unknown"
        return runCatching {
            val id = DocumentsContract.getDocumentId(u)
            when {
                id.startsWith("raw:") -> id.removePrefix("raw:")
                id.contains(':') -> id.substringAfter(':').ifBlank { u.authority ?: "Unknown" }
                else -> u.authority ?: "Unknown"
            }
        }.getOrDefault(u.authority ?: "Unknown")
    }

    /** The file behind a history entry, for sharing or printing without opening it in the engine. */
    fun fileOf(entry: RecentFile): File? {
        if (entry.uri.startsWith("file://")) {
            val f = runCatching { File(Uri.parse(entry.uri).path ?: return null) }.getOrNull()
            return f?.takeIf { it.isFile }
        }
        val u = runCatching { Uri.parse(entry.uri) }.getOrNull() ?: return null
        return runCatching { stage(u).second }.getOrNull()
    }
    /** Keep ONE private copy per document. Re-opening the same file refreshes its entry instead of duplicating it. */
    fun rememberExternal(staged: File, name: String): String? {
        val size = staged.length()
        val existing = recents().firstOrNull {
            it.uri.startsWith("file://") && it.name == name && it.size == size &&
            runCatching { File(Uri.parse(it.uri).path ?: "").isFile }.getOrDefault(false)
        }
        if (existing != null) { touchRecent(existing.uri); return existing.uri }
        val dest = File(recentDir, "${UUID.randomUUID()}.pdf")
        return try {
            staged.copyTo(dest, overwrite = true)
            val uri = Uri.fromFile(dest).toString()
            val list = dedupe(recents(), name, size, uri).toMutableList()
            list.add(0, RecentFile(uri, name, System.currentTimeMillis(), size))
            list.drop(maxRecents).forEach { release(it.uri); deleteLocalCopy(it.uri) }
            saveRecents(list.take(maxRecents))
            trimCache()
            uri
        } catch (_: Exception) { dest.delete(); null }
    }

    /** Drop entries older than 30 days, then oldest ones until the cache fits 100 MB. */
    fun trimCache() {
        val now = System.currentTimeMillis()
        var list = recents()
        val stale = list.filter { it.uri.startsWith("file://") && now - it.openedAt > maxAgeMillis }
        if (stale.isNotEmpty()) {
            stale.forEach { deleteLocalCopy(it.uri) }
            list = list.filterNot { s -> stale.any { it.uri == s.uri } }
        }
        var total = list.filter { it.uri.startsWith("file://") }.sumOf { it.size }
        val mutable = list.toMutableList()
        while (total > maxCacheBytes && mutable.isNotEmpty()) {
            val oldest = mutable.filter { it.uri.startsWith("file://") }.minByOrNull { it.openedAt } ?: break
            total -= oldest.size
            deleteLocalCopy(oldest.uri)
            mutable.remove(oldest)
        }
        saveRecents(mutable)
    }
    fun name(uri: Uri): String = resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use { c ->
        if(c.moveToFirst()) c.getString(0) else null
    } ?: "Document.pdf"
    fun stage(uri: Uri): Pair<String,File> {
        val name=name(uri);val file=File(root,"input-${UUID.randomUUID()}.bin")
        try {
            val input=resolver.openInputStream(uri) ?: throw IOException("Cannot open selected document")
            input.use { src -> file.outputStream().use { dst ->
                val buf=ByteArray(64*1024);var count=0L
                while(true) {val n=src.read(buf);if(n<0)break; count+=n
                    if(count>128L*1024*1024) throw IOException("Input exceeds 128 MiB")
                    dst.write(buf,0,n)
                }
            } }
            return name to file
        } catch(e:Exception) {file.delete();throw e}
    }
    fun write(uri: Uri, file: File) {
        // SAF cannot promise atomic replacement across providers. Save As preserves the source.
        val output=resolver.openOutputStream(uri,"wt") ?: throw IOException("Cannot write destination")
        output.use { dst -> file.inputStream().use { it.copyTo(dst,64*1024) }; dst.flush() }
    }
    /** Create a file inside a picked folder. The MIME type decides the extension the provider appends. */
    fun child(tree: Uri, name: String, mime: String = "application/pdf"): Uri {
        val parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree))
        return DocumentsContract.createDocument(resolver,parent,mime,name)
            ?: throw IOException("Provider could not create $name")
    }
    /** True when Android holds a persistable grant for this Uri (survives app restarts). */
    fun hasGrant(uri: Uri): Boolean = runCatching {
        resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
    }.getOrDefault(false)
    fun cleanInputs() {root.listFiles()?.filter { it.name.startsWith("input-") }?.forEach {it.delete()} }
    /** Temp file inside the engine's private workspace. Cleaned on startup if left behind (name starts with "input-"). */
    fun tempInput(ext: String = ".bin"): File = File(root, "input-${UUID.randomUUID()}$ext")
    /** Remove private copies that no longer belong to any history entry. */
    fun cleanOrphanCopies() {
        val keep = recents().mapNotNull { runCatching { Uri.parse(it.uri).path }.getOrNull() }.toSet()
        recentDir.listFiles()?.filter { it.absolutePath !in keep }?.forEach { it.delete() }
    }
}
