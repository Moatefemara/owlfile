import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.*
import android.widget.TextView
import com.owlfile.app.*
import com.owlfile.core.*
import org.robolectric.Robolectric
import org.robolectric.annotation.*
import org.robolectric.shadows.*
import java.io.File
import java.time.Duration
import java.util.concurrent.TimeUnit

/** The pretend system finds every file, even one that isn't there. The real one says so. */
@Implements(className = "libcore.io.Linux", isInAndroidSdk = false) class RealOs : ShadowLinux() {
    private fun there(p: String) { if (!File(p).exists()) throw android.system.ErrnoException("lstat", android.system.OsConstants.ENOENT) }
    @Implementation override fun lstat(p: String): android.system.StructStat { there(p); return super.stat(p) }
    @Implementation override fun stat(p: String): android.system.StructStat { there(p); return super.stat(p) }
}
@Implements(android.os.Environment::class) class AllFiles : ShadowEnvironment() { companion object { @JvmStatic @Implementation fun isExternalStorageManager() = on; @JvmField var on = true } }

/** The app on a pretend phone, used the way a person would: find words, press, hold, drag, look. */
class Hand(val home: File) {
    lateinit var a: MainActivity; private lateinit var c: org.robolectric.android.controller.ActivityController<MainActivity>; private var down = 0L; private val out = File(System.getProperty("out")).apply { mkdirs() }
    init { ShadowEnvironment.setExternalStorageDirectory(home.toPath()); ShadowChoreographer.setPaused(true); ShadowChoreographer.setFrameDelay(Duration.ofMillis(16)); Places.refresh() }
    fun open() { c = Robolectric.buildActivity(MainActivity::class.java); c.setup(); a = c.get(); idle(64); c.windowFocusChanged(true); idle(200) }
    fun away() { runCatching { c.pause().stop().destroy() } }
    fun idle(ms: Long = 400) { var t = 0L; while (t < ms) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS); t += 16; Thread.sleep(2) } }
    fun roots(): List<View> = android.view.inspector.WindowInspector.getGlobalWindowViews().filter { it.visibility == View.VISIBLE }
    fun all(): List<View> { val l = ArrayList<View>(); fun walk(v: View) { if (v.visibility != View.VISIBLE) return; l += v; if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i)) }; walk(roots().last()); return l }
    private fun said(v: View) = listOf((v as? TextView)?.text?.toString().orEmpty(), v.contentDescription?.toString().orEmpty())
    fun words() = all().flatMap(::said).filter { it.isNotEmpty() }.distinct().joinToString(" | ")
    fun find(s: String): View? = all().let { l -> l.firstOrNull { v -> said(v).any { it == s } } ?: l.firstOrNull { v -> said(v).any { s in it } } }
    fun wait(s: String, sec: Int = 8): View { val end = System.currentTimeMillis() + sec * 1000; while (true) { find(s)?.let { return it }; if (System.currentTimeMillis() > end) { shot("lost"); throw AssertionError("never saw '$s' in: ${words()}") }; idle(48) } }
    fun until(what: String, sec: Int = 10, f: () -> Boolean) { val end = System.currentTimeMillis() + sec * 1000; while (!f()) { if (System.currentTimeMillis() > end) { shot("lost"); throw AssertionError("$what never happened: ${words()}") }; idle(48) } }
    fun tap(s: String, sec: Int = 8) { var v: View? = wait(s, sec); v!!.requestRectangleOnScreen(android.graphics.Rect(0, 0, v.width, v.height), true); idle(50); while (v != null && !v.isClickable) v = v.parent as? View; if (v == null) { shot("lost"); throw AssertionError("nothing to press at '$s' in: ${words()}") }; val l = IntArray(2); v.getLocationInWindow(l); touchAt(l[0] + v.width / 2f, l[1] + v.height / 2f) }
    fun touchAt(x: Float, y: Float, hold: Long = 40) { touch(MotionEvent.ACTION_DOWN, x, y); idle(hold); touch(MotionEvent.ACTION_UP, x, y); idle(350) }
    fun touch(act: Int, x: Float, y: Float) { val r = roots().last(); if (act == MotionEvent.ACTION_DOWN) down = SystemClock.uptimeMillis(); val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), act, x, y, 0); if (r === a.window.decorView) a.dispatchTouchEvent(e) else r.dispatchTouchEvent(e); e.recycle() }
    fun drag(x1: Float, y1: Float, x2: Float, y2: Float, hold: Long = 0, lift: Boolean = true) { touch(MotionEvent.ACTION_DOWN, x1, y1); if (hold > 0) idle(hold); for (i in 1..14) { touch(MotionEvent.ACTION_MOVE, x1 + (x2 - x1) * i / 14, y1 + (y2 - y1) * i / 14); idle(16) }; if (lift) { touch(MotionEvent.ACTION_UP, x2, y2); idle(400) } }
    val list: FilesView get() = all().filterIsInstance<FilesView>().first { it.isShown }
    fun at(name: String): Pair<Float, Float> { until("$name on the list") { list.items.any { it is Node && it.name == name } }; idle(350); val v = list; val n = v.items.first { it is Node && it.name == name } as Node; v.reveal(n.key, false); idle(60); val r = v.rect(n)!!; val l = IntArray(2); v.getLocationInWindow(l); return l[0] + r.centerX() to l[1] + r.centerY() }
    fun file(name: String) { val (x, y) = at(name); touchAt(x, y) }
    fun back() { val r = roots().last(); if (r === a.window.decorView) a.leave() else r.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)).also { r.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK)) }; idle(450) }
    fun type(s: String) { val e = all().filterIsInstance<android.widget.EditText>().first { it.isShown }; e.setText(s); idle(60) }
    fun shot(name: String) { idle(60); val d = a.window.decorView; val b = Bitmap.createBitmap(maxOf(1, d.width), maxOf(1, d.height), Bitmap.Config.ARGB_8888); val c = Canvas(b); for (v in roots()) v.draw(c); File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) } }
    fun done(sec: Int = 20) = until("work to finish", sec) { Jobs.active.isEmpty() }
}
