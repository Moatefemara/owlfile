package com.owlfile.core

import com.github.junrar.Archive
import com.github.junrar.exception.*
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.FileHeader
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.*
import org.apache.commons.compress.archivers.ArchiveEntry
import org.apache.commons.compress.archivers.ArchiveInputStream
import org.apache.commons.compress.archivers.ar.ArArchiveInputStream
import org.apache.commons.compress.archivers.cpio.CpioArchiveInputStream
import org.apache.commons.compress.archivers.sevenz.*
import org.apache.commons.compress.archivers.tar.*
import org.apache.commons.compress.compressors.bzip2.*
import org.apache.commons.compress.compressors.gzip.*
import org.apache.commons.compress.compressors.lzma.LZMACompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import org.apache.commons.compress.compressors.z.ZCompressorInputStream
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream
import java.io.*
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Date

/** One thing inside an archive. [path] has no slash at either end. */
class Entry(val path: String, val dir: Boolean, val size: Long, val time: Long, val locked: Boolean, internal val raw: Any? = null) { val name get() = path.substringAfterLast('/') }

/** A place for one unpacked file, which is told when what it got can't be trusted. */
abstract class Sink : OutputStream() { @Volatile var broken = false }

/** An archive that is open for reading. */
abstract class Arc(val file: File, val kind: String) : Closeable {
    abstract val entries: List<Entry>
    /** Hands over the wanted things in one pass. [out] gives a place for each, or null to pass it by. */
    abstract fun extract(want: (Entry) -> Boolean, bad: (Entry, Fail) -> Unit = { _, x -> throw x }, out: (Entry) -> OutputStream?)
    override fun close() {}
    val locked get() = entries.any { it.locked }

    /** Fills one file. A damaged one is reported and never passes for a good one, even when all its bytes came out. */
    protected fun one(e: Entry, o: OutputStream, bad: (Entry, Fail) -> Unit, f: () -> Unit) {
        try { try { f() } catch (x: Throwable) { (o as? Sink)?.broken = true; throw x } finally { o.close() } }
        catch (x: Exception) { val r = reason(x, e.path); if (r.why == Why.DAMAGED || r.why == Why.UNSUPPORTED) bad(e, r) else throw r }
    }

