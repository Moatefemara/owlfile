package com.owlfile.core

import java.io.*
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipInputStream

/** What is being looked for. Empty parts don't narrow anything. */
class Query(val text: String = "", val types: Set<Type> = emptySet(), val min: Long = 0, val max: Long = Long.MAX_VALUE, val after: Long = 0, val before: Long = Long.MAX_VALUE, val contents: Boolean = false, val hidden: Boolean = false, val folders: Boolean = true) {
    private val words = fold(text).split(' ', '\u00a0').filter { it.isNotEmpty() }
    private val masks = words.map { w -> if ('*' in w || '?' in w) Regex(w.map { when (it) { '*' -> ".*"; '?' -> "."; else -> Regex.escape(it.toString()) } }.joinToString("")) else null }
    val narrow get() = types.isNotEmpty() || min > 0 || max != Long.MAX_VALUE || after > 0 || before != Long.MAX_VALUE
    val empty get() = words.isEmpty() && !narrow
    fun named(name: String): Boolean { if (words.isEmpty()) return true; val f = fold(name); return words.indices.all { i -> masks[i]?.matches(f) ?: (words[i] in f) } }
    fun suits(n: Node): Boolean = (hidden || !n.hidden) && (if (n.dir) folders && !narrow else (types.isEmpty() || Type.of(n) in types) && n.size in min..max) && n.time in after..before
    fun inside(n: Node, tick: () -> Unit): Boolean = words.isNotEmpty() && !n.dir && try { Contents.find(n, words, tick) } catch (e: IOException) { if ((e as? Fail)?.why == Why.CANCELLED) throw e; false }
}

object Finder {
    /** Walks a place and hands over what suits, as it is found. */
    fun walk(top: Loc, q: Query, check: () -> Unit, at: (String) -> Unit = {}, found: (Node) -> Unit) {
        if (top.fs.local && top.fs is LocalFs) return wide(top, q, check, found)
        val todo = ArrayDeque<String>(); todo.add(top.path)
        while (todo.isNotEmpty()) {
            check(); val p = todo.removeFirst(); at(p)
            val l = try { top.fs.list(p) } catch (e: IOException) { if ((e as? Fail)?.why == Why.CANCELLED || e.why() == Why.OFFLINE) throw e; continue }
            for (n in l) {
                if (n.name == Bin.NAME || n.name == VaultFs.NAME || n.name.startsWith(Transfer.PART)) continue
                if (n.dir && !n.link && (q.hidden || !n.hidden)) todo.add(n.path)
                if (q.suits(n) && (q.named(n.name) || q.contents && q.inside(n, check))) found(n)
            }
        }
    }
    private fun IOException.why() = (this as? Fail)?.why
    /** On the phone's own disks several folders are read at once. */
    private fun wide(top: Loc, q: Query, check: () -> Unit, found: (Node) -> Unit) {
        val todo = java.util.concurrent.LinkedBlockingQueue<String>(); val open = java.util.concurrent.atomic.AtomicInteger(1); todo.add(top.path); val bad = java.util.concurrent.atomic.AtomicReference<Throwable>(); val fs = top.fs as LocalFs
        val hand = Runnable {
            try { while (open.get() > 0 && bad.get() == null) {
                val p = todo.poll(20, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                try {
                    check(); val l = try { fs.names(p) } catch (e: IOException) { emptyArray() }
                    for (nm in l) {
                        if (nm == Bin.NAME || nm == VaultFs.NAME || nm.startsWith(Transfer.PART)) continue
                        val n = try { fs.look(join(p, nm)) } catch (e: IOException) { null } ?: continue
                        if (n.dir && !n.link && (q.hidden || !n.hidden)) { open.incrementAndGet(); todo.add(n.path) }
                        if (q.suits(n) && (q.named(n.name) || q.contents && q.inside(n, check))) synchronized(todo) { found(n) }
                    }
                } finally { open.decrementAndGet() }
            } } catch (e: Throwable) { bad.compareAndSet(null, e) }
        }
        val l = (1..5).map { Thread(hand, "owl-find").apply { isDaemon = true; start() } }; hand.run(); l.forEach { t -> while (t.isAlive) try { t.join() } catch (e: InterruptedException) { bad.compareAndSet(null, Fail(Why.CANCELLED)) } }
        bad.get()?.let { throw it }
    }
}

/** Text of any age: with or without a mark at the start, in the alphabets that Arabic files come in. */
object Texts {
    class Read(val text: String, val charset: Charset, val mark: Boolean, val crlf: Boolean)
    fun charsetOf(b: ByteArray, n: Int = b.size): Pair<Charset, Int> {
        fun at(vararg x: Int) = n >= x.size && x.indices.all { b[it] == x[it].toByte() }
        if (at(0xEF, 0xBB, 0xBF)) return Charsets.UTF_8 to 3
        if (at(0xFF, 0xFE)) return Charsets.UTF_16LE to 2
        if (at(0xFE, 0xFF)) return Charsets.UTF_16BE to 2
        val m = minOf(n, 65536); var end = m
        // The piece may stop in the middle of a letter.
        if (m < n || true) { var k = 0; while (k < 4 && end > 0 && b[end - 1].toInt() and 0xC0 == 0x80) { end--; k++ }; if (end > 0 && b[end - 1].toInt() and 0xC0 == 0xC0) end-- else end = m }
        for (e in intArrayOf(m, end)) try { Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b, 0, e)); if (e == n || n >= 65536 || e == m) return Charsets.UTF_8 to 0 } catch (x: java.nio.charset.CharacterCodingException) { }
        var zero = 0; for (i in 0 until minOf(m, 2000)) if (b[i] == 0.toByte()) zero += if (i % 2 == 1) 1 else -1
        if (zero > minOf(m, 2000) / 5) return Charsets.UTF_16LE to 0
        if (zero < -minOf(m, 2000) / 5) return Charsets.UTF_16BE to 0
        return try { charset("windows-1256") } catch (e: Exception) { Charsets.ISO_8859_1 } to 0
    }
    fun read(b: ByteArray): Read { val (c, skip) = charsetOf(b); val s = String(b, skip, b.size - skip, c); return Read(s.replace("\r\n", "\n"), c, skip > 0, "\r\n" in s) }
    fun write(r: Read, text: String): ByteArray {
        val s = if (r.crlf) text.replace("\n", "\r\n") else text
        // A letter that the old alphabet doesn't have would turn into a question mark, so such a file becomes UTF-8.
        val c = if (r.charset.newEncoder().canEncode(s)) r.charset else Charsets.UTF_8
        val mark = if (!r.mark) ByteArray(0) else when (c) { Charsets.UTF_16LE -> byteArrayOf(-1, -2); Charsets.UTF_16BE -> byteArrayOf(-2, -1); Charsets.UTF_8 -> byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()); else -> ByteArray(0) }
        return mark + s.toByteArray(c)
    }
    fun looksLikeText(b: ByteArray, n: Int): Boolean { if (n == 0) return true; val (c, _) = charsetOf(b, n); if (c == Charsets.UTF_16LE || c == Charsets.UTF_16BE) return true; var odd = 0; for (i in 0 until n) { val x = b[i].toInt(); if (x == 0) return false; if (x in 1..8 || x in 14..26) odd++ }; return odd * 50 < n }
}

