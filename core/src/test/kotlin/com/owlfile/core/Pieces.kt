package com.owlfile.core

import java.io.*
import kotlin.random.Random
import kotlin.test.*

open class Room {
    val base = File(System.getProperty("java.io.tmpdir"), "owl-test-" + System.nanoTime()).apply { mkdirs() }
    val fs = LocalFs("t") { listOf(base.path) }; val bin = { l: Loc -> fs.binRoot(l.path)?.let { Bin(fs, it) } }
    fun f(p: String, s: String? = null) = File(base, p).apply { parentFile.mkdirs(); if (s != null) writeText(s) }
    fun loc(p: String) = Loc(fs, File(base, p).path)
    fun Job.done(): Job { run(); assertEquals(Phase.DONE, phase, "$error"); assertEquals(emptyList(), left.map { it.first + " " + it.second }); return this }
    fun sh(vararg c: String, dir: File = base): String { val p = ProcessBuilder(*c).directory(dir).redirectErrorStream(true).start(); val o = p.inputStream.readBytes().decodeToString(); assertEquals(0, p.waitFor(), o); return o }
    @AfterTest fun clean() { base.deleteRecursively() }
}

class Archives : Room() {
    private fun make() { f("in/تقرير.txt", "أهلا ".repeat(5000)); f("in/جوه/صورة 1.bin").writeBytes(Random(1).nextBytes(300_000)); f("in/جوه/empty.txt", ""); f("in/a.txt", "abc"); File(base, "in/فاضي").mkdirs(); File(base, "in/a.txt").setLastModified(1_600_000_000_000) }
    private fun same(d: File) { for (x in File(base, "in").walk()) { val y = File(d, x.relativeTo(File(base, "in")).path); assertEquals(x.isDirectory, y.isDirectory, y.path); if (x.isFile) assertContentEquals(x.readBytes(), y.readBytes(), y.path) }; assertEquals(File(base, "in").walk().count(), d.walk().count()) }

