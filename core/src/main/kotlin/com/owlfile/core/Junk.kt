package com.owlfile.core

/** One kind of thing that may not be needed any more. [sure] ones are chosen from the start; the rest wait for the owner's eye. */
class Waste(val kind: Kind, val items: List<Heap>) {
    enum class Kind { LEFTOVERS, HAD_APPS, NEW_APPS, UNPACKED, STATUSES, BACKUPS, SENT, VOICE, GONE_APPS, SHOTS, OLD_DOWNLOADS, EMPTY }
    val size = items.sumOf { it.size }
    val sure get() = kind == Kind.LEFTOVERS || kind == Kind.HAD_APPS || kind == Kind.STATUSES || kind == Kind.EMPTY
}

/** Looks through a disk that was just measured for what is probably not needed. It only points; it never touches anything. */
object Junk {
    private const val DAY = 86400_000L
    private val halves = setOf("crdownload", "part", "partial", "opdownload", "download", "tmp", "temp", "!ut", "aria2", "dltemp")
    private val litter = setOf("thumbs.db", ".ds_store", "desktop.ini", "ehthumbs.db", ".picasa.ini")
    private val chats = Regex("(?i).*/(WhatsApp|WhatsApp Business|GBWhatsApp|Telegram|Telegram (Images|Video|Documents|Audio))(/.*)?")
    private val pack = Regex("[a-z][a-z0-9_]*(\\.[a-zA-Z0-9_]+)+")

