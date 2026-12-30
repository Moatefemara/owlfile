package com.owlfile.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.owlfile.core.*
import java.io.File

/** Everything that can be done to files, with the questions that come before it. */
class Acts(private val a: Host) {
    private fun real(l: List<Loc>) = l.map { it.stat() }
    private fun near(l: Loc) = l.fs === Places.phone

    fun put(l: List<Loc>, to: Loc, move: Boolean, after: () -> Unit = {}) {
        val arc = l.firstOrNull()?.fs as? ArcFs; if (arc != null) { out(arc, l, to); after(); return }
        if (Places.closed(to)) { closed(to); return }
        if (move && l.all { it.up == to }) { a.snack(t("هي أصلًا هنا.", "It's already here.")); return }
        val into = to.fs as? ArcFs; if (into != null) { intoZip(into, l, to.path); after(); return }
        after(); Jobs.transfer(l, to, move)
    }
    fun bin(l: List<Node>, after: () -> Unit = {}) {
        if (l.isEmpty()) return; val arc = l[0].fs as? ArcFs; if (arc != null) { outOfZip(arc, l); after(); return }
        if (l.any { Places.bin(it.loc) == null }) { forever(l, t("المكان ده ملوش سلة، فاللي هيتمسح مش هيرجع.", "This place has no bin, so what is deleted can't come back."), after); return }
        if (Opt.askBin) a.ask(t("تحطهم في السلة؟", "Move to the bin?"), if (l.size == 1) iso(l[0].name) else things(l.size.toLong()), t("للسلة", "To the bin"), res = R.drawable.ic_bin) { after(); Jobs.bin(l.map { it.loc }) } else { after(); Jobs.bin(l.map { it.loc }) }
    }
    fun forever(l: List<Node>, why: String = t("ده مسح نهائي من غير سلة، ومش هيرجع.", "This skips the bin and can't be undone."), after: () -> Unit = {}) = a.ask(if (l.size == 1) t("تمسح ${iso(l[0].name)} نهائي؟", "Delete ${iso(l[0].name)} for good?") else t("تمسح ${things(l.size.toLong())} نهائي؟", "Delete ${things(l.size.toLong())} for good?"), why, t("امسح نهائي", "Delete for good"), res = R.drawable.ic_binx) { after(); Jobs.delete(l.map { it.loc }) }

    /** What Android shuts for every app, said plainly, with the way that is left. */
    fun closed(l: Loc) { val s = Sheet(a, t("فولدر مقفول من أندرويد", "Closed by Android"), t("من أندرويد 11، فولدرات data و obb جوه Android مقفولة على كل البرامج، مش OWLFILE بس. اللي بيفتحها هو برنامج الملفات بتاع النظام نفسه.", "Since Android 11, the data and obb folders inside Android are closed to every app, not just OWLFILE. Only the system's own Files page can open them.")); s.put(button(t("افتحه من ملفات النظام", "Open it in the system's Files"), R.drawable.ic_out) { s.dismiss(); if (!systemFiles(l)) a.snack(t("الموبايل ده مفيهوش برنامج ملفات للنظام.", "This phone has no system Files page.")) }); s.show() }
    private fun button(s: String, res: Int, f: () -> Unit) = a.button(s, true, res, f)
    fun systemFiles(l: Loc): Boolean { val rel = l.path.removePrefix(Places.main).trim('/'); val u = android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$rel"); for (p in listOf("com.google.android.documentsui", "com.android.documentsui")) for (c in listOf("com.android.documentsui.files.FilesActivity")) try { a.startActivity(Intent(Intent.ACTION_VIEW).setClassName(p, c).setDataAndType(u, "vnd.android.document/directory").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); return true } catch (e: Exception) { }; return false }
    /** The system's own question about a card, for phones where writing to it needs one. */
    fun door(path: String, done: (Boolean) -> Unit = {}) {
        val v = Places.volumes.firstOrNull { !it.main && (path == it.top.path || path.startsWith(it.top.path + "/")) } ?: Places.volumes.firstOrNull { !it.main && !it.open } ?: return done(false)
        a.ask(t("إذن الكتابة على ${v.title}", "Permission for ${v.title}"), t("هتفتح صفحة من أندرويد. اختار ${v.title} نفسه من غير ما تدخل في فولدر، ودوس على زرار الموافقة تحت. مرة واحدة بس.", "A page from Android will open. Choose the ${v.title} itself, not a folder inside it, and press the button at the bottom. Only once."), t("افتح الصفحة", "Open the page"), res = R.drawable.ic_key) {
            if (!a.startFor(Places.door(v) ?: return@ask) { ok, d -> val u = d?.data; if (ok && u != null) { val id = android.provider.DocumentsContract.getTreeDocumentId(u); if (!id.endsWith(":") || id.startsWith("primary")) { a.snack(t("لازم تختار الكارت نفسه، مش فولدر جواه.", "Choose the card itself, not a folder inside it.")); done(false) } else { a.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION); Places.refresh(); a.changed(emptySet()); done(true) } } else done(false) }) done(false)
        }
    }

