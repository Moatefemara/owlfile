package com.owlfile.app

import android.content.Intent
import android.graphics.*
import android.media.ExifInterface
import android.view.*
import android.widget.*
import com.owlfile.core.*
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** What each kind of leftover is called, and why it is probably not needed. */
class Dust(val kind: Waste.Kind, val res: Int, val name: String, val why: String)
private val dust get() = listOf(
    Dust(Waste.Kind.LEFTOVERS, R.drawable.ic_broom, t("بواقي وملفات مؤقتة", "Leftovers and temporary files"), t("تنزيلات ما كملتش وصور مصغّرة قديمة", "Unfinished downloads and old small pictures")),
    Dust(Waste.Kind.HAD_APPS, R.drawable.ic_apk, t("ملفات تثبيت خلصت شغلها", "Install files that did their job"), t("التطبيق متثبّت عندك بنفس الإصدار أو أحدث", "The app is installed, as new or newer")),
    Dust(Waste.Kind.STATUSES, R.drawable.ic_eye, t("حالات واتساب", "WhatsApp statuses"), t("الحالات اللي اتفرجت عليها، وبتتمسح لوحدها بعد يوم", "Ones you watched; they go by themselves after a day")),
    Dust(Waste.Kind.EMPTY, R.drawable.ic_folderempty, t("فولدرات فاضية", "Empty folders"), t("مفيش جواها أي ملف", "With no file inside")),
    Dust(Waste.Kind.NEW_APPS, R.drawable.ic_download, t("ملفات تثبيت قديمة", "Old install files"), t("لتطبيقات مش متثبّتة عندك", "For apps that aren't installed")),
    Dust(Waste.Kind.UNPACKED, R.drawable.ic_archive, t("مضغوط ومفكوك", "Packed and unpacked"), t("الملف المضغوط ومحتواه الاتنين موجودين", "Both the archive and its contents are here")),
    Dust(Waste.Kind.BACKUPS, R.drawable.ic_restore, t("نسخ واتساب القديمة", "Old WhatsApp backups"), t("أحدث نسخة مش في القايمة وهتفضل", "The newest one isn't listed and stays")),
    Dust(Waste.Kind.SENT, R.drawable.ic_share, t("نسخ من اللي بعته", "Copies of what you sent"), t("برامج المحادثة بتحتفظ بنسخة من كل حاجة بتبعتها", "Chat apps keep a copy of everything you send")),
    Dust(Waste.Kind.VOICE, R.drawable.ic_speaker, t("رسايل صوتية قديمة", "Old voice messages"), t("أقدم من شهرين", "Older than two months")),
    Dust(Waste.Kind.GONE_APPS, R.drawable.ic_bin, t("فولدرات تطبيقات اتمسحت", "Folders of removed apps"), t("التطبيق مش موجود وملفاته لسه هنا", "The app is gone and its files are still here")),
    Dust(Waste.Kind.SHOTS, R.drawable.ic_phone, t("لقطات شاشة قديمة", "Old screenshots"), t("أقدم من شهر", "Older than a month")),
    Dust(Waste.Kind.OLD_DOWNLOADS, R.drawable.ic_clock, t("تنزيلات قديمة", "Old downloads"), t("بقالها أكتر من 3 شهور", "More than 3 months old")))