    @Test fun packAndBack() {
        make()
        for (k in Pack.entries) for (pw in listOf(null, "سر 123")) {
            if (pw != null && k != Pack.ZIP && k != Pack.SEVEN) continue
            val z = File(base, "out-$pw.${k.ext}"); Packing(listOf(loc("in")), z, k, 5, pw, fs).done()
            if (pw != null) { val e = assertFailsWith<Fail> { Arc.open(z).use { a -> a.extract({ !it.dir }) { ByteArrayOutputStream() } } }; assertEquals(Why.PASSWORD, e.why, "$k $e"); val w = assertFailsWith<Fail> { Arc.open(z, "wrong").use { a -> a.extract({ !it.dir }) { ByteArrayOutputStream() } } }; assertEquals(Why.PASSWORD, w.why, "$k $w") }
            val d = "x-$k-$pw"; File(base, d).mkdirs(); Unpack({ Arc.open(z, pw) }, loc(d)).done(); same(File(base, "$d/in")); assertEquals(1_600_000_000_000 / 2000, File(base, "$d/in/a.txt").lastModified() / 2000)
        }
        // And the usual tools can read what comes out of here.
        sh("unzip", "-tq", "out-null.zip"); sh("7z", "t", "out-null.7z"); sh("7z", "t", "-pسر 123", "out-سر 123.zip"); sh("7z", "t", "-pسر 123", "out-سر 123.7z"); sh("tar", "tzf", "out-null.tar.gz"); sh("tar", "tJf", "out-null.tar.xz")
        assertTrue(base.walk().none { it.name.startsWith(".owl-") })
    }
    @Test fun othersPacked() {
        make()
        sh("7z", "a", "-ms=on", "b.7z", "in"); sh("7z", "a", "-p123", "-mhe=on", "bh.7z", "in"); sh("rar", "a", "-r", "-ma5", "c.rar", "in"); sh("rar", "a", "-r", "-ma5", "-hp123", "ch.rar", "in"); sh("rar", "a", "-r", "-s", "-p123", "cs.rar", "in"); sh("rar", "a", "-r", "-v100k", "cv.rar", "in"); sh("zip", "-qr", "d.zip", "in"); sh("7z", "a", "-mm=BZip2", "e.zip", "in"); sh("7z", "a", "-mm=Deflate64", "e64.zip", "in"); sh("tar", "cjf", "g.tar.bz2", "in")
        for ((n, pw) in listOf("b.7z" to null, "bh.7z" to "123", "c.rar" to null, "ch.rar" to "123", "cs.rar" to "123", "cv.part3.rar" to null, "d.zip" to null, "e.zip" to null, "e64.zip" to null, "g.tar.bz2" to null)) {
            if (pw != null) assertEquals(Why.PASSWORD, assertFailsWith<Fail>(n) { Arc.open(File(base, n)).use { a -> a.extract({ !it.dir }) { ByteArrayOutputStream() } } }.why, n)
            File(base, "y-$n").mkdirs(); Unpack({ Arc.open(File(base, n), pw) }, loc("y-$n")).done(); same(File(base, "y-$n/in"))
        }
    }
    @Test fun oldArabicNames() {
        // What Windows' own zip and WinRAR wrote on Arabic machines: names in DOS or Windows Arabic, with nothing that says so.
        File(base, "m.py").writeText("import zipfile,sys\nclass I(zipfile.ZipInfo):\n  def _encodeFilenameFlags(s): return s.raw, s.flag_bits\nfor cp in ('cp720','cp1256','utf-8'):\n  z=zipfile.ZipFile('old-'+cp+'.zip','w')\n  for n in ('المستخلص الأول/كشف الحديد.txt','مقايسة أعمال البياض ١.txt','plain.txt'):\n    i=I(n); i.raw=n.replace('١','1').encode(cp); z.writestr(i,'x')\n  z.close()\n")
        sh("python3", "m.py")
        for (c in listOf("cp720", "cp1256", "utf-8")) Arc.open(File(base, "old-$c.zip")).use { assertEquals(listOf("المستخلص الأول/كشف الحديد.txt", "مقايسة أعمال البياض 1.txt", "plain.txt"), it.entries.map { e -> e.path }, c) }
    }
    @Test fun badOnes() {
        make(); Packing(listOf(loc("in")), File(base, "z.zip"), Pack.ZIP, 0, null, fs).done()
        val b = File(base, "z.zip").readBytes(); val at = b.size / 2; b[at] = (b[at].toInt() xor 0x55).toByte(); File(base, "hurt.zip").writeBytes(b); File(base, "o1").mkdirs()
        val u = Unpack({ Arc.open(File(base, "hurt.zip")) }, loc("o1")); u.run(); assertEquals(1, u.left.size); assertEquals(Why.DAMAGED, u.left[0].second.why); assertFalse(File(base, "o1/in/جوه/صورة 1.bin").exists()); assertTrue(File(base, "o1/in/a.txt").exists())
        // A path that tries to climb out stays inside.
        File(base, "s.py").writeText("import zipfile\nz=zipfile.ZipFile('slip.zip','w')\nz.writestr('../../evil.txt','x')\nz.writestr('/abs.txt','x')\nz.writestr('..\\\\\\\\w.txt','x')\nz.close()"); sh("python3", "s.py"); File(base, "o2/deep").mkdirs(); Unpack({ Arc.open(File(base, "slip.zip")) }, loc("o2/deep")).run(); assertEquals(setOf("evil.txt", "abs.txt", "w.txt"), File(base, "o2/deep").list()!!.toSet()); assertEquals(1, File(base, "o2").list()!!.size)
        // Nothing is written over.
        f("o3/in/a.txt", "mine"); Unpack({ Arc.open(File(base, "z.zip")) }, loc("o3")).done(); assertEquals("mine", File(base, "o3/in/a.txt").readText()); assertEquals("abc", File(base, "o3/in/a (2).txt").readText())
        File(base, "cut.zip").writeBytes(File(base, "z.zip").readBytes().copyOf(1000)); assertFailsWith<Fail> { Arc.open(File(base, "cut.zip")) }
    }
    @Test fun insideAndEdit() {
        make(); Packing(listOf(loc("in")), File(base, "z.zip"), Pack.ZIP, 5, null, fs).done()
        val a = ArcFs(loc("z.zip"), Arc.open(File(base, "z.zip")), File(base, "room")); assertEquals(listOf("in"), a.list("/").map { it.name }); assertEquals(setOf("تقرير.txt", "جوه", "a.txt", "فاضي"), a.list("/in").map { it.name }.toSet()); assertEquals("abc", a.read("/in/a.txt").use { it.readBytes().decodeToString() })
        File(base, "some").mkdirs(); Unpack({ Arc.open(File(base, "z.zip")) }, loc("some"), "in", setOf("in/جوه")).done(); assertEquals(setOf("صورة 1.bin", "empty.txt"), File(base, "some/جوه").list()!!.toSet())
        f("new.txt", "جديد"); ZipEdit(File(base, "z.zip"), fs, null, listOf("in/جوه"), listOf(loc("new.txt")), "in", bin).done()
        Arc.open(File(base, "z.zip")).use { assertEquals(setOf("in", "in/تقرير.txt", "in/a.txt", "in/فاضي", "in/new.txt"), it.entries.map { e -> e.path }.toSet()) }; assertEquals("z.zip", Bin(fs, base.path).list().single().name); sh("unzip", "-tq", "z.zip")
    }
}

