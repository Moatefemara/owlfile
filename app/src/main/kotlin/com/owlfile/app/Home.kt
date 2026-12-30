package com.owlfile.app

import android.content.ContentResolver
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.*
import android.widget.*
import com.owlfile.core.*
import java.io.File

/** What the phone's own index knows, for lists that cross all folders. */
object Media {
    private val uri = MediaStore.Files.getContentUri("external"); private val cols = arrayOf("_data", "_size", "date_modified")
    fun find(where: String?, args: Array<String>?, limit: Int = 0, order: String = "date_modified DESC", suits: (String) -> Boolean = { true }): List<Node> {
        val out = ArrayList<Node>(); val seen = HashSet<String>(); val room = Places.room.path; val ask = if (limit > 0) limit * 2 + 40 else 0
        try { val r = App.me.contentResolver; val q = if (Build.VERSION.SDK_INT >= 30) r.query(uri, cols, Bundle().apply { putString(ContentResolver.QUERY_ARG_SQL_SELECTION, where); putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args); putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, order); if (ask > 0) putString(ContentResolver.QUERY_ARG_SQL_LIMIT, ask.toString()) }, null) else r.query(uri, cols, where, args, order + if (ask > 0) " LIMIT $ask" else "")
            q?.use { c -> while (c.moveToNext()) { val p = c.getString(0) ?: continue; if (!suits(p) || "/." in p || "/Android/data/" in p || "/Android/obb/" in p || p.startsWith(room) || !seen.add(p)) continue; val s = c.getLong(1); out.add(Node(Places.phone, p, false, if (s > 0) s else File(p).let { if (!it.isFile) return@let -1L; it.length() }.also { if (it < 0) return@also }, c.getLong(2) * 1000)); if (limit > 0 && out.size >= limit) break } } } catch (e: Exception) { }
        return if (out.any { it.size < 0 }) out.filter { it.size >= 0 } else out
    }
    private val had = java.util.concurrent.ConcurrentHashMap<String, List<Node>>()
    /** The list as it was last time, for the first moment. */
    fun had(id: String) = had[id]
    fun keep(id: String, l: List<Node>) { had[id] = l }
    fun of(l: List<Type>, limit: Int = 0): List<Node> {
        val plain = l.all { it == Type.IMAGE || it == Type.VIDEO || it == Type.AUDIO }; val ends = l.flatMap { it.ext.toList() }.toSet(); val ok = { p: String -> extOf(p.substring(p.lastIndexOf('/') + 1)) in ends }
        return if (plain) find(l.joinToString(" OR ", "(", ")") { "mime_type LIKE ?" }, l.map { when (it) { Type.IMAGE -> "image/%"; Type.VIDEO -> "video/%"; else -> "audio/%" } }.toTypedArray(), limit, suits = ok)
        else find("_size > 0 AND (media_type IS NULL OR media_type NOT IN (1,2,3) OR mime_type LIKE 'image/%dwg' OR mime_type LIKE 'image/%dxf' OR mime_type LIKE 'image/x-%' OR mime_type LIKE 'image/vnd.%')", null, limit, suits = ok)
    }
    fun recent(n: Int) = real(find("mime_type IS NOT NULL AND _size > 0", null, n))
    /** Without the ones that the index still remembers but the disk doesn't. */
    fun real(l: List<Node>): List<Node> { val ok = BooleanArray(l.size); Together.each(l.size) { i -> ok[i] = Places.phone.look(l[i].path)?.dir == false }; return if (ok.all { it }) l else l.filterIndexed { i, _ -> ok[i] } }
}

