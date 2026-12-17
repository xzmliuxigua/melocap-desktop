package com.liverec.desktop.danmaku.douyin

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPInputStream

internal class DouyinHeader(val key: String, val value: String)

internal class DouyinMessage(val method: String, val payload: ByteArray)

internal class DouyinChat(
    val uid: Long,
    val nick: String,
    val content: String,
    val faceUrl: String? = null,
)

internal class DouyinFrame(
    val headers: List<DouyinHeader>,
    val heartbeatDurationSeconds: Long?,
    val needAck: Boolean,
    val internalExt: String?,
    val messages: List<DouyinMessage>,
    val logId: Long = 0L,
)

/**
 * 抖音弹幕报文层：拆帧、解压、解码、拼上行帧。
 */
internal object DouyinProtocol {

    const val WS_HOST = "wss://webcast3-ws-web-lf.douyin.com/webcast/im/push/v2/"
    const val HEARTBEAT_INTERVAL_MILLIS = 15_000L
    val HEARTBEAT_PAYLOAD: ByteArray get() = pbStr(7, "hb")
    const val CMD_CHAT = "WebcastChatMessage"

    fun danmakuWsUrl(roomId: String, userUniqueId: String, signature: String): String =
        WS_HOST +
            "?app_name=douyin_web&version_code=180800&webcast_sdk_version=1.0.14-beta.0" +
            "&compress=gzip&device_platform=web&room_id=$roomId&user_unique_id=$userUniqueId" +
            "&identity=audience&live_id=1&aid=6383&did_rule=3&cursor=&internal_ext=" +
            "&signature=$signature"

    fun parseFrame(bytes: ByteArray): DouyinFrame? {
        val frame = parseMessage(bytes)
        val rawPayload = frame.bytes(8) ?: return null
        val logId = frame.num(2) ?: 0L

        val headers = frame.all(5)
            .mapNotNull { (it as? PbField.Bytes)?.value }
            .mapNotNull { parseHeader(it) }

        val inner = gunzipIfNeeded(rawPayload) ?: return null
        val response = parseMessage(inner)

        val messages = response.all(1)
            .mapNotNull { (it as? PbField.Bytes)?.value }
            .mapNotNull { parseMessage0(it) }

        return DouyinFrame(
            headers = headers,
            heartbeatDurationSeconds = response.num(8),
            needAck = response.num(9) == 1L,
            internalExt = response.str(5),
            messages = messages,
            logId = logId,
        )
    }

    fun ackFrame(internalExt: String, logId: Long = 0L): ByteArray {
        val header = if (logId > 0L) pbVarint(2, logId) else ByteArray(0)
        return header + pbStr(7, "ack") + pbStr(8, internalExt)
    }

    fun toItems(frame: DouyinFrame, atMillis: Long): List<DanmakuItem> = frame.messages
        .filter { it.method == CMD_CHAT }
        .mapNotNull { parseChat(it.payload) }
        .map { chat ->
            DanmakuItem(
                atMillis = atMillis,
                text = chat.content,
                user = chat.nick,
                uid = chat.uid,
                kind = DanmakuKind.CHAT,
                userFaceUrl = chat.faceUrl,
            )
        }

    fun parseChat(payload: ByteArray): DouyinChat? {
        val cm = parseMessage(payload)
        val content = cm.str(3) ?: return null

        val user = cm.bytes(2)?.let(::parseMessage)
        val uid = user?.num(1) ?: 0L
        val nick = user?.str(3).orEmpty()
        // User field 9: avatarThumb (Image) -> field 1: repeated string urlList
        val faceUrl = user?.bytes(9)?.let(::parseMessage)?.str(1)
            ?.let(com.liverec.desktop.danmaku.EmoteImages::normalizeChatAvatarUrl)

        return DouyinChat(uid = uid, nick = nick, content = content, faceUrl = faceUrl)
    }

    fun gunzipIfNeeded(payload: ByteArray): ByteArray? {
        if (payload.size < 2 ||
            payload[0] != 0x1F.toByte() ||
            payload[1] != 0x8B.toByte()
        ) {
            return payload
        }

        return try {
            GZIPInputStream(ByteArrayInputStream(payload)).use { input ->
                val out = ByteArrayOutputStream(64 * 1024)
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_INFLATED_BYTES) return null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } catch (e: IOException) {
            null
        }
    }

    private fun parseHeader(bytes: ByteArray): DouyinHeader? {
        val h = parseMessage(bytes)
        val key = h.str(1)?.takeIf { it.isNotEmpty() } ?: return null
        return DouyinHeader(key, h.str(2).orEmpty())
    }

    private fun parseMessage0(bytes: ByteArray): DouyinMessage? {
        val m = parseMessage(bytes)
        val method = m.str(1)?.takeIf { it.isNotEmpty() } ?: return null
        val payload = m.bytes(2) ?: return null
        return DouyinMessage(method, payload)
    }

    private const val MAX_INFLATED_BYTES = 8 * 1024 * 1024
}
