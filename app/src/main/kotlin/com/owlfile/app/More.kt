package com.owlfile.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.view.*
import android.widget.*
import com.owlfile.core.*
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** What can be made here, fanned out of the round button. Press and slide to one of them, or tap and then choose. */
class Fan(private val a: Host, private val from: View, private val l: List<Choice>) {
    private val root = FrameLayout(a); private val rows = ArrayList<View>(); private var hot = -1; private var gone = false; private var anim = 0f
    init {
        root.isClickable = true; root.setOnClickListener { close() }; a.over.addView(root, FrameLayout.LayoutParams(-1, -1)); val p = IntArray(2); from.getLocationOnScreen(p); val b = IntArray(2); a.base.getLocationOnScreen(b); val y0 = p[1] - b[1]; val right = p[0] - b[0] > a.base.width / 2
        for ((i, c) in l.withIndex()) { val dot = a.icon(c.res, 48, K.TEXT).apply { pad(13); background = round(K.RAISED, a.dp(24).toFloat()) }; val v = LinearLayout(a).apply { layoutDirection = if (right) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR; gravity = Gravity.CENTER_VERTICAL; addView(dot, LinearLayout.LayoutParams(a.dp(48), a.dp(48))); addView(a.text(c.title, 15, K.TEXT, 600, 1).apply { background = round(K.CARD, a.dp(15).toFloat()); pad(14, 9) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = a.dp(11) }); tap(c.title) { pick(i) } }
            root.addView(v, FrameLayout.LayoutParams(-2, a.dp(54), Gravity.TOP or (if (right) Gravity.RIGHT else Gravity.LEFT)).apply { topMargin = y0 - a.dp(62) * (i + 1); val side = a.dp(5); if (right) rightMargin = a.base.width - (p[0] - b[0]) - from.width + side else leftMargin = p[0] - b[0] + side }); rows.add(v); v.alpha = 0f
            v.postDelayed({ if (!gone) Ease.run(260, by = Ease.spring) { k -> if (!gone) { v.alpha = min(1f, k); v.translationY = a.dp(34) * (1 - k); v.scaleX = .7f + .3f * k; v.scaleY = v.scaleX } } }, if (Ease.still) 0 else 28L * i) }
        Ease.run(200) { anim = it; root.setBackgroundColor(fade(0xCC000000.toInt(), it * .85f)); from.rotation = 45 * it }; a.fan = this
    }
    fun over(x: Float, y: Float) { val p = IntArray(2); var k = -1; for ((i, v) in rows.withIndex()) { v.getLocationOnScreen(p); if (y >= p[1] && y < p[1] + v.height && x > p[0] - a.dp(60) && x < p[0] + v.width + a.dp(60)) k = i }; if (k == hot) return; if (k >= 0) a.base.buzz(); rows.getOrNull(hot)?.let { light(it, false) }; hot = k; rows.getOrNull(k)?.let { light(it, true) } }
    private fun light(v: View, on: Boolean) { v.animate().scaleX(if (on) 1.1f else 1f).scaleY(if (on) 1.1f else 1f).setDuration(120); val d = (v as LinearLayout).getChildAt(0) as ImageView; d.background = round(if (on) K.MAIN else K.RAISED, a.dp(24).toFloat()); d.imageTintList = android.content.res.ColorStateList.valueOf(if (on) K.ON else K.TEXT) }
    /** The finger went up. True when it was over something. */
    fun drop(): Boolean { if (hot < 0) return false; pick(hot); return true }
    private fun pick(i: Int) { if (gone) return; val f = l[i].f; close(); f() }
    fun close(): Boolean { if (gone) return false; gone = true; a.fan = null; Ease.run(150, 1f, 0f, Ease.both, { a.over.removeView(root); from.rotation = 0f }) { root.alpha = it; from.rotation = 45 * it }; return true }
}

