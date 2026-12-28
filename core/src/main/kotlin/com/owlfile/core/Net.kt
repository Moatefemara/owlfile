package com.owlfile.core

import com.jcraft.jsch.*
import jcifs.CIFSContext
import jcifs.SmbConstants
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.apache.commons.net.ftp.*
import java.io.*
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Properties
import java.util.TimeZone
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.TimeUnit

enum class Net(val port: Int) { SMB(445), SFTP(22), FTP(21), FTPS(21), DAV(443) }

/** A saved server. The password is kept apart, locked by the phone's own key store. */
class Server(val id: String, val kind: Net, val title: String, val host: String, val port: Int, val user: String, val path: String = "", val secure: Boolean = true, var print: String = "")

object Servers {
    /** [seen] is told the server's key print the first time, and must agree when it changes. */
    fun open(s: Server, password: String, seen: (String) -> Boolean): Fs = when (s.kind) {
        Net.SMB -> SmbFs(s, password)
        Net.SFTP -> SftpFs(s, password, seen)
        Net.FTP, Net.FTPS -> FtpFs(s, password)
        Net.DAV -> DavFs(s, password, seen)
    }
}

private class Counted(private val o: OutputStream, private val done: () -> Unit) : Out() {
    private var shut = false
    override fun write(b: ByteArray, off: Int, len: Int) = o.write(b, off, len)
    override fun flush() = o.flush()
    override fun sync() = o.flush()
    override fun close() { if (shut) return; shut = true; try { o.close() } finally { done() } }
}

/** Shared folders of Windows, NAS boxes and routers. */
class SmbFs(private val s: Server, password: String) : Fs("net:" + s.id) {
    private val ctx: CIFSContext = BaseContext(PropertyConfiguration(Properties().apply {
        setProperty("jcifs.smb.client.minVersion", "SMB202"); setProperty("jcifs.smb.client.maxVersion", "SMB311"); setProperty("jcifs.smb.client.responseTimeout", "20000"); setProperty("jcifs.smb.client.soTimeout", "35000"); setProperty("jcifs.smb.client.connTimeout", "8000")
        setProperty("jcifs.smb.client.dfs.disabled", "true"); setProperty("jcifs.resolveOrder", "DNS"); setProperty("jcifs.smb.client.ipcSigningEnforced", "false"); setProperty("jcifs.traceResources", "false")
    })).let { c -> if (s.user.isEmpty()) c.withGuestCrendentials() else { val (d, u) = if ('\\' in s.user) s.user.substringBefore('\\') to s.user.substringAfter('\\') else "" to s.user; c.withCredentials(NtlmPasswordAuthenticator(d, u, password)) } }
    private val base = s.path.trim('/').let { if (it.isEmpty()) "" else "/$it" }
    private val root = "smb://${s.host}" + (if (s.port != 445) ":${s.port}" else "")
    private fun f(p: String, dir: Boolean = false): SmbFile = SmbFile(java.net.URL(null, "$root$base" + p.trimEnd('/') + if (dir || p == "/") "/" else "", ctx.urlHandler), ctx)
    private fun <T> go(p: String, g: () -> T): T = try { g() } catch (e: SmbAuthException) { throw Fail(if (e.ntStatus == NtStatus.NT_STATUS_ACCESS_DENIED && s.user.isNotEmpty()) Why.DENIED else Why.AUTH, p, e) } catch (e: SmbException) {
        throw Fail(when (e.ntStatus) { NtStatus.NT_STATUS_NO_SUCH_FILE, NtStatus.NT_STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.NT_STATUS_OBJECT_PATH_NOT_FOUND, NtStatus.NT_STATUS_BAD_NETWORK_NAME -> Why.GONE; NtStatus.NT_STATUS_OBJECT_NAME_COLLISION -> Why.EXISTS; NtStatus.NT_STATUS_OBJECT_NAME_INVALID -> Why.BAD_NAME; NtStatus.NT_STATUS_ACCESS_DENIED, NtStatus.NT_STATUS_SHARING_VIOLATION, NtStatus.NT_STATUS_CANNOT_DELETE -> Why.DENIED; NtStatus.NT_STATUS_LOGON_FAILURE, NtStatus.NT_STATUS_WRONG_PASSWORD -> Why.AUTH; 0xC000007F.toInt() -> Why.FULL; 0xC0000101.toInt() -> Why.NOT_EMPTY; else -> if (generateSequence<Throwable>(e) { it.cause }.any { it is java.net.SocketException || it is java.net.UnknownHostException || it.javaClass.simpleName.contains("Transport") || it.javaClass.simpleName.contains("Connection") }) Why.OFFLINE else Why.IO }, p, e, e.message ?: "")
    } catch (e: IOException) { throw explain(e, p) } catch (e: RuntimeException) { throw Fail(Why.IO, p, e, e.message ?: "") }

