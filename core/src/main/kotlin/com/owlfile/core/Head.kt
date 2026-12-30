package com.owlfile.core

import java.io.*

/** What the first bytes of a picture say about it: how large it is, how it was held, and the small picture that cameras put inside. */
class Head(val w: Int, val h: Int, val turn: Int, val thumb: ByteArray?) {
    /** Width over height, the way it is looked at. */
    val ratio: Float get() = if (w <= 0 || h <= 0) 0f else if (turn == 90 || turn == 270) h.toFloat() / w else w.toFloat() / h
    companion object {
        fun of(fs: Fs, path: String, small: Boolean = true): Head? = try { fs.read(path).use { of(it, small) } } catch (e: IOException) { null } catch (e: RuntimeException) { null }
        fun of(raw: InputStream, small: Boolean = true): Head? {
            val i = DataInputStream(BufferedInputStream(raw, 16384)); val a = ByteArray(12); i.readFully(a); fun u(k: Int) = a[k].toInt() and 255
            fun jump(n: Long) { var k = n; while (k > 0) { val s = i.skip(k); if (s <= 0) { i.readByte(); k-- } else k -= s } }
            if (u(0) == 0xFF && u(1) == 0xD8) return jpeg(DataInputStream(SequenceInputStream(ByteArrayInputStream(a, 2, 10), i)), small)
            if (u(0) == 0x89 && u(1) == 'P'.code) { jump(4); return Head(i.readInt(), i.readInt(), 0, null) }
            if (u(0) == 'G'.code && u(1) == 'I'.code) return Head(u(6) or (u(7) shl 8), u(8) or (u(9) shl 8), 0, null)
            if (u(0) == 'B'.code && u(1) == 'M'.code) { jump(6); val w = Integer.reverseBytes(i.readInt()); val h = Integer.reverseBytes(i.readInt()); return Head(w, Math.abs(h), 0, null) }
            if (u(0) == 'R'.code && String(a, 8, 4, Charsets.ISO_8859_1) == "WEBP") {
                val b = ByteArray(18); i.readFully(b); fun v(k: Int) = b[k].toInt() and 255
                return when (String(b, 0, 4, Charsets.ISO_8859_1)) { "VP8X" -> Head(1 + (v(12) or (v(13) shl 8) or (v(14) shl 16)), 1 + (v(15) or (v(16) shl 8) or (v(17) shl 16)), 0, null)
                    "VP8L" -> { val n = v(9) or (v(10) shl 8) or (v(11) shl 16) or (v(12) shl 24); Head((n and 0x3FFF) + 1, (n ushr 14 and 0x3FFF) + 1, 0, null) }
                    "VP8 " -> { val r = i.readUnsignedByte(); Head((v(14) or (v(15) shl 8)) and 0x3FFF, (v(16) or (v(17) shl 8)) and 0x3FFF, 0, null).also { check(r >= 0) } }; else -> null }
            }
            return null
        }
        private fun jpeg(i: DataInputStream, small: Boolean): Head? {
            var turn = 0; var thumb: ByteArray? = null
            while (true) {
                var m = i.readUnsignedByte(); if (m != 0xFF) return null; while (m == 0xFF) m = i.readUnsignedByte()
                if (m == 0xD9 || m == 0xDA) return null; if (m == 1 || m in 0xD0..0xD7) continue
                val n = i.readUnsignedShort() - 2; if (n < 0) return null
                if (m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) { i.readUnsignedByte(); val h = i.readUnsignedShort(); val w = i.readUnsignedShort(); return Head(w, h, turn, thumb) }
                if (m == 0xE1 && n > 14 && turn == 0 && thumb == null) { val b = ByteArray(n); i.readFully(b); if (String(b, 0, 4, Charsets.ISO_8859_1) == "Exif") exif(b, 6, small) { t, p -> turn = t; thumb = p } }
                else { var k = n; while (k > 0) { val s = i.skipBytes(k); if (s <= 0) { i.readByte(); k-- } else k -= s } }
            }
        }
        private fun exif(b: ByteArray, o: Int, small: Boolean, f: (Int, ByteArray?) -> Unit) {
            val le = b[o] == 'I'.code.toByte(); fun u(k: Int) = b[k].toInt() and 255
            fun s(k: Int) = if (le) u(k) or (u(k + 1) shl 8) else u(k) shl 8 or u(k + 1)
            fun n(k: Int) = if (le) s(k) or (s(k + 2) shl 16) else s(k) shl 16 or s(k + 2)
            var turn = 0; var at = 0; var len = 0
            try {
                var d = o + n(o + 4); val c = s(d); for (k in 0 until c) { val e = d + 2 + k * 12; if (s(e) == 0x112) turn = when (s(e + 8)) { 3 -> 180; 6 -> 90; 8 -> 270; else -> 0 } }
                val x = n(d + 2 + c * 12); if (small && x > 0) { d = o + x; for (k in 0 until s(d)) { val e = d + 2 + k * 12; when (s(e)) { 0x201 -> at = o + n(e + 8); 0x202 -> len = n(e + 8) } } }
            } catch (e: IndexOutOfBoundsException) { }
            f(turn, if (len > 200 && at > 0 && at + len <= b.size && u(at) == 0xFF && u(at + 1) == 0xD8) b.copyOfRange(at, at + len) else null)
        }
    }
}