/** A page with a list of files from many places. */
abstract class ListPage(a: Host, private val name: String) : Screen(a), FilesView.Owner {
    lateinit var list: FilesView; protected val sub = a.text("", 13, K.SOFT, 400, 1); protected val top = a.col(); protected val none = FrameLayout(a); protected var all: List<Node> = emptyList(); protected val shut = HashSet<String>()
    override fun make(): View {
        list = FilesView(a).apply { owner = this@ListPage; below = a.dp(20) }; val h = head(name, null, *ends()); (h.getChildAt(1) as LinearLayout).put(sub, top = 2)
        val b = a.col().apply { put(h); put(this@ListPage.top); addView(FrameLayout(a).apply { addView(list, FrameLayout.LayoutParams(-1, -1)); addView(none, FrameLayout.LayoutParams(-1, -1)) }, LinearLayout.LayoutParams(-1, 0, 1f)) }; begin(); return b
    }
    open fun ends(): Array<View> = emptyArray()
    /** A button that changes how this list is drawn, and is remembered under [key]. */
    protected fun shape(key: String): ImageView { lateinit var v: ImageView; v = a.iconButton(R.drawable.ic_grid, t("طريقة العرض", "View")) { val s = Sheet(a, t("طريقة العرض", "How it looks")); s.put(Views.tiles(a, Views.ways.filter { it.mode != Pane.TREE }, list.mode) { m -> s.dismiss(); list.mode(m); App.prefs.edit().putInt("way.$key", m).apply(); v.setImageResource(Views.icon(m)) }).show() }; return v }
    protected fun way(key: String, d: Int) = App.prefs.getInt("way.$key", d)
    abstract fun begin()
    protected fun say(s: String) { none.removeAllViews(); none.addView(a.col(Eye(a).apply { lid = 1f; lively = false; follows = false; alpha = .5f; layoutParams = LinearLayout.LayoutParams(a.dp(104), a.dp(100)).apply { gravity = Gravity.CENTER_HORIZONTAL } }, a.text(s, 15, K.SOFT, 500).mid(), gap = 16).apply { gravity = Gravity.CENTER; pad(36, 0) }, FrameLayout.LayoutParams(-1, -1)) }
    override fun open(n: Node, at: RectF) { if (n.dir) (a as? MainActivity)?.go(n.loc) else Acts(a).open(n, all.filter { !it.dir }, at) }
    override fun picked() = a.bars(if (list.picked.isEmpty()) null else bar(list.picked.values.toList()), list.picked.values, list)
    protected open fun bar(l: List<Node>) = Acts(a).bar(l, list) { list.clear() }
    override fun menu(n: Node, at: RectF) = Acts(a).menu(listOf(n), { list.pick(n, true) })
    override fun pushed(n: Node, p: Pushes.One) = Pushes.act(a, list, n, p)
    override fun lift(l: List<Node>, x: Float, y: Float): FilesView.Carry? = a.lift(l, x, y)
    override fun peek(n: Node, at: RectF): FilesView.Peek? = Glance(a, n, at, list)
    override fun title(t: Title) { if (t.folds) { if (!shut.remove(t.key)) shut.add(t.key); lay(false) } }
    override fun line(n: Node): String? = listOf(if (n.dir) "" else size(n.size), date(n.time), Places.title(n.loc.up)).filter { it.isNotEmpty() }.joinToString("  ·  ")
    override fun back(): Boolean { if (list.picked.isNotEmpty()) { list.clear(); return true }; return false }
    override fun changed(l: kotlin.collections.Set<Loc>) { if (all.isEmpty()) return; val was = all; later({ val now = arrayOfNulls<Node>(was.size); Together.each(was.size) { i -> val n = was[i]; now[i] = try { val s = n.fs.stat(n.path); if (s == null) null else if (s.size == n.size) n else s } catch (e: java.io.IOException) { n } }; now.filterNotNull() }) { if (all === was) { all = it; lay(false) } } }
    protected open fun lay(fresh: Boolean) { list.show(all, fresh); tell() }
    protected open fun tell() { sub.text = if (all.isEmpty()) "" else files(all.count { !it.dir }.toLong()) + "  ·  " + size(all.sumOf { it.size }) }
    override fun shown() { if (list.picked.isNotEmpty()) picked() }
}
/** Rows of the same day or month under one heading. */
fun byTime(l: List<Node>, shut: kotlin.collections.Set<String> = emptySet()): List<Any> { val out = ArrayList<Any>(l.size + 20); val d = Days(); var i = 0; while (i < l.size) { val k = d.of(l[i].time); var j = i; var b = 0L; while (j < l.size && d.of(l[j].time) == k) { b += maxOf(0, l[j].size); j++ }; val c = k in shut; out.add(Title(k, "${j - i}  ·  ${size(b)}", k, c, true)); if (!c) for (x in i until j) out.add(l[x]); i = j }; return out }

