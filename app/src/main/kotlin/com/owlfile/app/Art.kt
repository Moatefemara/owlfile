package com.owlfile.app

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.util.Size
import com.owlfile.core.*
import java.io.File
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Pictures of files, drawn: the steel folder of the mark, and a sheet for everything else. */
class Art(private val c: Context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); private val path = Path(); private val glyphs = HashMap<Int, Drawable>(); private val r = RectF(); private val shaders = HashMap<Long, Shader>(); private val clip = Path()
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = c.face(600); textAlign = Paint.Align.CENTER }
    fun glyph(cv: Canvas, res: Int, x: Float, y: Float, s: Float, color: Int, a: Int = 255) { val d = glyphs.getOrPut(res) { c.getDrawable(res)!!.mutate() }; d.setTint(color); d.alpha = a; d.setBounds((x - s / 2).toInt(), (y - s / 2).toInt(), (x + s / 2).toInt(), (y + s / 2).toInt()); d.draw(cv) }
    private fun grad(k: Int, s: Float, make: () -> Shader) = shaders.getOrPut(k.toLong() shl 32 or s.toInt().toLong()) { if (shaders.size > 60) shaders.clear(); make() }

    /** The folder. [open] slides its pocket down until the eye inside looks out. */
    fun folder(cv: Canvas, x: Float, y: Float, s: Float, open: Float = 0f, res: Int = 0, a: Int = 255, lookX: Float = 0f, lookY: Float = 0f) {
        cv.save(); cv.translate(x, y); val h = s * .82f; cv.translate(0f, (s - h) / 2); val w = s; val q = s * .13f; p.style = Paint.Style.FILL
        val hi = if (K.dark) 0xFFC9CDD2.toInt() else 0xFFB9BEC5.toInt(); val lo = if (K.dark) 0xFF6D747D.toInt() else 0xFF7B828B.toInt()
        p.shader = grad(1, s) { LinearGradient(0f, 0f, w * .4f, h, if (K.dark) 0xFF3C4148.toInt() else 0xFF5A6069.toInt(), if (K.dark) 0xFF24272B.toInt() else 0xFF3C4148.toInt(), Shader.TileMode.CLAMP) }; p.alpha = a
        r.set(w * .03f, h * .03f, w * .97f, h); cv.drawRoundRect(r, q, q, p); p.shader = null
        if (open > .02f) {
            val cx = w * .5f; val cy = h * .42f; val R = s * .285f; p.color = 0xFF08090A.toInt(); p.alpha = a; cv.drawCircle(cx, cy, R, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = s * .045f; p.color = 0xFFD9DCE0.toInt(); p.alpha = a; cv.drawCircle(cx, cy, R, p); p.strokeWidth = s * .022f; p.color = 0xFF7B828B.toInt(); p.alpha = a
            for (i in 0 until 12) { val g = i * Math.PI / 6 + open * .9; cv.drawLine(cx + R * .55f * Math.cos(g).toFloat(), cy + R * .55f * Math.sin(g).toFloat(), cx + R * .92f * Math.cos(g + .55).toFloat(), cy + R * .92f * Math.sin(g + .55).toFloat(), p) }
            p.style = Paint.Style.FILL; val px = cx + lookX * R * .22f; val py = cy + lookY * R * .2f; p.color = 0xFF9DA3AB.toInt(); p.alpha = a; cv.drawCircle(px, py, R * .52f, p); p.color = 0xFF050506.toInt(); p.alpha = a; cv.drawCircle(px, py, R * .44f, p); p.color = Color.WHITE; p.alpha = a; cv.drawCircle(px - R * .15f, py - R * .16f, R * .1f, p)
        }
        val drop = h * .36f * open; val low = h * .34f + drop; val high = h * .2f + drop
        path.rewind(); path.moveTo(0f, low + q * .5f); path.quadTo(0f, low, q * .5f, low); path.lineTo(w * .36f, low); path.cubicTo(w * .43f, low, w * .43f, high, w * .5f, high); path.lineTo(w - q * .5f, high); path.quadTo(w, high, w, high + q * .5f); path.lineTo(w, h - q); path.quadTo(w, h, w - q, h); path.lineTo(q, h); path.quadTo(0f, h, 0f, h - q); path.close()
        p.shader = grad(2, s) { LinearGradient(0f, h * .3f, w, h * .75f, intArrayOf(lo, hi, if (K.dark) 0xFF969CA4.toInt() else 0xFF9DA4AC.toInt()), floatArrayOf(0f, .52f, 1f), Shader.TileMode.CLAMP) }; p.alpha = a; cv.drawPath(path, p)
        p.shader = grad(3, s) { LinearGradient(0f, h * .45f, 0f, h, 0, 0x55000000, Shader.TileMode.CLAMP) }; p.alpha = a; cv.drawPath(path, p); p.shader = null
        p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(1f, s * .022f); p.color = 0xCCFFFFFF.toInt(); p.alpha = a * 7 / 10; path.rewind(); path.moveTo(q * .5f, low); path.lineTo(w * .36f, low); path.cubicTo(w * .43f, low, w * .43f, high, w * .5f, high); path.lineTo(w - q * .5f, high); cv.drawPath(path, p); p.style = Paint.Style.FILL
        if (res != 0) glyph(cv, res, w * .5f, (h * .66f) + drop * .55f, s * .36f * (1 - open * .3f), 0xFF1B1D20.toInt(), a)
        cv.restore()
    }
    private val stamps = LruCache<String, Bitmap>(64); private val q = Paint(Paint.FILTER_BITMAP_FLAG)
    fun badge(n: Node): Int = if (n.fs !== Places.phone) 0 else when (n.name.lowercase()) { "download", "downloads", "التنزيلات" -> R.drawable.ic_download; "dcim", "camera", "pictures", "screenshots", "الصور" -> R.drawable.ic_image; "movies", "videos", "video", "الفيديوهات" -> R.drawable.ic_video; "music", "audio", "ringtones", "notifications", "alarms", "podcasts", "recordings", "الصوتيات" -> R.drawable.ic_audio; "documents", "المستندات" -> R.drawable.ic_doc; "android" -> R.drawable.ic_gear; "drawings", "cad", "autocad", "الرسومات" -> R.drawable.ic_drawing; else -> 0 }
    fun sign(t: Type): Int = when (t) { Type.IMAGE -> R.drawable.ic_image; Type.VIDEO -> R.drawable.ic_video; Type.AUDIO -> R.drawable.ic_audio; Type.ARCHIVE -> R.drawable.ic_archive; Type.APK -> R.drawable.ic_apk; Type.DRAWING -> R.drawable.ic_drawing; Type.BOOK -> R.drawable.ic_book; Type.FONT -> R.drawable.ic_text; Type.CODE -> R.drawable.ic_hex; else -> 0 }

    /** A sheet with a folded corner and the kind of file written on it. */
    fun sheet(cv: Canvas, x: Float, y: Float, s: Float, type: Type, ext: String, a: Int = 255) {
        cv.save(); cv.translate(x + s * .11f, y + s * .03f); val w = s * .78f; val h = s * .94f; val q = s * .1f; val f = s * .22f
        path.rewind(); path.moveTo(q, 0f); path.lineTo(w - f, 0f); path.lineTo(w, f); path.lineTo(w, h - q); path.quadTo(w, h, w - q, h); path.lineTo(q, h); path.quadTo(0f, h, 0f, h - q); path.lineTo(0f, q); path.quadTo(0f, 0f, q, 0f); path.close()
        p.style = Paint.Style.FILL; p.shader = grad(4, s) { LinearGradient(0f, 0f, w, h, if (K.dark) 0xFF3A3F45.toInt() else 0xFFFFFFFF.toInt(), if (K.dark) 0xFF26292D.toInt() else 0xFFE6E9EC.toInt(), Shader.TileMode.CLAMP) }; p.alpha = a; cv.drawPath(path, p); p.shader = null
        p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(1f, s * .02f); p.color = if (K.dark) 0xFF565C64.toInt() else 0xFFB4BAC1.toInt(); p.alpha = a; cv.drawPath(path, p); p.style = Paint.Style.FILL
        path.rewind(); path.moveTo(w - f, 0f); path.lineTo(w - f, f - q * .5f); path.quadTo(w - f, f, w - f + q * .5f, f); path.lineTo(w, f); path.close(); p.color = if (K.dark) 0xFF6D747D.toInt() else 0xFFC3C8CE.toInt(); p.alpha = a; cv.drawPath(path, p)
        val g = sign(type); val e = ext.uppercase(java.util.Locale.ROOT).take(5); val ink = if (K.dark) 0xFFD9DCE0.toInt() else 0xFF3C4148.toInt()
        if (g != 0) glyph(cv, g, w / 2, h * (if (e.isEmpty()) .52f else .4f), s * .36f, ink, a)
        else { p.color = if (K.dark) 0xFF7B828B.toInt() else 0xFFA6ADB5.toInt(); p.alpha = a; val th = s * .035f; for (i in 0..2) { val ty = h * (.3f + i * .115f); cv.drawRoundRect(w * .18f, ty, w * (if (i == 0) .6f else if (i == 1) .82f else .7f), ty + th, th, th, p) } }
        if (e.isNotEmpty()) { label.textSize = s * (if (e.length > 4) .17f else .205f); val lw = minOf(w * 1.02f, label.measureText(e) + s * .14f); val ly = h * .66f; r.set(w / 2 - lw / 2, ly, w / 2 + lw / 2, ly + s * .25f); p.color = if (K.dark) 0xFFE9EBEE.toInt() else 0xFF2D3136.toInt(); p.alpha = a; cv.drawRoundRect(r, s * .06f, s * .06f, p); label.color = if (K.dark) 0xFF121315.toInt() else 0xFFF6F7F8.toInt(); label.alpha = a; cv.drawText(e, w / 2, r.centerY() + label.textSize * .36f, label) }
        cv.restore()
    }
    private val m = Matrix()
    fun photo(cv: Canvas, b: Bitmap, x: Float, y: Float, w: Float, h: Float, rad: Float, a: Int = 255, video: Boolean = false) {
        val k = maxOf(w / b.width, h / b.height); m.setScale(k, k); m.postTranslate(x + (w - b.width * k) / 2, y + (h - b.height * k) / 2)
        val sh = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP); sh.setLocalMatrix(m); p.style = Paint.Style.FILL; p.shader = sh; p.color = -1; p.alpha = a; r.set(x, y, x + w, y + h); cv.drawRoundRect(r, rad, rad, p); p.shader = null
        if (video) { val q = minOf(w, h) * .19f; p.color = 0xAA0E0F11.toInt(); p.alpha = a * 7 / 10; cv.drawCircle(x + w / 2, y + h / 2, q, p); glyph(cv, R.drawable.ic_playfull, x + w / 2, y + h / 2, q * 1.15f, Color.WHITE, a) }
    }
    /** Whatever suits this file: its own picture when there is one. */
    fun node(cv: Canvas, n: Node, x: Float, y: Float, s: Float, open: Float = 0f, a: Int = 255, thumb: Bitmap? = null, lx: Float = 0f, ly: Float = 0f, still: Boolean = false) {
        val t = Type.of(n)
        // At rest the same few drawings fill the whole list, so each is drawn once and then only stamped.
        if (still && thumb == null && open == 0f && s >= 1f) {
            val b = if (n.dir) badge(n) else 0; val k = (if (n.dir) "d$b" else "f$t.${n.ext.take(5)}") + "|" + s + K.dark
            val z = stamps[k] ?: Bitmap.createBitmap(s.toInt() + 3, s.toInt() + 3, Bitmap.Config.ARGB_8888).also { m -> val o = Canvas(m); if (n.dir) folder(o, 1f, 1f, s, 0f, b) else sheet(o, 1f, 1f, s, t, n.ext); stamps.put(k, m) }
            q.alpha = a; cv.drawBitmap(z, Math.round(x) - 1f, Math.round(y) - 1f, q); return
        }
        if (n.dir) folder(cv, x, y, s, open, badge(n), a, lx, ly) else if (thumb != null) { if (t == Type.APK) photo(cv, thumb, x + s * .04f, y + s * .04f, s * .92f, s * .92f, s * .2f, a) else photo(cv, thumb, x, y, s, s, s * .14f, a, t == Type.VIDEO) } else sheet(cv, x, y, s, t, n.ext, a)
    }
}