    companion object {
        fun open(given: File, password: String? = null): Arc {
            // Any part of a cut-up archive leads to its first one.
            val f = Regex("^(.*\\.part)(\\d+)(\\.rar)$", RegexOption.IGNORE_CASE).find(given.name)?.let { m -> val (a, n, z) = m.destructured; File(given.parentFile, a + "1".padStart(n.length, '0') + z).takeIf { it.exists() } } ?: given
            val pw = password?.takeIf { it.isNotEmpty() }?.toCharArray(); val m = ByteArray(512); val n = FileInputStream(f).use { i -> var k = 0; while (k < m.size) { val r = i.read(m, k, m.size - k); if (r < 0) break; k += r }; k }
            fun at(o: Int, vararg b: Int) = n >= o + b.size && b.indices.all { m[o + it] == b[it].toByte() }
            val name = f.name.lowercase()
            return guard(f.path) { when {
                at(0, 'P'.code, 'K'.code, 3, 4) || at(0, 'P'.code, 'K'.code, 5, 6) || at(0, 'P'.code, 'K'.code, 7, 8) -> try { ZipArc(f, pw) } catch (e: Fail) { if (generateSequence<Throwable>(e) { it.cause }.any { (it as? ZipException)?.type == ZipException.Type.UNKNOWN_COMPRESSION_METHOD }) OddZip(f) else throw e }
                at(0, '7'.code, 'z'.code, 0xBC, 0xAF, 0x27, 0x1C) -> SevenArc(f, pw)
                at(0, 'R'.code, 'a'.code, 'r'.code, '!'.code) -> RarArc(f, password)
                at(0, 0x1F, 0x8B) -> pressed(f, "gz") { GzipCompressorInputStream(it, true) }
                at(0, 'B'.code, 'Z'.code, 'h'.code) -> pressed(f, "bz2") { BZip2CompressorInputStream(it, true) }
                at(0, 0xFD, '7'.code, 'z'.code, 'X'.code, 'Z'.code) -> pressed(f, "xz") { XZCompressorInputStream(it, true, 192 * 1024) }
                at(0, 0x1F, 0x9D) -> pressed(f, "z") { ZCompressorInputStream(it) }
                at(257, 'u'.code, 's'.code, 't'.code, 'a'.code, 'r'.code) || name.endsWith(".tar") -> StreamArc(f, "tar") { TarArchiveInputStream(it, "UTF-8") }
                at(0, '!'.code, '<'.code, 'a'.code, 'r'.code, 'c'.code, 'h'.code) -> StreamArc(f, "ar") { ArArchiveInputStream(it) }
                at(0, '0'.code, '7'.code, '0'.code, '7'.code, '0'.code) -> StreamArc(f, "cpio") { CpioArchiveInputStream(it) }
                name.endsWith(".lzma") -> pressed(f, "lzma") { LZMACompressorInputStream(it, 192 * 1024) }
                // A program that unpacks itself carries its archive after its own code.
                at(0, 'M'.code, 'Z'.code) -> ZipArc(f, pw).also { if (it.entries.isEmpty()) throw Fail(Why.UNSUPPORTED, f.path) }
                else -> throw Fail(Why.UNSUPPORTED, f.path)
            } }
        }
        private fun pressed(f: File, kind: String, un: (InputStream) -> InputStream): Arc {
            // Inside a .gz there is one file, or a whole tar.
            val head = ByteArray(512); val n = un(FileInputStream(f).buffered(65536)).use { i -> var k = 0; while (k < 512) { val r = i.read(head, k, 512 - k); if (r < 0) break; k += r }; k }
            return if (n == 512 && String(head, 257, 5, Charsets.US_ASCII) == "ustar" || Regex("\\.(tar\\.\\w+|tgz|tbz2?|txz|tlz)$").containsMatchIn(f.name.lowercase())) StreamArc(f, "tar.$kind") { TarArchiveInputStream(un(it), "UTF-8") } else SoloArc(f, kind, un)
        }
        internal inline fun <T> guard(path: String, f: () -> T): T = try { f() } catch (e: Fail) { throw e } catch (e: IOException) { throw reason(e, path) } catch (e: RarException) { throw reason(e, path) } catch (e: RuntimeException) { throw reason(e, path) }
        /** Sorts a library's complaint into a wrong password, a damaged file or something we can't read. */
        fun reason(e: Throwable, path: String): Fail {
            generateSequence(e) { it.cause }.take(6).forEach { if (it is Fail) return it }
            val s = generateSequence(e) { it.cause }.take(6).joinToString(" ") { it.javaClass.simpleName + " " + (it.message ?: "") }
            fun has(vararg w: String) = w.any { s.contains(it, true) }
            val x = explain(IOException(e.message, e), path)
            return when {
                x.why == Why.FULL || x.why == Why.CANCELLED || x.why == Why.DENIED || x.why == Why.GONE || x.why == Why.UNMOUNTED -> x
                (e as? ZipException)?.type == ZipException.Type.WRONG_PASSWORD || has("password", "PasswordRequired", "WrongPassword", "encrypted") -> Fail(Why.PASSWORD, path, e)
                has("unsupported", "not supported", "UnsupportedRar", "UnsupportedZip") -> Fail(Why.UNSUPPORTED, path, e)
                else -> Fail(Why.DAMAGED, path, e, e.message ?: "")
            }
        }
        fun clean(p: String) = p.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." && it != ".." }.joinToString("/")
    }
}

private class ZipArc(f: File, private val pw: CharArray?) : Arc(f, "zip") {
    // Every name is read as plain bytes first, because old archives don't say which alphabet they were written in.
    private val z = ZipFile(f, pw).apply { charset = Charsets.ISO_8859_1; isUseUtf8CharsetForPasswords = true }
    override val entries: List<Entry> = guard(f.path) { z.fileHeaders.map { h -> val b = h.fileName.toByteArray(Charsets.ISO_8859_1); val n = Names.decode(b); Entry(clean(n), h.isDirectory || n.endsWith("/"), h.uncompressedSize, h.lastModifiedTimeEpoch, h.isEncrypted, h) }.filter { it.path.isNotEmpty() } }
    override fun extract(want: (Entry) -> Boolean, bad: (Entry, Fail) -> Unit, out: (Entry) -> OutputStream?) {
        for (e in entries) if (want(e)) {
            val o = out(e) ?: continue
            one(e, o, bad) {
                val h = e.raw as FileHeader
                if (e.locked && pw == null) throw Fail(Why.PASSWORD, e.path)
                z.getInputStream(h).use { i -> pour(i, o) }
            }
        }
    }
    override fun close() = z.close()
}

