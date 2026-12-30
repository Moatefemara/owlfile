package com.owlfile.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.CRC32

enum class Phase { WAITING, PLANNING, WORKING, CHECKING, ASKING, PAUSED, DONE, STOPPED, FAILED }
enum class Answer { SKIP, REPLACE, BOTH, MERGE }
enum class Remedy { RETRY, SKIP, STOP }

/** Who is asked when a job can't decide by itself. Called on the job's thread, which waits for the answer. */
interface Asker {
    fun clash(from: Node, to: Node): Answer
    fun trouble(f: Fail, name: String, canSkip: Boolean): Remedy
}

/** Something that takes time, can be watched, paused and stopped, and tells honestly how it ended. */
abstract class Job(val id: String = newId()) {
    @Volatile var phase = Phase.WAITING; protected set
    @Volatile var name = ""
    @Volatile var filesAll = 0L; @Volatile var filesDone = 0L
    @Volatile var bytesAll = 0L; @Volatile var bytesDone = 0L
    @Volatile var error: Fail? = null; protected set
    /** Names of what was left as it was, with the reason. */
    val left: MutableList<Pair<String, Fail>> = java.util.Collections.synchronizedList(ArrayList())
    @Volatile var skipped = 0L
    /** Places to look at again afterwards, both the changed files and their folders. */
    val touched: MutableSet<Loc> = java.util.Collections.synchronizedSet(LinkedHashSet())
    /** What the job made, for the screen to point at. */
    val made: MutableList<Loc> = java.util.Collections.synchronizedList(ArrayList())
    var undo: Undo? = null; protected set
    var asker: Asker = Silent
    @Volatile var onChange: (() -> Unit)? = null
    private val stop = AtomicBoolean(); @Volatile private var paused = false; private val lock = Object()
    @Volatile private var worker: Thread? = null

    val fraction: Float get() = when { phase == Phase.DONE -> 1f; bytesAll > 0 -> (bytesDone.toDouble() / bytesAll).toFloat().coerceIn(0f, 1f); filesAll > 0 -> (filesDone.toDouble() / filesAll).toFloat().coerceIn(0f, 1f); else -> 0f }
    val over get() = phase == Phase.DONE || phase == Phase.STOPPED || phase == Phase.FAILED
    val stopping get() = stop.get()
    /** Bytes a second over the last few seconds. */
    @Volatile var rate = 0.0; private set
    private val marks = ArrayDeque<LongArray>()
    protected fun moved(n: Long) {
        bytesDone += n; val now = System.nanoTime()
        if (marks.isEmpty() || now - marks.last()[0] > 200_000_000) { marks.addLast(longArrayOf(now, bytesDone)); while (marks.size > 20) marks.removeFirst(); val a = marks.first(); if (now > a[0]) rate = (bytesDone - a[1]) * 1e9 / (now - a[0]) }
    }

    fun pause() { synchronized(lock) { if (!over) paused = true }; onChange?.invoke() }
    fun resume() { synchronized(lock) { paused = false; lock.notifyAll() }; onChange?.invoke() }
    fun cancel() { stop.set(true); synchronized(lock) { paused = false; lock.notifyAll() }; worker?.interrupt() }
    val isPaused get() = paused

    /** Every loop passes here: this is where a job waits when paused and ends when stopped. */
    fun check() {
        if (stop.get()) throw Fail(Why.CANCELLED)
        if (paused) { val was = phase; phase = Phase.PAUSED; onChange?.invoke(); synchronized(lock) { while (paused && !stop.get()) try { lock.wait() } catch (e: InterruptedException) { } }; marks.clear(); phase = was; onChange?.invoke(); if (stop.get()) throw Fail(Why.CANCELLED) }
    }
    protected fun enter(p: Phase) { phase = p; onChange?.invoke() }
    protected fun <T> asking(f: () -> T): T { val was = phase; enter(Phase.ASKING); try { return f() } finally { phase = was; marks.clear(); onChange?.invoke() } }

    /** Runs a step until it works, is skipped, or the job is stopped. True when it worked. */
    protected fun attempt(what: String, canSkip: Boolean = true, f: () -> Unit): Boolean {
        while (true) {
            try { check(); f(); return true } catch (e: IOException) {
                val x = explain(e, what); if (x.why == Why.CANCELLED || stop.get()) throw Fail(Why.CANCELLED)
                when (asking { asker.trouble(x, what.substringAfterLast('/'), canSkip) }) {
                    Remedy.RETRY -> continue
                    Remedy.SKIP -> { left.add(what to x); return false }
                    Remedy.STOP -> throw x
                }
            }
        }
    }

