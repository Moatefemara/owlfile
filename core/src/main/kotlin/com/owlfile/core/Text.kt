package com.owlfile.core

/** Letters as people mean them: no case, no short vowels, and one form for the Arabic letters that are often typed for each other. */
fun fold(s: String): String {
    val b = StringBuilder(s.length)
    for (c in s) when (c) {
        'أ', 'إ', 'آ', 'ٱ' -> b.append('ا'); 'ة' -> b.append('ه'); 'ى', 'ئ', 'ی' -> b.append('ي'); 'ؤ' -> b.append('و'); 'ک' -> b.append('ك')
        in '\u064B'..'\u0652', '\u0640', '\u0670', '\u200E', '\u200F' -> {}
        in '٠'..'٩' -> b.append('0' + (c - '٠'))
        in '۰'..'۹' -> b.append('0' + (c - '۰'))
        else -> b.append(c.lowercaseChar())
    }
    return b.toString()
}

/** "صورة 2" before "صورة 10". */
object Natural : Comparator<String> {
    override fun compare(a: String, b: String): Int { val c = cmp(fold(a), fold(b)); return if (c != 0) c else a.compareTo(b) }
    fun cmp(a: String, b: String): Int {
        var i = 0; var j = 0
        while (i < a.length && j < b.length) {
            val x = a[i]; val y = b[j]
            if (x in '0'..'9' && y in '0'..'9') {
                var si = i; var sj = j
                while (i < a.length && a[i] in '0'..'9') i++; while (j < b.length && b[j] in '0'..'9') j++
                while (si < i - 1 && a[si] == '0') si++; while (sj < j - 1 && b[sj] == '0') sj++
                if (i - si != j - sj) return (i - si) - (j - sj)
                while (si < i) { if (a[si] != b[sj]) return a[si] - b[sj]; si++; sj++ }
            } else { if (x != y) return x - y; i++; j++ }
        }
        return (a.length - i) - (b.length - j)
    }
}

enum class By { NAME, DATE, SIZE, TYPE }
class Order(val by: By = By.NAME, val down: Boolean = false, val foldersFirst: Boolean = true) {
    fun sort(l: List<Node>): List<Node> {
        // The folded names are made once, not for every comparison.
        val k = l.map { Triple(it, fold(it.name), it.ext) }
        val name = Comparator<Triple<Node, String, String>> { a, b -> Natural.cmp(a.second, b.second).let { if (it != 0) it else a.first.name.compareTo(b.first.name) } }
        var c: Comparator<Triple<Node, String, String>> = when (by) {
            By.NAME -> name
            By.DATE -> Comparator { a, b -> a.first.time.compareTo(b.first.time) }
            By.SIZE -> Comparator { a, b -> a.first.size.compareTo(b.first.size) }
            By.TYPE -> Comparator { a, b -> a.third.compareTo(b.third) }
        }
        if (down) c = c.reversed()
        c = c.thenComparing(name)
        if (foldersFirst) c = Comparator<Triple<Node, String, String>> { a, b -> b.first.dir.compareTo(a.first.dir) }.thenComparing(c)
        return k.sortedWith(c).map { it.first }
    }
}

enum class Type(vararg val ext: String) {
    IMAGE("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "svg", "ico", "tif", "tiff", "dng", "raw", "cr2", "nef", "arw", "psd"),
    VIDEO("mp4", "mkv", "avi", "mov", "webm", "3gp", "m4v", "ts", "flv", "wmv", "mpg", "mpeg", "m2ts", "vob"),
    AUDIO("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "amr", "wma", "mid", "midi", "aiff", "3ga"),
    PDF("pdf"),
    WORD("doc", "docx", "rtf", "odt", "dotx", "docm"),
    SHEET("xls", "xlsx", "csv", "ods", "xlsm", "xlsb", "tsv"),
    SLIDES("ppt", "pptx", "odp", "pps", "ppsx"),
    TEXT("txt", "md", "log", "ini", "cfg", "conf", "srt", "vtt", "nfo", "readme", "lrc"),
    CODE("json", "xml", "html", "htm", "css", "js", "py", "java", "kt", "c", "cpp", "h", "sh", "bat", "yml", "yaml", "toml", "gradle", "sql", "php", "lsp", "scr", "mjs", "properties", "go", "rs", "ps1"),
    ARCHIVE("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "tbz2", "xz", "txz", "cbz", "cbr", "lzma", "z", "001"),
    APK("apk", "apks", "xapk", "apkm"),
    DRAWING("dwg", "dxf", "rvt", "ifc", "dgn", "skp", "stl", "obj", "step", "stp", "3ds", "nwd", "nwc", "rfa", "dwf", "plt"),
    BOOK("epub", "mobi", "azw3", "fb2", "djvu"),
    FONT("ttf", "otf", "woff", "woff2"),
    OTHER;
    companion object {
        private val map = HashMap<String, Type>().apply { Type.entries.forEach { t -> t.ext.forEach { put(it, t) } } }
        fun of(ext: String): Type = map[ext] ?: OTHER
        fun of(n: Node): Type = if (n.dir) OTHER else of(n.ext)
        val documents = listOf(PDF, WORD, SHEET, SLIDES, TEXT, DRAWING, BOOK)
    }
}

/** A name that is free in a folder: "تقرير (2).pdf". */
fun freeName(n: String, dir: Boolean = false, taken: (String) -> Boolean): String {
    if (!taken(n)) return n
    var (b, e) = if (dir) n to "" else splitName(n)
    val m = Regex("^(.*) \\((\\d{1,4})\\)$").find(b); var i = 2
    if (m != null) { b = m.groupValues[1]; i = m.groupValues[2].toInt() + 1 }
    while (true) {
        val tail = " ($i)$e"
        var h = b; while ((h + tail).toByteArray().size > 255) h = chop(h)
        if (!taken(h + tail)) return h + tail
        i++
    }
}

/** What a card or Windows can't take in a name, put in a form that it can. */
fun safeName(n: String): String {
    var s = n.map { if (it in "\\/:*?\"<>|" || it < ' ') '_' else it }.joinToString("").trimEnd('.', ' ')
    while (s.toByteArray().size > 250) { val (b, e) = splitName(s); s = if (b.length > 1) chop(b) + e else chop(s) }
    return s.ifEmpty { "_" }
}

fun hex(b: ByteArray): String { val h = "0123456789abcdef"; val s = StringBuilder(b.size * 2); for (x in b) { s.append(h[x.toInt() shr 4 and 15]); s.append(h[x.toInt() and 15]) }; return s.toString() }
fun sha(s: String): String = hex(java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray()))
/** One letter less, never half of one. */
private fun chop(s: String) = if (s.length > 1 && s[s.length - 1].isLowSurrogate()) s.dropLast(2) else s.dropLast(1)
