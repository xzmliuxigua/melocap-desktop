package com.liverec.desktop.danmaku.douyin

import java.io.ByteArrayOutputStream

/**
 * 抖音弹幕用的 protobuf wire-format 编解码。
 * 纯字节运算，不抛异常。
 */
internal object PbWire {
    const val VARINT = 0
    const val FIXED_64 = 1
    const val LEN = 2
    const val FIXED_32 = 5
}

internal sealed class PbField {
    abstract val wire: Int

    class Varint(val value: Long) : PbField() {
        override val wire: Int get() = PbWire.VARINT
    }

    class Fixed64(val value: Long) : PbField() {
        override val wire: Int get() = PbWire.FIXED_64
    }

    class Bytes(val value: ByteArray) : PbField() {
        override val wire: Int get() = PbWire.LEN
    }

    class Fixed32(val value: Int) : PbField() {
        override val wire: Int get() = PbWire.FIXED_32
    }
}

internal typealias PbMessage = Map<Int, List<PbField>>

internal fun parseMessage(bytes: ByteArray): PbMessage {
    val fields = LinkedHashMap<Int, MutableList<PbField>>()
    var pos = 0

    while (pos < bytes.size) {
        val tag = readVarint(bytes, pos) ?: break
        pos = tag.next
        val fieldNumRaw = tag.value ushr 3
        val wire = (tag.value and 7L).toInt()
        if (fieldNumRaw !in 1L..Int.MAX_VALUE.toLong()) break
        val fieldNum = fieldNumRaw.toInt()

        when (wire) {
            PbWire.VARINT -> {
                val v = readVarint(bytes, pos) ?: break
                fields.getOrPut(fieldNum) { mutableListOf() } += PbField.Varint(v.value)
                pos = v.next
            }
            PbWire.FIXED_64 -> {
                if (pos + 8 > bytes.size) break
                fields.getOrPut(fieldNum) { mutableListOf() } += PbField.Fixed64(readUInt64LE(bytes, pos))
                pos += 8
            }
            PbWire.FIXED_32 -> {
                if (pos + 4 > bytes.size) break
                fields.getOrPut(fieldNum) { mutableListOf() } += PbField.Fixed32(readUInt32LE(bytes, pos))
                pos += 4
            }
            PbWire.LEN -> {
                val l = readVarint(bytes, pos) ?: break
                pos = l.next
                if (l.value < 0 || l.value > Int.MAX_VALUE) break
                val len = l.value.toInt()
                if (len > bytes.size - pos) break
                fields.getOrPut(fieldNum) { mutableListOf() } += PbField.Bytes(bytes.copyOfRange(pos, pos + len))
                pos += len
            }
            else -> break
        }
    }
    return fields
}

internal fun PbMessage.bytes(num: Int): ByteArray? =
    all(num).firstOrNull()?.let { (it as? PbField.Bytes)?.value }

internal fun PbMessage.str(num: Int): String? =
    bytes(num)?.toString(Charsets.UTF_8)

internal fun PbMessage.num(num: Int): Long? = when (val f = all(num).firstOrNull()) {
    is PbField.Varint -> f.value
    is PbField.Fixed64 -> f.value
    is PbField.Fixed32 -> f.value.toLong()
    else -> null
}

internal fun PbMessage.all(num: Int): List<PbField> = this[num] ?: emptyList()

internal fun pbVarint(field: Int, value: Long): ByteArray =
    varintBytes((field.toLong() shl 3) or 0L) + varintBytes(value)

internal fun pbBytes(field: Int, value: ByteArray): ByteArray =
    varintBytes((field.toLong() shl 3) or 2L) + varintBytes(value.size.toLong()) + value

internal fun pbStr(field: Int, value: String): ByteArray =
    pbBytes(field, value.toByteArray(Charsets.UTF_8))

private class Varint(val value: Long, val next: Int)

private fun readVarint(bytes: ByteArray, start: Int): Varint? {
    var result = 0L
    var shift = 0
    var pos = start
    while (pos < bytes.size) {
        val b = bytes[pos++].toInt() and 0xFF
        result = result or ((b and 0x7F).toLong() shl shift)
        if (b and 0x80 == 0) return Varint(result, pos)
        shift += 7
        if (shift > 63) return null
    }
    return null
}

private fun varintBytes(value: Long): ByteArray {
    val out = ByteArrayOutputStream(10)
    var n = value
    do {
        var b = (n and 0x7F).toInt()
        n = n ushr 7
        if (n != 0L) b = b or 0x80
        out.write(b)
    } while (n != 0L)
    return out.toByteArray()
}

private fun readUInt32LE(bytes: ByteArray, at: Int): Int =
    (bytes[at].toInt() and 0xFF) or
        ((bytes[at + 1].toInt() and 0xFF) shl 8) or
        ((bytes[at + 2].toInt() and 0xFF) shl 16) or
        ((bytes[at + 3].toInt() and 0xFF) shl 24)

private fun readUInt64LE(bytes: ByteArray, at: Int): Long {
    var v = 0L
    for (i in 7 downTo 0) {
        v = (v shl 8) or (bytes[at + i].toLong() and 0xFF)
    }
    return v
}
