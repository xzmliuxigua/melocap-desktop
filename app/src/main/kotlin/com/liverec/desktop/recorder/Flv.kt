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

    /** 视频关键帧：支持标准 FLV FrameType == 1 与 Enhanced FLV（IsExHeader == 1）。分段必须从关键帧开始。 */
    val isKeyframe: Boolean
        get() {
            if (!isVideo || data.isEmpty()) return false
            val b0 = data[0].toInt() and 0xFF
            return if ((b0 and 0x80) != 0) {
                val frameType = (b0 ushr 4) and 0x07
                val packetType = b0 and 0x0F
                frameType == 1 && (packetType == 1 || packetType == 3)
            } else {
                ((b0 ushr 4) and 0x0F) == 1
            }
        }

    /** 视频序列头：支持标准 FLV AVCPacketType == 0 与 Enhanced FLV SequenceStart。视频解码必须先有它。 */
    val isVideoConfig: Boolean
        get() {
            if (!isVideo || data.isEmpty()) return false
            val b0 = data[0].toInt() and 0xFF
            return if ((b0 and 0x80) != 0) {
                (b0 and 0x0F) == 0 && data.size >= 5
            } else {
                data.size >= 2 && data[1].toInt() == 0
            }
        }

    /** AAC / Enhanced Audio 序列头：含音频解码配置。 */
    val isAudioConfig: Boolean
        get() {
            if (!isAudio || data.isEmpty()) return false
            val b0 = data[0].toInt() and 0xFF
            val format = (b0 ushr 4) and 0x0F
            return when (format) {
                10 -> data.size >= 2 && data[1].toInt() == 0
                9 -> (b0 and 0x0F) == 0 && data.size >= 5
                else -> false
            }
        }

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
