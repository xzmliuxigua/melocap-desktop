package com.liverec.desktop.danmaku.huya

import java.io.ByteArrayOutputStream

/**
 * 虎牙弹幕用的 Tars/JCE 二进制编解码。
 * 纯字节运算，不抛异常。
 */
internal object TarsType {
    const val INT8 = 0
    const val INT16 = 1
    const val INT32 = 2
    const val INT64 = 3
    const val FLOAT = 4
    const val DOUBLE = 5
    const val STRING1 = 6
    const val STRING4 = 7
    const val MAP = 8
    const val LIST = 9
    const val STRUCT_BEGIN = 10
    const val STRUCT_END = 11
    const val ZERO = 12
    const val SIMPLE_LIST = 13
}

internal data class TarsHead(val tag: Int, val type: Int)

internal class TarsReader(
    private val bytes: ByteArray,
    var pos: Int = 0,
    private val end: Int = bytes.size,
) {
    val remaining: Int get() = end - pos

    fun head(): TarsHead? {
        if (pos >= end) return null
        val b = bytes[pos++].toInt() and 0xFF
        val type = b and 0x0F
        var tag = (b and 0xF0) shr 4
        if (tag == 0x0F) {
            if (pos >= end) return null
            tag = bytes[pos++].toInt() and 0xFF
        }
        return TarsHead(tag, type)
    }

    fun readInt(type: Int): Long? = when (type) {
        TarsType.ZERO -> 0L
        TarsType.INT8 -> {
            if (remaining < 1) null else bytes[pos++].toLong()
        }
        TarsType.INT16 -> {
            if (remaining < 2) null
            else {
                val v = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
                pos += 2
                v.toShort().toLong()
            }
        }
        TarsType.INT32 -> {
            if (remaining < 4) null
            else {
                val v = readUInt32(pos)
                pos += 4
                v.toLong()
            }
        }
        TarsType.INT64 -> {
            if (remaining < 8) null
            else {
                val hi = readUInt32(pos).toLong()
                val lo = readUInt32(pos + 4).toLong() and 0xFFFFFFFFL
                pos += 8
                (hi shl 32) or lo
            }
        }
        else -> null
    }

    fun readString(type: Int): String? {
        val len = when (type) {
            TarsType.STRING1 -> if (remaining < 1) return null else (bytes[pos++].toInt() and 0xFF)
            TarsType.STRING4 -> if (remaining < 4) return null else readUInt32(pos).also { pos += 4 }
            else -> return null
        }
        if (len < 0 || remaining < len) return null
        val s = String(bytes, pos, len, Charsets.UTF_8)
        pos += len
        return s
    }

    fun readCount(): Int? {
        val h = head() ?: return null
        val n = readInt(h.type) ?: return null
        if (n < 0 || n > MAX_ELEMENTS) return null
        return n.toInt()
    }

    fun readSimpleList(): ByteArray? {
        head() ?: return null
        val n = readByteLength() ?: return null
        if (remaining < n) return null
        val out = bytes.copyOfRange(pos, pos + n)
        pos += n
        return out
    }

    private fun readByteLength(): Int? {
        val h = head() ?: return null
        val n = readInt(h.type) ?: return null
        if (n < 0 || n > MAX_SIMPLE_LIST_BYTES) return null
        return n.toInt()
    }

    fun skip(type: Int, depth: Int = 0): Boolean {
        if (depth > MAX_SKIP_DEPTH) return false
        when (type) {
            TarsType.ZERO -> return true
            TarsType.INT8 -> return advance(1)
            TarsType.INT16 -> return advance(2)
            TarsType.INT32, TarsType.FLOAT -> return advance(4)
            TarsType.INT64, TarsType.DOUBLE -> return advance(8)
            TarsType.STRING1 -> {
                if (remaining < 1) return false
                val n = bytes[pos++].toInt() and 0xFF
                return advance(n)
            }
            TarsType.STRING4 -> {
                if (remaining < 4) return false
                val n = readUInt32(pos).also { pos += 4 }
                return advance(n)
            }
            TarsType.LIST -> {
                val n = readCount() ?: return false
                repeat(n) {
                    val h = head() ?: return false
                    if (!skip(h.type, depth + 1)) return false
                }
                return true
            }
            TarsType.MAP -> {
                val n = readCount() ?: return false
                repeat(n) {
                    val k = head() ?: return false
                    if (!skip(k.type, depth + 1)) return false
                    val v = head() ?: return false
                    if (!skip(v.type, depth + 1)) return false
                }
                return true
            }
            TarsType.STRUCT_BEGIN -> {
                while (true) {
                    val h = head() ?: return false
                    if (h.type == TarsType.STRUCT_END) return true
                    if (!skip(h.type, depth + 1)) return false
                }
            }
            TarsType.SIMPLE_LIST -> {
                if (remaining < 1) return false
                pos++
                val n = readByteLength() ?: return false
                return advance(n)
            }
            else -> return false
        }
    }

    private fun advance(n: Int): Boolean {
        if (n < 0 || remaining < n) return false
        pos += n
        return true
    }

    private fun readUInt32(at: Int): Int =
        ((bytes[at].toInt() and 0xFF) shl 24) or
            ((bytes[at + 1].toInt() and 0xFF) shl 16) or
            ((bytes[at + 2].toInt() and 0xFF) shl 8) or
            (bytes[at + 3].toInt() and 0xFF)

    private companion object {
        const val MAX_ELEMENTS = 20_000
        const val MAX_SIMPLE_LIST_BYTES = 8 * 1024 * 1024
        const val MAX_SKIP_DEPTH = 32
    }
}

internal class TarsWriter {

    private val out = ByteArrayOutputStream()

    fun writeHead(tag: Int, type: Int) {
        if (tag < 15) {
            out.write((tag shl 4) or type)
        } else {
            out.write(0xF0 or type)
            out.write(tag and 0xFF)
        }
    }

    fun writeInt(tag: Int, value: Long) {
        when {
            value == 0L -> writeHead(tag, TarsType.ZERO)
            value in Byte.MIN_VALUE..Byte.MAX_VALUE -> {
                writeHead(tag, TarsType.INT8)
                out.write(value.toInt() and 0xFF)
            }
            value in Short.MIN_VALUE..Short.MAX_VALUE -> {
                writeHead(tag, TarsType.INT16)
                out.write((value.toInt() ushr 8) and 0xFF)
                out.write(value.toInt() and 0xFF)
            }
            value in Int.MIN_VALUE..Int.MAX_VALUE -> {
                writeHead(tag, TarsType.INT32)
                writeUInt32(value.toInt())
            }
            else -> {
                writeHead(tag, TarsType.INT64)
                writeUInt32((value ushr 32).toInt())
                writeUInt32(value.toInt())
            }
        }
    }

    fun writeString(tag: Int, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        if (bytes.size <= 0xFF) {
            writeHead(tag, TarsType.STRING1)
            out.write(bytes.size)
        } else {
            writeHead(tag, TarsType.STRING4)
            writeUInt32(bytes.size)
        }
        out.write(bytes, 0, bytes.size)
    }

    fun writeBytes(tag: Int, value: ByteArray) {
        writeHead(tag, TarsType.SIMPLE_LIST)
        writeHead(0, TarsType.INT8)
        writeInt(0, value.size.toLong())
        out.write(value, 0, value.size)
    }

    fun toByteArray(): ByteArray = out.toByteArray()

    private fun writeUInt32(v: Int) {
        out.write((v ushr 24) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }
}