/** Zips packed in the rarer ways. */
private class OddZip(f: File) : Arc(f, "zip") {
    private val z = guard(f.path) { org.apache.commons.compress.archivers.zip.ZipFile.builder().setFile(f).setCharset(Charsets.ISO_8859_1).get() }
    override val entries: List<Entry> = z.entriesInPhysicalOrder.asSequence().map { x -> val n = Names.decode(x.rawName ?: x.name.toByteArray()); Entry(clean(n), x.isDirectory || n.endsWith("/"), x.size, x.time, x.generalPurposeBit.usesEncryption(), x) }.filter { it.path.isNotEmpty() }.toList()
    override fun extract(want: (Entry) -> Boolean, bad: (Entry, Fail) -> Unit, out: (Entry) -> OutputStream?) {
        for (e in entries) if (want(e)) { val o = out(e) ?: continue; one(e, o, bad) { val x = e.raw as org.apache.commons.compress.archivers.zip.ZipArchiveEntry; if (!z.canReadEntryData(x)) throw Fail(Why.UNSUPPORTED, e.path); z.getInputStream(x).use { pour(it, o) } } }
    }
    override fun close() = z.close()
}

private class SevenArc(f: File, private val pw: CharArray?) : Arc(f, "7z") {
    private var known: Boolean? = null
    private fun open() = SevenZFile.builder().setFile(file).apply { if (pw != null) setPassword(pw) }.setMaxMemoryLimitKiB(256 * 1024).setTryToRecoverBrokenArchives(false).get()
    override val entries: List<Entry> = guard(f.path) { open().use { s -> s.entries.map { Entry(clean(it.name ?: f.nameWithoutExtension), it.isDirectory, it.size, if (it.hasLastModifiedDate) it.lastModifiedDate.time else 0, sealed(s)) }.filter { it.path.isNotEmpty() } } }
    private fun sealed(s: SevenZFile): Boolean { if (known == null) known = pw != null || try { s.entries.firstOrNull { it.hasStream() && it.size > 0 }?.let { x -> s.getInputStream(x).use { i -> i.read() } }; false } catch (e: org.apache.commons.compress.PasswordRequiredException) { true } catch (e: IOException) { false }; return known!! }
    override fun extract(want: (Entry) -> Boolean, bad: (Entry, Fail) -> Unit, out: (Entry) -> OutputStream?) = guard(file.path) { open().use { s ->
        var k = 0
        while (true) {
            val r = s.nextEntry ?: break; val p = clean(r.name ?: file.nameWithoutExtension); if (p.isEmpty()) continue
            val e = entries[k++]; if (!want(e)) continue; val o = out(e) ?: continue
            one(e, o, bad) { try { val b = ByteArray(65536); while (!r.isDirectory) { val n = s.read(b); if (n < 0) break; o.write(b, 0, n) } } catch (x: IOException) { throw if (e.locked && x !is Fail) Fail(Why.PASSWORD, e.path, x) else x } }
        }
    } }
}

