package com.owlfile.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Both languages side by side, so that neither is ever forgotten. */
fun t(ar: String, en: String) = if (App.arabic) ar else en
/** Arabic counts change their word: one file, two, three to ten, and more. */
fun count(n: Long, one: String, two: String, few: String, many: String, en: String, ens: String = en + "s"): String =
    if (!App.arabic) "$n ${if (n == 1L) en else ens}" else when { n == 1L -> one; n == 2L -> two; n % 100 in 3..10 -> "$n $few"; else -> "$n $many" }
fun files(n: Long) = count(n, "ملف واحد", "ملفين", "ملفات", "ملف", "file")
fun folders(n: Long) = count(n, "فولدر واحد", "فولدرين", "فولدرات", "فولدر", "folder")
fun things(n: Long) = count(n, "عنصر واحد", "عنصرين", "عناصر", "عنصر", "item")

val ui = Handler(Looper.getMainLooper())
fun onUi(f: () -> Unit) { if (Looper.myLooper() == Looper.getMainLooper()) f() else ui.post(f) }

/** Work off the screen's thread, with an answer that comes back to it unless nobody waits any more. */
class Task(private val dead: AtomicBoolean = AtomicBoolean()) { fun stop() { dead.set(true) }; val stopped get() = dead.get(); fun check() { if (dead.get()) throw com.owlfile.core.Fail(com.owlfile.core.Why.CANCELLED) } }
private val crew = Executors.newCachedThreadPool { r -> Thread(r, "owl").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 } }
fun <T> later(work: (Task) -> T, fail: (com.owlfile.core.Fail) -> Unit = {}, done: (T) -> Unit = {}): Task {
    val k = Task()
    crew.execute {
        try { val r = work(k); ui.post { if (!k.stopped) done(r) } }
        catch (e: Throwable) { if (e is OutOfMemoryError) System.gc(); val f = if (e is java.io.IOException || e is SecurityException) com.owlfile.core.explain(e, "") else com.owlfile.core.Fail(com.owlfile.core.Why.IO, "", e, e.toString()); ui.post { if (!k.stopped) fail(f) } }
    }
    return k
}

/** Times of what the owner waits for, written down only while a test asks for them. */
object Pace { val on = android.util.Log.isLoggable("owlpace", android.util.Log.DEBUG); fun mark(s: String) { if (on) android.util.Log.d("owlpace", "${android.os.SystemClock.uptimeMillis()} $s") } }

class App : Application() {
    override fun onCreate() { super.onCreate(); Pace.mark("app " + android.os.Process.getStartUptimeMillis()); setUp(this) }
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); K.set(this) }

    companion object {
        lateinit var me: Context; private set
        lateinit var prefs: SharedPreferences; private set
        var arabic = true
        val ready get() = ::me.isInitialized
        fun setUp(c: Context) {
            me = c.applicationContext; prefs = me.getSharedPreferences("owlfile", MODE_PRIVATE)
            arabic = when (prefs.getString("lang", "")) { "ar" -> true; "en" -> false; else -> c.resources.configuration.locales[0].language == "ar" }
            K.set(me); Places.load(); Jobs.load()
        }
        fun lang(ar: Boolean) { arabic = ar; prefs.edit().putString("lang", if (ar) "ar" else "en").apply() }
    }
}

/** What the owner chose, each with a sensible start. */
object Opt {
    private fun flag(k: String, d: Boolean) = object { operator fun getValue(o: Any?, p: kotlin.reflect.KProperty<*>) = App.prefs.getBoolean(k, d); operator fun setValue(o: Any?, p: kotlin.reflect.KProperty<*>, v: Boolean) { App.prefs.edit().putBoolean(k, v).apply() } }
    private fun num(k: String, d: Int) = object { operator fun getValue(o: Any?, p: kotlin.reflect.KProperty<*>) = App.prefs.getInt(k, d); operator fun setValue(o: Any?, p: kotlin.reflect.KProperty<*>, v: Int) { App.prefs.edit().putInt(k, v).apply() } }
    var hidden by flag("hidden", false)
    var swipe by flag("swipe", true)
    var motion by flag("motion", true)
    var verify by flag("verify", false)
    var askBin by flag("askBin", false)
    var thumbs by flag("thumbs", true)
    var foldersFirst by flag("foldersFirst", true)
    /** 0 as the phone, 1 dark, 2 light. */
    var theme by num("theme", 1)
    /** Days before the bin lets go of something by itself. 0 means never. */
    var binDays by num("binDays", 0)
    var by by num("by", 0)
    var down by flag("down", false)
    var mode by num("mode", 1)
    var seen by num("seen", 0)
    var panes by flag("panes", true)
    /** What headings stand between the files: 0 none, 1 by day and month, 2 by kind, 3 by first letter, 4 by size. */
    var group by num("group", 0)
    /** 0 small, 1 as usual, 2 large, 3 very large. */
    var letters by num("letters", 1)
    /** How tall the rows of the picture wall are. */
    var wall by num("wall", 1)
    /** Folders of pictures open as pictures. */
    var auto by flag("auto", true)
    /** A picture from inside looks out of its folder. */
    var faces by flag("faces", true)
    var details by flag("details", true)
    /** What pushing a row aside does, towards each side. */
    var pushA by num("pushA", 1)
    var pushB by num("pushB", 2)
    var peek by flag("peek", true)
}