    override fun list(path: String): List<Node> = go(path) { f(path, true).use { d -> d.children().use { it.asSequence().toList() }.mapNotNull { r -> r.use { x ->
        val n = x.name.trimEnd('/'); if (path == "/" && base.isEmpty() && (n.endsWith("$") || x.type != SmbConstants.TYPE_SHARE && x.type != SmbConstants.TYPE_FILESYSTEM)) null
        else if (path == "/" && base.isEmpty()) Node(this, join(path, n), true, 0, 0) else Node(this, join(path, n), x.isDirectory, if (x.isDirectory) 0 else x.length(), x.lastModified()) } } } }
    override fun stat(path: String): Node? = if (path == "/") Node(this, "/", true, 0, 0) else go(path) { try { f(path).use { if (!it.exists()) null else Node(this, path, it.isDirectory, if (it.isDirectory) 0 else it.length(), if (base.isEmpty() && up(path) == "/") 0 else it.lastModified()) } } catch (e: SmbException) { if (e.ntStatus == NtStatus.NT_STATUS_OBJECT_PATH_NOT_FOUND || e.ntStatus == NtStatus.NT_STATUS_OBJECT_NAME_NOT_FOUND || e.ntStatus == NtStatus.NT_STATUS_BAD_NETWORK_NAME) null else throw e } }
    override fun read(path: String, from: Long): InputStream = go(path) { val x = f(path); val r = SmbRandomAccessFile(x, "r"); if (from > 0) r.seek(from); object : InputStream() { override fun read() = go(path) { r.read() }; override fun read(b: ByteArray, o: Int, n: Int) = go(path) { r.read(b, o, n) }; override fun close() { r.close(); x.close() } } }
    override fun write(path: String, append: Boolean, size: Long): Out = go(path) { val x = f(path); if (!append && x.exists()) throw Fail(Why.EXISTS, path); val o = SmbFileOutputStream(x, append); object : Out() { override fun write(b: ByteArray, off: Int, len: Int) = go(path) { o.write(b, off, len) }; override fun sync() = o.flush(); override fun close() = go(path) { o.close(); x.close() } } }
    override fun mkdir(path: String) { go(path) { f(path, true).use { it.mkdir() } } }
    override fun rename(from: String, to: String) { go(to) { val d = stat(from)?.dir ?: throw Fail(Why.GONE, from); if (!from.equals(to, true) && stat(to) != null) throw Fail(Why.EXISTS, to); f(from, d).use { a -> f(to, d).use { a.renameTo(it, false) } } } }
    override fun remove(path: String) { go(path) { val n = stat(path) ?: throw Fail(Why.GONE, path); if (n.dir && list(path).isNotEmpty()) throw Fail(Why.NOT_EMPTY, path); f(path, n.dir).use { it.delete() } } }
    override fun time(path: String, t: Long) { try { f(path).use { it.setLastModified(t) } } catch (e: IOException) { } }
    override fun volume(path: String) = id + path.split('/').getOrElse(1) { "" }.let { if (base.isEmpty()) ":$it" else "" }
    override fun free(path: String): Long = try { f("/" + path.split('/').getOrElse(1) { "" }, true).use { it.diskFreeSpace } } catch (e: Exception) { -1 }
    override fun fits(name: String) = super.fits(name) && name.none { it in "\\/:*?\"<>|" || it < ' ' } && !name.endsWith(".") && !name.endsWith(" ")
    override fun close() { try { ctx.close() } catch (e: Exception) { } }
}