/** Who waits for an answer that is being worked out. Several views may want the same one. */
class Waiting {
    private val m = HashMap<String, ArrayList<() -> Unit>>()
    /** True for the first to ask, who has to do the work. */
    @Synchronized fun add(k: String, f: () -> Unit): Boolean { val l = m[k]; if (l == null) { m[k] = arrayListOf(f); return true }; if (l.size < 8) l.add(f); return false }
    @Synchronized fun take(k: String): List<() -> Unit> = m.remove(k) ?: emptyList()
    fun done(k: String) { val l = take(k); ui.post { l.forEach { it() } } }
}

/** Small pictures of what is inside files, made once and kept. */
object Thumbs {
    private val mem = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 1024 / 7).toInt()) { override fun sizeOf(k: String, v: Bitmap) = v.allocationByteCount / 1024 }
    private val none = java.util.Collections.synchronizedSet(HashSet<String>()); private val busy = Waiting()
    private val queue = object : LinkedBlockingDeque<Runnable>() { override fun offer(e: Runnable) = super.offerFirst(e) }
    private val pool = ThreadPoolExecutor(3, 3, 5, TimeUnit.SECONDS, queue) { r -> Thread(r, "owl-thumb").apply { priority = 3; isDaemon = true } }.apply { allowCoreThreadTimeOut(true) }
    private val home by lazy { File(App.me.cacheDir, "thumbs").apply { mkdirs() } }
    private val kinds = setOf(Type.IMAGE, Type.VIDEO, Type.AUDIO, Type.APK, Type.PDF)
    fun able(n: Node) = Opt.thumbs && !n.dir && n.size > 0 && Type.of(n) in kinds && n.ext != "svg" && n.ext != "psd" && (n.fs === Places.phone || Type.of(n) == Type.IMAGE && (n.fs.id == "vault" || n.fs.id.startsWith("saf") && n.size < 40L shl 20 || n.fs.id.startsWith("net") && n.size < 6L shl 20))
    /** The picture if it is at hand. If not it is made, and [ready] is called when it is. */
    fun get(n: Node, px: Int, ready: () -> Unit): Bitmap? {
        if (!able(n)) return null; val b = if (px <= 160) 160 else if (px <= 360) 360 else 640; val k = "${n.key}|${n.size}|${n.time}|$b"
        mem[k]?.let { return it }; if (k in none || !busy.add(k, ready)) return null
        while (queue.size > 90) (queue.pollLast() as? Job)?.let { busy.take(it.k) }
        pool.execute(Job(k, n, b)); return null
    }
    private class Job(val k: String, val n: Node, val px: Int) : Runnable {
        override fun run() { try {
            val f = File(home, sha(k).take(32)); val keep = n.fs.id != "vault"
            val b = (if (keep && f.exists()) BitmapFactory.decodeFile(f.path)?.also { f.setLastModified(System.currentTimeMillis()) } else null) ?: make(n, px)?.also { if (keep) try { f.outputStream().use { o -> @Suppress("DEPRECATION") it.compress(if (it.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 86, o) } } catch (e: Exception) { f.delete() } }
            if (b != null) mem.put(k, b) else none.add(k)
        } catch (e: Throwable) { none.add(k) } finally { busy.done(k) } }
    }
    private fun fit(b: Bitmap?, px: Int): Bitmap? { if (b == null || b.width == 0 || b.height == 0) return null; val k = px.toFloat() / minOf(b.width, b.height); return if (k >= 1f) b else Bitmap.createScaledBitmap(b, maxOf(1, (b.width * k).toInt()), maxOf(1, (b.height * k).toInt()), true) }
    private fun make(n: Node, px: Int): Bitmap? {
        if (n.fs !== Places.phone) { val b = n.fs.read(n.path).use { it.readBytes() }; return fit(Pics.decode(b, px), px) }
        return when (Type.of(n)) {
            Type.IMAGE -> fit(Pics.decode(File(n.path), px), px)
            Type.VIDEO -> fit(if (Build.VERSION.SDK_INT >= 29) try { ThumbnailUtils.createVideoThumbnail(File(n.path), Size(px, px), null) } catch (e: java.io.IOException) { null } else meta(n) { it.frameAtTime }, px)
            Type.AUDIO -> fit(meta(n) { it.embeddedPicture?.let { b -> Pics.decode(b, px) } }, px)
            Type.PDF -> ParcelFileDescriptor.open(File(n.path), ParcelFileDescriptor.MODE_READ_ONLY).use { d -> PdfRenderer(d).use { r -> r.openPage(0).use { g -> val k = px.toFloat() / minOf(g.width, g.height); Bitmap.createBitmap(maxOf(1, (g.width * k).toInt()), maxOf(1, minOf(px * 3, (g.height * k).toInt())), Bitmap.Config.ARGB_8888).also { b -> b.eraseColor(-1); g.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY); b.setHasAlpha(false) } } } }
            Type.APK -> { val pm = App.me.packageManager; pm.getPackageArchiveInfo(n.path, 0)?.applicationInfo?.let { i -> i.sourceDir = n.path; i.publicSourceDir = n.path; Pics.of(i.loadIcon(pm), px) } }
            else -> null
        }
    }
    private fun <T> meta(n: Node, f: (MediaMetadataRetriever) -> T?): T? { val m = MediaMetadataRetriever(); return try { m.setDataSource(n.path); f(m) } catch (e: Exception) { null } finally { try { m.release() } catch (e: Exception) { } } }
    /** Old pictures make room when there are many. */
    fun tidy() { val l = home.listFiles() ?: return; if (l.size > 6000) l.sortedBy { it.lastModified() }.take(l.size - 4000).forEach { it.delete() } }
    fun clear() { mem.evictAll(); none.clear(); home.listFiles()?.forEach { it.delete() } }
    val weight get() = home.listFiles()?.sumOf { it.length() } ?: 0L
}