    fun rename(n: Node) {
        if (n.fs is ArcFs) return; val s = Sheet(a, t("غيّر الاسم", "Rename")); val f = Field(a, "", n.name); s.put(f); lateinit var b: LinearLayout
        fun go() { val x = f.value.trim(); if (x == n.name) { s.dismiss(); return }; if (!n.fs.fits(x)) { f.error(t("الاسم ده مش مقبول.", "That name can't be used.")); return }
            val run = { s.busy(true); later({ n.fs.stat(join(n.parent, x)).let { it != null && !x.equals(n.name, true) } }, { s.busy(false); f.error(Words.fail(it, n.name)) }) { there -> s.busy(false); if (there) f.error(t("الاسم ده موجود هنا.", "That name is already here.")) else { s.dismiss(); if (Places.starred(n.loc)) { Places.star(n.loc, false); Places.star(n.loc.up.child(x), true) }; Jobs.start(Run(RenameAll(listOf(n.loc to x)), R.drawable.ic_edit, t("بغيّر الاسم", "Renaming")) { t("الاسم بقى ${iso(x)}", "Renamed to ${iso(x)}") }) } } }
            if (!n.dir && extOf(x) != n.ext && n.ext.isNotEmpty()) a.ask(t("تغيّر نوع الملف؟", "Change the file's kind?"), t("آخر الاسم هيتغير من ${iso("." + n.ext)}، وممكن البرامج ما تعرفش تفتحه بعدها.", "The ending ${iso("." + n.ext)} will change, and apps may not open it afterwards."), t("غيّره", "Change it")) { run() } else run() }
        f.onDone = ::go; b = a.button(t("احفظ", "Save")) { go() }; s.put(b).show(); f.focus(!n.dir)
    }
    fun make(at: Loc, file: Boolean, after: (Loc) -> Unit = {}) {
        val s = Sheet(a, if (file) t("ملف نص جديد", "New text file") else t("فولدر جديد", "New folder")); val f = Field(a, "", if (file) t("ملف جديد.txt", "New file.txt") else "", hint = t("اسم الفولدر", "Folder name")); s.put(f)
        fun go() { val x = f.value.trim(); if (x.isEmpty() || !at.fs.fits(x)) { f.error(t("اكتب اسم مقبول.", "Type a name that can be used.")); return }; s.busy(true)
            later({ if (at.fs.stat(at.child(x).path) != null) throw Fail(Why.EXISTS, x); if (file) at.fs.write(at.child(x).path).close() else at.fs.mkdir(at.child(x).path) }, { s.busy(false); if (it.why == Why.DENIED && it.note == "card") { s.dismiss(); door(at.path) } else if (Places.closed(at)) { s.dismiss(); closed(at) } else f.error(Words.fail(it, x)) }) { s.busy(false); s.dismiss(); val l = at.child(x); a.changed(setOf(at, l)); after(l) } }
        f.onDone = ::go; s.put(a.button(t("اعمله", "Create")) { go() }).show(); f.focus(file)
    }

    /** New names for many files, seen before anything changes. */
    fun renameAll(l: List<Node>) {
        if (l.size == 1) return rename(l[0]); val s = Sheet(a, t("غيّر أسماء ${things(l.size.toLong())}", "Rename ${things(l.size.toLong())}")); var kind = 0; var case = 0; val box = a.col(); val see = a.col(gap = 8); val same = l.map { it.parent }.distinct().size == 1; var there: kotlin.collections.Set<String> = emptySet(); var plan: List<Pair<Node, String?>> = emptyList()
        val pattern = Field(a, t("الاسم الجديد", "New name"), t("صورة {n}", "Photo {n}")); val start = Field(a, t("ابدأ العدّ من", "Start counting from"), "1", number = true); val find = Field(a, t("دوّر على", "Find")); val swap = Field(a, t("وحط مكانها", "Replace with")); val before = Field(a, t("ضيف قبل الاسم", "Add before the name")); val after = Field(a, t("ضيف بعد الاسم", "Add after the name")); val go = a.button(t("غيّر الأسماء", "Rename")) { s.dismiss(); Jobs.start(Run(RenameAll(plan.mapNotNull { (n, x) -> x?.let { n.loc to it } }), R.drawable.ic_edit, t("بغيّر الأسماء", "Renaming")) { j -> t("اتغيّر اسم ${things(j.made.size.toLong())}", "Renamed ${things(j.made.size.toLong())}") }) }
        fun draw() { val r = when (kind) { 0 -> NameRule(pattern = pattern.value.ifBlank { "{name}" }, start = start.value.toIntOrNull() ?: 1, digits = ((start.value.toIntOrNull() ?: 1) + l.size - 1).toString().length); 1 -> NameRule(find = find.value, swap = swap.value); 2 -> NameRule(before = before.value, after = after.value); else -> NameRule(case = case + 1) }; plan = r.plan(l, there); see.removeAllViews(); val bad = plan.count { it.second == null }; for ((n, x) in plan.take(4)) see.put(a.row(a.text(n.name, 13, K.SOFT, 400, 1).free().grow(), a.icon(R.drawable.ic_back, 15, K.DIM).apply { scaleX = if (App.arabic) 1f else -1f }, a.text(x ?: t("مش هينفع", "Can't be used"), 13.5, K.TEXT, 500, 1).free().grow(), gap = 8), top = 7); if (bad > 0) see.put(a.text(t("$bad منهم الاسم الجديد متكرر أو مش مقبول، وهيفضلوا زي ما هم.", "$bad of them would repeat a name or can't be used, and will stay as they are."), 13, K.TEXT, 500), top = 9); go.enabledLook(plan.any { it.second != null && it.second != it.first.name }) }
        val tabs = Wrap(a); fun form() { box.removeAllViews(); when (kind) { 0 -> { box.put(pattern); val w = Wrap(a); for ((k, x) in listOf(t("رقم", "Number") to "{n}", t("الاسم القديم", "Old name") to "{name}", t("التاريخ", "Date") to "{date}", t("الساعة", "Time") to "{time}")) w.addView(a.chip(k, res = R.drawable.ic_plus) { val e = pattern.edit; val p = e.selectionStart.coerceAtLeast(0); e.text.insert(p, x) }); box.put(w, top = 9); box.put(start, top = 11) }; 1 -> { box.put(find); box.put(swap, top = 11) }; 2 -> { box.put(before); box.put(after, top = 11) }; else -> { val w = Wrap(a); for ((i, x) in listOf("abc", "ABC", "Abc").withIndex()) w.addView(a.chip(x, case == i) { case = i; form(); draw() }); box.put(w) } }
            tabs.removeAllViews(); for ((i, x) in listOf(t("اسم ورقم", "Name and number"), t("بدّل كلمة", "Swap a word"), t("ضيف", "Add"), t("حروف", "Letters")).withIndex()) tabs.addView(a.chip(x, kind == i) { kind = i; form(); draw() }) }
        for (f in listOf(pattern, start, find, swap, before, after)) f.onChange = { draw() }; form(); s.put(tabs).put(box).put(see.apply { background = round(K.BG, a.dp(16).toFloat()); pad(13, 11) }).put(go).show(); draw(); if (same) later({ l[0].fs.list(l[0].parent).map { it.name.lowercase() }.toSet() }) { there = it; draw() }
    }

