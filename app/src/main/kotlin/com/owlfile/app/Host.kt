package com.owlfile.app

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.graphics.*
import android.os.Build
import android.os.Bundle
import android.view.*
import android.widget.*
import com.owlfile.core.*

/** One page of the app. */
abstract class Screen(val a: Host) : Jobs.Watcher {
    val view: View by lazy { make().also { it.layoutDirection = a.window.decorView.layoutDirection } }
    protected abstract fun make(): View
    open fun shown() {}
    open fun hidden() {}
    open fun closed() {}
    open fun back(): Boolean = false
    /** Covers everything, the system's bars too. */
    open val full get() = false
    open val root get() = false
    /** Shows something out of the vault now. */
    open val secret get() = false
    open fun pads(r: Rect) {}
    open fun resized() {}
    open fun result(code: Int, ok: Boolean, i: Intent?) {}
    protected fun head(title: String, sub: String? = null, vararg end: View): LinearLayout = a.row(a.iconButton(R.drawable.ic_back, t("رجوع", "Back")) { a.leave() }.mirrored(), a.col(a.text(title, 20, K.TEXT, 600, 1)).apply { if (sub != null) put(a.text(sub, 13, K.SOFT, 400, 1), top = 2) }.grow(), *end, gap = 4).apply { minimumHeight = a.dp(58); setPadding(a.dp(8), a.dp(4), a.dp(8), a.dp(4)) }
    protected fun page(head: View, body: View): LinearLayout = a.col().apply { put(head); addView(ScrollView(a).apply { addView(body.apply { setPadding(a.dp(14), a.dp(6), a.dp(14), a.dp(24)) }); isVerticalScrollBarEnabled = false; clipToPadding = false }, LinearLayout.LayoutParams(-1, 0, 1f)) }
}

/** What waits to be put somewhere. It stays while the owner walks around. */
object Shelf {
    val items = LinkedHashMap<String, Node>(); var move = false; val watchers = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    fun put(l: List<Node>, m: Boolean, fresh: Boolean) { if (fresh) items.clear(); l.forEach { items[it.key] = it }; move = m; tell() }
    fun drop(k: String) { items.remove(k); tell() }
    fun clear() { items.clear(); tell() }
    private fun tell() = watchers.forEach { it() }
}
/** A place that something carried can be let go over. */
interface Spot { fun over(x: Float, y: Float, l: List<Node>): Boolean; fun out(); fun drop(x: Float, y: Float, l: List<Node>) }

abstract class Host : Activity(), Jobs.Watcher {
    val stack = ArrayList<Screen>(); lateinit var base: FrameLayout; lateinit var stage: FrameLayout; lateinit var over: FrameLayout; lateinit var dock: LinearLayout
    private lateinit var main: LinearLayout; private lateinit var snack: FrameLayout; private lateinit var pill: FrameLayout; private lateinit var tray: FrameLayout; lateinit var bar: FrameLayout
    var pads = Rect(); private set; var typing = false; private set; val spots = ArrayList<Spot>(); val now get() = stack.last(); private var here = false; private var asked: Sheet? = null
    open fun nav(): View? = null
    private val shelfChanged = { drawTray() }

