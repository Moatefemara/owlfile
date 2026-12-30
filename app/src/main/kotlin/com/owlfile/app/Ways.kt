package com.owlfile.app

import android.graphics.*
import android.media.MediaPlayer
import android.view.*
import android.widget.*
import com.owlfile.core.*
import java.util.Calendar

/** What a push of a row to one side can do. The owner picks one for each side. */
object Pushes {
    /** [stays] ones let the row spring back; after the others it is gone from here. */
    class One(val id: Int, val res: Int, val name: String, val stays: Boolean)
    val all get() = listOf(One(0, R.drawable.ic_close, t("ولا حاجة", "Nothing"), true), One(1, R.drawable.ic_shelf, t("على الرف", "To the shelf"), true), One(2, R.drawable.ic_bin, t("للسلة", "To the bin"), false), One(3, R.drawable.ic_share, t("ابعت", "Send"), true), One(4, R.drawable.ic_star, t("المفضلة", "Favourite"), true), One(5, R.drawable.ic_foldergo, t("انقل لـ…", "Move to…"), true), One(6, R.drawable.ic_edit, t("غيّر الاسم", "Rename"), true), One(7, R.drawable.ic_pin, t("ثبّت فوق", "Pin on top"), true), One(8, R.drawable.ic_info, t("التفاصيل", "Details"), true))
    private var was = -1; private var had: Pair<One?, One?> = null to null
    fun now(): Pair<One?, One?> { val k = Opt.pushA * 100 + Opt.pushB + if (App.arabic) 100000 else 0; if (k != was) { val l = all; had = l.getOrNull(Opt.pushA)?.takeIf { it.id != 0 } to l.getOrNull(Opt.pushB)?.takeIf { it.id != 0 }; was = k }; return had }
    fun act(a: Host, list: FilesView, n: Node, p: One, again: () -> Unit = {}) { val x = Acts(a); when (p.id) {
        1 -> { list.rect(n)?.let { a.fly(n, it, list) }; Shelf.put(listOf(n), Shelf.move, false) }
        2 -> { x.bin(listOf(n)); if (Places.bin(n.loc) == null || Opt.askBin) list.dropPush() }
        3 -> x.share(listOf(n)); 4 -> x.star(n); 5 -> x.folder(t("انقل هنا", "Move here"), n.loc.up) { x.put(listOf(n.loc), it, true) }; 6 -> x.rename(n); 7 -> { Pins.set(n, n !in Pins); again() }; 8 -> x.about(listOf(n)) } }
}

/** Names for days and months, worked out once for a whole list. */
class Days { private val c = Calendar.getInstance(); private val y = c.get(1); private val d = c.get(6); private var key = -1; private var said = ""
    fun of(ms: Long): String { if (ms <= 0) return t("من غير تاريخ", "No date"); c.timeInMillis = ms; val a = c.get(1); val b = c.get(6); val k = a * 400 + b; if (k == key) return said; key = k; said = if (a == y && b == d) t("النهارده", "Today") else if (a == y && b == d - 1) t("امبارح", "Yesterday") else if (a == y && d - b in 2..6) t("الأسبوع ده", "This week") else month(c.get(2)) + if (a != y) " $a" else ""; return said } }

