package com.owlfile.app

import android.util.LruCache
import com.owlfile.core.*
import java.io.*

/** What folders held when they were last looked at. They are shown at once from here, and looked at again behind that. */
object Lists {
    private class Had(val raw: List<Node>) { @Volatile var how = ""; @Volatile var sorted: List<Node> = emptyList() }
    private val mem = object : LruCache<String, Had>(90_000) { override fun sizeOf(k: String, v: Had) = v.raw.size + 20 }
    private val home by lazy { File(App.me.cacheDir, "lists").apply { mkdirs() } }
    private fun able(l: Loc) = l.fs === Places.phone || l.fs.id.startsWith("net:") || l.fs.id.startsWith("saf:")
    private fun mine(l: Loc, h: Had) = h.raw.isEmpty() || h.raw[0].fs === l.fs

    /** Already in the order that is asked for. Only when it is at hand, so any thread may ask. */
    fun ready(l: Loc, how: String): List<Node>? = if (!able(l)) null else mem[l.key]?.takeIf { it.how == how && mine(l, it) }?.sorted
    fun raw(l: Loc): List<Node>? = if (!able(l)) null else mem[l.key]?.takeIf { mine(l, it) }?.raw
    fun keep(l: Loc, raw: List<Node>, how: String, sorted: List<Node>) { if (able(l)) mem.put(l.key, Had(raw).also { it.sorted = sorted; it.how = how }) }
    fun forget(l: Loc) { mem.remove(l.key) }
    fun clear() { mem.evictAll(); home.listFiles()?.forEach { it.delete() } }

    // Large folders are remembered on the disk too, for the first look after the app was closed.
    private fun file(l: Loc) = File(home, sha(l.key).take(24))
    /** What was kept, and the order it is in. */
    fun old(l: Loc): Pair<String, List<Node>>? = if (l.fs !== Places.phone) null else try {
        DataInputStream(BufferedInputStream(FileInputStream(file(l)), 65536)).use { i -> if (i.readInt() != 3) return null; val how = i.readUTF(); val n = i.readInt(); val out = ArrayList<Node>(n); for (k in 0 until n) { val s = i.readUTF(); val f = i.readByte().toInt(); out.add(Node(l.fs, join(l.path, s), f and 1 != 0, i.readLong(), i.readLong(), f and 2 != 0)) }; how to out }
    } catch (e: Exception) { null }
    fun save(l: Loc, raw: List<Node>, how: String) {
        if (l.fs !== Places.phone) return; val f = file(l); if (raw.size < 200) { if (f.exists()) f.delete(); return }
        try { val t = File(home, f.name + ".t" + Thread.currentThread().id); DataOutputStream(BufferedOutputStream(FileOutputStream(t), 65536)).use { o -> o.writeInt(3); o.writeUTF(how); o.writeInt(raw.size); for (n in raw) { o.writeUTF(n.name); o.writeByte((if (n.dir) 1 else 0) or (if (n.link) 2 else 0)); o.writeLong(n.size); o.writeLong(n.time) } }; t.renameTo(f) } catch (e: Exception) { f.delete() }
    }
    fun tidy() { val l = home.listFiles() ?: return; if (l.size > 200) l.map { it to it.lastModified() }.sortedBy { it.second }.take(l.size - 120).forEach { it.first.delete() } }
}

/** How one folder is looked at. What a folder doesn't say for itself, it takes from the way all of them are. */
class Look(val mode: Int, val by: Int, val down: Boolean, val group: Int) {
    val how get() = "$by|$down|${Opt.foldersFirst}|${Opt.hidden}|$group"
    fun with(mode: Int = this.mode, by: Int = this.by, down: Boolean = this.down, group: Int = this.group) = Look(mode, by, down, group)
    companion object {
        private var map: HashMap<String, Look>? = null
        private fun all(): HashMap<String, Look> = map ?: HashMap<String, Look>().also { m -> try { val j = org.json.JSONObject(App.prefs.getString("looks", "{}")!!); for (k in j.keys()) j.getString(k).split(',').let { m[k] = Look(it[0].toInt(), it[1].toInt(), it[2] == "1", it[3].toInt()) } } catch (e: Exception) { }; map = m }
        val usual get() = Look(Opt.mode, Opt.by, Opt.down, Opt.group)
        fun own(l: Loc): Look? = all()[l.key]
        fun of(l: Loc): Look = own(l) ?: usual
        fun set(l: Loc, k: Look?) { val m = all(); if (k == null) m.remove(l.key) else { m.remove(l.key); m[l.key] = k }; val j = org.json.JSONObject(); m.entries.toList().takeLast(400).forEach { (p, x) -> j.put(p, "${x.mode},${x.by},${if (x.down) 1 else 0},${x.group}") }; App.prefs.edit().putString("looks", j.toString()).apply() }
        fun usual(k: Look) { Opt.mode = k.mode; Opt.by = k.by; Opt.down = k.down; Opt.group = k.group }
    }
}
/** Files and folders that stay above the rest of their folder. */
object Pins {
    private var set: LinkedHashSet<String>? = null
    private fun all(): LinkedHashSet<String> = set ?: LinkedHashSet<String>().also { s -> try { org.json.JSONArray(App.prefs.getString("pins", "[]")).let { a -> for (i in 0 until a.length()) s.add(a.getString(i)) } } catch (e: Exception) { }; set = s }
    operator fun contains(n: Node) = all().let { it.isNotEmpty() && n.key in it }
    var stamp = 0; private set
    val any get() = all().isNotEmpty()
    fun set(n: Node, on: Boolean) { if (on) all().add(n.key) else all().remove(n.key); stamp++; App.prefs.edit().putString("pins", org.json.JSONArray(all().toList().takeLast(300)).toString()).apply() }
    fun moved(a: Loc, b: Loc) { if (all().remove(a.key)) { all().add(b.key); App.prefs.edit().putString("pins", org.json.JSONArray(all().toList()).toString()).apply() } }
}
