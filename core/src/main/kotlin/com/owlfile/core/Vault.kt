package com.owlfile.core

import org.json.JSONObject
import java.io.*
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * A locked place for files. It lives in a hidden folder on the phone's own storage, so it outlives the app: installing the app again and typing the password opens it.
 *
 * Every file has a key of its own, made from the vault's key, and is locked in pieces of 64 KB, each with its number, so nothing can be changed, swapped or cut off unseen.
 * Names and dates are locked as well. The vault's key is locked with the password.
 */
class VaultFs private constructor(private val disk: Fs, val dir: String, private val key: ByteArray) : Fs("vault") {
    private class Item(val id: String, var path: String, val dir: Boolean, var size: Long, var time: Long)
    private val items = LinkedHashMap<String, Item>()
    /** Pieces whose name can't be read any more. They are never removed by themselves. */
    var unreadable = 0; private set

    init {
        for (n in disk.list(dir)) if (n.name.endsWith(".m")) try {
            val j = JSONObject(String(open(disk.read(n.path).use { it.readBytes() }, n.name.removeSuffix(".m"))))
            val i = Item(n.name.removeSuffix(".m"), j.getString("p"), j.optBoolean("d"), j.optLong("s"), j.optLong("t")); items[i.path] = i
        } catch (e: Exception) { unreadable++ }
    }

    private fun node(i: Item) = Node(this, i.path, i.dir, i.size, i.time)
    @Synchronized override fun list(path: String): List<Node> { if (path != "/" && items[path]?.dir != true) throw Fail(Why.GONE, path); return items.values.filter { up(it.path) == path && it.path != "/" }.map { node(it) } }
    @Synchronized override fun stat(path: String): Node? = if (path == "/") Node(this, "/", true, 0, 0) else items[path]?.let { node(it) }
    override fun free(path: String) = disk.free(dir)
    override val appends get() = false

    private fun home(p: String) { val u = up(p); if (u != "/" && items[u]?.dir != true) throw Fail(Why.GONE, u) }
    private fun keep(i: Item) {
        val b = lock(JSONObject().put("p", i.path).put("d", i.dir).put("s", i.size).put("t", i.time).toString().toByteArray(), i.id)
        replace(disk, join(dir, i.id + ".m"), b)
    }
    @Synchronized override fun mkdir(path: String) { home(path); if (items[path] != null) throw Fail(Why.EXISTS, path); val i = Item(fresh(), path, true, 0, System.currentTimeMillis()); keep(i); items[path] = i }
    @Synchronized override fun rename(from: String, to: String) {
        val a = items[from] ?: throw Fail(Why.GONE, from); if (items[to] != null) throw Fail(Why.EXISTS, to); home(to); if (a.dir && inside(to, from)) throw Fail(Why.INSIDE_ITSELF, from)
        val l = items.values.filter { it.path == from || a.dir && it.path.startsWith("$from/") }.sortedBy { it.path.length }
        for (i in l) { items.remove(i.path); i.path = to + i.path.substring(from.length); keep(i); items[i.path] = i }
    }
    @Synchronized override fun remove(path: String) { val i = items[path] ?: throw Fail(Why.GONE, path); if (i.dir && items.keys.any { it.startsWith("$path/") }) throw Fail(Why.NOT_EMPTY, path); if (!i.dir) try { disk.remove(join(dir, i.id + ".d")) } catch (e: Fail) { if (e.why != Why.GONE) throw e }; disk.remove(join(dir, i.id + ".m")); items.remove(path) }
    @Synchronized override fun time(path: String, t: Long) { val i = items[path] ?: return; i.time = t; keep(i) }