class Small : Room() {
    @Test fun names() {
        assertEquals("تقرير (2).pdf", freeName("تقرير.pdf") { it == "تقرير.pdf" }); assertEquals("a (4).tar.gz", freeName("a (2).tar.gz") { it == "a (2).tar.gz" || it == "a (3).tar.gz" }); val long = "م".repeat(125) + ".txt"; assertTrue(freeName(long) { it == long }.toByteArray().size <= 255)
        assertEquals(listOf("صورة 1", "صورة 2", "صورة 10"), listOf("صورة 10", "صورة 2", "صورة 1").sortedWith(Natural)); assertTrue(Query("احمد").named("أحمد على.pdf")); assertTrue(Query("*.PDF").named("x.pdf")); assertTrue(Query("مدرسه ٢").named("مدرسة 2")); assertFalse(Query("زيد").named("عمرو"))
        assertEquals("", extOf(".bashrc")); assertEquals("a_b", safeName("a:b"))
    }
    @Test fun binAndBack() {
        f("d/x.txt", "1"); f("d/k/y.txt", "2"); val b = Bin(fs, base.path); val j = ToBin(listOf(loc("d")), bin); j.done(); assertFalse(File(base, "d").exists()); assertEquals("d", b.list().single().name)
        f("d", "another thing with that name"); Restore(b.list()).done(); assertEquals("2", File(base, "d (2)/k/y.txt").readText()); assertEquals(emptyList(), b.list())
        ToBin(listOf(loc("d (2)")), bin).done(); Purge(b.list()).done(); assertEquals(listOf(".nomedia"), File(base, Bin.NAME).list()!!.toList()); assertEquals(Why.NO_BIN, assertFailsWith<Fail> { b.put(Loc(fs, base.path)) }.why)
    }
    @Test fun manyNames() {
        f("a", "A"); f("b", "B"); f("c", "C"); RenameAll(listOf(loc("a") to "b", loc("b") to "c", loc("c") to "a")).done().also { assertEquals("A", File(base, "b").readText()); assertEquals("B", File(base, "c").readText()); assertEquals("C", File(base, "a").readText()) }
        RenameAll(listOf(loc("a") to "A")).done(); assertTrue("A" in File(base, "").list()!!)
        val l = listOf("x.jpg", "y.jpg").map { f(it, it); loc(it).stat()!! }; assertEquals(listOf("رحلة 01.jpg", "رحلة 02.jpg"), NameRule(pattern = "رحلة {n}", digits = 2).plan(l, setOf("x.jpg", "y.jpg")).map { it.second }); assertEquals(listOf(null, null), NameRule(pattern = "ت", ext = "").plan(l, setOf("ت 1", "ت 2")).map { it.second })
    }
    @Test fun twinsAndSizes() {
        val r = Random(5).nextBytes(400_000); f("p/1.bin").writeBytes(r); f("q/2.bin").writeBytes(r); f("q/3.bin").writeBytes(r.clone().also { it[200_000] = 1 }); File(base, "e/e/e").mkdirs(); val h = Sizes.scan(Loc(fs, base.path), {}); assertEquals(1_200_000, h.size); assertEquals(3, h.files)
        val t = Twins.find(Sizes.largest(h), fs, {}); assertEquals(1, t.size); assertEquals(setOf("1.bin", "2.bin"), t[0].map { it.name }.toSet()); assertEquals(listOf("e"), Sizes.hollow(h).map { it.name })
    }
    @Test fun findInside() {
        f("n/قديم.txt").writeBytes("محضر استلام الموقع".toByteArray(charset("windows-1256"))); f("n/new.txt", "محضر إستلام"); f("n/no.txt", "x"); f("n/m.py", "import zipfile\nz=zipfile.ZipFile('w.docx','w')\nz.writestr('word/document.xml','<w:t>محضر </w:t><w:t>استلام</w:t>')\nz.close()"); sh("python3", "m.py", dir = File(base, "n")); f("n/.h/x.txt", "محضر استلام")
        fun run(q: Query): Set<String> { val s = HashSet<String>(); Finder.walk(loc("n"), q, {}) { s.add(it.name) }; return s }
        assertEquals(setOf("قديم.txt", "new.txt", "w.docx", "m.py"), run(Query("محضر استلام", contents = true))); assertEquals(setOf("w.docx"), run(Query("", types = setOf(Type.WORD)))); assertEquals(5, run(Query("محضر استلام", contents = true, hidden = true)).size)
        val o = Texts.read(File(base, "n/قديم.txt").readBytes()); assertEquals("محضر استلام الموقع", o.text); assertEquals("windows-1256", o.charset.name().lowercase()); assertContentEquals("محضر".toByteArray(charset("windows-1256")), Texts.write(o, "محضر")); assertEquals("😀", Texts.write(o, "😀").decodeToString())
    }
    @Test fun vault() {
        val d = File(base, ".OwlVault").path; val v = VaultFs.create(fs, d, "كلمة سر"); val r = Random(3).nextBytes(200_001); f("s/big.bin").writeBytes(r); f("s/عقد.txt", "سري جدا"); f("s/zero", "")
        Transfer(listOf(loc("s")), Loc(v, "/"), true).done(); assertFalse(File(base, "s").exists()); v.close()
        assertTrue(File(d).walk().filter { it.isFile }.none { "سري" in it.readText() || "عقد" in it.readText() }); assertEquals(Why.PASSWORD, assertFailsWith<Fail> { VaultFs.open(fs, d, "x") }.why); assertFailsWith<Fail> { VaultFs.create(fs, d, "x") }
        // One of the two key files is lost, and the password changes.
        File(d, "key.json").delete(); VaultFs.change(fs, d, "كلمة سر", "جديدة"); val w = VaultFs.open(fs, d, "جديدة"); assertEquals("سري جدا", w.read("/s/عقد.txt").use { it.readBytes().decodeToString() }); assertContentEquals(r, w.read("/s/big.bin").use { it.readBytes() }); assertContentEquals(r.copyOfRange(131_000, r.size), w.read("/s/big.bin", 131_000).use { it.readBytes() }); assertEquals(0, w.read("/s/zero").use { it.readBytes() }.size)
        w.rename("/s", "/t"); assertEquals(3, VaultFs.open(fs, d, "جديدة").list("/t").size); Transfer(listOf(Loc(w, "/t")), Loc(fs, base.path), true).done(); assertContentEquals(r, File(base, "t/big.bin").readBytes()); assertEquals(0, w.list("/").size)
        // Any change to a locked file is noticed.
        f("m.txt", "0123456789".repeat(20000)); Transfer(listOf(loc("m.txt")), Loc(w, "/"), false).done(); val x = File(d).listFiles()!!.single { it.name.endsWith(".d") }; val b = x.readBytes(); b[100_000] = (b[100_000] + 1).toByte(); x.writeBytes(b); assertEquals(Why.DAMAGED, assertFailsWith<Fail> { w.read("/m.txt").use { it.readBytes() } }.why); x.writeBytes(x.readBytes().copyOf(22 + 65552)); assertFailsWith<Fail> { w.read("/m.txt").use { it.readBytes() } }
    }
    @Test fun fullDisk() {
        // A small disk of its own, filled up for real.
        val d = File(base, "small").apply { mkdirs() }; try { sh("mount", "-t", "tmpfs", "-o", "size=2m", "tmpfs", d.path) } catch (e: AssertionError) { println("FACT no small disk here"); return }
        try { f("big.bin").writeBytes(Random(1).nextBytes(3_000_000)); f("ok.bin").writeBytes(Random(2).nextBytes(500_000)); val two = LocalFs("t") { listOf(base.path, d.path) }
            val t = Transfer(listOf(loc("big.bin")), Loc(two, d.path), true); t.run(); assertEquals(Phase.FAILED, t.phase); assertEquals(Why.FULL, t.error?.why); assertTrue(File(base, "big.bin").length() == 3_000_000L); assertEquals(0, d.list()!!.size)
            Transfer(listOf(loc("ok.bin")), Loc(two, d.path), true).done(); assertFalse(File(base, "ok.bin").exists()); assertEquals(500_000, File(d, "ok.bin").length()); println("FACT small disk ok")
        } finally { sh("umount", d.path) }
    }
    @Test fun ftpServer() {
        f("share/أهلا.txt", "مرحبا"); val s = FtpServer(fs, File(base, "share").path, "owl", "1234", true, bin); s.start(0); val c = FtpFs(Server("x", Net.FTP, "", "127.0.0.1", s.port, "owl"), "1234"); Remote.exercise(this, c, "/")
        assertEquals(Why.AUTH, assertFailsWith<Fail> { FtpFs(Server("x", Net.FTP, "", "127.0.0.1", s.port, "owl"), "no").list("/") }.why); assertEquals("مرحبا", c.read("/../../أهلا.txt").use { it.readBytes().decodeToString() })
        assertEquals("مرحبا", sh("curl", "-s", "--noproxy", "*", "ftp://owl:1234@127.0.0.1:${s.port}/%D8%A3%D9%87%D9%84%D8%A7.txt")); s.stop()
    }
}

