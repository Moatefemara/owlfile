package com.owlfile.app

import android.app.ActivityManager
import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.LruCache
import android.util.Size
import com.owlfile.core.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Who waits for an answer that is being worked out. Several views may want the same one. */
class Waiting {
    private val m = HashMap<String, ArrayList<() -> Unit>>()
    /** True for the first to ask, who has to do the work. */
    @Synchronized fun add(k: String, f: () -> Unit): Boolean { val l = m[k]; if (l == null) { m[k] = arrayListOf(f); return true }; if (l.size < 8 && f !in l) l.add(f); return false }
    @Synchronized fun take(k: String): List<() -> Unit> = m.remove(k) ?: emptyList()
    @Synchronized fun look(k: String): List<() -> Unit> = m[k]?.toList() ?: emptyList()
    fun done(k: String) { val l = take(k); ui.post { l.forEach { it() } } }
}

/** A small picture, ready to be drawn. */
class Pic(val b: Bitmap, val rough: Boolean) { val shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP); val born = SystemClock.uptimeMillis() }

/** How wide pictures are for their height, once something has read it. */
object Ratios { private val m = LruCache<String, Float>(12000); private fun k(n: Node) = n.key + n.time; operator fun get(n: Node): Float? = m[k(n)]; fun put(n: Node, r: Float) { if (r > 0) m.put(k(n), r.coerceIn(.4f, 3f)) } }