    override fun onCreate(b: Bundle?) {
        if (!App.ready) App.setUp(this); super.onCreate(null); K.set(this); edge(window, !K.dark); window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(K.BG)); window.decorView.layoutDirection = if (App.arabic) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR; volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        stage = FrameLayout(this); snack = FrameLayout(this); pill = FrameLayout(this); tray = FrameLayout(this); bar = FrameLayout(this)
        dock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; for (v in listOf(snack, pill, tray, bar)) { v.visibility = View.GONE; addView(v, LinearLayout.LayoutParams(-1, -2)) } }
        main = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(K.BG); addView(stage, LinearLayout.LayoutParams(-1, 0, 1f)); addView(dock) }
        over = FrameLayout(this); base = FrameLayout(this).apply { layoutDirection = window.decorView.layoutDirection; addView(main, FrameLayout.LayoutParams(-1, -1)); addView(over, FrameLayout.LayoutParams(-1, -1)) }
        base.setOnApplyWindowInsetsListener { _, i -> pads = insets(i); typing = if (Build.VERSION.SDK_INT >= 30) i.isVisible(WindowInsets.Type.ime()) else pads.bottom > dp(150); main.setPadding(pads.left, pads.top, pads.right, 0); dock.setPadding(0, 0, 0, pads.bottom); stack.forEach { it.pads(pads) }; drawBar(); i }
        setContentView(base); base.requestApplyInsets()
        if (Build.VERSION.SDK_INT >= 34) onBackInvokedDispatcher.registerOnBackInvokedCallback(0, object : android.window.OnBackAnimationCallback { override fun onBackInvoked() { shrink(0f); leave() }; override fun onBackProgressed(e: android.window.BackEvent) = shrink(e.progress); override fun onBackCancelled() { Ease.run(180, peek, 0f) { shrink(it) } } })
        else if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { leave() }
        Shelf.watchers.add(shelfChanged)
    }
    /** The page leans back as the finger pulls it, before anything is decided. */
    private var peek = 0f
    private fun shrink(k: Float) { peek = k; val v = if (stack.isEmpty()) return else now.view; v.scaleX = 1 - k * .07f; v.scaleY = 1 - k * .07f; v.alpha = 1 - k * .25f }
    @Deprecated("") override fun onBackPressed() = leave()
    override fun dispatchTouchEvent(e: MotionEvent): Boolean { Scan.used = android.os.SystemClock.uptimeMillis(); return super.dispatchTouchEvent(e) }
    var glance: Glance? = null; var fan: Fan? = null
    fun leave() { if (glance?.close() == true || fan?.close() == true) return; if (stack.isNotEmpty() && now.back()) return; if (stack.size > 1) pop() else out() }
    open fun out() = finish()

    fun push(s: Screen, from: RectF? = null) {
        val was = stack.lastOrNull(); was?.hidden(); stack.add(s); val v = s.view; val box = if (s.full) over else stage; box.addView(v, FrameLayout.LayoutParams(-1, -1)); s.pads(pads); s.shown(); bars(null)
        if (was != null) { val h = resources.displayMetrics.heightPixels; if (from != null) { v.pivotX = from.centerX(); v.pivotY = from.centerY() } else { v.pivotX = resources.displayMetrics.widthPixels / 2f; v.pivotY = h * .6f }
            Ease.run(270, end = { if (!s.full && now === s) was.view.visibility = View.INVISIBLE }) { v.alpha = it; val k = lerp(if (from != null) .55f else .93f, 1f, it); v.scaleX = k; v.scaleY = k } }
        drawBar(); system()
    }
    fun pop() { val s = stack.removeAt(stack.size - 1); s.hidden(); s.closed(); val v = s.view; val b = now; b.view.visibility = View.VISIBLE; b.view.alpha = 1f; b.view.scaleX = 1f; b.view.scaleY = 1f; bars(null); b.shown(); drawBar(); system(); getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(base.windowToken, 0)
        val al = v.alpha; Ease.run(170, al, 0f, Ease.both, { (v.parent as? ViewGroup)?.removeView(v) }) { v.alpha = it; v.scaleX = .94f + .06f * it; v.scaleY = v.scaleX }; popped() }
    /** After a page went. */
    open fun popped() {}
    /** Swaps the page at the bottom of the pile. */
    fun swap(s: Screen, dir: Int = 0) { while (stack.size > 1) { val x = stack.removeAt(stack.size - 1); x.hidden(); x.closed(); (x.view.parent as? ViewGroup)?.removeView(x.view) }; val was = stack.firstOrNull(); if (was === s) { s.view.visibility = View.VISIBLE; s.shown(); bars(null); drawBar(); return }; was?.hidden(); stack.clear(); stack.add(s); val v = s.view; (v.parent as? ViewGroup)?.removeView(v); stage.addView(v, FrameLayout.LayoutParams(-1, -1)); v.visibility = View.VISIBLE; v.scaleX = 1f; v.scaleY = 1f; s.shown(); bars(null); drawBar()
        val w = dp(46) * dir; Ease.run(240, end = { was?.view?.let { if (stack.firstOrNull() !== was) stage.removeView(it) } }) { v.alpha = it; v.translationX = w * (1 - it); was?.view?.let { o -> o.alpha = 1 - it; o.translationX = -w * it } } ; }
    fun system() { if (stack.isNotEmpty()) { val dark = K.dark || now.full; if (Build.VERSION.SDK_INT >= 30) { val b = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS; window.insetsController?.setSystemBarsAppearance(if (dark) 0 else b, b) } } }

    // The dock: what is going on, what waits, and what can be done
    private var acts: List<Choice>? = null
    /** Buttons for what is selected, or null for the usual bar. */
    fun bars(l: List<Choice>?, picked: Collection<Node> = emptyList(), list: FilesView? = null) { acts = l; tell(picked, list); drawBar() }
    private val told by lazy { text("", 13, K.TEXT, 600, 1) }; private val above by lazy { row(told.apply { pad(8, 0) }.grow()).apply { setPaddingRelative(dp(8), dp(5), dp(6), 0) } }; private var from: FilesView? = null; private var count = 0; private var measured: Task? = null
    /** How much is selected, and quick ways to select more of it. */
    private fun tell(l: Collection<Node>, list: FilesView?) {
        measured?.stop(); from = list; count = l.size; if (l.isEmpty()) return; fun say(b: Long, more: Boolean) { told.text = things(l.size.toLong()) + if (b > 0) "  ·  " + size(b) + (if (more) "+" else "") else "" }
        var b = 0L; val open = ArrayList<Node>(); for (n in l) if (!n.dir) b += maxOf(0, n.size) else { val w = Scan.weight(n); if (w != null) b += w else open.add(n) }; say(b, open.isNotEmpty()); if (open.isEmpty() || open.size > 60 || open[0].fs !== Places.phone) return
        val had = b; measured = later({ k -> var s = 0L; for (n in open) s += Sizes.scan(n.loc, k::check, 2).size; s }) { if (count == l.size) say(had + it, false) }
    }
    private var drawn: Any? = null
    open fun drawBar() { Safebox.secure(this);
        if (stack.isEmpty()) return; val l = acts; val key: Any = l?.let { x -> x.joinToString { it.title } + from?.let { "+" } } ?: if (now.root && !typing) "nav" else ""; if (key == drawn) return; val first = drawn == null; drawn = key
        val v = if (l != null) col().apply { (above.parent as? ViewGroup)?.removeView(above); val q = from; if (q != null) { while (above.childCount > 1) above.removeViewAt(1); for ((r, s, f) in listOf(Triple(R.drawable.ic_all, t("حدّد الكل", "Select all")) { from?.pickAll() }, Triple(R.drawable.ic_filter, t("كل اللي من نفس النوع", "All of the same kind")) { from?.let { z -> val k = z.picked.values.map { Type.of(it) to it.dir }.toSet(); z.pickWhere { (Type.of(it) to it.dir) in k } } }, Triple(R.drawable.ic_invert, t("اعكس التحديد", "Invert selection")) { from?.flip() }, Triple(R.drawable.ic_close, t("شيل التحديد", "Clear selection")) { from?.clear() })) above.addView(iconButton(r, s, K.SOFT, 38) { f() }); put(above) }; put(row(*l.mapIndexed { i, c -> act(c, i) }.toTypedArray())) }.apply { background = round(K.RAISED, dp(24).toFloat()); pad(4, 4) } else if (key == "nav") nav() else null
        bar.removeAllViews(); if (v == null) { bar.visibility = View.GONE; return }; bar.visibility = View.VISIBLE; bar.addView(v, FrameLayout.LayoutParams(-1, -2).apply { if (l != null) setMargins(dp(10), dp(4), dp(10), dp(8)) }); if (!first) { v.translationY = dp(26).toFloat(); v.alpha = 0f; Ease.run(230) { v.alpha = it; v.translationY = dp(26) * (1 - it) } }
    }
    /** The buttons stay while the selection grows, so each asks for its deed when it is pressed. One kept from before would only know the first file. */
    private fun act(c: Choice, i: Int): View = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; addView(icon(c.res, 22, K.TEXT), LinearLayout.LayoutParams(dp(22), dp(22))); addView(text(c.title, 11.5, K.TEXT, 500, 1).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) }); minimumHeight = dp(58); background = press(K.CLEAR, 20); tap(c.title) { acts?.getOrNull(i)?.takeIf { it.title == c.title }?.f?.invoke() }; layoutParams = LinearLayout.LayoutParams(0, -2, 1f); springy() }

    private var snackAway: Runnable? = null
    /** A line at the bottom with one thing to do about it. */
    fun snack(s: String, sub: String = "", act: String? = null, ms: Long = 6000, f: () -> Unit = {}) {
        snackAway?.let { ui.removeCallbacks(it) }; snack.removeAllViews(); val words = col(text(s, 14, K.ON, 500, 3)); if (sub.isNotEmpty()) words.put(text(sub, 12.5, fade(K.ON, .75f), 400, 3), top = 2)
        val v = row(words.grow()).apply { background = round(K.MAIN, dp(18).toFloat()); pad(16, 8); minimumHeight = dp(52) }; if (act != null) v.addView(text(act, 14.5, K.ON, 600).pad(12, 12).apply { background = press(K.CLEAR, 14); tap(act) { hush(); f() } })
        v.setOnTouchListener(object : View.OnTouchListener { var y = 0f; override fun onTouch(x: View, e: MotionEvent): Boolean { when (e.actionMasked) { MotionEvent.ACTION_DOWN -> y = e.rawY; MotionEvent.ACTION_MOVE -> x.translationY = maxOf(0f, e.rawY - y); MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (x.translationY > dp(18)) hush() else x.translationY = 0f }; return true } })
        snack.addView(v, FrameLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(4), dp(12), dp(8)) }); val was = snack.visibility == View.VISIBLE; snack.visibility = View.VISIBLE; if (!was) { v.alpha = 0f; Ease.run(240) { v.alpha = it; v.translationY = dp(30) * (1 - it) } }; v.announceForAccessibility(s)
        snackAway = Runnable { hush() }.also { ui.postDelayed(it, ms) }
    }
    fun hush() { snackAway?.let { ui.removeCallbacks(it) }; val v = snack.getChildAt(0) ?: return; Ease.run(170, 1f, 0f, Ease.both, { snack.removeAllViews(); snack.visibility = View.GONE }) { v.alpha = it } }

    private var ring: Ring? = null; private var pillText: TextView? = null; private var pillSub: TextView? = null; private var pillPause: ImageView? = null
    private fun drawPill() {
        val r = Jobs.active.firstOrNull { it.job.phase != Phase.WAITING && System.currentTimeMillis() - it.began > 350 } ?: Jobs.active.firstOrNull { System.currentTimeMillis() - it.began > 350 }
        if (r == null) { if (pill.visibility == View.VISIBLE) { pill.visibility = View.GONE; pill.removeAllViews(); ring = null }; if (Jobs.active.isNotEmpty()) ui.postDelayed({ drawPill() }, 360); return }
        if (ring == null) { ring = Ring(this); pillText = text("", 14, K.TEXT, 500, 1); pillSub = text("", 12.5, K.SOFT, 400, 1); pillPause = iconButton(R.drawable.ic_pause, t("وقّف مؤقتًا", "Pause")) { Jobs.active.firstOrNull()?.job?.let { if (it.isPaused) it.resume() else it.pause() } }
            pill.addView(row(ring!!.apply { layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)) }, col(pillText!!, pillSub!!, gap = 2).grow(), pillPause!!, gap = 12).apply { background = press(K.CARD, 20, K.LINE); setPaddingRelative(dp(10), dp(6), dp(4), dp(6)); tap(t("الشغل اللي ماشي", "Running work")) { works() } }, FrameLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(2), dp(12), dp(8)) }); pill.visibility = View.VISIBLE }
        ring!!.set(r.job.fraction, r.job.phase == Phase.PLANNING, Jobs.active.size); pillText!!.text = r.title; pillSub!!.text = Words.progress(r); pillPause!!.setImageResource(if (r.job.isPaused) R.drawable.ic_play else R.drawable.ic_pause); pillPause!!.contentDescription = if (r.job.isPaused) t("كمّل", "Resume") else t("وقّف مؤقتًا", "Pause")
        ui.removeCallbacks(pulse); ui.postDelayed(pulse, 400)
    }
    private val pulse = Runnable { if (here) { drawPill(); refreshWorks?.invoke() } }
    private var refreshWorks: (() -> Unit)? = null
    /** Everything that is running now, each with its own way to pause and stop. */
    fun works() {
        val s = Sheet(this, t("الشغل اللي ماشي", "Running work")); val box = col(); s.put(box); val rows = HashMap<Run, Triple<TextView, Bar, TextView>>()
        fun draw() { val l = Jobs.active.toList(); if (rows.keys != l.toHashSet()) { rows.clear(); box.removeAllViews(); if (l.isEmpty()) box.put(text(t("مفيش حاجة شغالة دلوقتي.", "Nothing is running."), 14, K.SOFT)); for (r in l) { val x = text("", 13, K.SOFT, 400, 1); val b = Bar(this); val n = text("", 13, K.SOFT, 400, 1).free(); rows[r] = Triple(x, b, n)
                box.put(col(row(icon(r.icon, 22), text(r.title, 15, K.TEXT, 500, 2).grow(), iconButton(R.drawable.ic_pause, t("وقّف مؤقتًا أو كمّل", "Pause or resume")) { if (r.job.isPaused) r.job.resume() else r.job.pause() }, iconButton(R.drawable.ic_close, t("إلغاء", "Cancel")) { stop(r) }, gap = 8), n, b, x, gap = 7).apply { background = round(K.BG, dp(18).toFloat()); pad(14, 10) }, top = 10) } }
            for ((r, v) in rows) { v.first.text = Words.progress(r); v.second.at = r.job.fraction; v.third.text = r.job.name } }
        refreshWorks = { if (s.open) draw() }; draw(); s.onClose { refreshWorks = null }; s.show()
    }
    private fun stop(r: Run) { r.job.pause(); ask(t("توقف الشغل ده؟", "Stop this?"), t("اللي خلص هيفضل مكانه، والباقي مش هيتغير.", "What is finished stays, and the rest won't change."), t("وقّف", "Stop"), t("كمّل", "Keep going")) { r.job.cancel() }.onClose { if (!r.job.stopping) r.job.resume() } }

    private fun drawTray() {
        val l = Shelf.items.values.toList(); if (l.isEmpty() || !shelves) { if (tray.visibility == View.VISIBLE) { val v = tray.getChildAt(0); Ease.run(170, 1f, 0f, Ease.both, { if (Shelf.items.isEmpty() || !shelves) { tray.removeAllViews(); tray.visibility = View.GONE } }) { v?.alpha = it } }; return }
        val was = tray.visibility == View.VISIBLE && tray.childCount > 0; tray.removeAllViews(); val pile = Pile(this, l)
        val can = place() != null; val go = { m: Boolean -> place()?.let { to -> paste(l, to, m) } }
        val v = row(pile.apply { layoutParams = LinearLayout.LayoutParams(dp(52), dp(48)); tap(t("اللي على الرف", "What's on the shelf")) { shelf() } }, text(if (l.size == 1) Places.known(l[0].loc) ?: l[0].name else things(l.size.toLong()), 13.5, K.TEXT, 500, 2).free().grow()).apply { background = round(K.CARD, dp(20).toFloat(), K.LINE, dp(1)); setPaddingRelative(dp(8), dp(5), dp(4), dp(5)) }
        if (can) { val order = if (Shelf.move) listOf(true, false) else listOf(false, true); for ((i, m) in order.withIndex()) v.addView(chip(if (m) t("انقل هنا", "Move here") else t("انسخ هنا", "Copy here"), i == 0) { go(m) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) }) }
        v.addView(iconButton(R.drawable.ic_close, t("فضّي الرف", "Clear the shelf"), K.SOFT, 40) { Shelf.clear() })
        tray.addView(v, FrameLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(2), dp(12), dp(8)) }); tray.visibility = View.VISIBLE; if (!was) { v.alpha = 0f; Ease.run(260, by = Ease.spring) { v.alpha = minOf(1f, it); v.translationY = dp(34) * (1 - it) } }
    }
    fun trayAgain() = drawTray()
    open val shelves get() = true
    /** The folder that something can be put into now. */
    open fun place(): Loc? = null
    fun paste(l: List<Node>, to: Loc, move: Boolean) { Acts(this).put(l.map { it.loc }, to, move) { Shelf.clear() } }
    private fun shelf() { val s = Sheet(this, t("على الرف", "On the shelf"), t("الحاجات دي لسه في مكانها. روح للمكان اللي عاوزه وبعدين انسخ أو انقل.", "These are still where they were. Go where you want them, then copy or move.")); val box = col(); fun draw() { box.removeAllViews(); val l = Shelf.items.values.toList(); if (l.isEmpty()) { s.dismiss(); return }; for (n in l.take(100)) box.put(row(Icon1(this, n).apply { layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)) }, col(text(Places.known(n.loc) ?: n.name, 14.5, K.TEXT, 500, 1).free(), text(Places.title(n.loc.up), 12.5, K.SOFT, 400, 1), gap = 2).grow(), iconButton(R.drawable.ic_close, t("شيل من الرف", "Take off the shelf"), K.SOFT) { Shelf.drop(n.key); draw() }, gap = 12), top = 6) }; draw(); s.put(box); s.show() }

    // Carrying files under the finger
    fun lift(l: List<Node>, x: Float, y: Float): FilesView.Carry {
        val v = Pile(this, l, true); val s = dp(74); over.addView(v, FrameLayout.LayoutParams(s, s, Gravity.TOP or Gravity.LEFT)); val zone = Zones(); bar.visibility = View.VISIBLE; val had = bar.getChildAt(0); had?.visibility = View.INVISIBLE; bar.addView(zone.view, FrameLayout.LayoutParams(-1, -1).apply { setMargins(dp(10), dp(4), dp(10), dp(8)) }); if (bar.height < dp(40)) bar.minimumHeight = dp(66)
        val all = spots + zone; var on: Spot? = null; val at = IntArray(2); base.getLocationOnScreen(at); fun put(x: Float, y: Float) { v.translationX = x - at[0] - s / 2f; v.translationY = y - at[1] - s * .85f }; put(x, y); Ease.run(260, by = Ease.spring) { v.scaleX = .5f + .5f * it; v.scaleY = v.scaleX }
        var px = x; stack.lastOrNull()?.let { }
        fun end() { on?.out(); bar.removeView(zone.view); bar.minimumHeight = 0; had?.visibility = View.VISIBLE; drawn = null; drawBar() }
        return object : FilesView.Carry {
            override fun move(x: Float, y: Float) { put(x, y); v.rotation = ((x - px) * .5f).coerceIn(-14f, 14f); px = lerp(px, x, .3f); val n = all.firstOrNull { it.over(x, y, l) }; if (n !== on) { on?.out(); on = n; if (n != null) base.buzz() } }
            override fun drop(x: Float, y: Float) { val t = on; if (t != null) { base.buzz(true); t.drop(x, y, l) }; end(); Ease.run(180, 1f, 0f, Ease.both, { over.removeView(v) }) { v.alpha = it; v.scaleX = .4f + .6f * it; v.scaleY = v.scaleX }}
            override fun cancel() { end(); over.removeView(v) }
        }
    }
    /** While something is carried, the bottom of the screen takes it to the shelf or the bin. */
    private inner class Zones : Spot {
        private fun z(res: Int, s: String) = row(icon(res, 22), text(s, 14, K.TEXT, 600, 1), gap = 9).apply { gravity = Gravity.CENTER; background = round(K.RAISED, dp(20).toFloat(), K.DIM, dp(1)); layoutParams = LinearLayout.LayoutParams(0, -1, 1f); minimumHeight = dp(54) }
        val a = z(R.drawable.ic_shelf, t("على الرف", "To the shelf")); val b = z(R.drawable.ic_bin, t("للسلة", "To the bin")); val view = row(a, b, gap = 8)
        private var on: View? = null
        private fun under(x: Float, y: Float) = listOf(a, b).firstOrNull { val l = IntArray(2); it.getLocationOnScreen(l); x >= l[0] && x < l[0] + it.width && y >= l[1] - dp(6) && y < l[1] + it.height + dp(40) }
        override fun over(x: Float, y: Float, l: List<Node>): Boolean { val v = under(x, y); if (v !== on) { on?.background = round(K.RAISED, dp(20).toFloat(), K.DIM, dp(1)); v?.background = round(K.PICK, dp(20).toFloat(), K.MAIN, dp(2)); on = v }; return v != null }
        override fun out() { on?.background = round(K.RAISED, dp(20).toFloat(), K.DIM, dp(1)); on = null }
        override fun drop(x: Float, y: Float, l: List<Node>) { if (under(x, y) === a) Shelf.put(l, Shelf.move, Shelf.items.isEmpty()) else Acts(this@Host).bin(l) }
    }
    /** A small picture of a file that flies from the list to the dock. */
    fun fly(n: Node, from: RectF, src: View) { if (Ease.still) return; val v = Pile(this, listOf(n)); val s = dp(48); val a = IntArray(2); val b = IntArray(2); src.getLocationOnScreen(a); base.getLocationOnScreen(b); over.addView(v, FrameLayout.LayoutParams(s, s, Gravity.TOP or Gravity.LEFT)); val x = a[0] - b[0] + from.centerX() - s / 2; val y = a[1] - b[1] + from.centerY() - s / 2; val tx = if (App.arabic) base.width - dp(70).toFloat() else dp(22).toFloat(); val ty = base.height - pads.bottom - dp(130).toFloat(); Ease.run(380, by = Ease.both, end = { over.removeView(v) }) { v.translationX = lerp(x, tx, it); v.translationY = lerp(y, ty, it) - dp(60) * 4 * it * (1 - it); v.alpha = if (it > .8f) (1 - it) * 5 else 1f } }

    // News from the work
    override fun jobs() { drawPill(); refreshWorks?.invoke(); if (stack.isNotEmpty()) now.jobs() }
    override fun changed(l: kotlin.collections.Set<Loc>) { stack.forEach { it.changed(l) } }
    override fun finished(r: Run) { drawPill(); Widget.draw(App.me); stack.forEach { it.finished(r) }; if (r.quiet && r.job.phase == Phase.DONE && r.job.left.isEmpty()) return; val (s, sub) = Words.end(r); val u = r.job.undo
        if (r.job.phase == Phase.FAILED) { trouble(r, sub); return }
        val back = u != null && !u.empty && r.job !is TakeBack
        snack(s, sub, if (back) t("تراجع", "Undo") else if (r.job.left.isNotEmpty()) t("شوفهم", "See them") else null, if (back || r.job.left.isNotEmpty()) 9000 else 3500) { if (back) Jobs.undo(r) else leftovers(r) } }
    private fun leftovers(r: Run) { val s = Sheet(this, t("اتسابوا مكانهم", "Left in place")); for ((p, f) in r.job.left.take(80)) s.put(col(text(p.substringAfterLast('/'), 14.5, K.TEXT, 500, 1).free(), text(Words.fail(f, p.substringAfterLast('/')), 13, K.SOFT), gap = 3), top = 12); s.show() }
    private fun trouble(r: Run, sub: String) { val f = r.job.error; if (f?.why == Why.DENIED && f.note == "card") { Acts(this).door(f.path); return }; val saved = Jobs.cut().firstOrNull { it.id == r.job.id }; val s = Sheet(this, t("ما كملش", "Didn't finish"), sub); s.put(text(t("مفيش حاجة ضاعت: اللي وصل مكانه، والباقي لسه في مكانه الأصلي.", "Nothing is lost: what arrived is in place, and the rest is still where it was."), 14, K.SOFT)); if (saved != null) s.put(row(button(t("كمّل من مكان ما وقف", "Go on from there")) { s.dismiss(); goOn(saved) }.grow(), button(t("سيبه", "Leave it"), false) { s.dismiss(); later({ Jobs.journal.drop(saved, Places.loc(saved.to)?.fs) }) }.grow(), gap = 10)); s.show() }
    fun goOn(x: Journal.Saved) { later({ Jobs.again(x) }, { snack(Words.fail(it)) }) { r -> if (r == null) snack(t("المكان مش موصّل دلوقتي. ركّب الكارت أو اتصل بالجهاز وجرّب.", "That place isn't connected now. Put the card in or connect, then try again.")) else Jobs.start(r) } }
    /** Transfers that a flat battery or a forced stop cut in the middle. */
    fun unfinished() { val l = Jobs.cut(); if (l.isEmpty()) return; val x = l.first(); val n = things(x.from.size.toLong()); val to = iso(x.to.substringAfter('|').let { p -> if (x.to.startsWith("file|")) Places.title(Loc(Places.phone, p)) else p.substringAfterLast('/') }.ifEmpty { t("الذاكرة", "storage") })
        val s = Sheet(this, if (x.move) t("في نقل ما كملش", "A move was cut short") else t("في نسخ ما كملش", "A copy was cut short"), t("$n لـ $to. مفيش حاجة ضاعت: اللي ما وصلش لسه في مكانه الأصلي.", "$n to $to. Nothing is lost: what didn't arrive is still where it was.")); s.put(row(button(t("كمّل", "Go on"), res = R.drawable.ic_play) { s.dismiss(); goOn(x) }.grow(), button(t("سيبه كده", "Leave it so"), false) { s.dismiss(); later({ Jobs.journal.drop(x, Places.loc(x.to)?.fs) }) }.grow(), gap = 10)); s.show() }

    override fun asked(q: Question) { if (asked?.open == true) return; val s = if (q.fail != null) troubled(q) else clash(q); asked = s; s.onClose { asked = null; q.close() }; s.show() }
    private fun every(q: Question, s: Sheet) { s.put(row(text(t("اعمل كده مع الباقي كمان", "Do the same with the rest"), 14, K.TEXT).grow(), Toggle(this, false, t("اعمل كده مع الباقي", "Do the same with the rest")) { q.all = it }, gap = 10).pad(4, 0)) }
    private fun clash(q: Question): Sheet {
        val a = q.from!!; val b = q.to!!; val both = a.dir && b.dir; val s = Sheet(this, if (both) t("الفولدر ده موجود هناك", "That folder is already there") else t("في ملف بنفس الاسم هناك", "That name is already there"), iso(b.name))
        if (!both) { fun side(n: Node, w: String, other: Node) = col(Icon1(this, n).apply { layoutParams = LinearLayout.LayoutParams(dp(76), dp(76)).apply { gravity = Gravity.CENTER_HORIZONTAL } }, text(w, 13, K.SOFT, 500).mid(), text(if (n.dir) t("فولدر", "Folder") else size(n.size), 14, K.TEXT, if (n.size > other.size) 600 else 400).mid(), text(date(n.time), 12.5, if (n.time > other.time) K.TEXT else K.SOFT, if (n.time > other.time) 600 else 400).mid(), text(if (n.time > other.time) t("الأحدث", "Newer") else " ", 12, K.SOFT, 500).mid(), gap = 5).apply { background = round(K.BG, dp(18).toFloat()); pad(8, 12) }.grow()
            s.put(row(side(a, t("اللي جاي", "Coming in"), b), side(b, t("اللي هناك", "Already there"), a), gap = 10)) }
        every(q, s); fun pick(x: Answer) { q.answer = x; s.dismiss(); q.close() }
        s.put(if (both) menu(listOf(Choice(R.drawable.ic_foldergo, t("ادمجهم في بعض", "Join them"), t("ولو في ملف متكرر هسألك عنه", "You'll be asked about repeated files")) { pick(Answer.MERGE) }, Choice(R.drawable.ic_copy, t("سيب الاتنين", "Keep both"), t("الجديد ياخد رقم جنب اسمه", "The new one gets a number")) { pick(Answer.BOTH) }, Choice(R.drawable.ic_close, t("عدّيه", "Skip it"), null) { pick(Answer.SKIP) }))
        else menu(listOf(Choice(R.drawable.ic_copy, t("سيب الاتنين", "Keep both"), t("الجديد ياخد رقم جنب اسمه", "The new one gets a number")) { pick(Answer.BOTH) }, Choice(R.drawable.ic_refresh, t("بدّل القديم بالجديد", "Replace the old one"), if (Places.bin(b.loc) != null) t("والقديم يروح السلة", "The old one goes to the bin") else null) { pick(Answer.REPLACE) }, Choice(R.drawable.ic_close, t("عدّيه", "Skip it"), t("واللي جاي يفضل في مكانه", "The new one stays where it is")) { pick(Answer.SKIP) })))
        return s
    }
    private fun troubled(q: Question): Sheet {
        val s = Sheet(this, t("وقفت عند ملف", "Stopped at a file"), Words.fail(q.fail!!, q.name)); fun pick(x: Remedy) { q.remedy = x; s.dismiss(); q.close() }
        if (q.fail.why == Why.DENIED && q.fail.note == "card") { s.put(button(t("ادّي الإذن", "Give permission")) { Acts(this).door(q.fail.path) { if (it) pick(Remedy.RETRY) } }) }
        if (q.canSkip) every(q, s); val l = arrayListOf(Choice(R.drawable.ic_refresh, t("جرّب تاني", "Try again")) { pick(Remedy.RETRY) }); if (q.canSkip) l.add(Choice(R.drawable.ic_next, t("سيبه وكمّل", "Leave it and go on"), t("الملف يفضل في مكانه", "The file stays where it is")) { pick(Remedy.SKIP) }); l.add(Choice(R.drawable.ic_stop, t("وقّف", "Stop here"), t("اللي خلص هيفضل مكانه", "What is finished stays")) { pick(Remedy.STOP) }); s.put(menu(l)); return s
    }

    override fun onStart() { super.onStart(); here = true; Jobs.visible = true; Jobs.watchers.add(this); Worker.seen(); if (Places.refresh()) ui.post { stack.forEach { it.changed(emptySet()) } }; drawPill(); drawTray(); Jobs.question?.let { asked(it) }; if (stack.isNotEmpty()) now.shown() }
    override fun onStop() { here = false; Jobs.watchers.remove(this); Jobs.visible = Jobs.watchers.isNotEmpty(); if (stack.isNotEmpty()) now.hidden(); super.onStop() }
    override fun onDestroy() { Shelf.watchers.remove(shelfChanged); stack.forEach { it.closed() }; super.onDestroy() }
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); val was = K.dark; K.set(this); if (was != K.dark) recreate() else { drawn = null; drawBar(); stack.forEach { it.resized() }; drawTray() } }
    private val waiting = HashMap<Int, (Boolean, Intent?) -> Unit>(); private var code = 100
    /** Starts another app's page and hears what came of it. */
    fun startFor(i: Intent, f: (Boolean, Intent?) -> Unit): Boolean { val c = ++code; waiting[c] = f; return try { startActivityForResult(i, c); true } catch (e: Exception) { waiting.remove(c); false } }
    @Deprecated("") override fun onActivityResult(q: Int, r: Int, d: Intent?) { waiting.remove(q)?.invoke(r == RESULT_OK, d) }
    fun askFor(p: Array<String>, f: (Boolean) -> Unit) { val c = ++code; waiting[c] = { ok, _ -> f(ok) }; requestPermissions(p, c) }
    override fun onRequestPermissionsResult(q: Int, p: Array<String>, r: IntArray) { waiting.remove(q)?.invoke(r.isNotEmpty() && r.all { it == 0 }, null) }
}
fun TextView.mid() = apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }

