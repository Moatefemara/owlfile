package com.owlfile.app

import android.content.ContentResolver
import android.content.Intent
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.*
import android.widget.*
import com.owlfile.core.*
import java.io.File
import java.io.InputStream

class MainActivity : Host() {
    private val home by lazy { HomePage(this) }; val files by lazy { FilesPage(this) }; private val tools by lazy { ToolsPage(this) }; private var tab = 0; private var splash: View? = null; private var asking = false; private var left = 0L
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); val cold = b == null && intent?.action != "again"
        if (Places.allowed()) begin() else swap(Welcome(this) { begin() })
        if (cold && !Ease.still) { val s = Splash(this) { splash?.let { base.removeView(it) }; splash = null; hello() }; splash = s; base.addView(s, FrameLayout.LayoutParams(-1, -1)) } else ui.post { hello() }
    }
    private fun begin() { ui.postDelayed({ Widget.draw(App.me) }, 1500); if (stack.firstOrNull() is Welcome) { Places.refresh(); stack.clear(); stage.removeAllViews() }; swap(home); tab = 0; Chores.daily(); goto(intent) }
    /** What is said once, after the app is on the screen. */
    private fun hello() { if (!Places.allowed()) return; if (Jobs.cut().isNotEmpty()) unfinished() }
    private fun goto(i: Intent?) {
        if (i == null || i.action != "com.owlfile.app.GO" && i.action != Intent.ACTION_VIEW || !Places.allowed()) return; val at = i.getStringExtra("at"); val g = i.getStringExtra("go"); intent = Intent(this, MainActivity::class.java)
        when { at != null -> later({ Places.loc(at)?.stat() }, { snack(Words.fail(it)) }) { n -> if (n == null) snack(t("المكان ده مش موجود دلوقتي.", "That place isn't here now.")) else if (n.dir) go(n.loc) else Acts(this).open(n) }
            g == "search" -> push(FindPage(this, null)); g == "downloads" -> go(Loc(Places.phone, Places.main + "/Download")); g == "storage" -> push(HeapPage(this, Places.volumes[0].top)); g == "bin" -> push(BinPage(this)); g == "clean" -> push(CleanPage(this)); g == "files" -> go(files.let { it.view; it.now().loc })
            i.data != null -> { val id = try { android.provider.DocumentsContract.getDocumentId(i.data) } catch (e: Exception) { null }; if (id != null && id.startsWith("primary:")) go(Loc(Places.phone, (Places.main + "/" + id.substringAfter(':')).trimEnd('/'))) } }
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); intent = i; goto(i) }
    /** Opens a folder in the files page, from wherever this was asked. */
    fun go(l: Loc, flash: String? = null) { val was = tab; tab = 1; if (now !== files) swap(files, if ((was < 1) != App.arabic) 1 else -1); files.go(l, flash); drawTab() }
    /** Walks out of a place that is no longer there. */
    fun back(fs: Fs) { files.tabs.forEach { it.leave(fs) } }
    override fun place(): Loc? = if (stack.isNotEmpty() && now === files) files.now().loc.takeIf { (it.fs.writable || it.fs is ArcFs) && Places.volumeOf(it)?.open != false } else null
    override fun out() { if (tab != 0 && now !is Welcome) { val d = if (App.arabic) 1 else -1; tab = 0; swap(home, d); drawTab() } else moveTaskToBack(true) }

    private var marks: List<Pair<ImageView, TextView>> = emptyList(); private var rail: Rail? = null
    /** The places gone to most, one hold away from anywhere. */
    private fun jump() { val l = ArrayList<Choice>(); val had = HashSet<String>(); fun add(k: String, res: Int) { val x = Places.loc(k.takeIf { it.startsWith("file|") } ?: return) ?: return; if (had.add(k) && File(x.path).isDirectory) l.add(Choice(res, Places.title(x), Places.title(x.up)) { go(x) }) }; for (v in Places.volumes) if (v.open && had.add(v.top.key)) l.add(Choice(v.icon, v.title) { go(v.top) }); Places.stars.forEach { add(it, R.drawable.ic_starfull) }; Places.ways.take(8).forEach { add(it, R.drawable.ic_clock) }; add("file|" + Places.main + "/Download", R.drawable.ic_download); add("file|" + Places.main + "/DCIM", R.drawable.ic_image); choose(t("روح لـ", "Go to"), null, l) }
    override fun nav(): View {
        val l = listOf(Triple(R.drawable.ic_home, t("الرئيسية", "Home")) { home as Screen }, Triple(R.drawable.ic_folder, t("ملفاتي", "Files")) { files as Screen }, Triple(R.drawable.ic_tools, t("الأدوات", "Tools")) { tools as Screen }); val m = ArrayList<Pair<ImageView, TextView>>(); val to = { i: Int -> val d = if ((i > tab) != App.arabic) 1 else -1; tab = i; swap(l[i].third(), d); drawTab() }; val row = Rail(this, l.size, { tab }, to); rail = row
        val low = resources.configuration.screenHeightDp < 480
        for ((i, x) in l.withIndex()) { val ic = icon(x.first, 23); val tx = text(x.second, if (low) 13 else 12, K.TEXT, 500, 1).mid(); m.add(ic to tx); row.addView(LinearLayout(this).apply { orientation = if (low) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL; gravity = Gravity.CENTER; addView(ic, LinearLayout.LayoutParams(dp(23), dp(23))); addView(tx, LinearLayout.LayoutParams(if (low) -2 else -1, -2).apply { if (low) marginStart = dp(9) else topMargin = dp(4) }); minimumHeight = dp(if (low) 44 else 58); background = press(K.CLEAR, 20); tap(x.second) { if (tab == i) { if (i == 1) files.now().list.top() } else to(i) }; if (i == 1) setOnLongClickListener { buzz(true); jump(); true }; springy() }, LinearLayout.LayoutParams(0, -2, 1f)) }
        marks = m; drawTab(); return row.apply { setPadding(dp(14), dp(2), dp(14), dp(4)); setBackgroundColor(K.BG) }
    }
    private fun drawTab() { rail?.move(); for ((i, m) in marks.withIndex()) { val on = i == tab; m.first.imageTintList = android.content.res.ColorStateList.valueOf(if (on) K.TEXT else K.DIM); m.second.setTextColor(if (on) K.TEXT else K.DIM); m.second.typeface = face(if (on) 600 else 400); m.first.animate().scaleX(if (on) 1.12f else 1f).scaleY(if (on) 1.12f else 1f).setDuration(if (Ease.still) 0 else 220).setInterpolator(Ease.spring); (m.first.parent as View).isSelected = on } }
    override fun jobs() { super.jobs(); if (!asking && Build.VERSION.SDK_INT >= 33 && Jobs.active.isNotEmpty() && !App.prefs.getBoolean("noteAsked", false) && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != 0 && Jobs.active.any { it.job is Transfer }) { asking = true; App.prefs.edit().putBoolean("noteAsked", true).apply(); askFor(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS)) {} } }
    override fun onStart() { super.onStart(); ui.removeCallbacks(shut); if (Places.allowed() && stack.firstOrNull() is Welcome) begin() else if (!Places.allowed() && stack.isNotEmpty() && stack.first() !is Welcome) swap(Welcome(this) { begin() }); Safebox.secure(this) }
    private val shut = Runnable { Safebox.lock(this) }
    override fun onStop() { super.onStop(); if (Places.vault != null) ui.postDelayed(shut, 60_000) }
    override fun onDestroy() { if (isFinishing) Safebox.lock(this); super.onDestroy() }
    override fun recreate() { intent = Intent(this, MainActivity::class.java).setAction("again"); super.recreate() }
}