/** Small pictures of what is inside files, made once and kept. */
object Thumbs {
    private val hard = Build.VERSION.SDK_INT >= 29 && Build.FINGERPRINT != "robolectric"
    private val room by lazy { val m = App.me.getSystemService(ActivityManager::class.java); if (m.isLowRamDevice) 40 shl 10 else (m.memoryClass * 1024 * 2 / 3).coerceIn(64 shl 10, 160 shl 10) }
    private val mem by lazy { object : LruCache<String, Pic>(room) { override fun sizeOf(k: String, v: Pic) = maxOf(1, v.b.allocationByteCount / 1024) } }
    private val none: MutableSet<String> = ConcurrentHashMap.newKeySet(); private val busy = Waiting()
    /** Pictures, films and the rest wait in lines of their own, so that one slow film holds up nobody. */
    private class Lane(n: Int, name: String) {
        val line = object : LinkedBlockingDeque<Runnable>() { override fun offer(e: Runnable) = if ((e as? Work)?.early == true) super.offerLast(e) else super.offerFirst(e) }
        val pool = ThreadPoolExecutor(n, n, 5, TimeUnit.SECONDS, line) { r -> Thread(r, "owl-$name").apply { priority = 4; isDaemon = true } }.apply { allowCoreThreadTimeOut(true) }
    }
    private val cores = Runtime.getRuntime().availableProcessors()
    private val still = Lane((cores - 2).coerceIn(3, 6), "thumb"); private val films = Lane(if (cores > 4) 4 else 3, "film"); private val rest = Lane(2, "cover"); private val away = Lane(2, "far")
    private val home by lazy { File(App.me.cacheDir, "thumbs").apply { mkdirs() } }
    private val kinds = setOf(Type.IMAGE, Type.VIDEO, Type.AUDIO, Type.APK, Type.PDF)
    fun able(n: Node) = Opt.thumbs && !n.dir && n.size > 0 && Type.of(n) in kinds && n.ext != "svg" && n.ext != "psd" && (n.fs === Places.phone || Type.of(n) == Type.IMAGE && (n.fs.id == "vault" || n.fs.id.startsWith("saf") && n.size < 40L shl 20 || n.fs.id.startsWith("net") && n.size < 6L shl 20))
    private fun step(px: Int) = if (px <= 170) 160 else if (px <= 380) 360 else 720
    /** The picture if it is at hand, or a smaller one that is. If not it is made, and [ready] is called when it is. In a [hurry] nothing is started. */
    fun pic(n: Node, px: Int, hurry: Boolean = false, early: Boolean = false, ready: () -> Unit): Pic? {
        if (!able(n)) return null; val b = step(px); val id = "${n.key}|${n.size}|${n.time}|"; val k = id + b
        val had = mem[k]; if (had != null) return had
        val other = if (b == 160) mem[id + 360] ?: mem[id + 720] else if (b == 360) mem[id + 720] ?: mem[id + 160] else mem[id + 360] ?: mem[id + 160]
        if (hurry || k in none || !busy.add(k, ready)) return other
        send(Work(k, n, b, early), if (n.fs !== Places.phone) away else still); return other
    }
    private fun send(w: Work, lane: Lane) { while (lane.line.size > 140) (lane.line.pollLast() as? Work)?.let { busy.take(it.k) }; lane.pool.execute(w) }
    /** A small one to measure, made here and now, away from the screen. */
    fun small(n: Node): Bitmap? { val k = "${n.key}|${n.size}|${n.time}|160"; val f = File(home, sha(k).take(32)); if (f.exists()) BitmapFactory.decodeFile(f.path)?.let { return it }; val b = make(n, 160) {} ?: return null; try { f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 86, it) } } catch (e: Exception) { f.delete() }; return b }
    fun get(n: Node, px: Int, ready: () -> Unit): Bitmap? = pic(n, px, ready = ready)?.b
    /** Whether a better picture of [n] is still on its way. */
    fun wanted(n: Node, px: Int): Boolean { if (!able(n)) return false; val k = "${n.key}|${n.size}|${n.time}|${step(px)}"; return k !in none && mem[k] == null }
    private class Work(val k: String, val n: Node, val px: Int, val early: Boolean, val known: Boolean = false) : Runnable {
        override fun run() { var on = false; try {
            val f = File(home, sha(k).take(32)); val keep = n.fs.id != "vault"; val o = BitmapFactory.Options(); if (hard) o.inPreferredConfig = Bitmap.Config.HARDWARE
            var b = if (keep && f.exists()) BitmapFactory.decodeFile(f.path, o)?.also { if (System.currentTimeMillis() - f.lastModified() > 86400_000L) f.setLastModified(System.currentTimeMillis()) } else null
            if (b != null) Ratios.put(n, b.width.toFloat() / b.height)
            // One that is kept already is only read, however slow it was to make. The slow ones go on in their own line.
            else if (!known && n.fs === Places.phone && Type.of(n) != Type.IMAGE) { on = true; send(Work(k, n, px, early, true), if (Type.of(n) == Type.VIDEO) films else rest); return }
            else {
                b = make(n, px) { r -> mem.put(k, Pic(fast(r), true)); val l = busy.look(k); ui.post { l.forEach { it() } } }
                if (b != null) { Ratios.put(n, b.width.toFloat() / b.height); if (keep) try { f.outputStream().use { s -> @Suppress("DEPRECATION") b!!.compress(if (b!!.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 86, s) } } catch (e: Exception) { f.delete() }; b = fast(b!!) }
            }
            if (b != null) mem.put(k, Pic(b, false)) else none.add(k)
        } catch (e: Throwable) { none.add(k) } finally { if (!on) busy.done(k) } }
    }
    /** Kept where the screen's own chip reads it, so that scrolling has nothing to carry over. */
    private fun fast(b: Bitmap): Bitmap = if (!hard || b.config == Bitmap.Config.HARDWARE) b else b.copy(Bitmap.Config.HARDWARE, false)?.also { b.recycle() } ?: b
    private fun fit(b: Bitmap?, px: Int): Bitmap? { if (b == null || b.width == 0 || b.height == 0) return null; val k = px.toFloat() / minOf(b.width, b.height); val z = if (k >= 1f) b else Bitmap.createScaledBitmap(b, maxOf(1, (b.width * k).toInt()), maxOf(1, (b.height * k).toInt()), true); val most = px * 5 / 2
        // Long strips keep their middle.
        return if (z.width <= most && z.height <= most) z else Bitmap.createBitmap(z, maxOf(0, (z.width - most) / 2), if (z.height > most) 0 else maxOf(0, (z.height - most) / 2), minOf(z.width, most), minOf(z.height, most)) }
    private fun make(n: Node, px: Int, rough: (Bitmap) -> Unit): Bitmap? {
        if (n.fs !== Places.phone) { val b = n.fs.read(n.path).use { it.readBytes() }; return fit(Pics.decode(b, px), px) }
        return when (Type.of(n)) {
            Type.IMAGE -> { if (n.size > 600_000 && (n.ext == "jpg" || n.ext == "jpeg")) inner(n)?.let { b -> if (minOf(b.width, b.height) >= px * 3 / 4) return fit(b, px); if (minOf(b.width, b.height) >= 90) rough(b) }; fit(Pics.decode(File(n.path), px), px) }
            Type.VIDEO -> fit(film(n, px), px)
            Type.AUDIO -> fit(meta(n) { it.embeddedPicture?.let { b -> Pics.decode(b, px) } }, px)
            Type.PDF -> ParcelFileDescriptor.open(File(n.path), ParcelFileDescriptor.MODE_READ_ONLY).use { d -> PdfRenderer(d).use { r -> r.openPage(0).use { g -> val k = px.toFloat() / minOf(g.width, g.height); Bitmap.createBitmap(maxOf(1, (g.width * k).toInt()), maxOf(1, minOf(px * 5 / 2, (g.height * k).toInt())), Bitmap.Config.ARGB_8888).also { b -> b.eraseColor(-1); g.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY); b.setHasAlpha(false) } } } }
            Type.APK -> { val pm = App.me.packageManager; pm.getPackageArchiveInfo(n.path, 0)?.applicationInfo?.let { i -> i.sourceDir = n.path; i.publicSourceDir = n.path; Pics.of(i.loadIcon(pm), px) } }
            else -> null
        }
    }
    /** The small picture that a camera put inside the large one. Reading it takes a few thousand bytes instead of millions. */
    private fun inner(n: Node): Bitmap? {
        val h = Head.of(n.fs, n.path) ?: return null; Ratios.put(n, h.ratio); val t = h.thumb ?: return null; var b = BitmapFactory.decodeByteArray(t, 0, t.size) ?: return null
        // Some cameras fill it up with black bars to a fixed shape. What is cut away is what the large one doesn't have.
        if (h.w > 0 && h.h > 0) { val r = h.w.toFloat() / h.h; val q = b.width.toFloat() / b.height; if (q > r * 1.03f) { val w = (b.height * r).toInt(); b = Bitmap.createBitmap(b, (b.width - w) / 2, 0, w, b.height) } else if (q < r / 1.03f) { val w = (b.width / r).toInt(); b = Bitmap.createBitmap(b, 0, (b.height - w) / 2, b.width, w) } }
        return if (h.turn == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(h.turn.toFloat()) }, true)
    }
    private fun film(n: Node, px: Int): Bitmap? = meta(n) { m ->
        m.embeddedPicture?.let { Pics.decode(it, px) }?.let { return@meta it }
        val w = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0; val h = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0; val long = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0; if (long > 0) Lengths.put(n, long)
        val turned = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION).let { it == "90" || it == "270" }; if (w > 0 && h > 0) Ratios.put(n, if (turned) h.toFloat() / w else w.toFloat() / h)
        // The nearest whole picture near the start. The very first one is often black.
        val at = minOf(long * 100, 3_000_000L)
        if (Build.VERSION.SDK_INT >= 27 && w > 0 && h > 0) { val k = px.toFloat() / minOf(w, h); if (k < 1f) m.getScaledFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, (w * k).toInt().coerceAtLeast(2), (h * k).toInt().coerceAtLeast(2)) else m.getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) } else m.getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
    } ?: if (Build.VERSION.SDK_INT >= 29) try { ThumbnailUtils.createVideoThumbnail(File(n.path), Size(px, px), null) } catch (e: java.io.IOException) { null } else null
    private fun <T> meta(n: Node, f: (MediaMetadataRetriever) -> T?): T? { val m = MediaMetadataRetriever(); return try { m.setDataSource(n.path); f(m) } catch (e: Exception) { null } finally { try { m.release() } catch (e: Exception) { } } }
    /** Old pictures make room when there are many. */
    fun tidy() { val l = home.listFiles() ?: return; if (l.size > 9000) l.map { it to it.lastModified() }.sortedBy { it.second }.take(l.size - 6000).forEach { it.first.delete() } }
    fun clear() { mem.evictAll(); none.clear(); home.listFiles()?.forEach { it.delete() } }
    val weight get() = home.listFiles()?.sumOf { it.length() } ?: 0L
}