/** The bar at the bottom. Its light slides to where the finger goes, and a drag across it goes through the pages. */
class Rail(private val a: Host, private val count: Int, private val at: () -> Int, private val go: (Int) -> Unit) : LinearLayout(a) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var pos = at().toFloat(); private var run: android.animation.ValueAnimator? = null; private var x0 = 0f; private var y0 = 0f; private var sliding = false; private var over = -1; private val slop = ViewConfiguration.get(a).scaledTouchSlop
    init { setWillNotDraw(false) }
    fun move() { if (sliding) return; val f = pos; val t = at().toFloat(); if (f == t) return; run?.cancel(); run = Ease.run(330, f, t, Ease.spring) { pos = it; invalidate() } }
    private fun cell(i: Float): Float { val w = (width - paddingLeft - paddingRight) / count.toFloat(); val k = if (layoutDirection == LAYOUT_DIRECTION_RTL) count - 1 - i else i; return paddingLeft + w * (k + .5f) }
    override fun onDraw(c: Canvas) { val x = cell(pos); val w = min((width - paddingLeft - paddingRight) / count * .74f, a.dp(118).toFloat()) * (1 + min(.25f, abs(pos - Math.round(pos)) * .5f)); val h = height - paddingTop - paddingBottom - a.dp(6).toFloat(); p.color = K.CARD; val y = paddingTop + a.dp(3).toFloat(); c.drawRoundRect(x - w / 2, y, x + w / 2, y + h, h * .38f, h * .38f, p) }
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean { when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; sliding = false }; MotionEvent.ACTION_MOVE -> if (abs(e.x - x0) > slop * 1.5f && abs(e.x - x0) > abs(e.y - y0)) { sliding = true; over = at(); run?.cancel(); return true } }; return false }
    override fun onTouchEvent(e: MotionEvent): Boolean { if (!sliding) return super.onTouchEvent(e); val w = (width - paddingLeft - paddingRight) / count.toFloat(); val k = ((e.x - paddingLeft) / w - .5f).coerceIn(0f, count - 1f); pos = if (layoutDirection == LAYOUT_DIRECTION_RTL) count - 1 - k else k; invalidate(); val i = Math.round(pos); if (i != over) { over = i; buzz() }
        when (e.actionMasked) { MotionEvent.ACTION_UP -> { sliding = false; if (i != at()) go(i); move2(i) }; MotionEvent.ACTION_CANCEL -> { sliding = false; move() } }; return true }
    private fun move2(i: Int) { val f = pos; run?.cancel(); run = Ease.run(240, f, i.toFloat(), Ease.spring) { pos = it; invalidate() } }
}

/** The storage and four ways in, on the phone's own screen. */
class Widget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) { if (!App.ready) App.setUp(c); draw(c) }
    companion object { fun draw(c: Context) { val m = AppWidgetManager.getInstance(c) ?: return; val me = ComponentName(c, Widget::class.java); val ids = try { m.getAppWidgetIds(me) } catch (e: Exception) { return }; if (ids.isEmpty()) return
        val f = File(Places.main)
        val free = f.usableSpace; val all = max(1L, f.totalSpace); val v = RemoteViews(c.packageName, R.layout.widget); v.setTextViewText(R.id.w_free, t("فاضي ${size(free)}", "${size(free)} free")); v.setTextViewText(R.id.w_of, t("من ${size(all)}", "of ${size(all)}")); v.setProgressBar(R.id.w_bar, 1000, ((1 - free / all.toFloat()) * 1000).toInt(), false); if (android.os.Build.VERSION.SDK_INT >= 26) v.setInt(R.id.w_all, "setLayoutDirection", if (App.arabic) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR)
        for ((id, w) in listOf(R.id.w_files to "files", R.id.w_search to "search", R.id.w_down to "downloads", R.id.w_clean to "clean", R.id.w_all to "home")) v.setOnClickPendingIntent(id, PendingIntent.getActivity(c, w.hashCode(), Intent(c, MainActivity::class.java).setAction("com.owlfile.app.GO").putExtra("go", w).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)); m.updateAppWidget(ids, v) } }
}