/** The mark opens its eye, looks, and lets you in through the pupil. */
class Splash(private val a: Host, private val gone: () -> Unit) : FrameLayout(a) {
    private val eye = Eye(a).apply { lively = false; follows = false; lid = 1f }; private val word = a.text("OWLFILE", 25, K.TEXT, 600).ltr().mid().apply { setTextColor(-1); letterSpacing = .3f; alpha = 0f }; private var leaving = false
    init { setBackgroundColor(K.SPLASH); isClickable = true; setOnClickListener { leave() }; val by = ImageView(a).apply { setImageResource(R.drawable.by); adjustViewBounds = true; contentDescription = "by OWLEMAR"; alpha = 0f }
        addView(eye, LayoutParams(a.dp(206), a.dp(199), Gravity.CENTER).apply { bottomMargin = a.dp(38) }); addView(word, LayoutParams(-1, -2, Gravity.CENTER).apply { topMargin = a.dp(100) }); addView(by, LayoutParams(a.dp(170), -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = a.dp(64) })
        post { eye.wake(430) { eye.look(if (App.arabic) .7f else -.7f, .1f); postDelayed({ leave() }, 130) }; Ease.run(330) { word.alpha = it; word.translationY = a.dp(12) * (1 - it); by.alpha = it } } }
    private fun leave() { if (leaving) return; leaving = true; eye.pivotX = eye.width / 2f; eye.pivotY = eye.height / 2f; Ease.run(260, by = android.view.animation.AccelerateInterpolator(1.4f), end = gone) { eye.scaleX = 1 + it * 9; eye.scaleY = eye.scaleX; word.alpha = 1 - it * 2; alpha = 1 - it * it } }
}