    override fun write(path: String, append: Boolean, size: Long): Out {
        val i: Item; synchronized(this) { home(path); if (items[path] != null) throw Fail(Why.EXISTS, path); i = Item(fresh(), path, false, 0, System.currentTimeMillis()) }
        val o = disk.write(join(dir, i.id + ".d")); val salt = random(16); o.write(MAGIC); o.write(salt); val k = SecretKeySpec(mac(key, salt), "AES")
        return object : Out() {
            private val b = ByteArray(PIECE); private var n = 0; private var at = 0L; private var shut = false
            private fun flushPiece(last: Boolean) { o.write(Cipher.getInstance(GCM).run { init(Cipher.ENCRYPT_MODE, k, GCMParameterSpec(128, nonce(at, last))); doFinal(b, 0, n) }); at++; i.size += n; n = 0 }
            override fun write(x: ByteArray, off: Int, len: Int) { var p = off; var l = len; while (l > 0) { if (n == PIECE) flushPiece(false); val c = minOf(l, PIECE - n); System.arraycopy(x, p, b, n, c); n += c; p += c; l -= c } }
            override fun sync() {}
            override fun close() { if (shut) return; shut = true; try { flushPiece(true); o.sync() } finally { o.close() }; synchronized(this@VaultFs) { keep(i); items[i.path] = i } }
        }
    }

