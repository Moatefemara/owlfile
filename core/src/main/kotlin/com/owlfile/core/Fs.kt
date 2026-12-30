package com.owlfile.core

import java.io.*
import java.nio.file.*
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime

/** What went wrong, in terms the screens can explain. */
enum class Why { GONE, DENIED, EXISTS, FULL, TOO_BIG, BAD_NAME, READ_ONLY, OFFLINE, AUTH, CHANGED, VERIFY, CANCELLED, INSIDE_ITSELF, UNSUPPORTED, DAMAGED, PASSWORD, NO_BIN, NOT_EMPTY, UNMOUNTED, IO }

class Fail(val why: Why, val path: String = "", cause: Throwable? = null, val note: String = "") : IOException("$why $path $note".trim(), cause)

/** One file or folder as it was when it was looked at. */
class Node(val fs: Fs, val path: String, val dir: Boolean, val size: Long, val time: Long, val link: Boolean = false, val label: String? = null) {
    // Asked for on every frame, so each is worked out once.
    @JvmField val name: String = label ?: path.substring(path.lastIndexOf('/') + 1)
    val parent: String get() = up(path)
    private var e0: String? = null; private var k0: String? = null
    val ext: String get() = if (dir) "" else e0 ?: extOf(name).also { e0 = it }
    val hidden: Boolean get() = name.startsWith(".")
    val loc: Loc get() = Loc(fs, path)
    val key: String get() = k0 ?: (fs.id + "|" + path).also { k0 = it }
    /** Only the name is known yet. The rest is on its way. */
    val bare: Boolean get() = size == BARE
    override fun equals(other: Any?) = other is Node && other.fs.id == fs.id && other.path == path && other.size == size && other.time == time && other.dir == dir
    override fun hashCode() = path.hashCode()
    override fun toString() = key
}

class Loc(val fs: Fs, val path: String) {
    val name: String get() = path.substringAfterLast('/')
    val key: String get() = fs.id + "|" + path
    fun child(n: String) = Loc(fs, join(path, n))
    val up: Loc get() = Loc(fs, up(path))
    fun stat() = fs.stat(path)
    override fun equals(other: Any?) = other is Loc && other.key == key
    override fun hashCode() = key.hashCode()
    override fun toString() = key
}

fun join(dir: String, n: String) = if (dir.endsWith("/")) dir + n else "$dir/$n"
fun up(p: String): String = p.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }
fun extOf(n: String): String { val i = n.lastIndexOf('.'); return if (i <= 0 || i == n.length - 1 || n.length - i > 12) "" else n.substring(i + 1).lowercase(java.util.Locale.ROOT) }
/** The name without its extension, and the extension with its dot. "a.tar.gz" keeps both parts together. */
fun splitName(n: String): Pair<String, String> {
    val e = extOf(n); if (e.isEmpty()) return n to ""
    var b = n.length - e.length - 1
    if (n.substring(0, b).lowercase().endsWith(".tar") && b > 4) b -= 4
    return n.substring(0, b) to n.substring(b)
}

/** A place that is written to and can be told to put everything on the disk for good. */
abstract class Out : OutputStream() { abstract fun sync(); override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1); abstract override fun write(b: ByteArray, off: Int, len: Int) }
class PlainOut(private val o: OutputStream, private val fsync: () -> Unit = {}) : Out() {
    override fun write(b: ByteArray, off: Int, len: Int) = o.write(b, off, len)
    override fun flush() = o.flush()
    override fun sync() { o.flush(); fsync() }
    override fun close() = o.close()
}