class Cat(val id: String, val res: Int, val name: String, val types: List<Type>)
val cats get() = listOf(Cat("image", R.drawable.ic_image, t("الصور", "Pictures"), listOf(Type.IMAGE)), Cat("video", R.drawable.ic_video, t("الفيديو", "Videos"), listOf(Type.VIDEO)), Cat("doc", R.drawable.ic_doc, t("المستندات", "Documents"), listOf(Type.PDF, Type.WORD, Type.SHEET, Type.SLIDES, Type.TEXT, Type.BOOK)), Cat("draw", R.drawable.ic_drawing, t("الرسومات", "Drawings"), listOf(Type.DRAWING)), Cat("audio", R.drawable.ic_audio, t("الصوت", "Audio"), listOf(Type.AUDIO)), Cat("zip", R.drawable.ic_archive, t("المضغوط", "Archives"), listOf(Type.ARCHIVE)), Cat("apk", R.drawable.ic_apk, t("ملفات APK", "APK files"), listOf(Type.APK)))

/** All of one kind, wherever it lies. */
class CatPage(a: Host, private val c: Cat) : ListPage(a, c.name) {
    private var whole: List<Node> = emptyList(); private var only: String? = null; private val chips = LinearLayout(a); private var task: Task? = null; private var first = true
    override fun ends(): Array<View> = arrayOf(shape(c.id).also { it.setImageResource(Views.icon(way(c.id, if (c.id == "image" || c.id == "video") 3 else 1))) })
    override fun begin() { Pace.mark("cat"); list.be(way(c.id, if (c.id == "image" || c.id == "video") 3 else 1)); top.addView(Slide(a).apply { isHorizontalScrollBarEnabled = false; addView(chips); setPadding(a.dp(14), 0, a.dp(14), a.dp(6)); clipToPadding = false }); load() }
    private class Ready(val l: List<Node>, val rows: List<Any>, val groups: List<Pair<String, Int>>)
    private fun ready(l: List<Node>) = Ready(l, byTime(l, shut), l.groupingBy { group(it) }.eachCount().entries.sortedByDescending { it.value }.take(24).map { it.key to it.value })
    /** The first ones are on the screen while the rest are still being read. */
    private fun load() { task?.stop(); if (first) list.loading = true
        task = later({ k -> val say = { r: Ready -> ui.post { if (!k.stopped && only == null) put(r) }; Unit }; if (first) { val h = Media.had(c.id); if (h != null) say(ready(h)) else if (c.id != "recent") Media.of(c.types, 90).takeIf { it.size >= 90 }?.let { say(ready(it)) } }
            val l = if (c.id == "recent") Media.recent(400) else Media.of(c.types); if (l.size > 90 || c.id != "recent") say(ready(l)); val r = if (c.id == "recent") l else Media.real(l); Media.keep(c.id, r); ready(r) }) { r -> put(r); list.loading = false; if (r.l.isEmpty()) say(t("مفيش حاجة من النوع ده على الموبايل.", "Nothing of this kind on the phone.")) else none.removeAllViews() } }
    private fun put(r: Ready) { if (first || whole !== r.l && whole != r.l) { whole = r.l; draw(r.groups); if (only == null) { all = r.l; list.show(r.rows, first); tell() } else lay(false); first = false } }
    private fun group(n: Node): String = if (c.types.size > 1) when (Type.of(n)) { Type.PDF -> "PDF"; Type.WORD -> "Word"; Type.SHEET -> "Excel"; Type.SLIDES -> "PowerPoint"; Type.TEXT -> t("نصوص", "Text"); else -> t("كتب", "Books") } else if (c.id == "draw") n.ext.uppercase() else { val u = up(n.path); names.getOrPut(u) { Places.title(Loc(n.fs, u)) } }
    private val names = java.util.concurrent.ConcurrentHashMap<String, String>()
    private var gs: List<Pair<String, Int>> = emptyList()
    private fun draw(g: List<Pair<String, Int>> = gs) { gs = g; chips.removeAllViews(); if (g.size < 2) return; fun add(s: String, k: String?) = chips.addView(a.chip(s, only == k) { only = k; draw(); lay(true) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = a.dp(7) })
            add(t("الكل", "All"), null); for ((k, v) in g) add("$k  $v", k) }
    override fun lay(fresh: Boolean) { all = if (only == null) whole else whole.filter { group(it) == only }; list.show(byTime(all, shut), fresh); tell() }
    override fun refresh() = load()
    override fun changed(l: kotlin.collections.Set<Loc>) { val was = whole; if (was.isEmpty()) return; later({ ready(Media.real(was)) }) { r -> if (whole === was) put(r); ui.postDelayed({ if (list.isShown) load() }, 1500) } }
    override fun closed() { task?.stop() }
}

