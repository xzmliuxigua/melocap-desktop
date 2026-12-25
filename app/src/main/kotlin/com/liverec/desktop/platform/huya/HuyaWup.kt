package com.liverec.desktop.platform.huya

import com.liverec.desktop.platform.HttpStatusException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPInputStream

// ───────────────────────── WUP 常量 ─────────────────────────

internal const val HUYA_WUP_URL = "https://wup.huya.com"
internal const val HUYA_PC_EXE_UA = "pc_exe&7100007&official"
internal const val HUYA_PC_EXE_APP_ID = 66
internal const val HUYA_WUP_HTTP_UA =
    "HYSDK(Windows,30000002)_APP(pc_exe&7100007&official)_SDK(trans&2.32.3.5646)"

internal const val HUYA_SERVANT_LIVING_INFO = "huyaliveui"
internal const val HUYA_FUNC_GET_LIVING_INFO = "getLivingInfo"
internal const val HUYA_SERVANT_LIVE_UI = "liveui"
internal const val HUYA_FUNC_GET_CDN_TOKEN_EX = "getCdnTokenInfoEx"

private val OCTET_STREAM_MEDIA_TYPE = "application/octet-stream".toMediaType()

// ───────────────────────── TARS 基础类型与编解码 ─────────────────────────

internal object WupTarsType {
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

internal data class WupTarsHead(val tag: Int, val type: Int)

internal class WupTarsWriter {

    private val out = ByteArrayOutputStream()

    fun writeHead(tag: Int, type: Int) {
        require(tag in 0..255) { "TARS tag out of range: $tag" }
        if (tag < 15) {
            out.write((tag shl 4) or (type and 0x0F))
        } else {
            out.write(0xF0 or (type and 0x0F))
            out.write(tag and 0xFF)
        }
    }

    fun writeInt(tag: Int, value: Int) = writeInt(tag, value.toLong())

    fun writeInt(tag: Int, value: Long) {
        when {
            value == 0L -> writeHead(tag, WupTarsType.ZERO)
            value in Byte.MIN_VALUE..Byte.MAX_VALUE -> {
                writeHead(tag, WupTarsType.INT8)
                out.write(value.toInt() and 0xFF)
            }
            value in Short.MIN_VALUE..Short.MAX_VALUE -> {
                writeHead(tag, WupTarsType.INT16)
                out.write((value.toInt() ushr 8) and 0xFF)
                out.write(value.toInt() and 0xFF)
            }
            value in Int.MIN_VALUE..Int.MAX_VALUE -> {
                writeHead(tag, WupTarsType.INT32)
                writeInt32Raw(value.toInt())
            }
            else -> {
                writeHead(tag, WupTarsType.INT64)
                writeInt32Raw((value ushr 32).toInt())
                writeInt32Raw(value.toInt())
            }
        }
    }

    fun writeBool(tag: Int, value: Boolean) {
        writeInt(tag, if (value) 1L else 0L)
    }

    fun writeFloat(tag: Int, value: Float) {
        writeHead(tag, WupTarsType.FLOAT)
        writeInt32Raw(java.lang.Float.floatToRawIntBits(value))
    }

    fun writeDouble(tag: Int, value: Double) {
        writeHead(tag, WupTarsType.DOUBLE)
        val bits = java.lang.Double.doubleToRawLongBits(value)
        writeInt32Raw((bits ushr 32).toInt())
        writeInt32Raw(bits.toInt())
    }

    fun writeString(tag: Int, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        if (bytes.size <= 0xFF) {
            writeHead(tag, WupTarsType.STRING1)
            out.write(bytes.size)
        } else {
            writeHead(tag, WupTarsType.STRING4)
            writeInt32Raw(bytes.size)
        }
        out.write(bytes, 0, bytes.size)
    }

    fun writeBytes(tag: Int, value: ByteArray) {
        writeHead(tag, WupTarsType.SIMPLE_LIST)
        writeHead(0, WupTarsType.INT8)
        writeInt(0, value.size.toLong())
        out.write(value, 0, value.size)
    }

    fun writeStruct(tag: Int, block: WupTarsWriter.() -> Unit) {
        writeHead(tag, WupTarsType.STRUCT_BEGIN)
        block()
        writeHead(0, WupTarsType.STRUCT_END)
    }

    fun writeStructBytes(tag: Int, body: ByteArray) {
        writeHead(tag, WupTarsType.STRUCT_BEGIN)
        out.write(body, 0, body.size)
        writeHead(0, WupTarsType.STRUCT_END)
    }

    fun writeList(tag: Int, count: Int, writeElement: WupTarsWriter.(Int) -> Unit) {
        writeHead(tag, WupTarsType.LIST)
        writeInt(0, count.toLong())
        for (i in 0 until count) {
            writeElement(i)
        }
    }