/** Pictures as the pages of one document. */
class ToPdf(private val from: List<Loc>, private val to: Loc) : Job() {
    override fun work() { filesAll = from.size.toLong(); enter(Phase.WORKING); val part = to.up.child(Transfer.PART + id + ".pdf"); val d = PdfDocument(); var pages = 0
        try { for (l in from) { check(); name = l.name; attempt(l.path) { val n = l.stat() ?: throw Fail(Why.GONE, l.path); val b = (if (l.fs === Places.phone) Pics.decode(File(l.path), 1500) else l.fs.read(l.path).use { Pics.decode(it.readBytes(), 1500) }) ?: throw Fail(Why.DAMAGED, n.path)
                // A page of A4, on its side for a wide picture, with the picture as large as fits.
                val wide = b.width > b.height; val w = if (wide) 842 else 595; val h = if (wide) 595 else 842; val g = d.startPage(PdfDocument.PageInfo.Builder(w, h, ++pages).create()); val k = min((w - 24f) / b.width, (h - 24f) / b.height); val r = RectF((w - b.width * k) / 2, (h - b.height * k) / 2, (w + b.width * k) / 2, (h + b.height * k) / 2); val soft = if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b; g.canvas.drawBitmap(soft, null, r, Paint(Paint.FILTER_BITMAP_FLAG)); d.finishPage(g); soft.recycle() }; filesDone++ }
            if (pages == 0) throw Fail(Why.UNSUPPORTED, to.path); part.fs.write(part.path).use { o -> d.writeTo(o); o.sync() }; if ((part.stat()?.size ?: 0) <= 0) throw Fail(Why.VERIFY, to.path); if (to.stat() != null) throw Fail(Why.EXISTS, to.path); part.fs.rename(part.path, to.path); made.add(to); touched.add(to); touched.add(to.up); undo = Undo().also { it.made.add(to) }
        } finally { d.close(); try { if (part.stat() != null) part.fs.remove(part.path) } catch (e: java.io.IOException) { } } }
    companion object { fun ask(a: Host, l: List<Node>) { val at = l[0].loc.up; val s = Sheet(a, t("اعمل ملف PDF", "Make a PDF"), t("${count(l.size.toLong(), "صورة واحدة", "صورتين", "صور", "صورة", "picture")}، كل صورة في صفحة، بالترتيب اللي اخترته.", "${count(l.size.toLong(), "", "", "", "", "picture")}, one on each page, in the order you chose.")); val f = Field(a, t("الاسم", "Name"), t("صور ", "Pictures ") + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ENGLISH).format(java.util.Date()))
        s.put(f)
        fun go(to: Loc) { val b = f.value.trim(); if (b.isEmpty() || !to.fs.fits("$b.pdf")) { f.error(t("اكتب اسم مقبول.", "Type a name that can be used.")); return }; s.dismiss(); later({ freeName("$b.pdf") { to.fs.stat(to.child(it).path) != null } }) { x -> Jobs.start(Run(ToPdf(l.map { it.loc }, to.child(x)), R.drawable.ic_doc, t("بعمل ${iso(x)}", "Making ${iso(x)}")) { t("${iso(x)} جاهز", "${iso(x)} is ready") }) } }
        s.put(a.button(t("اعمله", "Make it"), res = R.drawable.ic_doc) { if (at.fs.writable && at.fs !is ArcFs) go(at) else Acts(a).folder(t("احفظه هنا", "Save it here"), Places.volumes[0].top) { go(it) } }).show() } }
}