/** Finds what is probably not needed, says why, and lets go only of what the owner leaves ticked. */
class CleanPage(a: Host) : Screen(a) {
    private lateinit var body: LinearLayout; private lateinit var eye: Eye; private lateinit var big: TextView; private lateinit var small: TextView; private lateinit var gauge: Gauge; private lateinit var found: LinearLayout; private lateinit var more: LinearLayout; private lateinit var go: LinearLayout; private lateinit var foot: FrameLayout
    private var piles: List<Waste> = emptyList(); private val on = LinkedHashMap<String, Heap>(); private var task: Task? = null; private var busy = false; private var mine: Run? = null; private var told = 0L; private var just: List<Binned> = emptyList()
    override fun make(): View {
        eye = Eye(a).apply { layoutParams = LinearLayout.LayoutParams(a.dp(148), a.dp(143)).apply { gravity = Gravity.CENTER_HORIZONTAL } }; big = a.text(" ", 27, K.TEXT, 600).mid(); small = a.text(" ", 14, K.SOFT).mid(); gauge = Gauge(a); found = a.col(); more = a.col()
        body = a.col(eye, big, small, gauge, found, more, gap = 8); (gauge.layoutParams as LinearLayout.LayoutParams).apply { topMargin = a.dp(14); marginStart = a.dp(6); marginEnd = a.dp(6) }
        val p = page(head(t("التنضيف", "Clean up"), null, a.iconButton(R.drawable.ic_refresh, t("دوّر تاني", "Look again")) { Scan.forget(); load() }), body); go = a.button("", res = R.drawable.ic_bin) { ask() }; foot = FrameLayout(a).apply { addView(go); setPadding(a.dp(14), a.dp(6), a.dp(14), a.dp(12)); visibility = View.GONE }; p.addView(foot, LinearLayout.LayoutParams(-1, -2)); load(); return p
    }
    private fun load(quiet: Boolean = false) {
        task?.stop(); busy = true; if (!quiet) { found.removeAllViews(); more.removeAllViews(); foot.visibility = View.GONE; big.text = t("بدوّر", "Looking"); small.text = " "; hunt() }; var last = 0L
        task = later({ k -> val tops = Places.volumes.filter { it.open && it.top.fs === Places.phone }; val pm = a.packageManager
            fun here(p: String) = try { pm.getPackageInfo(p, 0) } catch (e: Exception) { null }
            @Suppress("DEPRECATION") fun code(i: android.content.pm.PackageInfo) = if (android.os.Build.VERSION.SDK_INT >= 28) i.longVersionCode else i.versionCode.toLong()
            val had = { h: Heap -> if (h.ext != "apk") -1 else try { val f = pm.getPackageArchiveInfo(h.path, 0); if (f == null) -1 else here(f.packageName)?.let { if (code(it) >= code(f)) 1 else 0 } ?: 0 } catch (e: Exception) { -1 } }
            val keep = Places.stars.filter { it.startsWith("file|") }.map { it.removePrefix("file|") }.toSet()
            val l = tops.flatMap { v -> Junk.find(Scan.get(v.top, k) { f, b -> val n = System.currentTimeMillis(); if (n - last > 90) { last = n; ui.post { if (!k.stopped && !quiet) small.text = files(f) + "  ·  " + size(b) } } }, System.currentTimeMillis(), had, { here(it) != null }, keep, k::check) }
            val m = dust.mapNotNull { d -> l.filter { it.kind == d.kind }.flatMap { it.items }.takeIf { it.isNotEmpty() }?.let { Waste(d.kind, it) } }; val v = Places.volumes[0]; Triple(m, longArrayOf(v.total, v.free), Places.bins().sumOf { b -> try { b.list().sumOf { x -> if (x.dir) Sizes.scan(x.inside, k::check).size else x.size } } catch (e: java.io.IOException) { 0L } }) },
            { busy = false; big.text = t("ما كملتش", "Didn't finish"); small.text = Words.fail(it) }) { (l, s, bin) -> busy = false; val first = !quiet; piles = l; if (first) { on.clear(); for (p in l) if (p.sure) for (h in p.items) on[h.path] = h } else { val now = l.flatMap { it.items }.associateBy { it.path }; for (k in on.keys.toList()) if (k !in now) on.remove(k) else on[k] = now[k]!! }; gauge.set(s[0], s[1], l.sumOf { it.size }, first); if (first) { eye.look(0f, .5f); eye.blink { eye.look(0f, 0f) }; if (l.isNotEmpty()) eye.spin() }; draw(first); tools(bin) }
    }
    /** The eye looks about while it is searching. */
    private fun hunt() { if (!busy || Ease.still) return; eye.look((Math.random() * 2 - 1).toFloat(), (Math.random() * 1.4 - .7).toFloat()); if (Math.random() < .3) eye.spin(); eye.postDelayed({ hunt() }, 330) }
    private fun total() = piles.sumOf { it.size }
    private fun draw(fresh: Boolean) {
        val sum = total(); if (piles.isEmpty()) { big.text = t("كله نضيف", "All clean"); small.text = t("ملقتش حاجة ملهاش لازمة.", "Nothing here looks unneeded.") } else { small.text = t("ده اللي غالبًا مش محتاجه. مفيش حاجة هتتشال غير اللي تعلّم عليه.", "This is probably not needed. Only what you tick will go."); if (fresh) Ease.run(700, 0f, 1f) { big.text = t("لقيت ${size((sum * it).toLong())}", "Found ${size((sum * it).toLong())}") } else big.text = t("لقيت ${size(sum)}", "Found ${size(sum)}") }
        found.removeAllViews(); if (just.isNotEmpty()) found.put(freed(), top = 14)
        for ((i, p) in piles.withIndex()) { val d = dust.first { it.kind == p.kind }; val some = p.items.count { it.path in on }; val sel = p.items.sumOf { if (it.path in on) it.size else 0L }; val v = a.row(Tick(a, if (some == 0) 0f else if (some == p.items.size) 1f else .5f, d.name) { if (some == p.items.size) p.items.forEach { on.remove(it.path) } else p.items.forEach { on[it.path] = it }; draw(false) },
                a.col(a.text(d.name, 15, K.TEXT, 600, 2), a.text(d.why, 12.5, K.SOFT, 400, 2), gap = 3).grow(), a.col(a.text(if (p.size > 0) size(p.size) else "${p.items.size}", 14.5, K.TEXT, 600, 1).apply { textAlignment = View.TEXT_ALIGNMENT_VIEW_END }, a.text(if (some in 1 until p.items.size) t("$some من ${p.items.size}", "$some of ${p.items.size}") else if (p.kind == Waste.Kind.EMPTY) t("فولدر", "folders") else files(p.items.size.toLong()), 12, K.SOFT, 400, 1).apply { textAlignment = View.TEXT_ALIGNMENT_VIEW_END }, gap = 3).apply { layoutParams = LinearLayout.LayoutParams(-2, -2) }, a.icon(R.drawable.ic_chevron, 16, K.DIM).apply { scaleX = if (App.arabic) 1f else -1f }, gap = 11).apply { background = a.press(if (sel > 0 || some > 0) K.CARD else K.CLEAR, 20, if (some > 0) 0 else K.LINE); setPaddingRelative(a.dp(6), a.dp(11), a.dp(12), a.dp(11)); tap(d.name) { a.push(JunkPage(a, d, p.items, on) { draw(false) }) }; springy() }
            found.put(v, top = if (i == 0) 16 else 8); if (fresh && !Ease.still) { v.alpha = 0f; v.translationY = a.dp(24).toFloat(); v.postDelayed({ Ease.run(300) { v.alpha = it; v.translationY = a.dp(24) * (1 - it) } }, 50L * i) } }
        val s = on.values.sumOf { it.size }; foot.visibility = if (on.isEmpty()) View.GONE else View.VISIBLE; (go.getChildAt(1) as TextView).text = if (s > 0) t("شيل ${size(s)}", "Remove ${size(s)}") else t("شيل ${things(on.size.toLong())}", "Remove ${things(on.size.toLong())}"); gauge.take(s)
    }
    /** Says exactly what is about to go, kind by kind, before anything moves. */
    private fun ask() {
        val s = Sheet(a, t("ده اللي هيروح السلة", "This will go to the bin"), t("تقدر ترجّع أي حاجة منه من السلة.", "Anything of it can be put back from the bin.")); val box = a.col()
        for (p in piles) { val l = p.items.filter { it.path in on }; if (l.isEmpty()) continue; val d = dust.first { it.kind == p.kind }; box.put(a.row(a.icon(d.res, 21), a.col(a.text(d.name, 14.5, K.TEXT, 600, 1), a.text(l.take(3).joinToString(t("، ", ", ")) { iso(it.name) } + if (l.size > 3) t(" و${l.size - 3} كمان", " and ${l.size - 3} more") else "", 12.5, K.SOFT, 400, 2), gap = 3).grow(), a.text(l.sumOf { it.size }.let { if (it > 0) size(it) else "${l.size}" }, 14, K.TEXT, 600, 1), gap = 12), top = if (box.childCount == 0) 0 else 13) }
        s.put(box.apply { background = round(K.BG, a.dp(18).toFloat()); pad(14, 14) }); s.put(a.button(t("حطهم في السلة", "Move to the bin"), res = R.drawable.ic_bin) { s.dismiss(); told = on.values.sumOf { it.size }; mine = Jobs.bin(on.values.map { Loc(Places.phone, it.path) }); foot.visibility = View.GONE }).show()
    }
    override fun finished(r: Run) { if (r.job is Purge) { eye.blink(); load(true); return }; val b = r.job.undo?.binned ?: return; if (r === mine) { mine = null; if (r.job.phase == Phase.DONE) { just = b.toList(); eye.blink(); eye.spin() } } else if (r.job is TakeBack || r.job is Purge) { } else return }
    override fun changed(l: kotlin.collections.Set<Loc>) { if (l.isEmpty() || busy) return; ui.removeCallbacks(again); ui.postDelayed(again, 500) }
    private val again = Runnable { if (view.isAttachedToWindow) { later({ just.filter { it.inside.stat() != null } }) { just = it; load(true) } } }
    /** In the bin things still take their space. */
    private fun freed(): View = a.col(a.text(t("${size(told)} في السلة دلوقتي", "${size(told)} is in the bin now"), 16, K.TEXT, 600), a.text(t("المساحة هترجع لما تتفضّى. لو متأكد، امسحهم نهائي، أو سيبهم وراجعهم براحتك.", "The space comes back when it is emptied. Delete them for good if you're sure, or leave them and look later."), 13.5, K.SOFT), a.row(a.button(t("امسحهم نهائي", "Delete for good"), true, R.drawable.ic_binx) { val l = just; a.ask(t("تمسح ${things(l.size.toLong())} نهائي؟", "Delete ${things(l.size.toLong())} for good?"), t("هما بس، وباقي السلة زي ما هي. مش هيرجعوا بعدها.", "Only these; the rest of the bin stays. They can't come back."), t("امسح نهائي", "Delete for good"), res = R.drawable.ic_binx) { a.hush(); just = emptyList(); draw(false); Jobs.start(Run(Purge(l), R.drawable.ic_binx, t("بمسح نهائي", "Deleting for good")) { t("رجعلك ${size(told)}", "${size(told)} is free again") }) } }.grow(), a.button(t("سيبهم", "Leave them"), false) { just = emptyList(); draw(false) }.grow(), gap = 9), gap = 10).apply { background = round(K.RAISED, a.dp(22).toFloat()); pad(16, 15) }

