package com.owlfile.app

import android.graphics.*
import android.os.FileObserver
import android.view.*
import android.widget.*
import com.owlfile.core.*

/** One folder on the screen, with the way to it above and its files below. */
class Pane(val a: Host, start: Loc, val kind: Kind = Kind.FULL) : FrameLayout(a), FilesView.Owner, Spot {
    enum class Kind { FULL, FOLDER, FILE, FILES }
    var loc = start; private set
    val list = FilesView(a); private val way = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }; private val wayBox = HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(way) }
    private val info = a.text("", 12.5, K.SOFT, 400, 1); private val sort = a.chip("", res = R.drawable.ic_sort) { sortSheet() }; private val look = a.iconButton(R.drawable.ic_grid, t("شكل القايمة", "Layout"), K.SOFT, 40) { lookSheet() }
    private val none = FrameLayout(a); private val wait = ProgressBar(a).apply { indeterminateTintList = android.content.res.ColorStateList.valueOf(K.SOFT); visibility = View.GONE }
    private val past = ArrayList<Pair<Loc, Int>>(); private var task: Task? = null; private var watch: FileObserver? = null; private var all: List<Node> = emptyList(); var onScreen = false; private set
    var onMove: () -> Unit = {}; var onPick: () -> Unit = {}; var onFile: ((Node) -> Unit)? = null; var suits: (Node) -> Boolean = { true }; var flash: String? = null
    init {
        val sub = a.row(sort, info.grow(), look, gap = 9).apply { setPaddingRelative(a.dp(14), 0, a.dp(8), a.dp(4)) }; (info.layoutParams as LinearLayout.LayoutParams).marginStart = a.dp(10)
        val f = FrameLayout(a).apply { addView(list, LayoutParams(-1, -1)); addView(none, LayoutParams(-1, -1)); addView(wait, LayoutParams(a.dp(34), a.dp(34), Gravity.CENTER)) }
        addView(a.col().apply { put(wayBox); put(sub); addView(f, LinearLayout.LayoutParams(-1, 0, 1f)) }, LayoutParams(-1, -1)); wayBox.setPadding(a.dp(8), 0, a.dp(8), 0); wayBox.clipToPadding = false
        list.owner = this; list.below = a.dp(if (kind == Kind.FULL) 92 else 20); list.picking = kind == Kind.FULL; list.alwaysPick = kind == Kind.FILES; list.swipes = kind == Kind.FULL
    }
    val title get() = Places.title(loc)

    fun go(to: Loc, from: RectF? = null, back: Boolean = false, at: Int = 0) {
        if (to == loc) { list.top(); return }; Pace.mark("go ${to.name}"); if (!back) { past.add(loc to list.scroll); if (past.size > 60) past.removeAt(0) }
        val old = loc; loc = to; Safebox.secure(a); list.clear(); if (kind == Kind.FULL) Places.went(to); load(true, at, from, back); if (old.fs is ArcFs && old.fs !== to.fs && past.none { it.first.fs === old.fs }) (old.fs as ArcFs).close()
    }
    /** One step back, or up when there is nowhere to go back to. */
    fun back(): Boolean {
        if (kind == Kind.FULL && list.choosing) { list.clear(); return true }
        while (past.isNotEmpty()) { val (l, s) = past.removeAt(past.size - 1); if (l != loc && Places.fs(l.fs.id) != null) { go(l, back = true, at = s); return true } }
        return false
    }
    fun leave(fs: Fs) { past.removeAll { it.first.fs === fs }; if (loc.fs === fs) go((fs as? ArcFs)?.outer?.up ?: Places.volumes[0].top, back = true) }

    private class Wish(val at: Int, val from: RectF?, val back: Boolean)
    /** The folder just walked into and not shown yet. A second look that overtakes the first one still opens it as new. */
    private var wish: Wish? = null
    private val slow = Runnable { if (wish != null) { wait.visibility = View.VISIBLE; list.show(emptyList(), true) } }
    fun load(new: Boolean, place: Int = 0, spot: RectF? = null, returning: Boolean = false) {
        task?.stop(); if (new) { wish = Wish(place, spot, returning); crumbs(); onMove(); none.removeAllViews(); ui.removeCallbacks(slow); ui.postDelayed(slow, 260) }
        val here = loc; val w = wish; val fresh = w != null; val at = w?.at ?: 0; val from = w?.from; val back = w?.back ?: false
        val hidden = Opt.hidden; val o = Order(By.entries[Opt.by], Opt.down, Opt.foldersFirst)
        task = later({ val l = here.fs.list(here.path).filter { n -> (hidden || !n.hidden) && !n.name.startsWith(Transfer.PART) && n.name != Bin.NAME && n.name != VaultFs.NAME && (n.dir || kind != Kind.FOLDER) }; o.sort(if (kind == Kind.FILE || kind == Kind.FILES) l.filter { it.dir || suits(it) } else l) }, { f -> if (here == loc) { ui.removeCallbacks(slow); wish = null; wait.visibility = View.GONE; broken(f) } }) { l ->
            if (here != loc) return@later; ui.removeCallbacks(slow); wish = null; wait.visibility = View.GONE; all = l; list.show(l, fresh, at); if (fresh) { enter(from, back); if (kind == Kind.FULL && l.isNotEmpty() && !App.prefs.getBoolean("leaned", false)) postDelayed({ if (onScreen && isShown) { App.prefs.edit().putBoolean("leaned", true).apply(); list.lean() } }, 900) }; val d = l.count { it.dir }; val f = l.size - d; info.text = listOf(if (d > 0) folders(d.toLong()) else "", if (f > 0) files(f.toLong()) else "").filter { it.isNotEmpty() }.joinToString("، ").let { if (App.arabic) it else it.replace("،", ",") }
            none.removeAllViews(); if (l.isEmpty()) empty(); flash?.let { k -> flash = null; list.reveal(k) }; if (fresh) watch()
        }
        if (fresh) sortLook()
    }
    private fun enter(from: RectF?, back: Boolean) { if (Ease.still) return; list.pivotX = from?.centerX() ?: (list.width / 2f); list.pivotY = from?.centerY() ?: (list.height * .3f); val s = if (back) 1.1f else if (from != null) .72f else .94f; Ease.run(300, end = { list.scaleX = 1f; list.scaleY = 1f; list.alpha = 1f }) { list.scaleX = lerp(s, 1f, it); list.scaleY = list.scaleX; list.alpha = minOf(1f, it * 1.6f) } }
    private fun watch() { watch?.stopWatching(); watch = null; if (loc.fs !== Places.phone || !onScreen) return; val m = FileObserver.CREATE or FileObserver.DELETE or FileObserver.MOVED_FROM or FileObserver.MOVED_TO or FileObserver.CLOSE_WRITE or FileObserver.DELETE_SELF; @Suppress("DEPRECATION") watch = object : FileObserver(loc.path, m) { override fun onEvent(e: Int, p: String?) { if (p != null && p.startsWith(Transfer.PART)) return; ui.removeCallbacks(again); ui.postDelayed(again, 450) } }.also { it.startWatching() } }
    private val again = Runnable { if (onScreen) load(false) }
    fun on(v: Boolean) { if (v == onScreen) return; onScreen = v; Safebox.secure(a); if (v) { a.spots.add(0, this); if (all.isNotEmpty() || none.childCount > 0) load(false); watch() } else { a.spots.remove(this); watch?.stopWatching(); watch = null } }
    fun changed(l: kotlin.collections.Set<Loc>) { if (l.isEmpty() || l.any { it.fs.id == loc.fs.id && (it.path == loc.path || up(it.path) == loc.path) }) { ui.removeCallbacks(again); load(false) } else list.invalidate() }

    // Above the files
    private var spotsOf = ArrayList<Pair<View, Loc>>()
    private fun crumbs() {
        way.removeAllViews(); spotsOf.clear(); val tr = Places.trail(loc); if (tr.size > 0 && kind == Kind.FULL) {}
        for ((i, l) in tr.withIndex()) { val last = i == tr.size - 1; if (i > 0) way.addView(a.icon(R.drawable.ic_chevron, 13, K.DIM).apply { scaleX = if (App.arabic) 1f else -1f }); val v = Places.volumeOf(l)?.takeIf { it.top == l }; val n = if (v != null) v.title else Places.title(l)
            val c = a.row(gap = 6).apply { if (i == 0) addView(a.icon(v?.icon ?: if (l.fs.id == "vault") R.drawable.ic_lock else if (l.fs.id.startsWith("net")) R.drawable.ic_server else R.drawable.ic_folder, 17, if (last) K.TEXT else K.SOFT)); addView(a.text(n, if (last) 15 else 14, if (last) K.TEXT else K.SOFT, if (last) 600 else 400, 1).free().apply { maxWidth = a.dp(220) }, LinearLayout.LayoutParams(-2, -2).apply { if (i == 0) marginStart = a.dp(6) }); pad(8, 0); minimumHeight = a.dp(44); background = a.press(K.CLEAR, 14); tap(n) { if (last) list.top() else go(l, back = false) }; setOnLongClickListener { Acts(a).copy(l.path, t("المسار اتنسخ", "The path is copied")); true } }
            way.addView(c); spotsOf.add(c to l) }
        wayBox.post { wayBox.fullScroll(if (App.arabic) View.FOCUS_LEFT else View.FOCUS_RIGHT) }
    }
    private fun by(b: By) = when (b) { By.NAME -> t("الاسم", "Name"); By.DATE -> t("التاريخ", "Date"); By.SIZE -> t("الحجم", "Size"); By.TYPE -> t("النوع", "Kind") }
    private fun sortLook() { (sort.getChildAt(1) as TextView).text = by(By.entries[Opt.by]) + if (Opt.down) " ↓" else " ↑"; sort.background = a.press(K.RAISED, 20); look.setImageResource(if (list.mode < 2) R.drawable.ic_list else R.drawable.ic_grid) }
    private fun sortSheet() { val s = Sheet(a, t("رتّب حسب", "Sort by")); fun set(b: By, d: Boolean) { Opt.by = b.ordinal; Opt.down = d; s.dismiss(); sortLook(); a.stack.forEach { it.changed(emptySet()) } }
        val now = By.entries[Opt.by]; fun w(b: By) = when (b) { By.NAME -> t("من أ لـ ي", "A to Z") to t("من ي لـ أ", "Z to A"); By.DATE -> t("الأحدث الأول", "Newest first") to t("الأقدم الأول", "Oldest first"); By.SIZE -> t("الأكبر الأول", "Largest first") to t("الأصغر الأول", "Smallest first"); By.TYPE -> t("من أ لـ ي", "A to Z") to t("من ي لـ أ", "Z to A") }
        for (b in By.entries) { val flip = b == By.DATE || b == By.SIZE; val (x, y) = w(b); s.put(a.row(a.text(by(b), 15, K.TEXT, 500).apply { layoutParams = LinearLayout.LayoutParams(a.dp(64), -2) }, a.chip(x, now == b && Opt.down == flip) { set(b, flip) }, a.chip(y, now == b && Opt.down != flip) { set(b, !flip) }, gap = 8), top = 10) }
        s.put(a.group(a.item(R.drawable.ic_folder, t("الفولدرات فوق", "Folders first"), end = Toggle(a, Opt.foldersFirst, t("الفولدرات فوق", "Folders first")) { Opt.foldersFirst = it; load(false) }), a.item(R.drawable.ic_eye, t("الملفات المخفية", "Hidden files"), end = Toggle(a, Opt.hidden, t("الملفات المخفية", "Hidden files")) { Opt.hidden = it; a.stack.forEach { x -> x.changed(emptySet()) } })).apply { background = round(K.BG, a.dp(18).toFloat()) }, top = 18); s.show() }
    private fun lookSheet() { val s = Sheet(a, t("شكل القايمة", "Layout"), t("أو قرّب وبعّد بصباعين على القايمة نفسها.", "Or pinch the list itself with two fingers.")); val w = Wrap(a); for ((i, n) in listOf(t("مضغوطة", "Compact"), t("قايمة", "List"), t("مربعات صغيرة", "Small squares"), t("مربعات", "Squares"), t("مربعات كبيرة", "Large squares")).withIndex()) w.addView(a.chip(n, list.mode == i, if (i < 2) R.drawable.ic_list else R.drawable.ic_grid) { s.dismiss(); list.mode(i) }); s.put(w).show() }

    private fun broken(f: Fail) {
        all = emptyList(); list.show(emptyList(), true); info.text = ""; if (Places.closed(loc)) return shut(); none.removeAllViews()
        none.addView(say(Words.fail(f, loc.name), if (f.why == Why.DENIED && f.note == "card") t("ادّي الإذن", "Give permission") else t("جرّب تاني", "Try again")) { if (f.why == Why.DENIED && f.note == "card") Acts(a).door(loc.path) { if (it) load(true) } else load(true) }) }
    private fun shut() { none.removeAllViews(); none.addView(say(t("أندرويد قافل الفولدر ده على كل البرامج.", "Android closes this folder to every app."), t("يعني إيه؟", "What does that mean?")) { Acts(a).closed(loc) }) }
    private fun empty() { if (Places.closed(loc)) return shut(); none.removeAllViews(); none.addView(say(when (kind) { Kind.FOLDER -> t("مفيش فولدرات هنا.", "No folders here."); Kind.FULL -> t("الفولدر ده فاضي.", "This folder is empty."); else -> t("مفيش ملفات من النوع المطلوب هنا.", "No files of the wanted kind here.") }, null) {}) }
    private fun say(s: String, act: String?, f: () -> Unit) = a.col(Eye(a).apply { lid = 1f; lively = false; follows = false; alpha = .5f; layoutParams = LinearLayout.LayoutParams(a.dp(104), a.dp(100)).apply { gravity = Gravity.CENTER_HORIZONTAL } }, a.text(s, 15, K.SOFT, 500).mid(), gap = 16).apply { gravity = Gravity.CENTER; pad(36, 0); setPadding(paddingLeft, 0, paddingRight, a.dp(70)); if (act != null) put(a.button(act, false, 0, f).apply { layoutParams = LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL } }, top = 16); layoutParams = FrameLayout.LayoutParams(-1, -1) }

    // What the list says
    override fun open(n: Node, at: RectF) { if (n.dir) go(n.loc, at) else if (kind == Kind.FILES) list.pick(n) else onFile?.invoke(n) ?: Acts(a).open(n, all.filter { !it.dir }, at) }
    override fun picked() { if (kind == Kind.FULL) a.bars(if (list.picked.isEmpty()) null else Acts(a).bar(list.picked.values.toList()) { list.clear() }); onPick() }
    override fun menu(n: Node, at: RectF) = Acts(a).menu(listOf(n), { list.pick(n, true) })
    override fun pushed(n: Node, shelf: Boolean) { if (shelf) { list.rect(n)?.let { a.fly(n, it, list) }; Shelf.put(listOf(n), Shelf.move, false); list.dropPush() } else { Acts(a).bin(listOf(n)); if (Places.bin(n.loc) == null || Opt.askBin || n.fs is ArcFs) list.dropPush() } }
    override fun modeChanged(m: Int) { Opt.mode = m; sortLook() }
    override fun refresh() = load(false)
    override fun lift(l: List<Node>, x: Float, y: Float) = a.lift(l, x, y)

    // Things carried over it
    private var held: Loc? = null; private var under: String? = null; private val pos = IntArray(2); private var cr: View? = null
    private fun box(v: View, x: Float, y: Float): Boolean { v.getLocationOnScreen(pos); return x >= pos[0] && x < pos[0] + v.width && y >= pos[1] && y < pos[1] + v.height }
    private val dive = Runnable { val h = held; if (h != null && h != loc) { buzz(true); go(h) } }
    override fun over(x: Float, y: Float, l: List<Node>): Boolean {
        if (!isShown || !box(this, x, y)) { out(); return false }
        val c = spotsOf.firstOrNull { box(it.first, x, y) }; if (c != null) { aim(c.second, null, c.first); return l.none { it.loc.up == c.second } }
        if (!box(list, x, y)) { out(); return false }; val ly = y - pos[1]; list.far = ly; val n = list.at(x - pos[0], ly); val into = n?.takeIf { it.dir && l.none { k -> k.key == n.key } }
        if (into != null) { aim(into.loc, into.key, null); return true }; aim(loc, null, null); return l.none { it.loc.up == loc }
    }
    private fun aim(l: Loc, key: String?, crumb: View?) { if (cr !== crumb) { cr?.background = a.press(K.CLEAR, 14); crumb?.background = round(K.PICK, a.dp(14).toFloat(), K.MAIN, a.dp(1.5)); cr = crumb }; if (held == l && under == key) return; held = l; under = key; list.hover = key; removeCallbacks(dive); if (key != null || crumb != null) postDelayed(dive, 900) }
    override fun out() { held = null; under = null; list.hover = null; list.far = 0f; removeCallbacks(dive); cr?.background = a.press(K.CLEAR, 14); cr = null }
    override fun drop(x: Float, y: Float, l: List<Node>) { val to = held ?: loc; out(); a.choose(t("${things(l.size.toLong())} لـ ${iso(Places.title(to))}", "${things(l.size.toLong())} to ${iso(Places.title(to))}"), null, listOf(Choice(R.drawable.ic_cut, t("انقل هنا", "Move here")) { list.clear(); Acts(a).put(l.map { it.loc }, to, true) }, Choice(R.drawable.ic_copy, t("انسخ هنا", "Copy here")) { list.clear(); Acts(a).put(l.map { it.loc }, to, false) })) }
    init { load(true) }
}

