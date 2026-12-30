package com.owlfile.app

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.util.LruCache
import com.owlfile.core.*

/** Pictures of files, drawn: the steel folder of the mark, and a sheet for everything else. */
class Art(private val c: Context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); private val path = Path(); private val glyphs = HashMap<Int, Drawable>(); private val r = RectF(); private val shaders = HashMap<Long, Shader>(); private val clip = Path()
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = c.face(600); textAlign = Paint.Align.CENTER }
    fun glyph(cv: Canvas, res: Int, x: Float, y: Float, s: Float, color: Int, a: Int = 255) { val d = glyphs.getOrPut(res) { c.getDrawable(res)!!.mutate() }; d.setTint(color); d.alpha = a; d.setBounds((x - s / 2).toInt(), (y - s / 2).toInt(), (x + s / 2).toInt(), (y + s / 2).toInt()); d.draw(cv) }
    private fun grad(k: Int, s: Float, make: () -> Shader) = shaders.getOrPut(k.toLong() shl 32 or s.toInt().toLong()) { if (shaders.size > 60) shaders.clear(); make() }

    /** The folder. [open] slides its pocket down until the eye inside looks out. */
    fun folder(cv: Canvas, x: Float, y: Float, s: Float, open: Float = 0f, res: Int = 0, a: Int = 255, lookX: Float = 0f, lookY: Float = 0f, face: Pic? = null) {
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
        else if (face != null) { val pw = w * .62f; val ph = h * .56f; cv.save(); cv.rotate(-5f, w * .5f, h * .5f); photo(cv, face, w * .2f, -h * .1f, pw, ph, s * .05f, a); p.style = Paint.Style.STROKE; p.strokeWidth = s * .02f; p.color = 0xCCF6F7F8.toInt(); p.alpha = a * 8 / 10; cv.drawRoundRect(w * .2f, -h * .1f, w * .2f + pw, -h * .1f + ph, s * .05f, s * .05f, p); p.style = Paint.Style.FILL; cv.restore() }
        val drop = h * .36f * open; val low = h * .34f + drop; val high = h * .2f + drop
        path.rewind(); path.moveTo(0f, low + q * .5f); path.quadTo(0f, low, q * .5f, low); path.lineTo(w * .36f, low); path.cubicTo(w * .43f, low, w * .43f, high, w * .5f, high); path.lineTo(w - q * .5f, high); path.quadTo(w, high, w, high + q * .5f); path.lineTo(w, h - q); path.quadTo(w, h, w - q, h); path.lineTo(q, h); path.quadTo(0f, h, 0f, h - q); path.close()
        p.shader = grad(2, s) { LinearGradient(0f, h * .3f, w, h * .75f, intArrayOf(lo, hi, if (K.dark) 0xFF969CA4.toInt() else 0xFF9DA4AC.toInt()), floatArrayOf(0f, .52f, 1f), Shader.TileMode.CLAMP) }; p.alpha = a; cv.drawPath(path, p)
        p.shader = grad(3, s) { LinearGradient(0f, h * .45f, 0f, h, 0, 0x55000000, Shader.TileMode.CLAMP) }; p.alpha = a; cv.drawPath(path, p); p.shader = null
        p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(1f, s * .022f); p.color = 0xCCFFFFFF.toInt(); p.alpha = a * 7 / 10; path.rewind(); path.moveTo(q * .5f, low); path.lineTo(w * .36f, low); path.cubicTo(w * .43f, low, w * .43f, high, w * .5f, high); path.lineTo(w - q * .5f, high); cv.drawPath(path, p); p.style = Paint.Style.FILL
        if (res != 0) glyph(cv, res, w * .5f, (h * .66f) + drop * .55f, s * .36f * (1 - open * .3f), 0xFF1B1D20.toInt(), a)
        cv.restore()
    }
    private val stamps = LruCache<Stamp, Bitmap>(64); private val q = Paint(Paint.FILTER_BITMAP_FLAG)
    fun badge(n: Node): Int = if (n.fs !== Places.phone || n.name.length > 13) 0 else when (n.name.lowercase()) { "download", "downloads", "التنزيلات" -> R.drawable.ic_download; "dcim", "camera", "pictures", "screenshots", "الصور" -> R.drawable.ic_image; "movies", "videos", "video", "الفيديوهات" -> R.drawable.ic_video; "music", "audio", "ringtones", "notifications", "alarms", "podcasts", "recordings", "الصوتيات" -> R.drawable.ic_audio; "documents", "المستندات" -> R.drawable.ic_doc; "android" -> R.drawable.ic_gear; "drawings", "cad", "autocad", "الرسومات" -> R.drawable.ic_drawing; else -> 0 }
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
    fun photo(cv: Canvas, g: Pic, x: Float, y: Float, w: Float, h: Float, rad: Float, a: Int = 255, video: Boolean = false) {
        val b = g.b; val k = maxOf(w / b.width, h / b.height); m.setScale(k, k); m.postTranslate(x + (w - b.width * k) / 2, y + (h - b.height * k) / 2)
        g.shader.setLocalMatrix(m); p.style = Paint.Style.FILL; p.shader = g.shader; p.color = -1; p.alpha = a; r.set(x, y, x + w, y + h); if (rad > 0) cv.drawRoundRect(r, rad, rad, p) else cv.drawRect(r, p); p.shader = null
        if (video) { val q = minOf(w, h) * .19f; p.color = 0xAA0E0F11.toInt(); p.alpha = a * 7 / 10; cv.drawCircle(x + w / 2, y + h / 2, q, p); glyph(cv, R.drawable.ic_playfull, x + w / 2, y + h / 2, q * 1.15f, Color.WHITE, a) }
    }
    /** Whatever suits this file: its own picture when there is one. [face] looks out of a folder. */
    fun node(cv: Canvas, n: Node, x: Float, y: Float, s: Float, open: Float = 0f, a: Int = 255, thumb: Pic? = null, lx: Float = 0f, ly: Float = 0f, still: Boolean = false, face: Pic? = null) {
        val t = Type.of(n)
        // At rest the same few drawings fill the whole list, so each is drawn once and then only stamped.
        if (still && thumb == null && face == null && open == 0f && s >= 1f) {
            val z = stamp(n, t, s); q.alpha = a; cv.drawBitmap(z, Math.round(x) - 1f, Math.round(y) - 1f, q); return
        }
        if (n.dir) folder(cv, x, y, s, open, if (face != null) 0 else badge(n), a, lx, ly, face) else if (thumb != null) { if (t == Type.APK) photo(cv, thumb, x + s * .04f, y + s * .04f, s * .92f, s * .92f, s * .2f, a) else photo(cv, thumb, x, y, s, s, s * .14f, a, t == Type.VIDEO) } else sheet(cv, x, y, s, t, n.ext, a)
    }
    private class Stamp(val t: Type, val e: String, val b: Int, val s: Float, val dark: Boolean) { override fun hashCode() = (e.hashCode() * 31 + b) * 31 + s.toInt() + t.ordinal; override fun equals(other: Any?) = other is Stamp && other.t == t && other.e == e && other.b == b && other.s == s && other.dark == dark }
    private fun stamp(n: Node, t: Type, s: Float): Bitmap { val b = if (n.dir) badge(n) else 0; val k = Stamp(t, if (n.dir) "/" else n.ext, b, s, K.dark)
        return stamps[k] ?: Bitmap.createBitmap(s.toInt() + 3, s.toInt() + 3, Bitmap.Config.ARGB_8888).also { m -> val o = Canvas(m); if (n.dir) folder(o, 1f, 1f, s, 0f, b) else sheet(o, 1f, 1f, s, t, n.ext); stamps.put(k, m) } }
}
