package com.owlfile.app

import android.content.Context
import android.graphics.*
import android.os.Bundle
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.LruCache
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.widget.OverScroller
import com.owlfile.core.*
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A line between the files that says what comes under it. */
class Title(val text: String, val sub: String = "", val key: String = text, val shut: Boolean = false, val folds: Boolean = false)

/**
 * The list of files. One view draws all of it, so ten thousand files scroll like ten, and every change is a movement:
 * rows grow into squares under two fingers, new files rise in, and what leaves makes room.
 */
class FilesView(ctx: Context) : View(ctx) {
    companion object { const val COMPACT = 0; const val LIST = 1; const val SMALL = 2; const val SQUARE = 3; const val LARGE = 4; const val WALL = 5; const val TABLE = 6; const val CARDS = 7
        /** The way two fingers go through them, from the most on the screen to the largest. */
        private val pinch = listOf(COMPACT, LIST, SMALL, SQUARE, LARGE, CARDS) }
    interface Owner {
        fun open(n: Node, at: RectF)
        fun picked() {}
        fun menu(n: Node, at: RectF) {}
        /** What pushing a row aside does, first towards the page's beginning and then towards its end. */
        fun pushes(): Pair<Pushes.One?, Pushes.One?> = Pushes.now()
        fun pushed(n: Node, p: Pushes.One) {}
        fun modeChanged(m: Int) {}
        fun refresh() {}
        /** Pulled far down. */
        val finds: Boolean get() = false
        fun find() {}
        fun lift(l: List<Node>, x: Float, y: Float): Carry? = null
        fun line(n: Node): String? = null
        fun scrolled(y: Int) {}
        /** Two fingers went sideways: back or forward through the folders. */
        fun side(back: Boolean): Boolean = false
        fun peek(n: Node, at: RectF): Peek? = null
        fun title(t: Title) {}
        /** How deep a file lies in a tree, and whether a folder there is unfolded. -1 where there is no tree. */
        fun depth(n: Node): Int = -1
        fun unfolded(n: Node): Boolean = false
        fun unfold(n: Node) {}
    }
    /** What is being carried under the finger, for whoever draws it. */
    interface Carry { fun move(x: Float, y: Float); fun drop(x: Float, y: Float); fun cancel() }
    /** A closer look that lasts while the finger stays down, and says what else can be done when it goes up. */
    interface Peek { fun show(n: Node); fun pull(y: Float); fun open(); fun stay(); fun cancel() }

    var owner: Owner? = null; var picking = true; var swipes = true; var pulls = true; var alwaysPick = false; var folds = false
    var items: List<Any> = emptyList(); private set
    var mode = Opt.mode; private set
    val picked = LinkedHashMap<String, Node>(); val choosing get() = alwaysPick || picked.isNotEmpty()
    var above = 0; set(v) { field = v; place(); invalidate() }
    var below = 0; set(v) { field = v; place(); invalidate() }
    /** The contents are on their way. */
    var loading = false; set(v) { if (v != field) { field = v; invalidate() } }

    private val d = resources.displayMetrics.density; private val art = Art(ctx); private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val box = RectF()
    private val big get() = floatArrayOf(.9f, 1f, 1.16f, 1.34f)[Opt.letters.coerceIn(0, 3)]
    private fun ink(size: Float, w: Int, c: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = context.sp(size * big); typeface = context.face(w); color = c }
    private var name = ink(15.5f, 500, K.TEXT); private var small = ink(12.5f, 400, K.SOFT); private var tiny = ink(11.5f, 500, K.TEXT); private var mid = ink(12.5f, 500, K.TEXT); private var head = ink(13.5f, 600, K.SOFT); private var letters = Opt.letters
    /** After the owner changed the size of the letters. */
    fun dress() { if (letters == Opt.letters) return; letters = Opt.letters; name = ink(15.5f, 500, K.TEXT); small = ink(12.5f, 400, K.SOFT); tiny = ink(11.5f, 500, K.TEXT); mid = ink(12.5f, 500, K.TEXT); head = ink(13.5f, 600, K.SOFT); skins.evictAll(); place(); scroll = scroll.coerceIn(0, most()); invalidate() }
    private val rtl get() = layoutDirection == LAYOUT_DIRECTION_RTL