/** The files, in as many tabs as the owner likes, and two of them side by side when there is room. */
class FilesPage(a: Host) : Screen(a) {
    override val root get() = true
    override val secret get() = tabs.any { it.onScreen && it.loc.fs.id == "vault" }
    val tabs = ArrayList<Pane>(); var at = 0; private set; private var side = false; private var right = 1
    private lateinit var strip: LinearLayout; private lateinit var box: LinearLayout; private lateinit var stripBox: HorizontalScrollView; private lateinit var add: View; private var on = false
    val pane get() = tabs[if (side) right.coerceIn(0, tabs.size - 1) else at]; private var focus = 0
    override fun make(): View {
        strip = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }; stripBox = HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(strip) }; box = LinearLayout(a)
        val top = a.row(stripBox.apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }, a.iconButton(R.drawable.ic_search, t("بحث", "Search"), size = 44) { a.push(FindPage(a, now().loc)) }, a.iconButton(R.drawable.ic_more, t("المزيد", "More"), size = 44) { more() }).apply { setPaddingRelative(a.dp(10), a.dp(5), a.dp(4), a.dp(1)) }
        add = a.icon(R.drawable.ic_plus, 58, K.ON).apply { pad(17); background = a.press(K.MAIN, 20); elevation = a.dp(4).toFloat(); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES; tap(t("جديد", "New")) { fresh() }; springy() }
        if (tabs.isEmpty()) restore(); val f = FrameLayout(a).apply { addView(a.col().apply { put(top); addView(box, LinearLayout.LayoutParams(-1, 0, 1f)) }); addView(add, FrameLayout.LayoutParams(a.dp(58), a.dp(58), Gravity.BOTTOM or Gravity.END).apply { setMargins(a.dp(18), 0, a.dp(18), a.dp(16)); marginEnd = a.dp(18) }) }
        lay(); return f
    }
    private fun restore() { val l = App.prefs.getString("tabs", "")!!.split('\n').filter { it.startsWith("file|") }.mapNotNull { Places.loc(it) }.filter { java.io.File(it.path).isDirectory }; for (x in l.take(8)) tabs.add(pane(x)); if (tabs.isEmpty()) tabs.add(pane(Places.volumes[0].top)); at = App.prefs.getInt("tab", 0).coerceIn(0, tabs.size - 1) }
    private fun keep() { App.prefs.edit().putString("tabs", tabs.joinToString("\n") { it.loc.key }).putInt("tab", at).apply() }
    private fun pane(l: Loc) = Pane(a, l).also { p -> p.onMove = { if (this::strip.isInitialized) { draw(); keep(); a.trayAgain() } }; p.onPick = { add.visibility = if (p.list.choosing) View.GONE else View.VISIBLE } }
    fun now(): Pane = if (side && focus == 1 && tabs.size > 1) tabs[right] else tabs[at]
    private val wide get() = a.resources.configuration.screenWidthDp >= 600 && Opt.panes
    private fun lay() {
        side = wide; if (side && tabs.size < 2) tabs.add(pane(Places.volumes.getOrNull(1)?.top ?: Places.volumes[0].top)); if (side && right == at) right = if (at == 0) 1 else 0
        box.removeAllViews(); tabs.forEach { p -> (p.parent as? ViewGroup)?.removeView(p); if (on) p.on(p === tabs[at] || side && p === tabs[right]) }
        val l = if (side) listOf(tabs[at], tabs[right]) else listOf(tabs[at])
        for ((i, p) in l.withIndex()) { if (i > 0) box.addView(View(a).apply { setBackgroundColor(K.LINE) }, LinearLayout.LayoutParams(a.dp(1), -1)); val w = object : FrameLayout(a) { override fun onInterceptTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_DOWN && focus != i) { focus = i; draw(); a.trayAgain() }; return false } }; w.addView(p); box.addView(w, LinearLayout.LayoutParams(0, -1, 1f)) }
        draw()
    }
    private fun draw() {
        strip.removeAllViews(); for ((i, p) in tabs.withIndex()) { val cur = p === now(); val shown = cur || side && (i == at || i == right)
            strip.addView(a.row(a.text(p.title, 13.5, if (cur) K.ON else K.TEXT, if (cur) 600 else 500, 1).free().apply { maxWidth = a.dp(130) }, gap = 2).apply { if (cur && tabs.size > (if (side) 2 else 1)) addView(a.iconButton(R.drawable.ic_close, t("اقفل التبويب", "Close tab"), K.ON, 34) { close(i) }); minimumHeight = a.dp(38); setPaddingRelative(a.dp(14), 0, a.dp(if (cur && tabs.size > (if (side) 2 else 1)) 2 else 14), 0); background = a.press(if (cur) K.MAIN else if (shown) K.PICK else K.RAISED, 19); tap(p.title) { select(i) }; isSelected = cur }, LinearLayout.LayoutParams(-2, a.dp(38)).apply { marginEnd = a.dp(7) }) }
        strip.addView(a.iconButton(R.drawable.ic_plus, t("تبويب جديد", "New tab"), K.SOFT, 40) { open(Places.volumes[0].top) })
    }
    fun select(i: Int) { if (i !in tabs.indices) return; if (side) { if (i == at) focus = 0 else if (i == right) focus = 1 else { if (focus == 0) at = i else right = i; lay() }; draw(); a.trayAgain(); return }; if (i == at) { tabs[i].list.top(); return }; val dir = if ((i > at) != App.arabic) 1 else -1; tabs[at].list.clear(); at = i; lay(); keep(); val p = tabs[i]; Ease.run(230) { p.alpha = it; p.translationX = a.dp(40) * dir * (1 - it) } }
    fun open(l: Loc) { val i = tabs.indexOfFirst { it.loc == l }; if (i >= 0 && l != Places.volumes[0].top) return select(i); if (tabs.size >= 12) { a.snack(t("12 تبويب كفاية. اقفل واحد الأول.", "12 tabs are enough. Close one first."), ms = 2500); return }; tabs.add(pane(l)); select(tabs.size - 1); stripBox.post { stripBox.fullScroll(if (App.arabic) View.FOCUS_LEFT else View.FOCUS_RIGHT) } }
    private fun close(i: Int) { val p = tabs.removeAt(i); p.on(false); (p.parent as? ViewGroup)?.removeView(p); if (at > i || at >= tabs.size) at = maxOf(0, at - 1); if (right > i || right >= tabs.size) right = maxOf(0, right - 1); lay(); keep() }
    /** Shows a folder in the tab at hand, or a new one when that is busy choosing. */
    fun go(l: Loc, flash: String? = null) { view; val p = now(); p.flash = flash; if (p.loc == l) { flash?.let { p.list.reveal(it) } } else p.go(l) }
    override fun shown() { on = true; tabs.forEach { p -> p.on(p === tabs[at] || side && p === tabs[right]) }; if (now().list.choosing) now().picked() }
    override fun hidden() { on = false; tabs.forEach { it.on(false) } }
    override fun back() = now().back()
    override fun changed(l: kotlin.collections.Set<Loc>) { val gone = tabs.filter { p -> p.loc.fs === Places.phone && Places.volumeOf(p.loc) == null || Places.fs(p.loc.fs.id) == null }; gone.forEach { it.go(Places.volumes[0].top) }; tabs.forEach { if (it.isShown) it.changed(l) } }
    override fun finished(r: Run) { val m = r.job.made.firstOrNull() ?: return; if (r.job is Transfer || r.job is Unpack || r.job is Packing || r.job is RenameAll || r.job is TakeBack || r.job is Restore) tabs.filter { it.isShown && it.loc == m.up }.forEach { p -> ui.postDelayed({ p.list.reveal(m.key) }, 380) } }
    override fun resized() { if (wide != side) lay() }
    private fun fresh() { val l = now().loc; if (!l.fs.writable) { a.snack(t("المكان ده للقراءة بس.", "This place is read-only."), ms = 2500); return }; a.choose(t("جديد في ${iso(Places.title(l))}", "New in ${iso(Places.title(l))}"), null, listOf(Choice(R.drawable.ic_folderplus, t("فولدر", "Folder")) { Acts(a).make(l, false) { x -> now().flash = x.key; now().load(false) } }, Choice(R.drawable.ic_fileplus, t("ملف نص", "Text file")) { Acts(a).make(l, true) { x -> later({ x.stat() }) { if (it != null) a.push(TextPage(a, it, true)) } } }, Choice(R.drawable.ic_tabs, t("تبويب", "Tab")) { open(l.up.takeIf { Places.volumeOf(l) != null && l != Places.volumeOf(l)!!.top } ?: Places.volumes[0].top) })) }
    private fun more() { val p = now(); val l = p.loc; val phone = l.fs === Places.phone; val c = arrayListOf(Choice(R.drawable.ic_all, t("حدّد الكل", "Select all")) { p.list.pickAll() }, Choice(R.drawable.ic_invert, t("اعكس التحديد", "Invert selection")) { p.list.flip() }, Choice(R.drawable.ic_refresh, t("حدّث", "Refresh")) { p.load(false) })
        if (Places.volumeOf(l)?.top != l && l.path != "/") c.add(Choice(if (Places.starred(l)) R.drawable.ic_starfull else R.drawable.ic_star, if (Places.starred(l)) t("شيل من المفضلة", "Remove from favourites") else t("ضيف الفولدر للمفضلة", "Add this folder to favourites")) { Places.star(l, !Places.starred(l)); a.snack(if (Places.starred(l)) t("في المفضلة على الرئيسية", "In favourites, on the home page") else t("اتشال من المفضلة", "Removed from favourites"), ms = 2500) })
        if (phone) { c.add(Choice(R.drawable.ic_tidy, t("رتّب الفولدر ده", "Tidy this folder"), t("كل نوع أو كل شهر في فولدر", "A folder for each kind or month")) { Chores.tidy(a, l) }); c.add(Choice(R.drawable.ic_rings, t("إيه اللي واكل المساحة هنا", "What takes up space here")) { a.push(HeapPage(a, l)) }) }
        if (a.resources.configuration.screenWidthDp >= 600) c.add(Choice(R.drawable.ic_panes, if (Opt.panes) t("صفحة واحدة", "One pane") else t("صفحتين جنب بعض", "Two panes")) { Opt.panes = !Opt.panes; lay() })
        c.add(Choice(R.drawable.ic_info, t("التفاصيل", "Details")) { later({ l.stat() }) { if (it != null) Acts(a).about(listOf(it)) } }); a.choose(Places.title(l), null, c) }
}