    private fun tools(bin: Long) {
        more.removeAllViews(); val l = ArrayList<View>(); fun row(res: Int, s: String, w: String, f: () -> Unit) = l.add(a.item(res, s, w, f = f))
        row(R.drawable.ic_cardsort, t("راجع ملفاتك واحد واحد", "Go through files one by one"), t("زقّ يمين أو شمال: يفضل أو يروح", "Push left or right: stay or go")) { Deck.choose(a) }
        row(R.drawable.ic_alike, t("الصور المتشابهة", "Pictures that look alike"), t("نفس اللقطة كذا مرة، وبيسيب أحسنها", "The same shot many times; the best one stays")) { a.push(AlikePage(a)) }
        row(R.drawable.ic_shrink, t("صغّر حجم الصور", "Make pictures lighter"), t("نفس الصورة بمساحة أقل بكتير", "The same picture in much less space")) { a.push(ShrinkPage(a)) }
        row(R.drawable.ic_twins, t("الملفات المتكررة", "Repeated files"), t("نفس الملف في أكتر من مكان", "The same file in many places")) { a.push(TwinsPage(a)) }
        row(R.drawable.ic_big, t("أكبر الملفات", "Largest files"), t("أكبر 200 ملف عندك", "Your 200 largest")) { a.push(BigPage(a)) }
        row(R.drawable.ic_growth, t("إيه اللي كبر", "What has grown"), t("الفولدرات اللي زادت من آخر مرة", "Folders that gained since last time")) { a.push(GrowPage(a)) }
        row(R.drawable.ic_apk, t("التطبيقات اللي واكلة مساحة", "Apps that take space"), t("الأكبر، واللي مش بتستخدمها", "The largest, and the ones you don't use")) { a.push(AppsPage(a, 3)) }
        if (android.os.Build.VERSION.SDK_INT >= 30) row(R.drawable.ic_bolt, t("الملفات المؤقتة للتطبيقات", "Temporary files of apps"), t("أندرويد هيسألك وبعدين يمسحها", "Android asks you, then clears them")) { if (!a.startFor(Intent(android.os.storage.StorageManager.ACTION_CLEAR_APP_CACHE)) { _, _ -> Scan.forget(); load(true) }) a.snack(t("الموبايل ده مش بيسمح بيها.", "This phone doesn't offer that.")) }
        if (bin > 0) row(R.drawable.ic_bin, t("السلة فيها ${size(bin)}", "The bin holds ${size(bin)}"), t("بصّ عليها قبل ما تفضّيها", "Have a look before you empty it")) { a.push(BinPage(a)) }
        more.put(a.heading(t("مساحة أكتر", "More space")), top = 22); more.put(a.group(*l.toTypedArray()), top = 8)
    }
    override fun shown() { view; if (piles.isNotEmpty() && !busy) draw(false) }
    override fun closed() { task?.stop(); busy = false }
}
/** Ticked, half ticked, or not. */
class Tick(c: android.content.Context, private val on: Float, label: String, f: () -> Unit) : View(c) { private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val art = Art(c)
    init { layoutParams = LinearLayout.LayoutParams(c.dp(44), c.dp(44)); tap(label, f); isSelected = on == 1f }
    override fun onDraw(c: Canvas) { val r = context.dp(11.5).toFloat(); val x = width / 2f; val y = height / 2f; p.style = if (on > 0) Paint.Style.FILL else Paint.Style.STROKE; p.strokeWidth = context.dp(1.8).toFloat(); p.color = if (on > 0) K.MAIN else K.DIM; c.drawRoundRect(x - r, y - r, x + r, y + r, r * .62f, r * .62f, p); if (on == 1f) art.glyph(c, R.drawable.ic_check, x, y, r * 1.5f, K.ON) else if (on > 0) { p.color = K.ON; c.drawRoundRect(x - r * .5f, y - r * .13f, x + r * .5f, y + r * .13f, r, r, p) } }
    override fun onInitializeAccessibilityNodeInfo(i: android.view.accessibility.AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(i); i.className = CheckBox::class.java.name; i.isCheckable = true; @Suppress("DEPRECATION") i.setChecked(on == 1f) } }