/** Linux machines and servers. */
class SftpFs(private val s: Server, private val password: String, private val seen: (String) -> Boolean) : Fs("net:" + s.id) {
    private var ses: Session? = null; private val idle = ConcurrentLinkedDeque<ChannelSftp>()
    /** With no folder given, the one the server opens for this person. */
    private val base: String by lazy { if (s.path.isNotEmpty()) s.path.trimEnd('/') else { val c = try { take() } catch (e: JSchException) { throw Fail(Why.OFFLINE, s.host, e) }; val h = c.home; idle.addFirst(c); h.trimEnd('/') } }
    @Synchronized private fun session(): Session { ses?.takeIf { it.isConnected }?.let { return it }; idle.clear()
        val j = JSch(); var print = ""
        j.hostKeyRepository = object : HostKeyRepository {
            override fun check(host: String?, key: ByteArray): Int { print = "SHA256:" + b64(java.security.MessageDigest.getInstance("SHA-256").digest(key)); return if (seen(print)) HostKeyRepository.OK else HostKeyRepository.CHANGED }
            override fun add(k: HostKey?, u: UserInfo?) {}; override fun remove(h: String?, t: String?) {}; override fun remove(h: String?, t: String?, k: ByteArray?) {}
            override fun getKnownHostsRepositoryID() = ""; override fun getHostKey(): Array<HostKey> = emptyArray(); override fun getHostKey(h: String?, t: String?): Array<HostKey> = emptyArray()
        }
        val x = j.getSession(s.user, s.host, s.port); x.setPassword(password); x.setConfig("StrictHostKeyChecking", "yes"); x.setConfig("NumberOfPasswordPrompts", "1"); x.setConfig("PreferredAuthentications", "password,keyboard-interactive"); x.timeout = 20000; x.setServerAliveInterval(15000)
        x.userInfo = object : UserInfo, UIKeyboardInteractive { override fun getPassphrase() = null; override fun getPassword() = this@SftpFs.password; override fun promptPassword(m: String?) = true; override fun promptPassphrase(m: String?) = false; override fun promptYesNo(m: String?) = false; override fun showMessage(m: String?) {}; override fun promptKeyboardInteractive(d: String?, n: String?, i: String?, p: Array<out String>, e: BooleanArray?) = Array(p.size) { this@SftpFs.password } }
        try { x.connect(10000) } catch (e: JSchException) { throw when { "uth" in (e.message ?: "") -> Fail(Why.AUTH, s.host, e); "HostKey" in (e.message ?: "") || "reject" in (e.message ?: "") -> Fail(Why.CHANGED, s.host, e, print); else -> Fail(Why.OFFLINE, s.host, e, e.message ?: "") } }
        ses = x; return x }
    private fun b64(b: ByteArray): String { val a = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"; val r = StringBuilder(); var i = 0; while (i < b.size) { val n = (b[i].toInt() and 255 shl 16) or ((b.getOrElse(i + 1) { 0 }).toInt() and 255 shl 8) or ((b.getOrElse(i + 2) { 0 }).toInt() and 255); r.append(a[n shr 18 and 63]).append(a[n shr 12 and 63]); if (i + 1 < b.size) r.append(a[n shr 6 and 63]); if (i + 2 < b.size) r.append(a[n and 63]); i += 3 }; return r.toString() }
    private fun take(): ChannelSftp { while (true) { val c = idle.pollFirst() ?: break; if (c.isConnected) return c }; return (session().openChannel("sftp") as ChannelSftp).apply { connect(10000) } }
    private fun <T> go(p: String, g: (ChannelSftp) -> T): T { val c = try { take() } catch (e: JSchException) { throw Fail(Why.OFFLINE, p, e) }; var ok = false; try { val r = g(c); ok = true; return r } catch (e: SftpException) { ok = c.isConnected && e.id != ChannelSftp.SSH_FX_FAILURE; throw fail(e, p) } catch (e: Fail) { ok = true; throw e } catch (e: IOException) { throw explain(e, p) } finally { if (ok) idle.addFirst(c) else c.disconnect() } }
    private fun fail(e: SftpException, p: String) = Fail(when (e.id) { ChannelSftp.SSH_FX_NO_SUCH_FILE -> Why.GONE; ChannelSftp.SSH_FX_PERMISSION_DENIED -> Why.DENIED; ChannelSftp.SSH_FX_OP_UNSUPPORTED -> Why.UNSUPPORTED; ChannelSftp.SSH_FX_CONNECTION_LOST, ChannelSftp.SSH_FX_NO_CONNECTION -> Why.OFFLINE; else -> if (generateSequence<Throwable>(e) { it.cause }.any { it is IOException || it is JSchException } || ses?.isConnected != true) Why.OFFLINE else if ("space" in (e.message ?: "")) Why.FULL else Why.IO }, p, e, e.message ?: "")
    private fun q(p: String) = (base + p).replace("\\", "\\\\").replace("*", "\\*").replace("?", "\\?").replace("[", "\\[").ifEmpty { "/" }
    private fun node(p: String, a: SftpATTRS, link: Boolean = false) = Node(this, p, a.isDir, if (a.isDir) 0 else a.size, a.mTime.toLong().and(0xffffffffL) * 1000, link)

    override fun list(path: String): List<Node> = go(path) { c -> val l = ArrayList<ChannelSftp.LsEntry>(); c.ls(q(path)) { l.add(it); ChannelSftp.LsEntrySelector.CONTINUE }; l.filter { it.filename != "." && it.filename != ".." }.map { e -> val p = join(path, e.filename); if (e.attrs.isLink) try { node(p, c.stat(q(p)), true) } catch (x: SftpException) { node(p, e.attrs, true) } else node(p, e.attrs) } }
    override fun stat(path: String): Node? = go(path) { c -> try { val a = c.lstat(q(path)); if (a.isLink) node(path, try { c.stat(q(path)) } catch (e: SftpException) { a }, true) else node(path, a) } catch (e: SftpException) { if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) null else throw e } }
    override fun read(path: String, from: Long): InputStream { val c = try { take() } catch (e: JSchException) { throw Fail(Why.OFFLINE, path, e) }; try { val i = c.get(q(path), null as SftpProgressMonitor?, from)
        return object : InputStream() { private var end = false; override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 255 }
            override fun read(b: ByteArray, o: Int, n: Int): Int = try { i.read(b, o, n).also { if (it < 0) end = true } } catch (e: IOException) { throw (e.cause as? SftpException)?.let { fail(it, path) } ?: Fail(Why.OFFLINE, path, e) }
            override fun close() { if (end) { try { i.close(); idle.addFirst(c) } catch (e: IOException) { c.disconnect() } } else c.disconnect() } }
    } catch (e: SftpException) { c.disconnect(); throw fail(e, path) } }
    override fun write(path: String, append: Boolean, size: Long): Out { if (!append && stat(path) != null) throw Fail(Why.EXISTS, path); val c = try { take() } catch (e: JSchException) { throw Fail(Why.OFFLINE, path, e) }
        try { val o = c.put(q(path), if (append) ChannelSftp.APPEND else ChannelSftp.OVERWRITE); return object : Out() { private var bad = false; private var shut = false
            override fun write(b: ByteArray, off: Int, len: Int) = try { o.write(b, off, len) } catch (e: IOException) { bad = true; throw (e.cause as? SftpException)?.let { fail(it, path) } ?: Fail(Why.OFFLINE, path, e) }
            override fun sync() = o.flush()
            override fun close() { if (shut) return; shut = true; try { o.close(); if (bad) c.disconnect() else idle.addFirst(c) } catch (e: IOException) { c.disconnect(); if (!bad) throw (e.cause as? SftpException)?.let { fail(it, path) } ?: Fail(Why.OFFLINE, path, e) } } }
        } catch (e: SftpException) { c.disconnect(); throw fail(e, path) } }
    override fun mkdir(path: String) { go(path) { it.mkdir(q(path)) } }
    override fun rename(from: String, to: String) { if (stat(to) != null) throw Fail(Why.EXISTS, to); go(to) { it.rename(q(from), q(to)) } }
    override fun remove(path: String) { val n = stat(path) ?: throw Fail(Why.GONE, path); if (n.dir && !n.link && list(path).isNotEmpty()) throw Fail(Why.NOT_EMPTY, path); go(path) { if (n.dir && !n.link) it.rmdir(q(path)) else it.rm(q(path)) } }
    override fun time(path: String, t: Long) { try { go(path) { it.setMtime(q(path), (t / 1000).toInt()) } } catch (e: IOException) { } }
    override fun free(path: String): Long = try { go(path) { it.statVFS(q(path)).let { v -> v.availForNonRoot * 1024 } } } catch (e: IOException) { -1 }
    override fun close() { idle.forEach { it.disconnect() }; ses?.disconnect() }
}