/** Words inside files: plain text, and what Office and OpenDocument keep in their packages. */
object Contents {
    private val office = mapOf("docx" to Regex("word/(document|header\\d*|footer\\d*|footnotes)\\.xml"), "xlsx" to Regex("xl/(sharedStrings|worksheets/sheet\\d+)\\.xml"), "pptx" to Regex("ppt/slides/slide\\d+\\.xml"), "odt" to Regex("content\\.xml"), "ods" to Regex("content\\.xml"), "odp" to Regex("content\\.xml"), "xlsm" to Regex("xl/(sharedStrings|worksheets/sheet\\d+)\\.xml"), "docm" to Regex("word/document\\.xml"))
    fun find(n: Node, words: List<String>, tick: () -> Unit): Boolean {
        val left = words.map { it.replace("*", "") }.filter { it.isNotEmpty() }.toMutableSet(); if (left.isEmpty()) return false
        val longest = left.maxOf { it.length }
        fun chars(r: Reader, tags: Boolean) {
            val c = CharArray(32768); var tail = ""; var skip = false
            while (left.isNotEmpty()) {
                tick(); val k = r.read(c); if (k < 0) break
                val s = if (!tags) String(c, 0, k) else { val b = StringBuilder(); for (i in 0 until k) when { c[i] == '<' -> skip = true; c[i] == '>' -> skip = false; !skip -> b.append(c[i]) }; b.toString() }
                val f = tail + fold(s); left.removeAll { it in f }; tail = f.takeLast(longest)
            }
        }
        val z = office[n.ext]
        if (z != null) { if (n.size > 200L shl 20) return false; ZipInputStream(n.fs.read(n.path).buffered(65536)).use { i -> while (left.isNotEmpty()) { val e = i.nextEntry ?: break; if (z.matches(e.name)) chars(InputStreamReader(i, Charsets.UTF_8), true) } }; return left.isEmpty() }
        val t = Type.of(n); if (t != Type.TEXT && t != Type.CODE && t != Type.OTHER && n.ext != "csv" && n.ext != "dxf" && n.ext != "svg" || n.size > 100L shl 20) return false
        n.fs.read(n.path).buffered(65536).use { i ->
            i.mark(65536); val h = ByteArray(8192); val k = i.read(h); if (k <= 0 || !Texts.looksLikeText(h, k)) return false; i.reset()
            val (cs, sk) = Texts.charsetOf(h, k); i.skip(sk.toLong()); chars(InputStreamReader(i, cs), false)
        }
        return left.isEmpty()
    }
}

