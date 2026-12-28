package com.owlfile.core

import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.random.Random
import kotlin.test.*

class Killed : Error("killed")

/** A disk that fails at a chosen moment: an error, no space left, or the whole app dying on the spot. */
class Shaky(id: String, roots: () -> List<String>, val fuse: Fuse) : LocalFs(id, roots) {
    class Fuse { var left = Int.MAX_VALUE; var kind = 0; var dead = false; var hits = 0
        fun step() { if (dead) throw Killed(); if (--left == 0) { hits++; when (kind) { 0 -> { dead = true; throw Killed() }; 1 -> throw IOException("write failed: ENOSPC (No space left on device)"); 2 -> throw IOException("read failed: EIO (I/O error)"); else -> throw IOException("ENODEV (No such device)") } } } }
    override fun list(path: String): List<Node> { fuse.step(); return super.list(path).shuffled(Random(path.hashCode())) }
    override fun stat(path: String): Node? { if (fuse.dead) throw Killed(); return super.stat(path) }
    override fun read(path: String, from: Long): InputStream { fuse.step(); val i = super.read(path, from); return object : InputStream() { override fun read() = i.read(); override fun read(b: ByteArray, o: Int, n: Int): Int { fuse.step(); return i.read(b, o, minOf(n, 700)) }; override fun close() = i.close() } }
    override fun write(path: String, append: Boolean, size: Long): Out { fuse.step(); val o = super.write(path, append, size); return object : Out() {
        override fun write(b: ByteArray, off: Int, len: Int) { if (fuse.left == 1 && len > 1) o.write(b, off, len / 2); fuse.step(); o.write(b, off, len) }
        override fun sync() {
            // What the disk could not take is lost, and only this call says so.
            try { fuse.step() } catch (e: IOException) { java.io.RandomAccessFile(path, "rw").use { f -> val n = f.length(); if (n > 1) { f.seek(n / 2); f.write(ByteArray((n - n / 2).toInt())) } }; throw e }
            o.sync()
        }; override fun close() { o.close(); if (fuse.dead) throw Killed() } } }
    override fun mkdir(path: String) { fuse.step(); super.mkdir(path) }
    override fun rename(from: String, to: String) { fuse.step(); super.rename(from, to); if (fuse.dead) throw Killed() }
    override fun remove(path: String) { fuse.step(); super.remove(path) }
    override fun largest(path: String) = -1L
}

/** Whatever happens and whenever, every file that existed before still exists afterwards, whole, somewhere the person can find it. */
class Chaos {
    private val base = File(System.getProperty("java.io.tmpdir"), "owl-chaos-" + System.nanoTime()).apply { mkdirs() }
    @AfterTest fun clean() { base.deleteRecursively() }

    private fun fill(d: File, r: Random, depth: Int, tag: String) {
        d.mkdirs()
        repeat(r.nextInt(1, 5)) { i -> val n = listOf("a", "ملف", "صورة 1.jpg", "b.txt", "c", "تقرير.pdf")[r.nextInt(6)] + if (r.nextBoolean()) "" else "$i"; File(d, n).let { if (!it.exists()) it.writeText("$tag ${it.path} ${r.nextInt()} ".repeat(r.nextInt(0, 120))) } }
        if (depth > 0) repeat(r.nextInt(0, 3)) { val n = "فولدر" + r.nextInt(3); File(d, n).let { if (!it.exists()) fill(it, r, depth - 1, tag) } }
    }
    private fun contents(vararg f: File): Map<String, Int> = f.flatMap { it.walk().toList() }.filter { it.isFile && it.name != "from.json" && it.name != ".nomedia" && !it.name.endsWith(".part") }.groupingBy { it.readText() }.eachCount()
    private fun missing(before: Map<String, Int>, after: Map<String, Int>) = before.filter { (k, v) -> (after[k] ?: 0) < v }.keys.map { it.take(80) }

    @Test fun nothingIsEverLost() {
        var kills = 0; var fails = 0; val rounds = 1500
        repeat(rounds) { round ->
            val r = Random(round * 7919L); val a = File(base, "$round/one"); val b = File(base, "$round/two")
            fill(File(a, "src"), r, 2, "S"); fill(File(b, "dst"), r, 1, "D"); File(b, "dst").mkdirs()
            val same = r.nextInt(3) == 0
            if (same) fill(File(a, "dst"), r, 1, "D")
            val fuse = Shaky.Fuse(); val fs = Shaky("t", { listOf(a.path, b.path) }, fuse)
            val bin = { l: Loc -> fs.binRoot(l.path)?.let { Bin(fs, it) } }
            val before = contents(a, b); val move = r.nextInt(4) != 0
            val to = Loc(fs, if (same) "${a.path}/dst" else "${b.path}/dst")
            val src = File(a, "src").listFiles()!!.sortedBy { it.name }.map { Loc(fs, it.path) }
            // Half of the time the destination already has things with the same names.
            val ask = object : Asker {
                override fun clash(from: Node, to: Node) = Answer.entries[r.nextInt(4)]
                var tries = 0
                override fun trouble(f: Fail, name: String, canSkip: Boolean) = if (++tries > 6) Remedy.STOP else listOf(Remedy.RETRY, if (canSkip) Remedy.SKIP else Remedy.STOP, Remedy.STOP)[r.nextInt(3)]
            }
            val home = File(base, "$round/jobs"); val j = Journal(home)
            fuse.left = r.nextInt(1, 160); fuse.kind = r.nextInt(4)
            var t = Transfer(src, to, move, j, bin, verify = r.nextBoolean()); t.asker = ask; t.run()
            var guard = 0
            while (fuse.dead || (t.phase == Phase.FAILED && j.all().isNotEmpty())) {
                if (fuse.dead) kills++ else fails++
                assertTrue(missing(before, contents(a, b)).isEmpty(), "round $round lost at the cut: ${missing(before, contents(a, b))}")
                if (++guard > 30) break
                fuse.dead = false; fuse.left = if (guard > 4) Int.MAX_VALUE else r.nextInt(1, 200)
                val s = j.all().singleOrNull() ?: break
                t = Transfer(s.from.map { Loc(fs, it.substringAfter('|')) }, Loc(fs, s.to.substringAfter('|')), s.move, j, bin, saved = s); t.asker = ask; t.run()
            }
            fuse.left = Int.MAX_VALUE
            val after = contents(a, b)
            assertTrue(missing(before, after).isEmpty(), "round $round lost: ${missing(before, after)}")
            if (t.phase == Phase.DONE && t.left.isEmpty() && t.skipped == 0L) {
                assertEquals(emptyList(), base.resolve("$round").walk().filter { it.name.endsWith(".part") || it.name.startsWith(".owl-old") }.map { it.path }.toList(), "round $round leftovers")
                if (!move) for (k in contents(File(a, "src")).keys) assertTrue((after[k] ?: 0) >= 2, "round $round copy is not there")
                if (move) assertEquals(0, File(a, "src").walk().count { it.isFile }, "round $round source is not empty after a move")
                assertTrue(j.all().isEmpty())
                // And back again.
                if (guard == 0) t.undo?.let { u -> val back = TakeBack(u, bin); back.asker = ask; back.run(); if (back.left.isEmpty() && back.phase == Phase.DONE) { assertTrue(missing(before, contents(a, b)).isEmpty(), "round $round lost on undo"); if (move) assertEquals(contents(a, b), before, "round $round undo differs") } }
            }
            File(base, "$round").deleteRecursively()
        }
        println("chaos: $rounds rounds, $kills sudden deaths, $fails other failures, nothing lost")
        assertTrue(kills > 200 && fails > 50)
    }
}
