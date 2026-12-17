package com.liverec.desktop.danmaku.kuaishou

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.ThreadLocalRandom
import java.util.zip.GZIPInputStream

/**
 * 快手直播 WebSocket 报文层。
 *
 * 规范来源于 `spike/ks_descriptor.json`（从前端 bundle 静态提取的 protobuf 契约）：
 * - 外层信封：[SocketMessage]
 * - 进房握手：[CS_ENTER_ROOM] (200) / [SC_ENTER_ROOM_ACK] (300)
 * - 心跳保活：[CS_HEARTBEAT] (1) / [SC_HEARTBEAT_ACK] (101)
 * - 弹幕推送：[SC_FEED_PUSH] (310)
 *
 * 与 [KuaishouPb] 一样是**纯函数/纯逻辑**层，不碰网络连接，可在 JVM 单测中精确验证。
 */
internal object KuaishouProtocol {

    private const val TAG = "KuaishouProto"

    // ───────────────────────── PayloadType 枚举值 ─────────────────────────
    const val PAYLOAD_CS_HEARTBEAT = 1
    const val PAYLOAD_SC_HEARTBEAT_ACK = 101
    const val PAYLOAD_CS_ENTER_ROOM = 200
    const val PAYLOAD_SC_ENTER_ROOM_ACK = 300
    const val PAYLOAD_SC_FEED_PUSH = 310
    const val PAYLOAD_SC_WEB_COMMENT_FEED = 111 // 防御分支

    // ───────────────────────── CompressionType ─────────────────────────
    const val COMPRESSION_UNKNOWN = 0
    const val COMPRESSION_NONE = 1
    const val COMPRESSION_GZIP = 2
    const val COMPRESSION_AES = 3

    /** 默认心跳间隔（毫秒）。若服务端 ACK 没给，照此保活。 */
    const val DEFAULT_HEARTBEAT_INTERVAL_MS = 20_000L

    internal const val MAX_INFLATED_BYTES = 8 * 1024 * 1024

    /**
     * 解包外层信封 `SocketMessage`。
     *
     * @return 拆出的 (payloadType, 解压后的载荷字节)；若载荷为空或无法解包则返回 null。
     */
    fun decodeSocketMessage(bytes: ByteArray): ParsedSocketMessage? {
        val envelope = parseMessage(bytes)
        val payloadType = envelope.num(1)?.toInt() ?: return null
        val compressionType = envelope.num(2)?.toInt() ?: COMPRESSION_NONE
        val rawPayload = envelope.bytes(3) ?: return null

        val payload = when (compressionType) {
            COMPRESSION_GZIP -> gunzip(rawPayload) ?: return null
            COMPRESSION_AES -> {
                AppLog.w(TAG, "收到 AES(3) 压缩帧，跳过解析")
                return null
            }
            else -> {
                // 如果未标记 GZIP，但首 2 字节符合 GZIP 魔数，兼容解压
                if (isGzip(rawPayload)) gunzip(rawPayload) ?: return null else rawPayload
            }
        }

        return ParsedSocketMessage(payloadType, payload)
    }

    /**
     * 解析进房响应 `SCWebEnterRoomAck` (payloadType 300)。
     *
     * field 3: heartbeatIntervalMs (uint64)
     */
    fun parseEnterRoomAck(payload: ByteArray): Long {
        val msg = parseMessage(payload)
        val interval = msg.num(3)
        return if (interval != null && interval > 0) interval else DEFAULT_HEARTBEAT_INTERVAL_MS
    }

    /**
     * 解析弹幕推送 `SCWebFeedPush` (payloadType 310) 或直接的 comment feed。
     *
     * @param atMillis 当前录制视频时间轴偏移毫秒（由调用方依据 positionMillis 计算注入）。
     */
    fun parseFeedPush(
        payloadType: Int,
        payload: ByteArray,
        atMillis: Long,
        giftTracker: KuaishouGiftTracker,
    ): List<DanmakuItem> {
        return when (payloadType) {
            PAYLOAD_SC_FEED_PUSH -> {
                val feedPush = parseMessage(payload)
                val items = mutableListOf<DanmakuItem>()

                // 1. 聊天弹幕：field 5 -> repeated WebCommentFeed
                for (commentMsg in feedPush.allMessages(5)) {
                    val item = parseCommentFeed(commentMsg, atMillis)
                    if (item != null) items += item
                }

                // 2. 礼物推送：field 9 -> repeated WebGiftFeed
                for (giftMsg in feedPush.allMessages(9)) {
                    val item = parseGiftFeed(giftMsg, atMillis, giftTracker)
                    if (item != null) items += item
                }

                // field 8: likeFeeds 为点赞事件，过滤不入录像
                items
            }
            PAYLOAD_SC_WEB_COMMENT_FEED -> {
                // 防御分支：浏览器派发表中包含的单独 comment feed
                val commentMsg = parseMessage(payload)
                parseCommentFeed(commentMsg, atMillis)?.let { listOf(it) } ?: emptyList()
            }
            else -> emptyList()
        }
    }

    private fun parseCommentFeed(msg: PbMessage, atMillis: Long): DanmakuItem? {
        val content = msg.str(3)?.trim() ?: return null
        if (content.isEmpty()) return null

        // field 2: user (SimpleUserInfo) -> 1: principalId, 2: userName, 3: headUrl
        val userMsg = msg.bytes(2)?.let { parseMessage(it) }
        val principalId = userMsg?.str(1) ?: ""
        val userName = userMsg?.str(2) ?: ""
        val faceUrl = userMsg?.str(3)?.let(com.liverec.desktop.danmaku.EmoteImages::normalizeChatAvatarUrl)
        val uid = principalId.toLongOrNull() ?: (principalId.hashCode().toLong() and 0xFFFFFFFFL)

        return DanmakuItem(
            atMillis = atMillis,
            text = content,
            user = userName.ifEmpty { principalId },
            uid = uid,
            kind = DanmakuKind.CHAT,
            userFaceUrl = faceUrl,
        )
    }