/** How much every folder holds, for the picture of the storage. */
class Heap(val name: String, val path: String, val dir: Boolean, var size: Long, val time: Long) { var files = 0L; var kids: List<Heap> = emptyList(); val ext get() = if (dir) "" else extOf(name) }
object Sizes {
    fun scan(top: Loc, check: () -> Unit, hands: Int = 8, at: (Long, Long) -> Unit = { _, _ -> }): Heap {
        val files = java.util.concurrent.atomic.AtomicLong(); val bytes = java.util.concurrent.atomic.AtomicLong(); val pool = java.util.concurrent.ForkJoinPool(hands)
        class Task(val h: Heap) : java.util.concurrent.RecursiveAction() {
            override fun compute() {
                check(); val l = try { top.fs.list(h.path) } catch (e: IOException) { emptyList() }
                val k = l.map { n -> Heap(n.name, n.path, n.dir && !n.link, if (n.dir) 0 else n.size, n.time).also { if (!n.dir) it.files = 1 } }
                for (x in k) if (!x.dir) { files.incrementAndGet(); bytes.addAndGet(x.size) }
                at(files.get(), bytes.get())
                invokeAll(k.filter { it.dir }.map { Task(it) })
                h.size = k.sumOf { it.size }; h.files = k.sumOf { it.files }; h.kids = k.sortedByDescending { it.size }
            }
        }
        val h = Heap(top.name.ifEmpty { "/" }, top.path, true, 0, 0)
        try { pool.invoke(Task(h)) } catch (e: Exception) { throw generateSequence<Throwable>(e) { it.cause }.firstOrNull { it is Fail } ?: e } finally { pool.shutdownNow() }
        return h
    }
    fun each(h: Heap, f: (Heap) -> Unit) { f(h); h.kids.forEach { each(it, f) } }
    fun largest(h: Heap, n: Int = 100): List<Heap> { val q = java.util.PriorityQueue<Heap>(n + 1, compareBy { it.size }); each(h) { if (!it.dir) { q.add(it); if (q.size > n) q.poll() } }; return q.sortedByDescending { it.size } }
    fun hollow(h: Heap): List<Heap> { val l = ArrayList<Heap>(); fun go(x: Heap): Boolean { val e = x.dir && x.kids.map { go(it) }.all { it }; if (e && x !== h) l.add(x); return e }; go(h); val s = l.map { it.path }.toSet(); return l.filter { up(it.path) !in s } }
}

object Twins {
    /** Groups of files that are the same byte for byte. Size first, then both ends, then all of it. */
    fun find(l: List<Heap>, fs: Fs, check: () -> Unit, at: (Int, Int) -> Unit = { _, _ -> }): List<List<Heap>> {
        val bySize = l.filter { it.size > 0 }.groupBy { it.size }.values.filter { it.size > 1 }; val all = bySize.sumOf { it.size }; var done = 0; val out = ArrayList<List<Heap>>()
        for (g in bySize.sortedByDescending { it[0].size }) {
            check(); val a = g.groupBy { try { ends(fs, it) } catch (e: IOException) { null } }.filter { it.key != null && it.value.size > 1 }.values
            for (h in a) if (h[0].size <= 131072) out.add(h) else out.addAll(h.groupBy { try { hash(fs, it.path, "SHA-256", check) } catch (e: IOException) { if ((e as? Fail)?.why == Why.CANCELLED) throw e; null } }.filter { it.key != null && it.value.size > 1 }.values)
            done += g.size; at(done, all)
        }
        return out.sortedByDescending { it[0].size * (it.size - 1) }
    }
    private fun ends(fs: Fs, h: Heap): String {
        val d = java.security.MessageDigest.getInstance("SHA-256")
        fun part(from: Long) { fs.read(h.path, from).use { i -> val b = ByteArray(65536); var n = 0; while (n < b.size) { val r = i.read(b, n, b.size - n); if (r < 0) break; n += r }; d.update(b, 0, n) } }
        part(0); if (h.size > 65536) part(maxOf(65536, h.size - 65536))
        return hex(d.digest())
    }
}
fun hash(fs: Fs, path: String, kind: String, check: () -> Unit = {}, at: (Long) -> Unit = {}): String = fs.read(path).use { i -> val d = java.security.MessageDigest.getInstance(kind); val b = ByteArray(1 shl 18); var n = 0L; while (true) { check(); val r = i.read(b); if (r < 0) break; d.update(b, 0, r); n += r; at(n) }; hex(d.digest()) }

