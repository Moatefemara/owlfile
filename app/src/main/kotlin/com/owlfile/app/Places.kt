package com.owlfile.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.owlfile.core.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.*

/** A disk that is in the phone now. */
class Volume(val key: String, val top: Loc, val title: String, val main: Boolean, val usb: Boolean, val open: Boolean, val sys: StorageVolume?) {
    val total get() = top.fs.total(top.path); val free get() = top.fs.free(top.path)
    val icon get() = if (main) R.drawable.ic_phone else if (usb) R.drawable.ic_usb else R.drawable.ic_sd
}

object Places {
    @Volatile var volumes: List<Volume> = emptyList(); private set
    @Volatile private var cards: Map<String, SafFs> = emptyMap()
    val main: String get() = Environment.getExternalStorageDirectory().path
    val phone = PhoneFs()
    private val nets = HashMap<String, Fs>()
    private val inside = HashMap<String, Fs>()
    @Volatile var vault: VaultFs? = null

    class PhoneFs : LocalFs("file", { volumes.filter { it.top.fs === Places.phone }.map { it.top.path }.ifEmpty { listOf(main) } }) {
        /** Before Android 11 a card could be read like any folder, but only written to through the system's own door. */
        private fun card(p: String): Pair<SafFs, String>? = cards.entries.firstOrNull { p == it.key || p.startsWith(it.key + "/") }?.let { it.value to p.removePrefix(it.key).ifEmpty { "/" } }
        private fun shut(p: String): Boolean = Build.VERSION.SDK_INT < 30 && volumes.any { !it.main && it.top.fs === this && (p == it.top.path || p.startsWith(it.top.path + "/")) }
        private inline fun <T> door(p: String, plain: () -> T, card: (SafFs, String) -> T): T { val c = card(p); return if (c != null) card(c.first, c.second) else if (shut(p)) throw Fail(Why.DENIED, p, null, "card") else plain() }
        /** One short question to the system, without Java's longer way round. Java's own answer drops the parts of a second on older phones, so both ways in must be this one, or a file looks changed when it is not. */
        private fun ask(path: String): Node {
            var s = android.system.Os.lstat(path); val link = android.system.OsConstants.S_ISLNK(s.st_mode); if (link) try { s = android.system.Os.stat(path) } catch (e: android.system.ErrnoException) { }
            val dir = android.system.OsConstants.S_ISDIR(s.st_mode); return Node(this, path, dir, if (dir && !link) 0 else s.st_size, if (Build.VERSION.SDK_INT >= 27) s.st_mtim.tv_sec * 1000 + s.st_mtim.tv_nsec / 1_000_000 else s.st_mtime * 1000, link)
        }
        override fun look(path: String): Node? = try { ask(path) } catch (e: android.system.ErrnoException) { null }
        override fun stat(path: String): Node? = try { ask(path) } catch (e: android.system.ErrnoException) { if (e.errno == android.system.OsConstants.ENOENT || e.errno == android.system.OsConstants.ENOTDIR) null else super.stat(path) }
        override fun write(path: String, append: Boolean, size: Long): Out = door(path, { super.write(path, append, size) }) { f, p -> f.write(p, append, size) }
        override fun mkdir(path: String) = door(path, { super.mkdir(path) }) { f, p -> f.mkdir(p) }
        override fun remove(path: String) = door(path, { super.remove(path) }) { f, p -> f.remove(p) }
        override fun rename(from: String, to: String) = door(from, { super.rename(from, to) }) { f, p -> f.rename(p, card(to)?.second ?: throw Fail(Why.UNSUPPORTED, to)) }
    }