/** The sheets that say how a folder is looked at. */
object Views {
    class Way(val mode: Int, val res: Int, val name: String)
    val ways get() = listOf(Way(FilesView.LIST, R.drawable.ic_list, t("قايمة", "List")), Way(FilesView.COMPACT, R.drawable.ic_compact, t("مضغوطة", "Compact")), Way(FilesView.TABLE, R.drawable.ic_table, t("جدول", "Table")), Way(FilesView.SMALL, R.drawable.ic_small, t("مربعات صغيرة", "Small squares")), Way(FilesView.SQUARE, R.drawable.ic_grid, t("مربعات", "Squares")), Way(FilesView.LARGE, R.drawable.ic_large, t("كبيرة", "Large")), Way(FilesView.WALL, R.drawable.ic_wall, t("حيطة صور", "Picture wall")), Way(FilesView.CARDS, R.drawable.ic_cards, t("كروت", "Cards")), Way(Pane.TREE, R.drawable.ic_tree, t("شجرة", "Tree")))
    fun icon(m: Int) = when (m) { FilesView.COMPACT -> R.drawable.ic_compact; FilesView.LIST -> R.drawable.ic_list; FilesView.SMALL -> R.drawable.ic_small; FilesView.LARGE -> R.drawable.ic_large; FilesView.WALL -> R.drawable.ic_wall; FilesView.TABLE -> R.drawable.ic_table; FilesView.CARDS -> R.drawable.ic_cards; Pane.TREE -> R.drawable.ic_tree; else -> R.drawable.ic_grid }
    /** Three in a row, each with its drawing. */
    fun tiles(a: Host, l: List<Way>, at: Int, f: (Int) -> Unit): View = a.col().apply { for (r in l.chunked(3)) put(LinearLayout(a).apply { for ((i, w) in r.withIndex()) { val on = w.mode == at; addView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = a.press(if (on) K.MAIN else K.BG, 17); addView(a.icon(w.res, 25, if (on) K.ON else K.TEXT)); addView(a.text(w.name, 12, if (on) K.ON else K.TEXT, if (on) 600 else 500, 1).mid(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(7) }); minimumHeight = a.dp(76); isSelected = on; tap(w.name) { f(w.mode) }; springy() }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = a.dp(8) }) }; for (k in r.size until 3) addView(View(a), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = a.dp(8) }) }, top = if (childCount == 0) 0 else 8) }
    fun look(p: Pane) {
        val a = p.a; val full = p.kind == Pane.Kind.FULL; val s = Sheet(a, t("طريقة العرض", "How it looks")); val box = a.col(); var here = Look.own(p.loc) != null
        fun part(x: String, v: View, top: Int = 18) { box.put(a.heading(x), top = if (box.childCount == 0) 0 else top); box.put(v, top = 8) }
        fun wrap(l: List<String>, at: Int, f: (Int) -> Unit) = Wrap(a).apply { for ((i, x) in l.withIndex()) addView(a.chip(x, i == at) { if (i != at) f(i) }) }
        fun draw() { box.removeAllViews(); box.put(tiles(a, ways.filter { full || it.mode != Pane.TREE }, p.look.mode) { p.view(p.look.with(mode = it), here); draw() })
            if (!full) return
            box.put(a.group(a.item(R.drawable.ic_folder, t("للفولدر ده بس", "Only this folder"), t("بيفتكر شكله وترتيبه لوحده", "It keeps its own look and order"), Toggle(a, here, t("للفولدر ده بس", "Only this folder")) { here = it; p.view(p.look, it) })).apply { background = round(K.BG, a.dp(18).toFloat()) }, top = 12)
            part(t("قسّم الملفات", "Headings between files"), wrap(groups, p.look.group) { p.view(p.look.with(group = it), here); draw() })
            part(t("حجم الكلام", "Size of the letters"), wrap(listOf(t("صغير", "Small"), t("عادي", "Usual"), t("كبير", "Large"), t("كبير جدًا", "Very large")), Opt.letters) { Opt.letters = it; everywhere(a) { x -> x.dress() }; draw() })
            fun flip(r: Int, x: String, sub: String?, on: Boolean, f: (Boolean) -> Unit) = a.item(r, x, sub, Toggle(a, on, x) { f(it); everywhere(a) { q -> q.list.reword(); q.list.relay(false) {} } })
            box.put(a.group(flip(R.drawable.ic_text, t("سطر الحجم والتاريخ", "Size and date line"), null, Opt.details) { Opt.details = it }, flip(R.drawable.ic_image, t("صورة طالعة من الفولدر", "A picture looking out of folders"), t("في المربعات", "In squares"), Opt.faces) { Opt.faces = it }, flip(R.drawable.ic_wall, t("فولدرات الصور تفتح كصور", "Picture folders open as pictures"), null, Opt.auto) { Opt.auto = it }).apply { background = round(K.BG, a.dp(18).toFloat()) }, top = 18) }
        draw(); s.put(box).show()
    }
    val groups get() = listOf(t("من غير", "None"), t("بالتاريخ", "By date"), t("بالنوع", "By kind"), t("بأول حرف", "By letter"), t("بالحجم", "By size"))
    fun everywhere(a: Host, f: (Pane) -> Unit) { for (s in a.stack) (s as? FilesPage)?.tabs?.forEach(f); (a as? MainActivity)?.files?.let { if (it !in a.stack) it.tabs.forEach(f) } }
    fun sort(p: Pane) {
        val a = p.a; val s = Sheet(a, t("الترتيب", "Order")); val box = a.col(); val here = Look.own(p.loc) != null
        val l = listOf(Triple(By.NAME, t("الاسم", "Name"), t("أ ← ي", "A to Z") to t("ي ← أ", "Z to A")), Triple(By.DATE, t("التاريخ", "Date"), t("الأقدم الأول", "Oldest first") to t("الأحدث الأول", "Newest first")), Triple(By.SIZE, t("الحجم", "Size"), t("الأصغر الأول", "Smallest first") to t("الأكبر الأول", "Largest first")), Triple(By.TYPE, t("النوع", "Kind"), t("أ ← ي", "A to Z") to t("ي ← أ", "Z to A")))
        fun draw() { box.removeAllViews(); val k = p.look; for ((b, n, w) in l) { val on = k.by == b.ordinal; box.put(a.row(a.text(n, 15.5, K.TEXT, if (on) 600 else 500).grow(), a.chip(w.first, on && !k.down) { p.view(k.with(by = b.ordinal, down = false), here); draw() }, a.chip(w.second, on && k.down) { p.view(k.with(by = b.ordinal, down = true), here); draw() }, gap = 7).pad(6, 0), top = if (box.childCount == 0) 0 else 9) }
            box.put(a.group(a.item(R.drawable.ic_folder, t("الفولدرات الأول", "Folders first"), null, Toggle(a, Opt.foldersFirst, t("الفولدرات الأول", "Folders first")) { Opt.foldersFirst = it; p.view(k, here); p.load(false) }), a.item(R.drawable.ic_eye, t("اظهر الملفات المخفية", "Show hidden files"), null, Toggle(a, Opt.hidden, t("اظهر الملفات المخفية", "Show hidden files")) { Opt.hidden = it; a.stack.forEach { x -> x.changed(emptySet()) } })).apply { background = round(K.BG, a.dp(18).toFloat()) }, top = 16) }
        draw(); s.put(box).show()
    }
    /** The address of a folder, to copy or to type another one. */
    fun address(p: Pane, l: Loc) {
        val a = p.a; val s = Sheet(a, t("المسار", "Path")); val f = Field(a, "", l.path, ltr = true); s.put(f)
        fun go() { val x = f.value.trim().trimEnd('/').ifEmpty { "/" }; later({ l.fs.stat(x) }, { f.error(Words.fail(it, x)) }) { n -> if (n == null) f.error(t("مفيش حاجة بالمسار ده.", "Nothing is at that path.")) else { s.dismiss(); if (n.dir) p.go(n.loc) else Acts(a).open(n) } } }
        f.onDone = ::go; s.put(a.row(a.button(t("روح", "Go"), true) { go() }.grow(), a.button(t("انسخ المسار", "Copy the path"), false, R.drawable.ic_copy) { s.dismiss(); Acts(a).copy(l.path, t("المسار اتنسخ", "The path is copied")) }.grow(), gap = 10)).show()
    }
}