/** The storage as one bar: what is used, what could come back, and what is free. */
class Gauge(c: android.content.Context) : View(c) { private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var used = 0f; private var junk = 0f; private var part = 0f; private var tot = 1L; private var g = 0f; private val path = Path(); private var words = ""
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = c.sp(12.5); typeface = c.face(500) }
    fun set(total: Long, free: Long, j: Long, fresh: Boolean) { tot = max(1, total); used = 1 - free / tot.toFloat(); junk = min(used, j / tot.toFloat()); words = t("فاضي ${size(free)} من ${size(total)}", "${size(free)} free of ${size(total)}"); if (fresh) Ease.run(800) { g = it; invalidate() } else { g = 1f; invalidate() } }
    fun take(b: Long) { val from = part; val to = min(junk, b / tot.toFloat()); Ease.run(260, from, to) { part = it; invalidate() } }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), context.dp(44))
    override fun onDraw(c: Canvas) { val h = context.dp(14).toFloat(); val w = width.toFloat(); val rtl = layoutDirection == LAYOUT_DIRECTION_RTL; path.rewind(); path.addRoundRect(0f, 0f, w, h, h / 2, h / 2, Path.Direction.CW); c.save(); c.clipPath(path); fun bar(a: Float, b: Float, col: Int) { p.color = col; if (rtl) c.drawRect(w * (1 - b), 0f, w * (1 - a), h, p) else c.drawRect(w * a, 0f, w * b, h, p) }
        bar(0f, 1f, K.RAISED); val u = used * g; bar(0f, u, mix(K.RAISED, K.MAIN, .55f)); if (junk > 0) { val jw = max(junk, context.dp(5) / w) * g; bar(u - jw, u, K.MAIN); if (part > 0) { val pw = max(part, context.dp(5) / w) * g; p.color = K.BG; p.strokeWidth = context.dp(2).toFloat(); val x1 = w * (u - pw); val x2 = w * u; var x = x1 - h; c.save(); if (rtl) c.clipRect(w - x2, 0f, w - x1, h) else c.clipRect(x1, 0f, x2, h); while (x < x2 + h) { val q = if (rtl) w - x else x; c.drawLine(q, h, q + (if (rtl) -h else h), 0f, p); x += context.dp(6) }; c.restore() } }; c.restore()
        tp.color = K.SOFT; tp.textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT; c.drawText(words, if (rtl) w - context.dp(4) else context.dp(4).toFloat(), h + context.dp(20), tp) } }

/** One kind of leftover, file by file, each with a tick of its own. */
class JunkPage(a: Host, private val d: Dust, items: List<Heap>, private val on: LinkedHashMap<String, Heap>, private val after: () -> Unit) : ListPage(a, d.name) {
    private val of = items.associateBy { "file|" + it.path }
    override fun ends(): Array<View> = arrayOf(shape("junk"))
    override fun begin() { list.be(way("junk", if (d.kind == Waste.Kind.SHOTS || d.kind == Waste.Kind.SENT || d.kind == Waste.Kind.STATUSES) 3 else 1)); list.alwaysPick = true; list.swipes = false; list.pulls = false; all = of.values.map { it.node() }.sortedByDescending { it.size }; top.put(a.text(d.why + t(". اللي متعلّم عليه بس هو اللي هيتشال.", ". Only what is ticked will go."), 13, K.SOFT).pad(18, 2)); lay(true); all.forEach { if (it.path in on) list.picked[it.key] = it }; top.put(LinearLayout(a).apply { setPadding(a.dp(14), a.dp(6), a.dp(14), a.dp(6)); addView(a.chip(t("الكل أو ولا حاجة", "All or none"), res = R.drawable.ic_all) { list.pickAll() }) }); tell() }
    override fun picked() { for (n in all) if (n.key in list.picked) of[n.key]?.let { on[n.path] = it } else on.remove(n.path); tell() }
    override fun line(n: Node): String = listOf(of[n.key]?.let { if (it.size > 0 || !it.dir) size(it.size) else "" } ?: "", date(n.time), Places.title(n.loc.up)).filter { it.isNotEmpty() }.joinToString("  ·  ")
    override fun tell() { val l = list.picked.values; sub.text = t("${l.size} من ${all.size}", "${l.size} of ${all.size}") + "  ·  " + size(l.sumOf { of[it.key]?.size ?: 0 }) }
    override fun back() = false
    override fun shown() {}
    override fun closed() = after()
}

/** Folders that gained or lost since an earlier day. */
class GrowPage(a: Host) : Screen(a) {
    private lateinit var body: LinearLayout; private var days = 7
    override fun make(): View { body = a.col(); draw(); return page(head(t("إيه اللي كبر", "What has grown")), body) }
    private fun draw() { body.removeAllViews(); body.put(Wrap(a).apply { for ((d, s) in listOf(1 to t("من امبارح", "Since yesterday"), 7 to t("من أسبوع", "In a week"), 30 to t("من شهر", "In a month"))) addView(a.chip(s, d == days) { days = d; draw() }) }); val b = a.col(); body.put(b, top = 16); val d = days
        b.put(a.text(t("بحسب", "Measuring"), 14, K.SOFT)); later({ k -> Scan.get(Places.volumes[0].top, k) { _, _ -> }; Scan.grew(d) }) { r -> if (d != days) return@later; b.removeAllViews()
            if (r == null) { b.put(a.col(Eye(a).apply { layoutParams = LinearLayout.LayoutParams(a.dp(120), a.dp(116)).apply { gravity = Gravity.CENTER_HORIZONTAL } }, a.text(t("كتبت أحجام فولدراتك النهارده. من بكرة هقولك إيه اللي زاد وإيه اللي نقص.", "The sizes of your folders are written down today. From tomorrow this page says what grew and what shrank."), 15, K.SOFT, 500).mid(), gap = 14).pad(14, 40)); return@later }
            val (n, l) = r; b.put(a.heading(if (n <= 1) t("من امبارح لحد دلوقتي", "From yesterday until now") else t("من $n يوم لحد دلوقتي", "From $n days ago until now"))); if (l.isEmpty()) b.put(a.text(t("مفيش فولدر زاد أو نقص بشكل يفرق.", "No folder changed enough to matter."), 15, K.TEXT, 500), top = 12); val most = l.maxOfOrNull { abs(it.second) } ?: 1L
            for ((p, v) in l.take(30)) { val loc = Loc(Places.phone, p); b.put(a.row(a.icon(if (v > 0) R.drawable.ic_up else R.drawable.ic_down, 20, if (v > 0) K.TEXT else K.SOFT), a.col(a.row(a.text(Places.title(loc), 15, K.TEXT, 600, 1).free().grow(), a.text((if (v > 0) "+" else "−") + size(abs(v)), 14.5, if (v > 0) K.TEXT else K.SOFT, 600, 1)), a.text(Places.trail(loc.up).joinToString(" › ") { Places.title(it) }, 12, K.SOFT, 400, 1), Bar(a, 4).apply { at = abs(v) / most.toFloat(); alpha = if (v > 0) 1f else .4f }, gap = 6).grow(), gap = 13).apply { background = a.press(K.CARD, 18); pad(14, 12); tap(Places.title(loc)) { (a as? MainActivity)?.go(loc) } }, top = 8) } } }
}