    fun share(l: List<Node>) {
        if (l.any { it.fs.id == "vault" }) { a.snack(t("طلّع الملف من الخزنة الأول عشان تبعته.", "Take it out of the vault first to send it.")); return }
        if (l.any { it.dir }) { a.ask(t("الفولدر لازم يتضغط الأول", "Folders are packed first"), t("البرامج التانية بتستلم ملفات بس، فهعمل ملف مضغوط وتبعته.", "Other apps only take files, so a zip is made and sent."), t("اضغط وابعت", "Pack and send"), res = R.drawable.ic_archive) { val to = Loc(Places.phone, File(Places.room, "send").apply { deleteRecursively(); mkdirs() }.path); val name = safeName((if (l.size == 1) l[0].name else t("ملفات", "Files")) + ".zip"); Jobs.start(Run(Packing(l.map { it.loc }, File(to.path, name), Pack.ZIP, 5, null, Places.phone), R.drawable.ic_archive, t("بضغط ${iso(name)}", "Packing ${iso(name)}"), true, { r -> if (r.job.phase == Phase.DONE) to.child(name).stat()?.let { send(listOf(it)) } }) { "" }) }; return }
        send(l)
    }
    private fun send(l: List<Node>) { try { a.startActivity(Intent.createChooser(Files.send(l), null)) } catch (e: Exception) { a.snack(t("مفيش برنامج يستلم الملف ده.", "No app can take this file.")) } }
    fun with(n: Node, type: String = Files.mime(n.name)) { if (n.fs.id == "vault") { a.snack(t("طلّع الملف من الخزنة الأول عشان تفتحه ببرنامج تاني.", "Take it out of the vault first to open it with another app.")); return }; val i = Files.view(n, type); if (a.packageManager.queryIntentActivities(i, 0).none { it.activityInfo.packageName != a.packageName }) { if (type != "*/*") return kinds(n); a.snack(t("مفيش برنامج على الموبايل يفتح النوع ده.", "No app on this phone opens this kind.")); return }
        try { a.startActivity(Intent.createChooser(i, null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(a, OpenActivity::class.java)))) } catch (e: Exception) { a.snack(t("مفيش برنامج على الموبايل يفتح النوع ده.", "No app on this phone opens this kind.")) } }
    /** For a file that no app claims: open it as something else. */
    fun kinds(n: Node) { a.choose(t("افتحه على إنه إيه؟", "Open it as what?"), t("مفيش برنامج على الموبايل بيقول إنه بيفتح ${iso(n.name)}.", "No app on this phone says it opens ${iso(n.name)}."), listOf(Choice(R.drawable.ic_doc, t("نص", "Text")) { a.push(TextPage(a, n)) }, Choice(R.drawable.ic_hex, t("محتواه الخام", "Raw contents")) { a.push(HexPage(a, n)) }, Choice(R.drawable.ic_archive, t("ملف مضغوط", "An archive")) { inside(n) }, Choice(R.drawable.ic_out, t("كل البرامج", "Every app")) { with(n, "*/*") })) }

    /** Opens a file the way it is best seen. [mates] are the files around it, to go through with a swipe. */
    fun open(n: Node, mates: List<Node> = listOf(n), from: android.graphics.RectF? = null) {
        when (Type.of(n)) {
            Type.IMAGE -> if (n.ext in setOf("psd", "tif", "tiff", "svg")) with(n) else mates.filter { Type.of(it) == Type.IMAGE }.let { a.push(PicPage(a, it.ifEmpty { listOf(n) }, maxOf(0, it.indexOf(n))), from) }
            Type.VIDEO, Type.AUDIO -> a.push(PlayPage(a, mates.filter { Type.of(it) == Type.of(n) }.ifEmpty { listOf(n) }, n), from)
            Type.PDF -> a.push(PdfPage(a, n), from); Type.TEXT, Type.CODE -> a.push(TextPage(a, n), from)
            Type.ARCHIVE -> inside(n); Type.APK -> apk(n)
            else -> if (n.ext == "csv" || n.ext == "tsv") a.push(TextPage(a, n), from) else with(n)
        }
    }
    fun apk(n: Node) {
        val s = Sheet(a, t("ملف تطبيق", "App file")); val box = a.col(); s.put(box); s.show(); s.busy(true); s.locked = false
        later({ k -> val f = Near.get(n, k); val pm = a.packageManager; val i = pm.getPackageArchiveInfo(f.path, 0); val ai = i?.applicationInfo?.apply { sourceDir = f.path; publicSourceDir = f.path }; val had = i?.packageName?.let { try { pm.getPackageInfo(it, 0).versionName } catch (e: Exception) { null } }; Triple(ai?.loadIcon(pm), listOf(ai?.loadLabel(pm)?.toString() ?: n.name, i?.versionName ?: "", i?.packageName ?: ""), had) }, { s.busy(false); box.put(a.text(Words.fail(it, n.name), 14, K.SOFT)) }) { (ic, w, had) ->
            s.busy(false); val im = android.widget.ImageView(a).apply { setImageDrawable(ic ?: a.getDrawable(R.drawable.ic_apk)); layoutParams = LinearLayout.LayoutParams(a.dp(54), a.dp(54)) }
            box.put(a.row(im, a.col(a.text(w[0], 17, K.TEXT, 600, 2).free(), a.text(listOf(if (w[1].isEmpty()) "" else t("إصدار ${iso(w[1])}", "Version ${iso(w[1])}"), size(n.size)).filter { it.isNotEmpty() }.joinToString("  ·  "), 13, K.SOFT), gap = 3).grow(), gap = 14)); if (had != null) box.put(a.text(t("متثبّت عندك دلوقتي إصدار ${iso(had)}.", "Version ${iso(had)} is installed now."), 13.5, K.SOFT), top = 10)
            box.put(a.button(t("ثبّت", "Install"), res = R.drawable.ic_download) { s.dismiss(); if (n.ext == "apk") try { a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Files.uri(n.loc), "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } catch (e: Exception) { a.snack(t("الموبايل ما رضيش يفتح صفحة التثبيت.", "The phone wouldn't open its install page.")) } else with(n) }, top = 16)
            box.put(a.menu(listOf(Choice(R.drawable.ic_archive, t("شوف اللي جواه", "Look inside")) { s.dismiss(); inside(n) }, Choice(R.drawable.ic_share, t("ابعته", "Send it")) { s.dismiss(); share(listOf(n)) })), top = 12) }
    }

    // Archives
    /** Walks into an archive as if it were a folder. Asks for the password when there is one. */
    fun inside(n: Node, password: String? = null, wrong: Boolean = false) {
        if (n.fs is ArcFs && n.size > 500L shl 20) { a.snack(t("فكّه الأول وبعدين افتحه.", "Take it out first, then open it.")); return }
        val s = Sheet(a, iso(n.name)); val b = Bar(a); s.put(a.text(t("بفتح الملف المضغوط", "Opening the archive"), 14, K.SOFT)); s.put(b); s.show(); s.busy(true); s.locked = false; var k: Task? = null; s.onClose { k?.stop() }
        k = later({ x -> val f = Near.get(n, x) { v -> ui.post { b.at = v } }; val arc = Arc.open(f, password); if (arc.locked) { if (password == null) throw Fail(Why.PASSWORD, n.path).also { arc.close() }; arc.entries.filter { it.locked && !it.dir }.minByOrNull { it.size }?.let { e -> try { arc.extract({ it === e }) { object : java.io.OutputStream() { override fun write(b: Int) {}; override fun write(b: ByteArray, o: Int, l: Int) { x.check() } } } } catch (z: Fail) { arc.close(); throw if (z.why == Why.DAMAGED) Fail(Why.PASSWORD, n.path, z) else z } } }; ArcFs(n.loc, arc, File(Places.room, "arc")).also { Keys[it.id] = password; Places.keep(it) } }, { k = null; s.dismiss(); if (it.why == Why.PASSWORD) secret(n, password != null || wrong) else a.snack(Words.fail(it, n.name)) }) { fs -> k = null; s.dismiss(); (a as? MainActivity)?.go(Loc(fs, "/")) ?: a.push(ArcPage(a, Loc(fs, "/"))) }
    }
    /** Passwords of archives that are open now. They are never written down. */
    object Keys { private val m = java.util.concurrent.ConcurrentHashMap<String, String>(); operator fun get(k: String): String? = m[k]; operator fun set(k: String, v: String?) { if (v == null) m.remove(k) else m[k] = v } }
    private fun secret(n: Node, wrong: Boolean, go: (String) -> Unit = { inside(n, it) }) { val s = Sheet(a, t("محتاج كلمة سر", "It needs a password"), iso(n.name)); val f = Field(a, t("كلمة السر", "Password"), secret = true); s.put(f); if (wrong) f.error(t("كلمة السر غلط، أو الملف تالف.", "The password is wrong, or the file is damaged.")); fun ok() { if (f.value.isEmpty()) return; s.dismiss(); go(f.value) }; f.onDone = ::ok; s.put(a.button(t("افتح", "Open"), res = R.drawable.ic_unlock) { ok() }).show(); f.focus() }
    /** Takes chosen things out of an open archive. */
    fun out(fs: ArcFs, l: List<Loc>, to: Loc) { val pw = Keys[fs.id]; val base = if (l.size == 1 && l[0].path == "/") "" else l[0].up.path.trim('/'); val want = if (l.any { it.path == "/" }) null else l.map { it.path.trim('/') }.toSet(); val where = iso(Places.title(to))
        Jobs.start(Run(Unpack({ Arc.open(fs.arc.file, pw) }, to, base, want, null, Places.bin), R.drawable.ic_archive, t("بفك لـ $where", "Unpacking to $where")) { j -> t("اتفك ${files(j.filesDone)} في $where", "Unpacked ${files(j.filesDone)} to $where") }) }
    fun unpack(n: Node, password: String? = null) {
        val stem = splitName(n.name).first.replace(Regex("(?i)\\.part0*1$"), ""); val run = { to: Loc, into: String? -> later({ k -> val f = Near.get(n, k); Arc.open(f, password).use { arc -> if (arc.locked && password == null) throw Fail(Why.PASSWORD) }; f }, { if (it.why == Why.PASSWORD) secret(n, password != null) { p -> unpack(n, p) } else a.snack(Words.fail(it, n.name)) }) { f -> val where = iso(into ?: Places.title(to)); Jobs.start(Run(Unpack({ Arc.open(f, password) }, to, "", null, into, Places.bin), R.drawable.ic_archive, t("بفك ${iso(n.name)}", "Unpacking ${iso(n.name)}")) { j -> t("اتفك ${files(j.filesDone)} في $where", "Unpacked ${files(j.filesDone)} to $where") }) }; Unit }
        a.choose(t("تفكه فين؟", "Unpack where?"), iso(n.name), listOf(Choice(R.drawable.ic_folderplus, t("في فولدر باسم ${iso(stem)}", "In a folder named ${iso(stem)}")) { run(n.loc.up, stem) }, Choice(R.drawable.ic_folder, t("هنا على طول", "Right here")) { run(n.loc.up, null) }, Choice(R.drawable.ic_foldergo, t("اختار مكان", "Choose a place")) { folder(t("فك هنا", "Unpack here"), n.loc.up) { run(it, stem) } }))
    }
    fun pack(l: List<Node>) {
        val s = Sheet(a, t("اعمل ملف مضغوط", "Make an archive"), if (l.size == 1) iso(l[0].name) else things(l.size.toLong())); val at = l[0].loc.up; var kind = Pack.ZIP; var level = 5; val f = Field(a, t("الاسم", "Name"), if (l.size == 1) (if (l[0].dir) l[0].name else splitName(l[0].name).first) else Places.title(at)); val pw = Field(a, t("كلمة سر (لو عاوز)", "Password (if you want one)"), secret = true); val k = Wrap(a); val v = Wrap(a); val lock = a.text(t("احفظها كويس: من غيرها محدش يقدر يفتح الملف.", "Keep it well: nobody can open the file without it."), 13, K.SOFT)
        fun draw() { k.removeAllViews(); for (x in Pack.entries) k.addView(a.chip(x.ext.uppercase(), x == kind) { kind = x; draw() }); v.removeAllViews(); for ((n, w) in listOf(1 to t("أسرع", "Faster"), 5 to t("متوسط", "Balanced"), 9 to t("أصغر", "Smaller"))) v.addView(a.chip(w, n == level) { level = n; draw() }); v.visibility = if (kind == Pack.TAR) View.GONE else View.VISIBLE; val c = kind == Pack.ZIP || kind == Pack.SEVEN; pw.visibility = if (c) View.VISIBLE else View.GONE; lock.visibility = if (c && pw.value.isNotEmpty()) View.VISIBLE else View.GONE }
        pw.onChange = { lock.visibility = if (pw.value.isNotEmpty()) View.VISIBLE else View.GONE }; draw()
        fun go(to: Loc) { val b = f.value.trim(); val name = "$b.${kind.ext}"; if (b.isEmpty() || !to.fs.fits(name)) { f.error(t("اكتب اسم مقبول.", "Type a name that can be used.")); return }; val p = pw.value.takeIf { it.isNotEmpty() && (kind == Pack.ZIP || kind == Pack.SEVEN) }; s.dismiss(); later({ freeName(name) { to.fs.stat(to.child(it).path) != null } }) { x -> Jobs.start(Run(Packing(l.map { it.loc }, File(to.child(x).path), kind, level, p, Places.phone), R.drawable.ic_archive, t("بضغط ${iso(x)}", "Packing ${iso(x)}")) { t("${iso(x)} جاهز", "${iso(x)} is ready") }) } }
        s.put(f).put(k).put(v).put(pw).put(lock).put(a.button(t("اضغط", "Pack"), res = R.drawable.ic_archive) { if (near(at)) go(at) else folder(t("احفظه هنا", "Save it here"), Places.volumes[0].top) { go(it) } }).show()
    }
    private fun zip(fs: ArcFs): Boolean { val ok = fs.arc.kind == "zip" && near(fs.outer); if (!ok) a.snack(t("التعديل جوه الملف المضغوط شغال مع ZIP بس. فكّه وعدّل فيه.", "Only ZIP archives can be changed in place. Unpack it to change it.")); return ok }
    private fun edited(fs: ArcFs): (Run) -> Unit = { r -> if (r.job.phase == Phase.DONE) fs.outer.stat()?.let { n -> (a as? MainActivity)?.back(fs); inside(n, Keys[fs.id]) } }
    private fun intoZip(fs: ArcFs, l: List<Loc>, at: String) { if (!zip(fs)) return; Jobs.start(Run(ZipEdit(fs.arc.file, Places.phone, Keys[fs.id], emptyList(), l, at.trim('/'), Places.bin), R.drawable.ic_archive, t("بضيف لـ ${iso(fs.outer.name)}", "Adding to ${iso(fs.outer.name)}"), after = edited(fs)) { t("اتضافوا، والنسخة القديمة في السلة", "Added. The old version is in the bin") }) }
    private fun outOfZip(fs: ArcFs, l: List<Node>) { if (!zip(fs)) return; a.ask(t("تشيلهم من الملف المضغوط؟", "Take them out of the archive?"), t("النسخة القديمة كلها هتروح السلة، فتقدر ترجع لها.", "The whole old version goes to the bin, so you can go back to it."), t("شيلهم", "Remove"), res = R.drawable.ic_bin) { Jobs.start(Run(ZipEdit(fs.arc.file, Places.phone, Keys[fs.id], l.map { it.path.trim('/') }, emptyList(), "", Places.bin), R.drawable.ic_archive, t("بعدّل ${iso(fs.outer.name)}", "Changing ${iso(fs.outer.name)}"), after = edited(fs)) { t("اتشالوا، والنسخة القديمة في السلة", "Removed. The old version is in the bin") }) } }

    fun folder(label: String, start: Loc, f: (Loc) -> Unit) = a.push(FolderPage(a, label, start, f))
    fun copy(s: String, said: String) { a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", s)); if (Build.VERSION.SDK_INT < 33) a.snack(said, ms = 2500) }

    fun about(l: List<Node>) {
        val n = l[0]; val one = l.size == 1; val s = Sheet(a, if (one) iso(n.name) else things(l.size.toLong())); val box = a.col(); s.put(box)
        fun line(k: String, v: String, act: (() -> Unit)? = null): android.widget.TextView { val x = a.text(v, 14.5, K.TEXT, 500).free(); val r = a.row(a.text(k, 13.5, K.SOFT).apply { layoutParams = LinearLayout.LayoutParams(a.dp(98), -2) }, x.grow(), gap = 8).pad(4, 9); r.gravity = Gravity.TOP; if (act != null) { x.ltr(); r.background = a.press(K.CLEAR, 12); r.tap(null, act) }; box.put(r); return x }
        if (one) box.put(Icon1(a, n).apply { layoutParams = LinearLayout.LayoutParams(a.dp(92), a.dp(92)).apply { gravity = Gravity.CENTER_HORIZONTAL } })
        if (one) line(t("النوع", "Kind"), if (n.dir) t("فولدر", "Folder") else kind(n)); val sz = line(t("الحجم", "Size"), if (one && !n.dir) size(n.size) + "  (" + java.text.NumberFormat.getInstance(java.util.Locale.ENGLISH).format(n.size) + t(" بايت)", " bytes)") else t("بحسب", "Measuring")); val inn = if (!one || n.dir) line(t("جواه", "Holds"), "…") else null
        if (one) { line(t("التاريخ", "Date"), date(n.time, true).ifEmpty { t("مش معروف", "unknown") }); line(t("المكان", "Place"), if (n.fs === Places.phone) n.path else Places.title(n.loc.up) + "  ·  " + n.path) { copy(n.path, t("المسار اتنسخ", "The path is copied")) } }
        var k: Task? = null; if (inn != null) { var f = 0L; var d = 0L; var b = 0L; var at = 0L; k = later({ x -> fun go(m: Node) { x.check(); if (!m.dir) { f++; b += m.size } else { d++; if (!m.link) try { m.fs.list(m.path).forEach { go(it) } } catch (e: java.io.IOException) { x.check() } }; val now = System.currentTimeMillis(); if (now - at > 200) { at = now; val q = Triple(f, d, b); ui.post { sz.text = size(q.third); inn.text = files(q.first) } } }; l.forEach { go(it) } }) { sz.text = size(b); val dd = d - l.count { it.dir }; inn.text = files(f) + if (dd > 0) t(" و", " and ") + folders(dd) else "" } }
        if (one && !n.dir) { more(n) { x, y -> line(x, y) }
            val h = a.col(); box.put(a.button(t("احسب بصمة الملف", "Work out its checksum"), false, R.drawable.ic_hash) { h.removeAllViews(); val br = Bar(a); h.put(br, top = 10); k = later({ x -> listOf("MD5", "SHA-1", "SHA-256").mapIndexed { i, m -> m to hash(n.fs, n.path, m, { x.check() }) { v -> ui.post { br.at = (i + v / maxOf(1f, n.size.toFloat())) / 3 } } } }, { h.removeAllViews(); h.put(a.text(Words.fail(it, n.name), 13, K.SOFT), top = 8) }) { r -> h.removeAllViews(); for ((m, v) in r) h.put(a.col(a.text(m, 12.5, K.SOFT, 500), a.text(v, 13, K.TEXT).ltr(), gap = 2).apply { background = a.press(K.CLEAR, 12); pad(4, 7); tap(m) { copy(v, t("اتنسخت", "Copied")) } }, top = 4) } }, top = 12); box.put(h) }
        s.onClose { k?.stop() }; s.show()
    }
    private fun kind(n: Node) = (when (Type.of(n)) { Type.IMAGE -> t("صورة", "Picture"); Type.VIDEO -> t("فيديو", "Video"); Type.AUDIO -> t("صوت", "Audio"); Type.PDF -> "PDF"; Type.WORD -> t("مستند", "Document"); Type.SHEET -> t("جدول", "Spreadsheet"); Type.SLIDES -> t("عرض", "Slides"); Type.TEXT -> t("نص", "Text"); Type.CODE -> t("كود", "Code"); Type.ARCHIVE -> t("ملف مضغوط", "Archive"); Type.APK -> t("تطبيق", "App"); Type.DRAWING -> t("رسم هندسي", "Drawing"); Type.BOOK -> t("كتاب", "Book"); Type.FONT -> t("خط", "Font"); else -> t("ملف", "File") }).let { if (n.ext.isEmpty() || it == "PDF") it else "$it  (${n.ext.uppercase()})" }
    private fun more(n: Node, add: (String, String) -> Unit) { if (!near(n.loc)) return; when (Type.of(n)) {
        Type.IMAGE -> later({ val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }; android.graphics.BitmapFactory.decodeFile(n.path, o); val e = try { android.media.ExifInterface(n.path) } catch (x: Exception) { null }; Triple(o.outWidth, o.outHeight, listOfNotNull(e?.getAttribute("Make"), e?.getAttribute("Model")).joinToString(" ")) }) { (w, h, m) -> if (w > 0) add(t("المقاس", "Pixels"), "\u2066$w × $h\u2069"); if (m.isNotBlank()) add(t("الكاميرا", "Camera"), m) }
        Type.VIDEO, Type.AUDIO -> later({ val r = android.media.MediaMetadataRetriever(); try { r.setDataSource(n.path); listOf(9, 18, 19, 7, 2).map { r.extractMetadata(it) } } finally { r.release() } }) { m -> m[0]?.toLongOrNull()?.let { add(t("المدة", "Length"), clock(it)) }; if (m[1] != null && m[2] != null) add(t("المقاس", "Pixels"), "\u2066${m[1]} × ${m[2]}\u2069"); if (m[3] != null) add(t("العنوان", "Title"), m[3]!!); if (m[4] != null) add(t("الفنان", "Artist"), m[4]!!) }
        else -> {} } }

    fun pin(n: Node) { val m = a.getSystemService(ShortcutManager::class.java); if (!m.isRequestPinShortcutSupported) { a.snack(t("الشاشة الرئيسية بتاعتك مش بتقبل اختصارات.", "Your home screen doesn't take shortcuts.")); return }; val b = android.graphics.Bitmap.createBitmap(216, 216, android.graphics.Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b); c.drawColor(0xFF1B1D20.toInt()); Art(a).node(c, n, 58f, 58f, 100f)
        m.requestPinShortcut(ShortcutInfo.Builder(a, "f" + n.key.hashCode()).setShortLabel(Places.known(n.loc) ?: n.name).setIcon(Icon.createWithAdaptiveBitmap(b)).setIntent(Intent(a, MainActivity::class.java).setAction("com.owlfile.app.GO").putExtra("at", n.key)).build(), null) }
    fun star(n: Node) { Places.star(n.loc, !Places.starred(n.loc)); a.stack.forEach { it.changed(emptySet()) }; a.snack(if (Places.starred(n.loc)) t("في المفضلة على الرئيسية", "In favourites, on the home page") else t("اتشال من المفضلة", "Removed from favourites"), ms = 2500) }
    fun hide(n: Node) { val x = if (n.hidden) n.name.trimStart('.') else "." + n.name; if (x.isEmpty()) return; Jobs.start(Run(RenameAll(listOf(n.loc to x)), R.drawable.ic_eyeoff, t("بغيّر الظهور", "Changing")) { if (n.hidden) t("بقى ظاهر", "It shows now") else t("اتخفى. تشوفه لما تظهر الملفات المخفية", "Hidden. It shows when hidden files are on") }) }

    /** Everything else that suits what is chosen. */
    fun menu(l: List<Node>, picker: (() -> Unit)? = null, after: () -> Unit = {}) {
        val n = l[0]; val one = l.size == 1; val arc = n.fs as? ArcFs; val vault = n.fs.id == "vault"; val w = n.fs.writable; val c = ArrayList<Choice>(); fun add(res: Int, s: String, sub: String? = null, f: () -> Unit) = c.add(Choice(res, s, sub) { after(); f() })
        if (picker != null) c.add(Choice(R.drawable.ic_all, t("حدّد", "Select"), null, false, picker))
        if (arc != null) { add(R.drawable.ic_foldergo, t("فك لـ…", "Unpack to…")) { folder(t("فك هنا", "Unpack here"), arc.outer.up) { out(arc, l.map { x -> x.loc }, it) } }; if (one && !n.dir) { add(R.drawable.ic_out, t("افتح ببرنامج تاني", "Open with another app")) { with(n) }; add(R.drawable.ic_share, t("ابعت", "Send")) { share(l) } }; add(R.drawable.ic_bin, t("شيل من الملف المضغوط", "Remove from the archive")) { outOfZip(arc, l) }; add(R.drawable.ic_info, t("التفاصيل", "Details")) { about(l) } }
        else {
            if (picker != null) { add(R.drawable.ic_copy, t("نسخ", "Copy")) { Shelf.put(l, false, true) }; add(R.drawable.ic_cut, t("نقل", "Move")) { Shelf.put(l, true, true) } }
            add(R.drawable.ic_foldergo, t("انسخ أو انقل لـ…", "Copy or move to…")) { folder(t("هنا", "Here"), n.loc.up) { to -> a.choose(t("تعمل إيه في ${iso(Places.title(to))}؟", "What to do in ${iso(Places.title(to))}?"), null, listOf(Choice(R.drawable.ic_copy, t("انسخ هنا", "Copy here")) { put(l.map { it.loc }, to, false) }, Choice(R.drawable.ic_cut, t("انقل هنا", "Move here")) { put(l.map { it.loc }, to, true) })) } }
            if (vault) add(R.drawable.ic_unlock, t("طلّع من الخزنة", "Take out of the vault")) { folder(t("طلّعه هنا", "Put it here"), Places.volumes[0].top) { put(l.map { x -> x.loc }, it, true) } }
            if (picker != null && !vault) add(R.drawable.ic_share, t("ابعت", "Send")) { share(l) }
            if (one && !n.dir && !vault) add(R.drawable.ic_out, t("افتح ببرنامج تاني", "Open with another app")) { with(n) }
            if (w) add(R.drawable.ic_edit, if (one) t("غيّر الاسم", "Rename") else t("غيّر الأسماء كلها", "Rename them all")) { renameAll(l) }
            if (one && Type.of(n) == Type.ARCHIVE && near(n.loc)) add(R.drawable.ic_archive, t("فك الضغط", "Unpack")) { unpack(n) }
            add(R.drawable.ic_archive, t("اعمل ملف مضغوط", "Make an archive")) { pack(l) }
            if (!vault && l.all { Type.of(it) == Type.IMAGE && it.ext !in setOf("svg", "psd", "tif", "tiff") }) add(R.drawable.ic_doc, t("اعملهم ملف PDF", "Make a PDF of them")) { ToPdf.ask(a, l) }
            if (l.size == 2 && l.all { it.dir }) add(R.drawable.ic_compare, t("قارن بينهم", "Compare them")) { a.push(VersusPage(a, l[0].loc, l[1].loc)) }
            if (!vault && near(n.loc)) add(R.drawable.ic_lock, t("انقل للخزنة", "Move to the vault")) { Safebox.into(a, l) }
            if (one && !vault) add(if (Places.starred(n.loc)) R.drawable.ic_starfull else R.drawable.ic_star, if (Places.starred(n.loc)) t("شيل من المفضلة", "Remove from favourites") else t("ضيف للمفضلة", "Add to favourites")) { star(n) }
            if (one && !vault && picker != null) add(R.drawable.ic_pin, if (n in Pins) t("شيل التثبيت", "Unpin") else t("ثبّته فوق الفولدر", "Pin it on top")) { Pins.set(n, n !in Pins); a.stack.forEach { it.changed(emptySet()) } }
            if (one && n.dir && near(n.loc)) { add(R.drawable.ic_pin, t("اختصار على شاشة الموبايل", "Shortcut on the phone's screen")) { pin(n) }; add(R.drawable.ic_rings, t("إيه اللي واكل مساحته", "What takes up its space")) { a.push(HeapPage(a, n.loc)) } }
            if (one && near(n.loc)) add(if (n.hidden) R.drawable.ic_eye else R.drawable.ic_eyeoff, if (n.hidden) t("اظهره", "Unhide") else t("اخفيه", "Hide")) { hide(n) }
            if (picker != null && w) add(R.drawable.ic_bin, if (Places.bin(n.loc) != null) t("للسلة", "To the bin") else t("امسح", "Delete")) { bin(l) }
            if (w && Places.bin(n.loc) != null) add(R.drawable.ic_binx, t("امسح نهائي", "Delete for good")) { forever(l) }
            add(R.drawable.ic_info, t("التفاصيل", "Details")) { about(l) }
        }
        a.choose(if (one) iso(n.name) else things(l.size.toLong()), if (one) (if (n.dir) date(n.time) else size(n.size) + "  ·  " + date(n.time)) else size(l.sumOf { it.size }), c)
    }
    /** The buttons under a selection. */
    fun bar(l: List<Node>, list: FilesView? = null, clear: () -> Unit): List<Choice> = if (l[0].fs is ArcFs) listOf(Choice(R.drawable.ic_foldergo, t("فك لـ", "Unpack")) { val fs = l[0].fs as ArcFs; clear(); folder(t("فك هنا", "Unpack here"), fs.outer.up) { out(fs, l.map { x -> x.loc }, it) } }, Choice(R.drawable.ic_copy, t("نسخ", "Copy")) { Shelf.put(l, false, true); clear() }, Choice(R.drawable.ic_bin, t("شيل", "Remove")) { bin(l, clear) }, Choice(R.drawable.ic_more, t("المزيد", "More")) { menu(l) { clear() } })
        else listOf(Choice(R.drawable.ic_copy, t("نسخ", "Copy")) { Shelf.put(l, false, true); clear() }, Choice(R.drawable.ic_cut, t("نقل", "Move")) { Shelf.put(l, true, true); clear() }, Choice(R.drawable.ic_bin, if (Places.bin(l[0].loc) != null) t("للسلة", "Bin") else t("امسح", "Delete")) { bin(l, clear) }, Choice(R.drawable.ic_share, t("ابعت", "Send")) { share(l) }, Choice(R.drawable.ic_more, t("المزيد", "More")) { menu(l) { clear() } })
}