/** Picks a folder for something. */
open class FolderPage(a: Host, private val label: String, private val start: Loc, private val f: (Loc) -> Unit) : Screen(a) {
    protected lateinit var pane: Pane
    override fun make(): View { pane = Pane(a, if (start.fs.writable) start else Places.volumes[0].top, Pane.Kind.FOLDER); val go = a.button(label) { val l = pane.loc; if (!l.fs.writable) a.snack(t("المكان ده للقراءة بس.", "This place is read-only.")) else { a.pop(); f(l) } }; val spots = LinearLayout(a)
        for (v in Places.volumes.filter { it.open }) spots.addView(a.chip(v.title, res = v.icon) { pane.go(v.top) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = a.dp(7) }); for (l in (listOf("Download", "Documents", "DCIM").map { Loc(Places.phone, Places.main + "/" + it) }.filter { java.io.File(it.path).isDirectory } + Places.stars.filter { it.startsWith("file|") }.mapNotNull { Places.loc(it) }.filter { java.io.File(it.path).isDirectory } + Places.ways.filter { it.startsWith("file|") }.mapNotNull { Places.loc(it) }.filter { java.io.File(it.path).isDirectory }).distinct().take(12)) spots.addView(a.chip(Places.title(l), res = R.drawable.ic_folder) { pane.go(l) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = a.dp(7) })
        return a.col().apply { put(head(t("اختار المكان", "Choose a place"), null, a.iconButton(R.drawable.ic_folderplus, t("فولدر جديد", "New folder")) { Acts(a).make(pane.loc, false) { pane.go(it) } })); put(Slide(a).apply { isHorizontalScrollBarEnabled = false; addView(spots); setPadding(a.dp(14), 0, a.dp(14), a.dp(4)); clipToPadding = false }); addView(pane, LinearLayout.LayoutParams(-1, 0, 1f)); put(go, top = 6, bottom = 10, side = 14) } }
    override fun shown() = pane.on(true); override fun hidden() = pane.on(false); override fun back() = pane.back(); override fun changed(l: kotlin.collections.Set<Loc>) = pane.changed(l)
}
/** An archive opened from another app. */
class ArcPage(a: Host, private val l: Loc) : Screen(a) { private lateinit var pane: Pane
    override fun make(): View { pane = Pane(a, l); return a.col().apply { put(head((l.fs as ArcFs).outer.name, null, a.button(t("فك الكل", "Unpack all")) { val fs = l.fs as ArcFs; Acts(a).folder(t("فك هنا", "Unpack here"), Loc(Places.phone, Places.main + "/Download")) { to -> Acts(a).out(fs, listOf(Loc(fs, "/")), to) } }.apply { layoutParams = LinearLayout.LayoutParams(-2, -2) })); addView(pane, LinearLayout.LayoutParams(-1, 0, 1f)) } }
    override fun shown() = pane.on(true); override fun hidden() = pane.on(false); override fun back() = pane.back() }