/** The one permission the app needs, asked once, with the reason first. */
class Welcome(a: Host, private val go: () -> Unit) : Screen(a) {
    override fun make(): View { val eye = Eye(a); return ScrollView(a).apply { isFillViewport = true; addView(a.col(eye.apply { layoutParams = LinearLayout.LayoutParams(a.dp(190), a.dp(183)).apply { gravity = Gravity.CENTER_HORIZONTAL } }, a.text(t("أهلًا بيك في OWLFILE", "Welcome to OWLFILE"), 23, K.TEXT, 600).mid(), a.text(t("عشان أرتّب ملفاتك وأنقلها لازم أندرويد يسمحلي أوصلها كلها. الإذن ده مرة واحدة، وملفاتك مش بتطلع من الموبايل.", "To arrange and move your files, Android has to let the app reach all of them. It asks once, and your files never leave the phone."), 15.5, K.SOFT).mid(), gap = 18).apply { gravity = Gravity.CENTER; pad(26, 20); put(a.button(t("ادّي الإذن", "Give permission"), res = R.drawable.ic_key) { ask() }, top = 28); if (Build.VERSION.SDK_INT >= 30) put(a.text(t("في الصفحة اللي هتفتح، شغّل المفتاح وارجع هنا.", "On the page that opens, turn the switch on and come back."), 13.5, K.DIM).mid(), top = 14) }) } }
    private fun ask() { if (Build.VERSION.SDK_INT >= 30) { if (!a.startFor(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + a.packageName))) { _, _ -> if (Places.allowed()) go() }) a.startFor(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) { _, _ -> if (Places.allowed()) go() } } else a.askFor(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE, android.Manifest.permission.READ_EXTERNAL_STORAGE)) { if (it) go() else if (!a.shouldShowRequestPermissionRationale(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)) a.startFor(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.packageName))) { _, _ -> if (Places.allowed()) go() } } }
}

