package com.owlfile.app

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.MediaScannerConnection
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.owlfile.core.*
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

/** A job with the words that belong to it. */
class Run(val job: Job, val icon: Int, val title: String, val quiet: Boolean = false, val after: (Run) -> Unit = {}, val line: (Job) -> String) {
    val began = System.currentTimeMillis()
    /** What the asker was told to do from now on without asking. */
    var files: Answer? = null; var folders: Answer? = null; val always = HashMap<Why, Remedy>(); var tries = 0
    val left: String get() { val r = job.rate; val b = job.bytesAll - job.bytesDone; return if (job.phase != Phase.WORKING || r < 1 || b <= 0 || System.currentTimeMillis() - began < 3000) "" else t("فاضل ", "") + span((b / r).toLong()) + t("", " left") }
}
/** Something that only the owner can decide. The job waits for the answer. */
class Question(val run: Run, val from: Node?, val to: Node?, val fail: Fail?, val name: String, val canSkip: Boolean) {
    private val gate = CountDownLatch(1); @Volatile var answer: Answer? = null; @Volatile var remedy: Remedy? = null; var all = false
    fun hold() { while (gate.count > 0) try { gate.await() } catch (e: InterruptedException) { if (run.job.stopping) return } }
    fun close() = gate.countDown()
}

object Jobs {
    interface Watcher { fun jobs() {}; fun changed(l: kotlin.collections.Set<Loc>) {}; fun finished(r: Run) {}; fun asked(q: Question) {} }
    val watchers = CopyOnWriteArrayList<Watcher>()
    val active = CopyOnWriteArrayList<Run>()
    @Volatile var question: Question? = null; private set
    @Volatile var last: Run? = null
    @Volatile var visible = false
    lateinit var journal: Journal; private set
    private val heavy = Executors.newSingleThreadExecutor { r -> Thread(r, "owl-files") }
    private val light = Executors.newCachedThreadPool { r -> Thread(r, "owl-quick") }
    private val asking = Object()