class FtpFs(private val s: Server, private val password: String) : Fs("net:" + s.id) {
    private val idle = ConcurrentLinkedDeque<FTPClient>()
    private val base: String by lazy { if (s.path.isNotEmpty()) s.path.trimEnd('/') else { val c = take(); val h = try { c.printWorkingDirectory() ?: "/" } catch (e: IOException) { throw Fail(Why.OFFLINE, s.host, e) }; idle.addFirst(c); h.trimEnd('/') } }
    private fun connect(): FTPClient {
        val c = if (s.kind == Net.FTPS) FTPSClient(false).apply { setEndpointCheckingEnabled(true) } else FTPClient()
        c.controlEncoding = "UTF-8"; c.setAutodetectUTF8(true); c.connectTimeout = 8000; c.defaultTimeout = 20000; c.setDataTimeout(java.time.Duration.ofSeconds(30))
        try {
            c.connect(s.host, s.port); if (!FTPReply.isPositiveCompletion(c.replyCode)) throw Fail(Why.OFFLINE, s.host); c.soTimeout = 30000
            if (!c.login(s.user.ifEmpty { "anonymous" }, password)) throw Fail(Why.AUTH, s.host)
            if (c is FTPSClient) { c.execPBSZ(0); c.execPROT("P") }
            c.enterLocalPassiveMode(); c.setFileType(FTP.BINARY_FILE_TYPE); c.bufferSize = 1 shl 17; c.setListHiddenFiles(true); c.setControlKeepAliveTimeout(java.time.Duration.ofSeconds(60))
            return c
        } catch (e: IOException) { try { c.disconnect() } catch (x: IOException) { }; throw if (e is javax.net.ssl.SSLException) Fail(Why.CHANGED, s.host, e, e.message ?: "") else explain(e, s.host) }
    }
    private fun take(): FTPClient { while (true) { val c = idle.pollFirst() ?: return connect(); try { if (c.isConnected && c.sendNoOp()) return c } catch (e: IOException) { }; try { c.disconnect() } catch (e: IOException) { } } }
    private fun <T> go(p: String, g: (FTPClient) -> T): T { val c = take(); var ok = false; try { val r = g(c); ok = true; return r } catch (e: Fail) { ok = true; throw e } catch (e: IOException) { throw explain(e, p).let { if (it.why == Why.IO) Fail(Why.OFFLINE, p, e) else it } } finally { if (ok) idle.addFirst(c) else try { c.disconnect() } catch (e: IOException) { } } }
    private fun bad(c: FTPClient, p: String): Nothing { val t = c.replyString ?: ""; throw Fail(when (c.replyCode) { 550 -> if (t.contains("denied", true) || t.contains("permission", true)) Why.DENIED else if (t.contains("exist", true) && !t.contains("not exist", true)) Why.EXISTS else if (t.contains("empty", true)) Why.NOT_EMPTY else Why.GONE; 552, 452 -> Why.FULL; 553 -> Why.BAD_NAME; 530 -> Why.AUTH; 421, 425, 426 -> Why.OFFLINE; else -> Why.IO }, p, null, t.trim()) }
    private fun q(p: String) = (base + p).ifEmpty { "/" }
    private fun mlsd(c: FTPClient) = c.hasFeature("MLST") || c.hasFeature("MLSD")
    private fun node(p: String, f: FTPFile) = Node(this, p, f.isDirectory, if (f.isDirectory) 0 else maxOf(0, f.size), f.timestamp?.timeInMillis ?: 0, f.isSymbolicLink)

