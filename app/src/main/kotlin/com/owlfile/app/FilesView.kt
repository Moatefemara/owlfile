package com.owlfile.app

import android.content.Context
import android.graphics.*
import android.os.Bundle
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

/**
 * The list of files. One view draws all of it, so ten thousand files scroll like ten, and every change is a movement:
 * rows grow into squares under two fingers, new files rise in, and what leaves makes room.
 */
class FilesView(ctx: Context) : View(ctx) {
    interface Owner {
        fun open(n: Node, at: RectF)
        fun picked() {}
        fun menu(n: Node, at: RectF) {}
        /** A row was pushed aside: to the bin, or onto the shelf. */
        fun pushed(n: Node, shelf: Boolean) {}
        fun modeChanged(m: Int) {}
        fun refresh() {}
        fun lift(l: List<Node>, x: Float, y: Float): Carry? = null
        fun line(n: Node): String? = null
        fun scrolled(y: Int) {}
    }
    /** What is being carried under the finger, for whoever draws it. */
    interface Carry { fun move(x: Float, y: Float); fun drop(x: Float, y: Float); fun cancel() }

    var owner: Owner? = null; var picking = true; var swipes = true; var pulls = true; var alwaysPick = false
    var items: List<Any> = emptyList(); private set
    var mode = Opt.mode; private set
    val picked = LinkedHashMap<String, Node>(); val choosing get() = alwaysPick || picked.isNotEmpty()
    var above = 0; set(v) { field = v; place(); invalidate() }
    var below = 0; set(v) { field = v; place(); invalidate() }

    private val d = resources.displayMetrics.density; private val art = Art(ctx); private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val box = RectF()
    private fun ink(size: Float, w: Int, c: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx().sp(size); typeface = ctx().face(w); color = c }
    private fun ctx() = context
    private val name = ink(15.5f, 500, K.TEXT); private val small = ink(12.5f, 400, K.SOFT); private val tiny = ink(11.5f, 500, K.TEXT); private val mid = ink(12.5f, 500, K.TEXT); private val head = ink(13.5f, 600, K.SOFT)
    private val rtl get() = layoutDirection == LAYOUT_DIRECTION_RTL

    // Where everything stands
    private var top = IntArray(0); private var colOf = IntArray(0); private var cols = 1; private var cw = 0f; private var ch = 0f; private var tall = 0; private val side get() = (if (mode < 2) 6 else 10) * d
    private class Vis { var x = 0f; var y = 0f; var w = 0f; var h = 0f; var ix = 0f; var iy = 0f; var s = 0f; var tx = 0f; var ty = 0f; var tw = 0f; var a = 1f; var grid = false }
    private val grid get() = mode >= 2
    private fun columns(m: Int, w: Int): Int = when (m) { 0, 1 -> if (w > 760 * d) 2 else 1; 2 -> max(4, (w / (86 * d)).toInt()); 3 -> max(3, (w / (118 * d)).toInt()); else -> max(2, (w / (172 * d)).toInt()) }
    private fun place() {
        if (width == 0) return; cols = columns(mode, width); val w = width - side * 2; cw = w / cols
        val line = small.fontSpacing; ch = when (mode) { 0 -> max(48 * d, name.fontSpacing + line + 8 * d); 1 -> max(68 * d, name.fontSpacing + line + 22 * d); 2 -> cw - 14 * d + tiny.fontSpacing * 2 + 14 * d; 3 -> cw - 16 * d + mid.fontSpacing * 2 + 18 * d; else -> cw - 16 * d + mid.fontSpacing + line + 22 * d }
        top = IntArray(items.size); colOf = IntArray(items.size); var y = above.toFloat(); var c = 0; val hh = 44 * d
        for (i in items.indices) { if (items[i] is String) { if (c > 0) { y += ch; c = 0 }; top[i] = y.toInt(); colOf[i] = -1; y += hh } else { top[i] = y.toInt(); colOf[i] = c; c++; if (c == cols) { c = 0; y += ch } } }
        if (c > 0) y += ch; tall = (y + below + 10 * d).toInt()
    }
    private fun vis(i: Int, v: Vis = Vis()): Vis {
        val k = colOf[i]; v.y = top[i].toFloat(); v.a = 1f; v.grid = grid
        if (k < 0) { v.x = side; v.w = width - side * 2; v.h = 44 * d; return v }
        v.w = cw; v.h = ch; v.x = side + (if (rtl) cols - 1 - k else k) * cw
        if (!grid) { v.s = (if (mode == 0) 34 else 46) * d; val pad = 12 * d; v.ix = if (rtl) v.x + v.w - pad - v.s else v.x + pad; v.iy = v.y + (v.h - v.s) / 2; val gap = 14 * d; val end = 44 * d; v.tw = v.w - pad - v.s - gap - end; v.tx = if (rtl) v.x + end else v.x + pad + v.s + gap; v.ty = v.y + (v.h - name.fontSpacing - small.fontSpacing) / 2 }
        else { val pad = (if (mode == 2) 7 else 8) * d; v.s = v.w - pad * 2; v.ix = v.x + pad; v.iy = v.y + pad * .7f; v.tx = v.x + pad * .5f; v.tw = v.w - pad; v.ty = v.iy + v.s + 5 * d }
        return v
    }
    private fun first(y: Float): Int { var a = 0; var b = items.size; while (a < b) { val m = (a + b) / 2; if (top[m] + (if (colOf[m] < 0) 44 * d else ch) < y) a = m + 1 else b = m }; return a }
    private fun hit(x: Float, y: Float): Int { val cy = y + scroll; if (items.isEmpty()) return -1; var i = first(cy); while (i < items.size && top[i] <= cy) { val v = vis(i, tmp); if (x >= v.x && x < v.x + v.w && cy >= v.y && cy < v.y + v.h) return i; i++ }; return -1 }
    private val tmp = Vis()