/** Anything that holds files: the phone, a card, a server, an archive. Paths start with "/" and use "/" throughout. */
abstract class Fs(val id: String) {
    abstract fun list(path: String): List<Node>
    /** Null only when there is certainly nothing there. Throws when that can't be told. */
    abstract fun stat(path: String): Node?
    abstract fun read(path: String, from: Long = 0): InputStream
    /** Makes a new file, or adds to the end of one when [append]. Never empties a file that exists. */
    abstract fun write(path: String, append: Boolean = false, size: Long = -1): Out
    abstract fun mkdir(path: String)
    /** Never writes over anything. */
    abstract fun rename(from: String, to: String)
    /** A file, or a folder that is empty. Never what is inside one. */
    abstract fun remove(path: String)
    open fun time(path: String, t: Long) {}
    open fun free(path: String): Long = -1
    open fun total(path: String): Long = -1
    /** Two paths with the same answer can be renamed from one to the other. */
    open fun volume(path: String): String = id
    /** The top folder of the disk that holds this path, when deleted things can wait there. */
    open fun binRoot(path: String): String? = null
    open val writable get() = true
    /** Whether a half-written file can be added to later. */
    open val appends get() = true
    /** Whether a finished file can be given its name afterwards. */
    open val renames get() = true
    /** Whether times written here come back as they were set. */
    open val keepsTime get() = true
    open val local get() = false
    /** The largest file this place can take, or -1. */
    open fun largest(path: String): Long = -1
    open fun close() {}
    /** A name another file on this place can have. */
    open fun fits(name: String): Boolean = name.isNotEmpty() && name != "." && name != ".." && '/' !in name && '\u0000' !in name && name.toByteArray().size <= 255
}

const val BLOCK = 1 shl 20
/** The size of something whose size nobody has asked for yet. */
const val BARE = -7L

/** Many small questions to a disk, asked side by side. On a phone each one waits its turn at the system's door, and the door has several windows. */
object Together {
    private val n = java.util.concurrent.atomic.AtomicInteger()
    private val crew = java.util.concurrent.ThreadPoolExecutor(8, 8, 8, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingQueue()) { r -> Thread(r, "owl-look-" + n.incrementAndGet()).apply { isDaemon = true } }.apply { allowCoreThreadTimeOut(true) }
    /** Calls [f] for every number below [count]. The caller works along, so it ends even when every hand is busy. */
    fun each(count: Int, hands: Int = 8, f: (Int) -> Unit) {
        if (count < 48) { for (i in 0 until count) f(i); return }
        val at = java.util.concurrent.atomic.AtomicInteger(); val bad = java.util.concurrent.atomic.AtomicReference<Throwable>(); val step = (count / 200).coerceIn(4, 64)
        val work = Runnable { while (bad.get() == null) { val a = at.getAndAdd(step); if (a >= count) break; try { for (i in a until minOf(count, a + step)) f(i) } catch (e: Throwable) { bad.compareAndSet(null, e) } } }
        val l = (1 until minOf(hands, (count + step - 1) / step)).map { java.util.concurrent.FutureTask(work, null).also { t -> crew.execute(t) } }
        work.run()
        // One that never got a hand has nothing left to do.
        for (t in l) if (crew.remove(t)) t.cancel(false) else try { t.get() } catch (e: java.util.concurrent.CancellationException) { }
        bad.get()?.let { throw it }
    }
}

/** Files of this machine. [roots] are the tops of its disks, the longest match wins. */
open class LocalFs(id: String = "file", private val roots: () -> List<String> = { emptyList() }) : Fs(id) {
    override val local get() = true

    /** Just the names, which come at once however many there are. */
    open fun names(path: String): Array<String> {
        val f = File(path)
        return f.list() ?: run {
            if (!f.exists()) throw missing(path)
            throw Fail(if (f.isDirectory) Why.DENIED else Why.UNSUPPORTED, path)
        }
    }
    /** Size and date of one of them. The phone's side has a shorter way to ask. */
    open fun look(path: String): Node? = stat(path)
    /** Asking for the size and date is the slow part on Android, and answers come back side by side. */
    fun looks(path: String, names: List<String>, hands: Int = 8): List<Node> { val out = arrayOfNulls<Node>(names.size); Together.each(names.size, hands) { i -> out[i] = try { look(join(path, names[i])) } catch (e: IOException) { null } }; return out.filterNotNull() }
    override fun list(path: String): List<Node> = looks(path, names(path).asList())