    /**
     * [had] tells about an install file: 1 when that app is installed in the same version or a newer one, 0 when it isn't, -1 when the file can't be read.
     * [here] tells whether an app is installed.
     */
    fun find(top: Heap, now: Long, had: (Heap) -> Int, here: (String) -> Boolean, keep: Set<String> = emptySet(), check: () -> Unit = {}): List<Waste> {
        val m = java.util.EnumMap<Waste.Kind, ArrayList<Heap>>(Waste.Kind::class.java); fun put(k: Waste.Kind, h: Heap) { m.getOrPut(k) { ArrayList() }.add(h) }
        val taken = HashSet<String>()
        fun old(h: Heap, days: Int) = h.time in 1 until now - days * DAY
        fun walk(d: Heap, inChat: Boolean) {
            check(); val low = d.path.lowercase(); val folders = if (d.kids.any { it.dir }) d.kids.filter { it.dir }.associateBy { it.name.lowercase() } else emptyMap()
            for (h in d.kids) {
                val n = h.name.lowercase()
                if (n == Bin.NAME.lowercase() || n == VaultFs.NAME.lowercase() || h.name.startsWith(Transfer.PART) || h.path in keep) continue
                if (h.dir) {
                    if (h.path == join(top.path, "Android")) { h.kids.firstOrNull { it.name == "media" }?.let { md -> for (a in md.kids) if (a.dir && a.size > 0 && pack.matches(a.name) && !here(a.name)) { put(Waste.Kind.GONE_APPS, a); taken.add(a.path) } else if (a.dir) walk(a, false) }; continue }
                    if ((n == ".thumbnails" || n == ".thumbs") && h.files > 0) { for (x in flat(h)) if (!x.name.startsWith(".")) put(Waste.Kind.LEFTOVERS, x); continue }
                    if (n == ".statuses") { flat(h).forEach { if (it.name != ".nomedia") put(Waste.Kind.STATUSES, it) }; continue }
                    walk(h, inChat || chats.matches(h.path)); continue
                }
                val chat = inChat; val e = h.ext
                when {
                    n in litter || n.startsWith("~$") -> if (old(h, 1)) put(Waste.Kind.LEFTOVERS, h)
                    n.startsWith(".trashed-") || n.startsWith(".pending-") -> if (old(h, 7)) put(Waste.Kind.LEFTOVERS, h)
                    e in halves && old(h, 3) -> put(Waste.Kind.LEFTOVERS, h)
                    e == "apk" || e == "apks" || e == "xapk" || e == "apkm" -> when (had(h)) { 1 -> put(Waste.Kind.HAD_APPS, h); else -> if (old(h, 14)) put(Waste.Kind.NEW_APPS, h) }
                    chat && low.endsWith("/databases") && n.startsWith("msgstore-") -> put(Waste.Kind.BACKUPS, h)
                    chat && (low.endsWith("/sent") || "/sent/" in low) && n != ".nomedia" -> put(Waste.Kind.SENT, h)
                    chat && "voice notes" in low && n != ".nomedia" && old(h, 60) -> put(Waste.Kind.VOICE, h)
                    Type.of(e) == Type.ARCHIVE && !chat && folders[splitName(n).first]?.let { it.files > 0 && it.size >= h.size / 2 } == true -> put(Waste.Kind.UNPACKED, h)
                    (low.endsWith("/screenshots") || "screenshot" in n && Type.of(e) == Type.IMAGE) && old(h, 30) && Type.of(e) == Type.IMAGE -> put(Waste.Kind.SHOTS, h)
                    (low == join(top.path, "Download").lowercase() || low.startsWith(join(top.path, "Download").lowercase() + "/")) && old(h, 90) -> put(Waste.Kind.OLD_DOWNLOADS, h)
                }
            }
        }
        walk(top, false)
        // The newest copy of the chats always stays.
        m[Waste.Kind.BACKUPS]?.let { l -> l.groupBy { up(it.path) }.values.forEach { g -> l.remove(g.maxBy { it.name + it.time }) } }
        val std = setOf("Alarms", "Audiobooks", "Documents", "Download", "DCIM", "DCIM/Camera", "Movies", "Music", "Notifications", "Pictures", "Podcasts", "Recordings", "Ringtones", "Android").map { join(top.path, it) }.toSet()
        for (h in Sizes.hollow(top)) if (h.path !in std && "/." !in h.path && "/Android/" !in h.path && !chats.matches(h.path) && taken.none { h.path.startsWith("$it/") }) put(Waste.Kind.EMPTY, h)
        return Waste.Kind.entries.mapNotNull { k -> m[k]?.takeIf { it.isNotEmpty() }?.let { l -> Waste(k, l.sortedByDescending { it.size }) } }
    }
    private fun flat(h: Heap): List<Heap> { val l = ArrayList<Heap>(); Sizes.each(h) { if (!it.dir) l.add(it) }; return l }
}

/** Pictures that look alike: the same moment taken twice, or one picture saved in another size. */
object Alike {
    class Shot(val h: Heap, val print: Long, val sharp: Float, val taken: Long)
    /** Sixty four bits that say where a small grey picture, nine by eight, gets darker from left to right. */
    fun print(g: IntArray): Long { var b = 0L; for (y in 0 until 8) for (x in 0 until 8) { b = b shl 1; if (g[y * 9 + x] > g[y * 9 + x + 1]) b = b or 1 }; return b }
    /** How much neighbouring points differ, which falls when a picture is out of focus. */
    fun sharp(g: IntArray, w: Int, h: Int): Float { var s = 0.0; var m = 0.0; var n = 0; for (y in 1 until h - 1) for (x in 1 until w - 1) { val i = y * w + x; val v = (4 * g[i] - g[i - 1] - g[i + 1] - g[i - w] - g[i + w]).toDouble(); s += v * v; m += v; n++ }; return if (n == 0) 0f else (s / n - (m / n) * (m / n)).toFloat() }
    /** Groups with the best one first. Neighbours in time may differ more than strangers. */
    fun groups(l: List<Shot>, near: Long = 90_000): List<List<Shot>> {
        val s = l.sortedBy { it.taken }; val p = IntArray(s.size) { it }; fun root(i: Int): Int { var k = i; while (p[k] != k) { p[k] = p[p[k]]; k = p[k] }; return k }
        fun flat(x: Long) = java.lang.Long.bitCount(x).let { it < 6 || it > 58 }
        for (i in s.indices) { var j = i + 1; while (j < s.size && s[j].taken - s[i].taken <= near && j - i < 40) { if (!flat(s[i].print) && java.lang.Long.bitCount(s[i].print xor s[j].print) <= 9) p[root(j)] = root(i); j++ } }
        // The same picture far apart in time has to match almost exactly.
        s.indices.filter { !flat(s[it].print) }.groupBy { s[it].print }.values.forEach { g -> g.drop(1).forEach { p[root(it)] = root(g[0]) } }
        return s.indices.groupBy { root(it) }.values.filter { it.size > 1 }.map { g -> g.map { s[it] }.sortedWith(compareByDescending<Shot> { it.sharp * Math.sqrt(it.h.size.toDouble().coerceAtLeast(1.0)) }) }.sortedByDescending { it.drop(1).sumOf { x -> x.h.size } }
    }
}