/** Files that another app lends for a moment. They can be read, and nothing else. */
class Lent(private val l: List<Uri>) : Fs("lent:" + sha(l.joinToString()).take(12)) {
    private val cr get() = App.me.contentResolver; private val m = LinkedHashMap<String, Uri>(); private val s = HashMap<String, Node>()
    init { for (u in l) { var n = ""; var z = -1L; var d = 0L; try { cr.query(u, null, null, null, null)?.use { c -> if (c.moveToFirst()) { c.getColumnIndex(OpenableColumns.DISPLAY_NAME).let { if (it >= 0) n = c.getString(it) ?: "" }; c.getColumnIndex(OpenableColumns.SIZE).let { if (it >= 0 && !c.isNull(it)) z = c.getLong(it) }; for (k in listOf("last_modified", "date_modified")) c.getColumnIndex(k).let { if (it >= 0 && !c.isNull(it)) d = c.getLong(it).let { v -> if (v < 100_000_000_000L) v * 1000 else v } } } } } catch (e: Exception) { }
        if (n.isEmpty()) n = u.lastPathSegment?.substringAfterLast('/') ?: "file"; n = safeName(n); if (extOf(n).isEmpty()) cr.getType(u)?.let { t -> android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(t)?.let { n = "$n.$it" } }; if (z < 0) z = try { cr.openAssetFileDescriptor(u, "r")?.use { it.length } ?: -1 } catch (e: Exception) { -1 }
        if (z < 0) z = try { cr.openInputStream(u)?.use { i -> val b = ByteArray(65536); var k = 0L; while (true) { val r = i.read(b); if (r < 0) break; k += r }; k } ?: 0 } catch (e: Exception) { 0 }; val p = "/" + freeName(n) { "/$it" in m }; m[p] = u; s[p] = Node(this, p, false, z, d) } }
    override val writable get() = false; val all get() = s.values.toList()
    override fun list(path: String) = all; override fun stat(path: String) = if (path == "/") Node(this, "/", true, 0, 0) else s[path]
    override fun read(path: String, from: Long): InputStream { val i = try { cr.openInputStream(m[path] ?: throw Fail(Why.GONE, path)) } catch (e: SecurityException) { throw Fail(Why.DENIED, path, e) } ?: throw Fail(Why.GONE, path); var k = from; while (k > 0) { val r = i.skip(k); if (r <= 0) { if (i.read() < 0) break; k-- } else k -= r }; return i }
    private fun no(p: String): Nothing = throw Fail(Why.READ_ONLY, p); override fun write(path: String, append: Boolean, size: Long) = no(path); override fun mkdir(path: String) = no(path); override fun rename(from: String, to: String) = no(from); override fun remove(path: String) = no(path)
}
/** The phone's own file behind a lent one, when there is one that can be reached. */
private fun real(cr: ContentResolver, u: Uri): Node? = if (!Places.allowed()) null else try { val p = if (u.scheme == "file") u.path else if (u.authority == "com.android.externalstorage.documents") android.provider.DocumentsContract.getDocumentId(u).let { if (it.startsWith("primary:")) Places.main + "/" + it.substringAfter(':') else null } else if (u.authority == "media") cr.query(u, arrayOf("_data"), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } else null; p?.takeIf { File(it).isFile && File(it).canRead() }?.let { Places.phone.stat(it) } } catch (e: Exception) { null }

class OpenActivity : Host() {
    override val shelves get() = false
    override fun onCreate(b: Bundle?) { super.onCreate(b); swap(Wait(this)); val u = intent?.data; if (u == null) { finish(); return }; later({ real(contentResolver, u) ?: Lent(listOf(u)).also { Places.keep(it) }.all.first() }, { toast(Words.fail(it)); finish() }) { n -> if (Type.of(n) == Type.OTHER) push(TextPage(this, n)) else Acts(this).open(n) } }
    override fun drawBar() { super.drawBar(); if (stack.size > 1 && stack[0] is Wait) { val w = stack[0]; w.view.visibility = View.GONE } }
    override fun out() = finish()
    override fun popped() { if (stack.size <= 1) finish() }
}
class Wait(a: Host) : Screen(a) { override fun make(): View = FrameLayout(a).apply { addView(Eye(a), FrameLayout.LayoutParams(a.dp(120), a.dp(116), Gravity.CENTER)) } }