    override fun list(path: String): List<Node> = go(path) { c -> val l = if (mlsd(c)) c.mlistDir(q(path)) else { if (!c.changeWorkingDirectory(q(path))) bad(c, path); c.listFiles() }; if (!FTPReply.isPositiveCompletion(c.replyCode)) bad(c, path); l.filterNotNull().filter { it.name != "." && it.name != ".." && it.name.isNotEmpty() }.map { node(join(path, it.name.substringAfterLast('/')), it) } }
    override fun stat(path: String): Node? { if (path == "/") return Node(this, "/", true, 0, 0)
        val r = go(path) { c -> if (mlsd(c)) { val f = c.mlistFile(q(path)); if (f != null) node(path, f) else if (c.replyCode == 550) null else bad(c, path) } else this }
        return if (r === this) try { list(up(path)).firstOrNull { it.path == path } } catch (e: Fail) { if (e.why == Why.GONE) null else throw e } else r as Node? }
    override fun read(path: String, from: Long): InputStream { val c = take(); try { c.setRestartOffset(from); val i = c.retrieveFileStream(q(path)) ?: bad(c, path); return object : InputStream() { private var end = false; override fun read() = i.read(); override fun read(b: ByteArray, o: Int, n: Int) = try { i.read(b, o, n).also { if (it < 0) end = true } } catch (e: IOException) { throw Fail(Why.OFFLINE, path, e) }; override fun close() { try { i.close(); if (end && c.completePendingCommand()) idle.addFirst(c) else c.disconnect() } catch (e: IOException) { try { c.disconnect() } catch (x: IOException) { } } } } } catch (e: IOException) { try { c.disconnect() } catch (x: IOException) { }; throw explain(e, path) } }
    override fun write(path: String, append: Boolean, size: Long): Out { if (!append && stat(path) != null) throw Fail(Why.EXISTS, path); val c = take(); try { val o = (if (append) c.appendFileStream(q(path)) else c.storeFileStream(q(path))) ?: bad(c, path); return object : Out() { private var bad = false; private var shut = false
        override fun write(b: ByteArray, off: Int, len: Int) = try { o.write(b, off, len) } catch (e: IOException) { bad = true; throw Fail(Why.OFFLINE, path, e) }
        override fun sync() = o.flush()
        // The server says only at the end whether it kept all of it.
        override fun close() { if (shut) return; shut = true; try { o.close(); if (bad) { c.disconnect(); return }; if (!c.completePendingCommand()) bad(c, path); idle.addFirst(c) } catch (e: IOException) { try { c.disconnect() } catch (x: IOException) { }; throw explain(e, path) } } }
    } catch (e: IOException) { try { c.disconnect() } catch (x: IOException) { }; throw explain(e, path) } }
    override fun mkdir(path: String) { go(path) { if (!it.makeDirectory(q(path))) bad(it, path) } }
    override fun rename(from: String, to: String) { if (stat(to) != null) throw Fail(Why.EXISTS, to); go(to) { if (!it.rename(q(from), q(to))) bad(it, from) } }
    override fun remove(path: String) { val n = stat(path) ?: throw Fail(Why.GONE, path); if (n.dir && !n.link && list(path).isNotEmpty()) throw Fail(Why.NOT_EMPTY, path); go(path) { if (!(if (n.dir && !n.link) it.removeDirectory(q(path)) else it.deleteFile(q(path)))) bad(it, path) } }
    override fun time(path: String, t: Long) { try { go(path) { c -> val f = java.text.SimpleDateFormat("yyyyMMddHHmmss", java.util.Locale.US); f.timeZone = TimeZone.getTimeZone("UTC"); c.setModificationTime(q(path), f.format(java.util.Date(t))) } } catch (e: IOException) { } }
    override fun close() { idle.forEach { try { it.disconnect() } catch (e: IOException) { } } }
}