    fun run() {
        worker = Thread.currentThread()
        try { enter(Phase.PLANNING); work(); phase = Phase.DONE }
        catch (e: Throwable) {
            val x = when (e) { is Fail -> e; is IOException -> explain(e, name); is OutOfMemoryError -> Fail(Why.IO, name, e, "memory"); else -> Fail(Why.IO, name, e, e.toString()) }
            if (stop.get() || x.why == Why.CANCELLED) phase = Phase.STOPPED else { error = x; phase = Phase.FAILED }
        } finally { worker = null; Thread.interrupted(); try { ended() } catch (e: Exception) { }; onChange?.invoke() }
    }
    protected abstract fun work()
    protected open fun ended() {}

    companion object { private val n = java.util.concurrent.atomic.AtomicInteger(); fun newId() = System.currentTimeMillis().toString(36) + "-" + n.incrementAndGet().toString(36) }
}

/** For jobs with nobody to ask: keeps both files, and leaves whatever fails as it is. */
object Silent : Asker {
    override fun clash(from: Node, to: Node) = if (from.dir && to.dir) Answer.MERGE else Answer.BOTH
    override fun trouble(f: Fail, name: String, canSkip: Boolean) = if (canSkip) Remedy.SKIP else Remedy.STOP
}

/** The steps that take a finished job back. */
class Undo {
    val moves = ArrayList<Pair<Loc, Loc>>()
    val made = ArrayList<Loc>()
    val dirsGone = ArrayList<Loc>()
    val dirsMade = ArrayList<Loc>()
    val binned = ArrayList<Binned>()
    var full = true
    val empty get() = moves.isEmpty() && made.isEmpty() && binned.isEmpty() && dirsMade.isEmpty()
    fun <T> note(l: MutableList<T>, x: T) { if (l.size < 20000) l.add(x) else full = false }
}

