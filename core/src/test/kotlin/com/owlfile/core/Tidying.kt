package com.owlfile.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class Tidying {
    private val home = Files.createTempDirectory("owl").toFile(); private val fs = LocalFs("file") { listOf(home.path) }
    private fun put(p: String, days: Int = 0, size: Int = 10): File = File(home, p).apply { parentFile!!.mkdirs(); writeBytes(ByteArray(size) { 7 }); setLastModified(System.currentTimeMillis() - days * 86400_000L) }

    @Test fun junkIsOnlyJunk() {
        val junk = mapOf(
            Waste.Kind.LEFTOVERS to listOf(put("Download/film.mp4.crdownload", 9), put("DCIM/.thumbnails/1.jpg", 1), put("Pictures/.trashed-1-a.jpg", 20)),
            Waste.Kind.HAD_APPS to listOf(put("Download/had.apk", 1)), Waste.Kind.NEW_APPS to listOf(put("Download/new.apk", 40)),
            Waste.Kind.GONE_APPS to listOf(File(home, "Android/media/com.gone.app").also { put("Android/media/com.gone.app/a.bin", 1) }),
            Waste.Kind.SHOTS to listOf(put("Pictures/Screenshots/s.png", 50)), Waste.Kind.OLD_DOWNLOADS to listOf(put("Download/book.pdf", 200)),
            Waste.Kind.STATUSES to listOf(put("Android/media/com.whatsapp/WhatsApp/Media/.Statuses/x.mp4", 1)), Waste.Kind.SENT to listOf(put("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent/x.jpg", 1)),
            Waste.Kind.VOICE to listOf(put("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes/202601/x.opus", 100)), Waste.Kind.BACKUPS to listOf(put("Android/media/com.whatsapp/WhatsApp/Databases/msgstore-2026-01-01.1.db.crypt14", 9)),
            Waste.Kind.UNPACKED to listOf(put("Documents/work.zip", 1).also { put("Documents/work/a.txt", 1, 100) }), Waste.Kind.EMPTY to listOf(File(home, "Stuff/hole").apply { mkdirs() }.parentFile!!))
        listOf(put("Download/fresh.crdownload"), put("Download/today.pdf"), put("Download/new2.apk", 1), put("DCIM/Camera/a.jpg", 500), put("Documents/letter.docx", 900), put("Documents/lonely.zip", 900), put("Pictures/Screenshots/new.png", 2), put("Android/media/com.whatsapp/WhatsApp/Databases/msgstore.db.crypt14", 0), put("Android/media/com.whatsapp/WhatsApp/Databases/msgstore-2026-02-01.1.db.crypt14", 1), put("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/i.jpg", 400), put("Android/data/com.gone.app/x.bin", 400), put(".OwlBin/a/x/b.tmp", 90), put(".OwlVault/v.tmp", 90), put("work.log", 300))
        val top = Sizes.scan(Loc(fs, home.path), {}); val l = Junk.find(top, System.currentTimeMillis(), { if (it.name == "had.apk") 1 else 0 }, { it == "com.whatsapp" })
        val got = l.associate { p -> p.kind to p.items.map { it.path }.toSet() }; for (k in Waste.Kind.entries) assertEquals(k.name, junk[k]?.map { it.path }?.toSet(), got[k])
    }
    @Test fun heads() {
        fun img(w: Int, h: Int, k: String) = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(java.awt.image.BufferedImage(w, h, 1), k, it) }.toByteArray()
        for (k in listOf("jpg", "png", "gif", "bmp")) Head.of(img(320, 200, k).inputStream())!!.let { assertEquals(k, 320 to 200, it.w to it.h) }
        val small = img(160, 120, "jpg"); val big = img(4000, 3000, "jpg"); val x = java.io.ByteArrayOutputStream(); val d = java.io.DataOutputStream(x); fun le(v: Int, n: Int) { for (i in 0 until n) d.write(v shr (8 * i)) }
        d.writeBytes("Exif\u0000\u0000II*\u0000"); le(8, 4); le(1, 2); le(0x112, 2); le(3, 2); le(1, 4); le(6, 4); le(26, 4); le(2, 2); le(0x201, 2); le(4, 2); le(1, 4); le(56, 4); le(0x202, 2); le(4, 2); le(1, 4); le(small.size, 4); le(0, 4); d.write(small)
        val e = x.toByteArray(); val mark = byteArrayOf(-1, 0xE1.toByte(), ((e.size + 2) shr 8).toByte(), (e.size + 2).toByte()); val j = big.copyOf(2) + mark + e + big.copyOfRange(2, big.size)
        Head.of(j.inputStream())!!.let { assertEquals(4000 to 3000, it.w to it.h); assertEquals(90, it.turn); assertEquals(.75f, it.ratio, .001f); assertArrayEquals(small, it.thumb) }
        assertNull(Head.of("plain words that are no picture at all".byteInputStream())); assertNull(Head.of(fs, put("short.jpg", 0, 3).path)); assertNull(Head.of(fs, home.path + "/none.jpg"))
    }
    @Test fun alike() {
        val r = java.util.Random(4)
        fun g(): IntArray { return IntArray(72) { r.nextInt(255) } }
        val a = g(); val b = a.copyOf().also { it[3] = 200; it[40] = 1 }; val c = g()
        fun s(n: String, p: IntArray, t: Long, k: Long = 9) = Alike.Shot(Heap(n, "/$n", false, k, t), Alike.print(p), 5f, t)
        val l = Alike.groups(listOf(s("a", a, 1000), s("b", b, 3000, 90), s("c", c, 4000), s("far", b, 9_000_000), s("same", a, 99_000_000)))
        assertEquals(listOf(setOf("a", "b", "far", "same")), l.map { g -> g.map { it.h.name }.toSet() }); assertEquals("b", l[0].first { it.h.size == 90L }.h.name)
    }
    @Test fun grown() { val m = 1_000_000L; val c = Growth.changes(mapOf("/s" to 900 * m, "/s/a" to 100 * m, "/s/a/x" to 50 * m, "/s/b" to 300 * m), mapOf("/s" to 1000 * m, "/s/a" to 300 * m, "/s/a/x" to 250 * m, "/s/b" to 200 * m)); assertEquals(listOf("/s/a/x" to 200 * m, "/s/b" to -100 * m), c) }
    @Test fun versus() { put("l/one.txt"); put("l/both/x.txt", 0, 20); put("r/both/x.txt", 0, 20).setLastModified(File(home, "l/both/x.txt").lastModified()); put("r/both/y.txt"); put("l/diff.txt", 1, 5); put("r/diff.txt", 2, 6); put("l/touched.txt", 4); put("r/touched.txt", 9)
        val v = Versus.look(Loc(fs, home.path + "/l"), Loc(fs, home.path + "/r"), {}); assertEquals(listOf("both/y.txt", "diff.txt", "one.txt"), v.map { it.path }) }
    @Test fun manyToTheBin() {
        val l = (0 until 700).map { put("m/f$it.txt", 0, it + 1) }; val b = { x: Loc -> Bin(fs, home.path) }; val j = ToBin(l.map { Loc(fs, it.path) }, b); j.run(); assertEquals(Phase.DONE, j.phase); assertEquals(0, File(home, "m").list()!!.size); assertEquals(700, b(Loc(fs, home.path)).list().size)
        val k = TakeBack(j.undo!!, b); k.run(); assertEquals(Phase.DONE, k.phase); l.forEachIndexed { i, f -> assertEquals(i + 1L, f.length()) }; assertEquals(listOf(".nomedia"), File(home, ".OwlBin").list()!!.toList())
        ToBin(l.map { Loc(fs, it.path) }, b).run(); val p = Purge(b(Loc(fs, home.path)).list()); p.run(); assertEquals(700L, p.filesDone); assertEquals(listOf(".nomedia"), File(home, ".OwlBin").list()!!.toList())
        // One that is gone before its turn stops nothing and leaves nothing half done.
        val x = (0 until 60).map { put("m/g$it.txt") }; x[30].delete(); val q = ToBin(x.map { Loc(fs, it.path) }, b); q.run(); assertEquals(1, q.left.size); assertEquals(59, b(Loc(fs, home.path)).list().size)
    }
    @Test fun wideWalkFindsTheSame() { for (i in 0 until 40) for (k in 0 until 30) put("t/d${i % 7}/e$i/n$k.txt"); val out = ArrayList<String>(); Finder.walk(Loc(fs, home.path), Query("n1"), {}) { out.add(it.path) }; assertEquals(40 * 11, out.toSet().size); assertEquals(out.size, out.toSet().size)
        var n = 0; try { Finder.walk(Loc(fs, home.path), Query("n"), { if (n > 20) throw Fail(Why.CANCELLED) }) { n++ }; fail() } catch (e: Fail) { assertEquals(Why.CANCELLED, e.why) } }
    @Test fun remade() {
        val a = put("r/a.jpg", 5, 1000); val b = put("r/b.jpg", 3, 1000); val c = put("r/c.jpg", 1, 1000); val was = a.lastModified(); val bin = { x: Loc -> Bin(fs, home.path) }
        val j = Remake(listOf(a, b, c).map { Loc(fs, it.path) }, bin, { l, p -> File(p).writeBytes(ByteArray(if (l.name == "b.jpg") 950 else 100) { 1 }); true }, { l, n -> l.name != "c.jpg" }); j.run()
        assertEquals(Phase.DONE, j.phase); assertEquals(100L, a.length()); assertEquals(was, a.lastModified()); assertEquals(1000L, b.length()); assertEquals(1000L, c.length()); assertEquals(1, j.left.size); assertEquals(900L, j.saved); assertEquals(setOf("a.jpg", "b.jpg", "c.jpg"), File(home, "r").list()!!.toSet())
        val k = TakeBack(j.undo!!, bin); k.run(); assertEquals(Phase.DONE, k.phase); assertEquals(1000L, a.length()); assertEquals(7, a.readBytes()[0].toInt())
    }
}