class HomePage(a: Host) : Screen(a) {
    override val root get() = true
    private lateinit var disks: LinearLayout; private lateinit var stars: LinearLayout; private lateinit var recent: LinearLayout; private lateinit var cut: LinearLayout; private lateinit var eye: Eye; private var seen: List<Node> = emptyList()
    override fun make(): View {
        eye = Eye(a); disks = a.col(); stars = a.col(); recent = a.col(); cut = a.col(); val body = a.col().apply { setPadding(a.dp(16), a.dp(4), a.dp(16), a.dp(22)) }
        body.put(a.row(a.text("OWLFILE", 22, K.TEXT, 600).apply { letterSpacing = .12f }.ltr().grow(), a.iconButton(R.drawable.ic_gear, t("الإعدادات", "Settings")) { a.push(SetPage(a)) }).apply { minimumHeight = a.dp(56) })
        body.put(cut); body.put(disks, top = 2)
        body.put(a.row(a.icon(R.drawable.ic_search, 20, K.SOFT), a.text(t("دوّر في كل ملفاتك", "Search all your files"), 15, K.SOFT).grow(), gap = 12).apply { background = a.press(K.RAISED, 18); pad(16, 0); minimumHeight = a.dp(52); tap(t("بحث", "Search")) { a.push(FindPage(a, null)) }; springy() }, top = 14)
        body.put(grid(), top = 20); body.put(stars); body.put(recent)
        return object : ScrollView(a) { override fun dispatchTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) eye.lookAt(e.rawX, e.rawY) else if (e.actionMasked == MotionEvent.ACTION_UP) eye.postDelayed({ eye.look(0f, 0f) }, 500); return super.dispatchTouchEvent(e) } }.apply { addView(body); isVerticalScrollBarEnabled = false; isFillViewport = true }
    }
    private fun grid(): View {
        val g = object : ViewGroup(a) { val n get() = if (width > a.dp(560)) 8 else 4
            override fun onMeasure(w: Int, h: Int) { val W = MeasureSpec.getSize(w); val k = if (W > a.dp(560)) 8 else 4; var tall = 0; for (i in 0 until childCount) { getChildAt(i).measure(MeasureSpec.makeMeasureSpec(W / k, MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED); tall = maxOf(tall, getChildAt(i).measuredHeight) }; setMeasuredDimension(W, ((childCount + k - 1) / k) * (tall + a.dp(8))) }
            override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) { val w = (r - l) / n; val rows = (childCount + n - 1) / n; val h = if (rows == 0) 0 else height / rows; for (i in 0 until childCount) { val x = i % n; val at = if (layoutDirection == LAYOUT_DIRECTION_RTL) (n - 1 - x) * w else x * w; getChildAt(i).layout(at, i / n * h, at + w, i / n * h + getChildAt(i).measuredHeight) } } }
        fun cell(res: Int, s: String, f: () -> Unit) = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; addView(a.icon(res, 56, K.TEXT).apply { pad(16); background = round(K.CARD, a.dp(18).toFloat()) }); addView(a.text(s, 12.5, K.TEXT, 500, 1).mid(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(7) }); setPadding(0, a.dp(4), 0, a.dp(4)); background = a.press(K.CLEAR, 18); tap(s, f); springy() }
        for (c in cats) g.addView(cell(c.res, c.name) { a.push(CatPage(a, c)) }); g.addView(cell(R.drawable.ic_download, t("التنزيلات", "Downloads")) { (a as MainActivity).go(Loc(Places.phone, Places.main + "/Download")) }); return g
    }
    private fun title(s: String, act: String? = null, f: () -> Unit = {}) = a.row(a.text(s, 16, K.TEXT, 600).grow()).apply { minimumHeight = a.dp(44); if (act != null) addView(a.text(act, 13.5, K.SOFT, 500).pad(10, 10).apply { background = a.press(K.CLEAR, 12); tap(act, f) }) }
    private fun draw() {
        disks.removeAllViews(); (eye.parent as? ViewGroup)?.removeView(eye); val v = Places.volumes; val m = v.first(); val go = { x: Volume -> if (x.open) (a as MainActivity).go(x.top) else Acts(a).door(x.top.path) { if (it) draw() } }
        val used = a.text("", 13.5, K.SOFT); val free = a.text("", 22, K.TEXT, 600); val bar = Bar(a, 8)
        disks.put(a.row(eye.apply { layoutParams = LinearLayout.LayoutParams(a.dp(118), a.dp(114)) }, a.col(a.text(m.title, 14, K.SOFT, 500), free, bar, used, gap = 7).grow(), gap = 16).apply { background = a.press(K.CARD, 24); pad(16, 16); tap(m.title) { go(m) }; springy() })
        later({ v.map { x -> if (x.open) x.free to x.total else -1L to -1L } }) { l -> val (f, tot) = l[0]; free.text = t("فاضي ${size(f)}", "${size(f)} free"); used.text = t("من ${size(tot)}", "of ${size(tot)}"); Ease.run(700, 0f, if (tot > 0) 1f - f / tot.toFloat() else 0f) { bar.at = it }
            for ((i, x) in v.withIndex()) if (i > 0) { val (g, h) = l[i]; val b = Bar(a, 5).apply { at = if (h > 0) 1f - g / h.toFloat() else 0f }; disks.put(a.row(a.icon(x.icon, 24), a.col(a.text(x.title, 15, K.TEXT, 600), a.text(if (!x.open) t("دوس عشان تدّي الإذن", "Tap to give permission") else if (h > 0) t("فاضي ${size(g)} من ${size(h)}", "${size(g)} free of ${size(h)}") else t("متوصّلة", "Connected"), 13, K.SOFT), gap = 3).apply { if (h > 0) put(b, top = 7) }.grow(), gap = 14).apply { background = a.press(K.CARD, 20); pad(16, 13); tap(x.title) { go(x) }; springy(); if (x.sys != null && !x.main) setOnLongClickListener { true } }, top = 9) } }
        stars.removeAllViews(); val st = Places.stars; if (st.isNotEmpty()) { stars.put(title(t("المفضلة", "Favourites")), top = 8); val r = LinearLayout(a); stars.addView(Slide(a).apply { isHorizontalScrollBarEnabled = false; addView(r) }); later({ st.mapNotNull { k -> val l = Places.loc(k.takeIf { it.startsWith("file|") } ?: return@mapNotNull k to null); try { l?.stat()?.let { k to it } } catch (e: java.io.IOException) { null } } }) { l -> for ((k, n) in l) { val name = n?.let { Places.known(it.loc) ?: it.name } ?: k.substringAfterLast('/').ifEmpty { Lan.all().firstOrNull { s -> k.startsWith("net:${s.id}|") }?.title ?: "" }; r.addView(tile(n ?: Node(Places.phone, "/" + name, true, 0, 0), name) { if (n == null) net(k) else if (n.dir) (a as MainActivity).go(n.loc) else Acts(a).open(n) }.apply { setOnLongClickListener { a.ask(t("تشيلها من المفضلة؟", "Remove from favourites?"), iso(name), t("شيلها", "Remove")) { Places.stars = Places.stars - k; draw() }; true } }) } } }
        later({ Media.recent(18) }) { l -> if (l.map { it.key } == seen.map { it.key } && recent.childCount > 0) return@later; seen = l; recent.removeAllViews(); if (l.isEmpty()) return@later; recent.put(title(t("آخر حاجة وصلت", "Latest"), t("شوف الكل", "See all")) { a.push(CatPage(a, Cat("recent", R.drawable.ic_clock, t("آخر حاجة وصلت", "Latest"), emptyList()))) }, top = 8); val r = LinearLayout(a); recent.addView(Slide(a).apply { isHorizontalScrollBarEnabled = false; addView(r) }); for (n in l) r.addView(tile(n, n.name) { Acts(a).open(n, l) }.apply { setOnLongClickListener { buzz(true); Acts(a).menu(listOf(n), { Acts(a).about(listOf(n)) }); true } }) }
        cut.removeAllViews(); for (s in Jobs.cut()) cut.put(a.row(a.icon(R.drawable.ic_restore, 24), a.col(a.text(if (s.move) t("نقل ما كملش", "An unfinished move") else t("نسخ ما كملش", "An unfinished copy"), 15, K.TEXT, 600), a.text(t("دوس عشان تكمّل", "Tap to go on"), 13, K.SOFT), gap = 2).grow(), gap = 14).apply { background = a.press(K.CARD, 20, K.DIM); pad(16, 12); tap(t("كمّل", "Go on")) { a.unfinished() } }, bottom = 10)
    }
    private fun net(k: String) { later({ Places.loc(k) }, { a.snack(Words.fail(it)) }) { l -> if (l != null) (a as MainActivity).go(l) else a.snack(t("المكان ده مش موجود دلوقتي.", "That place isn't here now.")) } }
    private fun tile(n: Node, s: String, f: () -> Unit) = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; addView(Icon1(a, n), LinearLayout.LayoutParams(a.dp(74), a.dp(74))); addView(a.text(s, 12, K.TEXT, 500, 1).free().mid(), LinearLayout.LayoutParams(a.dp(80), -2).apply { topMargin = a.dp(6) }); pad(5, 6); background = a.press(K.CLEAR, 16); tap(s, f); springy() }
    override fun shown() { view; draw(); eye.wake(520); if (Pace.on) view.post { Pace.mark("home") } }
    override fun changed(l: kotlin.collections.Set<Loc>) { if (view.isShown) draw() }
    override fun finished(r: Run) { if (view.isShown) ui.postDelayed({ if (view.isShown) draw() }, 900) }
}