    fun load() { journal = Journal(File(App.me.filesDir, "journal")); later({ Places.room.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 86400_000L) it.deleteRecursively() } }) }
    /** Transfers that were cut short: the phone went off, or the app was closed by force. */
    fun cut(): List<Journal.Saved> = journal.all().filter { s -> active.none { it.job.id == s.id } }

    fun start(r: Run): Run {
        val j = r.job; j.asker = Ask(r); active.add(r); var said = 0L
        j.onChange = { ui.post { tell() } }
        Worker.up(); tell()
        (if (j is Transfer || j is Unpack || j is Packing || j is ZipEdit || j is Remake) heavy else light).execute {
            j.run(); active.remove(r); r.job.onChange = null
            scan(j.touched.toList()); last = r
            ui.post { if (j !is TakeBack) Past.add(r); Scan.touched(j.touched.toList()); watchers.forEach { it.changed(j.touched.toSet()) }; tell(); r.after(r); if (watchers.isEmpty() || !visible) Worker.ended(r); watchers.forEach { it.finished(r) } }
        }
        return r
    }
    fun tell() { watchers.forEach { it.jobs() }; Worker.refresh() }

    private class Ask(val r: Run) : Asker {
        override fun clash(from: Node, to: Node): Answer {
            (if (from.dir && to.dir) r.folders else r.files)?.let { return it }
            val q = put(Question(r, from, to, null, to.name, true)); val a = q.answer ?: Answer.SKIP
            if (q.all) if (from.dir && to.dir) r.folders = a else r.files = a
            return a
        }
        override fun trouble(f: Fail, name: String, canSkip: Boolean): Remedy {
            // A lost connection often comes back by itself in a moment.
            if (f.why == Why.OFFLINE && r.tries < 4) { r.tries++; try { Thread.sleep(1500L * r.tries) } catch (e: InterruptedException) { }; return Remedy.RETRY }
            r.always[f.why]?.let { if (it != Remedy.SKIP || canSkip) return it }
            val q = put(Question(r, null, null, f, name, canSkip)); val a = q.remedy ?: Remedy.STOP; r.tries = 0
            if (q.all && a == Remedy.SKIP) r.always[f.why] = a
            return a
        }
    }
    /** One question at a time, from whichever job. */
    private fun put(q: Question): Question = synchronized(asking) {
        question = q; ui.post { watchers.forEach { it.asked(q) }; if (!visible) Worker.wants(q); tell() }
        q.hold(); question = null; ui.post { Worker.unwants() }; q
    }

    /** Lets the gallery and other apps know what is new and what is gone. */
    private fun scan(l: List<Loc>) { val p = l.filter { it.fs === Places.phone && "/." !in it.path && Places.volumes.none { v -> v.top.path == it.path } }.map { it.path }.distinct().take(3000); if (p.isNotEmpty()) try { MediaScannerConnection.scanFile(App.me, p.toTypedArray(), null, null) } catch (e: Exception) { } }

    // What the owner can ask for
    fun transfer(from: List<Loc>, to: Loc, move: Boolean, replace: Boolean = false, after: (Run) -> Unit = {}): Run {
        val n = from.size.toLong(); val where = iso(Places.title(to))
        return start(Run(Transfer(from, to, move, journal, Places.bin, Opt.verify), if (move) R.drawable.ic_cut else R.drawable.ic_copy, if (move) t("بنقل ${things(n)} لـ $where", "Moving ${things(n)} to $where") else t("بنسخ ${things(n)} لـ $where", "Copying ${things(n)} to $where"), after = after) { j ->
            if (move) t("اتنقل ${things(j.made.size.toLong())} لـ $where", "Moved ${things(j.made.size.toLong())} to $where") else t("اتنسخ ${things(j.made.size.toLong())} لـ $where", "Copied ${things(j.made.size.toLong())} to $where") }.also { if (replace) { it.files = Answer.REPLACE; it.folders = Answer.MERGE } })
    }
    /** Goes on with a transfer that was cut short. Null when one of its places isn't here now. Off the screen's thread. */
    fun again(s: Journal.Saved): Run? {
        val to = Places.loc(s.to) ?: return null; val from = s.from.map { Places.loc(it) ?: return null }; val n = from.size.toLong(); val where = iso(Places.title(to))
        return Run(Transfer(from, to, s.move, journal, Places.bin, Opt.verify, s), R.drawable.ic_refresh, t("بكمّل نقل ${things(n)} لـ $where", "Finishing ${things(n)} to $where")) { t("كمل للآخر. كله وصل $where", "Finished. Everything is in $where") }
    }
    fun bin(l: List<Loc>, after: (Run) -> Unit = {}): Run { val n = l.size.toLong(); return start(Run(ToBin(l, Places.bin), R.drawable.ic_bin, t("بحط ${things(n)} في السلة", "Moving ${things(n)} to the bin"), after = after) { j -> val k = j.filesDone - j.left.size; t("${things(k)} في السلة", "${things(k)} in the bin") }) }
    fun delete(l: List<Loc>, after: (Run) -> Unit = {}): Run { val n = l.size.toLong(); return start(Run(Delete(l), R.drawable.ic_binx, t("بمسح ${things(n)} نهائي", "Deleting ${things(n)} for good"), after = after) { t("اتمسح ${things(n)} نهائي", "Deleted ${things(n)} for good") }) }
    fun undo(r: Run) { val u = r.job.undo ?: return; start(Run(TakeBack(u, Places.bin), R.drawable.ic_undo, t("برجّع كل حاجة زي ما كانت", "Putting everything back")) { j -> if (j.left.isEmpty()) t("كل حاجة رجعت مكانها", "Everything is back in its place") else t("رجع اللي ينفع يرجع", "What could go back is back") }) }
}