    fun load() {
        refresh(); Disks.pulled = { p -> p.startsWith("/storage/") && !inside(p, main) && volumes().none { inside(p, it) } }
        // Java's own way of asking hides the reason of a failure.
        Disks.sync = { d -> try { android.system.Os.fsync(d) } catch (e: android.system.ErrnoException) { if (e.errno !in listOf(android.system.OsConstants.EINVAL, android.system.OsConstants.ENOTSUP, android.system.OsConstants.ENOSYS)) throw IOException(e.message, e) } }
        // A card going in or out is seen at once, on whatever page is open.
        val f = android.content.IntentFilter().apply { for (x in listOf(Intent.ACTION_MEDIA_MOUNTED, Intent.ACTION_MEDIA_UNMOUNTED, Intent.ACTION_MEDIA_EJECT, Intent.ACTION_MEDIA_REMOVED, Intent.ACTION_MEDIA_BAD_REMOVAL)) addAction(x); addDataScheme("file") }
        val b = object : android.content.BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { ui.removeCallbacks(look); ui.postDelayed(look, 400) } }
        if (Build.VERSION.SDK_INT >= 33) App.me.registerReceiver(b, f, Context.RECEIVER_EXPORTED) else App.me.registerReceiver(b, f)
    }
    private val look = Runnable { refresh(); Jobs.watchers.forEach { it.changed(emptySet()) } }
    private fun mounted() = try { App.me.getSystemService(StorageManager::class.java).storageVolumes.filter { it.state == Environment.MEDIA_MOUNTED || it.state == Environment.MEDIA_MOUNTED_READ_ONLY } } catch (e: Exception) { emptyList() }
    private fun volumes(): List<String> = mounted().mapNotNull { v -> v.uuid?.let { "/storage/$it" } }
    fun here(uuid: String) = mounted().any { it.uuid == uuid }
    /** Which disks are in. Quick enough for any thread. */
    fun refresh(): Boolean {
        val sm = App.me.getSystemService(StorageManager::class.java); val trees = App.me.contentResolver.persistedUriPermissions.filter { it.isWritePermission && DocumentsContract.isTreeUri(it.uri) }.associateBy { DocumentsContract.getTreeDocumentId(it.uri).substringBefore(':') }
        val out = ArrayList<Volume>(); val c = HashMap<String, SafFs>()
        for (v in try { sm.storageVolumes } catch (e: Exception) { emptyList() }) {
            if (v.state != Environment.MEDIA_MOUNTED && v.state != Environment.MEDIA_MOUNTED_READ_ONLY) continue
            val dir = if (Build.VERSION.SDK_INT >= 30) v.directory else try { File(StorageVolume::class.java.getMethod("getPath").invoke(v) as String) } catch (e: Exception) { if (v.isPrimary) Environment.getExternalStorageDirectory() else null }
            val id = v.uuid ?: if (v.isPrimary) "primary" else continue; val said = v.getDescription(App.me).orEmpty(); val usb = !v.isPrimary && Regex("usb|otg|يو ?إس ?بي", RegexOption.IGNORE_CASE).containsMatchIn(said)
            val title = if (v.isPrimary) t("ذاكرة الموبايل", "Phone storage") else (if (usb) t("فلاشة USB", "USB drive") else t("كارت الذاكرة", "Memory card")).let { k -> val n = out.count { o -> !o.main && o.usb == usb }; if (n == 0) k else "$k ${n + 1}" }
            if (dir != null && (v.isPrimary || dir.canRead())) { out.add(Volume(id, Loc(phone, dir.path), title, v.isPrimary, usb, true, v)); if (!v.isPrimary && Build.VERSION.SDK_INT < 30) trees[id]?.let { c[dir.path] = SafFs(id, it.uri) } }
            else { val g = trees[id]; val f = g?.let { SafFs(id, it.uri) }; out.add(Volume(id, if (f != null) Loc(f, "/") else Loc(phone, dir?.path ?: "/storage/$id"), title, false, usb, f != null, v)); if (f != null) synchronized(inside) { inside[f.id] = f } }
        }
        if (out.none { it.main }) out.add(0, Volume("primary", Loc(phone, main), t("ذاكرة الموبايل", "Phone storage"), true, false, true, null))
        val was = volumes.map { it.key + it.open }; volumes = out.sortedByDescending { it.main }; cards = c
        return was != volumes.map { it.key + it.open }
    }
    /** The system's own question for one disk. */
    fun door(v: Volume): Intent? = v.sys?.let { s -> if (Build.VERSION.SDK_INT >= 29) s.createOpenDocumentTreeIntent() else @Suppress("DEPRECATION") Intent(Intent.ACTION_OPEN_DOCUMENT_TREE) }
    fun volumeOf(l: Loc): Volume? = volumes.filter { it.top.fs.id == l.fs.id && com.owlfile.core.inside(l.path, it.top.path) }.maxByOrNull { it.top.path.length }

    /** A place by the name that a journal or a favourite kept of it. Null when it isn't here now. May have to call a server. */
    fun fs(id: String): Fs? = when {
        id == "file" -> phone; id == "vault" -> vault
        id.startsWith("net:") -> synchronized(nets) { nets[id] ?: Lan.all().firstOrNull { "net:" + it.id == id }?.let { s -> Lan.open(s) }?.also { nets[id] = it } }
        else -> synchronized(inside) { inside[id] }
    }
    fun loc(key: String): Loc? { val i = key.indexOf('|'); if (i < 0) return null; return fs(key.substring(0, i))?.let { Loc(it, key.substring(i + 1)) } }
    fun keep(f: Fs) { synchronized(inside) { inside[f.id] = f } }
    fun drop(id: String) { synchronized(nets) { nets.remove(id) }?.let { f -> later({ f.close() }) } }

    fun bin(l: Loc): Bin? = l.fs.binRoot(l.path)?.let { Bin(l.fs, it) }
    fun bins(): List<Bin> = volumes.filter { it.open }.mapNotNull { bin(it.top) }
    val bin: (Loc) -> Bin? = { bin(it) }

    /** What Android keeps from every app, this one included. */
    fun closed(l: Loc): Boolean = l.fs === phone && Build.VERSION.SDK_INT >= 30 && volumes.any { v -> v.top.fs === phone && Regex("(?i)" + Regex.escape(v.top.path) + "/Android/(data|obb)(/.*)?").matches(l.path) } && File(l.path).list().let { it == null || it.isEmpty() }

    // Favourites and folders gone to lately
    private fun read(k: String): List<String> = try { JSONArray(App.prefs.getString(k, "[]")).let { a -> (0 until a.length()).map { a.getString(it) } } } catch (e: Exception) { emptyList() }
    private fun save(k: String, l: List<String>) = App.prefs.edit().putString(k, JSONArray(l).toString()).apply()
    var stars: List<String> get() = read("stars"); set(v) = save("stars", v)
    fun star(l: Loc, on: Boolean) { stars = (stars - l.key).let { if (on) it + l.key else it } }
    fun starred(l: Loc) = l.key in stars
    var ways: List<String> get() = read("ways"); set(v) = save("ways", v.take(12))
    fun went(l: Loc) { if (l.fs.id == "vault" || l.fs.id.startsWith("arc:") || volumes.any { it.top == l }) return; ways = listOf(l.key) + (ways - l.key) }

    fun title(l: Loc): String = volumes.firstOrNull { it.top == l }?.title ?: if (l.path == "/") when { l.fs.id == "vault" -> t("الخزنة", "Vault"); l.fs is ArcFs -> (l.fs as ArcFs).outer.name; l.fs.id.startsWith("net:") -> Lan.all().firstOrNull { "net:" + it.id == l.fs.id }?.title ?: ""; else -> t("الملفات", "Files") } else known(l) ?: if (l.fs === phone && up(l.path) == "/storage") t("كارت الذاكرة", "Memory card") else l.name
    /** The usual folders by the names people call them, with the real name kept on the file itself. */
    fun known(l: Loc): String? = if (l.fs !== phone || !App.arabic || up(l.path) != main) null else when (l.name) { "Download" -> "التنزيلات"; "DCIM" -> "الكاميرا"; "Pictures" -> "الصور"; "Documents" -> "المستندات"; "Movies" -> "الأفلام"; "Music" -> "الموسيقى"; else -> null }
    /** From the top of the disk to this folder. */
    fun trail(l: Loc): List<Loc> { val out = ArrayList<Loc>(); val stop = volumeOf(l)?.top?.path ?: "/"; var p = l.path; while (true) { out.add(Loc(l.fs, p)); if (p == stop || p == "/") break; p = up(p) }; (l.fs as? ArcFs)?.let { return trail(it.outer.up) + out.asReversed() }; return out.asReversed() }

    fun allowed(): Boolean = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else App.me.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED
    val room: File get() = File(App.me.cacheDir, "room").apply { mkdirs() }
}