object Remote {
    /** The same small life on every kind of server: there, back, renamed, taken up again after a break, and removed. */
    fun exercise(r: Room, c: Fs, home: String) = with(r) {
        val big = Random(9).nextBytes(3_300_000); f("w/كبير.bin").writeBytes(big); f("w/جوه/صغير #1 %20.txt", "hi"); f("w/zero", ""); val h = Loc(c, home)
        Transfer(listOf(loc("w")), h, false).done(); assertEquals(setOf("كبير.bin", "جوه", "zero"), c.list(join(home, "w")).map { it.name }.toSet()); assertEquals(3_300_000, c.stat(join(home, "w/كبير.bin"))!!.size); assertNull(c.stat(join(home, "w/nothing")))
        assertContentEquals(big.copyOfRange(1_000_000, big.size), c.read(join(home, "w/كبير.bin"), 1_000_000).use { it.readBytes() })
        c.rename(join(home, "w"), join(home, "و")); assertEquals(Why.EXISTS, assertFailsWith<Fail> { c.mkdir(join(home, "q")); c.rename(join(home, "و"), join(home, "q")) }.why); assertEquals(Why.NOT_EMPTY, assertFailsWith<Fail> { c.remove(join(home, "و")) }.why)
        File(base, "back").mkdirs(); Transfer(listOf(h.child("و")), loc("back"), true).done(); assertContentEquals(big, File(base, "back/و/كبير.bin").readBytes()); assertEquals("hi", File(base, "back/و/جوه/صغير #1 %20.txt").readText()); assertNull(c.stat(join(home, "و")))
        c.remove(join(home, "q")); println("FACT ${c.javaClass.simpleName} ok, free ${c.free(home)}")
    }
}

