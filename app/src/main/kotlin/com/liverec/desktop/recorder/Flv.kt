package com.liverec.desktop.recorder

import okio.BufferedSource
import java.io.IOException
import java.io.OutputStream

/**
 * 一条 FLV tag。`data` 是 tag body，不含 11 字节 tag header 和尾部 4 字节 PreviousTagSize。
 */
class FlvTag(
    val type: Int,
    val timestamp: Long,
    val data: ByteArray,
) {
    val isAudio: Boolean get() = type == Flv.TAG_AUDIO
    val isVideo: Boolean get() = type == Flv.TAG_VIDEO
    val isScript: Boolean get() = type == Flv.TAG_SCRIPT

    /** 视频关键帧：body 首字节高 4 位 FrameType == 1。分段必须从关键帧开始。 */
    val isKeyframe: Boolean
        get() = isVideo && data.isNotEmpty() && ((data[0].toInt() shr 4) and 0x0F) == 1

    /** AVC 序列头（AVCPacketType == 0），含 SPS/PPS。视频解码必须先有它。 */
    val isVideoConfig: Boolean
        get() = isVideo && data.size >= 2 && data[1].toInt() == 0

    /** AAC 序列头（AACPacketType == 0），含 AudioSpecificConfig。 */
    val isAudioConfig: Boolean
        get() = isAudio && data.size >= 2 && ((data[0].toInt() shr 4) and 0x0F) == 10 && data[1].toInt() == 0

    fun canStartSegment(streamHasVideo: Boolean): Boolean = when {
        isVideo -> isKeyframe
        isAudio -> !streamHasVideo
        else -> false
    }

    override fun toString(): String = "FlvTag(type=$type, ts=$timestamp, size=${data.size})"
}

object Flv {
    const val TAG_AUDIO = 8
    const val TAG_VIDEO = 9
    const val TAG_SCRIPT = 18

    private const val MAX_TAG_BYTES = 16 * 1024 * 1024

    private val FILE_HEADER = byteArrayOf(
        0x46, 0x4C, 0x56, 0x01, 0x05, 0x00, 0x00, 0x00, 0x09,
    )

    fun writeFileHeader(out: OutputStream) {
        out.write(FILE_HEADER)
        writeUInt32(out, 0)
    }

    fun writeTag(out: OutputStream, tag: FlvTag, timestamp: Long) {
        val size = tag.data.size
        val header = ByteArray(11)
        header[0] = tag.type.toByte()
        header[1] = ((size ushr 16) and 0xFF).toByte()
        header[2] = ((size ushr 8) and 0xFF).toByte()
        header[3] = (size and 0xFF).toByte()
        header[4] = ((timestamp ushr 16) and 0xFF).toByte()
        header[5] = ((timestamp ushr 8) and 0xFF).toByte()
        header[6] = (timestamp and 0xFF).toByte()
        header[7] = ((timestamp ushr 24) and 0xFF).toByte()
        out.write(header)
        out.write(tag.data)
        writeUInt32(out, 11 + size)
    }

    private fun writeUInt32(out: OutputStream, value: Int) {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }
}

class FlvReader(private val source: BufferedSource) {

    fun readFileHeader() {
        if (!source.request(13)) throw IOException("流太短，读不到 FLV 文件头")
        val header = source.readByteArray(9)
        if (header[0] != 'F'.code.toByte() || header[1] != 'L'.code.toByte() || header[2] != 'V'.code.toByte()) {
            throw IOException("不是 FLV 流（首字节 ${header.take(4).joinToString(" ") { "%02X".format(it) }}）")
        }
        source.skip(4) // PreviousTagSize0
    }

    fun readTag(): FlvTag? {
        if (!source.request(11)) return null
        val header = source.readByteArray(11)

        val type = header[0].toInt() and 0xFF
        val dataSize = ((header[1].toInt() and 0xFF) shl 16) or
            ((header[2].toInt() and 0xFF) shl 8) or
            (header[3].toInt() and 0xFF)
        if (dataSize <= 0 || dataSize > MAX_TAG_BYTES) {
            throw IOException("tag 长度异常（$dataSize），流已损坏")
        }
        val timestamp = ((header[7].toLong() and 0xFF) shl 24) or
            ((header[4].toLong() and 0xFF) shl 16) or
            ((header[5].toLong() and 0xFF) shl 8) or
            (header[6].toLong() and 0xFF)

        val data = source.readByteArray(dataSize.toLong())
        if (!source.request(4)) throw IOException("tag 尾部缺失，流已截断")
        source.skip(4) // PreviousTagSize

        return FlvTag(type, timestamp, data)
    }

    private companion object {
        const val MAX_TAG_BYTES = 16 * 1024 * 1024
    }
}