class Ring(c: android.content.Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; textAlign = Paint.Align.CENTER; typeface = c.face(600) }; private var at = 0f; private var to = 0f; private var blind = false; private var n = 1; private val r = RectF()
    fun set(v: Float, b: Boolean, many: Int) { to = v; blind = b; n = many; invalidate() }
    override fun onDraw(c: Canvas) { at += (to - at) * .25f; if (Math.abs(to - at) < .002f) at = to; val w = context.dp(4).toFloat(); r.set(w, w, width - w, height - w); p.strokeWidth = w; p.color = K.RAISED; c.drawArc(r, 0f, 360f, false, p); p.color = K.MAIN; if (blind) { c.drawArc(r, android.os.SystemClock.uptimeMillis() % 1000 * .36f, 80f, false, p); postInvalidateOnAnimation() } else c.drawArc(r, -90f, 360 * at, false, p)
        p.style = Paint.Style.FILL; p.textSize = context.sp(11); p.color = K.TEXT; c.drawText(if (blind) "" else "${(at * 100).toInt()}%", width / 2f, height / 2f + p.textSize * .36f, p); p.style = Paint.Style.STROKE; if (at != to) postInvalidateOnAnimation() }
}
class Bar(c: android.content.Context, private val thick: Int = 6) : View(c) { private val p = Paint(Paint.ANTI_ALIAS_FLAG); var at = 0f; set(v) { field = v; invalidate() }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), context.dp(thick)); override fun onDraw(c: Canvas) { val h = height.toFloat(); val w = width.toFloat(); p.color = K.RAISED; c.drawRoundRect(0f, 0f, w, h, h, h, p); p.color = K.MAIN; val k = maxOf(h, w * at.coerceIn(0f, 1f)); if (at > 0) if (layoutDirection == LAYOUT_DIRECTION_RTL) c.drawRoundRect(w - k, 0f, w, h, h, h, p) else c.drawRoundRect(0f, 0f, k, h, h, h, p) } }
/** One file's picture as a view. */
class Icon1(c: android.content.Context, private val n: Node, private val open: Float = 0f) : View(c) { private val art = Art(c); init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }; override fun onDraw(c: Canvas) { val s = minOf(width, height).toFloat(); art.node(c, n, (width - s) / 2, (height - s) / 2, s, open, 255, Thumbs.pic(n, s.toInt()) { invalidate() }) } }
/** Up to three files lying on each other, with how many there are. */
class Pile(c: android.content.Context, private val l: List<Node>, private val shadow: Boolean = false) : View(c) { private val art = Art(c); private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = c.face(600) }
    override fun onDraw(c: Canvas) { val s = minOf(width, height) * .74f; val x = (width - s) / 2; val y = (height - s) / 2; val k = l.take(3).asReversed(); for ((i, n) in k.withIndex()) { c.save(); val g = k.size - 1 - i; c.rotate(g * -9f, width / 2f, height / 2f); c.translate(-g * s * .06f, 0f); if (shadow) { p.color = 0x55000000; c.drawRoundRect(x + 4, y + 8, x + s + 4, y + s + 8, s * .15f, s * .15f, p) }; art.node(c, n, x, y, s, 0f, 255, Thumbs.pic(n, s.toInt()) { invalidate() }); c.restore() }
        if (l.size > 1) { val r = s * .27f; p.color = K.MAIN; c.drawCircle(width - r, r, r, p); p.color = K.ON; p.textSize = r * (if (l.size > 99) .85f else 1.15f); c.drawText(if (l.size > 999) "999+" else l.size.toString(), width - r, r + p.textSize * .36f, p) } } }