/** A closer look at a file while the finger is held on it: slide to the next one, pull up to open, or let go and choose. */
class Glance(private val a: Host, n0: Node, private val from: RectF, private val list: FilesView) : FilesView.Peek {
    private var n = n0; private val root = FrameLayout(a); private val card = a.col(); private val face = Face(); private val name = a.text("", 16.5, K.TEXT, 600, 2).free(); private val line = a.text("", 13, K.SOFT, 400, 2); private val hint = a.text(t("اسحب لفوق وهيفتح، أو على الجنب للي بعده", "Pull up to open, or sideways for the next"), 12.5, K.DIM, 500).mid(); private val acts = LinearLayout(a); private var gone = false; private var film: MediaPlayer? = null; private val tex = TextureView(a); private var held = true
    init {
        root.setBackgroundColor(0); root.isClickable = true; root.setOnClickListener { if (!held) close() }
        val box = FrameLayout(a).apply { background = round(K.BG, a.dp(20).toFloat()); clipToOutline = true; addView(face, FrameLayout.LayoutParams(-1, -1)); addView(tex, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER)); tex.visibility = View.GONE }
        val h = (a.resources.displayMetrics.heightPixels * .4f).toInt(); card.apply { background = round(K.CARD, a.dp(28).toFloat()); pad(12); isClickable = true; elevation = a.dp(18).toFloat(); addView(box, LinearLayout.LayoutParams(-1, h)); put(name, top = 13, side = 6); put(line, top = 4, side = 6); put(hint, top = 14, bottom = 8); put(acts, top = 8); acts.visibility = View.GONE }
        val w = minOf(a.resources.displayMetrics.widthPixels - a.dp(44), a.dp(430)); root.addView(card, FrameLayout.LayoutParams(w, -2, Gravity.CENTER)); a.over.addView(root, FrameLayout.LayoutParams(-1, -1)); a.glance = this
        card.post { card.pivotX = card.width / 2f; card.pivotY = card.height / 2f }; val l = IntArray(2); list.getLocationOnScreen(l); val b = IntArray(2); a.base.getLocationOnScreen(b); val dx = l[0] - b[0] + from.centerX() - a.base.width / 2f; val dy = l[1] - b[1] + from.centerY() - a.base.height / 2f
        Ease.run(280, by = Ease.spring) { val k = it.coerceIn(0f, 1f); root.setBackgroundColor(fade(0xCC000000.toInt(), k)); card.scaleX = lerp(.25f, 1f, it); card.scaleY = card.scaleX; card.alpha = minOf(1f, k * 2); card.translationX = dx * (1 - it); card.translationY = dy * (1 - it) }
        tell()
    }
    private fun tell() { stopFilm(); name.text = Places.known(n.loc) ?: n.name; line.text = listOf(if (n.dir) "" else size(n.size), date(n.time, true)).filter { it.isNotEmpty() }.joinToString("  ·  "); face.of(n); val me = n
        if (n.dir) later({ n.fs.list(n.path) }) { l -> if (me === n && !gone) { val f = l.count { !it.dir }; line.text = listOf(if (l.isEmpty()) t("فاضي", "Empty") else "", if (l.size > f) folders((l.size - f).toLong()) else "", if (f > 0) files(f.toLong()) else "", date(n.time)).filter { it.isNotEmpty() }.joinToString("  ·  "); face.inside(Order(By.NAME, false, true).sort(l.filter { Opt.hidden || !it.name.startsWith(".") }).take(9)) } }
        else if (Type.of(n) == Type.TEXT || Type.of(n) == Type.CODE) later({ val b = n.fs.read(n.path).use { i -> val q = ByteArray(3000); var k = 0; while (k < q.size) { val r = i.read(q, k, q.size - k); if (r < 0) break; k += r }; q.copyOf(k) }; if (Texts.looksLikeText(b, b.size)) Texts.read(b).text else "" }) { s -> if (me === n && !gone) face.words(s) }
        else if (Type.of(n) == Type.VIDEO && n.fs === Places.phone) card.postDelayed({ if (me === n && !gone) play() }, 260) }
    private fun play() { val m = MediaPlayer(); film = m; val go = { s: SurfaceTexture -> try { m.setSurface(Surface(s)); m.setDataSource(n.path); m.setVolume(0f, 0f); m.isLooping = true; m.setOnPreparedListener { x -> if (!gone && film === x) { val W = face.width.toFloat(); val H = face.height.toFloat(); if (x.videoWidth > 0) { val k = minOf(W / x.videoWidth, H / x.videoHeight); tex.layoutParams = FrameLayout.LayoutParams((x.videoWidth * k).toInt(), (x.videoHeight * k).toInt(), Gravity.CENTER) }; x.start() } }; m.setOnErrorListener { _, _, _ -> stopFilm(); true }; m.prepareAsync() } catch (e: Exception) { stopFilm() } }
        tex.surfaceTextureListener = object : TextureView.SurfaceTextureListener { override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) { if (film === m) go(s) }; override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) {}; override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}; override fun onSurfaceTextureDestroyed(s: SurfaceTexture) = true }; tex.visibility = View.VISIBLE; if (tex.isAvailable) tex.surfaceTexture?.let(go) }
    private fun stopFilm() { film?.let { film = null; runCatching { it.release() } }; tex.visibility = View.GONE }
    override fun show(n: Node) { this.n = n; Ease.run(200) { card.alpha = .55f + .45f * it; face.scaleX = .94f + .06f * it; face.scaleY = face.scaleX }; tell() }
    override fun pull(y: Float) { val k = (-y / a.dp(110)).coerceIn(0f, 1f); card.translationY = minOf(0f, y) * .45f; hint.setTextColor(mix(K.DIM, K.TEXT, k)); hint.text = if (k > .55f) t("كمّل لفوق وهيفتح", "Keep going to open") else t("اسحب لفوق وهيفتح، أو على الجنب للي بعده", "Pull up to open, or sideways for the next") }
    override fun open() { val x = n; close(true); list.owner?.open(x, list.rect(x) ?: from) }
    override fun cancel() { close() }
    override fun stay() { held = false; val f = card.translationY; Ease.run(200, f, 0f) { card.translationY = it }; hint.visibility = View.GONE; acts.removeAllViews(); val x = n
        fun b(r: Int, s: String, f: () -> Unit) = acts.addView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; addView(a.icon(r, 22), LinearLayout.LayoutParams(a.dp(22), a.dp(22))); addView(a.text(s, 11.5, K.TEXT, 500, 1).mid(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(5) }); minimumHeight = a.dp(58); background = a.press(K.CLEAR, 18); tap(s) { close(); f() }; springy() }, LinearLayout.LayoutParams(0, -2, 1f))
        val arc = n.fs is ArcFs; b(R.drawable.ic_out, t("افتح", "Open")) { list.owner?.open(x, list.rect(x) ?: from) }; b(R.drawable.ic_all, t("حدّد", "Select")) { list.pick(x, true) }; if (!arc) b(R.drawable.ic_share, t("ابعت", "Send")) { Acts(a).share(listOf(x)) }; if (x.fs.writable && !arc) b(R.drawable.ic_bin, if (Places.bin(x.loc) != null) t("للسلة", "Bin") else t("امسح", "Delete")) { Acts(a).bin(listOf(x)) }; b(R.drawable.ic_more, t("المزيد", "More")) { list.owner?.menu(x, list.rect(x) ?: from) }
        acts.visibility = View.VISIBLE; acts.alpha = 0f; Ease.run(220) { acts.alpha = it; acts.translationY = a.dp(14) * (1 - it) } }
    fun close(now: Boolean = false): Boolean { if (gone) return false; gone = true; stopFilm(); a.glance = null; if (now || Ease.still) a.over.removeView(root) else Ease.run(170, 1f, 0f, Ease.both, { a.over.removeView(root) }) { root.setBackgroundColor(fade(0xCC000000.toInt(), it)); card.alpha = it; card.scaleX = .9f + .1f * it; card.scaleY = card.scaleX }; return true }
    /** What the file looks like, as large as it gets here. */
    private inner class Face : View(a) { private val art = Art(a); private var x: Node? = null; private var l: List<Node> = emptyList(); private var s = ""; private var w: android.text.StaticLayout? = null; private val p = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = a.sp(12.5); color = K.TEXT; typeface = a.face(400) }
        fun of(n: Node) { x = n; l = emptyList(); s = ""; w = null; invalidate() }; fun inside(k: List<Node>) { l = k; invalidate() }; fun words(k: String) { s = k; w = null; invalidate() }
        override fun onDraw(c: Canvas) { val n = x ?: return; val W = width.toFloat(); val H = height.toFloat(); val d = a.dp(1).toFloat()
            if (l.isNotEmpty()) { val k = 3; val z = minOf(W / k, H / k); val s0 = z * .62f; val left = (W - z * k) / 2; for ((i, m) in l.withIndex()) { val q = if (layoutDirection == LAYOUT_DIRECTION_RTL) k - 1 - i % k else i % k; val cx = left + q * z + z / 2; val y = i / k * z + 6 * d; art.node(c, m, cx - s0 / 2, y, s0, thumb = Thumbs.pic(m, s0.toInt()) { invalidate() }); p.textAlign = Paint.Align.CENTER; val nm = android.text.TextUtils.ellipsize(Places.known(m.loc) ?: m.name, p, z - 8 * d, android.text.TextUtils.TruncateAt.END).toString(); c.drawText(nm, cx, y + s0 + 17 * d, p); p.textAlign = Paint.Align.LEFT }; return }
            if (s.isNotEmpty()) { val z = w ?: android.text.StaticLayout.Builder.obtain(s, 0, s.length, p, (W - 32 * d).toInt()).setTextDirection(android.text.TextDirectionHeuristics.FIRSTSTRONG_LTR).build().also { w = it }; c.save(); c.translate(16 * d, 14 * d); z.draw(c); c.restore(); return }
            val t = Thumbs.pic(n, 720) { invalidate() }; if (t != null && Type.of(n) != Type.APK) { val b = t.b; val k = minOf(W / b.width, H / b.height); val iw = b.width * k; val ih = b.height * k; art.photo(c, t, (W - iw) / 2, (H - ih) / 2, iw, ih, 14 * d) } else { val z = minOf(W, H) * .55f; art.node(c, n, (W - z) / 2, (H - z) / 2, z, if (n.dir) 1f else 0f, thumb = t) } }
    }
}