    fun writeStringList(tag: Int, values: List<String>) {
        writeList(tag, values.size) { index ->
            writeString(0, values[index])
        }
    }

    fun writeMap(tag: Int, count: Int, writeEntry: WupTarsWriter.(Int) -> Unit) {
        writeHead(tag, WupTarsType.MAP)
        writeInt(0, count.toLong())
        for (i in 0 until count) {
            writeEntry(i)
        }
    }

    fun writeStringMap(tag: Int, map: Map<String, String>) {
        val entries = map.entries.toList()
        writeMap(tag, entries.size) { index ->
            val entry = entries[index]
            writeString(0, entry.key)
            writeString(1, entry.value)
        }
    }

    fun writeBytesMap(tag: Int, map: Map<String, ByteArray>) {
        val entries = map.entries.toList()
        writeMap(tag, entries.size) { index ->
            val entry = entries[index]
            writeString(0, entry.key)
            writeBytes(1, entry.value)
        }
    }

    fun toByteArray(): ByteArray = out.toByteArray()

    private fun writeInt32Raw(value: Int) {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }
}

internal class WupTarsReader(
    private val bytes: ByteArray,
    var pos: Int = 0,
    private val end: Int = bytes.size,
) {
    val remaining: Int get() = end - pos

    fun readHead(): WupTarsHead? {
        if (pos >= end) return null
        val b = bytes[pos++].toInt() and 0xFF
        val type = b and 0x0F
        var tag = (b and 0xF0) ushr 4
        if (tag == 0x0F) {
            if (pos >= end) return null
            tag = bytes[pos++].toInt() and 0xFF
        }
        return WupTarsHead(tag, type)
    }

    fun readInt(type: Int): Long? = when (type) {
        WupTarsType.ZERO -> 0L
        WupTarsType.INT8 -> if (remaining < 1) null else bytes[pos++].toLong()
        WupTarsType.INT16 -> {
            if (remaining < 2) null
            else {
                val v = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
                pos += 2
                v.toShort().toLong()
            }
        }
        WupTarsType.INT32 -> {
            if (remaining < 4) null
            else {
                val v = readInt32Raw(pos)
                pos += 4
                v.toLong()
            }
        }
        WupTarsType.INT64 -> {
            if (remaining < 8) null
            else {
                val hi = readInt32Raw(pos).toLong()
                val lo = readInt32Raw(pos + 4).toLong() and 0xFFFFFFFFL
                pos += 8
                (hi shl 32) or lo
            }
        }
        else -> null
    }

    fun readFloat(type: Int): Float? = when (type) {
        WupTarsType.ZERO -> 0f
        WupTarsType.FLOAT -> {
            if (remaining < 4) null
            else {
                val bits = readInt32Raw(pos)
                pos += 4
                java.lang.Float.intBitsToFloat(bits)
            }
        }
        else -> null
    }

    fun readDouble(type: Int): Double? = when (type) {
        WupTarsType.ZERO -> 0.0
        WupTarsType.FLOAT -> readFloat(type)?.toDouble()
        WupTarsType.DOUBLE -> {
            if (remaining < 8) null
            else {
                val hi = readInt32Raw(pos).toLong()
                val lo = readInt32Raw(pos + 4).toLong() and 0xFFFFFFFFL
                pos += 8
                java.lang.Double.longBitsToDouble((hi shl 32) or lo)
            }
        }
        else -> null
    }

    fun readString(type: Int): String? {
        val len = when (type) {
            WupTarsType.STRING1 -> if (remaining < 1) return null else (bytes[pos++].toInt() and 0xFF)
            WupTarsType.STRING4 -> if (remaining < 4) return null else readInt32Raw(pos).also { pos += 4 }
            else -> return null
        }
        if (len < 0 || len > MAX_BYTES || remaining < len) return null
        val text = String(bytes, pos, len, Charsets.UTF_8)
        pos += len
        return text
    }

    fun readCount(): Int? {
        val h = readHead() ?: return null
        val count = readInt(h.type) ?: return null
        if (count < 0 || count > MAX_ELEMENTS) return null
        return count.toInt()
    }

    fun readSimpleList(): ByteArray? {
        val elemHead = readHead() ?: return null
        if (elemHead.type != WupTarsType.INT8) return null
        val lenHead = readHead() ?: return null
        val len = readInt(lenHead.type) ?: return null
        if (len < 0 || len > MAX_BYTES || remaining < len) return null
        val size = len.toInt()
        val copy = bytes.copyOfRange(pos, pos + size)
        pos += size
        return copy
    }

    fun readTopLevel(onField: (WupTarsHead, WupTarsReader) -> Boolean): Boolean {
        while (remaining > 0) {
            val head = readHead() ?: return false
            if (head.type == WupTarsType.STRUCT_END) return true
            if (!onField(head, this)) return false
        }
        return true
    }

    fun readStruct(onField: (WupTarsHead, WupTarsReader) -> Boolean): Boolean {
        while (true) {
            val head = readHead() ?: return false
            if (head.type == WupTarsType.STRUCT_END) return true
            if (!onField(head, this)) return false
        }
    }

    fun readList(onElement: (WupTarsHead, WupTarsReader) -> Boolean): Boolean {
        val count = readCount() ?: return false
        repeat(count) {
            val head = readHead() ?: return false
            if (!onElement(head, this)) return false
        }
        return true
    }

    fun readStringBytesMap(): Map<String, ByteArray>? {
        val count = readCount() ?: return null
        val out = LinkedHashMap<String, ByteArray>(minOf(count, 16))
        repeat(count) {
            val kh = readHead() ?: return null
            val key = readString(kh.type) ?: return null
            val vh = readHead() ?: return null
            if (vh.type != WupTarsType.SIMPLE_LIST) return null
            val value = readSimpleList() ?: return null
            out[key] = value
        }
        return out
    }

    fun readStringStringMap(): Map<String, String>? {
        val count = readCount() ?: return null
        val out = LinkedHashMap<String, String>(minOf(count, 16))
        repeat(count) {
            val kh = readHead() ?: return null
            val key = readString(kh.type) ?: return null
            val vh = readHead() ?: return null
            val value = readString(vh.type) ?: return null
            out[key] = value
        }
        return out
    }

    fun skip(type: Int, depth: Int = 0): Boolean {
        if (depth > MAX_DEPTH) return false
        return when (type) {
            WupTarsType.ZERO -> true
            WupTarsType.INT8 -> advance(1)
            WupTarsType.INT16 -> advance(2)
            WupTarsType.INT32, WupTarsType.FLOAT -> advance(4)
            WupTarsType.INT64, WupTarsType.DOUBLE -> advance(8)
            WupTarsType.STRING1 -> {
                if (remaining < 1) false else advance(bytes[pos++].toInt() and 0xFF)
            }
            WupTarsType.STRING4 -> {
                if (remaining < 4) false
                else {
                    val len = readInt32Raw(pos)
                    pos += 4
                    advance(len)
                }
            }
            WupTarsType.LIST -> {
                val count = readCount() ?: return false
                repeat(count) {
                    val h = readHead() ?: return false
                    if (!skip(h.type, depth + 1)) return false
                }
                true
            }
            WupTarsType.MAP -> {
                val count = readCount() ?: return false
                repeat(count) {
                    val kh = readHead() ?: return false
                    if (!skip(kh.type, depth + 1)) return false
                    val vh = readHead() ?: return false
                    if (!skip(vh.type, depth + 1)) return false
                }
                true
            }
            WupTarsType.STRUCT_BEGIN -> {
                while (true) {
                    val h = readHead() ?: return false
                    if (h.type == WupTarsType.STRUCT_END) break
                    if (!skip(h.type, depth + 1)) return false
                }
                true
            }
            WupTarsType.SIMPLE_LIST -> {
                val elemHead = readHead() ?: return false
                if (elemHead.type != WupTarsType.INT8) return false
                val lenHead = readHead() ?: return false
                val len = readInt(lenHead.type) ?: return false
                if (len < 0 || len > MAX_BYTES) false else advance(len.toInt())
            }
            else -> false
        }
    }

    private fun advance(n: Int): Boolean {
        if (n < 0 || remaining < n) return false
        pos += n
        return true
    }

    private fun readInt32Raw(at: Int): Int =
        ((bytes[at].toInt() and 0xFF) shl 24) or
            ((bytes[at + 1].toInt() and 0xFF) shl 16) or
            ((bytes[at + 2].toInt() and 0xFF) shl 8) or
            (bytes[at + 3].toInt() and 0xFF)

    private companion object {
        const val MAX_ELEMENTS = 20_000
        const val MAX_BYTES = 4 * 1024 * 1024
        const val MAX_DEPTH = 32
    }
}

// ───────────────────────── WUP v3 信封编解码 ─────────────────────────

internal data class WupResponsePacket(
    val version: Int,
    val requestId: Int,
    val servantName: String,
    val funcName: String,
    val attributes: Map<String, ByteArray>,
    val status: Map<String, String>,
) {
    /** 提取无名返回值（TARS RPC 返回码，key=""，tag 0 整型，通常 0 表示成功）。 */
    fun returnCode(): Long? {
        val retBytes = attributes[""] ?: return null
        val reader = WupTarsReader(retBytes)
        val head = reader.readHead() ?: return null
        return reader.readInt(head.type)
    }
}

internal fun encodeWupRequest(
    servantName: String,
    funcName: String,
    attrName: String,
    structPayload: ByteArray,
    requestId: Int = 1,
): ByteArray {
    val wrappedStruct = WupTarsWriter().apply {
        writeStructBytes(0, structPayload)
    }.toByteArray()
    return encodeWupEnvelope(
        servantName = servantName,
        funcName = funcName,
        attributes = mapOf(attrName to wrappedStruct),
        requestId = requestId,
    )
}

internal fun encodeWupEnvelope(
    servantName: String,
    funcName: String,
    attributes: Map<String, ByteArray>,
    requestId: Int = 1,
    status: Map<String, String> = emptyMap(),
): ByteArray {
    val attrBuf = WupTarsWriter().apply {
        writeBytesMap(0, attributes)
    }.toByteArray()

    val packetBody = WupTarsWriter().apply {
        writeInt(1, 3) // iVersion = 3 (WUP v3)
        writeInt(2, 0) // cPacketType = 0
        writeInt(3, 0) // iMessageType = 0
        writeInt(4, requestId)
        writeString(5, servantName)
        writeString(6, funcName)
        writeBytes(7, attrBuf)
        writeInt(8, 0) // iTimeout = 0
        writeStringMap(9, emptyMap()) // context
        writeStringMap(10, status) // status
    }.toByteArray()

    val totalLength = packetBody.size + 4
    val out = ByteArray(totalLength)
    out[0] = ((totalLength ushr 24) and 0xFF).toByte()
    out[1] = ((totalLength ushr 16) and 0xFF).toByte()
    out[2] = ((totalLength ushr 8) and 0xFF).toByte()
    out[3] = (totalLength and 0xFF).toByte()
    System.arraycopy(packetBody, 0, out, 4, packetBody.size)
    return out
}

internal fun decodeWupResponse(rawBytes: ByteArray): WupResponsePacket? {
    val bytes = maybeGunzip(rawBytes) ?: return null
    if (bytes.size < 4) return null

    val totalLength =
        ((bytes[0].toInt() and 0xFF) shl 24) or
            ((bytes[1].toInt() and 0xFF) shl 16) or
            ((bytes[2].toInt() and 0xFF) shl 8) or
            (bytes[3].toInt() and 0xFF)
    if (totalLength < 4 || totalLength > bytes.size) return null

    var version = 0
    var requestId = 0
    var servantName = ""
    var funcName = ""
    var bufferBytes: ByteArray? = null
    var status: Map<String, String> = emptyMap()

    val reader = WupTarsReader(bytes, pos = 4, end = totalLength)
    val ok = reader.readTopLevel { head, r ->
        when (head.tag) {
            1 -> {
                version = r.readInt(head.type)?.toInt() ?: return@readTopLevel false
                true
            }
            4 -> {
                requestId = r.readInt(head.type)?.toInt() ?: return@readTopLevel false
                true
            }
            5 -> {
                servantName = r.readString(head.type) ?: return@readTopLevel false
                true
            }
            6 -> {
                funcName = r.readString(head.type) ?: return@readTopLevel false
                true
            }
            7 -> {
                if (head.type != WupTarsType.SIMPLE_LIST) return@readTopLevel false
                bufferBytes = r.readSimpleList() ?: return@readTopLevel false
                true
            }
            10 -> {
                if (head.type == WupTarsType.MAP) {
                    status = r.readStringStringMap() ?: return@readTopLevel false
                    true
                } else {
                    r.skip(head.type)
                }
            }
            else -> r.skip(head.type)
        }
    }
    if (!ok) return null
    val sBuffer = bufferBytes ?: return null

    var attrs: Map<String, ByteArray>? = null
    val attrReader = WupTarsReader(sBuffer)
    val attrOk = attrReader.readTopLevel { head, r ->
        if (head.tag == 0 && head.type == WupTarsType.MAP) {
            attrs = r.readStringBytesMap() ?: return@readTopLevel false
            true
        } else {
            r.skip(head.type)
        }
    }
    if (!attrOk) return null

    return WupResponsePacket(
        version = version,
        requestId = requestId,
        servantName = servantName,
        funcName = funcName,
        attributes = attrs ?: emptyMap(),
        status = status,
    )
}

private fun maybeGunzip(raw: ByteArray): ByteArray? {
    if (raw.size < 2 || raw[0] != 0x1F.toByte() || raw[1] != 0x8B.toByte()) return raw
    return try {
        GZIPInputStream(ByteArrayInputStream(raw)).use { gzip ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            var total = 0
            while (true) {
                val read = gzip.read(buf)
                if (read <= 0) break
                total += read
                if (total > MAX_GUNZIP_BYTES) return null
                out.write(buf, 0, read)
            }
            out.toByteArray()
        }
    } catch (_: Exception) {
        null
    }
}

private const val MAX_GUNZIP_BYTES = 4 * 1024 * 1024

// ───────────────────────── 虎牙 WUP 数据结构 ─────────────────────────

internal data class HuyaWupStreamInfo(
    val cdnType: String,
    val isMaster: Int = 0,
    val channelId: Long = 0L,
    val subChannelId: Long = 0L,
    val presenterUid: Long = 0L,
    val streamName: String,
    val flvUrl: String,
    val flvUrlSuffix: String = "flv",
    val flvAntiCode: String = "",
    val hlsUrl: String = "",
    val hlsUrlSuffix: String = "m3u8",
    val hlsAntiCode: String = "",
    val lineIndex: Int = 0,
    val pcPriorityRate: Int = 0,
    val webPriorityRate: Int = 0,
    val mobilePriorityRate: Int = 0,
    val isHevcSupport: Boolean = false,
)

internal data class HuyaWupBitRateInfo(
    val displayName: String,
    val bitRate: Int,
    val codecType: Int = 0,
    val compatibleFlag: Int = 0,
    val hevcBitRate: Int = 0,
    val nominalBitRate: Int = 0,
)

internal data class HuyaLivingInfo(
    val isLiving: Boolean,
    val presenterUid: Long,
    val roomId: Long = 0L,
    val nick: String? = null,
    val roomTitle: String? = null,
    val avatarUrl: String? = null,
    val settingBitRate: Int = 0,
    val streams: List<HuyaWupStreamInfo> = emptyList(),
    val bitRates: List<HuyaWupBitRateInfo> = emptyList(),
)

internal data class HuyaCdnTokenEx(
    val flvToken: String,
    val expireTime: Int = 0,
)

// ───────────────────────── GetLivingInfo 编解码 ─────────────────────────

internal fun encodeGetLivingInfoRequest(
    presenterUid: Long,
    huyaUa: String = HUYA_PC_EXE_UA,
    requestId: Int = 1,
): ByteArray {
    val reqStruct = WupTarsWriter().apply {
        writeStruct(0) { // tId: UserId
            writeInt(0, 0L) // lUid
            writeString(1, "") // sGuid
            writeString(2, "") // sToken
            writeString(3, huyaUa) // sHuYaUA
            writeString(4, "") // sCookie
            writeInt(5, 0) // iTokenType
        }
        writeInt(1, 0L) // lTopSid
        writeInt(2, 0L) // lSubSid
        writeInt(3, presenterUid) // lPresenterUid
        writeString(4, "") // sTraceSource
        writeString(5, "") // sPassword
    }.toByteArray()

    return encodeWupRequest(
        servantName = HUYA_SERVANT_LIVING_INFO,
        funcName = HUYA_FUNC_GET_LIVING_INFO,
        attrName = "tReq",
        structPayload = reqStruct,
        requestId = requestId,
    )
}

internal fun decodeGetLivingInfoResponse(packet: WupResponsePacket): HuyaLivingInfo? {
    val rspBytes = packet.attributes["tRsp"] ?: return null
    val reader = WupTarsReader(rspBytes)
    val outer = reader.readHead() ?: return null
    if (outer.type != WupTarsType.STRUCT_BEGIN) return null

    var isLiving = false
    var presenterUid = 0L
    var roomId = 0L
    var nick: String? = null
    var roomTitle: String? = null
    var avatarUrl: String? = null
    var settingBitRate = 0
    val streams = mutableListOf<HuyaWupStreamInfo>()
    val bitRates = mutableListOf<HuyaWupBitRateInfo>()

    val ok = reader.readStruct { head, r ->
        when (head.tag) {
            0 -> {
                isLiving = (r.readInt(head.type) ?: return@readStruct false) != 0L
                true
            }
            1 -> { // tNotice: BeginLiveNotice
                if (head.type != WupTarsType.STRUCT_BEGIN) return@readStruct r.skip(head.type)
                r.readStruct { nh, nr ->
                    when (nh.tag) {
                        0 -> {
                            presenterUid = nr.readInt(nh.type) ?: return@readStruct false
                            true
                        }
                        5 -> { // vStreamInfo
                            if (nh.type != WupTarsType.LIST) return@readStruct nr.skip(nh.type)
                            nr.readList { eh, er ->
                                if (eh.type != WupTarsType.STRUCT_BEGIN) return@readList er.skip(eh.type)
                                val parsed = readWupStreamInfo(er) ?: return@readList false
                                streams += parsed
                                true
                            }
                        }
                        12 -> { // sNick
                            if (nh.type != WupTarsType.STRING1 && nh.type != WupTarsType.STRING4) {
                                return@readStruct nr.skip(nh.type)
                            }
                            nick = (nr.readString(nh.type) ?: return@readStruct false)
                                .trim().takeIf { it.isNotEmpty() }
                            true
                        }
                        17 -> { // vBitRateInfo
                            if (nh.type != WupTarsType.LIST) return@readStruct nr.skip(nh.type)
                            nr.readList { eh, er ->
                                if (eh.type != WupTarsType.STRUCT_BEGIN) return@readList er.skip(eh.type)
                                val parsed = readWupBitRateInfo(er) ?: return@readList false
                                bitRates += parsed
                                true
                            }
                        }
                        18 -> { // sLiveDesc (room title)
                            if (nh.type != WupTarsType.STRING1 && nh.type != WupTarsType.STRING4) {
                                return@readStruct nr.skip(nh.type)
                            }
                            roomTitle = (nr.readString(nh.type) ?: return@readStruct false)
                                .trim().takeIf { it.isNotEmpty() }
                            true
                        }
                        20 -> { // sAvatar180
                            if (nh.type != WupTarsType.STRING1 && nh.type != WupTarsType.STRING4) {
                                return@readStruct nr.skip(nh.type)
                            }
                            avatarUrl = (nr.readString(nh.type) ?: return@readStruct false)
                                .trim().takeIf { it.isNotEmpty() }
                            true
                        }
                        32 -> { // lRoomId
                            roomId = nr.readInt(nh.type) ?: return@readStruct false
                            true
                        }
                        else -> nr.skip(nh.type)
                    }
                }
            }
            2 -> { // tStreamSettingNotice
                if (head.type != WupTarsType.STRUCT_BEGIN) return@readStruct r.skip(head.type)
                r.readStruct { sh, sr ->
                    when (sh.tag) {
                        1 -> {
                            settingBitRate = sr.readInt(sh.type)?.toInt() ?: return@readStruct false
                            true
                        }
                        else -> sr.skip(sh.type)
                    }
                }
            }
            else -> r.skip(head.type)
        }
    }
    if (!ok) return null

    return HuyaLivingInfo(
        isLiving = isLiving,
        presenterUid = presenterUid,
        roomId = roomId,
        nick = nick,
        roomTitle = roomTitle,
        avatarUrl = avatarUrl,
        settingBitRate = settingBitRate,
        streams = streams,
        bitRates = bitRates,
    )
}

private fun readWupStreamInfo(reader: WupTarsReader): HuyaWupStreamInfo? {
    var cdnType = ""
    var isMaster = 0
    var channelId = 0L
    var subChannelId = 0L
    var presenterUid = 0L
    var streamName = ""
    var flvUrl = ""
    var flvUrlSuffix = "flv"
    var flvAntiCode = ""
    var hlsUrl = ""
    var hlsUrlSuffix = "m3u8"
    var hlsAntiCode = ""
    var lineIndex = 0
    var pcPriorityRate = 0
    var webPriorityRate = 0
    var mobilePriorityRate = 0
    var isHevcSupport = false

    val ok = reader.readStruct { h, r ->
        when (h.tag) {
            0 -> { cdnType = r.readString(h.type) ?: return@readStruct false; true }
            1 -> { isMaster = r.readInt(h.type)?.toInt() ?: return@readStruct false; true }
            2 -> { channelId = r.readInt(h.type) ?: return@readStruct false; true }
            3 -> { subChannelId = r.readInt(h.type) ?: return@readStruct false; true }
            4 -> { presenterUid = r.readInt(h.type) ?: return@readStruct false; true }
            5 -> { streamName = r.readString(h.type) ?: return@readStruct false; true }
            6 -> { flvUrl = r.readString(h.type) ?: return@readStruct false; true }
            7 -> { flvUrlSuffix = r.readString(h.type) ?: return@readStruct false; true }
            8 -> { flvAntiCode = r.readString(h.type) ?: return@readStruct false; true }
            9 -> { hlsUrl = r.readString(h.type) ?: return@readStruct false; true }
            10 -> { hlsUrlSuffix = r.readString(h.type) ?: return@readStruct false; true }
            11 -> { hlsAntiCode = r.readString(h.type) ?: return@readStruct false; true }
            12 -> { lineIndex = r.readInt(h.type)?.toInt() ?: return@readStruct false; true }
            14 -> { pcPriorityRate = r.readInt(h.type)?.toInt() ?: return@readStruct false; true }
            15 -> { webPriorityRate = r.readInt(h.type)?.toInt() ?: return@readStruct false; true }
            16 -> { mobilePriorityRate = r.readInt(h.type)?.toInt() ?: return@readStruct false; true }
            23 -> { isHevcSupport = (r.readInt(h.type) ?: return@readStruct false) != 0L; true }
            else -> r.skip(h.type)
        }
    }
    if (!ok) return null

    return HuyaWupStreamInfo(
        cdnType = cdnType,
        isMaster = isMaster,
        channelId = channelId,
        subChannelId = subChannelId,
        presenterUid = presenterUid,
        streamName = streamName,
        flvUrl = flvUrl,
        flvUrlSuffix = flvUrlSuffix.ifBlank { "flv" },
        flvAntiCode = flvAntiCode,
        hlsUrl = hlsUrl,
        hlsUrlSuffix = hlsUrlSuffix.ifBlank { "m3u8" },
        hlsAntiCode = hlsAntiCode,
        lineIndex = lineIndex,
        pcPriorityRate = pcPriorityRate,
        webPriorityRate = webPriorityRate,
        mobilePriorityRate = mobilePriorityRate,
        isHevcSupport = isHevcSupport,
    )
}

private fun readWupBitRateInfo(reader: WupTarsReader): HuyaWupBitRateInfo? {
    var displayName = ""
    var bitRate = 0
    var codecType = 0
    var compatibleFlag = 0
    var hevcBitRate = 0
    var nominalBitRate = 0

    val ok = reader.readStruct { h, r ->
        when (h.tag) {
            0 -> { displayName = r.readString(h.type)?.trim() ?: return@readStruct false; true }
            1 -> { bitRate = r.readInt(h.type)?.toInt() ?: return@readStruct false; true }
            2 -> { codecType = r.readInt(h.type)?.toInt() ?: return@readStruct false; true }
            3 -> { compatibleFlag = r.readInt(h.type)?.toInt() ?: return@readStruct false; true }
            4 -> { hevcBitRate = r.readInt(h.type)?.toInt() ?: return@readStruct false; true }
            12 -> { nominalBitRate = r.readInt(h.type)?.toInt() ?: return@readStruct false; true }
            else -> r.skip(h.type)
        }
    }
    if (!ok) return null

    return HuyaWupBitRateInfo(
        displayName = displayName,
        bitRate = bitRate,
        codecType = codecType,
        compatibleFlag = compatibleFlag,
        hevcBitRate = hevcBitRate,
        nominalBitRate = nominalBitRate,
    )
}

internal fun encodeGetLivingInfoResponse(
    info: HuyaLivingInfo,
    returnCode: Int = 0,
    requestId: Int = 1,
): ByteArray {
    val retBuf = WupTarsWriter().apply { writeInt(0, returnCode) }.toByteArray()
    val rspBuf = WupTarsWriter().apply {
        writeStruct(0) {
            writeBool(0, info.isLiving)
            writeStruct(1) {
                writeInt(0, info.presenterUid)
                writeList(5, info.streams.size) { index ->
                    val s = info.streams[index]
                    writeStruct(0) {
                        writeString(0, s.cdnType)
                        writeInt(1, s.isMaster)
                        writeInt(2, s.channelId)
                        writeInt(3, s.subChannelId)
                        writeInt(4, s.presenterUid)
                        writeString(5, s.streamName)
                        writeString(6, s.flvUrl)
                        writeString(7, s.flvUrlSuffix)
                        writeString(8, s.flvAntiCode)
                        writeString(9, s.hlsUrl)
                        writeString(10, s.hlsUrlSuffix)
                        writeString(11, s.hlsAntiCode)
                        writeInt(12, s.lineIndex)
                        writeInt(14, s.pcPriorityRate)
                        writeInt(15, s.webPriorityRate)
                        writeInt(16, s.mobilePriorityRate)
                        writeBool(23, s.isHevcSupport)
                    }
                }
                writeString(12, info.nick.orEmpty())
                writeList(17, info.bitRates.size) { index ->
                    val b = info.bitRates[index]
                    writeStruct(0) {
                        writeString(0, b.displayName)
                        writeInt(1, b.bitRate)
                        writeInt(2, b.codecType)
                        writeInt(3, b.compatibleFlag)
                        writeInt(4, b.hevcBitRate)
                        writeInt(12, b.nominalBitRate)
                    }
                }
                writeString(18, info.roomTitle.orEmpty())
                writeString(20, info.avatarUrl.orEmpty())
                writeInt(32, info.roomId)
            }
            writeStruct(2) {
                writeInt(1, info.settingBitRate)
            }
        }
    }.toByteArray()

    return encodeWupEnvelope(
        servantName = HUYA_SERVANT_LIVING_INFO,
        funcName = HUYA_FUNC_GET_LIVING_INFO,
        attributes = linkedMapOf("" to retBuf, "tRsp" to rspBuf),
        requestId = requestId,
    )
}

// ───────────────────────── GetCdnTokenInfoEx 编解码 ─────────────────────────

internal fun encodeGetCdnTokenExRequest(
    streamName: String,
    flvUrl: String = "",
    loopTime: Int = 0,
    huyaUa: String = HUYA_PC_EXE_UA,
    appId: Int = HUYA_PC_EXE_APP_ID,
    requestId: Int = 1,
): ByteArray {
    val reqStruct = WupTarsWriter().apply {
        writeString(0, flvUrl) // sFlvUrl
        writeString(1, streamName) // sStreamName
        writeInt(2, loopTime) // iLoopTime
        writeStruct(3) { // tId: UserId
            writeInt(0, 0L)
            writeString(1, "")
            writeString(2, "")
            writeString(3, huyaUa)
            writeString(4, "")
            writeInt(5, 0)
        }
        writeInt(4, appId) // iAppId = 66
    }.toByteArray()

    return encodeWupRequest(
        servantName = HUYA_SERVANT_LIVE_UI,
        funcName = HUYA_FUNC_GET_CDN_TOKEN_EX,
        attrName = "tReq",
        structPayload = reqStruct,
        requestId = requestId,
    )
}

internal fun decodeGetCdnTokenExResponse(packet: WupResponsePacket): HuyaCdnTokenEx? {
    val rspBytes = packet.attributes["tRsp"] ?: return null
    val reader = WupTarsReader(rspBytes)
    val outer = reader.readHead() ?: return null
    if (outer.type != WupTarsType.STRUCT_BEGIN) return null

    var flvToken = ""
    var expireTime = 0
    val ok = reader.readStruct { head, r ->
        when (head.tag) {
            0 -> { flvToken = r.readString(head.type) ?: return@readStruct false; true }
            1 -> { expireTime = r.readInt(head.type)?.toInt() ?: return@readStruct false; true }
            else -> r.skip(head.type)
        }
    }
    if (!ok || flvToken.isBlank()) return null
    return HuyaCdnTokenEx(flvToken = flvToken, expireTime = expireTime)
}

internal fun encodeGetCdnTokenExResponse(
    token: HuyaCdnTokenEx,
    returnCode: Int = 0,
    requestId: Int = 1,
): ByteArray {
    val retBuf = WupTarsWriter().apply { writeInt(0, returnCode) }.toByteArray()
    val rspBuf = WupTarsWriter().apply {
        writeStruct(0) {
            writeString(0, token.flvToken)
            writeInt(1, token.expireTime)
        }
    }.toByteArray()

    return encodeWupEnvelope(
        servantName = HUYA_SERVANT_LIVE_UI,
        funcName = HUYA_FUNC_GET_CDN_TOKEN_EX,
        attributes = linkedMapOf("" to retBuf, "tRsp" to rspBuf),
        requestId = requestId,
    )
}

// ───────────────────────── WUP HTTP 客户端 ─────────────────────────

internal class HuyaWupClient(
    private val client: OkHttpClient,
    private val wupUrl: String = HUYA_WUP_URL,
    private val cookieProvider: () -> String? = { null },
) {
    fun getLivingInfo(presenterUid: Long): HuyaLivingInfo {
        val payload = encodeGetLivingInfoRequest(presenterUid)
        val packet = postWup(payload, HUYA_FUNC_GET_LIVING_INFO)
        val rc = packet.returnCode()
        if (rc != null && rc != 0L) {
            throw IOException("WUP $HUYA_FUNC_GET_LIVING_INFO 返回错误码 $rc")
        }
        return decodeGetLivingInfoResponse(packet)
            ?: throw IOException("WUP getLivingInfo 响应缺少有效 tRsp 结构")
    }

    fun getCdnTokenInfoEx(streamName: String, flvUrl: String = ""): HuyaCdnTokenEx {
        val payload = encodeGetCdnTokenExRequest(streamName = streamName, flvUrl = flvUrl)
        val packet = postWup(payload, HUYA_FUNC_GET_CDN_TOKEN_EX)
        val rc = packet.returnCode()
        if (rc != null && rc != 0L) {
            throw IOException("WUP $HUYA_FUNC_GET_CDN_TOKEN_EX 返回错误码 $rc")
        }
        return decodeGetCdnTokenExResponse(packet)
            ?: throw IOException("WUP getCdnTokenInfoEx 响应缺少有效 sFlvToken")
    }

    private fun postWup(body: ByteArray, funcName: String): WupResponsePacket {
        val builder = Request.Builder()
            .url(wupUrl)
            .header("User-Agent", HUYA_WUP_HTTP_UA)
            .header("Origin", HUYA_WEB_BASE.trimEnd('/'))
            .header("Referer", HUYA_WEB_BASE)
            .post(body.toRequestBody(OCTET_STREAM_MEDIA_TYPE))

        cookieProvider()?.takeIf { it.isNotBlank() }?.let { builder.header("Cookie", it) }

        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code, "$wupUrl/$funcName")
            val raw = response.body?.bytes() ?: ByteArray(0)
            return decodeWupResponse(raw)
                ?: throw IOException("WUP $funcName 响应解码失败（${raw.size} 字节）")
        }
    }
}