/** Small measures of pictures, kept so that a second look is quick. */
object Prints {
    private var m: java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Float>>? = null; private val f by lazy { File(App.me.cacheDir, "prints") }
    private fun all() = m ?: java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Float>>().also { x -> try { f.forEachLine { l -> val p = l.split(' '); x[p[0]] = p[1].toLong() to p[2].toFloat() } } catch (e: Exception) { }; m = x }
    fun of(n: Node): Pair<Long, Float>? { val k = sha(n.key + n.size + "|" + n.time).take(20); all()[k]?.let { return it }; val b = Thumbs.small(n) ?: return null
        fun grey(w: Int, h: Int): IntArray { val s = Bitmap.createScaledBitmap(b, w, h, true); val o = IntArray(w * h); s.getPixels(o, 0, w, 0, 0, w, h); for (i in o.indices) { val c = o[i]; o[i] = ((c shr 16 and 255) * 30 + (c shr 8 and 255) * 59 + (c and 255) * 11) / 100 }; return o }
        val g = grey(36, 32); val t9 = IntArray(72) { i -> val x = i % 9 * 4; val y = i / 9 * 4; var s = 0; for (q in 0 until 4) for (r in 0 until 4) s += g[(y + q) * 36 + x + r]; s / 16 }; return (Alike.print(t9) to Alike.sharp(grey(96, 96), 96, 96)).also { all()[k] = it } }
    fun save() { try { f.bufferedWriter().use { w -> for ((k, v) in all().entries.take(60000)) w.write("$k ${v.first} ${v.second}\n") } } catch (e: java.io.IOException) { f.delete() } }
}
/** The same moment taken many times. The clearest one of each group stays unticked. */
class AlikePage(a: Host) : ListPage(a, t("الصور المتشابهة", "Pictures that look alike")) {
    private var task: Task? = null; private var groups: List<List<Node>> = emptyList(); private var best: kotlin.collections.Set<String> = emptySet()
    override fun begin() { list.be(3); list.swipes = false; list.loading = true; sub.text = t("ببص على الصور", "Looking at pictures"); task = later({ k -> val l = Media.of(listOf(Type.IMAGE)); val n = AtomicInteger(); val shots = arrayOfNulls<Alike.Shot>(l.size); var last = 0L
            Together.each(l.size, 5) { i -> k.check(); val x = l[i]; try { Prints.of(x)?.let { (p, s) -> shots[i] = Alike.Shot(Heap(x.name, x.path, false, x.size, x.time), p, s, x.time) } } catch (e: Exception) { k.check() }; val c = n.incrementAndGet(); val now = System.currentTimeMillis(); if (now - last > 200) { last = now; ui.post { if (!k.stopped) sub.text = t("بصيت على $c من ${l.size}", "Looked at $c of ${l.size}") } } }; Prints.save(); Alike.groups(shots.filterNotNull()) }) { g ->
            list.loading = false; groups = g.map { it.map { s -> s.h.node() } }; best = groups.map { it[0].key }.toSet(); if (g.isEmpty()) say(t("مفيش صور متشابهة. كله تمام.", "No pictures look alike. All good.")) else top.addView(a.button(t("حدّد الباقي وسيب أحسن واحدة", "Select the rest, keep the best"), false, R.drawable.ic_all) { list.clear(); groups.forEach { it.drop(1).forEach { n -> list.pick(n, true) } } }, LinearLayout.LayoutParams(-1, -2).apply { setMargins(a.dp(14), 0, a.dp(14), a.dp(4)) }); lay(true) } }
    override fun lay(fresh: Boolean) { val on = all.map { it.key }.toSet(); if (!fresh) groups = groups.map { it.filter { n -> n.key in on } }.filter { it.size > 1 }; val out = ArrayList<Any>(); for (g in groups) { out.add(Title(count(g.size.toLong(), "صورة", "صورتين", "صور", "صورة", "picture"), date(g[0].time) + "  ·  " + size(g.sumOf { it.size }), g[0].key)); out.addAll(g) }; all = groups.flatten(); list.show(out, fresh); val w = groups.sumOf { g -> g.drop(1).sumOf { it.size } }; sub.text = if (w > 0) t("تقدر توفّر ${size(w)}", "You could save ${size(w)}") else "" }
    override fun line(n: Node): String = (if (n.key in best) t("الأوضح", "The clearest") + "  ·  " else "") + size(n.size)
    override fun bar(l: List<Node>): List<Choice> = listOf(Choice(R.drawable.ic_bin, t("للسلة", "To the bin")) { val k = l.map { it.key }.toSet(); val whole = groups.filter { g -> g.all { it.key in k } }; if (whole.isNotEmpty()) a.ask(t("كده مش هيفضل ولا صورة", "No picture would be left"), t("في مجموعة أو أكتر متحددة كلها. أسيب أوضح صورة من كل واحدة؟", "One group or more is selected whole. Keep the clearest of each?"), t("سيب الأوضح", "Keep the clearest")) { val keep = whole.map { it[0].key }.toSet(); val x = l.filter { it.key !in keep }; list.clear(); Jobs.bin(x.map { it.loc }) } else { list.clear(); Jobs.bin(l.map { it.loc }) } }, Choice(R.drawable.ic_close, t("شيل التحديد", "Clear")) { list.clear() })
    override fun closed() { task?.stop() }
}