/** How long films are, learnt while their pictures are made. */
object Lengths { private val m = LruCache<String, Long>(3000); operator fun get(n: Node): Long? = m[n.key + n.time]; fun put(n: Node, v: Long) { m.put(n.key + n.time, v) } }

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

/** What a folder holds, asked once off the screen's thread: how many things, and a picture that can look out of it. */
object Counts {
    class Had(val n: Int, val face: String?)
    private val m = LruCache<String, Had>(6000); private val busy = Waiting()
    private val line = object : LinkedBlockingDeque<Runnable>() { override fun offer(e: Runnable) = super.offerFirst(e) }
    private val pool = ThreadPoolExecutor(3, 3, 5, TimeUnit.SECONDS, line) { r -> Thread(r, "owl-count").apply { priority = 4; isDaemon = true } }.apply { allowCoreThreadTimeOut(true) }
    fun had(n: Node, ready: () -> Unit): Had? {
        if (n.fs !== Places.phone && n.fs.id != "vault" && !n.fs.id.startsWith("arc:")) return null; val k = "${n.key}|${n.time}|${Opt.hidden}"; m[k]?.let { return it }
        if (busy.add(k, ready)) pool.execute { val v = try { if (n.fs === Places.phone) { var c = 0; var f: String? = null; for (x in File(n.path).list() ?: throw java.io.IOException()) { if (!Opt.hidden && x.startsWith(".")) continue; c++; if (x.length < 200 && Type.of(extOf(x)) == Type.IMAGE && !x.startsWith(".") && (f == null || x > f)) f = x }; Had(c, f?.let { join(n.path, it) }) } else Had(n.fs.list(n.path).size, null) } catch (e: Exception) { Had(-1, null) }; m.put(k, v); busy.done(k) }
        return null
    }
    fun get(n: Node, ready: () -> Unit): Int? = had(n, ready)?.n?.takeIf { it >= 0 }
    private val faces = LruCache<String, Node>(600)
    /** The file whose picture looks out of a folder. */
    fun face(n: Node, ready: () -> Unit): Node? { val f = had(n, ready)?.face ?: return null; faces[f]?.let { return it }; if (busy.add(f, ready)) pool.execute { try { Places.phone.look(f)?.let { faces.put(f, it) } } catch (e: Exception) { }; busy.done(f) }; return null }
}