    // Where everything stands
    private var X = FloatArray(0); private var Y = FloatArray(0); private var W = FloatArray(0); private var H = FloatArray(0); private var cols = 1; private var tall = 0; private var heads = IntArray(0)
    private class Vis { var x = 0f; var y = 0f; var w = 0f; var h = 0f; var ix = 0f; var iy = 0f; var iw = 0f; var ih = 0f; var tx = 0f; var ty = 0f; var tw = 0f; var grid = false; var dent = 0f }
    private val grid get() = mode in SMALL..LARGE
    private val rows get() = mode == COMPACT || mode == LIST || mode == TABLE
    private fun side() = when (mode) { COMPACT, LIST, TABLE -> 6 * d; WALL -> 3 * d; CARDS -> 12 * d; else -> 10 * d }
    private fun columns(m: Int, w: Int): Int = when (m) { COMPACT, LIST -> if (w > 760 * d) 2 else 1; TABLE -> 1; SMALL -> max(4, (w / (86 * d)).toInt()); SQUARE -> max(3, (w / (118 * d)).toInt()); LARGE -> max(2, (w / (172 * d)).toInt()); CARDS -> max(1, (w / (340 * d)).toInt()); else -> 1 }
    private fun pictured(n: Node) = !n.dir && Type.of(n).let { it == Type.IMAGE || it == Type.VIDEO } && Thumbs.able(n)
    private fun place() {
        if (width == 0) return; cols = columns(mode, width); val n = items.size; val s = side(); val w = width - s * 2; val cw = w / cols; val line = small.fontSpacing
        if (X.size != n) { X = FloatArray(n); Y = FloatArray(n); W = FloatArray(n); H = FloatArray(n) }
        val ch = when (mode) { COMPACT -> max(48 * d, name.fontSpacing + (if (Opt.details) line else 0f) + 8 * d); LIST -> max(68 * d, name.fontSpacing + (if (Opt.details) line else 0f) + 22 * d); SMALL -> cw - 14 * d + tiny.fontSpacing * 2 + 14 * d; SQUARE -> cw - 16 * d + mid.fontSpacing * 2 + 18 * d; LARGE -> cw - 16 * d + mid.fontSpacing + line + 22 * d; TABLE -> max(46 * d, name.fontSpacing + 20 * d); else -> 0f }
        val hh = 46 * d; var y = above.toFloat(); val hs = ArrayList<Int>()
        fun col(k: Int) = s + (if (rtl) cols - 1 - k else k) * cw
        fun head(i: Int) { X[i] = s; Y[i] = y; W[i] = w; H[i] = hh; y += hh; hs.add(i) }
        if (mode == WALL) {
            // Pictures side by side at their own shapes, every row filled to the edges.
            val gap = 3 * d; val want = floatArrayOf(92f, 132f, 190f)[Opt.wall.coerceIn(0, 2)] * d; var i = 0
            while (i < n) { if (items[i] !is Node) { head(i); i++; continue }; var j = i; var sum = 0f; while (j < n && items[j] is Node) { val x = items[j] as Node; sum += if (pictured(x)) (Ratios[x] ?: 1.33f).coerceIn(.55f, 2.4f) else .92f; j++; if (sum * want + gap * (j - i - 1) >= w) break }
                val full = sum * want + gap * (j - i - 1) >= w; val h = if (full) (w - gap * (j - i - 1)) / sum else want; var x = if (rtl) width - s else s
                for (k in i until j) { val o = items[k] as Node; val r = if (pictured(o)) (Ratios[o] ?: 1.33f).coerceIn(.55f, 2.4f) else .92f; val ww = r * h; if (rtl) { x -= ww; X[k] = x; x -= gap } else { X[k] = x; x += ww + gap }; Y[k] = y; W[k] = ww; H[k] = h }; y += h + gap; i = j }
        } else if (mode == CARDS) {
            var i = 0; while (i < n) { if (items[i] !is Node) { head(i); i++; continue }; var c = 0; var hi = 0f; val from = i; while (c < cols && i < n && items[i] is Node) { val o = items[i] as Node; val h = (if (Thumbs.able(o)) (cw - 16 * d) * .58f + 74 * d else 82 * d) + 12 * d; X[i] = col(c); Y[i] = y; W[i] = cw; hi = max(hi, h); c++; i++ }; for (k in from until i) H[k] = hi; y += hi }
        } else {
            var c = 0; for (i in 0 until n) { if (items[i] !is Node) { if (c > 0) { y += ch; c = 0 }; head(i) } else { X[i] = col(c); Y[i] = y; W[i] = cw; H[i] = ch; c++; if (c == cols) { c = 0; y += ch } } }
            if (c > 0) y += ch
        }
        heads = hs.toIntArray(); tall = (y + below + 10 * d).toInt()
    }
    private fun vis(i: Int, v: Vis = Vis()): Vis {
        v.x = X[i]; v.y = Y[i]; v.w = W[i]; v.h = H[i]; v.grid = !rows; v.dent = 0f; val n = items[i] as? Node ?: return v
        when (mode) {
            COMPACT, LIST -> { val s = (if (mode == COMPACT) 34 else 46) * d; val dp = if (folds) owner?.depth(n) ?: -1 else -1; if (dp >= 0) v.dent = min(dp * 20 * d, v.w * .4f) + 24 * d; val pad = 12 * d + v.dent; v.iw = s; v.ih = s; v.ix = if (rtl) v.x + v.w - pad - s else v.x + pad; v.iy = v.y + (v.h - s) / 2; val gap = 14 * d; val end = 44 * d; v.tw = v.w - pad - s - gap - end; v.tx = if (rtl) v.x + end else v.x + pad + s + gap; v.ty = v.y + (v.h - name.fontSpacing - (if (Opt.details) small.fontSpacing else 0f)) / 2 }
            TABLE -> { val s = 28 * d; val pad = 10 * d; v.iw = s; v.ih = s; v.ix = if (rtl) v.x + v.w - pad - s else v.x + pad; v.iy = v.y + (v.h - s) / 2; val end = columnsEnd(); v.tw = v.w - pad - s - 12 * d - end; v.tx = if (rtl) v.x + end else v.x + pad + s + 12 * d; v.ty = v.y + (v.h - name.fontSpacing) / 2 }
            WALL -> { v.ix = v.x; v.iy = v.y; v.iw = v.w; v.ih = v.h; v.tx = v.x + 6 * d; v.tw = v.w - 12 * d; v.ty = v.y + v.h - tiny.fontSpacing * 2 - 4 * d }
            CARDS -> { val m = 6 * d; if (Thumbs.able(n)) { v.ix = v.x + m; v.iy = v.y + m; v.iw = v.w - m * 2; v.ih = v.iw * .58f; v.tx = v.x + m + 14 * d; v.tw = v.w - m * 2 - 28 * d - 40 * d; if (rtl) v.tx += 40 * d; v.ty = v.iy + v.ih + 13 * d } else { val s = 50 * d; v.iw = s; v.ih = s; v.ix = if (rtl) v.x + v.w - m - 14 * d - s else v.x + m + 14 * d; v.iy = v.y + (v.h - s) / 2; v.tw = v.w - m * 2 - s - 70 * d; v.tx = if (rtl) v.x + m + 42 * d else v.x + m + s + 28 * d; v.ty = v.y + (v.h - name.fontSpacing - small.fontSpacing) / 2 } }
            else -> { val pad = (if (mode == SMALL) 7 else 8) * d; val s = v.w - pad * 2; v.iw = s; v.ih = s; v.ix = v.x + pad; v.iy = v.y + pad * .7f; v.tx = v.x + pad * .5f; v.tw = v.w - pad; v.ty = v.iy + s + 5 * d }
        }
        return v
    }
    /** What the columns of the table take beside the names. */
    private val colSize get() = 76 * d * big; private val colDate get() = 104 * d * big
    private fun columnsEnd() = colSize + colDate + 8 * d
    private fun first(y: Float): Int { var a = 0; var b = Y.size; while (a < b) { val m = (a + b) / 2; if (Y[m] + H[m] < y) a = m + 1 else b = m }; return a }
    private fun hit(x: Float, y: Float): Int { val cy = y + scroll; var i = first(cy); while (i < items.size && Y[i] <= cy) { if (x >= X[i] && x < X[i] + W[i] && cy < Y[i] + H[i]) return i; i++ }; return -1 }
    private val tmp = Vis()

