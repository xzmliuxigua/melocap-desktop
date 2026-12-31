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

    /** 视频关键帧：支持标准 FLV (排除 AVC/HEVC SequenceStart 与 EndOfSequence) 与 Enhanced FLV（IsExHeader == 1）。分段必须从关键帧开始。 */
    val isKeyframe: Boolean
        get() {
            if (!isVideo || data.isEmpty()) return false
            val b0 = data[0].toInt() and 0xFF
            return if ((b0 and 0x80) != 0) {
                val frameType = (b0 ushr 4) and 0x07
                val packetType = b0 and 0x0F
                frameType == 1 && (packetType == 1 || packetType == 3)
            } else {
                val frameType = (b0 ushr 4) and 0x0F
                if (frameType != 1) return false
                val codecId = b0 and 0x0F
                if (codecId == 7 || codecId == 12) {
                    data.size >= 2 && data[1].toInt() == 1
                } else {
                    true
                }
            }
        }

    /** 视频序列头：支持标准 FLV AVCPacketType == 0 与 Enhanced FLV SequenceStart。视频解码必须先有它。 */
    val isVideoConfig: Boolean
        get() {
            if (!isVideo || data.isEmpty()) return false
            val b0 = data[0].toInt() and 0xFF
            return if ((b0 and 0x80) != 0) {
                val frameType = (b0 ushr 4) and 0x07
                frameType != 5 && (b0 and 0x0F) == 0 && data.size >= 5
            } else {
                val frameType = (b0 ushr 4) and 0x0F
                val codecId = b0 and 0x0F
                frameType != 5 && (codecId == 7 || codecId == 12) && data.size >= 2 && data[1].toInt() == 0
            }
        }

    /** 视频序列结束标记：标准 FLV AVCPacketType == 2 或 Enhanced FLV PacketType == 2。不能写入分段中间破坏解码。 */
    val isVideoSequenceEnd: Boolean
        get() {
            if (!isVideo || data.isEmpty()) return false
            val b0 = data[0].toInt() and 0xFF
            return if ((b0 and 0x80) != 0) {
                val frameType = (b0 ushr 4) and 0x07
                frameType != 5 && (b0 and 0x0F) == 2
            } else {
                val frameType = (b0 ushr 4) and 0x0F
                val codecId = b0 and 0x0F
                frameType != 5 && (codecId == 7 || codecId == 12) && data.size >= 2 && data[1].toInt() == 2
            }
        }

    /** 视频信息/命令帧（FrameType == 5），不含实际图像负载，不应把纯音频流判定为有视频流。 */
    val isVideoCommandFrame: Boolean
        get() {
            if (!isVideo || data.isEmpty()) return false
            val b0 = data[0].toInt() and 0xFF
            return if ((b0 and 0x80) != 0) {
                ((b0 ushr 4) and 0x07) == 5
            } else {
                ((b0 ushr 4) and 0x0F) == 5
            }
        }

    /** 真实视频媒体帧（排除序列头、序列结束标记与命令帧）。 */
    val isVideoMediaFrame: Boolean
        get() = isVideo && !isVideoConfig && !isVideoSequenceEnd && !isVideoCommandFrame && data.isNotEmpty()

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

    /**
     * 清除上游 `onMetaData` 脚本头里的 `duration` 与 `filesize`。
     *
     * 上游 CDN 有时会下发带历史或整场估计 `duration` 的脚本头，若原样写入每段 FLV，
     * 后续 `ffmpeg -f concat` 合并时会被误导并拉长分段间时间间隔。
     */
    fun sanitizeScriptTag(tag: FlvTag): FlvTag {
        if (!tag.isScript || tag.data.size < 16) return tag
        val raw = tag.data
        // AMF0 String marker 0x02 + uint16 length 10 + "onMetaData"
        if (raw[0].toInt() != 0x02) return tag
        val headerLen = readUInt16(raw, 1)
        if (headerLen != 10 || 3 + headerLen >= raw.size) return tag
        val scriptName = String(raw, 3, headerLen, Charsets.UTF_8)
        if (scriptName != "onMetaData") return tag

        var pos = 3 + headerLen
        val containerMarker = raw[pos].toInt() and 0xFF
        pos = when (containerMarker) {
            0x08 -> pos + 5 // ECMA Array: marker(1) + approximateCount(4)
            0x03 -> pos + 1 // Object: marker(1)
            else -> return tag
        }
        if (pos > raw.size) return tag

        var copy: ByteArray? = null
        while (pos + 2 <= raw.size) {
            val nameLen = readUInt16(raw, pos)
            if (nameLen == 0) {
                // AMF0 Object End Marker: 0x00 0x00 0x09
                break
            }
            pos += 2
            if (pos + nameLen >= raw.size) break
            val name = String(raw, pos, nameLen, Charsets.UTF_8)
            pos += nameLen
            val valueType = raw[pos++].toInt() and 0xFF
            if (valueType == 0x00) {
                if (pos + 8 > raw.size) break
                if (name == "duration" || name == "filesize") {
                    val target = copy ?: raw.copyOf().also { copy = it }
                    for (i in 0 until 8) target[pos + i] = 0
                }
                pos += 8
            } else {
                val next = skipAmf0Value(raw, valueType, pos, depth = 0)
                if (next < 0 || next > raw.size) break
                pos = next
            }
        }
        return copy?.let { FlvTag(tag.type, tag.timestamp, it) } ?: tag
    }

    private fun readUInt16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

    private fun readUInt32(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xFF) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 8) or
            (bytes[offset + 3].toLong() and 0xFF)

    private fun skipAmf0Value(bytes: ByteArray, type: Int, start: Int, depth: Int): Int {
        if (depth > 8 || start > bytes.size) return -1
        return when (type) {
            0x00 -> if (start + 8 <= bytes.size) start + 8 else -1 // Number
            0x01 -> if (start + 1 <= bytes.size) start + 1 else -1 // Boolean
            0x02 -> { // String
                if (start + 2 > bytes.size) return -1
                val len = readUInt16(bytes, start)
                val end = start + 2 + len
                if (end <= bytes.size) end else -1
            }
            0x03 -> skipAmf0Pairs(bytes, start, depth + 1) // Object
            0x05, 0x06, 0x0D -> start // Null, Undefined, Unsupported
            0x07 -> if (start + 2 <= bytes.size) start + 2 else -1 // Reference
            0x08 -> { // ECMA Array
                if (start + 4 > bytes.size) return -1
                skipAmf0Pairs(bytes, start + 4, depth + 1)
            }
            0x0A -> { // Strict Array
                if (start + 4 > bytes.size) return -1
                val count = readUInt32(bytes, start)
                if (count > 100_000L) return -1
                var pos = start + 4
                repeat(count.toInt()) {
                    if (pos >= bytes.size) return -1
                    val elemType = bytes[pos++].toInt() and 0xFF
                    pos = skipAmf0Value(bytes, elemType, pos, depth + 1)
                    if (pos < 0) return -1
                }
                pos
            }
            0x0B -> if (start + 10 <= bytes.size) start + 10 else -1 // Date
            0x0C -> { // LongString
                if (start + 4 > bytes.size) return -1
                val len = readUInt32(bytes, start)
                if (len > bytes.size - (start + 4)) -1 else start + 4 + len.toInt()
            }
            else -> -1
        }
    }

    private fun skipAmf0Pairs(bytes: ByteArray, start: Int, depth: Int): Int {
        var pos = start
        while (pos + 2 <= bytes.size) {
            val nameLen = readUInt16(bytes, pos)
            if (nameLen == 0) {
                return if (pos + 3 <= bytes.size && bytes[pos + 2].toInt() == 0x09) pos + 3 else -1
            }
            pos += 2 + nameLen
            if (pos >= bytes.size) return -1
            val vType = bytes[pos++].toInt() and 0xFF
            pos = skipAmf0Value(bytes, vType, pos, depth)
            if (pos < 0) return -1
        }
        return -1
    }

    /**
     * 快速扫描本地 FLV 文件结构：提取视频/音频 Sequence Header（用于检测段内与跨段 SPS/PPS 变化）
     * 以及精确的媒体帧起止时间戳差值。采用 64KB 顺序缓冲流并响应线程中断，大文件低 syscall 开销。
     */
    fun inspectFlvFile(file: java.io.File): FlvFileInspection? {
        if (!file.isFile || file.length() < 13L) return null
        return try {
            java.io.BufferedInputStream(java.io.FileInputStream(file), 64 * 1024).use { input ->
                val header = ByteArray(13)
                if (!readExact(input, header, 0, header.size)) return null
                if (header[0] != 'F'.code.toByte() || header[1] != 'L'.code.toByte() || header[2] != 'V'.code.toByte()) {
                    return null
                }
                val videoConfigs = mutableListOf<ByteArray>()
                val audioConfigs = mutableListOf<ByteArray>()
                val streamOrder = StringBuilder(2)
                var hasVideo = false
                var hasAudio = false
                var firstMediaTs = -1L
                var lastMediaTs = -1L
                val tagHeader = ByteArray(11)
                val probePrefix = ByteArray(5)
                var tagCount = 0

                while (true) {
                    if ((++tagCount and 0xFFF) == 0 && Thread.currentThread().isInterrupted) {
                        return null
                    }
                    if (!readExact(input, tagHeader, 0, 11)) break
                    val type = tagHeader[0].toInt() and 0xFF
                    val dataSize = ((tagHeader[1].toInt() and 0xFF) shl 16) or
                        ((tagHeader[2].toInt() and 0xFF) shl 8) or
                        (tagHeader[3].toInt() and 0xFF)
                    if (dataSize <= 0 || dataSize > MAX_TAG_BYTES) break

                    val ts = ((tagHeader[7].toLong() and 0xFF) shl 24) or
                        ((tagHeader[4].toLong() and 0xFF) shl 16) or
                        ((tagHeader[5].toLong() and 0xFF) shl 8) or
                        (tagHeader[6].toLong() and 0xFF)

                    if (type == TAG_VIDEO || type == TAG_AUDIO) {
                        val prefixLen = minOf(dataSize, probePrefix.size)
                        if (!readExact(input, probePrefix, 0, prefixLen)) break
                        val remainingBody = dataSize - prefixLen
                        val probeTag = FlvTag(type, ts, probePrefix.copyOf(prefixLen))
                        if (type == TAG_VIDEO) {
                            if (probeTag.isVideoCommandFrame) {
                                if (!skipExact(input, remainingBody + 4L)) break
                                continue
                            }
                            if (!hasVideo) streamOrder.append('V')
                            hasVideo = true
                            if (probeTag.isVideoConfig) {
                                val cfg = ByteArray(dataSize)
                                System.arraycopy(probePrefix, 0, cfg, 0, prefixLen)
                                if (remainingBody > 0 && !readExact(input, cfg, prefixLen, remainingBody)) break
                                if (videoConfigs.none { it.contentEquals(cfg) }) {
                                    videoConfigs += cfg
                                }
                                if (!skipExact(input, 4L)) break
                                continue
                            } else if (!probeTag.isVideoSequenceEnd) {
                                if (firstMediaTs < 0L || ts < firstMediaTs) firstMediaTs = ts
                                if (ts > lastMediaTs) lastMediaTs = ts
                            }
                        } else {
                            if (!hasAudio) streamOrder.append('A')
                            hasAudio = true
                            if (probeTag.isAudioConfig) {
                                val cfg = ByteArray(dataSize)
                                System.arraycopy(probePrefix, 0, cfg, 0, prefixLen)
                                if (remainingBody > 0 && !readExact(input, cfg, prefixLen, remainingBody)) break
                                if (audioConfigs.none { it.contentEquals(cfg) }) {
                                    audioConfigs += cfg
                                }
                                if (!skipExact(input, 4L)) break
                                continue
                            } else {
                                if (firstMediaTs < 0L || ts < firstMediaTs) firstMediaTs = ts
                                if (ts > lastMediaTs) lastMediaTs = ts
                            }
                        }
                        if (!skipExact(input, remainingBody.toLong() + 4L)) break
                    } else {
                        if (!skipExact(input, dataSize.toLong() + 4L)) break
                    }
                }

                val durationMillis = if (firstMediaTs >= 0L && lastMediaTs >= firstMediaTs) {
                    lastMediaTs - firstMediaTs
                } else {
                    0L
                }
                FlvFileInspection(
                    hasVideo = hasVideo,
                    hasAudio = hasAudio,
                    distinctVideoConfigs = videoConfigs,
                    distinctAudioConfigs = audioConfigs,
                    durationMillis = durationMillis,
                    streamOrder = streamOrder.toString(),
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readExact(input: java.io.InputStream, buf: ByteArray, offset: Int, len: Int): Boolean {
        var read = 0
        while (read < len) {
            val n = input.read(buf, offset + read, len - read)
            if (n <= 0) return false
            read += n
        }
        return true
    }

    private fun skipExact(input: java.io.InputStream, total: Long): Boolean {
        var remaining = total
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                if (input.read() < 0) return false
                remaining--
            }
        }
        return true
    }

    /**
     * O(1) 读取本地 FLV 精确时长（毫秒）：从头部读首个媒体 tag 时间戳、从尾部按 `PreviousTagSize`
     * 逆向定位最后一条媒体 tag 时间戳，不受 ffprobe `r_frame_rate` 翻倍误算影响。
     */
    fun probeFlvDurationMillis(file: java.io.File): Long {
        if (!file.isFile || file.length() < 28L) return 0L
        return try {
            java.io.RandomAccessFile(file, "r").use { raf ->
                val fileLen = raf.length()
                val header = ByteArray(13)
                raf.readFully(header)
                if (header[0] != 'F'.code.toByte() || header[1] != 'L'.code.toByte() || header[2] != 'V'.code.toByte()) {
                    return 0L
                }
                // 1. 正向读头部前若干条 tag，取首个非配置媒体 tag 的时间戳
                val tagHeader = ByteArray(11)
                val prefix = ByteArray(5)
                var firstTs = -1L
                var scannedHead = 0
                while (scannedHead < 64 && raf.filePointer + 15L <= fileLen) {
                    raf.readFully(tagHeader)
                    val type = tagHeader[0].toInt() and 0xFF
                    val dataSize = ((tagHeader[1].toInt() and 0xFF) shl 16) or
                        ((tagHeader[2].toInt() and 0xFF) shl 8) or
                        (tagHeader[3].toInt() and 0xFF)
                    if (dataSize <= 0 || dataSize > MAX_TAG_BYTES) break
                    val bodyStart = raf.filePointer
                    val nextPos = bodyStart + dataSize.toLong() + 4L
                    if (nextPos > fileLen) break
                    val ts = ((tagHeader[7].toLong() and 0xFF) shl 24) or
                        ((tagHeader[4].toLong() and 0xFF) shl 16) or
                        ((tagHeader[5].toLong() and 0xFF) shl 8) or
                        (tagHeader[6].toLong() and 0xFF)
                    if (type == TAG_VIDEO || type == TAG_AUDIO) {
                        val pLen = minOf(dataSize, prefix.size)
                        raf.readFully(prefix, 0, pLen)
                        val probe = FlvTag(type, ts, prefix.copyOf(pLen))
                        if (!probe.isVideoConfig && !probe.isAudioConfig && !probe.isVideoSequenceEnd && !probe.isVideoCommandFrame) {
                            firstTs = ts
                            break
                        }
                    }
                    raf.seek(nextPos)
                    scannedHead++
                }
                if (firstTs < 0L) return 0L

                // 2. 逆向沿 PreviousTagSize 读取末尾最近若干条媒体 tag 的最大时间戳
                var pos = fileLen
                var lastTs = -1L
                var scannedTail = 0
                val sizeBuf = ByteArray(4)
                while (scannedTail < 32 && pos >= 17L) {
                    raf.seek(pos - 4L)
                    raf.readFully(sizeBuf)
                    val prevTagSize = readUInt32(sizeBuf, 0)
                    if (prevTagSize < 12L || prevTagSize > MAX_TAG_BYTES + 11L) break
                    val tagStart = pos - 4L - prevTagSize
                    if (tagStart < 13L) break
                    raf.seek(tagStart)
                    raf.readFully(tagHeader)
                    val type = tagHeader[0].toInt() and 0xFF
                    val dataSize = ((tagHeader[1].toInt() and 0xFF) shl 16) or
                        ((tagHeader[2].toInt() and 0xFF) shl 8) or
                        (tagHeader[3].toInt() and 0xFF)
                    if (dataSize.toLong() + 11L != prevTagSize) break
                    val ts = ((tagHeader[7].toLong() and 0xFF) shl 24) or
                        ((tagHeader[4].toLong() and 0xFF) shl 16) or
                        ((tagHeader[5].toLong() and 0xFF) shl 8) or
                        (tagHeader[6].toLong() and 0xFF)
                    if (type == TAG_VIDEO || type == TAG_AUDIO) {
                        val pLen = minOf(dataSize, prefix.size)
                        raf.readFully(prefix, 0, pLen)
                        val probe = FlvTag(type, ts, prefix.copyOf(pLen))
                        if (!probe.isVideoConfig && !probe.isAudioConfig && !probe.isVideoSequenceEnd && !probe.isVideoCommandFrame) {
                            if (ts > lastTs) lastTs = ts
                            if (scannedTail >= 4) break
                        }
                    }
                    pos = tagStart
                    scannedTail++
                }
                if (lastTs > firstTs) lastTs - firstTs else 0L
            }
        } catch (_: Exception) {
            0L
        }
    }
}

data class FlvFileInspection(
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val distinctVideoConfigs: List<ByteArray>,
    val distinctAudioConfigs: List<ByteArray>,
    val durationMillis: Long,
    val streamOrder: String = "",
) {
    val hasInternalConfigChange: Boolean
        get() = distinctVideoConfigs.size > 1 || distinctAudioConfigs.size > 1
}

class FlvReader(private val source: BufferedSource) {

    /** FLV 文件头第 5 字节声明的视频流标记（`TypeFlagsVideo`, bit 0）。 */
    var headerHasVideo: Boolean = false
        private set

    fun readFileHeader() {
        if (!source.request(13)) throw IOException("流太短，读不到 FLV 文件头")
        val header = source.readByteArray(9)
        if (header[0] != 'F'.code.toByte() || header[1] != 'L'.code.toByte() || header[2] != 'V'.code.toByte()) {
            throw IOException("不是 FLV 流（首字节 ${header.take(4).joinToString(" ") { "%02X".format(it) }}）")
        }
        headerHasVideo = (header[4].toInt() and 0x01) != 0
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
