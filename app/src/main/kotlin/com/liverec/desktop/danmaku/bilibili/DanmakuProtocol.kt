package com.liverec.desktop.danmaku.bilibili

import java.io.ByteArrayOutputStream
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
        return FrameSplitter().feed(inflate(body)).packets
    }

    fun inflate(body: ByteArray): ByteArray {
        val inflater = Inflater()
        try {
            inflater.setInput(body)
            val out = ByteArrayOutputStream(body.size * 4)
            val buffer = ByteArray(16 * 1024)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                out.write(buffer, 0, n)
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
        if (bytes.isNotEmpty()) pending += bytes

        val out = mutableListOf<Packet>()
        var offset = 0
        while (offset + DanmakuProtocol.HEADER_BYTES <= pending.size) {
            val total = DanmakuProtocol.readUInt32(pending, offset)
            val headerSize = DanmakuProtocol.readUInt16(pending, offset + 4)

            if (headerSize < DanmakuProtocol.HEADER_BYTES ||
                total < headerSize ||
                total > DanmakuProtocol.MAX_PACKET_BYTES
            ) {
                pending = ByteArray(0)
                return SplitResult(out, corrupt = true)
            }

            if (offset + total > pending.size) break

            out += Packet(
                protover = DanmakuProtocol.readUInt16(pending, offset + 6),
                op = DanmakuProtocol.readUInt32(pending, offset + 8),
                body = pending.copyOfRange(offset + headerSize, offset + total),
            )
            offset += total
        }

        pending = pending.copyOfRange(offset, pending.size)
        return SplitResult(out, corrupt = false)
    }
}
