package com.liverec.desktop.danmaku.bilibili

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.Inflater

/**
 * B站弹幕的二进制协议：包头编解码、拆包、zlib 展开。
 * 全部字段大端。
 */
internal object DanmakuProtocol {

    const val HEADER_BYTES = 16

    // 操作码
    const val OP_HEARTBEAT = 2
    const val OP_HEARTBEAT_REPLY = 3
    const val OP_MESSAGE = 5
    const val OP_AUTH = 7
    const val OP_AUTH_REPLY = 8

    // 协议版本
    const val PROTOVER_NONE = 0
    const val PROTOVER_RAW = 1
    const val PROTOVER_ZLIB = 2
    const val PROTOVER_BROTLI = 3

    const val MAX_PACKET_BYTES = 16 * 1024 * 1024
    const val MAX_INFLATED_BYTES = 8 * 1024 * 1024

    fun packet(op: Int, body: ByteArray, headerProtover: Int): ByteArray {
        val head = ByteArray(HEADER_BYTES)
        writeUInt32(head, 0, HEADER_BYTES + body.size)
        writeUInt16(head, 4, HEADER_BYTES)
        writeUInt16(head, 6, headerProtover)
        writeUInt32(head, 8, op)
        writeUInt32(head, 12, 1)
        return head + body
    }

    fun expand(protover: Int, body: ByteArray): List<Packet>? {
        if (protover != PROTOVER_ZLIB) return null
        val res = FrameSplitter().feed(inflate(body))
        if (res.corrupt) throw IOException("弹幕解压内层帧损坏")
        return res.packets
    }

    fun inflate(body: ByteArray): ByteArray {
        val inflater = Inflater()
        try {
            inflater.setInput(body)
            val initial = (body.size.toLong() * 4L).coerceAtMost(MAX_INFLATED_BYTES.toLong()).toInt()
            val out = ByteArrayOutputStream(initial)
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n > 0) {
                    total += n
                    if (total > MAX_INFLATED_BYTES) {
                        throw IOException("弹幕解压体积超过上限（$MAX_INFLATED_BYTES 字节）")
                    }
                    out.write(buffer, 0, n)
                }
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    fun readUInt32(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0xFF) shl 24) or
            ((b[at + 1].toInt() and 0xFF) shl 16) or
            ((b[at + 2].toInt() and 0xFF) shl 8) or
            (b[at + 3].toInt() and 0xFF)

    fun readUInt16(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0xFF) shl 8) or (b[at + 1].toInt() and 0xFF)

    fun writeUInt32(b: ByteArray, at: Int, v: Int) {
        b[at] = (v ushr 24).toByte()
        b[at + 1] = (v ushr 16).toByte()
        b[at + 2] = (v ushr 8).toByte()
        b[at + 3] = v.toByte()
    }

    fun writeUInt16(b: ByteArray, at: Int, v: Int) {
        b[at] = (v ushr 8).toByte()
        b[at + 1] = v.toByte()
    }
}

internal class Packet(val protover: Int, val op: Int, val body: ByteArray)

internal class SplitResult(
    val packets: List<Packet>,
    val corrupt: Boolean,
)

internal class FrameSplitter {
    private var pending = ByteArray(0)

    fun feed(bytes: ByteArray): SplitResult {
        val buf = when {
            bytes.isEmpty() -> pending
            pending.isEmpty() -> bytes
            else -> pending + bytes
        }
        if (buf.isEmpty()) return SplitResult(emptyList(), corrupt = false)

        val out = mutableListOf<Packet>()
        var offset = 0
        while (offset + DanmakuProtocol.HEADER_BYTES <= buf.size) {
            val total = DanmakuProtocol.readUInt32(buf, offset)
            val headerSize = DanmakuProtocol.readUInt16(buf, offset + 4)

            if (headerSize < DanmakuProtocol.HEADER_BYTES ||
                total < headerSize ||
                total > DanmakuProtocol.MAX_PACKET_BYTES
            ) {
                pending = ByteArray(0)
                return SplitResult(out, corrupt = true)
            }

            if (offset + total > buf.size) break

            out += Packet(
                protover = DanmakuProtocol.readUInt16(buf, offset + 6),
                op = DanmakuProtocol.readUInt32(buf, offset + 8),
                body = buf.copyOfRange(offset + headerSize, offset + total),
            )
            offset += total
        }

        pending = if (offset < buf.size) buf.copyOfRange(offset, buf.size) else ByteArray(0)
        return SplitResult(out, corrupt = false)
    }
}