object Pics {
    fun of(d: Drawable, px: Int): Bitmap { val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888); d.setBounds(0, 0, px, px); d.draw(Canvas(b)); return b }
    /** About [px] on its shorter side, turned the right way up. */
    fun decode(f: File, px: Int): Bitmap? = if (Build.VERSION.SDK_INT >= 28) try { ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, i, _ -> small(d, i.size, px) } } catch (e: java.io.IOException) { null } else old({ f.inputStream() }, px)
    fun decode(b: ByteArray, px: Int): Bitmap? = if (Build.VERSION.SDK_INT >= 28) try { ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(b))) { d, i, _ -> small(d, i.size, px) } } catch (e: java.io.IOException) { null } else old({ b.inputStream() }, px)
    @android.annotation.TargetApi(28) private fun small(d: ImageDecoder, s: Size, px: Int) { d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; val k = minOf(s.width, s.height) / px; if (k > 1) d.setTargetSampleSize(k); d.setOnPartialImageListener { true } }
    private fun old(open: () -> java.io.InputStream, px: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; open().use { BitmapFactory.decodeStream(it, null, o) }; if (o.outWidth <= 0) return null; o.inJustDecodeBounds = false; o.inSampleSize = Integer.highestOneBit(maxOf(1, minOf(o.outWidth, o.outHeight) / px)); val b = open().use { BitmapFactory.decodeStream(it, null, o) } ?: return null
        val turn = try { open().use { when (android.media.ExifInterface(it).getAttributeInt("Orientation", 1)) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f } } } catch (e: Exception) { 0f }
        return if (turn == 0f) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(turn) }, true)
    }
}

/** How many things a folder holds, asked once off the screen's thread. */
object Counts {
    private val m = LruCache<String, Int>(4000); private val busy = Waiting(); private val pool = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "owl-count").apply { priority = 3; isDaemon = true } }
    fun get(n: Node, ready: () -> Unit): Int? { if (n.fs !== Places.phone && n.fs.id != "vault" && !n.fs.id.startsWith("arc:")) return null; val k = "${n.key}|${n.time}|${Opt.hidden}"; m[k]?.let { return it.takeIf { v -> v >= 0 } }; if (busy.add(k, ready)) pool.execute { val v = try { if (n.fs === Places.phone) (File(n.path).list() ?: throw java.io.IOException()).count { Opt.hidden || !it.startsWith(".") } else n.fs.list(n.path).size } catch (e: Exception) { -1 }; m.put(k, v); busy.done(k) }; return null }
}