private class RarArc(f: File, private val pw: String?) : Arc(f, "rar") {
    private fun open() = if (pw != null) Archive(file, pw) else Archive(file)
    /** Goes through every part of an archive that was cut into several files. */
    private fun each(g: (Archive, com.github.junrar.rarfile.FileHeader) -> Unit) = guard(file.path) { open().use { a ->
        while (true) {
            val v = a.volume; val l = a.fileHeaders.toList()
            for (h in l) if (!h.isSplitBefore) g(a, h)
            if (a.volume !== v) continue
            if (l.lastOrNull()?.isSplitAfter != true && a.mainHeader?.isMultiVolume != true) break
            val n = a.volumeManager.nextVolume(a, v) ?: break
            if ((n as? com.github.junrar.volume.FileVolume)?.file?.exists() == false) { if (l.lastOrNull()?.isSplitAfter == true) throw Fail(Why.GONE, n.file.name, null, "part"); break }
            a.volume = n
        }
    } }
    override val entries: List<Entry> by lazy { val l = ArrayList<Entry>(); each { _, h -> val p = clean(h.fileName); if (p.isNotEmpty()) l.add(Entry(p, h.isDirectory, h.fullUnpackSize, h.lastModifiedTime?.toMillis() ?: 0, h.isEncrypted)) }; l }
    init { guard(f.path) { open().use { a -> if (a.isEncrypted && a.fileHeaders.isEmpty()) throw Fail(Why.PASSWORD, f.path) } } }
    override fun extract(want: (Entry) -> Boolean, bad: (Entry, Fail) -> Unit, out: (Entry) -> OutputStream?) {
        var k = 0; val l = entries
        each { a, h -> if (clean(h.fileName).isNotEmpty()) { val e = l[k++]; if (want(e)) { if (e.locked && pw == null) throw Fail(Why.PASSWORD, e.path)
            out(e)?.let { o -> one(e, o, bad) { if (!e.dir) try { a.extractFile(h, o) } catch (x: RarException) { throw if (e.locked) Fail(Why.PASSWORD, e.path, x) else x } } } } } }
    }
}

private class StreamArc(f: File, kind: String, private val open: (InputStream) -> ArchiveInputStream<*>) : Arc(f, kind) {
    private fun each(g: (ArchiveInputStream<*>, ArchiveEntry) -> Unit) = guard(file.path) { open(FileInputStream(file).buffered(1 shl 18)).use { a -> while (true) { val e = a.nextEntry ?: break; if (clean(e.name).isNotEmpty() && (e as? TarArchiveEntry)?.let { it.isFile && !it.isSymbolicLink && !it.isLink || it.isDirectory } != false) g(a, e) } } }
    override val entries: List<Entry> by lazy { val l = ArrayList<Entry>(); each { _, e -> l.add(Entry(clean(e.name), e.isDirectory, e.size, e.lastModifiedDate?.time ?: 0, false)) }; l }
    override fun extract(want: (Entry) -> Boolean, bad: (Entry, Fail) -> Unit, out: (Entry) -> OutputStream?) { var k = 0; val l = entries; each { a, _ -> val e = l[k++]; if (want(e)) out(e)?.let { o -> one(e, o, bad) { pour(a, o) } } } }
}

private class SoloArc(f: File, kind: String, private val un: (InputStream) -> InputStream) : Arc(f, kind) {
    override val entries = listOf(Entry(f.name.let { n -> if (extOf(n).isNotEmpty()) splitName(n).first.ifEmpty { n } else "$n.out" }, false, -1, f.lastModified(), false))
    override fun extract(want: (Entry) -> Boolean, bad: (Entry, Fail) -> Unit, out: (Entry) -> OutputStream?) { if (want(entries[0])) out(entries[0])?.let { o -> one(entries[0], o, bad) { un(FileInputStream(file).buffered(1 shl 18)).use { pour(it, o) } } } }
}

internal fun pour(i: InputStream, o: OutputStream) { val b = ByteArray(65536); while (true) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n) } }

/** Names in archives made by older programs, where nothing says which alphabet the bytes belong to. */
object Names {
    private const val DOS_ARABIC = "\u0080\u0081éâ\u0084à\u0086çêëèïî\u008d\u008e\u008f\u0090\u0651\u0652ô¤ـûùءآأؤ£إئابةتثجحخدذرزسشص«»░▒▓│┤╡╢╖╕╣║╗╝╜╛┐└┴┬├─┼╞╟╚╔╩╦╠═╬╧╨╤╥╙╘╒╓╫╪┘┌█▄▌▐▀ضطظعغفµقكلمنهوىي≡\u064b\u064c\u064d\u064e\u064f\u0650≈°∙·√ⁿ²■\u00a0"
    fun decode(b: ByteArray): String {
        if (b.all { it >= 0 }) return String(b, Charsets.US_ASCII)
        try { return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString() } catch (e: java.nio.charset.CharacterCodingException) { }
        val dos = StringBuilder(b.size); for (x in b) dos.append(if (x >= 0) x.toInt().toChar() else DOS_ARABIC[x.toInt() and 0x7f])
        val win = try { String(b, charset("windows-1256")) } catch (e: Exception) { dos.toString() }
        val lat = try { String(b, charset("IBM437")) } catch (e: Exception) { String(b, Charsets.ISO_8859_1) }
        return listOf(dos.toString() to score(dos), win to score(win), lat to -1).maxByOrNull { it.second }!!.first
    }
    /** Readable Arabic has letters next to letters, and no box pieces among them. */
    private fun score(s: CharSequence): Int { var n = 0; for (c in s) n += when { c in 'ء'..'غ' || c in 'ف'..'ي' -> 3; c < '\u0080' -> 0; c in '\u064b'..'\u0652' -> -1; else -> -6 }; for (i in 1 until s.length) if (s[i] == 'ا' || s[i] == 'ل' || s[i] == 'ي' || s[i] == 'و') n++; return n }
}