    // Changes that are seen as movements
    private var old = HashMap<String, Pair<Node, Vis>>(); private var ghosts: List<Pair<Node, Vis>> = emptyList(); private var go = 1f; private var going: android.animation.ValueAnimator? = null; private var rise = false
    private fun remember() { old = HashMap(); if (width > 0 && height > 0) each { i, n -> val v = vis(i); v.y -= scroll; v.iy -= scroll; v.ty -= scroll; old[n.key] = n to v } }
    private inline fun each(f: (Int, Node) -> Unit) { var i = first(scroll.toFloat()); while (i < items.size && Y[i] < scroll + height) { (items[i] as? Node)?.let { f(i, it) }; i++ } }
    private fun play(ms: Long) { going?.cancel(); if (Ease.still || !isShown) { go = 1f; old.clear(); invalidate(); return }; go = 0f; going = Ease.run(ms, end = { old.clear(); going = null }) { go = it; invalidate() } }
    private val readers = context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
    private val hear = Runnable { if (isAttachedToWindow) parent?.notifySubtreeAccessibilityStateChanged(this, this, AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE) }
    /** A screen reader keeps what it was told, so it has to hear that other rows are here now. */
    private fun heard() { if (readers?.isEnabled != true) return; removeCallbacks(hear); postDelayed(hear, 150) }
    private var pace1 = false; private var pace2 = false; private var lacks = 0
    /** New contents. [fresh] is another folder, otherwise the same one after a change. */
    fun show(l: List<Any>, fresh: Boolean, at: Int = 0) { heard(); if (l.isNotEmpty()) { loading = false; if (fresh) { pace1 = true; pace2 = true }; Pace.mark("show ${l.size}") }
        if (!fresh) remember() else { old.clear(); fling.abortAnimation(); scroll = 0; bounce?.cancel(); over = 0f }
        if (!fresh && old.isNotEmpty()) { val k = HashSet<String>(l.size * 2); for (x in l) if (x is Node) k.add(x.key); ghosts = old.filterKeys { it !in k }.values.toList() } else ghosts = emptyList()
        items = l; this.at = -1; place(); if (fresh) { scroll = at.coerceIn(0, most()); picked.clear(); swiped = null } else { scroll = scroll.coerceIn(0, most()); if (picked.isNotEmpty()) { val m = HashMap<String, Node>(); for (x in l) if (x is Node) m[x.key] = x; val was = picked.size; val keep = picked.keys.filter { it in m }; val now = keep.map { it to m[it]!! }; picked.clear(); picked.putAll(now); if (picked.size != was) owner?.picked() } }
        rise = fresh; play(if (fresh) 230 else 280); sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED); owner?.scrolled(scroll)
    }
    /** Takes this shape from the start, before anything is shown in it. */
    fun be(m: Int) { if (mode != m) { mode = m; place() } }
    fun mode(m: Int) { val n = m.coerceIn(0, 7); if (n == mode) return; relay(true) { mode = n }; buzz(); owner?.modeChanged(n) }
    /** Lays the same files out in another way, around the ones on the screen. */
    fun relay(move: Boolean = true, f: () -> Unit) { if (leaning) { leaning = false; dropPush() }; ghosts = emptyList(); val keep = first(scroll + above + 1f).coerceAtMost(max(0, items.size - 1)); val top = scroll == 0; if (move) remember(); f(); rise = false; place(); if (items.isNotEmpty() && Y.isNotEmpty()) scroll = if (top) 0 else (Y[keep] - above).toInt().coerceIn(0, most()); if (move) play(330) else invalidate() }
    fun reveal(key: String, light: Boolean = true) { val i = items.indexOfFirst { it is Node && it.key == key }; if (i < 0 || i >= Y.size) return; val y = Y[i]; if (y < scroll + above || y + H[i] > scroll + height - below) scroll = (y - height / 3).toInt().coerceIn(0, most()); if (light) { flashKey = key; Ease.run(1500, 1f, 0f, Ease.both, { flashKey = null }) { v -> flash = v; invalidate() } } }
    private var flashKey: String? = null; private var flash = 0f
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { val keep = if (ow > 0 && w != ow && Y.isNotEmpty()) first(scroll + above + 1f).coerceAtMost(items.size - 1) else -1; if (w != ow) skins.evictAll(); val had = scroll; place(); scroll = (if (keep > 0 && keep < Y.size) (Y[keep] - above).toInt() else had).coerceIn(0, most()) }
    /** The place on the screen of one file, for what flies out of it. */
    fun rect(n: Node): RectF? { val i = items.indexOf(n); if (i < 0) return null; val v = vis(i); return RectF(v.ix, v.iy - scroll, v.ix + v.iw, v.iy - scroll + v.ih) }

    // Scrolling
    var scroll = 0; private set(v) { if (v != field) { field = v; owner?.scrolled(v); wakeBar(); heard() } }
    private fun most() = max(0, tall - height); private val fling = OverScroller(ctx); private var pull = 0f; private var hurry = false
    /** Beyond an end the rows spread like a spring that is drawn out. */
    private var over = 0f; private var bounce: android.animation.ValueAnimator? = null
    override fun computeScroll() {
        if (!fling.computeScrollOffset()) { if (hurry) { hurry = false; invalidate() }; return }
        val y = fling.currY; val v = fling.currVelocity; hurry = v > height * 5f
        if (y < 0 || y > most()) { scroll = y.coerceIn(0, most()); fling.abortAnimation(); hurry = false; if (v > 900 * d) knock((v / 1000 * 9).coerceIn(10 * d, 60 * d) * (if (y < 0) 1 else -1)); invalidate(); return }
        scroll = y; postInvalidateOnAnimation()
    }
    private fun knock(far: Float) { bounce?.cancel(); if (Ease.still) return; bounce = Ease.run(460, by = android.view.animation.LinearInterpolator(), end = { over = 0f; invalidate() }) { over = far * kotlin.math.sin(it * Math.PI).toFloat() * (1 - it * .4f); invalidate() } }
    private fun settle() { val f = over; if (f == 0f) return; bounce?.cancel(); bounce = Ease.run(300, f, 0f) { over = it; invalidate() } }
    override fun canScrollVertically(dir: Int) = if (dir < 0) scroll > 0 else scroll < most()
    override fun computeVerticalScrollOffset() = scroll; override fun computeVerticalScrollRange() = tall; override fun computeVerticalScrollExtent() = height
    fun top() { if (scroll > 0) { fling.startScroll(0, scroll, 0, -scroll, if (Ease.still) 0 else 420); invalidate() } }
    private var bar = 0f; private var barAt = 0L; private var barHeld = false; private val barOn get() = most() > height * 1.5f
    private fun wakeBar() { barAt = SystemClock.uptimeMillis(); if (bar < 1f) bar = 1f; removeCallbacks(dimBar); postDelayed(dimBar, 1300) }
    private val dimBar = object : Runnable { override fun run() { if (barHeld) return; val t = SystemClock.uptimeMillis() - barAt; if (t < 1200) { removeCallbacks(this); postDelayed(this, 1250 - t) } else { bar = (bar - .12f).coerceAtLeast(0f); invalidate(); if (bar > 0) postOnAnimation(this) } } }

    // Picking
    fun pick(n: Node, on: Boolean = n.key !in picked) { if (on) picked[n.key] = n else picked.remove(n.key); owner?.picked(); invalidate(); sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) }
    fun pickAll() { val l = items.filterIsInstance<Node>(); if (picked.size == l.size) picked.clear() else l.forEach { picked[it.key] = it }; owner?.picked(); invalidate() }
    fun pickWhere(f: (Node) -> Boolean) { items.forEach { if (it is Node && f(it)) picked[it.key] = it }; owner?.picked(); invalidate() }
    fun flip() { val l = items.filterIsInstance<Node>().filter { it.key !in picked }; picked.clear(); l.forEach { picked[it.key] = it }; owner?.picked(); invalidate() }
    fun clear() { if (picked.isEmpty()) return; picked.clear(); owner?.picked(); invalidate() }

    // Fingers
    private enum class Doing { NOTHING, WAIT, SCROLL, SWIPE, RANGE, CARRY, PINCH, SIDE, BAR, PULL, PEEK }
    private var doing = Doing.NOTHING; private var x0 = 0f; private var y0 = 0f; private var lx = 0f; private var ly = 0f; private var at = -1; private var press = 0f; private var speed: VelocityTracker? = null
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop; private var carry: Carry? = null; private var anchor = -1; private var base: Map<String, Node> = emptyMap(); private var rawY = 0f; private var rawX = 0f
    private var swiped: String? = null; private var push = 0f; private var armed = false; private var stage = 0; private var asides: Pair<Pushes.One?, Pushes.One?> = null to null
    private var peek: Peek? = null; private var peeked = -1; private var px0 = 0f; private var py0 = 0f; private var fx0 = 0f; private var fy0 = 0f; private var span0 = 1f; private var slide = 0f
    /** The folder under what is being carried. Its eye opens. */
    var hover: String? = null; set(v) { if (v != field) { field = v; Ease.run(200) { open = it; invalidate() } } }
    private var open = 0f
    private val hold = Runnable { if (doing == Doing.WAIT && at >= 0) (items.getOrNull(at) as? Node)?.let { held(it) } }
    private val squeeze = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() { var k = 1f; override fun onScaleBegin(g: ScaleGestureDetector): Boolean { k = 1f; return true }; override fun onScale(g: ScaleGestureDetector): Boolean { if (doing == Doing.SIDE) return true; k *= g.scaleFactor; if (k > 1.28f) { zoom(1); k = 1f } else if (k < .78f) { zoom(-1); k = 1f }; return true } }).apply { isQuickScaleEnabled = false }
    private fun zoom(by: Int) { if (mode == WALL) { val w = (Opt.wall + by).coerceIn(0, 2); if (w != Opt.wall) { relay { Opt.wall = w }; buzz() }; return }; if (mode == TABLE) return mode(if (by > 0) LIST else COMPACT); val i = pinch.indexOf(mode) + by; if (i in pinch.indices) mode(pinch[i]) }

    private fun held(n: Node) {
        if (!picking) return; buzz(true); parent?.requestDisallowInterceptTouchEvent(true)
        if (n.key in picked && picked.isNotEmpty()) { carry = owner?.lift(picked.values.toList(), rawX, rawY); if (carry != null) { doing = Doing.CARRY; press = 0f; invalidate(); return } }
        base = LinkedHashMap(picked); anchor = at; doing = Doing.RANGE; pick(n, true); if (Opt.peek && base.isEmpty()) postDelayed(closer, 560)
    }
    /** Held longer without moving, the file comes closer. */
    private val closer = Runnable { val n = items.getOrNull(at) as? Node; if (doing == Doing.RANGE && n != null && base.isEmpty()) { val v = vis(at); peek = owner?.peek(n, RectF(v.ix, v.iy - scroll, v.ix + v.iw, v.iy - scroll + v.ih)); if (peek != null) { buzz(true); doing = Doing.PEEK; peeked = at; px0 = lx; py0 = ly; press = 0f; clear() } } }
    private fun range(i: Int) { val a = min(anchor, i); val b = max(anchor, i); val was = picked.size; picked.clear(); picked.putAll(base); for (k in a..b) (items[k] as? Node)?.let { picked[it.key] = it }; if (picked.size != was) { buzz(); owner?.picked() }; invalidate() }
    /** Near an edge the list moves by itself while something is held. */
    private val drift = object : Runnable { override fun run() { if (doing != Doing.RANGE && doing != Doing.CARRY && far == 0f) return; val e = 76 * d; val v = if (ly < above + e) -(above + e - ly) / e else if (ly > height - below - e) (ly - height + below + e) / e else 0f; if (v != 0f && (doing == Doing.RANGE || doing == Doing.CARRY || far != 0f)) { scroll = (scroll + v.coerceIn(-1.4f, 1.4f) * 15 * d).toInt().coerceIn(0, most()); if (doing == Doing.RANGE) hit(lx, ly).let { if (it >= 0) range(it) }; invalidate() }; postOnAnimation(this) } }
    /** For something carried in from elsewhere: moves the list when it is near an edge. */
    var far = 0f; set(v) { if (v != 0f && field == 0f) { field = v; postOnAnimation(drift) } else field = v; if (v != 0f) { ly = v } }
    fun at(x: Float, y: Float): Node? = hit(x, y).let { if (it < 0) null else items[it] as? Node }
    private fun aside(dx: Float) = if ((dx > 0) != rtl) asides.first else asides.second

    override fun onTouchEvent(e: MotionEvent): Boolean {
        rawX = e.rawX; rawY = e.rawY; if (picking && doing != Doing.CARRY && doing != Doing.RANGE && doing != Doing.SWIPE && doing != Doing.BAR && doing != Doing.PEEK) squeeze.onTouchEvent(e)
        if (e.actionMasked == MotionEvent.ACTION_DOWN) speed = VelocityTracker.obtain(); speed?.addMovement(e)
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { if (leaning) { leaning = false; dropPush() }; bounce?.cancel(); over = 0f
                x0 = x; y0 = y; lx = x; ly = y; val moving = !fling.isFinished; fling.abortAnimation(); hurry = false; at = if (moving) -1 else hit(x, y); doing = Doing.WAIT; if (moving) invalidate()
                val edge = if (rtl) x < 26 * d else x > width - 26 * d
                if (edge && barOn && bar > 0) { doing = Doing.BAR; barHeld = true; drag(y); parent?.requestDisallowInterceptTouchEvent(true); return true }
                if (at >= 0 && items[at] is Node) { removeCallbacks(hold); postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong().coerceIn(280, 600)); Ease.run(130) { if (doing == Doing.WAIT) { press = it; invalidate() } } }
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (doing == Doing.WAIT || doing == Doing.SCROLL || doing == Doing.PULL) { pull = 0f; stage = 0; settle(); doing = Doing.PINCH; removeCallbacks(hold); press = 0f; parent?.requestDisallowInterceptTouchEvent(true); fx0 = (e.getX(0) + e.getX(1)) / 2; fy0 = (e.getY(0) + e.getY(1)) / 2; span0 = max(1f, Math.hypot((e.getX(0) - e.getX(1)).toDouble(), (e.getY(0) - e.getY(1)).toDouble()).toFloat()); invalidate() }
            MotionEvent.ACTION_MOVE -> {
                val dx = x - x0; val dy = y - y0
                if (doing == Doing.WAIT) {
                    if (abs(dy) > slop && abs(dy) > abs(dx)) { removeCallbacks(hold); press = 0f; ly = y; doing = if (dy > 0 && scroll == 0 && pulls) Doing.PULL else Doing.SCROLL; stage = 0; parent?.requestDisallowInterceptTouchEvent(true) }
                    else if (abs(dx) > slop && abs(dx) > abs(dy) * 1.3f) { removeCallbacks(hold); press = 0f; val n = if (at >= 0) items.getOrNull(at) as? Node else null; asides = owner?.pushes() ?: (null to null); if (n != null && swipes && Opt.swipe && rows && !choosing && !n.bare && aside(dx) != null) { doing = Doing.SWIPE; swiped = n.key; armed = false; parent?.requestDisallowInterceptTouchEvent(true) } else doing = Doing.NOTHING; invalidate() }
                }
                when (doing) {
                    Doing.PINCH, Doing.SIDE -> if (e.pointerCount > 1) { val fx = (e.getX(0) + e.getX(1)) / 2 - fx0; val fy = (e.getY(0) + e.getY(1)) / 2 - fy0; val sp = Math.hypot((e.getX(0) - e.getX(1)).toDouble(), (e.getY(0) - e.getY(1)).toDouble()).toFloat() / span0
                        if (doing == Doing.PINCH && abs(fx) > 34 * d && abs(fx) > abs(fy) * 1.6f && sp in .8f..1.24f) doing = Doing.SIDE; if (doing == Doing.SIDE) { slide = fx; val on = abs(fx) > 86 * d; if (on != armed) { armed = on; buzz() }; invalidate() } }
                    Doing.SCROLL -> { val s = scroll - (y - ly); val b = most(); if (s > b && b > 0) over = max(-70 * d, over - (s - b) * .34f) else if (over < 0) over = min(0f, over + max(0f, y - ly)); scroll = s.toInt().coerceIn(0, b); ly = y; invalidate() }
                    Doing.PULL -> { pull = max(0f, (y - y0 - slop) * .48f); if (pull <= 0f && dy < 0) { doing = Doing.SCROLL; ly = y }; val on = if (pull > 140 * d && owner?.finds == true) 2 else if (pull > 64 * d) 1 else 0; if (on != stage) { stage = on; buzz(on == 2) }; invalidate() }
                    Doing.SWIPE -> { push = if (aside(dx) == null) 0f else dx; val on = abs(push) > width * .34f; if (on != armed) { armed = on; buzz(on) }; invalidate() }
                    Doing.RANGE -> { lx = x; ly = y; val i = hit(x, y); if (abs(dx) > slop || abs(dy) > slop) { removeCallbacks(closer); if (i >= 0) range(i); removeCallbacks(drift); postOnAnimation(drift) } }
                    Doing.PEEK -> { if (abs(x - px0) > 58 * d) { val go = if ((x > px0) != rtl) 1 else -1; var k = peeked + go; while (k in items.indices && items[k] !is Node) k += go; if (k in items.indices) { peeked = k; buzz(); peek?.show(items[k] as Node) }; px0 = x }; val up = y - py0; if (up < -110 * d) { doing = Doing.NOTHING; buzz(true); peek?.open(); peek = null } else peek?.pull(up) }
                    Doing.CARRY -> { lx = x; ly = y; carry?.move(e.rawX, e.rawY) }
                    Doing.BAR -> drag(y)
                    else -> {}
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(hold); removeCallbacks(closer); val i = at; val n = if (i >= 0 && i < items.size) items[i] as? Node else null; val was = doing; doing = Doing.NOTHING; barHeld = false; removeCallbacks(drift)
                when (was) {
                    Doing.WAIT -> if (n != null) { val v = vis(i, tmp); val r = RectF(v.ix, v.iy - scroll, v.ix + v.iw, v.iy - scroll + v.ih); val dots = (mode == COMPACT || mode == LIST || mode == CARDS) && !choosing && picking && (if (rtl) x < v.x + 48 * d else x > v.x + v.w - 48 * d) && (mode != CARDS || y + scroll > v.ty - 14 * d || v.iw < v.w / 2)
                        val fold = v.dent > 0 && n.dir && (if (rtl) x > v.ix + v.iw + 2 * d else x < v.ix - 2 * d)
                        press = 1f; playSoundEffect(SoundEffectConstants.CLICK); if (fold) owner?.unfold(n) else if (choosing) pick(n) else if (dots) owner?.menu(n, r) else owner?.open(n, r) } else (items.getOrNull(i) as? Title)?.let { playSoundEffect(SoundEffectConstants.CLICK); owner?.title(it) }
                    Doing.SCROLL -> if (over != 0f) settle() else { speed?.computeCurrentVelocity(1000, ViewConfiguration.get(context).scaledMaximumFlingVelocity.toFloat()); val v = -(speed?.yVelocity ?: 0f); if (abs(v) > 120 * d) { fling.fling(0, scroll, 0, v.toInt(), 0, 0, -1_000_000_0, 1_000_000_00); postInvalidateOnAnimation() } }
                    Doing.PULL -> { val s = stage; stage = 0; if (s == 1) owner?.refresh() else if (s == 2) owner?.find(); val f = pull; Ease.run(260, f, 0f) { pull = it; invalidate() } }
                    Doing.SIDE -> slid()
                    Doing.SWIPE -> { val yes = armed; val k = swiped; val f = push; val a = aside(f); if (yes && n != null && a != null) { if (a.stays) { Ease.run(260, f, 0f, Ease.spring, { swiped = null }) { push = it; invalidate() }; owner?.pushed(n, a) } else Ease.run(150, f, if (f > 0) width.toFloat() else -width.toFloat(), Ease.both, { owner?.pushed(n, a); postDelayed({ if (swiped == k) { swiped = null; push = 0f; invalidate() } }, 450) }) { push = it; invalidate() } } else Ease.run(260, f, 0f, Ease.spring, { swiped = null }) { push = it; invalidate() }; armed = false }
                    Doing.PEEK -> { peek?.stay(); peek = null }
                    Doing.CARRY -> { carry?.drop(e.rawX, e.rawY); carry = null }
                    else -> {}
                }
                if (press > 0) Ease.run(240, press, 0f, Ease.both) { if (doing == Doing.NOTHING) { press = it; invalidate() } }; speed?.recycle(); speed = null; wakeBar()
            }
            MotionEvent.ACTION_POINTER_UP -> if (doing == Doing.SIDE) { doing = Doing.NOTHING; slid() }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(hold); removeCallbacks(closer); removeCallbacks(drift); if (doing == Doing.CARRY) carry?.cancel(); carry = null; peek?.cancel(); peek = null; if (doing == Doing.SWIPE) { swiped = null; push = 0f }; slide = 0f; pull = 0f; stage = 0; settle(); doing = Doing.NOTHING; barHeld = false; press = 0f; speed?.recycle(); speed = null; invalidate() }
        }
        return true
    }
    private fun slid() { val f = slide; val yes = armed; armed = false; if (yes && owner?.side((f > 0) != rtl) == true) { slide = 0f; invalidate() } else Ease.run(240, f, 0f) { slide = it; invalidate() } }
    private fun drag(y: Float) { val h = height - above - below - 60 * d; val was = scroll; scroll = (((y - above - 30 * d) / h).coerceIn(0f, 1f) * most()).toInt(); hurry = abs(scroll - was) > height / 2; if (hurry) { removeCallbacks(calm); postDelayed(calm, 90) }; invalidate() }
    private val calm = Runnable { hurry = false; invalidate() }
    /** Leans the first row each way once, so the push is there to be found. */
    private var leaning = false
    fun lean() {
        val n = items.firstOrNull { it is Node } as? Node ?: return; if (!rows || choosing || !swipes || !Opt.swipe || Ease.still || doing != Doing.NOTHING) return; asides = owner?.pushes() ?: return; val far = width * .3f; swiped = n.key; armed = false; leaning = true
        Ease.run(2600, end = { if (leaning) { leaning = false; dropPush() } }) { if (leaning) { val v = far * kotlin.math.sin(it * Math.PI * 2).toFloat() * (if (rtl) -1 else 1); push = if (aside(v) == null) 0f else v; invalidate() } }
    }
    fun dropPush() { swiped = null; push = 0f; invalidate() }

    // Drawing
    /** The words of one file as they were last laid out. */
    private class Skin { var n: Node? = null; var t: StaticLayout? = null; var tw = -1; var tk = -1; var s: String? = null; var seen: String? = null; var many: Int? = null; var l: StaticLayout? = null; var ls: String? = null; var lw = -1; var lk = -1; var date: String? = null; var weight: String? = null }
    private val skins = LruCache<String, Skin>(700)
    private fun skin(n: Node): Skin { val k = skins[n.key] ?: Skin().also { skins.put(n.key, it) }; if (k.n !== n) { if (k.n != n) { k.s = null; k.date = null; k.weight = null }; k.n = n }; return k }
    private fun marked(s: String): CharSequence { val i = if (mark.isEmpty()) -1 else s.indexOf(mark, ignoreCase = true); return if (i < 0) s else android.text.SpannableString(s).apply { setSpan(android.text.style.BackgroundColorSpan(if (K.dark) 0xFF4A5057.toInt() else 0xFFBFC5CC.toInt()), i, i + mark.length, 0) } }
    private fun lay(n: Node, s: CharSequence, pt: TextPaint, w: Int, lines: Int, mid: Boolean): StaticLayout {
        val x: CharSequence = if (lines == 1) TextUtils.ellipsize(s, pt, w.toFloat(), if (n.dir) TextUtils.TruncateAt.END else TextUtils.TruncateAt.MIDDLE) else s
        return StaticLayout.Builder.obtain(x, 0, x.length, pt, max(1, w)).setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).setAlignment(if (mid) Layout.Alignment.ALIGN_CENTER else if (rtl == rtlText(x)) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE).setTextDirection(android.text.TextDirectionHeuristics.FIRSTSTRONG_LTR).setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE).build() }
    private fun rtlText(s: CharSequence) = android.text.TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(s, 0, s.length)
    private fun titled(k: Skin, n: Node, pt: TextPaint, w: Int, lines: Int, mid: Boolean, kind: Int): StaticLayout = k.t?.takeIf { k.tw == w && k.tk == kind } ?: lay(n, marked(title(n)), pt, w, lines, mid).also { k.t = it; k.tw = w; k.tk = kind }
    private fun lined(k: Skin, n: Node, s: String, w: Int, mid: Boolean, kind: Int): StaticLayout = k.l?.takeIf { k.lw == w && k.ls == s && k.lk == kind } ?: lay(n, s, small, w, 1, mid).also { k.l = it; k.lw = w; k.ls = s; k.lk = kind }
    private fun weight(n: Node): String { if (n.bare) return ""; if (!n.dir) return size(n.size); return Scan.weight(n)?.let { size(it) } ?: "" }
    private fun line(k: Skin, n: Node): String { val c = if (n.dir) Counts.get(n) { invalidate() } else null; val w = if (n.dir) Scan.weight(n) else null
        if (k.s != null && k.many == c && k.seen == Scan.stamp) return k.s!!; val s = owner?.line(n) ?: listOf(if (n.bare) "" else if (!n.dir) size(n.size) else if (c == null) "" else if (c == 0) t("فاضي", "Empty") else things(c.toLong()), if (w != null && w > 0) size(w) else "", date(n.time)).filter { it.isNotEmpty() }.joinToString("  ·  "); k.s = s; k.many = c; k.seen = Scan.stamp; return s }
    private fun title(n: Node) = if (n.dir) Places.known(n.loc) ?: n.name else n.name
    /** Letters that were searched for, shown in the names. */
    var mark = ""; set(v) { if (v != field) { field = v; skins.evictAll() } }
    /** Forgets what was said about files, when more is known now. */
    fun reword() { skins.evictAll(); invalidate() }

    /** Drawn out past an end, every row moves a little more than the one before it. */
    private fun spread(y: Float): Float = if (pull > 0) (pull * .16f * (y / height).coerceIn(0f, 1f)) else if (over > 0) over * (.25f + .75f * (y / height).coerceIn(0f, 1f)) else if (over < 0) over * (.25f + .75f * (1 - y / height).coerceIn(0f, 1f)) else 0f

    override fun onDraw(c: Canvas) {
        lacks = 0; if (items.isEmpty() && loading) { bones(c); return }
        c.save(); if (slide != 0f) { arrow(c); c.translate(slide * .32f, 0f) }
        if (pull > 0) { pulled(c); c.translate(0f, pull) }
        val a = scroll.toFloat(); var i = first(a)
        if (go < 1) for (o in ghosts) { val v = o.second; draw(c, o.first, v, (1 - go * 1.6f).coerceIn(0f, 1f), -1, v.y, .84f + .16f * (1 - go)) }
        var row = 0; var ly = -1f
        while (i < items.size && Y[i] < a + height) {
            val it = items[i]; val v = vis(i, tmp)
            if (it is Title) heading(c, it, v.x, v.y - scroll + spread(v.y - scroll), v.w, v.h, 1f)
            else if (it is Node) {
                val sp = spread(v.y - scroll); v.y += sp - scroll; v.iy += sp - scroll; v.ty += sp - scroll; var al = 1f
                if (go < 1) { val o = old[it.key]?.second
                    if (o != null) { if (o.grid == v.grid && !(o.iw > o.w * .7f) == !(v.iw > v.w * .7f)) { v.tx = lerp(o.tx, v.tx, go); v.ty = lerp(o.ty, v.ty, go) } else { al = if (go < .35f) 1 - go / .35f else (go - .35f) / .65f; if (go < .35f) { v.tx = o.tx; v.ty = o.ty } }; v.ix = lerp(o.ix, v.ix, go); v.iy = lerp(o.iy, v.iy, go); v.iw = lerp(o.iw, v.iw, go); v.ih = lerp(o.ih, v.ih, go); v.y = lerp(o.y, v.y, go); v.x = lerp(o.x, v.x, go); v.w = lerp(o.w, v.w, go); v.h = lerp(o.h, v.h, go); draw(c, it, v, 1f, i, v.y, 1f, al) }
                    else if (rise) { val e = (go * 1.35f - min(row, 12) * .028f).coerceIn(0f, 1f); val dy = (1 - e) * 20 * d; v.y += dy; v.iy += dy; v.ty += dy; draw(c, it, v, .3f + .7f * e, i, v.y, .97f + .03f * e) }
                    else draw(c, it, v, go, i, v.y, .86f + .14f * go) }
                else draw(c, it, v, 1f, i, v.y, 1f)
            }
            if (Y[i] != ly) { ly = Y[i]; row++ }; i++
        }
        if (heads.isNotEmpty() && pull == 0f && over == 0f) stick(c); c.restore(); bar(c)
        if (pace1 && items.isNotEmpty()) { pace1 = false; Pace.mark("drawn") }; if (pace2 && lacks == 0 && go >= 1f && items.isNotEmpty()) { pace2 = false; Pace.mark("filled") }
        // What comes next is made while nothing else is asked for.
        if (lacks == 0 && !hurry && go >= 1f && fling.isFinished && i < items.size) { var k = i; val px = px(); while (k < min(items.size, i + (if (grid) cols * 4 else if (mode == WALL) 14 else 6))) { (items[k] as? Node)?.let { n -> if (Thumbs.able(n)) Thumbs.pic(n, px, early = true) {} }; k++ } }
    }
    private fun px(): Int = when (mode) { COMPACT, LIST, TABLE -> (46 * d).toInt(); WALL -> (floatArrayOf(92f, 132f, 190f)[Opt.wall.coerceIn(0, 2)] * d).toInt(); CARDS -> (width / cols * .58f).toInt(); else -> (width / cols - 16 * d).toInt() }

    /** Shapes of rows that breathe until the real ones are here. */
    private fun bones(c: Canvas) { val t = SystemClock.uptimeMillis() % 1300 / 1300f; p.style = Paint.Style.FILL; val m = mode; var y = above + 6 * d; var i = 0
        fun ink(k: Float) { p.color = fade(K.RAISED, .45f + .4f * (.5f + .5f * kotlin.math.sin((t - k * .09f) * Math.PI * 2).toFloat())) }
        if (rows || m == CARDS) while (y < height) { ink(i.toFloat()); val s = if (m == LIST) 46 * d else 32 * d; val h = if (m == LIST) 68 * d else 48 * d; val x = if (rtl) width - 18 * d - s else 18 * d; c.drawRoundRect(x, y + (h - s) / 2, x + s, y + (h + s) / 2, 10 * d, 10 * d, p); val w1 = width * (.34f + (i * 37 % 5) * .06f); val w2 = width * .22f; val tx = if (rtl) x - 14 * d else x + s + 14 * d; c.drawRoundRect(if (rtl) tx - w1 else tx, y + h * .27f, if (rtl) tx else tx + w1, y + h * .27f + 11 * d, 6 * d, 6 * d, p); c.drawRoundRect(if (rtl) tx - w2 else tx, y + h * .58f, if (rtl) tx else tx + w2, y + h * .58f + 8 * d, 5 * d, 5 * d, p); y += h; i++ }
        else { val k = max(1, if (m == WALL) 3 else columns(m, width)); val s = width / k.toFloat(); while (y < height) { for (q in 0 until k) { ink(i + q * .6f); c.drawRoundRect(q * s + 8 * d, y, (q + 1) * s - 8 * d, y + s - 16 * d, 14 * d, 14 * d, p) }; y += s + (if (m == WALL) -10 * d else 26 * d); i++ } }
        postInvalidateOnAnimation() }
    private fun heading(c: Canvas, t: Title, x: Float, y: Float, w: Float, h: Float, al: Float) {
        val by = y + h - 15 * d; val e = 14 * d; head.color = K.TEXT; head.alpha = (255 * al).toInt(); head.textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT; val sx = if (rtl) x + w - e else x + e; c.drawText(t.text, sx, by, head)
        if (t.sub.isNotEmpty()) { val tw = head.measureText(t.text) + 9 * d; small.alpha = (230 * al).toInt(); small.textAlign = head.textAlign; c.drawText(t.sub, if (rtl) sx - tw else sx + tw, by, small); small.textAlign = Paint.Align.LEFT; small.alpha = 255 }
        if (t.folds) { c.save(); val gx = if (rtl) x + 22 * d else x + w - 22 * d; c.rotate(if (t.shut) (if (rtl) 90f else -90f) else 0f, gx, by - 5 * d); art.glyph(c, R.drawable.ic_down, gx, by - 5 * d, 17 * d, K.DIM, (255 * al).toInt()); c.restore() }
    }
    /** The heading of what is on the screen stays at the top until the next one pushes it away. */
    private fun stick(c: Canvas) { val a = scroll + above; var k = -1; for (h in heads) { if (Y[h] <= a) k = h else break }; if (k < 0 || Y[k] == a.toFloat() && scroll == 0) return; val nx = heads.firstOrNull { it > k }; val h = H[k]; val up = if (nx != null) min(0f, Y[nx] - a - h) else 0f; val t = items[k] as? Title ?: return
        c.save(); c.clipRect(0f, above.toFloat(), width.toFloat(), above + h + 12 * d); p.style = Paint.Style.FILL; p.color = fade(K.BG, .96f); c.drawRect(0f, above + up, width.toFloat(), above + up + h, p); heading(c, t, X[k], above + up, W[k], h, 1f); p.color = fade(K.LINE, .7f); c.drawRect(14 * d, above + up + h - d, width - 14 * d, above + up + h, p); c.restore() }
    /** What letting go now would do. */
    private fun pulled(c: Canvas) { val f = min(1f, pull / (64 * d)); val far = stage == 2; val s = 42 * d; val cy = above + pull / 2 - 8 * d; if (far) { p.style = Paint.Style.FILL; p.color = K.MAIN; c.drawCircle(width / 2f, cy, 21 * d, p); art.glyph(c, R.drawable.ic_search, width / 2f, cy, 22 * d, K.ON) } else art.folder(c, width / 2f - s / 2, cy - s / 2, s, f, 0, (255 * f).toInt())
        if (pull > 50 * d) { mid.textAlign = Paint.Align.CENTER; mid.color = K.SOFT; mid.alpha = (255 * min(1f, (pull - 50 * d) / (22 * d))).toInt(); c.drawText(if (far) t("سيب وهدوّر هنا", "Let go to search here") else if (stage == 1) (if (owner?.finds == true) t("سيب وهحدّث، أو اسحب أكتر ودوّر", "Let go to refresh, or pull on to search") else t("سيب وهحدّث", "Let go to refresh")) else "", width / 2f, cy + 38 * d, mid); mid.textAlign = Paint.Align.LEFT; mid.color = K.TEXT; mid.alpha = 255 } }
    private fun arrow(c: Canvas) { val f = min(1f, abs(slide) / (86 * d)); val x = if (slide > 0) 30 * d * f else width - 30 * d * f; p.style = Paint.Style.FILL; p.color = if (armed) K.MAIN else fade(K.RAISED, f); c.drawCircle(x, height * .42f, 24 * d * (.6f + .4f * f), p); c.save(); if (slide < 0) c.scale(-1f, 1f, x, height * .42f); art.glyph(c, R.drawable.ic_back, x, height * .42f, 22 * d, if (armed) K.ON else K.TEXT, (255 * f).toInt()); c.restore() }

    private fun draw(c: Canvas, n: Node, v: Vis, alpha: Float, i: Int, y: Float, grow: Float, words: Float = 1f) {
        if (alpha <= 0f) return; val on = n.key in picked; val a = (alpha * 255).toInt(); var dx = 0f
        if (swiped == n.key && push != 0f) { dx = push; under(c, v, y) }
        val moved = dx != 0f || grow != 1f; if (moved) { c.save(); if (dx != 0f) c.translate(dx, 0f); if (grow != 1f) c.scale(grow, grow, v.x + v.w / 2, y + v.h / 2) }
        val pr = if (i == at && i >= 0) press else 0f; val hot = hover == n.key; val fl = if (flashKey == n.key) flash else 0f; val wall = mode == WALL; val card = mode == CARDS
        if (card) { p.style = Paint.Style.FILL; p.color = if (on) K.PICK else mix(K.CARD, K.PICK, max(pr * .8f, fl)); p.alpha = a; box.set(v.x + 6 * d, y + 6 * d, v.x + v.w - 6 * d, y + v.h - 6 * d); c.drawRoundRect(box, 20 * d, 20 * d, p) }
        else if (!wall && (on || pr > 0 || hot || fl > 0 || dx != 0f)) { box.set(v.x + 2 * d, y + 1.5f * d, v.x + v.w - 2 * d, y + v.h - 1.5f * d); p.style = Paint.Style.FILL; p.color = if (dx != 0f) K.BG else if (on) K.PICK else fade(K.PICK, max(pr * .8f, max(fl, if (hot) open else 0f))); p.alpha = (Color.alpha(p.color) * alpha).toInt(); val r = (if (grid) 16 else 18) * d; c.drawRoundRect(box, r, r, p)
            if (hot) { p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = fade(K.MAIN, open * alpha); c.drawRoundRect(box, r, r, p) } }
        val shrink = if (on && (grid || wall)) .86f else 1 - pr * .05f; val iw = v.iw * shrink; val ih = v.ih * shrink; val s = min(iw, ih); val ix = v.ix + (v.iw - iw) / 2; val iy = v.iy + (v.ih - ih) / 2
        val able = Thumbs.able(n); val th = if (able) Thumbs.pic(n, min(v.iw, v.ih).toInt(), hurry, ready = redraw) else null; if (able && Pace.on && pace2 && (th == null || Thumbs.wanted(n, min(v.iw, v.ih).toInt()))) lacks++; val still = go >= 1f && pr == 0f && !hot && !(on && (grid || wall))
        val age = if (th != null) SystemClock.uptimeMillis() - th.born else 999; val f = if (age < 150 && !Ease.still && go >= 1f) { postInvalidateOnAnimation(); age / 150f } else 1f; val wide = v.iw > v.ih * 1.02f || v.iw < v.ih * .98f || wall
        if (th != null && Type.of(n) != Type.APK) {
            if (f < 1f && !wide) art.node(c, n, ix + s * .11f, iy + s * .11f, s * .78f, 0f, a, still = still); val film = Type.of(n) == Type.VIDEO
            art.photo(c, th, ix, iy, iw, ih, if (wall) (if (on) 12 * d else 0f) else if (card) 15 * d else s * .14f, (a * f).toInt(), film && !wall && s > 40 * d)
            if (film && (wall || card || mode >= SQUARE && grid)) stampTime(c, n, ix, iy, iw, ih, a)
        } else if (wall || card && v.iw > v.w * .7f) { p.style = Paint.Style.FILL; p.color = if (card) K.RAISED else mix(K.BG, K.CARD, if (pr > 0) 1f else .8f); p.alpha = a; box.set(ix, iy, ix + iw, iy + ih); c.drawRoundRect(box, (if (card) 15 else 3) * d, (if (card) 15 else 3) * d, p); val k = min(iw, ih) * (if (wall) .5f else .42f); art.node(c, n, ix + (iw - k) / 2, iy + (if (wall) ih * .12f else (ih - k) / 2), k, pr * .55f, a, th, still = still) }
        else if (n.dir && !rows && mode >= SQUARE) { val face = if (Opt.faces && n.fs === Places.phone) Counts.face(n, redraw)?.let { Thumbs.pic(it, (s * .55f).toInt(), hurry, ready = redraw) } else null; val k = s * .8f; art.node(c, n, ix + (iw - k) / 2, iy + (ih - k) / 2, k, if (hot) open else pr * .55f, a, still = still, face = face) }
        else if (grid && !n.dir && th == null) { val k = s * .78f; art.node(c, n, ix + (iw - k) / 2, iy + (ih - k) / 2, k, 0f, a, still = still) } else art.node(c, n, ix, iy, s, if (hot) open else pr * .55f, a, th, still = still)
        if (v.dent > 0 && n.dir) { val gx = if (rtl) v.ix + v.iw + 15 * d else v.ix - 15 * d; c.save(); c.rotate(if (owner?.unfolded(n) == true) 0f else if (rtl) 90f else -90f, gx, y + v.h / 2); art.glyph(c, R.drawable.ic_down, gx, y + v.h / 2, 18 * d, K.SOFT, a); c.restore() }
        if (on || alwaysPick) { val r = 10.5f * d; val inn = grid || wall || card && v.iw > v.w * .7f; val bx = if (rtl) ix + iw - r * .55f else ix + r * .55f; val by = iy + ih - r * .55f; val ex = if (inn) (if (rtl) ix + iw - r * 1.2f else ix + r * 1.2f) else bx; val ey = if (inn) iy + r * 1.2f else by; p.style = Paint.Style.FILL; p.color = fade(K.BG, alpha); c.drawCircle(ex, ey, r + 2 * d, p); if (on) { p.color = fade(K.MAIN, alpha); c.drawCircle(ex, ey, r, p); art.glyph(c, R.drawable.ic_check, ex, ey, r * 1.5f, K.ON, a) } else { p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * d; p.color = fade(K.DIM, alpha); c.drawCircle(ex, ey, r - d, p) } }
        if (Pins.any && n in Pins) art.glyph(c, R.drawable.ic_pin, if (rtl) ix + 5 * d else ix + iw - 5 * d, iy + 5 * d, 14 * d, K.TEXT, a)
        val ta = (a * words).toInt(); val ww = v.tw.toInt()
        if (ta > 0) { val k = skin(n)
            if (wall) { if (th == null) { tiny.alpha = ta; val l = titled(k, n, tiny, ww, 2, true, WALL); c.save(); c.translate(v.tx, y + v.h - l.height - 5 * d); l.draw(c); c.restore() } }
            else if (grid && !(go < .35f && !v.grid)) { val pt = if (mode == SMALL) tiny else mid; pt.alpha = ta; val l = titled(k, n, pt, ww, if (mode == LARGE) 1 else 2, true, mode); c.save(); c.translate(v.tx, v.ty); l.draw(c); if (mode == LARGE && Opt.details) { small.alpha = ta; c.translate(0f, l.height + 2 * d); lined(k, n, line(k, n).substringBefore("  ·  "), ww, true, mode).draw(c) }; c.restore() }
            else if (mode == TABLE) { name.alpha = ta; val l = titled(k, n, name, ww, 1, false, TABLE); c.save(); c.translate(v.tx, v.ty); l.draw(c); c.restore(); small.alpha = ta; small.textAlign = if (rtl) Paint.Align.LEFT else Paint.Align.RIGHT; val by = y + v.h / 2 + small.textSize * .36f; val e = if (rtl) v.x + 8 * d else v.x + v.w - 8 * d; if (k.weight == null || k.seen != Scan.stamp) { k.weight = weight(n); k.seen = Scan.stamp }; if (k.date == null) k.date = date(n.time); c.drawText(k.date!!, e, by, small); c.drawText(k.weight!!, if (rtl) e + colDate else e - colDate, by, small); small.textAlign = Paint.Align.LEFT }
            else { name.alpha = ta; val l1 = titled(k, n, name, ww, 1, false, 0); c.save(); c.translate(v.tx, v.ty); l1.draw(c); if (Opt.details) { small.alpha = ta; c.translate(0f, l1.height + 2 * d); lined(k, n, line(k, n), ww, false, 0).draw(c) }; c.restore() }
            if ((mode == COMPACT || mode == LIST || card) && picking && !choosing) art.glyph(c, R.drawable.ic_more, if (rtl) v.x + 24 * d else v.x + v.w - 24 * d, if (card && v.iw > v.w * .7f) v.ty + 18 * d else y + v.h / 2, 20 * d, K.DIM, ta)
        }
        if (moved) c.restore()
    }
    private val redraw: () -> Unit = { again() }
    private var asked = false
    /** News about a picture. In the wall its shape may be new, so the rows are filled again. */
    private fun again() { if (mode == WALL && !asked) { asked = true; postDelayed({ asked = false; if (mode == WALL && doing == Doing.NOTHING && fling.isFinished) { val a = first(scroll + above + 1f).coerceAtMost(max(0, items.size - 1)); val off = if (Y.isNotEmpty()) scroll - Y[a] else 0f; val was = W.copyOf(); place(); if (!was.contentEquals(W)) { scroll = (Y[a] + off).toInt().coerceIn(0, most()); invalidate() } } }, 260) }; invalidate() }
    private fun stampTime(c: Canvas, n: Node, x: Float, y: Float, w: Float, h: Float, a: Int) { val s = Lengths[n]?.let { clock(it) } ?: ""; tiny.color = -1; tiny.alpha = a; tiny.textAlign = Paint.Align.LEFT; val tw = if (s.isEmpty()) 0f else tiny.measureText(s) + 5 * d; val bh = 20 * d; val bx = x + 6 * d; val by = y + h - bh - 6 * d; p.style = Paint.Style.FILL; p.color = 0xB00E0F11.toInt(); p.alpha = a * 7 / 10; c.drawRoundRect(bx, by, bx + 22 * d + tw, by + bh, bh / 2, bh / 2, p); art.glyph(c, R.drawable.ic_playfull, bx + 11 * d, by + bh / 2, 11 * d, -1, a); if (s.isNotEmpty()) c.drawText(s, bx + 20 * d, by + bh / 2 + tiny.textSize * .35f, tiny); tiny.color = K.TEXT }
    /** What a pushed row uncovers. */
    private fun under(c: Canvas, v: Vis, y: Float) {
        val o = aside(push) ?: return; val k = min(1f, abs(push) / (width * .34f)); box.set(v.x + 2 * d, y + 1.5f * d, v.x + v.w - 2 * d, y + v.h - 1.5f * d); p.style = Paint.Style.FILL; p.color = mix(K.RAISED, K.MAIN, if (armed || k >= 1) 1f else k * .35f); c.drawRoundRect(box, 18 * d, 18 * d, p)
        val fg = if (armed || k >= 1) K.ON else K.TEXT; val x = if (push > 0) v.x + 32 * d else v.x + v.w - 32 * d; art.glyph(c, o.res, x, y + v.h / 2, (20 + 5 * k) * d, fg); mid.color = fg; mid.alpha = (255 * k).toInt(); mid.textAlign = if (push > 0) Paint.Align.LEFT else Paint.Align.RIGHT
        c.drawText(o.name, if (push > 0) x + 24 * d else x - 24 * d, y + v.h / 2 + mid.textSize * .35f, mid); mid.color = K.TEXT; mid.textAlign = Paint.Align.LEFT; mid.alpha = 255
    }
    private fun bar(c: Canvas) {
        if (!barOn || bar <= 0) return; val h = height - above - below - 60 * d; val y = above + 30 * d + h * scroll / most(); val w = (if (barHeld) 7 else 5) * d; val x = if (rtl) 4 * d else width - 4 * d - w; p.style = Paint.Style.FILL; p.color = fade(if (barHeld) K.MAIN else K.DIM, bar); c.drawRoundRect(x, y - 24 * d, x + w, y + 24 * d, w, w, p)
        if (barHeld) { val n = items.getOrNull(first(scroll + above + 4f).coerceAtMost(items.size - 1)); val s = when (n) { is Node -> if (heads.isNotEmpty()) (heads.lastOrNull { it <= first(scroll + above + 4f) }?.let { (items[it] as? Title)?.text } ?: "") else when (By.entries[Opt.by]) { By.DATE -> date(n.time); By.SIZE -> size(n.size); By.TYPE -> if (n.dir) t("فولدرات", "Folders") else n.ext.uppercase().ifEmpty { "?" }; else -> title(n).trimStart('.', '_', ' ').take(1).uppercase() }; is Title -> n.text; else -> return }
            name.color = K.ON; val tw = max(name.measureText(s), 18 * d) + 34 * d; val bx = if (rtl) 24 * d else width - 24 * d - tw; p.color = K.MAIN; c.drawRoundRect(bx, y - 24 * d, bx + tw, y + 24 * d, 24 * d, 24 * d, p); name.textAlign = Paint.Align.CENTER; name.alpha = 255; c.drawText(s, bx + tw / 2, y + name.textSize * .35f, name); name.textAlign = Paint.Align.LEFT; name.color = K.TEXT }
    }

    // For those who listen to the screen instead of looking at it
    private val say = object : AccessibilityNodeProvider() {
        override fun createAccessibilityNodeInfo(id: Int): AccessibilityNodeInfo? {
            @Suppress("DEPRECATION")
            if (id == HOST_VIEW_ID) { val i = AccessibilityNodeInfo.obtain(this@FilesView); onInitializeAccessibilityNodeInfo(i); i.className = "android.widget.ListView"; i.isScrollable = most() > 0; if (canScrollVertically(1)) i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD); if (canScrollVertically(-1)) i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD); var k = first(scroll.toFloat()); while (k < items.size && Y[k] < scroll + height) { i.addChild(this@FilesView, k); k++ }; return i }
            if (id !in items.indices || id >= Y.size) return null; val x = items[id]; val v = vis(id); @Suppress("DEPRECATION") val i = AccessibilityNodeInfo.obtain(this@FilesView, id); i.setParent(this@FilesView); i.packageName = context.packageName; i.className = "android.widget.TextView"; i.text = if (x is Node) title(x) else (x as Title).text; if (x is Node) i.contentDescription = title(x) + (if (x.dir) t("، فولدر، ", ", folder, ") else "، ") + line(skin(x), x); if (x is Title && Build28) i.isHeading = true
            val l = IntArray(2); getLocationOnScreen(l); val r = Rect(v.x.toInt(), (v.y - scroll).toInt(), (v.x + v.w).toInt(), (v.y - scroll + v.h).toInt()); if (!r.intersect(0, 0, width, height)) r.setEmpty(); @Suppress("DEPRECATION") i.setBoundsInParent(r); r.offset(l[0], l[1]); i.setBoundsInScreen(r); i.isVisibleToUser = !r.isEmpty; i.isEnabled = true; i.isFocusable = true; i.isAccessibilityFocused = heard == id
            i.addAction(if (heard == id) AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS else AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
            if (x is Node) { i.isClickable = true; i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK); if (picking) { i.isLongClickable = true; i.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, t("حدّد", "Select"))) }; i.isSelected = x.key in picked }
            else if ((x as Title).folds) { i.isClickable = true; i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK) }
            return i
        }
        override fun performAction(id: Int, act: Int, b: Bundle?): Boolean {
            if (id == HOST_VIEW_ID) return when (act) { AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { scroll = min(most(), scroll + height * 3 / 4); invalidate(); true }; AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { scroll = max(0, scroll - height * 3 / 4); invalidate(); true }; else -> performAccessibilityAction(act, b) }
            val n = items.getOrNull(id) as? Node; val h = items.getOrNull(id) as? Title
            return when (act) { AccessibilityNodeInfo.ACTION_CLICK -> { if (h != null) { owner?.title(h); return true }; if (n == null) return false; if (choosing) pick(n) else owner?.open(n, rect(n) ?: RectF()); true }; AccessibilityNodeInfo.ACTION_LONG_CLICK -> { if (n == null || !picking) return false; pick(n); true }
                AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> { heard = id; tell(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED); invalidate(); true }; AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> { heard = -1; tell(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED); true }; else -> false }
        }
    }
    private val Build28 get() = android.os.Build.VERSION.SDK_INT >= 28
    private var heard = -1; private var under = -1
    private fun tell(id: Int, type: Int) { @Suppress("DEPRECATION") val e = AccessibilityEvent.obtain(type); e.packageName = context.packageName; e.className = "android.widget.TextView"; e.setSource(this, id); parent?.requestSendAccessibilityEvent(this, e) }
    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider = say
    override fun dispatchHoverEvent(e: MotionEvent): Boolean { val i = if (e.actionMasked == MotionEvent.ACTION_HOVER_EXIT) -1 else hit(e.x, e.y); if (i != under) { if (i >= 0) tell(i, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER); if (under >= 0) tell(under, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT); under = i }; return true }
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES; isFocusable = true }
}