    override fun read(path: String, from: Long): InputStream {
        val i = synchronized(this) { items[path] } ?: throw Fail(Why.GONE, path); val f = join(dir, i.id + ".d"); val s = disk.stat(f) ?: throw Fail(Why.DAMAGED, path)
        val body = s.size - HEAD; val pieces = maxOf(1, (body + PIECE + 15) / (PIECE + 16)); var at = from / PIECE; var skip = (from % PIECE).toInt()
        val h = disk.read(f).use { x -> val b = ByteArray(HEAD); var n = 0; while (n < HEAD) { val r = x.read(b, n, HEAD - n); if (r < 0) throw Fail(Why.DAMAGED, path); n += r }; b }; if (!h.copyOf(MAGIC.size).contentEquals(MAGIC)) throw Fail(Why.DAMAGED, path)
        val k = SecretKeySpec(mac(key, h.copyOfRange(MAGIC.size, HEAD)), "AES"); val x = disk.read(f, HEAD + at * (PIECE + 16L))
        return object : InputStream() {
            private val c = ByteArray(PIECE + 16); private var p = ByteArray(0); private var o = 0; private val one = ByteArray(1)
            private fun more(): Boolean {
                if (at >= pieces) return false
                var n = 0; while (n < c.size) { val r = x.read(c, n, c.size - n); if (r < 0) break; n += r }
                p = try { Cipher.getInstance(GCM).run { init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, nonce(at, at == pieces - 1))); doFinal(c, 0, n) } } catch (e: java.security.GeneralSecurityException) { throw Fail(Why.DAMAGED, path, e) }
                at++; o = minOf(skip, p.size); skip = 0; return true
            }
            override fun read(): Int = if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 255
            override fun read(b: ByteArray, off: Int, len: Int): Int { if (len == 0) return 0; while (o >= p.size) if (!more()) return -1; val n = minOf(len, p.size - o); System.arraycopy(p, o, b, off, n); o += n; return n }
            override fun close() = x.close()
        }
    }

    private fun lock(b: ByteArray, id: String): ByteArray { val n = random(12); return n + Cipher.getInstance(GCM).run { init(Cipher.ENCRYPT_MODE, SecretKeySpec(mac(key, "name:$id".toByteArray()), "AES"), GCMParameterSpec(128, n)); doFinal(b) } }
    private fun open(b: ByteArray, id: String): ByteArray = Cipher.getInstance(GCM).run { init(Cipher.DECRYPT_MODE, SecretKeySpec(mac(key, "name:$id".toByteArray()), "AES"), GCMParameterSpec(128, b, 0, 12)); doFinal(b, 12, b.size - 12) }
    /** For opening with a fingerprint: the phone's own key store locks this, and it never leaves the phone. */
    fun secret(): ByteArray = key.clone()
    override fun close() { key.fill(0); items.clear() }

    companion object {
        const val NAME = ".OwlVault"; private const val GCM = "AES/GCM/NoPadding"; private const val PIECE = 65536; private val MAGIC = "OWLV1\n".toByteArray(); private val HEAD = MAGIC.size + 16; private const val ROUNDS = 310_000
        private val rnd = SecureRandom()
        private fun random(n: Int) = ByteArray(n).also { rnd.nextBytes(it) }
        private fun fresh() = hex(random(12))
        private fun mac(k: ByteArray, b: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(k, "HmacSHA256")); doFinal(b) }
        private fun nonce(at: Long, last: Boolean) = ByteArray(12).also { for (i in 0..7) it[3 + i] = (at shr (56 - 8 * i)).toByte(); it[11] = if (last) 1 else 0 }
        private fun slow(p: String, salt: ByteArray, n: Int) = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(p.toCharArray(), salt, n, 256)).encoded
        private fun replace(d: Fs, path: String, b: ByteArray) {
            val t = "$path.new"; if (d.stat(t) != null) d.remove(t); d.write(t).use { it.write(b); it.sync() }
            if (d.stat(path) != null) { val o = "$path.old"; if (d.stat(o) != null) d.remove(o); d.rename(path, o); d.rename(t, path); d.remove(o) } else d.rename(t, path)
        }
        fun exists(d: Fs, dir: String) = d.stat(dir) != null && d.list(dir).any { it.name.startsWith("key") || it.name.endsWith(".d") || it.name.endsWith(".m") }
        fun create(d: Fs, dir: String, password: String): VaultFs {
            if (exists(d, dir)) throw Fail(Why.EXISTS, dir)
            if (d.stat(dir) == null) d.mkdir(dir); if (d.stat(join(dir, ".nomedia")) == null) d.write(join(dir, ".nomedia")).close()
            val key = random(32); seal(d, dir, key, password); return VaultFs(d, dir, key)
        }
        private fun seal(d: Fs, dir: String, key: ByteArray, password: String) {
            val salt = random(16); val n = random(12); val c = Cipher.getInstance(GCM).run { init(Cipher.ENCRYPT_MODE, SecretKeySpec(slow(password, salt, ROUNDS), "AES"), GCMParameterSpec(128, n)); doFinal(key) }
            val b = JSONObject().put("v", 1).put("rounds", ROUNDS).put("salt", hex(salt)).put("nonce", hex(n)).put("key", hex(c)).toString().toByteArray()
            // Two copies, because without this small file nothing in the vault can be opened by anyone.
            replace(d, join(dir, "key.json"), b); replace(d, join(dir, "key.copy.json"), b)
        }
        private fun unseal(d: Fs, dir: String, password: String): ByteArray {
            var wrong = false; val made = HashMap<String, ByteArray>()
            for (n in listOf("key.json", "key.copy.json", "key.json.old", "key.json.new", "key.copy.json.old", "key.copy.json.new")) {
                val j = try { JSONObject(d.read(join(dir, n)).use { it.readBytes().decodeToString() }) } catch (e: Exception) { continue }
                try { val s = j.getString("salt"); val k = made.getOrPut(s + j.getInt("rounds")) { slow(password, unhex(s), j.getInt("rounds")) }; return Cipher.getInstance(GCM).run { init(Cipher.DECRYPT_MODE, SecretKeySpec(k, "AES"), GCMParameterSpec(128, unhex(j.getString("nonce")))); doFinal(unhex(j.getString("key"))) } }
                catch (e: AEADBadTagException) { wrong = true } catch (e: Exception) { }
            }
            throw Fail(if (wrong) Why.PASSWORD else Why.DAMAGED, dir)
        }
        fun open(d: Fs, dir: String, password: String) = VaultFs(d, dir, unseal(d, dir, password))
        fun openWith(d: Fs, dir: String, secret: ByteArray) = VaultFs(d, dir, secret.clone())
        fun change(d: Fs, dir: String, old: String, new: String) { val k = unseal(d, dir, old); seal(d, dir, k, new); k.fill(0) }
        private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}
