package com.owlfile.app

import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import android.util.Base64
import android.webkit.MimeTypeMap
import com.owlfile.core.*
import java.io.File
import java.io.FileNotFoundException

/** Hands one file at a time to another app, and only after the owner chose that app. */
class Files : ContentProvider() {
    override fun onCreate(): Boolean { if (!App.ready) App.setUp(context!!); return true }
    private fun node(u: Uri): Node { val l = u.pathSegments; if (l.size < 2) throw FileNotFoundException(); val k = String(Base64.decode(l[0], FLAGS)); if (k.startsWith("vault|")) throw FileNotFoundException(); return try { Places.loc(k)?.stat() } catch (e: java.io.IOException) { null } ?: throw FileNotFoundException(l[1]) }
    override fun getType(u: Uri): String = mime(u.lastPathSegment ?: "")
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor { val n = try { node(u) } catch (e: FileNotFoundException) { null }; val cols = p ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE); val c = MatrixCursor(cols, 1); if (n != null) c.addRow(cols.map { when (it) { OpenableColumns.DISPLAY_NAME -> n.name; OpenableColumns.SIZE -> n.size; "mime_type" -> mime(n.name); "last_modified", "date_modified" -> n.time; "_data" -> if (n.fs === Places.phone) n.path else null; else -> null } }); return c }
    override fun openFile(u: Uri, mode: String): ParcelFileDescriptor {
        val n = node(u); if (n.dir) throw FileNotFoundException(n.path)
        if (n.fs === Places.phone) return ParcelFileDescriptor.open(File(n.path), ParcelFileDescriptor.parseMode(mode))
        if (n.fs is ArcFs && mode == "r") return ParcelFileDescriptor.open((n.fs as ArcFs).unpack(n.path), ParcelFileDescriptor.MODE_READ_ONLY)
        if (mode != "r") throw FileNotFoundException("read only")
        return context!!.getSystemService(StorageManager::class.java).openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, Far(n), Handler(HandlerThread("owl-far").apply { start() }.looper))
    }
    /** A file on a server, read as if it were here. One open stream serves reads that follow each other. */
    private class Far(val n: Node) : ProxyFileDescriptorCallback() {
        private var s: java.io.InputStream? = null; private var at = -1L
        override fun onGetSize() = n.size
        override fun onRead(off: Long, len: Int, b: ByteArray): Int { try { if (s == null || at != off) { if (s != null && off > at && off - at < 262144) { var k = off - at; while (k > 0) { val r = s!!.skip(k); if (r <= 0) break; k -= r }; if (k > 0) { s!!.close(); s = n.fs.read(n.path, off) } } else { s?.close(); s = n.fs.read(n.path, off) }; at = off }
            var g = 0; while (g < len) { val r = s!!.read(b, g, len - g); if (r < 0) break; g += r }; at += g; return g } catch (e: java.io.IOException) { runCatching { s?.close() }; s = null; throw ErrnoException("read", OsConstants.EIO) } }
        override fun onRelease() { runCatching { s?.close() }; android.os.Looper.myLooper()?.quitSafely() }
    }
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    companion object {
        private const val FLAGS = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        fun uri(l: Loc): Uri = Uri.Builder().scheme("content").authority("com.owlfile.app.files").appendPath(Base64.encodeToString(l.key.toByteArray(), FLAGS)).appendPath(l.name).build()
        private val more = mapOf("dwg" to "image/vnd.dwg", "dxf" to "image/vnd.dxf", "7z" to "application/x-7z-compressed", "rar" to "application/vnd.rar", "md" to "text/markdown", "kt" to "text/plain", "log" to "text/plain", "ini" to "text/plain", "cfg" to "text/plain", "conf" to "text/plain", "json" to "application/json", "yml" to "text/plain", "yaml" to "text/plain", "srt" to "text/plain", "lsp" to "text/plain", "opus" to "audio/ogg", "mkv" to "video/x-matroska", "apk" to "application/vnd.android.package-archive", "ts" to "video/mp2ts", "ifc" to "application/x-step", "m4a" to "audio/mp4", "heic" to "image/heic", "avif" to "image/avif", "epub" to "application/epub+zip", "xz" to "application/x-xz", "tgz" to "application/gzip")
        fun mime(name: String): String { val e = extOf(name); return more[e] ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(e) ?: when (Type.of(e)) { Type.IMAGE -> "image/*"; Type.VIDEO -> "video/*"; Type.AUDIO -> "audio/*"; Type.TEXT, Type.CODE -> "text/plain"; else -> "application/octet-stream" } }
        fun mime(l: List<Node>): String { val m = l.map { mime(it.name) }.distinct(); return if (m.size == 1) m[0] else m.map { it.substringBefore('/') }.distinct().let { if (it.size == 1) it[0] + "/*" else "*/*" } }
        fun send(l: List<Node>): Intent { val u = ArrayList(l.map { uri(it.loc) }); val i = if (u.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, u[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, u); i.type = mime(l); i.clipData = ClipData("files", arrayOf(i.type), ClipData.Item(u[0])).apply { u.drop(1).forEach { addItem(ClipData.Item(it)) } }; return i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        fun view(n: Node, type: String = mime(n.name)): Intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri(n.loc), type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }
}

/** A file from anywhere as a file of this phone, for what can only read those. */
object Near {
    fun get(n: Node, k: Task, at: (Float) -> Unit = {}): File {
        if (n.fs === Places.phone) return File(n.path); (n.fs as? ArcFs)?.let { return it.unpack(n.path) }
        val f = File(Places.room, sha(n.key + n.size + n.time).take(16) + "/" + safeName(n.name)); if (f.length() == n.size && f.exists()) return f
        f.parentFile!!.mkdirs(); if (Places.room.usableSpace < n.size + (50L shl 20)) throw Fail(Why.FULL, n.path); val t = File(f.parentFile, ".part"); n.fs.read(n.path).use { i -> t.outputStream().use { o -> val b = ByteArray(1 shl 16); var g = 0L; while (true) { k.check(); val r = i.read(b); if (r < 0) break; o.write(b, 0, r); g += r; at(g / maxOf(1f, n.size.toFloat())) } } }; t.renameTo(f); return f
    }
    fun forget() { Places.room.listFiles()?.forEach { it.deleteRecursively() } }
}