/** Large pictures written again so that they look the same and take far less. The old ones wait in the bin. */
class ShrinkPage(a: Host) : ListPage(a, t("صغّر حجم الصور", "Make pictures lighter")) {
    private var level = 0; private lateinit var go: LinearLayout; private val tabs = Wrap(a); private val px = java.util.concurrent.ConcurrentHashMap<String, Long>(); private var task: Task? = null
    override fun begin() { list.be(3); list.alwaysPick = true; list.swipes = false; list.loading = true; top.put(tabs.apply { setPadding(a.dp(14), a.dp(4), a.dp(14), a.dp(8)) }); val f = (list.parent as View).parent as? LinearLayout; f?.let { }
        go = a.button("", res = R.drawable.ic_shrink) { start() }; top.put(go, side = 14, bottom = 6); go.visibility = View.GONE
        task = later({ k -> val l = Media.of(listOf(Type.IMAGE)).filter { (it.ext == "jpg" || it.ext == "jpeg") && it.size > 1_200_000 }.sortedByDescending { it.size }; val ok = arrayOfNulls<Node>(l.size); Together.each(l.size) { i -> k.check(); val h = try { Head.of(l[i].fs, l[i].path, false) } catch (e: Exception) { null }; if (h != null && h.w > 0) { px[l[i].key] = h.w.toLong() * h.h; if (gain(l[i], 0) > l[i].size / 5) ok[i] = l[i] } }; ok.filterNotNull().take(4000) }) { all = it; list.loading = false; if (it.isEmpty()) say(t("صورك أحجامها معقولة، مفيش حاجة محتاجة.", "Your pictures are already light.")) else { lay(true); list.pickAll() } } }
    /** About how much less it would take. */
    private fun gain(n: Node, l: Int): Long { val p = px[n.key] ?: return 0; val q = if (l == 0) min(p, 50_000_000L) else min(p, 4_900_000L); return max(0L, n.size - (q * (if (l == 0) .19 else .24)).toLong()) }
    override fun lay(fresh: Boolean) { list.show(all, fresh); picked() }
    override fun picked() { val l = list.picked.values; val w = l.sumOf { gain(it, level) }; sub.text = t("${l.size} من ${all.size}", "${l.size} of ${all.size}") + "  ·  " + size(l.sumOf { it.size }); tabs.removeAllViews(); for ((i, s) in listOf(t("نفس المقاس", "Same dimensions"), t("مقاس شاشة", "Screen size")).withIndex()) tabs.addView(a.chip(s, i == level) { level = i; picked() }); go.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE; go.enabledLook(l.isNotEmpty()); (go.getChildAt(1) as TextView).text = if (l.isEmpty()) t("حدّد صور", "Select pictures") else t("وفّر حوالي ${size(w)}", "Save about ${size(w)}") }
    override fun line(n: Node) = size(n.size)
    private fun start() { val l = list.picked.values.toList(); val lv = level; a.ask(t("تصغّر ${count(l.size.toLong(), "صورة واحدة", "صورتين", "صور", "صورة", "picture")}؟", "Make ${count(l.size.toLong(), "", "", "", "", "picture")} lighter?"), if (lv == 0) t("نفس المقاس، والفرق مش بيبان بالعين. بيانات التصوير والتاريخ هيفضلوا، والأصل هيستنى في السلة لحد ما تفضّيها.", "Same dimensions, with no difference to the eye. The date and camera details stay, and the originals wait in the bin until you empty it.") else t("المقاس هيبقى مناسب للشاشات ومش للطباعة الكبيرة. الأصل هيستنى في السلة لحد ما تفضّيها.", "Sized for screens, not for large prints. The originals wait in the bin until you empty it."), t("صغّرهم", "Make lighter"), res = R.drawable.ic_shrink) { val j = Shrinker.job(l.map { it.loc }, lv); Jobs.start(Run(j, R.drawable.ic_shrink, t("بصغّر الصور", "Making pictures lighter")) { t("وفّرت ${size(j.saved)}، والأصول في السلة", "Saved ${size(j.saved)}. The originals are in the bin") }); a.pop() } }
    override fun back() = false
    override fun shown() {}
    override fun closed() { task?.stop() }
}
object Shrinker {
    private val tags = listOf("DateTime", "DateTimeOriginal", "DateTimeDigitized", "OffsetTime", "OffsetTimeOriginal", "SubSecTime", "SubSecTimeOriginal", "Make", "Model", "Software", "Artist", "Copyright", "ImageDescription", "UserComment", "ExposureTime", "FNumber", "ISOSpeedRatings", "PhotographicSensitivity", "FocalLength", "FocalLengthIn35mmFilm", "Flash", "WhiteBalance", "MeteringMode", "ExposureBiasValue", "ApertureValue", "ShutterSpeedValue", "BrightnessValue", "LensMake", "LensModel", "SceneCaptureType", "Orientation", "GPSLatitude", "GPSLatitudeRef", "GPSLongitude", "GPSLongitudeRef", "GPSAltitude", "GPSAltitudeRef", "GPSTimeStamp", "GPSDateStamp", "GPSImgDirection", "GPSImgDirectionRef", "GPSProcessingMethod")
    fun job(l: List<Loc>, level: Int) = Remake(l, Places.bin, { x, to -> make(x.path, to, level) }) { x, n -> val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(n.path, o); val w = o.outWidth; val h = o.outHeight; w > 0 && h > 0 && BitmapFactory.decodeFile(n.path, BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit(max(1, min(w, h) / 200)) }) != null && same(x.path, n.path) }
    /** A moving picture carries a film behind it that would be lost. */
    private fun moves(p: String): Boolean = File(p).inputStream().use { i -> val b = ByteArray(131072); var k = 0; while (k < b.size) { val r = i.read(b, k, b.size - k); if (r < 0) break; k += r }; val s = String(b, 0, k, Charsets.ISO_8859_1); "MicroVideo" in s || "MotionPhoto" in s }
    private fun make(from: String, to: String, level: Int): Boolean {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(from, o); if (o.outWidth <= 0 || moves(from)) return false; val p = o.outWidth.toLong() * o.outHeight; val side = if (level == 0) 12000 else 2560
        o.inJustDecodeBounds = false; o.inSampleSize = 1; while (p / (o.inSampleSize.toLong() * o.inSampleSize) > 52_000_000 || max(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= side) o.inSampleSize *= 2
        var b = BitmapFactory.decodeFile(from, o) ?: return false; val k = side / max(b.width, b.height).toFloat(); if (k < 1f) { val z = Bitmap.createScaledBitmap(b, max(1, (b.width * k).toInt()), max(1, (b.height * k).toInt()), true); if (z !== b) b.recycle(); b = z }
        File(to).outputStream().buffered(65536).use { b.compress(Bitmap.CompressFormat.JPEG, if (level == 0) 83 else 84, it) }; b.recycle()
        val a = ExifInterface(from); val z = ExifInterface(to); var any = false; for (t in tags) a.getAttribute(t)?.let { z.setAttribute(t, it); any = true }; if (any) z.saveAttributes(); return true
    }
    /** The new one has to show the same thing as the old one. */
    private fun same(a: String, b: String): Boolean { fun g(p: String): IntArray? { val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(p, o); o.inJustDecodeBounds = false; o.inSampleSize = Integer.highestOneBit(max(1, min(o.outWidth, o.outHeight) / 64)); val s = Bitmap.createScaledBitmap(BitmapFactory.decodeFile(p, o) ?: return null, 16, 16, true); return IntArray(256).also { s.getPixels(it, 0, 16, 0, 0, 16, 16) } }
        val x = g(a) ?: return false; val y = g(b) ?: return false; var d = 0L; for (i in x.indices) for (s in listOf(0, 8, 16)) d += abs((x[i] shr s and 255) - (y[i] shr s and 255)); return d / 768 < 14 }
}