/** New names for many files at once. */
class NameRule(val find: String = "", val swap: String = "", val before: String = "", val after: String = "", val pattern: String = "", val start: Int = 1, val digits: Int = 1, val case: Int = 0, val ext: String? = null) {
    fun of(n: Node, i: Int): String {
        var (b, e) = if (n.dir) n.name to "" else splitName(n.name)
        if (pattern.isNotEmpty()) {
            val c = java.util.Calendar.getInstance().apply { timeInMillis = n.time }; fun two(v: Int) = v.toString().padStart(2, '0')
            val num = (start + i).toString().padStart(digits, '0')
            b = pattern.replace("{name}", b).replace("{n}", num).replace("{date}", "${c.get(java.util.Calendar.YEAR)}-${two(c.get(java.util.Calendar.MONTH) + 1)}-${two(c.get(java.util.Calendar.DAY_OF_MONTH))}").replace("{time}", "${two(c.get(java.util.Calendar.HOUR_OF_DAY))}.${two(c.get(java.util.Calendar.MINUTE))}")
            if ("{n}" !in pattern && "{name}" !in pattern) b += " $num"
        }
        if (find.isNotEmpty()) b = b.replace(find, swap, ignoreCase = true)
        b = before + b + after
        when (case) { 1 -> b = b.lowercase(); 2 -> b = b.uppercase(); 3 -> b = b.split(' ').joinToString(" ") { it.replaceFirstChar { c -> c.uppercaseChar() } } }
        if (ext != null && !n.dir) e = if (ext.isEmpty()) "" else "." + ext.trimStart('.')
        return b.trim() + e
    }
    /** Old and new, with those that can't be used marked by null. */
    fun plan(l: List<Node>, there: Set<String>): List<Pair<Node, String?>> {
        val mine = l.map { it.name.lowercase() }.toSet(); val used = HashSet<String>()
        return l.mapIndexed { i, n -> val x = of(n, i); val k = x.lowercase(); n to if (x.isEmpty() || !n.fs.fits(x) || !used.add(k) || (k in there && k !in mine)) null else x }
    }
}

class RenameAll(private val l: List<Pair<Loc, String>>) : Job() {
    override fun work() {
        filesAll = l.size.toLong(); enter(Phase.WORKING); val u = Undo(); undo = u
        val go = l.filter { it.first.name != it.second }; val from = go.map { it.first.path.lowercase() }.toSet()
        // When one file wants the name that another is about to give up, that one steps aside first.
        val aside = ArrayList<Triple<Loc, Loc, Loc>>()
        for ((a, n) in go) { check(); name = a.name; val b = a.up.child(n)
            attempt(a.path) {
                if (b.path.lowercase() in from && b.path.lowercase() != a.path.lowercase()) { val m = a.up.child(Transfer.PART + newId()); a.fs.rename(a.path, m.path); aside.add(Triple(a, m, b)) }
                else { a.fs.rename(a.path, b.path); u.note(u.moves, a to b); made.add(b) }
            }
            touched.add(a); touched.add(b); touched.add(a.up); filesDone++ }
        for ((a, m, b) in aside) try { m.fs.rename(m.path, b.path); u.note(u.moves, a to b); made.add(b) } catch (e: IOException) { val x = explain(e, b.path); val back = a.up.child(freeName(a.name) { a.fs.stat(a.up.child(it).path) != null }); m.fs.rename(m.path, back.path); left.add(a.path to x) }
    }
}

/** Sorts what lies loose in a folder into folders of its own. */
object Tidy {
    fun plan(l: List<Node>, by: (Node) -> String?): Map<String, List<Node>> = l.filter { !it.dir && !it.hidden }.mapNotNull { n -> by(n)?.let { it to n } }.groupBy({ it.first }, { it.second })
}
class MoveInto(private val home: Loc, private val plan: Map<String, List<Loc>>) : Job() {
    override fun work() {
        filesAll = plan.values.sumOf { it.size }.toLong(); enter(Phase.WORKING); val u = Undo(); undo = u; touched.add(home)
        for ((d, l) in plan) { check(); val t = home.child(d); val s = t.stat()
            if (s == null) { t.fs.mkdir(t.path); u.note(u.dirsMade, t); made.add(t) } else if (!s.dir) throw Fail(Why.EXISTS, t.path)
            for (a in l) { check(); name = a.name; attempt(a.path) { val b = t.child(freeName(a.name) { t.fs.stat(t.child(it).path) != null }); a.fs.rename(a.path, b.path); u.note(u.moves, a to b); touched.add(a); touched.add(b) }; filesDone++ }
            touched.add(t) }
    }
}