/** Against real servers, when their addresses are given. */
class Servers2 : Room() {
    private fun env(n: String) = System.getenv(n)
    @Test fun smb() { val a = env("T_SMB") ?: return; val s = Server("s", Net.SMB, "", a.substringBefore(':'), a.substringAfter(':').toInt(), "owl"); val c = SmbFs(s, "secret1"); assertTrue(c.list("/").any { it.name == "stuff" }, "${c.list("/")}"); Remote.exercise(this, c, "/stuff"); assertEquals(Why.AUTH, assertFailsWith<Fail> { SmbFs(s, "bad").list("/stuff") }.why) }
    @Test fun sftp() { val a = env("T_SFTP") ?: return; val s = Server("s", Net.SFTP, "", a.substringBefore(':'), a.substringAfter(':').toInt(), "owl"); var p = ""; Remote.exercise(this, SftpFs(s, "secret1") { p = it; true }, "/"); assertTrue(p.startsWith("SHA256:")); assertFailsWith<Fail> { SftpFs(s, "bad") { true }.list("/") }.let { assertEquals(Why.AUTH, it.why, "$it") }; assertEquals(Why.CHANGED, assertFailsWith<Fail> { SftpFs(s, "secret1") { false }.list("/") }.why) }
    @Test fun ftp() { val a = env("T_FTP") ?: return; Remote.exercise(this, FtpFs(Server("s", Net.FTP, "", a.substringBefore(':'), a.substringAfter(':').toInt(), "owl"), "secret1"), "/") }
    @Test fun dav() { val a = env("T_DAV") ?: return; val s = Server("s", Net.DAV, "", a.substringBefore(':'), a.substringAfter(':').toInt(), "owl", "/dav", false); Remote.exercise(this, DavFs(s, "secret1") { true }, "/"); assertEquals(Why.AUTH, assertFailsWith<Fail> { DavFs(s, "bad") { true }.list("/") }.why) }
}