/** Files one at a time, large, like cards in the hand: push one way and it stays, push the other and it goes. */
class Deck(a: Host, private val name: String, private val id: String, private val load: (Task) -> List<Node>) : Screen(a) {
    companion object {
        fun choose(a: Host) = a.choose(t("تراجع إيه؟", "Go through what?"), t("مفيش حاجة هتتشال غير لما تخلص وتوافق.", "Nothing goes until you finish and agree."), listOf(
            Choice(R.drawable.ic_image, t("صور الكاميرا من الأقدم", "Camera pictures, oldest first")) { a.push(Deck(a, t("صور الكاميرا", "Camera pictures"), "cam") { Media.of(listOf(Type.IMAGE, Type.VIDEO)).filter { "/DCIM/" in it.path }.sortedBy { it.time } }) },
            Choice(R.drawable.ic_phone, t("لقطات الشاشة", "Screenshots")) { a.push(Deck(a, t("لقطات الشاشة", "Screenshots"), "shots") { Media.of(listOf(Type.IMAGE)).filter { "screenshot" in it.path.lowercase() }.sortedBy { it.time } }) },
            Choice(R.drawable.ic_video, t("الفيديوهات من الأكبر", "Videos, largest first")) { a.push(Deck(a, t("الفيديوهات", "Videos"), "") { Media.of(listOf(Type.VIDEO)).sortedByDescending { it.size } }) },
            Choice(R.drawable.ic_download, t("التنزيلات", "Downloads")) { a.push(Deck(a, t("التنزيلات", "Downloads"), "") { val l = Loc(Places.phone, Places.main + "/Download"); l.fs.list(l.path).filter { !it.dir && !it.hidden }.sortedBy { it.time } }) }))
        fun folder(a: Host, l: Loc) = a.push(Deck(a, Places.title(l), "") { l.fs.list(l.path).filter { !it.dir && !it.hidden }.sortedByDescending { it.size } })
    }
    private var l: List<Node> = emptyList(); private var i = 0; private val out = LinkedHashMap<String, Node>(); private val stage = Stage(); private lateinit var sub: TextView; private lateinit var foot: LinearLayout; private lateinit var box: FrameLayout; private var task: Task? = null; private var over = false
    override fun make(): View { val h = head(name, " ", a.iconButton(R.drawable.ic_undo, t("ارجع كارت", "One card back")) { stage.undo() }.mirrored()); sub = (h.getChildAt(1) as LinearLayout).getChildAt(1) as TextView
        fun b(r: Int, s: String, main: Boolean, f: () -> Unit) = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; addView(a.icon(r, 62, if (main) K.ON else K.TEXT).apply { pad(18); background = round(if (main) K.MAIN else K.RAISED, a.dp(31).toFloat()) }); addView(a.text(s, 13, K.TEXT, 600, 1).mid(), LinearLayout.LayoutParams(-2, -2).apply { topMargin = a.dp(7) }); tap(s, f); springy() }
        val keep = b(R.drawable.ic_check, t("يفضل", "Stay"), false) { stage.go(false) }; val go = b(R.drawable.ic_bin, t("يروح", "Go"), true) { stage.go(true) }; foot = LinearLayout(a).apply { gravity = Gravity.CENTER; addView(go, LinearLayout.LayoutParams(0, -2, 1f)); addView(keep, LinearLayout.LayoutParams(0, -2, 1f)); setPadding(a.dp(30), a.dp(8), a.dp(30), a.dp(16)); visibility = View.INVISIBLE }
        box = FrameLayout(a).apply { addView(stage, FrameLayout.LayoutParams(-1, -1)) }; task = later(load, { sub.text = Words.fail(it) }) { x -> l = x; if (id.isNotEmpty()) { val at = App.prefs.getLong("deck.$id", 0); i = x.indexOfFirst { it.time > at }.coerceAtLeast(0) }; foot.visibility = if (x.isEmpty()) View.INVISIBLE else View.VISIBLE; if (x.isEmpty()) end() else { tell(); stage.come() } }
        return a.col().apply { put(h); addView(box, LinearLayout.LayoutParams(-1, 0, 1f)); put(foot) } }
    private fun tell() { sub.text = "${min(i + 1, l.size)} / ${l.size}" + if (out.isNotEmpty()) "  ·  " + t("هيروح ${out.size}، ${size(out.values.sumOf { it.size })}", "${out.size} to go, ${size(out.values.sumOf { it.size })}") else "" }
    private fun mark() { if (id.isNotEmpty() && i > 0 && l.isNotEmpty()) App.prefs.edit().putLong("deck.$id", if (i >= l.size) 0 else l[i - 1].time).apply() }
    /** The end of the pile, or as far as the owner wanted to go. */
    private fun end() { over = true; foot.visibility = View.INVISIBLE; stage.visibility = View.INVISIBLE; val n = out.size; val v = a.col(Eye(a).apply { layoutParams = LinearLayout.LayoutParams(a.dp(150), a.dp(145)).apply { gravity = Gravity.CENTER_HORIZONTAL } }, a.text(if (l.isEmpty()) t("مفيش حاجة هنا تتراجع.", "Nothing here to go through.") else if (n == 0) t("خلصت، وكله فاضل مكانه", "Done, and everything stays") else t("خلصت. ${files(n.toLong())}، ${size(out.values.sumOf { it.size })}", "Done. ${files(n.toLong())}, ${size(out.values.sumOf { it.size })}"), 18, K.TEXT, 600).mid(), gap = 14).apply { gravity = Gravity.CENTER; pad(26, 0) }
        if (n > 0) v.put(a.button(t("حطهم في السلة", "Move them to the bin"), res = R.drawable.ic_bin) { send(); a.pop() }, top = 20); v.put(a.button(if (n > 0) t("راجعهم تاني", "Look again") else t("تمام", "Done"), false) { if (n > 0) { box.removeView(v); over = false; stage.visibility = View.VISIBLE; foot.visibility = View.VISIBLE; val x = out.values.toList(); out.clear(); l = x; i = 0; tell(); stage.come() } else a.pop() }, top = 9); box.addView(v, FrameLayout.LayoutParams(-1, -1)) }
    private fun send() { mark(); val x = out.values.map { it.loc }; out.clear(); Jobs.bin(x) }
    override fun back(): Boolean { if (out.isEmpty() || over) { mark(); return false }; a.choose(t("تخلص لحد هنا؟", "Stop here?"), t("اخترت ${files(out.size.toLong())} يروحوا، ${size(out.values.sumOf { it.size })}.", "You chose ${files(out.size.toLong())} to go, ${size(out.values.sumOf { it.size })}."), listOf(Choice(R.drawable.ic_bin, t("حطهم في السلة", "Move them to the bin")) { send(); a.pop() }, Choice(R.drawable.ic_check, t("سيبهم كلهم واطلع", "Keep them all and leave")) { mark(); out.clear(); a.pop() }, Choice(R.drawable.ic_cardsort, t("كمّل مراجعة", "Go on")) { })); return true }
    override fun closed() { task?.stop() }

    private inner class Stage : View(a) { private val art = Art(a); private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); private val r = RectF(); private var dx = 0f; private var dy = 0f; private var x0 = 0f; private var y0 = 0f; private var grab = 0f; private var rise = 1f; private var busy = false; private var armed = 0; private val lab = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = a.face(600); textAlign = Paint.Align.CENTER }; private val nm = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = a.face(600); textSize = a.sp(15.5); color = K.TEXT; textAlign = Paint.Align.CENTER }; private var speed: VelocityTracker? = null
        private val rtl get() = App.arabic; private fun off(x: Float) = (x > 0) == rtl
        init { isClickable = true; contentDescription = name }
        fun come() { Ease.run(320, by = Ease.spring) { rise = it; invalidate() } }
        fun go(bin: Boolean) { if (busy || i >= l.size) return; busy = true; val to = (if (bin == rtl) 1 else -1) * width * 1.35f; val f = dx; val g = dy; val n = l[i]; if (bin) out[n.key] = n else out.remove(n.key); buzz(true); Ease.run(230, 0f, 1f, Ease.both, { busy = false; dx = 0f; dy = 0f; armed = 0; i++; if (i >= l.size) { tell(); mark(); end() } else { tell(); invalidate() } }) { dx = lerp(f, to, it); dy = g + it * a.dp(40); invalidate() } }
        fun undo() { if (busy || i == 0 || over) return; i--; val n = l[i]; val was = out.remove(n.key) != null; tell(); val from = (if (was == rtl) 1 else -1) * width * 1.3f; busy = true; Ease.run(280, from, 0f, Ease.out, { busy = false }) { dx = it; invalidate() } }
        private fun card(c: Canvas, n: Node, sc: Float, x: Float, y: Float, rot: Float, al: Int) { val w = width - a.dp(44).toFloat(); val h = height - a.dp(26).toFloat(); c.save(); c.translate(width / 2f + x, height / 2f + y); c.rotate(rot); c.scale(sc, sc); r.set(-w / 2, -h / 2, w / 2, h / 2); p.style = Paint.Style.FILL; p.color = K.CARD; p.alpha = al; val q = a.dp(28).toFloat(); c.drawRoundRect(r, q, q, p); val low = a.dp(74); val iw = w - a.dp(24); val ih = h - low - a.dp(12); val t0 = Thumbs.pic(n, 720) { invalidate() }
            if (t0 != null && Type.of(n) != Type.APK) { val b = t0.b; val k = min(iw / b.width, ih / b.height); val z = max(k, min(1.35f * k, max(iw / b.width, ih / b.height))); val pw = min(iw, b.width * z); val ph = min(ih, b.height * z); art.photo(c, t0, -pw / 2, -h / 2 + a.dp(12) + (ih - ph) / 2, pw, ph, a.dp(18).toFloat(), al, Type.of(n) == Type.VIDEO) } else { val z = min(iw, ih) * .56f; art.node(c, n, -z / 2, -h / 2 + a.dp(12) + (ih - z) / 2, z, 0f, al, t0) }
            nm.alpha = al; c.drawText(android.text.TextUtils.ellipsize(n.name, nm, iw, android.text.TextUtils.TruncateAt.MIDDLE).toString(), 0f, h / 2 - a.dp(40), nm); lab.color = K.SOFT; lab.alpha = al; lab.textSize = a.sp(13); c.drawText(size(n.size) + "  ·  " + date(n.time), 0f, h / 2 - a.dp(17), lab); c.restore() }
        override fun onDraw(c: Canvas) { if (l.isEmpty()) return; val k = min(1f, abs(dx) / (width * .4f)); for (j in 2 downTo 1) l.getOrNull(i + j)?.let { card(c, it, 1 - (j - k) * .055f, 0f, (j - k) * a.dp(17), 0f, 255) }; val n = l.getOrNull(i) ?: return; card(c, n, .7f + .3f * rise, dx, dy + (1 - rise) * height * .3f, dx / width * 11 * (if (grab < height / 2) 1 else -1), 255)
            if (abs(dx) > a.dp(8)) { val bin = off(dx); val q = a.dp(38) * (.7f + .3f * k); val x = width / 2f + dx * .4f; val y = height * .3f; p.style = Paint.Style.FILL; p.color = if (bin) K.MAIN else K.RAISED; p.alpha = (255 * k).toInt(); c.drawCircle(x, y, q, p); art.glyph(c, if (bin) R.drawable.ic_bin else R.drawable.ic_check, x, y - a.dp(6), q * .85f, if (bin) K.ON else K.TEXT, (255 * k).toInt()); lab.color = if (bin) K.ON else K.TEXT; lab.alpha = (255 * k).toInt(); lab.textSize = a.sp(11.5); c.drawText(if (bin) t("يروح", "Go") else t("يفضل", "Stay"), x, y + q * .62f, lab) }
            l.getOrNull(i + 3)?.let { Thumbs.pic(it, 720, early = true) {} } }
        override fun onTouchEvent(e: MotionEvent): Boolean { if (busy || i >= l.size) return true; when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; grab = e.y; speed = VelocityTracker.obtain(); speed?.addMovement(e) }; MotionEvent.ACTION_MOVE -> { speed?.addMovement(e); dx = e.x - x0; dy = (e.y - y0) * .4f; val m = if (abs(dx) > width * .28f) (if (dx > 0) 1 else -1) else 0; if (m != armed) { armed = m; if (m != 0) buzz() }; invalidate() }
            MotionEvent.ACTION_UP -> { speed?.addMovement(e); speed?.computeCurrentVelocity(1000); val v = speed?.xVelocity ?: 0f; speed?.recycle(); speed = null; if (abs(dx) < a.dp(8) && abs(dy) < a.dp(8)) { dx = 0f; dy = 0f; performClick(); Acts(a).open(l[i], listOf(l[i])) } else if (abs(dx) > width * .28f || abs(v) > a.dp(900) && v * dx > 0 && abs(dx) > a.dp(40)) go(off(dx)) else home() }; MotionEvent.ACTION_CANCEL -> { speed?.recycle(); speed = null; home() } }; return true }
        private fun home() { val f = dx; val g = dy; armed = 0; Ease.run(300, 1f, 0f, Ease.spring) { dx = f * it; dy = g * it; invalidate() } }
    }
}