/** The inside of an archive as a place to look around in. Reading a file unpacks it into [room] first. */
class ArcFs(val outer: Loc, val arc: Arc, private val room: File) : Fs("arc:" + sha(outer.key + arc.file.length() + arc.file.lastModified()).take(12)) {
    override val writable get() = false
    private val tree = HashMap<String, Node>(); private val kids = HashMap<String, ArrayList<Node>>(); private val at = HashMap<String, Entry>()
    init {
        put("/", true, 0, arc.file.lastModified())
        for (e in arc.entries) { val p = "/" + e.path; if (e.dir) folder(p, e.time) else { folder(up(p), e.time); if (tree[p] == null) { put(p, false, e.size, e.time) }; at[p] = e } }
    }
    private fun put(p: String, dir: Boolean, size: Long, t: Long) { val n = Node(this, p, dir, size, t); tree[p] = n; if (p != "/") kids.getOrPut(up(p)) { ArrayList() }.add(n) }
    private fun folder(p: String, t: Long) { if (p == "/" || tree[p]?.dir == true) return; folder(up(p), t); if (tree[p] == null) put(p, true, 0, t) }
    override fun list(path: String): List<Node> = if (tree[path]?.dir != true) throw Fail(Why.GONE, path) else kids[path] ?: emptyList()
    override fun stat(path: String) = tree[path]
    fun entry(path: String) = at[path]
    @Synchronized fun unpack(path: String): File {
        val e = at[path] ?: throw Fail(Why.GONE, path)
        val f = File(room, sha(id + path).take(16) + "/" + safeName(e.name)); if (f.exists()) return f
        f.parentFile!!.mkdirs(); val t = File(f.parentFile, ".part"); arc.extract({ it === e }) { FileOutputStream(t) }
        if (!t.renameTo(f)) throw Fail(Why.IO, path); if (e.time > 0) f.setLastModified(e.time); return f
    }
    override fun read(path: String, from: Long): InputStream { val r = RandomAccessFile(unpack(path), "r"); r.seek(from); return object : InputStream() { override fun read() = r.read(); override fun read(b: ByteArray, o: Int, n: Int) = r.read(b, o, n); override fun close() = r.close() } }
    private fun no(p: String): Nothing = throw Fail(Why.READ_ONLY, p)
    override fun write(path: String, append: Boolean, size: Long) = no(path)
    override fun mkdir(path: String) = no(path)
    override fun rename(from: String, to: String) = no(from)
    override fun remove(path: String) = no(path)
    override fun close() = arc.close()
    /** The entries at and under these paths. */
    fun under(paths: List<String>): Set<Entry> { val s = HashSet<Entry>(); for ((p, e) in at) if (paths.any { it == "/" || p == it || p.startsWith("$it/") }) s.add(e); return s }
}

