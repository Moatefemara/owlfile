package com.owlfile.app

import com.owlfile.core.*
import java.io.*

/** Reads the whole disk once and lets everything that needs it use that: the rings, the cleaning, the sizes beside folders, and the search. */
object Scan {
    private class Had(val h: Heap, val at: Long)
    private val had = java.util.concurrent.ConcurrentHashMap<String, Had>(); @Volatile private var fresh: kotlin.collections.Set<String> = emptySet()
    private val weights = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** Changes when the sizes beside folders do. */
    @Volatile var stamp = ""; private set
    fun get(top: Loc, k: Task, said: (Long, Long) -> Unit): Heap = get(top, k, 8, said)
    private fun get(top: Loc, k: Task, hands: Int, said: (Long, Long) -> Unit): Heap {
        had[top.key]?.let { if (top.key in fresh && System.currentTimeMillis() - it.at < 120_000) return it.h }
        // A folder inside something that was just measured is already known.
        for ((key, v) in had) if (key in fresh && System.currentTimeMillis() - v.at < 120_000 && top.key.startsWith(key.trimEnd('/') + "/")) within(v.h, top.path)?.let { return it }
        val h = Sizes.scan(top, k::check, hands, said); took(top, h); return h
    }
    private fun took(top: Loc, h: Heap) {
        had[top.key] = Had(h, System.currentTimeMillis()); fresh = fresh + top.key
        if (top.fs === Places.phone) { Sizes.each(h) { if (it.dir) weights[it.path] = it.size }; stamp = System.nanoTime().toString(); if (Places.volumes.any { it.top == top }) { save(top, h); if (top.path == Places.main) note(h) } }
    }
    private fun within(h: Heap, p: String): Heap? { var x = h; while (x.path != p) x = x.kids.firstOrNull { it.dir && (p == it.path || p.startsWith(it.path + "/")) } ?: return null; return x }
    /** What it was the last time, however long ago. */
    fun old(top: Loc): Heap? { had[top.key]?.let { return it.h }; for ((key, v) in had) if (top.key.startsWith(key.trimEnd('/') + "/")) within(v.h, top.path)?.let { return it }; return if (Places.volumes.any { it.top == top }) read(top)?.also { had.putIfAbsent(top.key, Had(it, 0)) } else null }
    fun weight(n: Node): Long? = if (n.dir && n.fs === Places.phone) weights[n.path] else null
    /** Everything that is known now, for a search that can't wait. */
    fun known(f: (Heap) -> Unit) { for ((k, v) in had) if (k.startsWith("file|")) v.h.kids.forEach { Sizes.each(it, f) } }
    /** Something changed there, so what was said of it no longer holds. */
    fun touched(l: Collection<Loc>) { fresh = emptySet(); var any = false; for (x in l) if (x.fs === Places.phone) { var p = x.path; while (p.length > 1) { if (weights.remove(p) != null) any = true; p = up(p) } }; if (any) stamp = System.nanoTime().toString() }
    fun forget() { fresh = emptySet() }

    /** A slow look in the background now and then, so that the answers are at hand when they are asked for. */
    fun quiet() { if (!Places.allowed() || !Jobs.visible) return; val at = App.prefs.getLong("scanned", 0); val now = System.currentTimeMillis(); if (weights.isNotEmpty() || now - at < 3 * 3600_000L && now >= at) return; later({ k -> Thread.currentThread().priority = 1; Places.volumes.filter { it.main }.forEach { v -> val h = Sizes.scan(v.top, { while (busy()) Thread.sleep(250); if (!Jobs.visible) k.stop(); k.check() }, 1); took(v.top, h) } }) }
    /** When the owner last touched the screen. The slow look stands still until they are done. */
    @Volatile var used = 0L
    private fun busy() = Jobs.visible && (android.os.SystemClock.uptimeMillis() - used < 4000 || Jobs.active.isNotEmpty())

    // On the disk
    private val home by lazy { File(App.me.filesDir, "scans").apply { mkdirs() } }
    private fun file(top: Loc) = File(home, sha(top.key).take(20))
    private fun save(top: Loc, h: Heap) { try { val f = file(top); val tmp = File(home, f.name + ".t"); DataOutputStream(BufferedOutputStream(FileOutputStream(tmp), 1 shl 16)).use { o -> o.writeInt(3)
            fun go(x: Heap) { o.writeUTF(x.name); o.writeByte(if (x.dir) 1 else 0); o.writeLong(x.size); o.writeLong(x.time); if (x.dir) { o.writeLong(x.files); val l = x.kids.filter { it.dir || it.size >= 200_000 }; o.writeInt(l.size); l.forEach { go(it) } } }; go(h) }; tmp.renameTo(f); App.prefs.edit().putLong("scanned", System.currentTimeMillis()).apply() } catch (e: Exception) { file(top).delete() } }
    private fun read(top: Loc): Heap? = try { DataInputStream(BufferedInputStream(FileInputStream(file(top)), 1 shl 16)).use { i -> if (i.readInt() != 3) null else { fun go(at: String?): Heap { val n = i.readUTF(); val p = if (at == null) top.path else join(at, n); val d = i.readByte().toInt() == 1; val h = Heap(n, p, d, i.readLong(), i.readLong()); if (d) { h.files = i.readLong(); val c = i.readInt(); val l = ArrayList<Heap>(c); for (k in 0 until c) l.add(go(p)); h.kids = l } else h.files = 1; return h }; go(null) } } } catch (e: Exception) { null }

    // What folders weighed on earlier days
    private fun note(h: Heap) { val day = System.currentTimeMillis() / 86400_000L; val l = notes(); if (l.lastOrNull()?.first == day) File(home, "g$day").delete(); try { File(home, "g$day").bufferedWriter().use { w -> for ((p, s) in Growth.note(h)) if ('\n' !in p) { w.write("$s $p\n") } } } catch (e: IOException) { }
        // Every day of the last week, then one a week, for three months.
        for ((d, f) in l) { val age = day - d; if (age > 95 || age > 8 && d % 7 != 0L) f.delete() } }
    private fun notes(): List<Pair<Long, File>> = home.listFiles().orEmpty().filter { it.name.startsWith("g") }.mapNotNull { f -> f.name.drop(1).toLongOrNull()?.let { it to f } }.sortedBy { it.first }
    /** What grew since about [days] ago, with how many days that really is. Null when nothing was written down that long ago. */
    fun grew(days: Int): Pair<Int, List<Pair<String, Long>>>? { val day = System.currentTimeMillis() / 86400_000L; val l = notes(); val now = l.lastOrNull() ?: return null; val was = l.filter { it.first < now.first }.minByOrNull { Math.abs(day - it.first - days) } ?: return null; fun m(f: File) = try { f.readLines().associate { it.substringAfter(' ') to it.substringBefore(' ').toLong() } } catch (e: Exception) { emptyMap() }
        return (day - was.first).toInt() to Growth.changes(m(was.second), m(now.second)).filter { "/${Bin.NAME}" !in it.first && "/${VaultFs.NAME}" !in it.first } }
    val days get() = notes().size
}