class PickActivity : Host() {
    override val shelves get() = false; private var pane: Pane? = null
    override fun onCreate(b: Bundle?) { super.onCreate(b); setResult(RESULT_CANCELED); if (Places.allowed()) begin() else swap(Welcome(this) { stack.clear(); stage.removeAllViews(); begin() }) }
    private fun begin() { ui.postDelayed({ Widget.draw(App.me) }, 1500); val many = intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false); val kinds = intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList() ?: listOf(intent.type ?: "*/*")
        swap(object : Screen(this) { override fun make(): View { val p = Pane(a, Loc(Places.phone, Places.main + "/Download").takeIf { File(it.path).isDirectory } ?: Places.volumes[0].top, if (many) Pane.Kind.FILES else Pane.Kind.FILE); pane = p; p.suits = { n -> val m = Files.mime(n.name); kinds.any { k -> k == "*/*" || k == m || k.endsWith("/*") && m.startsWith(k.dropLast(1)) || k.startsWith("application/") && m == "application/octet-stream" } }; p.onFile = { give(listOf(it)) }; val go = a.button(t("اختار", "Choose")) { give(p.list.picked.values.toList()) }.apply { enabledLook(false) }; p.onPick = { go.enabledLook(p.list.picked.isNotEmpty()) }; val s = LinearLayout(a); for (v in Places.volumes.filter { it.open }) s.addView(a.chip(v.title, res = v.icon) { p.go(v.top) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = a.dp(7) }); for (n in listOf("Download", "DCIM", "Pictures", "Documents")) if (File(Places.main, n).isDirectory) s.addView(a.chip(Places.title(Loc(Places.phone, Places.main + "/" + n)), res = R.drawable.ic_folder) { p.go(Loc(Places.phone, Places.main + "/" + n)) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = a.dp(7) })
            return a.col().apply { put(head(if (many) t("اختار ملفات", "Choose files") else t("اختار ملف", "Choose a file"))); put(Slide(a).apply { isHorizontalScrollBarEnabled = false; addView(s); setPadding(a.dp(14), 0, a.dp(14), a.dp(4)); clipToPadding = false }); addView(p, LinearLayout.LayoutParams(-1, 0, 1f)); if (many) put(go, top = 6, bottom = 10, side = 14) } }
            override fun shown() { view; pane!!.on(true) }; override fun hidden() { pane?.on(false) }; override fun back() = pane!!.back() }) }
    private fun give(l: List<Node>) { if (l.isEmpty()) return; val u = l.map { Files.uri(it.loc) }; val i = Intent().setData(u[0]).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); i.clipData = android.content.ClipData("files", arrayOf(Files.mime(l)), android.content.ClipData.Item(u[0])).apply { u.drop(1).forEach { addItem(android.content.ClipData.Item(it)) } }; setResult(RESULT_OK, i); finish() }
}

class SaveActivity : Host() {
    override val shelves get() = false; private var run: Run? = null
    override fun onCreate(b: Bundle?) { super.onCreate(b); if (Places.allowed()) begin() else swap(Welcome(this) { stack.clear(); stage.removeAllViews(); begin() }) }
    @Suppress("DEPRECATION") private fun begin() { ui.postDelayed({ Widget.draw(App.me) }, 1500); swap(Wait(this)); val i = intent; val u: List<Uri> = (if (i.action == Intent.ACTION_SEND_MULTIPLE) i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) else i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { arrayListOf(it) })?.filterNotNull() ?: emptyList(); val txt = i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(); if (u.isEmpty() && txt == null) { finish(); return }
        later({ if (u.isEmpty()) null else Lent(u).also { Places.keep(it) } }, { toast(Words.fail(it)); finish() }) { f -> val dl = Loc(Places.phone, Places.main + "/Download").takeIf { File(it.path).isDirectory } ?: Places.volumes[0].top
            push(object : FolderPage(this, t("احفظ هنا", "Save here"), dl, { to -> if (f != null) { run = Jobs.start(Run(Transfer(f.all.map { it.loc }, to, false, null, Places.bin), R.drawable.ic_save, t("بحفظ ${files(f.all.size.toLong())}", "Saving ${files(f.all.size.toLong())}")) { j -> t("اتحفظ ${files(j.made.size.toLong())} في ${iso(Places.title(to))}", "Saved ${files(j.made.size.toLong())} to ${iso(Places.title(to))}") }) } else later({ val n = freeName(safeName((i.getStringExtra(Intent.EXTRA_SUBJECT) ?: t("ملاحظة", "Note")).take(60)) + ".txt") { to.stat() != null && to.child(it).stat() != null }; to.fs.write(to.child(n).path).use { it.write(txt!!.toByteArray()); it.sync() }; n }, { snack(Words.fail(it)) }) { toast(t("اتحفظ في ${iso(Places.title(to))}", "Saved to ${iso(Places.title(to))}")); finish() } }) {}) } }
    override fun finished(r: Run) { if (r === run && r.job.phase == Phase.DONE) { toast(Words.end(r).first); finish() } else super.finished(r) }
    override fun out() { if (run != null && Jobs.active.contains(run)) moveTaskToBack(true) else finish() }
    override fun popped() { if (run == null && stack.size == 1) ui.postDelayed({ if (run == null && now is Wait && !isFinishing && Jobs.active.isEmpty()) finish() }, 900) }
}