/** Unpacks all of an archive, or the chosen parts of it, in one pass. The same promises as a copy: whole files only, and nothing written over. */
class Unpack(private val open: () -> Arc, private val to: Loc, private val base: String = "", private val want: Set<String>? = null, private val into: String? = null, private val bin: (Loc) -> Bin? = { null }) : Job() {
    private val u = Undo()
    override fun work() {
        val fs = to.fs; touched.add(to)
        open().use { arc ->
            val l = arc.entries.filter { e -> want == null || want.any { e.path == it || e.path.startsWith("$it/") } }
            filesAll = l.count { !it.dir }.toLong(); bytesAll = l.sumOf { maxOf(0, it.size) }
            attempt(to.path, false) { val free = fs.free(to.path); if (free in 0 until bytesAll) throw Fail(Why.FULL, to.path, null, "$bytesAll $free") }
            enter(Phase.WORKING)
            // Everything goes into one new folder when one is asked for.
            val root = if (into != null) { val r = to.child(freeName(fix(into), true) { fs.stat(to.child(it).path) != null }); fs.mkdir(r.path); u.note(u.dirsMade, r); made.add(r); r } else to
            undo = u
            val dirs = HashMap<String, Loc>(); dirs[""] = root
            // Where each folder of the archive goes: a file in its way is never replaced by it.
            fun dir(p: String): Loc = dirs.getOrPut(p) { val up = dir(p.substringBeforeLast('/', "")); var t = up.child(fix(p.substringAfterLast('/'))); val s = fs.stat(t.path)
                if (s != null && !s.dir) t = up.child(freeName(t.name, true) { fs.stat(up.child(it).path) != null })
                if (s?.dir != true) { fs.mkdir(t.path); u.note(u.dirsMade, t); if (up.path == root.path && into == null) made.add(t) }; t }
            val set = HashSet(l); val times = ArrayList<Pair<Loc, Long>>()
            arc.extract({ check(); it in set }, { e, x -> left.add(e.path to x); filesDone++ }) { e ->
                val rel = if (base.isEmpty()) e.path else e.path.removePrefix("$base/")
                name = e.name
                if (e.dir) { val d = dir(rel); if (e.time > 0) times.add(d to e.time); return@extract null }
                val home = dir(rel.substringBeforeLast('/', "")); var t = home.child(fix(e.name)); var replace = false
                val there = fs.stat(t.path)
                if (there != null) when (asking { asker.clash(Node(fs, "/" + e.path, false, e.size, e.time), there) }) {
                    Answer.SKIP -> { skipped++; filesDone++; moved(maxOf(0, e.size)); return@extract null }
                    Answer.REPLACE -> if (there.dir) t = home.child(freeName(t.name) { fs.stat(home.child(it).path) != null }) else replace = true
                    else -> t = home.child(freeName(t.name) { fs.stat(home.child(it).path) != null })
                }
                val part = home.child(Transfer.PART + Job.newId() + ".part"); val o = fs.write(part.path, false, e.size); var n = 0L
                object : Sink() {
                    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                    override fun write(b: ByteArray, off: Int, len: Int) { try { check(); o.write(b, off, len); n += len; moved(len.toLong()) } catch (x: IOException) { broken = true; throw explain(x, t.path) } }
                    override fun close() {
                        if (e.size >= 0 && n != e.size) broken = true
                        try { if (!broken) o.sync(); o.close() } catch (x: IOException) { broken = true; try { fs.remove(part.path) } catch (y: IOException) { }; throw x }
                        if (broken) { try { fs.remove(part.path) } catch (x: IOException) { }; return }
                        if (e.time > 0) fs.time(part.path, e.time)
                        if (replace) { val b = bin(t); if (b != null) u.note(u.binned, b.put(t)) else t = home.child(freeName(t.name) { fs.stat(home.child(it).path) != null }) }
                        fs.rename(part.path, t.path); u.note(u.made, t); touched.add(t); filesDone++; if (home.path == root.path && into == null) made.add(t)
                    }
                }
            }
            for ((d, t) in times.asReversed()) fs.time(d.path, t)
        }
    }
    private fun fix(n: String) = if (to.fs.fits(n) && n.none { it < ' ' }) n else safeName(n)
}

enum class Pack(val ext: String) { ZIP("zip"), SEVEN("7z"), TGZ("tar.gz"), TXZ("tar.xz"), TAR("tar") }