/** A file whose date settles a moment after it was written, as Android does it, and one that really changes under the copy. */
class Settling : Room() {
    private inner class Late(val after: (String) -> Unit) : LocalFs("late", { listOf(base.path) }) { override fun read(path: String, from: Long): java.io.InputStream { val i = super.read(path, from); return object : java.io.InputStream() { private var had = false; override fun read() = i.read(); override fun read(b: ByteArray, o: Int, n: Int): Int { val r = i.read(b, o, n); if (r < 0 && !had) { had = true; after(path) }; return r }; override fun close() = i.close() } } }
    private fun go(move: Boolean, change: Boolean): Pair<Transfer, File> {
        val a = f("in/new.bin"); a.writeBytes(ByteArray(3_000_000) { (it * 7).toByte() }); a.setLastModified(1_700_000_000_000); f("out").mkdirs(); var n = 0
        val l = Late { p -> if (p == a.path && n++ == 0) { if (change) java.io.RandomAccessFile(a, "rw").use { it.seek(1_000_000); it.write(99) }; a.setLastModified(1_700_000_000_037) } }
        val t = Transfer(listOf(Loc(l, a.path)), loc("out"), move); t.asker = object : Asker { override fun clash(from: Node, to: Node): Answer = error("no clash here"); override fun trouble(f: Fail, name: String, canSkip: Boolean) = Remedy.SKIP }; t.run(); return t to a
    }
    @Test fun settles() { for (m in listOf(false, true)) { val (t, a) = go(m, false); assertEquals(Phase.DONE, t.phase, "${t.error}"); assertEquals(emptyList(), t.left.map { "$it" }); assertEquals(3_000_000, File(base, "out/new.bin").length()); assertEquals(!m, a.exists()); File(base, "out/new.bin").delete() } }
    @Test fun changes() { for (m in listOf(false, true)) { val (t, a) = go(m, true); assertTrue(a.exists()); assertFalse(File(base, "out/new.bin").exists()); assertEquals(1, t.left.size); assertEquals(Why.CHANGED, t.left[0].second.why) } }
}