/** A disk that Android only opens through its own document door. */
class SafFs(private val uuid: String, private val tree: Uri) : Fs("saf:$uuid") {
    private val cr get() = App.me.contentResolver
    private val top = DocumentsContract.getTreeDocumentId(tree).substringAfter(':').trim('/')
    private fun id(p: String) = uuid + ":" + listOf(top, p.trim('/')).filter { it.isNotEmpty() }.joinToString("/")
    private fun uri(p: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id(p))
    private val cols = arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
    private fun <T> go(p: String, f: () -> T): T = try { open(p, f) } catch (e: Fail) { throw if (e.why != Why.CANCELLED && !Places.here(uuid)) Fail(Why.UNMOUNTED, p, e) else e }
    /** Some makers' providers do the work and then complain. What is on the disk afterwards is what counts. */
    private fun really(p: String, f: () -> Unit, did: () -> Boolean) { try { f() } catch (e: Exception) { if (!Places.here(uuid) || !did()) throw e } }
    private fun <T> open(p: String, f: () -> T): T = try { f() } catch (e: Fail) { throw e } catch (e: FileNotFoundException) { throw Fail(if ("EACCES" in (e.message ?: "")) Why.DENIED else Why.GONE, p, e) } catch (e: IOException) { throw explain(e, p) } catch (e: SecurityException) { throw Fail(Why.DENIED, p, e, "card") } catch (e: IllegalArgumentException) { throw Fail(if (e.cause is FileNotFoundException || "Missing file" in (e.message ?: "")) Why.GONE else Why.IO, p, e) } catch (e: IllegalStateException) { throw Fail(Why.IO, p, e) }
    override fun list(path: String): List<Node> = go(path) { cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id(path)), cols, null, null, null)?.use { c -> val l = ArrayList<Node>(c.count); while (c.moveToNext()) l.add(Node(this, join(path, c.getString(0)), c.getString(1) == Document.MIME_TYPE_DIR, c.getLong(2), c.getLong(3))); l } ?: throw Fail(Why.UNMOUNTED, path) }
    override fun stat(path: String): Node? = try { go(path) { cr.query(uri(path), cols, null, null, null)?.use { c -> if (c.moveToFirst()) Node(this, path, c.getString(1) == Document.MIME_TYPE_DIR, c.getLong(2), c.getLong(3)) else null } } } catch (e: Fail) { if (e.why == Why.GONE) null else throw e }
    private fun fd(p: String, mode: String): ParcelFileDescriptor = cr.openFileDescriptor(uri(p), mode) ?: throw Fail(Why.IO, p)
    override fun read(path: String, from: Long): InputStream = go(path) { val s = ParcelFileDescriptor.AutoCloseInputStream(fd(path, "r")); if (from > 0) s.channel.position(from); s }
    private fun make(p: String, mime: String) { if (stat(p) != null) throw Fail(Why.EXISTS, p); val n = p.substringAfterLast('/'); val u = DocumentsContract.createDocument(cr, uri(up(p)), mime, n) ?: throw Fail(Why.IO, p)
        val got = DocumentsContract.getDocumentId(u).substringAfterLast('/').substringAfterLast(':'); if (got != n) { val w = try { DocumentsContract.renameDocument(cr, u, n) } catch (e: Exception) { null }; if (w == null || stat(p) == null) { DocumentsContract.deleteDocument(cr, w ?: u); throw Fail(Why.BAD_NAME, p) } } }
    override fun write(path: String, append: Boolean, size: Long): Out = go(path) {
        if (!append) make(path, "application/octet-stream"); val d = fd(path, "rw"); val o = ParcelFileDescriptor.AutoCloseOutputStream(d); if (append) o.channel.position(o.channel.size())
        object : Out() { override fun write(b: ByteArray, off: Int, len: Int) = go(path) { o.write(b, off, len) }; override fun sync() = go(path) { Disks.sync(d.fileDescriptor) }; override fun close() = go(path) { o.close() } }
    }
    override fun mkdir(path: String) { go(path) { make(path, Document.MIME_TYPE_DIR) } }
    override fun rename(from: String, to: String) { go(to) { really(to, { shift(from, to) }) { from != to && stat(to) != null && stat(from) == null } } }
    private fun shift(from: String, to: String) { run {
        if (from == to) return; if (stat(to) != null && !from.equals(to, true)) throw Fail(Why.EXISTS, to); var u = uri(from); var at = from
        if (up(from) != up(to)) { val n = from.substringAfterLast('/'); val mid = join(up(to), n)
            // The move keeps the old name for a moment, so it must be free there too.
            if (stat(mid) != null) { val tmp = join(up(from), ".owl-" + java.lang.Long.toHexString(System.nanoTime())); u = DocumentsContract.renameDocument(cr, u, tmp.substringAfterLast('/')) ?: uri(tmp); at = tmp }
            u = try { DocumentsContract.moveDocument(cr, u, uri(up(from)), uri(up(to))) } catch (e: Exception) { if (at != from) DocumentsContract.renameDocument(cr, uri(at), n); throw e } ?: uri(join(up(to), at.substringAfterLast('/'))); at = join(up(to), at.substringAfterLast('/')) }
        if (at.substringAfterLast('/') != to.substringAfterLast('/')) DocumentsContract.renameDocument(cr, u, to.substringAfterLast('/'))
        if (stat(to) == null) throw Fail(Why.IO, to)
    } }
    override fun remove(path: String) { go(path) { val n = stat(path) ?: throw Fail(Why.GONE, path); if (n.dir && list(path).isNotEmpty()) throw Fail(Why.NOT_EMPTY, path); really(path, { if (!DocumentsContract.deleteDocument(cr, uri(path))) throw Fail(Why.IO, path) }) { stat(path) == null } } }
    override fun volume(path: String) = id
    override fun binRoot(path: String) = "/"
    override val keepsTime get() = false
}