/** Packs files and folders. The archive is read back whole before it gets its name. */
class Packing(private val from: List<Loc>, private val to: File, private val kind: Pack, private val level: Int = 5, private val password: String? = null, private val fs: Fs) : Job() {
    override fun work() {
        val all = ArrayList<Pair<String, Node>>()
        fun walk(n: Node, p: String) { check(); if (n.link && n.dir) return; all.add(p to n); if (n.dir) n.fs.list(n.path).forEach { walk(it, "$p/${it.name}") } else { filesAll++; bytesAll += maxOf(0, n.size) } }
        for (l in from) { name = l.name; walk(l.stat() ?: throw Fail(Why.GONE, l.path), l.name) }
        if (to.exists()) throw Fail(Why.EXISTS, to.path)
        val part = File(to.parentFile, Transfer.PART + id + ".part"); touched.add(Loc(fs, to.parent)); val write = bytesAll; bytesAll *= 2
        try {
            enter(Phase.WORKING)
            val pw = password?.takeIf { it.isNotEmpty() }?.toCharArray()
            fun data(n: Node, out: (ByteArray, Int) -> Unit) { val b = ByteArray(65536); var k = 0L; n.fs.read(n.path).use { i -> while (true) { check(); val r = i.read(b); if (r < 0) break; if (k + r > n.size) throw Fail(Why.CHANGED, n.path); out(b, r); k += r; moved(r.toLong()) } }; if (n.size != k) throw Fail(Why.CHANGED, n.path); filesDone++ }
            when (kind) {
                Pack.ZIP -> FileOutputStream(part).use { fo -> val b = fo.buffered(1 shl 18); ZipOutputStream(b, pw, Charsets.UTF_8).use { z ->
                    for ((p, n) in all) { check(); name = n.name
                        // What is already compressed only gets slower by trying again.
                        val packed = Type.of(n).let { it == Type.VIDEO || it == Type.ARCHIVE || it == Type.APK } || n.ext in setOf("jpg", "jpeg", "png", "webp", "heic", "mp3", "m4a", "ogg", "docx", "xlsx", "pptx")
                        val h = ZipParameters().apply { fileNameInZip = if (n.dir) "$p/" else p; lastModifiedFileTime = n.time; if (n.dir || level == 0 || packed && level < 9) { compressionMethod = CompressionMethod.STORE; entrySize = n.size } else { compressionMethod = CompressionMethod.DEFLATE; compressionLevel = CompressionLevel.values().first { it.level == level.coerceIn(1, 9) } }; if (pw != null && !n.dir) { isEncryptFiles = true; encryptionMethod = EncryptionMethod.AES; aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256 } }
                        z.putNextEntry(h); if (!n.dir) data(n) { x, k -> z.write(x, 0, k) }; z.closeEntry() }
                    z.flush() } }
                Pack.SEVEN -> (if (pw != null) SevenZOutputFile(part, pw) else SevenZOutputFile(part)).use { z ->
                    z.setContentCompression(if (level == 0) SevenZMethod.COPY else SevenZMethod.LZMA2)
                    if (level > 0) z.setContentMethods(listOf(SevenZMethodConfiguration(SevenZMethod.LZMA2, LZMA2Options(level.coerceIn(1, 6)))))
                    for ((p, n) in all) { check(); name = n.name; val e = SevenZArchiveEntry().apply { this.name = p; isDirectory = n.dir; setLastModifiedDate(Date(n.time)) }; z.putArchiveEntry(e); if (!n.dir) data(n) { x, k -> z.write(x, 0, k) }; z.closeArchiveEntry() }
                }
                else -> FileOutputStream(part).use { fo ->
                    val b = fo.buffered(1 shl 18)
                    val c: OutputStream = when (kind) { Pack.TGZ -> GzipCompressorOutputStream(b, GzipParameters().apply { compressionLevel = level.coerceIn(1, 9) }); Pack.TXZ -> XZOutputStream(b, LZMA2Options(level.coerceIn(1, 6))); else -> b }
                    TarArchiveOutputStream(c, "UTF-8").use { z -> z.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX); z.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX); z.setAddPaxHeadersForNonAsciiNames(true)
                        for ((p, n) in all) { check(); name = n.name; val e = TarArchiveEntry(if (n.dir) "$p/" else p).apply { size = if (n.dir) 0 else n.size; setModTime(n.time) }; z.putArchiveEntry(e); if (!n.dir) data(n) { x, k -> z.write(x, 0, k) }; z.closeArchiveEntry() } }
                }
            }
            RandomAccessFile(part, "rw").use { Disks.sync(it.fd) }
            enter(Phase.CHECKING); bytesDone = write; val seen = HashMap<String, Long>()
            Arc.open(part, password).use { a -> a.extract({ check(); !it.dir }) { e -> name = e.name; object : OutputStream() { var n = 0L; override fun write(b: Int) { n++ }; override fun write(b: ByteArray, o: Int, l: Int) { check(); n += l; moved(l.toLong()) }; override fun close() { seen[e.path] = n } } } }
            for ((p, n) in all) if (!n.dir && seen[Arc.clean(p)] != n.size) throw Fail(Why.VERIFY, p)
            fs.rename(part.path, to.path); val l = Loc(fs, to.path); made.add(l); touched.add(l); undo = Undo().apply { this.made.add(l) }
        } catch (e: Throwable) { part.delete(); throw if (e is IOException) explain(e, to.path) else e }
    }
}