    // Changes that are seen as movements
    private var old = HashMap<String, Pair<Node, Vis>>(); private var ghosts: List<Pair<Node, Vis>> = emptyList(); private var go = 1f; private var going: android.animation.ValueAnimator? = null; private var rise = false
    private fun remember() { old = HashMap(); if (width > 0 && height > 0) each { i, n -> val v = vis(i); v.y -= scroll; v.ix = v.ix; v.iy -= scroll; v.ty -= scroll; old[n.key] = n to v } }
    private inline fun each(f: (Int, Node) -> Unit) { var i = first(scroll.toFloat()); while (i < items.size && top[i] < scroll + height) { (items[i] as? Node)?.let { f(i, it) }; i++ } }
    private fun play(ms: Long) { going?.cancel(); if (Ease.still || !isShown) { go = 1f; old.clear(); invalidate(); return }; go = 0f; going = Ease.run(ms, end = { old.clear(); going = null }) { go = it; invalidate() } }
    /** New contents. [fresh] is another folder, otherwise the same one after a change. */
    private val readers = context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
    private val hear = Runnable { if (isAttachedToWindow) parent?.notifySubtreeAccessibilityStateChanged(this, this, AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE) }
    /** A screen reader keeps what it was told, so it has to hear that other rows are here now. */
    private fun heard() { if (readers?.isEnabled != true) return; removeCallbacks(hear); postDelayed(hear, 150) }
    private var first = false; private var full = false; private var lacks = 0
    fun show(l: List<Any>, fresh: Boolean, at: Int = 0) { heard()
        if (!fresh) remember() else { old.clear(); fling.abortAnimation(); scroll = 0 }
        if (!fresh && old.isNotEmpty()) { val k = HashSet<String>(l.size * 2); for (x in l) if (x is Node) k.add(x.key); ghosts = old.filterKeys { it !in k }.values.toList() } else ghosts = emptyList()
        if (fresh && l.isNotEmpty()) { first = true; full = true }; if (l.isNotEmpty()) Pace.mark("show ${l.size}"); said.clear(); items = l; place(); if (fresh) { scroll = at.coerceIn(0, most()); picked.clear(); swiped = null } else { scroll = scroll.coerceIn(0, most()); if (picked.isNotEmpty()) { val m = HashMap<String, Node>(); for (x in l) if (x is Node) m[x.key] = x; val was = picked.size; val keep = picked.keys.filter { it in m }; val now = keep.map { it to m[it]!! }; picked.clear(); picked.putAll(now); if (picked.size != was) owner?.picked() } }
        rise = fresh; play(if (fresh) 340 else 300); sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED); owner?.scrolled(scroll)
    }
    fun mode(m: Int) { val n = m.coerceIn(0, 4); if (n == mode) return; if (leaning) { leaning = false; dropPush() }; ghosts = emptyList(); val keep = first(scroll + above + 1f).coerceAtMost(max(0, items.size - 1)); remember(); mode = n; rise = false; place(); if (items.isNotEmpty()) scroll = (top[keep] - above).coerceIn(0, most()); if (scroll < above) scroll = if (keep == 0) 0 else scroll; play(320); buzz(); owner?.modeChanged(n) }
    fun reveal(key: String, light: Boolean = true) { val i = items.indexOfFirst { it is Node && it.key == key }; if (i < 0) return; val y = top[i]; if (y < scroll + above || y + ch > scroll + height - below) scroll = (y - height / 3).coerceIn(0, most()); if (light) { flashKey = key; Ease.run(1500, 1f, 0f, Ease.both, { flashKey = null }) { v -> flash = v; invalidate() } } }
    private var flashKey: String? = null; private var flash = 0f
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { names.evictAll(); place(); scroll = scroll.coerceIn(0, most()) }
    /** The place on the screen of one file, for what flies out of it. */
    fun rect(n: Node): RectF? { val i = items.indexOf(n); if (i < 0) return null; val v = vis(i); return RectF(v.ix, v.iy - scroll, v.ix + v.s, v.iy - scroll + v.s) }

    // Scrolling
    var scroll = 0; private set(v) { if (v != field) { field = v; owner?.scrolled(v); wakeBar(); heard() } }
    private fun most() = max(0, tall - height); private val fling = OverScroller(ctx); private var pull = 0f; private var stretch = 0f
    override fun computeScroll() { if (fling.computeScrollOffset()) { scroll = fling.currY.coerceIn(0, most()); postInvalidateOnAnimation() } }
    override fun canScrollVertically(dir: Int) = if (dir < 0) scroll > 0 else scroll < most()
    override fun computeVerticalScrollOffset() = scroll; override fun computeVerticalScrollRange() = tall; override fun computeVerticalScrollExtent() = height
    fun top() { if (scroll > 0) { fling.startScroll(0, scroll, 0, -scroll, if (Ease.still) 0 else 420); invalidate() } }
    private var barAt = 0L; private var bar = 0f; private var barHeld = false; private val barOn get() = most() > height * 1.5f
    private fun wakeBar() { barAt = android.os.SystemClock.uptimeMillis(); if (bar < 1f) bar = 1f; postDelayed(dimBar, 1300) }
    private val dimBar = object : Runnable { override fun run() { if (barHeld) return; val t = android.os.SystemClock.uptimeMillis() - barAt; if (t < 1200) { removeCallbacks(this); postDelayed(this, 1250 - t) } else { bar = (bar - .12f).coerceAtLeast(0f); invalidate(); if (bar > 0) postOnAnimation(this) } } }

    // Picking
    fun pick(n: Node, on: Boolean = n.key !in picked) { if (on) picked[n.key] = n else picked.remove(n.key); owner?.picked(); invalidate(); sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) }
    fun pickAll() { val l = items.filterIsInstance<Node>(); if (picked.size == l.size) picked.clear() else l.forEach { picked[it.key] = it }; owner?.picked(); invalidate() }
    fun flip() { val l = items.filterIsInstance<Node>().filter { it.key !in picked }; picked.clear(); l.forEach { picked[it.key] = it }; owner?.picked(); invalidate() }
    fun clear() { if (picked.isEmpty()) return; picked.clear(); owner?.picked(); invalidate() }

    // Fingers
    private enum class Doing { NOTHING, WAIT, SCROLL, SWIPE, RANGE, CARRY, PINCH, BAR, PULL }
    private var doing = Doing.NOTHING; private var x0 = 0f; private var y0 = 0f; private var lx = 0f; private var ly = 0f; private var at = -1; private var press = 0f; private var speed: VelocityTracker? = null
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop; private var carry: Carry? = null; private var anchor = -1; private var base: Map<String, Node> = emptyMap(); private var rawY = 0f; private var rawX = 0f
    private var swiped: String? = null; private var push = 0f; private var armed = false
    /** The folder under what is being carried. Its eye opens. */
    var hover: String? = null; set(v) { if (v != field) { field = v; Ease.run(200) { open = it; invalidate() } } }
    private var open = 0f
    private val hold = Runnable { if (doing == Doing.WAIT && at >= 0) (items[at] as? Node)?.let { held(it) } }
    private val squeeze = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() { var k = 1f; override fun onScaleBegin(g: ScaleGestureDetector): Boolean { k = 1f; return true }; override fun onScale(g: ScaleGestureDetector): Boolean { k *= g.scaleFactor; if (k > 1.28f) { mode(mode + 1); k = 1f } else if (k < .78f) { mode(mode - 1); k = 1f }; return true } }).apply { isQuickScaleEnabled = false }

    private fun held(n: Node) {
        if (!picking) return; buzz(true); parent?.requestDisallowInterceptTouchEvent(true)
        if (n.key in picked && picked.isNotEmpty()) { carry = owner?.lift(picked.values.toList(), rawX, rawY); if (carry != null) { doing = Doing.CARRY; press = 0f; invalidate(); return } }
        base = LinkedHashMap(picked); anchor = at; doing = Doing.RANGE; pick(n, true)
    }
    private fun range(i: Int) { val a = min(anchor, i); val b = max(anchor, i); val was = picked.size; picked.clear(); picked.putAll(base); for (k in a..b) (items[k] as? Node)?.let { picked[it.key] = it }; if (picked.size != was) { buzz(); owner?.picked() }; invalidate() }
    /** Near an edge the list moves by itself while something is held. */
    private val drift = object : Runnable { override fun run() { if (doing != Doing.RANGE && doing != Doing.CARRY && far == 0f) return; val e = 76 * d; val v = if (ly < above + e) -(above + e - ly) / e else if (ly > height - below - e) (ly - height + below + e) / e else 0f; if (v != 0f && (doing == Doing.RANGE || doing == Doing.CARRY || far != 0f)) { scroll = (scroll + v.coerceIn(-1.4f, 1.4f) * 15 * d).toInt().coerceIn(0, most()); if (doing == Doing.RANGE) hit(lx, ly).let { if (it >= 0) range(it) }; invalidate() }; postOnAnimation(this) } }
    /** For something carried in from elsewhere: moves the list when it is near an edge. */
    var far = 0f; set(v) { if (v != 0f && field == 0f) { field = v; postOnAnimation(drift) } else field = v; if (v != 0f) { ly = v } }
    fun at(x: Float, y: Float): Node? = hit(x, y).let { if (it < 0) null else items[it] as? Node }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        rawX = e.rawX; rawY = e.rawY; if (picking && doing != Doing.CARRY && doing != Doing.RANGE && doing != Doing.SWIPE && doing != Doing.BAR) squeeze.onTouchEvent(e)
        if (e.actionMasked == MotionEvent.ACTION_DOWN) speed = VelocityTracker.obtain(); speed?.addMovement(e)
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { if (leaning) { leaning = false; dropPush() };
                x0 = x; y0 = y; lx = x; ly = y; val moving = !fling.isFinished; fling.abortAnimation(); at = if (moving) -1 else hit(x, y); doing = Doing.WAIT
                val edge = if (rtl) x < 26 * d else x > width - 26 * d
                if (edge && barOn && bar > 0) { doing = Doing.BAR; barHeld = true; slide(y); parent?.requestDisallowInterceptTouchEvent(true); return true }
                if (at >= 0 && items[at] is Node) { removeCallbacks(hold); postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong().coerceIn(280, 600)); Ease.run(130) { if (doing == Doing.WAIT) { press = it; invalidate() } } }
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (doing == Doing.WAIT || doing == Doing.SCROLL) { doing = Doing.PINCH; removeCallbacks(hold); press = 0f; parent?.requestDisallowInterceptTouchEvent(true); invalidate() }
            MotionEvent.ACTION_MOVE -> {
                val dx = x - x0; val dy = y - y0
                if (doing == Doing.WAIT) {
                    if (abs(dy) > slop && abs(dy) > abs(dx)) { removeCallbacks(hold); press = 0f; ly = y; doing = if (dy > 0 && scroll == 0 && pulls) Doing.PULL else Doing.SCROLL; parent?.requestDisallowInterceptTouchEvent(true) }
                    else if (abs(dx) > slop && abs(dx) > abs(dy) * 1.3f) { removeCallbacks(hold); press = 0f; val n = if (at >= 0) items[at] as? Node else null; if (n != null && swipes && Opt.swipe && !grid && !choosing) { doing = Doing.SWIPE; swiped = n.key; armed = false; parent?.requestDisallowInterceptTouchEvent(true) } else doing = Doing.NOTHING; invalidate() }
                }
                when (doing) {
                    Doing.SCROLL -> { val s = scroll - (y - ly); if (s < 0 || s > most()) stretch += -(y - ly) * .0f; scroll = s.toInt().coerceIn(0, most()); ly = y; invalidate() }
                    Doing.PULL -> { pull = max(0f, (y - y0 - slop) * .48f); if (pull <= 0f && dy < 0) { doing = Doing.SCROLL; ly = y }; val on = pull > 66 * d; if (on != armed) { armed = on; buzz() }; invalidate() }
                    Doing.SWIPE -> { push = dx; val on = abs(dx) > width * .34f; if (on != armed) { armed = on; buzz(on) }; invalidate() }
                    Doing.RANGE -> { lx = x; ly = y; val i = hit(x, y); if (abs(dx) > slop || abs(dy) > slop) { if (i >= 0) range(i); removeCallbacks(drift); postOnAnimation(drift) } }
                    Doing.CARRY -> { lx = x; ly = y; carry?.move(e.rawX, e.rawY) }
                    Doing.BAR -> slide(y)
                    else -> {}
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(hold); val i = at; val n = if (i >= 0 && i < items.size) items[i] as? Node else null; val was = doing; doing = Doing.NOTHING; barHeld = false; removeCallbacks(drift)
                when (was) {
                    Doing.WAIT -> if (n != null) { val v = vis(i, tmp); val r = RectF(v.ix, v.iy - scroll, v.ix + v.s, v.iy - scroll + v.s); val dots = !grid && !choosing && picking && (if (rtl) x < v.x + 48 * d else x > v.x + v.w - 48 * d)
                        press = 1f; playSoundEffect(SoundEffectConstants.CLICK); if (choosing) pick(n) else if (dots) owner?.menu(n, r) else owner?.open(n, r) }
                    Doing.SCROLL -> { speed?.computeCurrentVelocity(1000, ViewConfiguration.get(context).scaledMaximumFlingVelocity.toFloat()); val v = -(speed?.yVelocity ?: 0f); if (abs(v) > 120 * d) { fling.fling(0, scroll, 0, v.toInt(), 0, 0, 0, most()); postInvalidateOnAnimation() } }
                    Doing.PULL -> { if (armed) owner?.refresh(); armed = false; val f = pull; Ease.run(260, f, 0f) { pull = it; invalidate() } }
                    Doing.SWIPE -> { val yes = armed; val k = swiped; val dir = push > 0; val f = push; if (yes && n != null) Ease.run(170, f, if (dir) width.toFloat() else -width.toFloat(), Ease.both, { owner?.pushed(n, dir == rtl.not()); postDelayed({ if (swiped == k) { swiped = null; push = 0f; invalidate() } }, 450) }) { push = it; invalidate() } else Ease.run(260, f, 0f, Ease.spring, { swiped = null }) { push = it; invalidate() }; armed = false }
                    Doing.CARRY -> { carry?.drop(e.rawX, e.rawY); carry = null }
                    else -> {}
                }
                if (press > 0) Ease.run(240, press, 0f, Ease.both) { if (doing == Doing.NOTHING) { press = it; invalidate() } }; speed?.recycle(); speed = null; wakeBar()
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(hold); removeCallbacks(drift); if (doing == Doing.CARRY) carry?.cancel(); carry = null; if (doing == Doing.SWIPE) { swiped = null; push = 0f }; if (doing == Doing.PULL) pull = 0f; doing = Doing.NOTHING; barHeld = false; press = 0f; speed?.recycle(); speed = null; invalidate() }
        }
        return true
    }
    private fun slide(y: Float) { val h = height - above - below - 60 * d; scroll = (((y - above - 30 * d) / h).coerceIn(0f, 1f) * most()).toInt(); invalidate() }
    /** Leans the first row each way once, so the push is there to be found. */
    private var leaning = false
    fun lean() {
        val n = items.firstOrNull { it is Node } as? Node ?: return; if (grid || choosing || !swipes || !Opt.swipe || Ease.still || doing != Doing.NOTHING) return; val far = width * .3f; swiped = n.key; armed = false; leaning = true
        Ease.run(2600, end = { if (leaning) { leaning = false; dropPush() } }) { if (leaning) { push = far * kotlin.math.sin(it * Math.PI * 2).toFloat() * (if (rtl) -1 else 1); invalidate() } }
    }
    fun dropPush() { swiped = null; push = 0f; invalidate() }

    // Drawing
    private val names = LruCache<String, StaticLayout>(700)
    private fun words(n: Node, s: String, pt: TextPaint, w: Int, lines: Int): StaticLayout = "${n.key}|$s|$w|${pt.textSize}|$lines".let { k -> names[k] ?: run {
        val x: CharSequence = if (lines == 1) TextUtils.ellipsize(s, pt, w.toFloat(), if (n.dir) TextUtils.TruncateAt.END else TextUtils.TruncateAt.MIDDLE) else s
        StaticLayout.Builder.obtain(x, 0, x.length, pt, max(1, w)).setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).setAlignment(if (lines > 1 || grid) Layout.Alignment.ALIGN_CENTER else if (rtl == rtlText(x)) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE).setTextDirection(android.text.TextDirectionHeuristics.FIRSTSTRONG_LTR).setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE).build().also { names.put(k, it) } } }
    private fun rtlText(s: CharSequence) = android.text.TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(s, 0, s.length)
    private val said = HashMap<Node, Pair<Int?, String>>()
    private fun line(n: Node): String = owner?.line(n) ?: (if (n.dir) Counts.get(n) { invalidate() } else null).let { c -> said[n]?.takeIf { it.first == c }?.second ?: run {
        if (said.size > 900) said.clear(); listOf(if (!n.dir) size(n.size) else if (c == null) "" else if (c == 0) t("فاضي", "Empty") else things(c.toLong()), date(n.time)).filter { it.isNotEmpty() }.joinToString("  ·  ").also { said[n] = c to it } } }
    private fun title(n: Node) = if (n.dir) Places.known(n.loc) ?: n.name else n.name

    override fun onDraw(c: Canvas) {
        lacks = 0; c.save(); if (pull > 0) { val f = min(1f, pull / (66 * d)); art.folder(c, width / 2f - 21 * d, above + pull / 2 - 20 * d, 42 * d, f, 0, (255 * f).toInt()); c.translate(0f, pull) }
        val a = scroll.toFloat(); var i = first(a)
        if (go < 1) for (o in ghosts) { val v = o.second; draw(c, o.first, v, (1 - go * 1.6f).coerceIn(0f, 1f), -1, v.y, .9f + .1f * (1 - go)) }
        var row = 0
        while (i < items.size && top[i] < a + height) {
            val it = items[i]; val v = vis(i, tmp)
            if (it is String) { val y = v.y - scroll + v.h - 13 * d; head.textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT; head.color = K.SOFT; c.drawText(it, if (rtl) v.x + v.w - 14 * d else v.x + 14 * d, y, head) }
            else if (it is Node) {
                v.y -= scroll; v.iy -= scroll; v.ty -= scroll; var al = 1f
                if (go < 1) { val o = old[it.key]?.second
                    if (o != null) { if (o.grid == v.grid) { v.tx = lerp(o.tx, v.tx, go); v.ty = lerp(o.ty, v.ty, go) } else { al = if (go < .35f) 1 - go / .35f else (go - .35f) / .65f; if (go < .35f) { v.tx = o.tx; v.ty = o.ty } }; v.ix = lerp(o.ix, v.ix, go); v.iy = lerp(o.iy, v.iy, go); v.s = lerp(o.s, v.s, go); v.y = lerp(o.y, v.y, go); v.x = lerp(o.x, v.x, go); draw(c, it, v, 1f, i, v.y, 1f, al) }
                    else if (rise) { val g = ((go * 1.5f) - min(row, 12) * .04f).coerceIn(0f, 1f); val e = Ease.out.getInterpolation(g); val dy = (1 - e) * 26 * d; v.y += dy; v.iy += dy; v.ty += dy; draw(c, it, v, e, i, v.y, .94f + .06f * e) }
                    else draw(c, it, v, go, i, v.y, .86f + .14f * go) }
                else draw(c, it, v, 1f, i, v.y, 1f)
                if (!grid || colOf[i] == cols - 1) row++
            }
            i++
        }
        c.restore(); bar(c); if (first && items.isNotEmpty()) { first = false; Pace.mark("drawn") }; if (full && lacks == 0 && go >= 1f && items.isNotEmpty()) { full = false; Pace.mark("filled") }
    }

    private fun draw(c: Canvas, n: Node, v: Vis, alpha: Float, i: Int, y: Float, grow: Float, words: Float = 1f) {
        if (alpha <= 0f) return; val on = n.key in picked; val a = (alpha * 255).toInt(); var dx = 0f
        if (swiped == n.key && push != 0f) { dx = push; under(c, v, y) }
        c.save(); if (dx != 0f) c.translate(dx, 0f); if (grow != 1f) c.scale(grow, grow, v.x + v.w / 2, y + v.h / 2)
        val pr = if (i == at && i >= 0) press else 0f; val hot = hover == n.key; val fl = if (flashKey == n.key) flash else 0f
        if (on || pr > 0 || hot || fl > 0 || dx != 0f) { val q = 4 * d; box.set(v.x + (if (grid) 2 * d else 2 * d), y + 1.5f * d, v.x + v.w - 2 * d, y + v.h - 1.5f * d); p.style = Paint.Style.FILL; p.color = if (dx != 0f) K.BG else if (on) K.PICK else fade(K.PICK, max(pr * .8f, max(fl, if (hot) open else 0f))); p.alpha = (Color.alpha(p.color) * alpha).toInt(); val r = (if (grid) 16 else 18) * d; c.drawRoundRect(box, r, r, p)
            if (hot) { p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = fade(K.MAIN, open * alpha); c.drawRoundRect(box, r, r, p) } }
        val s = v.s * (if (on && grid) .86f else 1 - pr * .05f); val ix = v.ix + (v.s - s) / 2; val iy = v.iy + (v.s - s) / 2
        val th = Thumbs.get(n, v.s.toInt()) { invalidate() }; if (Pace.on && full && th == null && Thumbs.able(n)) lacks++; val still = go >= 1f && pr == 0f && !hot && !(on && grid)
        if (grid && mode >= 3 && n.dir) { val k = s * .8f; art.node(c, n, ix + (s - k) / 2, iy + (s - k) / 2, k, if (hot) open else pr * .55f, a, still = still) } else if (grid && !n.dir && th == null) { val k = s * .78f; art.node(c, n, ix + (s - k) / 2, iy + (s - k) / 2, k, 0f, a, still = still) } else art.node(c, n, ix, iy, s, if (hot) open else pr * .55f, a, th, still = still)
        if (on || alwaysPick) { val r = 10.5f * d; val bx = if (rtl) ix + s - r * .55f else ix + r * .55f; val by = iy + s - r * .55f; val ex = if (grid) (if (rtl) ix + s - r * 1.2f else ix + r * 1.2f) else bx; val ey = if (grid) iy + r * 1.2f else by; p.style = Paint.Style.FILL; p.color = fade(K.BG, alpha); c.drawCircle(ex, ey, r + 2 * d, p); if (on) { p.color = fade(K.MAIN, alpha); c.drawCircle(ex, ey, r, p); art.glyph(c, R.drawable.ic_check, ex, ey, r * 1.5f, K.ON, a) } else { p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * d; p.color = fade(K.DIM, alpha); c.drawCircle(ex, ey, r - d, p) } }
        val ta = (a * words).toInt(); val ww = v.tw.toInt()
        if (ta > 0) {
            if (!v.grid || (go < .35f && !grid)) { name.alpha = ta; small.alpha = ta; val l1 = words(n, title(n), name, ww, 1); val l2 = words(n, line(n), small, ww, 1); c.save(); c.translate(v.tx, v.ty); l1.draw(c); c.translate(0f, l1.height + 2 * d); l2.draw(c); c.restore() }
            else { val pt = if (mode == 2) tiny else mid; pt.alpha = ta; val l = words(n, title(n), pt, ww, if (mode == 4) 1 else 2); c.save(); c.translate(v.tx, v.ty); l.draw(c); if (mode == 4) { small.alpha = ta; c.translate(0f, l.height + 2 * d); words(n, line(n).substringBefore("  ·  "), small, ww, 1).draw(c) }; c.restore() }
            if (!grid && picking && !choosing) art.glyph(c, R.drawable.ic_more, if (rtl) v.x + 24 * d else v.x + v.w - 24 * d, y + v.h / 2, 20 * d, K.DIM, ta)
        }
        c.restore()
    }
    /** What a pushed row uncovers: the shelf on one side, the bin on the other. */
    private fun under(c: Canvas, v: Vis, y: Float) {
        val shelf = (push > 0) != rtl; val k = min(1f, abs(push) / (width * .34f)); box.set(v.x + 2 * d, y + 1.5f * d, v.x + v.w - 2 * d, y + v.h - 1.5f * d); p.style = Paint.Style.FILL; p.color = mix(K.RAISED, K.MAIN, if (armed || k >= 1) 1f else k * .35f); c.drawRoundRect(box, 18 * d, 18 * d, p)
        val fg = if (armed || k >= 1) K.ON else K.TEXT; val x = if (push > 0) v.x + 32 * d else v.x + v.w - 32 * d; art.glyph(c, if (shelf) R.drawable.ic_shelf else R.drawable.ic_bin, x, y + v.h / 2, (20 + 5 * k) * d, fg); mid.color = fg; mid.alpha = (255 * k).toInt(); mid.textAlign = if (push > 0) Paint.Align.LEFT else Paint.Align.RIGHT
        c.drawText(if (shelf) t("على الرف", "To the shelf") else t("للسلة", "To the bin"), if (push > 0) x + 24 * d else x - 24 * d, y + v.h / 2 + mid.textSize * .35f, mid); mid.color = K.TEXT; mid.textAlign = Paint.Align.LEFT
    }
    private fun bar(c: Canvas) {
        if (!barOn || bar <= 0) return; val h = height - above - below - 60 * d; val y = above + 30 * d + h * scroll / most(); val w = (if (barHeld) 7 else 5) * d; val x = if (rtl) 4 * d else width - 4 * d - w; p.style = Paint.Style.FILL; p.color = fade(if (barHeld) K.MAIN else K.DIM, bar); c.drawRoundRect(x, y - 24 * d, x + w, y + 24 * d, w, w, p)
        if (barHeld) { val n = items.getOrNull(first(scroll + above + 4f).coerceAtMost(items.size - 1)); val s = when (n) { is Node -> when (By.entries[Opt.by]) { By.DATE -> date(n.time); By.SIZE -> size(n.size); By.TYPE -> if (n.dir) t("فولدرات", "Folders") else n.ext.uppercase().ifEmpty { "?" }; else -> title(n).trimStart('.', '_', ' ').take(1).uppercase() }; is String -> n; else -> return }
            name.color = K.ON; val tw = max(name.measureText(s), 18 * d) + 34 * d; val bx = if (rtl) 24 * d else width - 24 * d - tw; p.color = K.MAIN; c.drawRoundRect(bx, y - 24 * d, bx + tw, y + 24 * d, 24 * d, 24 * d, p); name.textAlign = Paint.Align.CENTER; name.alpha = 255; c.drawText(s, bx + tw / 2, y + name.textSize * .35f, name); name.textAlign = Paint.Align.LEFT; name.color = K.TEXT }
    }

    // For those who listen to the screen instead of looking at it
    private val say = object : AccessibilityNodeProvider() {
        override fun createAccessibilityNodeInfo(id: Int): AccessibilityNodeInfo? {
            @Suppress("DEPRECATION")
            if (id == HOST_VIEW_ID) { val i = AccessibilityNodeInfo.obtain(this@FilesView); onInitializeAccessibilityNodeInfo(i); i.className = "android.widget.ListView"; i.isScrollable = most() > 0; if (canScrollVertically(1)) i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD); if (canScrollVertically(-1)) i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD); var k = first(scroll.toFloat()); while (k < items.size && top[k] < scroll + height) { i.addChild(this@FilesView, k); k++ }; return i }
            if (id !in items.indices || id >= top.size) return null; val x = items[id]; val v = vis(id); @Suppress("DEPRECATION") val i = AccessibilityNodeInfo.obtain(this@FilesView, id); i.setParent(this@FilesView); i.packageName = context.packageName; i.className = "android.widget.TextView"; i.text = if (x is Node) title(x) else x as String; if (x is Node) i.contentDescription = title(x) + (if (x.dir) t("، فولدر، ", ", folder, ") else "، ") + line(x)
            val l = IntArray(2); getLocationOnScreen(l); val r = Rect(v.x.toInt(), (v.y - scroll).toInt(), (v.x + v.w).toInt(), (v.y - scroll + v.h).toInt()); if (!r.intersect(0, 0, width, height)) r.setEmpty(); @Suppress("DEPRECATION") i.setBoundsInParent(r); r.offset(l[0], l[1]); i.setBoundsInScreen(r); i.isVisibleToUser = !r.isEmpty; i.isEnabled = true; i.isFocusable = true; i.isAccessibilityFocused = heard == id
            i.addAction(if (heard == id) AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS else AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
            if (x is Node) { i.isClickable = true; i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK); if (picking) { i.isLongClickable = true; i.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, t("حدّد", "Select"))) }; i.isSelected = x.key in picked }
            return i
        }
        override fun performAction(id: Int, act: Int, b: Bundle?): Boolean {
            if (id == HOST_VIEW_ID) return when (act) { AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { scroll = min(most(), scroll + height * 3 / 4); invalidate(); true }; AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { scroll = max(0, scroll - height * 3 / 4); invalidate(); true }; else -> performAccessibilityAction(act, b) }
            val n = items.getOrNull(id) as? Node
            return when (act) { AccessibilityNodeInfo.ACTION_CLICK -> { if (n == null) return false; if (choosing) pick(n) else owner?.open(n, rect(n) ?: RectF()); true }; AccessibilityNodeInfo.ACTION_LONG_CLICK -> { if (n == null || !picking) return false; pick(n); true }
                AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> { heard = id; tell(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED); invalidate(); true }; AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> { heard = -1; tell(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED); true }; else -> false }
        }
    }
    private var heard = -1; private var under = -1
    private fun tell(id: Int, type: Int) { @Suppress("DEPRECATION") val e = AccessibilityEvent.obtain(type); e.packageName = context.packageName; e.className = "android.widget.TextView"; e.setSource(this, id); parent?.requestSendAccessibilityEvent(this, e) }
    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider = say
    override fun dispatchHoverEvent(e: MotionEvent): Boolean { val i = if (e.actionMasked == MotionEvent.ACTION_HOVER_EXIT) -1 else hit(e.x, e.y); if (i != under) { if (i >= 0) tell(i, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER); if (under >= 0) tell(under, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT); under = i }; return true }
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES; isFocusable = true }
}
