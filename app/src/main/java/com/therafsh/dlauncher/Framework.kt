package com.therafsh.dlauncher

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Under which number a part of the system answers a call. The number is a constant in the phone's own framework.jar, another one
 * on every version and make. An app gets no answer when it asks for it, but it may read the file. A number is never guessed:
 * under the wrong one the system would do something else.
 */
object Framework {
    /** Takes a few hundredths of a second. Null when the phone keeps this file in some other way. */
    fun number(cls: String, field: String): Int? = try {
        RandomAccessFile(File("/system/framework/framework.jar"), "r").use { f ->
            val jar = f.channel.map(FileChannel.MapMode.READ_ONLY, 0, f.length()).order(ByteOrder.LITTLE_ENDIAN)
            dexes(jar).firstNotNullOfOrNull { constant(jar, it, cls, field) }
        }
    } catch (e: Exception) {
        Edge.log("framework.jar: $e")
        null
    }

    /** Where the pieces of code begin in the archive. They are stored as they are, for the system itself maps them. */
    private fun dexes(b: ByteBuffer): List<Int> {
        var end = b.capacity() - 22
        while (b.getInt(end) != 0x06054b50) end--
        var p = b.getInt(end + 16)
        return List(b.short(end + 10)) {
            val stored = b.short(p + 10) == 0
            val name = ByteArray(b.short(p + 28)) { i -> b.get(p + 46 + i) }.decodeToString()
            val local = b.getInt(p + 42)
            p += 46 + b.short(p + 28) + b.short(p + 30) + b.short(p + 32)
            if (stored && name.startsWith("classes") && name.endsWith(".dex")) local + 30 + b.short(local + 26) + b.short(local + 28) else -1
        }.filter { it >= 0 }
    }

    /** The value of a constant, as https://source.android.com/docs/core/runtime/dex-format describes the file. */
    private fun constant(b: ByteBuffer, start: Int, cls: String, field: String): Int? {
        fun at(x: Int) = b.getInt(start + x)
        check(at(0) == 0x0a786564) { "no dex" }
        // from version 41 on several of them share one file and count from its beginning
        check((b.get(start + 5) - 48) * 10 + b.get(start + 6) - 48 <= 40) { "a newer dex" }
        val strings = at(0x3c)
        val types = at(0x44)
        val fields = at(0x54)
        fun reads(string: Int, s: String): Boolean {
            var p = start + at(strings + 4 * string)
            while (b.get(p++) < 0) { /* its length */ }
            return s.indices.all { b.get(p + it) == s[it].code.toByte() } && b.get(p + s.length) == 0.toByte()
        }
        val def = (0 until at(0x60)).map { at(0x64) + 32 * it }.firstOrNull { reads(at(types + 4 * at(it)), cls) } ?: return null

        var p = start + at(def + 24)
        fun next(): Int {
            var r = 0
            var s = 0
            while (true) {
                val v = b.get(p++).toInt()
                r = r or (v and 0x7f shl s)
                if (v >= 0) return r
                s += 7
            }
        }
        val count = next()
        repeat(3) { next() }
        var id = 0
        val place = (0 until count).firstOrNull {
            id += next()
            next()
            reads(at(fields + 8 * id + 4), field)
        } ?: return null

        p = start + at(def + 28)
        if (place >= next()) return null
        repeat(place) {
            val head = b.get(p++).toInt() and 0xff
            check(head and 0x1f < 0x1c || head and 0x1f > 0x1d) { "a list among the constants" }
            if (head and 0x1f < 0x1c) p += (head shr 5) + 1
        }
        val head = b.get(p++).toInt() and 0xff
        check(head and 0x1f == 4) { "not a number" }
        return (0..(head shr 5)).fold(0) { v, i -> v or (b.get(p + i).toInt() and 0xff shl 8 * i) }
    }

    private fun ByteBuffer.short(p: Int) = getShort(p).toInt() and 0xffff
}