class ToolsPage(a: Host) : Screen(a) {
    override val root get() = true
    private lateinit var body: LinearLayout
    override fun make(): View { body = a.col().apply { setPadding(a.dp(16), a.dp(4), a.dp(16), a.dp(22)) }; return ScrollView(a).apply { addView(body); isVerticalScrollBarEnabled = false } }
    override fun shown() { view; body.removeAllViews(); body.put(a.text(t("الأدوات", "Tools"), 22, K.TEXT, 600).pad(2, 14)); val bin = a.text("", 12.5, K.SOFT, 400, 2); later({ Places.bins().flatMap { it.list() }.size }) { bin.text = if (it == 0) t("فاضية", "Empty") else things(it.toLong()) }
        fun card(res: Int, s: String, d: View, f: () -> Unit) = a.col(a.icon(res, 26), a.text(s, 15, K.TEXT, 600, 2), d).apply { (getChildAt(1).layoutParams as LinearLayout.LayoutParams).topMargin = a.dp(13); (getChildAt(2).layoutParams as LinearLayout.LayoutParams).topMargin = a.dp(4); background = a.press(K.CARD, 22); pad(16, 16); tap(s, f); springy() }
        fun line(s: String) = a.text(s, 12.5, K.SOFT, 400, 2)
        fun pair(x: View, y: View) = LinearLayout(a).apply { addView(x, LinearLayout.LayoutParams(0, -1, 1f)); addView(y, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = a.dp(10) }) }
        val top = Places.volumes[0].top
        val eye = Eye(a).apply { lively = true; follows = false; layoutParams = LinearLayout.LayoutParams(a.dp(84), a.dp(81)) }
        body.put(a.row(eye, a.col(a.text(t("التنضيف", "Clean up"), 18, K.TEXT, 600), a.text(t("اللي ملوش لازمة، والصور المتشابهة، والحاجات الكبيرة. كله بتشوفه الأول وبيرجع.", "What isn't needed, pictures that look alike, and large things. You see it all first, and it can come back."), 13, K.SOFT), gap = 5).grow(), gap = 15).apply { background = a.press(K.CARD, 24); pad(15, 15); tap(t("التنضيف", "Clean up")) { a.push(CleanPage(a)) }; springy() })
        body.put(pair(card(R.drawable.ic_rings, t("المساحة راحت فين", "Where the space went"), line(t("كل فولدر واكل قد إيه", "What each folder takes"))) { a.push(HeapPage(a, top)) }, card(R.drawable.ic_bin, t("السلة", "Bin"), bin) { a.push(BinPage(a)) }), top = 10)
        body.put(pair(card(R.drawable.ic_lock, t("الخزنة", "Vault"), line(t("ملفات بكلمة سر أو بصمة", "Files behind a password or fingerprint"))) { Safebox.open(a) }, card(R.drawable.ic_twins, t("الملفات المتكررة", "Repeated files"), line(t("نفس الملف في أكتر من مكان", "The same file in many places"))) { a.push(TwinsPage(a)) }), top = 10)
        body.put(pair(card(R.drawable.ic_computer, t("افتح ملفاتك من الكمبيوتر", "Your files on a computer"), line(if (Lend.on) t("شغال دلوقتي", "On now") else t("من غير كابل، على نفس الواي فاي", "No cable, on the same Wi-Fi"))) { a.push(LendPage(a)) }, card(R.drawable.ic_server, t("أجهزة الشبكة", "Network places"), line(t("كمبيوتر أو هارد شبكة أو سيرفر", "A computer, network drive or server"))) { a.push(NetPage(a)) }), top = 10)
        body.put(pair(card(R.drawable.ic_big, t("أكبر الملفات", "Largest files"), line(t("أكبر 200 ملف عندك", "Your 200 largest"))) { a.push(BigPage(a)) }, card(R.drawable.ic_folderempty, t("الفولدرات الفاضية", "Empty folders"), line(t("شيلها بلمسة", "Clear them in one tap"))) { a.push(HollowPage(a)) }), top = 10)
        body.put(pair(card(R.drawable.ic_apk, t("التطبيقات", "Apps"), line(t("طلّع ملف أي تطبيق أو امسحه", "Save an app's file or remove it"))) { a.push(AppsPage(a)) }, card(R.drawable.ic_history, t("اللي اتعمل", "What was done"), line(t("كل نقل ومسح، وتقدر تتراجع", "Every move and delete, with undo"))) { a.push(PastPage(a)) }), top = 10)
        body.put(pair(card(R.drawable.ic_compare, t("قارن فولدرين", "Compare two folders"), line(t("شوف الناقص وانسخه", "See what is missing and copy it"))) { Acts(a).folder(t("الأول ده", "This is the first"), Places.volumes[0].top) { x -> Acts(a).folder(t("قارن بده", "Compare with this"), Places.volumes[0].top) { y -> a.push(VersusPage(a, x, y)) } } }, card(R.drawable.ic_gear, t("الإعدادات", "Settings"), line(t("الشكل واللغة والأمان", "Looks, language and safety"))) { a.push(SetPage(a)) }), top = 10) }
}
