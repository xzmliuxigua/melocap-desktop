package com.liverec.desktop.danmaku.douyu

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 斗鱼弹幕的封包层：12 字节包头 + STT 正文 + 尾 `\0`。
 */
internal object DouyuPacket {

    const val TYPE_CLIENT = 689
    const val TYPE_SERVER = 690
    const val HEADER_BYTES = 12
    const val LEN_OVERHEAD = 9
    const val MAX_PAYLOAD_BYTES = 1 shl 20

    fun encode(text: String, type: Int = TYPE_CLIENT): ByteArray {
        val payload = text.toByteArray(Charsets.UTF_8)
        val len = payload.size + LEN_OVERHEAD

        return ByteBuffer.allocate(len + 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(len)
            putInt(len)
            putShort(type.toShort())
            put(0) // 加密位
            put(0) // 保留位
            put(payload)
            put(0) // 尾 \0
        }.array()
    }
}

/**
 * 流式拆包器。
 */
internal class DouyuFrameReader {

    private var buffer = ByteArray(0)
    private var start = 0

    var discardedPackets = 0L
        private set

    fun feed(chunk: ByteArray): List<ByteArray> {
        if (chunk.isEmpty()) return emptyList()
        append(chunk)

        val out = ArrayList<ByteArray>()
        while (true) {
            val available = buffer.size - start
            if (available < DouyuPacket.HEADER_BYTES) break

            val len = readIntLe(buffer, start)
            val lenAgain = readIntLe(buffer, start + 4)

            if (len != lenAgain ||
                len < DouyuPacket.LEN_OVERHEAD ||
                len - DouyuPacket.LEN_OVERHEAD > DouyuPacket.MAX_PAYLOAD_BYTES
            ) {
                discardedPackets++
                start = buffer.size
                break
            }

            val total = len + 4
            if (available < total) break

            val payloadEnd = start + DouyuPacket.HEADER_BYTES + (len - DouyuPacket.LEN_OVERHEAD)
            if (buffer[payloadEnd].toInt() != 0) {
                discardedPackets++
                start += total
                continue
            }

            out += buffer.copyOfRange(start + DouyuPacket.HEADER_BYTES, payloadEnd)
            start += total
        }

        compact()
        return out
    }

    private fun compact() {
        if (start == 0) return
        buffer = if (start >= buffer.size) ByteArray(0) else buffer.copyOfRange(start, buffer.size)
        start = 0
    }

    private fun append(chunk: ByteArray) {
        buffer = buffer + chunk
    }

    private fun readIntLe(bytes: ByteArray, index: Int): Int =
        (bytes[index].toInt() and 0xFF) or
            ((bytes[index + 1].toInt() and 0xFF) shl 8) or
            ((bytes[index + 2].toInt() and 0xFF) shl 16) or
            ((bytes[index + 3].toInt() and 0xFF) shl 24)
}
