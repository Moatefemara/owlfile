package com.owlfile.app

import android.graphics.*
import android.os.FileObserver
import android.view.*
import android.widget.*
import com.owlfile.core.*
import kotlin.math.abs

/** One folder on the screen, with the way to it above and its files below. */
class Pane(val a: Host, start: Loc, val kind: Kind = Kind.FULL) : FrameLayout(a), FilesView.Owner, Spot {
    enum class Kind { FULL, FOLDER, FILE, FILES }
    companion object { const val TREE = 8 }
    var loc = start; private set
    val list = FilesView(a); private val way = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }; private val wayBox = HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(way) }
    private val info = a.text("", 12.5, K.SOFT, 400, 1); private val sort = a.chip("", res = R.drawable.ic_sort) { Views.sort(this) }; private val shape = a.iconButton(R.drawable.ic_grid, t("طريقة العرض", "View"), K.SOFT, 40) { Views.look(this) }; private val sieve = a.iconButton(R.drawable.ic_filter, t("فلتر", "Filter"), K.SOFT, 40) { sieve() }
    private val chips = LinearLayout(a); private val chipBox = Slide(a).apply { isHorizontalScrollBarEnabled = false; addView(chips); setPadding(a.dp(14), 0, a.dp(14), a.dp(5)); clipToPadding = false; visibility = View.GONE }; private val columns = LinearLayout(a)
    private val none = FrameLayout(a)
    private val past = ArrayList<Pair<Loc, Int>>(); private val ahead = ArrayList<Pair<Loc, Int>>(); private var task: Task? = null; private var watch: FileObserver? = null; private var all: List<Node> = emptyList(); var onScreen = false; private set
    var onMove: () -> Unit = {}; var onPick: () -> Unit = {}; var onRoll: (Int) -> Unit = {}; var onFile: ((Node) -> Unit)? = null; var suits: (Node) -> Boolean = { true }; var flash: String? = null
    /** How this folder is looked at now. */
    var look = if (kind == Kind.FULL) Look.of(start) else Look(FilesView.LIST, Opt.by, Opt.down, 0); private set
    private var only: String? = null; private val shut = HashSet<String>(); private val unfolded = HashSet<String>(); private val depths = HashMap<String, Int>(); private val branches = HashMap<String, List<Node>>()
    init {
        val sub = a.row(sort, info.grow(), sieve, shape, gap = 2).apply { setPaddingRelative(a.dp(14), 0, a.dp(8), a.dp(4)) }; (info.layoutParams as LinearLayout.LayoutParams).marginStart = a.dp(10)
        val f = FrameLayout(a).apply { addView(list, LayoutParams(-1, -1)); addView(none, LayoutParams(-1, -1)) }
        addView(a.col().apply { put(wayBox); put(sub); put(chipBox); put(columns); addView(f, LinearLayout.LayoutParams(-1, 0, 1f)) }, LayoutParams(-1, -1)); wayBox.setPadding(a.dp(8), 0, a.dp(8), 0); wayBox.clipToPadding = false
        list.owner = this; list.below = a.dp(if (kind == Kind.FULL) 92 else 20); list.picking = kind == Kind.FULL; list.alwaysPick = kind == Kind.FILES; list.swipes = kind == Kind.FULL; list.be(shapeOf(look)); sieve.visibility = View.GONE
    }
    val title get() = Places.title(loc); val files get() = all
    private fun shapeOf(l: Look) = if (l.mode == TREE) FilesView.LIST else l.mode

    fun go(to: Loc, from: RectF? = null, back: Boolean = false, at: Int = 0, forth: Boolean = false) {
        if (to == loc) { list.top(); return }; Pace.mark("go ${to.name}"); if (!back) { past.add(loc to list.scroll); if (past.size > 60) past.removeAt(0); if (!forth) ahead.clear() } else { ahead.add(loc to list.scroll); if (ahead.size > 60) ahead.removeAt(0) }
        val old = loc; loc = to; Safebox.secure(a); list.clear(); if (kind == Kind.FULL) Places.went(to); load(true, at, from, back); if (old.fs is ArcFs && old.fs !== to.fs && past.none { it.first.fs === old.fs }) { ahead.removeAll { it.first.fs === old.fs }; (old.fs as ArcFs).close() }
    }
    /** One step back, or up when there is nowhere to go back to. */
    fun back(): Boolean {
        if (kind == Kind.FULL && list.choosing) { list.clear(); return true }; if (only != null) { only = null; again2(); return true }
        while (past.isNotEmpty()) { val (l, s) = past.removeAt(past.size - 1); if (l != loc && Places.fs(l.fs.id) != null) { go(l, back = true, at = s); return true } }
        return false
    }
    /** Where the last step back came from. */
    fun forth(): Boolean { while (ahead.isNotEmpty()) { val (l, s) = ahead.removeAt(ahead.size - 1); if (l != loc && Places.fs(l.fs.id) != null) { go(l, at = s, forth = true); return true } }; return false }
    fun leave(fs: Fs) { past.removeAll { it.first.fs === fs }; ahead.removeAll { it.first.fs === fs }; if (loc.fs === fs) { go((fs as? ArcFs)?.outer?.up ?: Places.volumes[0].top, back = true); ahead.removeAll { it.first.fs === fs } } }

    private class Wish(val at: Int, val from: RectF?, val back: Boolean)
    /** The folder just walked into and not shown yet. A second look that overtakes the first one still opens it as new. */
    private var wish: Wish? = null
    private val slow = Runnable { if (wish != null) { list.be(shapeOf(look)); list.show(emptyList(), true); list.loading = true } }
    private fun seen(n: String, dir: Boolean) = (Opt.hidden || !n.startsWith(".")) && !n.startsWith(Transfer.PART) && n != Bin.NAME && n != VaultFs.NAME && (dir || kind != Kind.FOLDER)
    fun load(new: Boolean, place: Int = 0, spot: RectF? = null, returning: Boolean = false) {
        task?.stop(); val here = loc
        if (new) { wish = Wish(place, spot, returning); only = null; shut.clear(); if (kind == Kind.FULL) { look = Look.of(here); list.folds = look.mode == TREE }; crumbs(); onMove(); none.removeAllViews(); sortLook() }
        val k0 = look; val how = k0.how; val order = Order(By.entries[k0.by.coerceIn(0, 3)], k0.down, Opt.foldersFirst); val plain = kind == Kind.FULL; fun fine(l: List<Node>) = l.filter { seen(it.name, it.dir) && (it.dir || kind != Kind.FILE && kind != Kind.FILES || suits(it)) }
        // What is known of this folder is on the screen before anything is asked of the disk.
        if (new) { val r = if (plain) Lists.ready(here, how) else null; if (r != null) present(r, false) else { ui.removeCallbacks(slow); ui.postDelayed(slow, 110) } }
        val first = wish != null
        task = later({ k ->
            fun early(l: List<Node>) { if (!k.stopped) ui.post { if (!k.stopped && here == loc && wish != null) present(l, false) } }
            val fs = here.fs; val raw = if (fs is LocalFs) {
                var calm = !first; if (first && plain) Lists.old(here)?.let { (h, x) -> calm = true; Pace.mark("kept"); early(if (h == how) fine(x) else order.sort(fine(x))) }
                val names = fs.names(here.path); Pace.mark("names")
                // In a crowded folder the first screenful is asked about first, and shown while the rest is still being read.
                if (first && plain && names.size > 350 && k0.by == 0 && k0.group !in setOf(1, 4) && wish != null) { val guess = names.filter { seen(it, true) }.map { Node(fs, join(here.path, it), extOf(it).isEmpty(), BARE, 0) }; val a1 = order.sort(guess); Pace.mark("sorted"); var mine = false; ui.post { if (!k.stopped && here == loc && wish != null) { mine = true; present(a1, false) } }; val n1 = 70; val top = fs.looks(here.path, a1.take(n1).map { it.name }).associateBy { it.name }; val a2 = a1.mapNotNull { x -> if (x.name in top) top[x.name] else x }; val l1 = if (a2.take(n1).any { x -> x.dir != extOf(x.name).isEmpty() }) order.sort(a2) else a2; ui.post { if (mine && !k.stopped && here == loc) present(l1, false) } }
                // With something on the screen already, the rest is looked at with fewer hands, so that whatever is opened next isn't held up.
                fs.looks(here.path, names.asList(), if (calm) 3 else 8)
            } else fs.list(here.path)
            k.check(); val l = order.sort(fine(raw)); if (plain) { val was = Lists.raw(here); Lists.keep(here, raw, how, l); if (raw.size >= 200 && (was == null || was.size != raw.size || was != raw)) later({ Lists.save(here, order.sort(raw), how) }) }; l
        }, { f -> if (here == loc) { ui.removeCallbacks(slow); wish = null; list.loading = false; Lists.forget(here); broken(f) } }) { l -> if (here == loc) present(l, true) }
    }
    /** Puts files on the screen: as a new folder the first time, and as a change of it after that. */
    private fun present(l: List<Node>, whole: Boolean) {
        val w = wish; wish = null; ui.removeCallbacks(slow)
        if (w == null && l.size == all.size && l == all && pinned == Pins.stamp) { if (whole) { told(l); if (l.isEmpty()) empty() }; return }
        all = l; pinned = Pins.stamp
        if (w != null) { if (kind == Kind.FULL && Look.own(loc) == null && Opt.auto && look.mode < 2 && pictures(l)) { look = look.with(mode = FilesView.SQUARE); sortLook() }
            if (kind == Kind.FULL) list.be(shapeOf(look)); list.show(arrange(l), true, w.at); enter(w.from, w.back)
            if (kind == Kind.FULL && l.isNotEmpty() && !App.prefs.getBoolean("leaned", false)) postDelayed({ if (onScreen && isShown) { App.prefs.edit().putBoolean("leaned", true).apply(); list.lean() } }, 900); watch() }
        else list.show(arrange(l), false)
        told(l); none.removeAllViews(); if (l.isEmpty() && whole) empty(); flash?.let { k -> if (whole || l.any { it.key == k }) { flash = null; list.reveal(k) } }; measure()
    }
    private var pinned = 0
    private fun pictures(l: List<Node>): Boolean { var p = 0; var f = 0; for (n in l) if (!n.dir) { f++; if (Type.of(n).let { it == Type.IMAGE || it == Type.VIDEO }) p++ } ; return p >= 8 && p > f * .8f && l.size - f < p }
    private fun told(l: List<Node>) { var d = 0; var f = 0; var b = 0L; var bare = false; for (n in l) if (n.dir) d++ else { f++; if (n.bare) bare = true else b += n.size }; info.text = listOf(if (d > 0) folders(d.toLong()) else "", if (f > 0) files(f.toLong()) else "").filter { it.isNotEmpty() }.joinToString("، ").let { if (App.arabic) it else it.replace("،", ",") } + if (f > 0 && !bare && b > 0) "  ·  " + size(b) else ""; tellChips(l) }
    /** The shapes of the pictures, read from their first bytes, so that the wall is right before its pictures are. */
    private fun measure() { if (list.mode != FilesView.WALL) return; val l = all.filter { !it.dir && it.fs === Places.phone && Type.of(it) == Type.IMAGE && Ratios[it] == null }.take(3000); if (l.isEmpty()) return; val here = loc; later({ Together.each(l.size) { i -> Head.of(l[i].fs, l[i].path, false)?.let { Ratios.put(l[i], it.ratio) } } }) { if (here == loc && list.mode == FilesView.WALL) list.relay(l.size < 400) {} } }
    /** Everything again from what is already known. */
    private fun again2(move: Boolean = true) { list.show(arrange(all), !move); tellChips(all) }

    // Order, headings, branches
    private fun arrange(l0: List<Node>): List<Any> {
        val l = (if (only == null) l0 else l0.filter { !it.dir && kindOf(it) == only }).let { x -> if (Pins.any && kind == Kind.FULL && x.any { it in Pins }) x.sortedBy { it !in Pins } else x }
        if (list.folds) { depths.clear(); val out = ArrayList<Any>(); fun add(x: List<Node>, d: Int) { for (n in x) { out.add(n); depths[n.key] = d; if (n.dir && n.key in unfolded) branches[n.key]?.let { add(it, d + 1) } } }; add(l, 0); return out }
        return if (look.group == 0 || kind != Kind.FULL) l else group(l)
    }
    private fun group(l: List<Node>): List<Any> { val g = LinkedHashMap<String, ArrayList<Node>>(); val rank = HashMap<String, Long>(); fun put(k: String, r: Long, n: Node) { g.getOrPut(k) { ArrayList() }.add(n); rank[k] = minOf(rank[k] ?: Long.MAX_VALUE, r) }
        val day = Days(); for (n in l) { if (n in Pins) { put(t("متثبّت", "Pinned"), Long.MIN_VALUE, n); continue }; if (n.dir && (Opt.foldersFirst || look.group != 1)) { put(t("فولدرات", "Folders"), Long.MIN_VALUE + 1, n); continue }
            when (look.group) { 1 -> put(day.of(n.time), -n.time, n); 2 -> put(kindOf(n), kinds.indexOf(kindOf(n)).toLong(), n); 3 -> { val c = fold(n.name).trimStart('.', '_', ' ', '-').take(1).uppercase().ifEmpty { "#" }; put(if (c[0].isLetter()) c else "#", if (c[0].isLetter()) c[0].code.toLong() else 0, n) }; else -> { val (s, r) = when { n.size >= 1L shl 30 -> t("أكبر من 1 جيجا", "Over 1 GB") to 0L; n.size >= 100L shl 20 -> t("من 100 ميجا لـ 1 جيجا", "100 MB to 1 GB") to 1L; n.size >= 10L shl 20 -> t("من 10 لـ 100 ميجا", "10 to 100 MB") to 2L; n.size >= 1L shl 20 -> t("من 1 لـ 10 ميجا", "1 to 10 MB") to 3L; else -> t("أقل من 1 ميجا", "Under 1 MB") to 4L }; put(s, r, n) } } }
        val out = ArrayList<Any>(l.size + g.size); for ((k, v) in g.entries.sortedBy { rank[it.key] }) { val c = k in shut; val b = v.sumOf { if (it.dir) 0L else maxOf(0, it.size) }; out.add(Title(k, v.size.toString() + if (b > 0) "  ·  " + size(b) else "", k, c, true)); if (!c) out.addAll(v) }; return out }
    override fun title(t: Title) { if (!t.folds) return; if (!shut.remove(t.key)) shut.add(t.key); again2() }
    private val kinds get() = listOf(t("صور", "Pictures"), t("فيديو", "Videos"), t("صوت", "Audio"), "PDF", "Word", "Excel", "PowerPoint", t("رسومات", "Drawings"), t("نصوص", "Text"), t("مضغوط", "Archives"), t("تطبيقات", "Apps"), t("كتب", "Books"), t("تاني", "Other"))
    private fun kindOf(n: Node): String = kinds[when (Type.of(n)) { Type.IMAGE -> 0; Type.VIDEO -> 1; Type.AUDIO -> 2; Type.PDF -> 3; Type.WORD -> 4; Type.SHEET -> 5; Type.SLIDES -> 6; Type.DRAWING -> 7; Type.TEXT, Type.CODE -> 8; Type.ARCHIVE -> 9; Type.APK -> 10; Type.BOOK -> 11; else -> 12 }]
    private var sieved = false
    private fun sieve() { sieved = !sieved; if (!sieved && only != null) { only = null; again2() }; tellChips(all) }
    private fun tellChips(l: List<Node>) { if (kind != Kind.FULL) return; val g = LinkedHashMap<String, Int>(); if (l.size < 20000) for (n in l) if (!n.dir) g.merge(kindOf(n), 1, Int::plus); sieve.visibility = if (g.size > 1 || only != null) View.VISIBLE else View.GONE; val on = (sieved || only != null) && g.isNotEmpty(); chipBox.visibility = if (on) View.VISIBLE else View.GONE; sieve.imageTintList = android.content.res.ColorStateList.valueOf(if (only != null) K.TEXT else K.SOFT); if (!on) return
        chips.removeAllViews(); fun add(s: String, k: String?) = chips.addView(a.chip(s, only == k) { only = k; again2() }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = a.dp(7) })
        add(t("الكل", "All"), null); for ((k, v) in g.entries.sortedByDescending { it.value }) add("$k  $v", k) }

    // Another way to look
    /** The owner chose another way. It goes for every folder, or for this one when it has a way of its own. */
    fun view(l: Look, here: Boolean = Look.own(loc) != null || l.mode != look.mode && look.mode != Look.usual.mode) { val was = look; look = l; if (here) Look.set(loc, l) else { Look.set(loc, null); Look.usual(l) }; sortLook()
        val tree = l.mode == TREE
        if (was.by != l.by || was.down != l.down) { list.folds = tree; list.mode(shapeOf(l)); branches.clear(); unfolded.clear(); load(false) } else { if (list.folds != tree || was.group != l.group) { list.folds = tree; list.be(shapeOf(l)); again2(false) } else if (list.mode != shapeOf(l)) list.mode(shapeOf(l)); measure() }
        if (!here) a.stack.forEach { s -> (s as? FilesPage)?.tabs?.forEach { p -> if (p !== this) p.relook() } } }
    /** Another tab changed the usual way. */
    private fun relook() { if (kind != Kind.FULL || Look.own(loc) != null) return; val l = Look.of(loc); if (l.how == look.how && l.mode == look.mode) return; look = l; list.folds = l.mode == TREE; list.be(shapeOf(l)); sortLook(); if (onScreen) load(false) else all = emptyList<Node>().also { wish = Wish(0, null, false) } }
    fun dress() { list.dress(); list.relay(false) {}; list.reword(); sortLook() }
    override fun modeChanged(m: Int) { if (kind != Kind.FULL) return; if (look.mode == TREE && m == FilesView.LIST) return; if (look.mode == TREE) { list.folds = false; again2(false) }; if (m != look.mode) view(look.with(mode = m)); sortLook() }
    override fun depth(n: Node) = depths[n.key] ?: 0
    override fun unfolded(n: Node) = n.key in unfolded
    override fun unfold(n: Node) { if (!n.dir) return; if (unfolded.remove(n.key)) { again2(); return }; unfolded.add(n.key); val here = loc; val o = Order(By.entries[look.by.coerceIn(0, 3)], look.down, Opt.foldersFirst); later({ o.sort(n.fs.list(n.path).filter { seen(it.name, it.dir) }) }, { unfolded.remove(n.key); a.snack(Words.fail(it, n.name)) }) { l -> if (here == loc && n.key in unfolded) { branches[n.key] = l; again2(); if (l.isEmpty()) a.snack(t("الفولدر ده فاضي.", "This folder is empty."), ms = 1800) } } }

    private fun enter(from: RectF?, back: Boolean) { if (Ease.still) return; list.pivotX = from?.centerX() ?: (list.width / 2f); list.pivotY = from?.centerY() ?: (list.height * .3f); val s = if (back) 1.06f else if (from != null) .8f else .97f; Ease.run(210, end = { list.scaleX = 1f; list.scaleY = 1f; list.alpha = 1f }) { list.scaleX = lerp(s, 1f, it); list.scaleY = list.scaleX; list.alpha = minOf(1f, .35f + it * 1.3f) } }
    private fun watch() { watch?.stopWatching(); watch = null; if (loc.fs !== Places.phone || !onScreen) return; val m = FileObserver.CREATE or FileObserver.DELETE or FileObserver.MOVED_FROM or FileObserver.MOVED_TO or FileObserver.CLOSE_WRITE or FileObserver.DELETE_SELF; @Suppress("DEPRECATION") watch = object : FileObserver(loc.path, m) { override fun onEvent(e: Int, p: String?) { if (p != null && p.startsWith(Transfer.PART)) return; ui.removeCallbacks(again); ui.postDelayed(again, 450) } }.also { it.startWatching() } }
    private val again = Runnable { if (onScreen) load(false) }
    fun on(v: Boolean) { if (v == onScreen) return; onScreen = v; Safebox.secure(a); if (v) { a.spots.add(0, this); if (all.isNotEmpty() || none.childCount > 0 || wish != null) load(false); watch() } else { a.spots.remove(this); watch?.stopWatching(); watch = null } }
    fun changed(l: kotlin.collections.Set<Loc>) { if (l.isEmpty() || l.any { it.fs.id == loc.fs.id && (it.path == loc.path || up(it.path) == loc.path) }) { ui.removeCallbacks(again); load(false) } else list.invalidate(); if (list.folds && l.isNotEmpty()) for (k in unfolded.toList()) if (l.any { it.key == k || it.up.key == k }) { val x = Places.loc(k) ?: continue; val o = Order(By.entries[look.by.coerceIn(0, 3)], look.down, Opt.foldersFirst); later({ o.sort(x.fs.list(x.path).filter { seen(it.name, it.dir) }) }, { unfolded.remove(k); again2() }) { b -> branches[k] = b; again2() } } }

    // Above the files
    private var spotsOf = ArrayList<Pair<View, Loc>>()
    private fun crumbs() {
        way.removeAllViews(); spotsOf.clear(); val tr = Places.trail(loc)
        for ((i, l) in tr.withIndex()) { val last = i == tr.size - 1; if (i > 0) way.addView(a.icon(R.drawable.ic_chevron, 13, K.DIM).apply { scaleX = if (App.arabic) 1f else -1f }); val v = Places.volumeOf(l)?.takeIf { it.top == l }; val n = if (v != null) v.title else Places.title(l)
            val c = a.row(gap = 6).apply { if (i == 0) addView(a.icon(v?.icon ?: if (l.fs.id == "vault") R.drawable.ic_lock else if (l.fs.id.startsWith("net")) R.drawable.ic_server else R.drawable.ic_folder, 17, if (last) K.TEXT else K.SOFT)); addView(a.text(n, if (last) 15 else 14, if (last) K.TEXT else K.SOFT, if (last) 600 else 400, 1).free().apply { maxWidth = a.dp(220) }, LinearLayout.LayoutParams(-2, -2).apply { if (i == 0) marginStart = a.dp(6) }); pad(8, 0); minimumHeight = a.dp(44); background = a.press(K.CLEAR, 14); tap(n) { if (last) list.top() else go(l, back = false) }; setOnLongClickListener { buzz(true); Views.address(this@Pane, l); true } }
            way.addView(c); spotsOf.add(c to l) }
        wayBox.post { wayBox.fullScroll(if (App.arabic) View.FOCUS_LEFT else View.FOCUS_RIGHT) }
    }
    private fun by(b: By) = when (b) { By.NAME -> t("الاسم", "Name"); By.DATE -> t("التاريخ", "Date"); By.SIZE -> t("الحجم", "Size"); By.TYPE -> t("النوع", "Kind") }
    private fun sortLook() { (sort.getChildAt(1) as TextView).text = by(By.entries[look.by.coerceIn(0, 3)]) + if (look.down) " ↓" else " ↑"; sort.background = a.press(K.RAISED, 20); shape.setImageResource(Views.icon(look.mode)); val tab = look.mode == FilesView.TABLE && kind == Kind.FULL; columns.visibility = if (tab) View.VISIBLE else View.GONE; if (!tab) return
        columns.removeAllViews(); columns.setPaddingRelative(a.dp(16), 0, a.dp(14), a.dp(2)); val z = floatArrayOf(.9f, 1f, 1.16f, 1.34f)[Opt.letters.coerceIn(0, 3)]; fun c(b: By, w: Float) { val on = look.by == b.ordinal; columns.addView(a.text(by(b) + if (on) (if (look.down) " ↓" else " ↑") else "", 12.5, if (on) K.TEXT else K.SOFT, if (on) 600 else 500, 1).apply { gravity = Gravity.CENTER_VERTICAL or if (w > 0) Gravity.END else Gravity.START; if (w > 0) textAlignment = View.TEXT_ALIGNMENT_VIEW_END; background = a.press(K.CLEAR, 10); tap(by(b)) { view(if (on) look.with(down = !look.down) else look.with(by = b.ordinal, down = b != By.NAME)) } }, if (w > 0) LinearLayout.LayoutParams(a.dp(w), a.dp(36)) else LinearLayout.LayoutParams(0, a.dp(36), 1f)) }; c(By.NAME, 0f); c(By.SIZE, 76 * z); c(By.DATE, 104 * z) }

    private fun broken(f: Fail) {
        all = emptyList(); list.show(emptyList(), true); info.text = ""; if (Places.closed(loc)) return shut(); none.removeAllViews()
        none.addView(say(Words.fail(f, loc.name), if (f.why == Why.DENIED && f.note == "card") t("ادّي الإذن", "Give permission") else t("جرّب تاني", "Try again")) { if (f.why == Why.DENIED && f.note == "card") Acts(a).door(loc.path) { if (it) load(true) } else load(true) }) }
    private fun shut() { none.removeAllViews(); none.addView(say(t("أندرويد قافل الفولدر ده على كل البرامج.", "Android closes this folder to every app."), t("يعني إيه؟", "What does that mean?")) { Acts(a).closed(loc) }) }
    private fun empty() { if (Places.closed(loc)) return shut(); none.removeAllViews(); none.addView(say(when (kind) { Kind.FOLDER -> t("مفيش فولدرات هنا.", "No folders here."); Kind.FULL -> t("الفولدر ده فاضي.", "This folder is empty."); else -> t("مفيش ملفات من النوع المطلوب هنا.", "No files of the wanted kind here.") }, null) {}) }
    private fun say(s: String, act: String?, f: () -> Unit) = a.col(Eye(a).apply { lid = 1f; lively = false; follows = false; alpha = .5f; layoutParams = LinearLayout.LayoutParams(a.dp(104), a.dp(100)).apply { gravity = Gravity.CENTER_HORIZONTAL } }, a.text(s, 15, K.SOFT, 500).mid(), gap = 16).apply { gravity = Gravity.CENTER; pad(36, 0); setPadding(paddingLeft, 0, paddingRight, a.dp(70)); if (act != null) put(a.button(act, false, 0, f).apply { layoutParams = LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL } }, top = 16); layoutParams = FrameLayout.LayoutParams(-1, -1) }

    // What the list says
    override fun open(n: Node, at: RectF) { if (n.dir) go(n.loc, at) else if (kind == Kind.FILES) list.pick(n) else onFile?.invoke(n) ?: Acts(a).open(n, list.items.filter { it is Node && !it.dir }.map { it as Node }, at) }
    override fun picked() { if (kind == Kind.FULL) a.bars(if (list.picked.isEmpty()) null else Acts(a).bar(list.picked.values.toList(), list) { list.clear() }, list.picked.values, list); onPick() }
    override fun menu(n: Node, at: RectF) = Acts(a).menu(listOf(n), { list.pick(n, true) })
    override fun pushed(n: Node, p: Pushes.One) = Pushes.act(a, list, n, p) { load(false) }
    override fun refresh() { list.reword(); load(false) }
    override val finds get() = kind == Kind.FULL
    override fun find() { a.push(FindPage(a, loc)) }
    override fun side(back: Boolean): Boolean = if (kind != Kind.FULL) false else if (back) back() || (loc != Places.volumeOf(loc)?.top && loc.path != "/").also { if (it) go(loc.up, back = false) } else forth()
    override fun peek(n: Node, at: RectF): FilesView.Peek? = if (kind == Kind.FULL) Glance(a, n, at, list) else null
    override fun scrolled(y: Int) = onRoll(y)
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
        add = a.icon(R.drawable.ic_plus, 58, K.ON).apply { pad(17); background = a.press(K.MAIN, 20); elevation = a.dp(4).toFloat(); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES; contentDescription = t("جديد", "New"); isClickable = true; isFocusable = true; setOnClickListener { fresh() }; setOnTouchListener(Reach()) }
        if (tabs.isEmpty()) restore(); val f = FrameLayout(a).apply { addView(a.col().apply { put(top); addView(box, LinearLayout.LayoutParams(-1, 0, 1f)) }); addView(add, FrameLayout.LayoutParams(a.dp(58), a.dp(58), Gravity.BOTTOM or Gravity.END).apply { setMargins(a.dp(18), 0, a.dp(18), a.dp(16)); marginEnd = a.dp(18) }) }
        lay(); return f
    }
    private fun restore() { val l = App.prefs.getString("tabs", "")!!.split('\n').filter { it.startsWith("file|") }.mapNotNull { Places.loc(it) }.filter { java.io.File(it.path).isDirectory }; for (x in l.take(8)) tabs.add(pane(x)); if (tabs.isEmpty()) tabs.add(pane(Places.volumes[0].top)); at = App.prefs.getInt("tab", 0).coerceIn(0, tabs.size - 1) }
    private fun keep() { App.prefs.edit().putString("tabs", tabs.joinToString("\n") { it.loc.key }).putInt("tab", at).apply() }
    private fun pane(l: Loc) = Pane(a, l).also { p -> p.onMove = { if (this::strip.isInitialized) { tuck(false); draw(); keep(); a.trayAgain() } }; p.onPick = { add.visibility = if (p.list.choosing) View.GONE else View.VISIBLE }; var was = 0; p.onRoll = { y -> if (this::add.isInitialized && p === now()) { if (y > was + a.dp(6)) tuck(true) else if (y < was - a.dp(6) || y == 0) tuck(false) }; if (abs(y - was) > a.dp(6) || y == 0) was = y } }
    private var tucked = false
    /** The round button steps out of the way while the list goes down. */
    private fun tuck(on: Boolean) { if (on == tucked) return; tucked = on; add.animate().translationY(if (on) a.dp(110).toFloat() else 0f).setDuration(if (Ease.still) 0 else 260).setInterpolator(if (on) Ease.both else Ease.spring) }
    /** Down opens the fan, and the same finger can slide to one of its rows. */
    private inner class Reach : View.OnTouchListener { private var at = 0L
        override fun onTouch(v: View, e: MotionEvent): Boolean { when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { at = android.os.SystemClock.uptimeMillis(); v.buzz(); v.performClick() }; MotionEvent.ACTION_MOVE -> a.fan?.over(e.rawX, e.rawY); MotionEvent.ACTION_UP -> a.fan?.drop() }; return true } }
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
    override fun shown() { on = true; if (this::add.isInitialized) tuck(false); tabs.forEach { p -> p.on(p === tabs[at] || side && p === tabs[right]) }; if (now().list.choosing) now().picked() }
    override fun hidden() { on = false; tabs.forEach { it.on(false) } }
    override fun back() = now().back()
    override fun changed(l: kotlin.collections.Set<Loc>) { val gone = tabs.filter { p -> p.loc.fs === Places.phone && Places.volumeOf(p.loc) == null || Places.fs(p.loc.fs.id) == null }; gone.forEach { it.go(Places.volumes[0].top) }; tabs.forEach { if (it.isShown) it.changed(l) } }
    override fun finished(r: Run) { val m = r.job.made.firstOrNull() ?: return; if (r.job is Transfer || r.job is Unpack || r.job is Packing || r.job is RenameAll || r.job is TakeBack || r.job is Restore) tabs.filter { it.isShown && it.loc == m.up }.forEach { p -> ui.postDelayed({ p.list.reveal(m.key) }, 380) } }
    override fun resized() { if (wide != side) lay() }
    private fun fresh() { val l = now().loc; if (!l.fs.writable) { a.snack(t("المكان ده للقراءة بس.", "This place is read-only."), ms = 2500); return }; if (a.fan != null) return; Fan(a, add, listOf(Choice(R.drawable.ic_folderplus, t("فولدر", "Folder")) { Acts(a).make(l, false) { x -> now().flash = x.key; now().load(false) } }, Choice(R.drawable.ic_camera, t("صورة هنا", "Photo here")) { shoot(l) }, Choice(R.drawable.ic_fileplus, t("ملف نص", "Text file")) { Acts(a).make(l, true) { x -> later({ x.stat() }) { if (it != null) a.push(TextPage(a, it, true)) } } }, Choice(R.drawable.ic_tabs, t("تبويب", "Tab")) { open(l.up.takeIf { Places.volumeOf(l) != null && l != Places.volumeOf(l)!!.top } ?: Places.volumes[0].top) })) }
    /** A photo from the camera that lands in this folder. */
    private fun shoot(l: Loc) { val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.ENGLISH).format(java.util.Date()); val f = java.io.File(java.io.File(Places.room, "shot").apply { mkdirs() }, "IMG_$stamp.jpg").apply { createNewFile() }; val u = Files.uri(Loc(Places.phone, f.path)); val i = android.content.Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).putExtra(android.provider.MediaStore.EXTRA_OUTPUT, u).addFlags(android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION or android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION); i.clipData = android.content.ClipData.newRawUri("", u)
        if (!a.startFor(i) { _, _ -> if (f.length() > 0) Jobs.transfer(listOf(Loc(Places.phone, f.path)), l, true) else f.delete() }) a.snack(t("مفيش برنامج كاميرا على الموبايل.", "This phone has no camera app.")) }
    private fun more() { val p = now(); val l = p.loc; val phone = l.fs === Places.phone; val c = arrayListOf(Choice(R.drawable.ic_all, t("حدّد الكل", "Select all")) { p.list.pickAll() }, Choice(R.drawable.ic_invert, t("اعكس التحديد", "Invert selection")) { p.list.flip() }, Choice(R.drawable.ic_refresh, t("حدّث", "Refresh")) { p.load(false) })
        if (Places.volumeOf(l)?.top != l && l.path != "/") c.add(Choice(if (Places.starred(l)) R.drawable.ic_starfull else R.drawable.ic_star, if (Places.starred(l)) t("شيل من المفضلة", "Remove from favourites") else t("ضيف الفولدر للمفضلة", "Add this folder to favourites")) { Places.star(l, !Places.starred(l)); a.snack(if (Places.starred(l)) t("في المفضلة على الرئيسية", "In favourites, on the home page") else t("اتشال من المفضلة", "Removed from favourites"), ms = 2500) })
        if (phone) { c.add(Choice(R.drawable.ic_tidy, t("رتّب الفولدر ده", "Tidy this folder"), t("كل نوع أو كل شهر في فولدر", "A folder for each kind or month")) { Chores.tidy(a, l) }); c.add(Choice(R.drawable.ic_rings, t("إيه اللي واكل المساحة هنا", "What takes up space here")) { a.push(HeapPage(a, l)) }); c.add(Choice(R.drawable.ic_cardsort, t("راجع ملفاته واحد واحد", "Go through its files one by one")) { Deck.folder(a, l) }) }
        c.add(Choice(R.drawable.ic_compare, t("قارنه بفولدر تاني", "Compare it with another folder")) { Acts(a).folder(t("قارن بده", "Compare with this"), l.up) { a.push(VersusPage(a, l, it)) } })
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