/** Nextcloud, ownCloud and other WebDAV servers. */
class DavFs(private val s: Server, password: String, private val seen: (String) -> Boolean) : Fs("net:" + s.id) {
    private val auth = Credentials.basic(s.user, password, Charsets.UTF_8); private val base = s.path.trimEnd('/').let { if (it.isEmpty() || it.startsWith("/")) it else "/$it" }
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).followSslRedirects(false).build()
    private val root = (if (s.secure) "https" else "http") + "://" + s.host + ":" + s.port
    private fun enc(p: String) = p.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
    private fun url(p: String, dir: Boolean = false) = root + enc(base + p.trimEnd('/')) + if (dir || p == "/") "/" else ""
    private fun ask(p: String, r: Request.Builder): Response { val x = try { http.newCall(r.header("Authorization", auth).build()).execute() } catch (e: javax.net.ssl.SSLException) { throw Fail(Why.CHANGED, s.host, e, e.message ?: "") } catch (e: IOException) { throw explain(e, p).let { if (it.why == Why.IO) Fail(Why.OFFLINE, p, e) else it } }
        if (x.isSuccessful) return x; val c = x.code; x.close(); throw Fail(when (c) { 401 -> Why.AUTH; 403 -> Why.DENIED; 404, 409, 410 -> Why.GONE; 405, 412 -> Why.EXISTS; 423 -> Why.DENIED; 507 -> Why.FULL; 502, 503, 504 -> Why.OFFLINE; else -> Why.IO }, p, null, "HTTP $c") }
    private fun props(p: String, depth: Int): List<Pair<String, Node>> {
        val q = "<?xml version=\"1.0\" encoding=\"utf-8\"?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/><d:getcontentlength/><d:getlastmodified/><d:quota-available-bytes/></d:prop></d:propfind>"
        return ask(p, Request.Builder().url(url(p, depth == 1)).header("Depth", "$depth").method("PROPFIND", q.toRequestBody("application/xml; charset=utf-8".toMediaType()))).use { r ->
            val f = javax.xml.parsers.DocumentBuilderFactory.newInstance(); f.isNamespaceAware = true; try { f.isExpandEntityReferences = false; f.setFeature("http://xml.org/sax/features/external-general-entities", false) } catch (e: Exception) { }
            val d = try { f.newDocumentBuilder().apply { setEntityResolver { _, _ -> org.xml.sax.InputSource(StringReader("")) } }.parse(r.body!!.byteStream()) } catch (e: org.xml.sax.SAXException) { throw Fail(Why.UNSUPPORTED, p, e) }
            val l = d.getElementsByTagNameNS("DAV:", "response"); (0 until l.length).map { i -> val e = l.item(i) as org.w3c.dom.Element
                fun one(n: String) = e.getElementsByTagNameNS("DAV:", n).let { if (it.length > 0) it.item(0).textContent.trim() else "" }
                val h = one("href").let { if ("://" in it) "/" + it.substringAfter("://").substringAfter('/', "") else it }; val full = URLDecoder.decode(h.replace("+", "%2B"), "UTF-8").trimEnd('/')
                val path = full.removePrefix(base).ifEmpty { "/" }; val dir = e.getElementsByTagNameNS("DAV:", "collection").length > 0
                one("quota-available-bytes") to Node(this, path, dir, if (dir) 0 else one("getcontentlength").toLongOrNull() ?: 0, try { java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US).parse(one("getlastmodified"))!!.time } catch (x: Exception) { 0L }) }
        }
    }
    override val appends get() = false
    override val keepsTime get() = false
    override fun list(path: String) = props(path, 1).map { it.second }.filter { it.path != path.trimEnd('/').ifEmpty { "/" } }
    override fun stat(path: String): Node? = try { props(path, 0).firstOrNull()?.second } catch (e: Fail) { if (e.why == Why.GONE) null else throw e }
    override fun read(path: String, from: Long): InputStream { val r = ask(path, Request.Builder().url(url(path)).apply { if (from > 0) header("Range", "bytes=$from-") }); val i = r.body!!.byteStream(); if (from > 0 && r.code != 206) { var k = from; while (k > 0) { val n = i.skip(k); if (n <= 0) break; k -= n } }; return object : InputStream() { override fun read() = i.read(); override fun read(b: ByteArray, o: Int, n: Int) = try { i.read(b, o, n) } catch (e: IOException) { throw explain(e, path).let { if (it.why == Why.IO) Fail(Why.OFFLINE, path, e) else it } }; override fun close() = r.close() } }
    override fun write(path: String, append: Boolean, size: Long): Out {
        // The request is sent on its own thread, fed from here through a pipe.
        val sink = PipedOutputStream(); val src = PipedInputStream(sink, 1 shl 18); var err: IOException? = null
        val body = object : RequestBody() { override fun contentType() = "application/octet-stream".toMediaType(); override fun contentLength() = size; override fun isOneShot() = true
            override fun writeTo(k: BufferedSink) { val b = ByteArray(1 shl 16); while (true) { val n = src.read(b); if (n < 0) break; k.write(b, 0, n) } } }
        val t = Thread({ try { ask(path, Request.Builder().url(url(path)).header("If-None-Match", "*").put(body)).close() } catch (e: IOException) { err = e } finally { try { src.close() } catch (e: IOException) { } } }, "dav-put"); t.start()
        return object : Out() { private var shut = false
            private fun out(e: IOException): Nothing { t.join(3000); throw err?.let { explain(it, path) } ?: Fail(Why.OFFLINE, path, e) }
            override fun write(b: ByteArray, off: Int, len: Int) = try { sink.write(b, off, len) } catch (e: IOException) { out(e) }
            override fun sync() {}
            override fun close() { if (shut) return; shut = true; try { sink.close() } catch (e: IOException) { }; t.join(); err?.let { throw explain(it, path) } } }
    }
    override fun mkdir(path: String) { ask(path, Request.Builder().url(url(path, true)).method("MKCOL", null)).close() }
    override fun rename(from: String, to: String) { val d = stat(from)?.dir ?: throw Fail(Why.GONE, from); ask(to, Request.Builder().url(url(from, d)).header("Destination", url(to, d)).header("Overwrite", "F").method("MOVE", null)).close() }
    override fun remove(path: String) { val n = stat(path) ?: throw Fail(Why.GONE, path); if (n.dir && list(path).isNotEmpty()) throw Fail(Why.NOT_EMPTY, path); ask(path, Request.Builder().url(url(path, n.dir)).delete()).close() }
    override fun free(path: String): Long = try { props(up(path), 0).firstOrNull()?.first?.toLongOrNull()?.takeIf { it >= 0 } ?: -1 } catch (e: IOException) { -1 }
    override fun close() { http.dispatcher.executorService.shutdown(); http.connectionPool.evictAll() }
}

/** Looks through the home network for machines that share files. */
object Neighbours {
    class Found(val host: String, val name: String, val kinds: List<Net>)
    fun look(mine: String, check: () -> Unit, found: (Found) -> Unit) {
        val p = mine.substringBeforeLast('.'); val pool = java.util.concurrent.Executors.newFixedThreadPool(48)
        fun open(h: String, port: Int) = try { java.net.Socket().use { it.connect(java.net.InetSocketAddress(h, port), 450); true } } catch (e: IOException) { false }
        try { (1..254).map { "$p.$it" }.filter { it != mine }.map { h -> pool.submit { val k = listOf(Net.SMB, Net.SFTP, Net.FTP).filter { open(h, it.port) }; if (k.isNotEmpty()) found(Found(h, try { java.net.InetAddress.getByName(h).canonicalHostName.takeIf { it != h }?.substringBefore('.') ?: "" } catch (e: IOException) { "" }, k)) } }.forEach { check(); it.get() } } catch (e: java.util.concurrent.ExecutionException) { } finally { pool.shutdownNow() }
    }
}