    override fun stat(path: String): Node? = wrap(path) {
        val p = Paths.get(path)
        try {
            val a = Files.readAttributes(p, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            if (a.isSymbolicLink) {
                val t = try { Files.readAttributes(p, BasicFileAttributes::class.java) } catch (e: IOException) { a }
                Node(this, path, t.isDirectory, t.size(), t.lastModifiedTime().toMillis(), true)
            } else Node(this, path, a.isDirectory, if (a.isDirectory) 0 else a.size(), a.lastModifiedTime().toMillis())
        } catch (e: NoSuchFileException) { null }
        catch (e: NotDirectoryException) { null }
        catch (e: FileSystemException) { if ("Not a directory" in (e.reason ?: "")) null else throw e }
    }

    override fun read(path: String, from: Long): InputStream = wrap(path) {
        val f = RandomAccessFile(path, "r"); try { if (from > 0) f.seek(from) } catch (e: IOException) { f.close(); throw e }
        object : InputStream() {
            override fun read(): Int = f.read()
            override fun read(b: ByteArray, off: Int, len: Int): Int = try { f.read(b, off, len) } catch (e: IOException) { throw explain(e, path) }
            override fun skip(n: Long): Long { val a = f.filePointer; val b = minOf(f.length(), a + maxOf(0, n)); f.seek(b); return b - a }
            override fun available() = minOf(Int.MAX_VALUE.toLong(), f.length() - f.filePointer).toInt()
            override fun close() = f.close()
        }
    }

    override fun write(path: String, append: Boolean, size: Long): Out = wrap(path) {
        val o = if (append) FileOutputStream(path, true)
        else { Files.createFile(Paths.get(path)); FileOutputStream(path, true) }
        object : Out() {
            override fun write(b: ByteArray, off: Int, len: Int) = try { o.write(b, off, len) } catch (e: IOException) { throw explain(e, path) }
            override fun sync() { try { o.flush(); Disks.sync(o.fd) } catch (e: IOException) { throw explain(e, path) } }
            override fun close() = try { o.close() } catch (e: IOException) { throw explain(e, path) }
        }
    }

    override fun mkdir(path: String) { wrap(path) { Files.createDirectory(Paths.get(path)) } }

    override fun rename(from: String, to: String) { wrap(to) {
        val a = Paths.get(from); val b = Paths.get(to)
        if (from == to) return@wrap
        val there = stat(to)
        if (there != null) {
            // Cards ignore the case of letters, so "photo" and "Photo" are one file there and the change goes through a third name.
            val same = from.equals(to, true) && up(from) == up(to) && File(up(from)).list()?.count { it.equals(b.fileName.toString(), true) } == 1
            if (!same) throw Fail(Why.EXISTS, to)
            val mid = Paths.get(up(from), ".owl-" + java.lang.Long.toHexString(System.nanoTime()))
            Files.move(a, mid, StandardCopyOption.ATOMIC_MOVE)
            try { Files.move(mid, b, StandardCopyOption.ATOMIC_MOVE) } catch (e: IOException) { Files.move(mid, a, StandardCopyOption.ATOMIC_MOVE); throw e }
            return@wrap
        }
        Files.move(a, b, StandardCopyOption.ATOMIC_MOVE)
    } }

    override fun remove(path: String) { wrap(path) { Files.delete(Paths.get(path)) } }
    override fun time(path: String, t: Long) { try { Files.setLastModifiedTime(Paths.get(path), FileTime.fromMillis(t)) } catch (e: IOException) { } catch (e: SecurityException) { } }
    override fun free(path: String): Long { var f: File? = File(path); while (f != null && !f.exists()) f = f.parentFile; return f?.usableSpace?.takeIf { it > 0 || f.totalSpace > 0 } ?: -1 }
    override fun total(path: String): Long = File(path).totalSpace.takeIf { it > 0 } ?: -1

    private fun root(path: String) = roots().filter { path == it || path.startsWith(it.trimEnd('/') + "/") }.maxByOrNull { it.length }
    override fun volume(path: String): String = id + ":" + (root(path) ?: run {
        var f: Path? = Paths.get(path); while (f != null && !Files.exists(f)) f = f.parent
        try { Files.getFileStore(f!!).let { it.name() + it.type() } } catch (e: Exception) { "/" }
    })
    override fun binRoot(path: String): String? = root(path)

    /** Files over 4 GB don't fit on a card with the old FAT format, and the card only says so after the 4 GB. */
    override fun largest(path: String): Long {
        val r = root(path) ?: return -1; val tail = r.trimEnd('/').substringAfterLast('/')
        return try { File("/proc/self/mounts").readLines().firstOrNull { l -> val w = l.split(' '); w.size > 2 && w[1].substringAfterLast('/') == tail && (w[2] == "vfat" || w[2] == "msdos") }?.let { (1L shl 32) - 1 } ?: -1 } catch (e: IOException) { -1 }
    }
}

inline fun <T> wrap(path: String, f: () -> T): T = try { f() } catch (e: IOException) { throw explain(e, path) } catch (e: InvalidPathException) { throw Fail(Why.BAD_NAME, path, e) } catch (e: SecurityException) { throw Fail(Why.DENIED, path, e) }

/** Knows whether the card or drive under a path has been taken out. The phone's side fills it in. */
object Disks {
    @Volatile var pulled: (String) -> Boolean = { false }
    /** Waits until what was written is really on the disk. A full disk may only say so here, so a failure is never let pass. */
    @Volatile var sync: (java.io.FileDescriptor) -> Unit = { it.sync() }
}
fun missing(path: String) = Fail(if (Disks.pulled(path)) Why.UNMOUNTED else Why.GONE, path)

/** Turns what the system says into one of our reasons. */
fun explain(e: Throwable, path: String): Fail {
    if (e is Fail) return e
    val s = generateSequence(e) { it.cause }.take(5).joinToString(" ") { (it.message ?: "") + " " + ((it as? FileSystemException)?.reason ?: "") }
    fun has(vararg w: String) = w.any { s.contains(it, true) }
    val why = when {
        e is InterruptedIOException && e !is java.net.SocketTimeoutException -> Why.CANCELLED
        e is NoSuchFileException -> Why.GONE
        e is FileAlreadyExistsException -> Why.EXISTS
        e is DirectoryNotEmptyException || has("ENOTEMPTY", "Directory not empty") -> Why.NOT_EMPTY
        e is AccessDeniedException -> Why.DENIED
        has("ENOSPC", "No space left", "EDQUOT", "quota exceeded") -> Why.FULL
        has("EFBIG", "File too large") -> Why.TOO_BIG
        has("EROFS", "Read-only file system") -> Why.READ_ONLY
        has("ENAMETOOLONG", "File name too long", "EILSEQ", "Invalid or incomplete multibyte", "EINVAL", "Invalid argument") -> Why.BAD_NAME
        has("ENODEV", "No such device", "ENXIO", "ENOTCONN", "Transport endpoint", "ENOMEDIUM") -> Why.UNMOUNTED
        has("ENOENT", "No such file") -> Why.GONE
        has("EACCES", "EPERM", "Permission denied", "Operation not permitted") -> Why.DENIED
        e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.NoRouteToHostException || e is java.net.SocketException || e is java.net.SocketTimeoutException -> Why.OFFLINE
        else -> Why.IO
    }.let { if ((it == Why.GONE || it == Why.DENIED || it == Why.IO || it == Why.READ_ONLY) && Disks.pulled(path)) Why.UNMOUNTED else it }
    return Fail(why, path, e, e.message ?: "")
}
