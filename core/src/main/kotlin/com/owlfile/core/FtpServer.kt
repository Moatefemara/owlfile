package com.owlfile.core

import java.io.*
import java.net.*
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArraySet

/** The phone's files for a computer on the same network, opened from its own file window. What a computer deletes goes to the bin. */
class FtpServer(private val fs: Fs, private val home: String, val user: String, val pass: String, private val canWrite: Boolean, private val bin: (Loc) -> Bin?, private val changed: (Loc) -> Unit = {}) {
    private var top: ServerSocket? = null; private val all = CopyOnWriteArraySet<Talk>()
    @Volatile var clients = 0; private set
    @Volatile var onChange: () -> Unit = {}
    private var wrong = 0; private var lockedUntil = 0L
    val port get() = top?.localPort ?: 0

    fun start(want: Int = 2121) {
        top = try { ServerSocket(want) } catch (e: IOException) { ServerSocket(0) }; val t = top!!
        Thread({ while (!t.isClosed) try { val s = t.accept(); if (all.size > 20) s.close() else Talk(s).also { all.add(it); it.start() } } catch (e: IOException) { } }, "ftp").apply { isDaemon = true; start() }
    }
    fun stop() { try { top?.close() } catch (e: IOException) { }; all.forEach { it.end() }; all.clear() }