/** Small secrets, locked with a key that never leaves the phone's own key store. */
object Safe {
    private const val A = "owlfile"
    private fun key(): javax.crypto.SecretKey { val ks = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }; (ks.getKey(A, null) as? javax.crypto.SecretKey)?.let { return it }
        return javax.crypto.KeyGenerator.getInstance("AES", "AndroidKeyStore").apply { init(android.security.keystore.KeyGenParameterSpec.Builder(A, 3).setBlockModes("GCM").setEncryptionPaddings("NoPadding").setKeySize(256).build()) }.generateKey() }
    fun lock(b: ByteArray): String { val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding"); c.init(1, key()); val d = c.doFinal(b); return android.util.Base64.encodeToString(byteArrayOf(c.iv.size.toByte()) + c.iv + d, 2) }
    fun open(s: String): ByteArray? = try { val b = android.util.Base64.decode(s, 2); val n = b[0].toInt(); val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding"); c.init(2, key(), javax.crypto.spec.GCMParameterSpec(128, b, 1, n)); c.doFinal(b, 1 + n, b.size - 1 - n) } catch (e: Exception) { null }
}

/** The servers that the owner added. */
object Lan {
    fun all(): List<Server> = try { JSONArray(App.prefs.getString("servers", "[]")).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { Server(it.getString("id"), Net.valueOf(it.getString("kind")), it.getString("title"), it.getString("host"), it.getInt("port"), it.optString("user"), it.optString("path"), it.optBoolean("secure", true), it.optString("print")) } } } } catch (e: Exception) { emptyList() }
    private fun put(l: List<Server>) = App.prefs.edit().putString("servers", JSONArray(l.map { JSONObject().put("id", it.id).put("kind", it.kind.name).put("title", it.title).put("host", it.host).put("port", it.port).put("user", it.user).put("path", it.path).put("secure", it.secure).put("print", it.print) }).toString()).apply()
    fun save(s: Server, password: String?) { put(all().filter { it.id != s.id } + s); if (password != null) App.prefs.edit().putString("pw:" + s.id, Safe.lock(password.toByteArray())).apply(); Places.drop("net:" + s.id) }
    fun forget(s: Server) { put(all().filter { it.id != s.id }); App.prefs.edit().remove("pw:" + s.id).apply(); Places.stars = Places.stars.filter { !it.startsWith("net:${s.id}|") }; Places.ways = Places.ways.filter { !it.startsWith("net:${s.id}|") }; Places.drop("net:" + s.id) }
    fun password(s: Server): String = App.prefs.getString("pw:" + s.id, null)?.let { Safe.open(it) }?.decodeToString() ?: ""
    fun open(s: Server, password: String = password(s)): Fs = Servers.open(s, password) { print -> if (s.print.isEmpty()) { s.print = print; if (all().any { it.id == s.id }) put(all().map { if (it.id == s.id) s else it }); true } else s.print == print }
}