    private fun parseGiftFeed(
        msg: PbMessage,
        atMillis: Long,
        giftTracker: KuaishouGiftTracker,
    ): DanmakuItem? {
        val giftId = msg.num(4)?.toInt() ?: return null
        val mergeKey = msg.str(6) ?: ""
        val comboCount = msg.num(8)?.toInt() ?: 1

        val delta = giftTracker.computeDelta(mergeKey, comboCount)
        if (delta <= 0) return null

        val userMsg = msg.bytes(2)?.let { parseMessage(it) }
        val principalId = userMsg?.str(1) ?: ""
        val userName = userMsg?.str(2) ?: ""
        val faceUrl = userMsg?.str(3)?.let(com.liverec.desktop.danmaku.EmoteImages::normalizeChatAvatarUrl)
        val uid = principalId.toLongOrNull() ?: (principalId.hashCode().toLong() and 0xFFFFFFFFL)

        return DanmakuItem(
            atMillis = atMillis,
            text = "礼物 #$giftId ×$delta",
            user = userName.ifEmpty { principalId },
            uid = uid,
            kind = DanmakuKind.GIFT,
            price = DanmakuItem.PRICE_UNKNOWN,
            userFaceUrl = faceUrl,
        )
    }

    // ───────────────────────── 上行报文打包 ─────────────────────────

    /**
     * 构造进房报文 `CSWebEnterRoom` (200) 并封入 `SocketMessage` 信封。
     *
     * CSWebEnterRoom:
     * - field 1: token (string)
     * - field 2: liveStreamId (string)
     * - field 3: reconnectCount (uint32)
     * - field 7: pageId (string)
     */
    fun buildEnterRoomMessage(
        token: String,
        liveStreamId: String,
        pageId: String = generatePageId(),
        reconnectCount: Int = 0,
    ): ByteArray {
        var enterBytes = pbStr(1, token) + pbStr(2, liveStreamId)
        if (reconnectCount > 0) {
            enterBytes += pbVarint(3, reconnectCount.toLong())
        }
        if (pageId.isNotEmpty()) {
            enterBytes += pbStr(7, pageId)
        }
        return wrapSocketMessage(PAYLOAD_CS_ENTER_ROOM, enterBytes)
    }

    /**
     * 构造心跳报文 `CS_HEARTBEAT` (1) 并封入 `SocketMessage` 信封。
     */
    fun buildHeartbeatMessage(): ByteArray {
        return wrapSocketMessage(PAYLOAD_CS_HEARTBEAT, ByteArray(0))
    }

    /**
     * 将业务载荷封装进 `SocketMessage` 信封。
     *
     * - field 1: payloadType (varint)
     * - field 2: compressionType (varint, 默认 NONE=1)
     * - field 3: payload (bytes)
     */
    fun wrapSocketMessage(
        payloadType: Int,
        payload: ByteArray,
        compressionType: Int = COMPRESSION_NONE,
    ): ByteArray {
        return pbVarint(1, payloadType.toLong()) +
            pbVarint(2, compressionType.toLong()) +
            pbBytes(3, payload)
    }

    /**
     * 纯客户端生成 pageId：`${rand16()}_${Date.now()}`，与快手前端 log 模块实现一致。
     */
    fun generatePageId(): String {
        val rand = ThreadLocalRandom.current()
        val hex = StringBuilder(16)
        for (i in 0 until 16) {
            hex.append(Integer.toHexString(rand.nextInt(16)))
        }
        return "${hex}_${System.currentTimeMillis()}"
    }

    // ───────────────────────── 内部工具 ─────────────────────────

    private fun isGzip(bytes: ByteArray): Boolean =
        bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()

    private fun gunzip(bytes: ByteArray): ByteArray? {
        if (!isGzip(bytes)) return bytes
        return try {
            GZIPInputStream(ByteArrayInputStream(bytes)).use { gis ->
                val out = ByteArrayOutputStream(minOf(bytes.size * 4, MAX_INFLATED_BYTES))
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = gis.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_INFLATED_BYTES) {
                        AppLog.w(TAG, "快手弹幕 GZIP 解压超过上限 $MAX_INFLATED_BYTES 字节，丢弃该帧")
                        return null
                    }
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } catch (_: IOException) {
            bytes
        }
    }
}

internal class ParsedSocketMessage(
    val payloadType: Int,
    val payload: ByteArray,
)

/**
 * 礼物连击累加器。
 *
 * 快手服务端的 `comboCount` 是同一组连击（由 `mergeKey` 标识）的累计值。
 * 必须按 `mergeKey` 做差，只计入增量，否则连击到 100 会把之前的每一拍重复计算。
 */
internal class KuaishouGiftTracker(
    private val maxEntries: Int = 1000,
) {
    private val lastComboCounts = LinkedHashMap<String, Int>()

    @Synchronized
    fun computeDelta(mergeKey: String, comboCount: Int): Int {
        val count = if (comboCount <= 0) 1 else comboCount
        val key = mergeKey.ifEmpty { return count }
        val prev = lastComboCounts[key]
        if (prev == null) {
            if (lastComboCounts.size >= maxEntries) {
                val oldest = lastComboCounts.keys.firstOrNull()
                if (oldest != null) lastComboCounts.remove(oldest)
            }
            lastComboCounts[key] = count
            return count
        }
        return if (count > prev) {
            lastComboCounts[key] = count
            count - prev
        } else {
            0
        }
    }
}