/** Two folders held against each other: what one has and the other lacks, and what differs. */
class VersusPage(a: Host, private val x: Loc, private val y: Loc) : ListPage(a, t("مقارنة فولدرين", "Two folders compared")) {
    private var rows: List<Versus.Row> = emptyList(); private var task: Task? = null; private val of = HashMap<String, Versus.Row>()
    override fun begin() { list.be(1); list.swipes = false; list.loading = true; fun side(l: Loc, s: String) = a.col(a.text(s, 12, K.SOFT, 500), a.text(Places.title(l), 14.5, K.TEXT, 600, 1).free(), gap = 3).grow().apply { background = round(K.CARD, a.dp(16).toFloat()); pad(13, 10) }
        top.put(a.row(side(x, t("الأول", "First")), side(y, t("التاني", "Second")), gap = 8), side = 14, bottom = 8); load() }
    private fun load() { task?.stop(); task = later({ k -> var last = 0L; Versus.look(x, y, k::check) { n -> val now = System.currentTimeMillis(); if (now - last > 150) { last = now; ui.post { if (!k.stopped) sub.text = things(n.toLong()) } } } }, { list.loading = false; say(Words.fail(it)) }) { list.loading = false; rows = it; of.clear(); all = it.map { r -> (r.a ?: r.b)!!.also { n -> of[n.key] = r } }; none.removeAllViews(); if (it.isEmpty()) say(t("الاتنين زي بعض بالظبط.", "Both are exactly the same.")) else lay(false) } }
    private fun group(r: Versus.Row) = if (r.b == null) 0 else if (r.a == null) 1 else 2
    override fun lay(fresh: Boolean) { val out = ArrayList<Any>(); val names = listOf(t("في الأول بس", "Only in the first"), t("في التاني بس", "Only in the second"), t("موجود في الاتنين ومختلف", "In both, but different")); for (g in 0..2) { val l = all.filter { of[it.key]?.let(::group) == g }; if (l.isEmpty()) continue; val c = names[g] in shut; out.add(Title(names[g], "${l.size}", names[g], c, true)); if (!c) out.addAll(l) }; list.show(out, fresh); tell() }
    override fun tell() { sub.text = if (rows.isEmpty()) "" else t("${rows.size} فرق", "${rows.size} differences") }
    override fun line(n: Node): String { val r = of[n.key] ?: return ""; val p = up("/" + r.path).trim('/'); return listOf(if (r.same) (if (r.a!!.time > r.b!!.time) t("الأحدث في الأول", "Newer in the first") else t("الأحدث في التاني", "Newer in the second")) else if (n.dir) "" else size(n.size), date(n.time), p).filter { it.isNotEmpty() }.joinToString("  ·  ") }
    override fun menu(n: Node, at: RectF) { val r = of[n.key] ?: return; a.choose(iso(n.name), null, listOfNotNull(if (r.a != null) Choice(R.drawable.ic_foldergo, t("انسخه للتاني", "Copy to the second")) { over(listOf(r), true) } else null, if (r.b != null) Choice(R.drawable.ic_foldergo, t("انسخه للأول", "Copy to the first")) { over(listOf(r), false) } else null, Choice(R.drawable.ic_eye, t("افتحه", "Open it")) { open(n, at) }, Choice(R.drawable.ic_all, t("حدّد", "Select")) { list.pick(n, true) })) }
    override fun bar(l: List<Node>): List<Choice> { val r = l.mapNotNull { of[it.key] }; return listOf(Choice(R.drawable.ic_foldergo, t("انسخ للتاني", "To the second")) { over(r.filter { it.a != null }, true) }, Choice(R.drawable.ic_foldergo, t("انسخ للأول", "To the first")) { over(r.filter { it.b != null }, false) }, Choice(R.drawable.ic_bin, t("للسلة", "To the bin")) { list.clear(); Jobs.bin(l.map { it.loc }) }) }
    /** Copies across. What it replaces goes to the bin, so it can come back. */
    private fun over(l: List<Versus.Row>, first: Boolean) { list.clear(); if (l.isEmpty()) { a.snack(t("اللي حددته مش موجود في الناحية دي.", "What you chose isn't on that side."), ms = 3000); return }; val to = if (first) y else x; val same = l.count { it.same }; val go = { for ((p, g) in l.groupBy { up("/" + it.path).trim('/') }) Jobs.transfer(g.map { (if (first) it.a else it.b)!!.loc }, if (p.isEmpty()) to else to.child(p), false, replace = true); Unit }
        if (same > 0) a.ask(t("تنسخ لـ ${iso(Places.title(to))}؟", "Copy to ${iso(Places.title(to))}?"), t("$same منهم هياخدوا مكان ملفات موجودة هناك، والقديمة هتروح السلة.", "$same of them replace files that are there, and the old ones go to the bin."), t("انسخ", "Copy"), res = R.drawable.ic_copy) { go() } else go() }
    override fun changed(l: kotlin.collections.Set<Loc>) { if (Jobs.active.isEmpty()) load() }
    override fun refresh() = load()
    override fun closed() { task?.stop() }
}