/** Remembers a transfer on disk, so that one cut short by a full battery or a closed app goes on from where it was. */
class Journal(private val dir: File) {
    class Saved(val id: String, val from: List<String>, val to: String, val move: Boolean, val at: Long, val done: Set<String>, val names: Map<String, String>, val parts: List<String>)
    fun begin(id: String, from: List<Loc>, to: Loc, move: Boolean): Log {
        dir.mkdirs(); val f = File(dir, "$id.json"); val t = File(dir, "$id.tmp")
        FileOutputStream(t).use { it.write(JSONObject().put("from", JSONArray(from.map { l -> l.key })).put("to", to.key).put("move", move).put("at", System.currentTimeMillis()).toString().toByteArray()); it.fd.sync() }
        if (!t.renameTo(f)) throw Fail(Why.IO, f.path)
        return Log(File(dir, "$id.log"))
    }
    fun again(id: String) = Log(File(dir, "$id.log"))
    fun end(id: String) { File(dir, "$id.json").delete(); File(dir, "$id.log").delete() }
    fun all(): List<Saved> = (dir.listFiles() ?: emptyArray()).filter { it.name.endsWith(".json") }.mapNotNull { f ->
        try {
            val j = JSONObject(f.readText()); val a = j.getJSONArray("from"); val id = f.name.removeSuffix(".json")
            val done = HashSet<String>(); val names = HashMap<String, String>(); val parts = LinkedHashSet<String>()
            // The last line may have been cut in the middle, so only lines with their end count.
            val log = File(dir, "$id.log"); val s = if (log.exists()) log.readText() else ""
            s.substringBeforeLast('\n', "").split('\n').forEach { l -> if (l.length > 1) when (l[0]) { 'F' -> done.add(un(l.substring(1))); 'P' -> parts.add(un(l.substring(1))); 'N' -> { val k = l.indexOf('\t'); if (k > 1) names[un(l.substring(1, k))] = un(l.substring(k + 1)) } } }
            Saved(id, (0 until a.length()).map { a.getString(it) }, j.getString("to"), j.getBoolean("move"), j.getLong("at"), done, names, parts.toList())
        } catch (e: Exception) { null }
    }.sortedBy { it.at }
    /** Gives up on a saved transfer: what is whole stays, the half-written pieces go. */
    fun drop(s: Saved, fs: Fs?) { if (fs != null) for (p in s.parts) try { if (p.substringAfterLast('/').startsWith(Transfer.PART) && fs.stat(p) != null) fs.remove(p) } catch (e: IOException) { }; end(s.id) }
    class Log(f: File) {
        private val w = FileOutputStream(f, true).bufferedWriter()
        fun file(p: String) = put("F" + esc(p)); fun part(p: String) = put("P" + esc(p)); fun name(p: String, n: String) = put("N" + esc(p) + "\t" + esc(n))
        @Synchronized private fun put(s: String) { try { w.write(s); w.write("\n"); w.flush() } catch (e: IOException) { } }
        fun close() { try { w.close() } catch (e: IOException) { } }
    }
    companion object { fun esc(s: String) = s.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t"); fun un(s: String): String { if ('\\' !in s) return s; val b = StringBuilder(); var i = 0; while (i < s.length) { if (s[i] == '\\' && i + 1 < s.length) { b.append(when (s[i + 1]) { 'n' -> '\n'; 't' -> '\t'; else -> s[i + 1] }); i += 2 } else b.append(s[i++]) }; return b.toString() } }
}

/**
 * Copies or moves files and folders. The rules it never breaks:
 * - nothing shows under its final name before all of it is written and on the disk;
 * - nothing is written over: what is replaced goes to the bin first;
 * - a source is removed only after its copy was read back and matched, and a folder only once it is empty.
 */
class Transfer(
    val from: List<Loc>, val to: Loc, val move: Boolean, private val journal: Journal? = null, private val bin: (Loc) -> Bin? = { null },
    private val verify: Boolean = false, private val saved: Journal.Saved? = null, id: String = saved?.id ?: newId(), private val names: List<String>? = null,
) : Job(id) {
    private var log: Journal.Log? = null
    private val fs get() = to.fs
    private val u = Undo()
    private val done = HashSet(saved?.done ?: emptySet())
    private val chosen = HashMap(saved?.names ?: emptyMap())
    private fun mine(n: Node, t: Loc) = n.key + " > " + t.key
    private fun mark(key: String) { done.add(key); log?.file(key) }
    private class Count(var files: Long = 0, var bytes: Long = 0, var fresh: Long = 0)

    override fun work() {
        log = if (saved != null) journal?.again(id) else journal?.begin(id, from, to, move)
        touched.add(to)
        val dest = fs.stat(to.path) ?: throw missing(to.path); if (!dest.dir) throw Fail(Why.UNSUPPORTED, to.path)
        class Top(val i: Int, val node: Node, val count: Count, val quick: Boolean)
        val tops = ArrayList<Top>(); var need = 0L
        for ((i, l) in from.withIndex()) {
            check(); name = l.name
            attempt(l.path) {
                val n = l.stat()
                if (n == null) { if (saved != null && l.key in done) return@attempt; throw missing(l.path) }
                if (n.dir && l.fs.id == fs.id && inside(to.path, l.path)) throw Fail(Why.INSIDE_ITSELF, l.path)
                val quick = move && l.fs.id == fs.id && fs.volume(l.path) == fs.volume(to.path)
                val c = Count(); if (!quick) count(n, c) else c.files = 1
                tops.add(Top(i, n, c, quick)); filesAll += c.files; bytesAll += c.bytes; if (!quick) need += c.fresh
                touched.add(l.up)
            }
        }
        val begun = saved?.parts?.sumOf { fs.stat(it)?.size ?: 0L } ?: 0L
        if (need > 0) attempt(to.path, false) { val free = fs.free(to.path); if (free >= 0 && free < need - begun) throw Fail(Why.FULL, to.path, null, "${need - begun} $free") }
        enter(Phase.WORKING)
        for (t in tops) { check(); place(t.node, to, t.i, t.quick) }
        undo = u
    }

    override fun ended() {
        log?.close()
        // Only a failed job is kept for another try. After any other end nothing half-written stays behind.
        if (phase != Phase.FAILED) {
            for (p in parts + (saved?.parts ?: emptyList())) try { if (p.substringAfterLast('/').startsWith(PART) && fs.stat(p) != null) fs.remove(p) } catch (e: IOException) { }
            journal?.end(id)
        }
        if (phase != Phase.DONE && !u.empty) undo = u
    }

    private fun count(n: Node, c: Count) {
        check()
        if (!n.dir) { c.files++; if (n.size > 0) { c.bytes += n.size; if (n.key !in done) c.fresh += n.size }; return }
        if (n.link) return
        val l = try { n.fs.list(n.path) } catch (e: IOException) { return }
        for (x in l) count(x, c)
    }

    private fun wanted(top: Int, n: Node): String = chosen[n.key] ?: (if (top >= 0) names?.get(top) else null) ?: n.name

    /** Puts one file or folder into [dir]. True when nothing of it is left behind. */
    private fun place(n: Node, dir: Loc, top: Int, quick: Boolean): Boolean {
        check(); name = n.name
        var want = wanted(top, n)
        if (!fs.fits(want)) want = safeName(want).let { s -> if (s != n.name) freeName(s, n.dir) { fs.stat(dir.child(it).path) != null } else s }
        var target = dir.child(want); var all = false
        val ok = attempt(n.path) { all = into(n, dir, target, top, quick) { target = it } }
        return ok && all
    }

    private fun into(n: Node, dir: Loc, first: Loc, top: Int, quick: Boolean, now: (Loc) -> Unit): Boolean {
        // The copy is already in place and only taking the source away failed: that is all there is to try again.
        placed[n.key]?.let { t -> removeSource(n, t); placed.remove(n.key); u.note(u.moves, n.loc to t); if (top >= 0) made.add(t); return true }
        var target = first; var there = fs.stat(target.path); var replace = false
        fun free() = dir.child(freeName(target.name, n.dir) { fs.stat(dir.child(it).path) != null })
        if (n.link && n.dir) throw Fail(Why.UNSUPPORTED, n.path, null, "link")
        val self = there != null && n.fs.id == fs.id && (n.path == target.path)
        if (self && move) { filesDone++; return true }
        if (self) { target = free(); there = null }
        if (there != null && n.key in done) { if (!n.dir) { finished(n); if (move) removeSource(n, target); return true } }
        // A folder this same job made before it was cut short is simply gone on with.
        if (there != null && !(n.dir && there.dir && mine(n, target) in done)) {
            if (saved != null && !n.dir && !there.dir && there.size == n.size && same(n.loc, target)) { finished(n); if (move) removeSource(n, target); return true }
            val a = asking { asker.clash(n, there!!) }
            check()
            when {
                a == Answer.SKIP -> { skipped++; skip(n); return false }
                a == Answer.BOTH -> { target = free(); there = null }
                a == Answer.MERGE && n.dir && there.dir -> mark(mine(n, target))
                a == Answer.REPLACE || a == Answer.MERGE -> {
                    // A folder is never swapped for a file or the other way round without the old one being safe first.
                    if (n.dir && n.fs.id == fs.id && inside(n.path, target.path)) throw Fail(Why.INSIDE_ITSELF, target.path)
                    replace = true
                }
            }
        }
        now(target)
        if (target.name != n.name) { chosen[n.key] = target.name; log?.name(n.key, target.name) }
        if (quick) {
            try {
                val old = if (replace) aside(target) else null
                try { fs.rename(n.path, target.path) } catch (e: IOException) { old?.back(); throw e }
                if (there == null || replace) { old?.gone(); mark(n.key); u.note(u.moves, n.loc to target); filesDone++; touched.add(target); touched.add(n.loc); if (top >= 0) made.add(target); return true }
            } catch (e: IOException) {
                val x = explain(e, n.path)
                // A folder that exists on both sides is joined below; a disk that can't rename gets a copy.
                if (!(x.why == Why.EXISTS && n.dir) && !generateSequence<Throwable>(e) { it.cause }.any { it is java.nio.file.AtomicMoveNotSupportedException }) throw x
            }
        }
        if (n.dir) {
            val old = if (replace) aside(target) else null
            if (there == null || replace) { mark(mine(n, target)); try { fs.mkdir(target.path) } catch (e: IOException) { old?.back(); throw e }; old?.gone(); u.note(u.dirsMade, target); if (top >= 0) made.add(target); touched.add(target) }
            var whole = true
            for (c in n.fs.list(n.path)) if (!place(c, target, -1, quick)) whole = false
            fs.time(target.path, n.time)
            if (move && whole) try { n.fs.remove(n.path); mark(n.key); u.note(u.dirsGone, n.loc) } catch (e: IOException) { if (explain(e, n.path).why != Why.NOT_EMPTY) throw e; whole = false }
            touched.add(n.loc)
            return whole
        }
        copy(n, dir, target, replace)
        if (top >= 0) made.add(target)
        return true
    }

    private fun finished(n: Node) { filesDone++; bytesDone += maxOf(0, n.size) }
    private fun skip(n: Node) { val c = Count(); try { count(n, c) } catch (e: IOException) { if (stopping) throw e }; filesDone += c.files; bytesDone += c.bytes }

    private val parts = LinkedHashSet<String>()
    private val placed = HashMap<String, Loc>()
    private val cut = HashSet<String>()
    private fun copy(n: Node, dir: Loc, target: Loc, replace: Boolean) {
        val max = fs.largest(target.path); if (max in 0 until n.size) throw Fail(Why.TOO_BIG, n.path, null, "$max")
        val begun = bytesDone
        val part = if (fs.renames) dir.child(PART + sha(n.key + "|" + n.size + "|" + n.time + "|" + target.key).take(20) + ".part") else target
        var have = 0L; var unsure = false
        try {
            val old = if (fs.renames) fs.stat(part.path) else null
            if (old != null) { if ((saved != null || n.key in cut) && fs.appends && old.size in 1..n.size) have = old.size else fs.remove(part.path) }
            if (fs.renames) { log?.part(part.path); parts.add(part.path) }
            val aside = if (!fs.renames && replace) aside(target) else null
            val crc = CRC32(); moved(have)
            try {
                n.fs.read(n.path, have).use { i -> fs.write(part.path, have > 0, n.size).use { o ->
                    val b = ByteArray(BLOCK)
                    while (true) { check(); val r = i.read(b); if (r < 0) break; if (r == 0) continue; o.write(b, 0, r); crc.update(b, 0, r); moved(r.toLong()) }
                    try { o.sync() } catch (e: IOException) { unsure = true; throw e }
                } }
            } catch (e: IOException) { aside?.back(); throw e }
            if (n.size >= 0 && !steady(n, part)) throw Fail(Why.CHANGED, n.path)
            val got = fs.stat(part.path); if (got == null || (n.size >= 0 && got.size != n.size)) throw Fail(Why.VERIFY, target.path)
            if (move || verify || have > 0) {
                enter(Phase.CHECKING)
                val fine = if (have > 0) same(n.loc, part) else crcOf(part) == crc.value
                enter(Phase.WORKING)
                if (!fine) throw Fail(Why.VERIFY, target.path)
            }
            fs.time(part.path, n.time)
            if (fs.renames) { val o = if (replace) aside(target) else null; try { fs.rename(part.path, target.path) } catch (e: IOException) { o?.back(); throw e }; o?.gone() } else aside?.gone()
        } catch (e: IOException) {
            bytesDone = begun; val x = explain(e, n.path).let { if (it.why != Why.UNMOUNTED && it.why != Why.CANCELLED && it.why != Why.FULL && (Disks.pulled(target.path) || Disks.pulled(n.path))) Fail(Why.UNMOUNTED, target.path, it) else if (it.why == Why.IO && fs.local && fs.free(dir.path) in 0 until (1L shl 20)) Fail(Why.FULL, target.path, it) else it }
            // After the disk itself refused, nothing says which part of the file got there, so it is written again from its start.
            if (unsure && x.why != Why.UNMOUNTED && x.why != Why.OFFLINE) { try { fs.remove(part.path) } catch (y: IOException) { }; throw x }
            // What a lost connection or a pulled card leaves behind is kept to go on from. Anything else is cleared away.
            if (x.why != Why.OFFLINE && x.why != Why.UNMOUNTED && x.why != Why.IO || !fs.renames) try { fs.remove(part.path) } catch (y: IOException) { } else cut.add(n.key)
            throw x
        }
        mark(n.key); filesDone++; touched.add(target)
        if (move) { placed[n.key] = target; removeSource(n, target); placed.remove(n.key); u.note(u.moves, n.loc to target) } else u.note(u.made, target)
    }

    private fun removeSource(n: Node, target: Loc) {
        n.fs.stat(n.path) ?: return
        val copy = target.stat() ?: throw Fail(Why.VERIFY, target.path)
        if (n.size >= 0 && copy.size != n.size || !steady(n, target)) throw Fail(Why.CHANGED, n.path)
        n.fs.remove(n.path); touched.add(n.loc)
    }

    /** Puts what is about to be replaced where it can be brought back from. */
    private inner class Aside(val at: Loc, val side: Loc?, val binned: Binned?) {
        fun back() { try { if (binned != null) binned.bin.restore(binned) else at.fs.rename(side!!.path, at.path) } catch (e: IOException) { left.add(at.path to explain(e, at.path)) } }
        fun gone() { if (binned != null) u.note(u.binned, binned) else try { deleteTree(side!!.stat()!!) {} } catch (e: IOException) { left.add(side!!.path to explain(e, at.path)) } }
    }
    private fun aside(t: Loc): Aside {
        val b = bin(t); if (b != null) try { return Aside(t, null, b.put(t)) } catch (e: Fail) { if (e.why != Why.NO_BIN) throw e }
        val s = t.up.child(".owl-old-" + newId()); fs.rename(t.path, s.path); return Aside(t, s, null)
    }

    /**
     * Whether [n] is still what it was when [copy] was made of it. Android may set the time of a file that was only just written a moment later,
     * so another time alone is no change: then the two are held against each other, byte by byte.
     */
    private fun steady(n: Node, copy: Loc): Boolean {
        repeat(3) { val now = n.fs.stat(n.path) ?: return false; if (now.size != n.size) return false; if (now.time == n.time) return true; if (!same(n.loc, copy)) return false; val then = n.fs.stat(n.path); if (then != null && then.size == now.size && then.time == now.time) return true }
        return false
    }
    private fun crcOf(l: Loc): Long { val c = CRC32(); val b = ByteArray(BLOCK); l.fs.read(l.path).use { while (true) { check(); val r = it.read(b); if (r < 0) break; c.update(b, 0, r) } }; return c.value }
    private fun same(a: Loc, b: Loc): Boolean = sameBytes(a, b) { check() }
    companion object { const val PART = ".owl-" }
}

fun inside(p: String, dir: String) = p.trimEnd('/').let { it.equals(dir.trimEnd('/'), true) || it.startsWith(dir.trimEnd('/') + "/", true) }

fun sameBytes(a: Loc, b: Loc, tick: () -> Unit = {}): Boolean = a.fs.read(a.path).buffered(BLOCK).use { x -> b.fs.read(b.path).buffered(BLOCK).use { y ->
    val p = ByteArray(65536); val q = ByteArray(65536)
    while (true) { tick(); val n = fill(x, p); val m = fill(y, q); if (n != m) return false; if (n == 0) return true; for (i in 0 until n) if (p[i] != q[i]) return false }
    @Suppress("UNREACHABLE_CODE") false
} }
private fun fill(i: InputStream, b: ByteArray): Int { var n = 0; while (n < b.size) { val r = i.read(b, n, b.size - n); if (r < 0) break; n += r }; return n }

/** Removes a tree from its leaves up. A link is removed itself, never what it leads to. */
fun deleteTree(n: Node, tick: (Node) -> Unit) {
    if (n.dir && !n.link) for (c in n.fs.list(n.path)) deleteTree(c, tick)
    tick(n); n.fs.remove(n.path)
}

class ToBin(val from: List<Loc>, private val bin: (Loc) -> Bin?) : Job() {
    override fun work() {
        filesAll = from.size.toLong(); enter(Phase.WORKING); val u = Undo(); undo = u
        // Every way back is on the disk before its file moves. For many files those notes are written side by side, and the moves follow one by one.
        for (part in from.chunked(96)) {
            val had = arrayOfNulls<Binned>(part.size); if (part.size > 6 && part[0].fs.local) Together.each(part.size) { i -> check(); had[i] = try { bin(part[i])?.ready(part[i]) } catch (e: IOException) { if ((e as? Fail)?.why == Why.CANCELLED) throw e; null } }
            try { for ((i, l) in part.withIndex()) { check(); name = l.name; attempt(l.path) { val b = bin(l) ?: throw Fail(Why.NO_BIN, l.path); val h = had[i]; had[i] = null; u.note(u.binned, if (h != null) b.move(h) else b.put(l)); touched.add(l); touched.add(l.up) }; filesDone++ } }
            finally { had.forEach { it?.let { h -> h.bin.unready(h) } } }
        }
    }
}

/** For good. The screens only start this after saying so. */
class Delete(val from: List<Loc>) : Job() {
    override fun work() {
        val l = ArrayList<Node>()
        for (x in from) { check(); name = x.name; val n = x.stat() ?: continue; l.add(n); count(n) }
        enter(Phase.WORKING)
        for (n in l) { attempt(n.path) { deleteTree(n) { check(); name = it.name; if (!it.dir) { filesDone++; bytesDone += maxOf(0, it.size) } } }; touched.add(n.loc); touched.add(n.loc.up) }
    }
    private fun count(n: Node) { check(); if (!n.dir) { filesAll++; bytesAll += maxOf(0, n.size) } else if (!n.link) try { n.fs.list(n.path).forEach { count(it) } } catch (e: IOException) { if (stopping) throw e } }
}

class TakeBack(private val u: Undo, private val bin: (Loc) -> Bin?) : Job() {
    override fun work() {
        filesAll = (u.moves.size + u.made.size + u.binned.size).toLong(); enter(Phase.WORKING)
        for (d in u.dirsGone.asReversed()) { check(); if (d.stat() == null) try { parents(d.up); d.fs.mkdir(d.path) } catch (e: IOException) { left.add(d.path to explain(e, d.path)) }; touched.add(d) }
        for ((a, b) in u.moves.asReversed()) {
            check(); name = a.name
            attempt(b.path) {
                parents(a.up); if (b.stat() == null) throw Fail(Why.GONE, b.path); if (a.stat() != null) throw Fail(Why.EXISTS, a.path)
                if (a.fs.id == b.fs.id && a.fs.volume(a.path) == a.fs.volume(b.path)) a.fs.rename(b.path, a.path)
                else { val t = Transfer(listOf(b), a.up, true, names = listOf(a.name)); t.asker = asker; t.run(); t.error?.let { throw it }; if (t.left.isNotEmpty()) throw t.left[0].second }
            }
            touched.add(a); touched.add(b); touched.add(a.up); touched.add(b.up); made.add(a); filesDone++
        }
        for (m in u.made.asReversed()) { check(); name = m.name; if (m.stat() != null) attempt(m.path) { val b = bin(m); if (b != null) b.put(m) else m.fs.remove(m.path) }; touched.add(m); touched.add(m.up); filesDone++ }
        for (d in u.dirsMade.asReversed()) { try { d.fs.remove(d.path) } catch (e: IOException) { }; touched.add(d); touched.add(d.up) }
        for (x in u.binned.asReversed()) { check(); name = x.name; attempt(x.from) { made.add(x.bin.restore(x)) }; touched.add(Loc(x.bin.fs, x.from)); touched.add(Loc(x.bin.fs, up(x.from))); filesDone++ }
    }
    private fun parents(l: Loc) { if (l.stat() == null) { parents(l.up); l.fs.mkdir(l.path) } }
}

class Restore(private val l: List<Binned>) : Job() {
    override fun work() { filesAll = l.size.toLong(); enter(Phase.WORKING); for (x in l) { check(); name = x.name; attempt(x.from) { made.add(x.bin.restore(x)) }; touched.add(Loc(x.bin.fs, up(x.from))); touched.add(Loc(x.bin.fs, x.from)); filesDone++ } }
}
class Purge(private val l: List<Binned>) : Job() {
    override fun work() { filesAll = l.size.toLong(); enter(Phase.WORKING); var rest = l
        if (l.size > 12 && l.all { it.bin.fs.local }) { val gone = java.util.Collections.synchronizedSet(HashSet<Binned>()); Together.each(l.size) { i -> check(); try { l[i].bin.purge(l[i]) { check() }; gone.add(l[i]); synchronized(this) { filesDone++ } } catch (e: IOException) { if ((e as? Fail)?.why == Why.CANCELLED) throw e } }; rest = l.filter { it !in gone } }
        for (x in rest) { check(); name = x.name; attempt(x.name) { x.bin.purge(x) { check() } }; filesDone++ } }
}

class Binned(val bin: Bin, val id: String, val name: String, val from: String, val at: Long, val dir: Boolean, val size: Long) { val inside: Loc get() = Loc(bin.fs, join(join(bin.dir, id), "x/$name")) }

/** Deleted things wait in a hidden folder on their own disk. Going there and back is a rename, so it is quick and needs no space. */
class Bin(val fs: Fs, val root: String) {
    val dir = join(root, NAME)
    fun put(l: Loc): Binned = move(ready(l))
    /** Writes where [l] is now, on the disk, so that nothing can end up here without its way back. */
    fun ready(l: Loc): Binned {
        val n = l.stat() ?: throw Fail(Why.GONE, l.path)
        if (inside(dir, l.path) || inside(l.path, dir)) throw Fail(Why.NO_BIN, l.path)
        if (fs.stat(dir) == null) try { fs.mkdir(dir) } catch (e: IOException) { throw if (e is Fail && e.why == Why.DENIED && e.note.isNotEmpty()) e else Fail(Why.NO_BIN, l.path, e) }
        val quiet = join(dir, ".nomedia"); if (fs.stat(quiet) == null) try { fs.write(quiet).close() } catch (e: IOException) { }
        val b = Binned(this, Job.newId() + "-" + Integer.toHexString(System.identityHashCode(n) and 0xffff), l.name, l.path, System.currentTimeMillis(), n.dir, n.size)
        val home = join(dir, b.id)
        try {
            fs.mkdir(home); fs.mkdir(join(home, "x"))
            fs.write(join(home, "from.json")).use { it.write(JSONObject().put("name", b.name).put("from", b.from).put("at", b.at).put("dir", b.dir).put("size", b.size).toString().toByteArray()); it.sync() }
        } catch (e: IOException) { unready(b); throw e }
        return b
    }
    fun move(b: Binned): Binned { try { fs.rename(b.from, b.inside.path) } catch (e: IOException) { unready(b); throw e }; return b }
    fun unready(b: Binned) = clear(b)
    fun list(): List<Binned> {
        if (fs.stat(dir) == null) return emptyList()
        return fs.list(dir).filter { it.dir }.mapNotNull { h ->
            val x = try { fs.list(join(h.path, "x")).firstOrNull() } catch (e: IOException) { null }
            if (x == null) { if (System.currentTimeMillis() - h.time > 600_000) { for (k in listOf("from.json", "x")) try { fs.remove(join(h.path, k)) } catch (e: IOException) { }; try { fs.remove(h.path) } catch (e: IOException) { } }; return@mapNotNull null }
            val j = try { fs.read(join(h.path, "from.json")).use { JSONObject(it.readBytes().decodeToString()) } } catch (e: Exception) { JSONObject() }
            Binned(this, h.name, x.name, j.optString("from", join(root, x.name)), j.optLong("at", h.time), x.dir, x.size)
        }.sortedByDescending { it.at }
    }
    fun restore(b: Binned): Loc {
        if (b.inside.stat() == null) throw Fail(Why.GONE, b.from)
        fun parents(p: String) { if (fs.stat(p) == null) { parents(up(p)); fs.mkdir(p) } }
        val home = up(b.from); parents(home)
        val to = join(home, freeName(b.from.substringAfterLast('/'), b.dir) { fs.stat(join(home, it)) != null })
        fs.rename(b.inside.path, to); clear(b); return Loc(fs, to)
    }
    fun purge(b: Binned, tick: (Node) -> Unit = {}) { b.inside.stat()?.let { deleteTree(it, tick) }; clear(b) }
    /** The note goes last, and never while something still waits beside it. */
    private fun clear(b: Binned) { val h = join(dir, b.id); try { fs.remove(join(h, "x")) } catch (e: IOException) { if ((e as? Fail)?.why == Why.NOT_EMPTY) return }; try { fs.remove(join(h, "from.json")) } catch (e: IOException) { }; try { fs.remove(h) } catch (e: IOException) { } }
    companion object { const val NAME = ".OwlBin" }
}

/** New contents for a file that exists. The old ones go only once the new are whole and in place. */
fun rewrite(l: Loc, b: ByteArray) {
    val fs = l.fs; val part = l.up.child(Transfer.PART + Job.newId() + ".part"); val old = l.up.child(Transfer.PART + "old-" + Job.newId())
    try { fs.write(part.path, false, b.size.toLong()).use { it.write(b); it.sync() }; if (fs.stat(part.path)?.size != b.size.toLong()) throw Fail(Why.VERIFY, l.path) } catch (e: IOException) { try { fs.remove(part.path) } catch (x: IOException) { }; throw explain(e, l.path) }
    val there = fs.stat(l.path) != null; if (there) fs.rename(l.path, old.path)
    try { fs.rename(part.path, l.path) } catch (e: IOException) { if (there) fs.rename(old.path, l.path); try { fs.remove(part.path) } catch (x: IOException) { }; throw explain(e, l.path) }
    if (there) try { fs.remove(old.path) } catch (e: IOException) { }
}

/**
 * Makes files again in a smaller form, each beside the old one. The old one goes to the bin only after the new one was read back.
 * [make] writes the new form to the path it is given, and says false when there is nothing to gain. [good] looks at what was written.
 */
class Remake(val from: List<Loc>, private val bin: (Loc) -> Bin?, private val make: (Loc, String) -> Boolean, private val good: (Loc, Node) -> Boolean) : Job() {
    @Volatile var saved = 0L; private set
    override fun work() {
        filesAll = from.size.toLong(); val sizes = from.map { it.stat()?.size ?: 0 }; bytesAll = sizes.sum(); enter(Phase.WORKING); val u = Undo(); undo = u
        for ((i, l) in from.withIndex()) {
            check(); name = l.name; val part = l.up.child(Transfer.PART + id + "-$i." + extOf(l.name))
            try {
                attempt(l.path) {
                    val old = l.stat() ?: throw Fail(Why.GONE, l.path); val b = bin(l) ?: throw Fail(Why.NO_BIN, l.path)
                    if (part.stat() != null) part.fs.remove(part.path)
                    if (!make(l, part.path)) { skipped++; return@attempt }
                    val n = part.stat() ?: throw Fail(Why.VERIFY, l.path); if (n.size <= 0 || n.size > old.size * 9 / 10) { skipped++; return@attempt }
                    if (!good(l, n)) throw Fail(Why.VERIFY, l.path)
                    // The picture may have been changed by someone else in the meantime.
                    val now = l.stat() ?: throw Fail(Why.GONE, l.path); if (now.size != old.size || now.time != old.time) throw Fail(Why.CHANGED, l.path)
                    l.fs.time(part.path, old.time); val h = b.put(l)
                    try { l.fs.rename(part.path, l.path) } catch (e: IOException) { b.restore(h); throw e }
                    u.made.add(l); u.note(u.binned, h); made.add(l); saved += old.size - n.size; touched.add(l); touched.add(l.up)
                }
            } finally { try { if (part.stat() != null) part.fs.remove(part.path) } catch (e: IOException) { } }
            filesDone++; moved(sizes[i])
        }
    }
}