/** Adds to a zip or takes out of it. The work is done on a copy, and the old zip goes to the bin only once the new one reads well. */
class ZipEdit(private val zip: File, private val fs: Fs, private val password: String?, private val drop: List<String>, private val add: List<Loc>, private val at: String, private val bin: (Loc) -> Bin?) : Job() {
    override fun work() {
        val part = File(zip.parentFile, Transfer.PART + id + ".zip"); val me = Loc(fs, zip.path); touched.add(me); touched.add(me.up)
        try {
            enter(Phase.WORKING); val all = ArrayList<Pair<String, Node>>()
            fun walk(n: Node, p: String) { check(); all.add(p to n); if (n.dir) n.fs.list(n.path).forEach { walk(it, "$p/${it.name}") } else { filesAll++; bytesAll += n.size } }
            for (l in add) walk(l.stat() ?: throw Fail(Why.GONE, l.path), if (at.isEmpty()) l.name else "$at/${l.name}")
            bytesAll += zip.length() * 2
            val free = fs.free(zip.path); if (free in 0 until zip.length()) throw Fail(Why.FULL, zip.path, null, "${zip.length()} $free")
            FileInputStream(zip).use { i -> FileOutputStream(part).use { o -> val b = ByteArray(BLOCK); while (true) { check(); val n = i.read(b); if (n < 0) break; o.write(b, 0, n); moved(n.toLong()) } } }
            Arc.guard(zip.path) {
                val pw = password?.takeIf { it.isNotEmpty() }?.toCharArray()
                ZipFile(part, pw).use { z ->
                    z.charset = Charsets.ISO_8859_1
                    val names = z.fileHeaders.map { it.fileName to Arc.clean(it.fileName.toByteArray(Charsets.ISO_8859_1).let { b -> Names.decode(b) }) }
                    val gone = names.filter { (_, p) -> drop.any { p == it || p.startsWith("$it/") } || all.any { (q, n) -> !n.dir && q == p } }.map { it.first }
                    if (gone.isNotEmpty()) z.removeFiles(gone)
                }
                ZipFile(part, pw).use { z ->
                    for ((p, n) in all) { check(); name = n.name; val h = ZipParameters().apply { fileNameInZip = if (n.dir) "$p/" else p; lastModifiedFileTime = n.time; if (pw != null && !n.dir) { isEncryptFiles = true; encryptionMethod = EncryptionMethod.AES; aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256 } }
                        if (n.dir) { if (z.getFileHeader("$p/") == null) z.addStream(ByteArrayInputStream(ByteArray(0)), h.apply { compressionMethod = CompressionMethod.STORE; entrySize = 0 }) } else n.fs.read(n.path).use { z.addStream(it, h) }; if (!n.dir) { filesDone++; moved(n.size) } }
                }
            }
            enter(Phase.CHECKING)
            Arc.open(part, password).use { a -> val left = a.entries.map { it.path }.toSet(); if (drop.any { it in left } || all.any { (p, _) -> p !in left }) throw Fail(Why.VERIFY, zip.path)
                if (!a.locked || password != null) a.extract({ !it.dir }) { object : OutputStream() { override fun write(b: Int) {}; override fun write(b: ByteArray, o: Int, l: Int) { check() } } } }
            val b = bin(me) ?: throw Fail(Why.NO_BIN, zip.path); val old = b.put(me)
            try { fs.rename(part.path, zip.path) } catch (e: IOException) { b.restore(old); throw e }
            undo = Undo().apply { made.add(me); binned.add(old) }
        } catch (e: Throwable) { part.delete(); throw if (e is IOException) explain(e, zip.path) else e }
    }
}