/** What was done lately, with a way back for as long as the app remembers how. */
object Past {
    class Line(val at: Long, val icon: String, val text: String, val run: Run?)
    private val names = mapOf("cut" to R.drawable.ic_cut, "copy" to R.drawable.ic_copy, "bin" to R.drawable.ic_bin, "binx" to R.drawable.ic_binx, "archive" to R.drawable.ic_archive, "edit" to R.drawable.ic_edit, "restore" to R.drawable.ic_restore, "undo" to R.drawable.ic_undo, "tidy" to R.drawable.ic_tidy, "shrink" to R.drawable.ic_shrink, "doc" to R.drawable.ic_doc)
    private var l: ArrayList<Line>? = null
    private fun all() = l ?: ArrayList<Line>().also { x -> try { org.json.JSONArray(App.prefs.getString("past", "[]")).let { a -> for (i in 0 until a.length()) a.getJSONArray(i).let { x.add(Line(it.getLong(0), it.getString(1), it.getString(2), null)) } } } catch (e: Exception) { }; l = x }
    fun add(r: Run) { if (r.quiet) return; val s = Words.end(r).first; if (s.isEmpty()) return; all().add(0, Line(System.currentTimeMillis(), names.entries.firstOrNull { it.value == r.icon }?.key ?: "copy", s, r)); while (all().size > 120) all().removeAt(all().size - 1); App.prefs.edit().putString("past", org.json.JSONArray(all().map { org.json.JSONArray(listOf(it.at, it.icon, it.text)) }).toString()).apply() }
    fun lines(): List<Line> = all().toList(); fun clear() { all().clear(); App.prefs.edit().remove("past").apply() }
    fun icon(x: Line) = names[x.icon] ?: R.drawable.ic_copy
    val undone = HashSet<String>()
}
class PastPage(a: Host) : Screen(a) {
    private lateinit var body: LinearLayout
    override fun make(): View { body = a.col(); draw(); return page(head(t("اللي اتعمل", "What was done"), null, a.iconButton(R.drawable.ic_close, t("امسح القايمة", "Clear the list")) { Past.clear(); draw() }), body) }
    private fun draw() { body.removeAllViews(); val l = Past.lines(); if (l.isEmpty()) { body.put(a.text(t("لسه مفيش حاجة. أي نقل أو نسخ أو مسح هتلاقيه هنا.", "Nothing yet. Every move, copy and delete will be listed here."), 15, K.SOFT, 500).mid().pad(20, 60)); return }; val d = Days(); var was = ""
        for (x in l) { val k = d.of(x.at); if (k != was) { was = k; body.put(a.heading(k), top = if (body.childCount == 0) 2 else 18) }; val u = x.run?.job?.undo; val back = x.run != null && u != null && !u.empty && x.run.job !is TakeBack && x.run.job.id !in Past.undone
            body.put(a.row(a.icon(Past.icon(x), 21), a.col(a.text(x.text, 14.5, K.TEXT, 500, 3), a.text(date(x.at), 12.5, K.SOFT), gap = 3).grow(), gap = 13).apply { background = round(K.CARD, a.dp(18).toFloat()); pad(14, 11); if (back) addView(a.chip(t("تراجع", "Undo"), res = R.drawable.ic_undo) { Past.undone.add(x.run!!.job.id); Jobs.undo(x.run); draw() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = a.dp(8) }) }, top = 8) } }
    override fun finished(r: Run) = draw()
}