/** Keeps the work going with the screen off, and shows it above everything else. */
class Worker : Service() {
    private var awake: PowerManager.WakeLock? = null; private var wifi: WifiManager.WifiLock? = null
    override fun onBind(i: Intent?): IBinder? = null
    override fun onCreate() { super.onCreate(); me = this
        awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "owlfile:work").apply { setReferenceCounted(false); acquire(12 * 3600_000L) }
        @Suppress("DEPRECATION") runCatching { wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "owlfile:net").apply { setReferenceCounted(false); acquire() } }
        show()
    }
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int { last = id; show(); if (!busy()) stop(); return START_NOT_STICKY }
    private fun show() { val n = note(); try { if (Build.VERSION.SDK_INT >= 34) startForeground(WORK, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(WORK, n) } catch (e: Exception) { } }
    /** Stops only as far as the last start that arrived: Android closes the app when a service stops with a start still on its way. That start stops it itself. */
    private var last = 0
    private fun stop() { if (last == 0) return; stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(last) }
    override fun onDestroy() { me = null; awake?.release(); wifi?.release(); super.onDestroy() }

    private fun note(): Notification {
        val r = Jobs.active.firstOrNull { it.job.phase != Phase.WAITING } ?: Jobs.active.firstOrNull(); val b = Notification.Builder(this, "work").setSmallIcon(R.drawable.ic_mark).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setContentIntent(open(this)).setColor(0xFF555A62.toInt()).setCategory(Notification.CATEGORY_PROGRESS)
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (r != null) { val j = r.job; b.setContentTitle(r.title).setContentText(Words.progress(r)).setProgress(1000, (j.fraction * 1000).toInt(), j.phase == Phase.PLANNING || j.phase == Phase.WAITING)
            b.addAction(act(if (j.isPaused) R.drawable.ic_play else R.drawable.ic_pause, if (j.isPaused) t("كمّل", "Resume") else t("وقّف مؤقتًا", "Pause"), "pause", j.id)); b.addAction(act(R.drawable.ic_close, t("إلغاء", "Cancel"), "stop", j.id)) }
        else if (Lend.on) b.setContentTitle(t("ملفاتك مفتوحة للكمبيوتر", "Your files are open to the computer")).setContentText(Lend.address).addAction(act(R.drawable.ic_close, t("اقفل", "Stop"), "lend", ""))
        else b.setContentTitle("OWLFILE")
        return b.build()
    }
    private fun act(res: Int, s: String, what: String, id: String) = Notification.Action.Builder(Icon.createWithResource(this, res), s, PendingIntent.getBroadcast(this, (what + id).hashCode(), Intent(this, Press::class.java).setAction(what).putExtra("id", id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()

    companion object {
        private const val WORK = 1; private const val ASK = 2; private const val DONE = 3
        @Volatile private var me: Worker? = null; private var at = 0L; private var due = false
        fun busy() = Jobs.active.isNotEmpty() || Lend.on
        private fun nm() = App.me.getSystemService(NotificationManager::class.java).apply {
            createNotificationChannel(NotificationChannel("work", t("النسخ والنقل", "Copying and moving"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
            createNotificationChannel(NotificationChannel("ask", t("محتاج ردك", "Needs your answer"), NotificationManager.IMPORTANCE_HIGH)) }
        fun open(c: Context): PendingIntent = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        fun up() { nm(); try { App.me.startForegroundService(Intent(App.me, Worker::class.java)) } catch (e: Exception) { } }
        /** The line above the screen changes at most twice a second. */
        fun refresh() { val s = me ?: return; if (!busy()) { s.stop(); return }; val n = System.currentTimeMillis(); if (n - at > 500) { at = n; nm().notify(WORK, s.note()) } else if (!due) { due = true; ui.postDelayed({ due = false; if (me != null) refresh() }, 520) } }
        private fun say(id: Int, ch: String, title: String, body: String) { runCatching { nm().notify(id, Notification.Builder(App.me, ch).setSmallIcon(R.drawable.ic_mark).setContentTitle(title).setContentText(body).setStyle(Notification.BigTextStyle().bigText(body)).setAutoCancel(true).setContentIntent(open(App.me)).setColor(0xFF555A62.toInt()).build()) } }
        fun wants(q: Question) = say(ASK, "ask", t("${q.run.title}: محتاج ردك", "${q.run.title}: needs your answer"), if (q.fail != null) Words.fail(q.fail, q.name) else t("${iso(q.name)} موجود هناك من قبل كده. افتح وقول تعمل إيه.", "${iso(q.name)} is already there. Open and choose what to do."))
        fun unwants() { runCatching { nm().cancel(ASK) } }
        fun ended(r: Run) { if (r.quiet || System.currentTimeMillis() - r.began < 4000 && r.job.phase == Phase.DONE || r.job.phase == Phase.STOPPED) return; val (a, b) = Words.end(r); say(DONE, "work", a, b) }
        fun seen() { runCatching { nm().cancel(DONE) } }
    }
}
class Press : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { val id = i.getStringExtra("id"); when (i.action) { "pause" -> Jobs.active.firstOrNull { it.job.id == id }?.job?.let { if (it.isPaused) it.resume() else it.pause() }; "stop" -> Jobs.active.firstOrNull { it.job.id == id }?.job?.let { it.cancel(); Jobs.question?.takeIf { q -> q.run.job === it }?.close() }; "lend" -> Lend.stop() }; Jobs.tell() }
}

/** The phone's files for the owner's computer, on the same network. */
object Lend {
    @Volatile private var s: FtpServer? = null
    val on get() = s != null; val clients get() = s?.clients ?: 0
    var address = ""; private set
    var pass: String get() = App.prefs.getString("lendPass", null) ?: fresh(); set(v) = App.prefs.edit().putString("lendPass", v).apply()
    fun fresh(): String { val r = java.security.SecureRandom(); return (1..6).map { "0123456789"[r.nextInt(10)] }.joinToString("").also { pass = it } }
    var writes: Boolean get() = App.prefs.getBoolean("lendWrite", true); set(v) = App.prefs.edit().putBoolean("lendWrite", v).apply()
    fun ip(): String? = try { java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.name.startsWith("rmnet") && !it.name.startsWith("tun") && !it.name.startsWith("ccmni") }.sortedByDescending { it.name.startsWith("wlan") || it.name.startsWith("ap") || it.name.startsWith("eth") }.firstNotNullOfOrNull { n -> n.inetAddresses.toList().firstOrNull { it is java.net.Inet4Address && it.isSiteLocalAddress }?.hostAddress } } catch (e: Exception) { null }
    fun start(home: Loc) { val a = ip() ?: throw Fail(Why.OFFLINE); val x = FtpServer(home.fs, home.path, "owl", pass, writes, Places.bin) { l -> ui.post { Jobs.watchers.forEach { w -> w.changed(setOf(l, l.up)) } } }; x.start(); x.onChange = { ui.post { Jobs.tell() } }; address = "ftp://$a:${x.port}"; s = x; Worker.up(); Jobs.tell() }
    fun stop() { s?.stop(); s = null; Jobs.tell() }
}

/** Every message, in words that say what to do next. */
object Words {
    fun fail(f: Fail, name: String = f.path.substringAfterLast('/')): String { val n = iso(name.ifEmpty { t("الملف", "The file") }); return when (f.why) {
        Why.GONE -> t("$n مش موجود. ممكن يكون اتنقل أو اتمسح.", "$n isn't there. It may have been moved or deleted.")
        Why.DENIED -> if (f.note == "card") t("أندرويد محتاج إذنك مرة واحدة عشان أكتب على الكارت.", "Android needs your permission once, to write to the card.") else t("أندرويد مش سامح بالوصول لـ $n.", "Android doesn't allow access to $n.")
        Why.EXISTS -> t("في حاجة بنفس الاسم هنا: $n.", "Something here already has this name: $n.")
        Why.FULL -> { val (a, b) = nums(f); if (a > 0) t("المساحة مش كفاية. محتاج ${size(a)} وفاضي ${size(b)}.", "Not enough space. This needs ${size(a)} and ${size(b)} is free.") else t("المساحة خلصت. فضّي مكان وجرّب تاني.", "The storage is full. Free some space and try again.") }
        Why.TOO_BIG -> t("$n أكبر من 4 جيجا، والكارت ده متفورمت بنظام قديم مش بيقبل أكبر من كده.", "$n is over 4 GB, and this card's old format can't take larger files.")
        Why.BAD_NAME -> t("الاسم ده مش مقبول هنا: $n.", "This name can't be used here: $n.")
        Why.READ_ONLY -> t("المكان ده للقراءة بس.", "This place is read-only.")
        Why.OFFLINE -> t("الاتصال بالجهاز التاني مقطوع. اتأكد إنكم على نفس الواي فاي.", "Can't reach the other device. Check that both are on the same Wi-Fi.")
        Why.AUTH -> t("اسم المستخدم أو كلمة السر غلط.", "Wrong user name or password.")
        Why.CHANGED -> t("$n اتغيّر وأنا بنسخه، فسبت الأصل مكانه.", "$n changed while it was being copied, so the original was left alone.")
        Why.VERIFY -> t("نسخة $n ما طلعتش مطابقة، فسبت الأصل مكانه.", "The copy of $n didn't match, so the original was left alone.")
        Why.CANCELLED -> t("اتلغى.", "Cancelled.")
        Why.INSIDE_ITSELF -> t("مينفعش الفولدر يتحط جوه نفسه.", "A folder can't go inside itself.")
        Why.UNSUPPORTED -> t("مش قادر أتعامل مع $n.", "$n can't be handled.")
        Why.DAMAGED -> t("$n تالف أو ناقص.", "$n is damaged or incomplete.")
        Why.PASSWORD -> t("كلمة السر غلط، أو الملف تالف.", "The password is wrong, or the file is damaged.")
        Why.NO_BIN -> t("المكان ده ملوش سلة.", "This place has no bin.")
        Why.NOT_EMPTY -> t("$n مش فاضي.", "$n isn't empty.")
        Why.UNMOUNTED -> t("الكارت أو الفلاشة اتشالت. ركّبها تاني وجرّب.", "The card or drive was taken out. Put it back and try again.")
        Why.IO -> if (f.note == "memory") t("الملف كبير على ذاكرة الموبايل.", "The file is too big for the phone's memory.") else t("حصلت مشكلة مع $n.", "Something went wrong with $n.")
    } }
    private fun nums(f: Fail): Pair<Long, Long> = f.note.split(' ').mapNotNull { it.toLongOrNull() }.let { if (it.size == 2) it[0] to it[1] else 0L to 0L }
    fun progress(r: Run): String { val j = r.job; return when (j.phase) {
        Phase.WAITING -> t("مستني اللي قبله يخلص", "Waiting for the one before it"); Phase.PLANNING -> t("بحسب الحجم", "Measuring"); Phase.ASKING -> t("محتاج ردك", "Needs your answer"); Phase.PAUSED -> t("متوقف مؤقتًا", "Paused"); Phase.CHECKING -> t("بتأكد إن النسخة سليمة", "Checking the copy")
        else -> listOf(if (j.bytesAll > 0) t("${size(j.bytesDone)} من ${size(j.bytesAll)}", "${size(j.bytesDone)} of ${size(j.bytesAll)}") else t("${j.filesDone} من ${j.filesAll}", "${j.filesDone} of ${j.filesAll}"), if (j.rate > 1) size(j.rate.toLong()) + t("/ث", "/s") else "", r.left).filter { it.isNotEmpty() }.joinToString(" · ") } }
    /** A short title and, when something was left, a line about it. */
    fun end(r: Run): Pair<String, String> { val j = r.job; val n = j.left.size
        return when { j.phase == Phase.STOPPED -> t("وقّفت. اللي خلص مكانه، والباقي زي ما هو.", "Stopped. What was finished stays, the rest is untouched.") to ""
            j.phase == Phase.FAILED -> t("ما كملش", "Didn't finish") to (j.error?.let { fail(it) } ?: "")
            n > 0 -> r.line(j) to t("${things(n.toLong())} اتسابوا مكانهم", "${things(n.toLong())} left in place")
            j.skipped > 0 && j.made.isEmpty() -> t("ما اتغيّرش حاجة", "Nothing was changed") to ""
            else -> r.line(j) to "" } }
}