fun size(b: Long): String { if (b < 0) return t("مش معروف", "unknown"); var v = b.toDouble(); var i = 0; while (v >= 1000 && i < 5) { v /= 1024; i++ }; val u = if (App.arabic) arrayOf("بايت", "كيلو", "ميجا", "جيجا", "تيرا", "بيتا")[i] else arrayOf("B", "KB", "MB", "GB", "TB", "PB")[i]; return (if (i == 0) b.toString() else java.lang.String.format(java.util.Locale.ENGLISH, if (v < 10) "%.2f" else if (v < 100) "%.1f" else "%.0f", v).let { if ('.' in it) it.trimEnd('0').trimEnd('.') else it }) + " " + u }
private val months = arrayOf("يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو", "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر")
private val monthsEn = arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
fun month(m: Int) = if (App.arabic) months[m] else monthsEn[m]
fun date(ms: Long, long: Boolean = false): String {
    if (ms <= 0) return ""; val c = java.util.Calendar.getInstance(); val y = c.get(1); val d = c.get(6); c.timeInMillis = ms; val h = c.get(10).let { if (it == 0) 12 else it }
    val at = "$h:${c.get(12).toString().padStart(2, '0')} " + if (c.get(9) == 0) t("ص", "AM") else t("م", "PM")
    return if (long) "${c.get(5)} ${month(c.get(2))} ${c.get(1)}، $at".let { if (App.arabic) it else it.replace("،", ",") } else if (c.get(1) == y && c.get(6) == d) t("النهارده $at", "Today $at") else if (c.get(1) == y && c.get(6) == d - 1) t("امبارح $at", "Yesterday $at") else if (c.get(1) == y) "${c.get(5)} ${month(c.get(2))}" else "${c.get(5)} ${month(c.get(2))} ${c.get(1)}"
}
fun span(sec: Long): String = when { sec < 60 -> t("أقل من دقيقة", "under a minute"); sec < 3600 -> count((sec + 59) / 60, "دقيقة", "دقيقتين", "دقايق", "دقيقة", "minute"); else -> t("${sec / 3600} س و${sec % 3600 / 60} د", "${sec / 3600} h ${sec % 3600 / 60} min") }
fun clock(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d:%02d:%02d".format(java.util.Locale.ENGLISH, s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(java.util.Locale.ENGLISH, s / 60, s % 60) }