    private inner class Talk(val s: Socket) : Thread("ftp-talk") {
        private val i = s.getInputStream().bufferedReader(Charsets.UTF_8); private val o = s.getOutputStream()
        private var dir = "/"; private var ok = false; private var name = ""; private var from: String? = null; private var skip = 0L; private var pasv: ServerSocket? = null; private var active: InetSocketAddress? = null
        init { isDaemon = true }
        fun end() { try { s.close() } catch (e: IOException) { }; try { pasv?.close() } catch (e: IOException) { } }
        private fun say(t: String) { synchronized(o) { o.write((t + "\r\n").toByteArray()); o.flush() } }
        /** A path as the computer means it, always inside [home]. */
        private fun path(a: String): String { val l = ArrayList<String>(); for (p in ((if (a.startsWith("/")) "" else dir) + "/" + a).split('/')) when (p) { "", "." -> {}; ".." -> if (l.isNotEmpty()) l.removeAt(l.size - 1); else -> l.add(p) }; return "/" + l.joinToString("/") }
        private fun real(p: String) = if (p == "/") home else home.trimEnd('/') + p
        private fun data(): Socket { val a = active; if (a != null) { active = null; return Socket().apply { connect(a, 10000) } }; val p = pasv ?: throw IOException("no data"); pasv = null; return p.use { it.soTimeout = 15000; it.accept() } .also { if (it.inetAddress != s.inetAddress) { it.close(); throw IOException("stranger") } } }
        private fun stamp(t: Long) = Calendar.getInstance(TimeZone.getTimeZone("UTC")).run { timeInMillis = t; String.format(Locale.US, "%04d%02d%02d%02d%02d%02d", get(Calendar.YEAR), get(Calendar.MONTH) + 1, get(Calendar.DAY_OF_MONTH), get(Calendar.HOUR_OF_DAY), get(Calendar.MINUTE), get(Calendar.SECOND)) }
        private fun fact(n: Node) = "type=${if (n.dir) "dir" else "file"};size=${n.size};modify=${stamp(n.time)}; ${n.name}"
        private val months = arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        private fun line(n: Node): String { val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = n.time }; val old = System.currentTimeMillis() - n.time > 180L * 86400000; return String.format(Locale.US, "%s 1 owl owl %d %s %2d %s %s", if (n.dir) "drwxr-xr-x" else "-rw-r--r--", n.size, months[c.get(Calendar.MONTH)], c.get(Calendar.DAY_OF_MONTH), if (old) " " + c.get(Calendar.YEAR) else String.format(Locale.US, "%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE)), n.name) }
        private fun send(f: (OutputStream) -> Unit) { say("150 OK"); try { data().use { d -> d.soTimeout = 60000; d.getOutputStream().buffered(1 shl 17).use(f) }; say("226 Done") } catch (e: IOException) { say("426 Broken off") } }

        override fun run() {
            clients++; onChange(); try { s.soTimeout = 600000; s.tcpNoDelay = true; say("220 OWLFILE"); while (true) { val l = i.readLine() ?: break; if (l.length > 8192) break; val c = l.substringBefore(' ').uppercase(Locale.ROOT); if (!one(c, l.substringAfter(' ', ""))) break } } catch (e: IOException) { } finally { end(); all.remove(this); clients--; onChange() }
        }
        private fun one(c: String, a: String): Boolean {
            when (c) {
                "USER" -> { name = a; ok = false; say("331 Password") }
                "PASS" -> { val now = System.currentTimeMillis(); if (now < lockedUntil) say("421 Too many tries, wait a minute") else if (name == user && java.security.MessageDigest.isEqual(a.toByteArray(), pass.toByteArray())) { ok = true; wrong = 0; say("230 Welcome") } else { sleep(400); if (++wrong >= 5) { wrong = 0; lockedUntil = now + 60000 }; say("530 Wrong name or password") } }
                "QUIT" -> { say("221 Bye"); return false }
                "SYST" -> say("215 UNIX Type: L8"); "FEAT" -> say("211-Features:\r\n UTF8\r\n SIZE\r\n MDTM\r\n MFMT\r\n REST STREAM\r\n EPSV\r\n PASV\r\n MLST type*;size*;modify*;\r\n211 End")
                "OPTS", "NOOP", "TYPE", "MODE", "STRU", "ALLO", "CLNT" -> say("200 OK"); "AUTH", "PBSZ", "PROT" -> say("502 Not here")
                else -> if (!ok) say("530 Sign in first") else try { work(c, a) } catch (e: IOException) { val x = explain(e, a); say(when (x.why) { Why.FULL -> "552 No space left"; Why.EXISTS -> "550 It exists already"; Why.NOT_EMPTY -> "550 Not empty"; Why.BAD_NAME -> "553 That name can't be used"; Why.DENIED, Why.READ_ONLY -> "550 Permission denied"; else -> "550 No such file" }) }
            }
            return true
        }
        private fun arg(a: String): String { var x = a; while (x.startsWith("-")) x = x.substringAfter(' ', ""); return x }
        private fun work(c: String, a: String) {
            fun node(p: String) = fs.stat(real(p)) ?: throw Fail(Why.GONE, p)
            when (c) {
                "PWD", "XPWD" -> say("257 \"${dir.replace("\"", "\"\"")}\""); "CWD", "XCWD" -> { val p = path(a); if (!node(p).dir) throw Fail(Why.GONE, p); dir = p; say("250 OK") }; "CDUP", "XCUP" -> { dir = up(dir); say("250 OK") }
                "PASV", "EPSV" -> { pasv?.close(); active = null; val p = ServerSocket(0, 1, s.localAddress); pasv = p; if (c == "EPSV") say("229 OK (|||${p.localPort}|)") else { val h = s.localAddress; if (h !is Inet4Address) say("425 Use EPSV") else say("227 OK (" + h.hostAddress!!.replace('.', ',') + ",${p.localPort shr 8},${p.localPort and 255})") } }
                // Only back to the machine that is asking, never to another one.
                "PORT" -> { val n = a.split(',').map { it.trim().toInt() }; val h = n.take(4).joinToString("."); if (h != s.inetAddress.hostAddress) say("500 Only to yourself") else { active = InetSocketAddress(h, n[4] * 256 + n[5]); say("200 OK") } }
                "EPRT" -> { val n = a.split(a[0]); if (InetAddress.getByName(n[2]) != s.inetAddress) say("500 Only to yourself") else { active = InetSocketAddress(n[2], n[3].toInt()); say("200 OK") } }
                "LIST", "NLST", "MLSD" -> { val p = path(arg(a)); val n = node(p); val l = (if (n.dir) fs.list(n.path) else listOf(n)).filter { it.name != Bin.NAME && it.name != VaultFs.NAME && !it.name.startsWith(Transfer.PART) }; send { w -> for (x in l) w.write(((when (c) { "NLST" -> x.name; "MLSD" -> fact(x); else -> line(x) }) + "\r\n").toByteArray()) } }
                "MLST" -> { val n = node(path(a)); say("250-Listing\r\n ${fact(n)}\r\n250 End") }
                "SIZE" -> say("213 " + node(path(a)).let { if (it.dir) throw Fail(Why.GONE, a); it.size }); "MDTM" -> say("213 " + stamp(node(path(a)).time))
                "REST" -> { skip = a.trim().toLongOrNull() ?: 0; say("350 OK") }
                "RETR" -> { val n = node(path(a)); if (n.dir) throw Fail(Why.GONE, a); val k = skip; skip = 0; fs.read(n.path, k).use { r -> send { w -> val b = ByteArray(1 shl 17); while (true) { val z = r.read(b); if (z < 0) break; w.write(b, 0, z) } } } }
                else -> if (!canWrite) say("550 Permission denied") else change(c, a, ::node)
            }
        }
        private fun change(c: String, a: String, node: (String) -> Node) {
            when (c) {
                "STOR", "APPE" -> {
                    val p = real(path(a)); val old = fs.stat(p); val k = skip; skip = 0
                    if (old != null && !old.dir && (c == "APPE" || k == old.size && k > 0)) { say("150 OK"); fs.write(p, true).use { o -> data().use { d -> pour(d.getInputStream(), o) }; o.sync() } }
                    else {
                        if (old?.dir == true) throw Fail(Why.EXISTS, p); val t = join(up(p), Transfer.PART + Job.newId() + ".part"); var whole = false
                        try { fs.write(t).use { o -> say("150 OK"); data().use { d -> d.soTimeout = 60000; pour(d.getInputStream(), o) }; o.sync() }; whole = true } catch (e: IOException) { if (e is Fail) throw e; say("426 Broken off"); return } finally { if (!whole) try { fs.remove(t) } catch (e: IOException) { } }
                        // An older file with this name waits in the bin.
                        if (old != null) { val b = bin(Loc(fs, p)) ?: throw Fail(Why.EXISTS, p); b.put(Loc(fs, p)) }; fs.rename(t, p)
                    }
                    changed(Loc(fs, p)); say("226 Done")
                }
                "DELE", "RMD", "XRMD" -> { val n = node(path(a)); if (n.path == home) throw Fail(Why.DENIED, a); if (c != "DELE" && !n.dir || c == "DELE" && n.dir) throw Fail(Why.GONE, a); val b = bin(n.loc); if (b != null) b.put(n.loc) else fs.remove(n.path); changed(n.loc); say("250 OK") }
                "MKD", "XMKD" -> { val p = path(a); fs.mkdir(real(p)); changed(Loc(fs, real(p))); say("257 \"${p.replace("\"", "\"\"")}\"") }
                "RNFR" -> { from = node(path(a)).path; say("350 OK") }
                "RNTO" -> { val f = from ?: throw Fail(Why.GONE, a); from = null; val t = real(path(a)); fs.rename(f, t); changed(Loc(fs, f)); changed(Loc(fs, t)); say("250 OK") }
                "MFMT" -> { val (t, p) = a.split(' ', limit = 2); val f = java.text.SimpleDateFormat("yyyyMMddHHmmss", Locale.US); f.timeZone = TimeZone.getTimeZone("UTC"); fs.time(real(path(p)), f.parse(t)!!.time); say("213 Modify=$t; $p") }
                else -> say("502 Not here")
            }
        }
    }
}