/** What grew since an earlier day, from the sizes of folders that were written down then. */
object Growth {
    fun note(top: Heap, deep: Int = 3): Map<String, Long> { val m = LinkedHashMap<String, Long>(); fun go(h: Heap, d: Int) { if (!h.dir || h.size < 1_000_000) return; m[h.path] = h.size; if (d > 0) h.kids.forEach { go(it, d - 1) } }; go(top, deep); return m }
    /** The deepest folders that explain a change, largest first. */
    fun changes(old: Map<String, Long>, now: Map<String, Long>, least: Long = 20_000_000): List<Pair<String, Long>> {
        val d = (old.keys + now.keys).associateWith { (now[it] ?: 0) - (old[it] ?: 0) }.filter { Math.abs(it.value) >= least }
        return d.filter { (p, v) -> d.none { (q, w) -> q != p && q.startsWith("$p/") && w * v > 0 && Math.abs(w) >= Math.abs(v) * .7 } && p in now.keys + old.keys }.toList().sortedByDescending { Math.abs(it.second) }.let { l -> val out = ArrayList<Pair<String, Long>>(); for (x in l) if (out.none { x.first.startsWith(it.first + "/") || it.first.startsWith(x.first + "/") }) out.add(x); out }
    }
}

/** Two folders side by side: what only one of them has, and what differs. */
object Versus {
    class Row(val path: String, val a: Node?, val b: Node?) { val same get() = a != null && b != null }
    fun look(a: Loc, b: Loc, check: () -> Unit, at: (Int) -> Unit = {}): List<Row> {
        val out = ArrayList<Row>(); var n = 0
        fun skip(x: Node) = x.name == Bin.NAME || x.name == VaultFs.NAME || x.name.startsWith(Transfer.PART)
        fun go(p: String, x: Loc, y: Loc) {
            check(); val l = x.fs.list(x.path).filter { !skip(it) }.associateBy { it.name }; val r = y.fs.list(y.path).filter { !skip(it) }.associateBy { it.name }
            for (k in (l.keys + r.keys).toSortedSet(Natural)) { val s = l[k]; val t = r[k]; n++; if (n % 50 == 0) at(n); val q = if (p.isEmpty()) k else "$p/$k"
                if (s != null && t != null && s.dir && t.dir) go(q, s.loc, t.loc)
                else if (s == null || t == null || s.dir != t.dir || s.size != t.size || Math.abs(s.time - t.time) > 2000 && s.size == t.size && s.fs.keepsTime && t.fs.keepsTime && !twin(s, t, check)) out.add(Row(q, s, t)) }
        }
        go("", a, b); return out
    }
    private fun twin(a: Node, b: Node, check: () -> Unit): Boolean = if (a.size > 64L shl 20) false else hash(a.fs, a.path, "SHA-256", check) == hash(b.fs, b.path, "SHA-256", check)
}
