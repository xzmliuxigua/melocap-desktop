package com.liverec.desktop.danmaku.kuaishou

import com.liverec.desktop.danmaku.DanmakuKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

/**
 * 快手直播弹幕协议层报文编解码与业务映射测试。
 */
class KuaishouProtocolTest {

    // ───────────────────────── 信封拆解与压缩 ─────────────────────────

    @Test
    fun `SocketMessage 无压缩信封拆解`() {
        val payload = "hello kuaishou".toByteArray(Charsets.UTF_8)
        val envelope = KuaishouProtocol.wrapSocketMessage(
            payloadType = KuaishouProtocol.PAYLOAD_SC_ENTER_ROOM_ACK,
            payload = payload,
            compressionType = KuaishouProtocol.COMPRESSION_NONE,
        )

        val parsed = KuaishouProtocol.decodeSocketMessage(envelope)
        assertNotNull(parsed)
        assertEquals(KuaishouProtocol.PAYLOAD_SC_ENTER_ROOM_ACK, parsed!!.payloadType)
        assertEquals("hello kuaishou", String(parsed.payload, Charsets.UTF_8))
    }

    @Test
    fun `SocketMessage GZIP 压缩帧成功解压`() {
        val originalText = "这是一段很长很长需要被快手 GZIP 压缩的弹幕数据，用来测试 GZIPInputStream 解压"
        val originalBytes = originalText.toByteArray(Charsets.UTF_8)
        val gzipBytes = gzip(originalBytes)

        val envelope = KuaishouProtocol.wrapSocketMessage(
            payloadType = KuaishouProtocol.PAYLOAD_SC_FEED_PUSH,
            payload = gzipBytes,
            compressionType = KuaishouProtocol.COMPRESSION_GZIP,
        )

        val parsed = KuaishouProtocol.decodeSocketMessage(envelope)
        assertNotNull(parsed)
        assertEquals(KuaishouProtocol.PAYLOAD_SC_FEED_PUSH, parsed!!.payloadType)
        assertEquals(originalText, String(parsed.payload, Charsets.UTF_8))
    }

    @Test
    fun `未标记 GZIP 但首两字节为魔数时自动解压`() {
        val originalText = "带 GZIP 魔数但未打标签的报文"
        val gzipBytes = gzip(originalText.toByteArray(Charsets.UTF_8))

        // compressionType 设为 NONE，依靠魔数 0x1f 0x8b 自动嗅探
        val envelope = KuaishouProtocol.wrapSocketMessage(
            payloadType = KuaishouProtocol.PAYLOAD_SC_FEED_PUSH,
            payload = gzipBytes,
            compressionType = KuaishouProtocol.COMPRESSION_NONE,
        )

        val parsed = KuaishouProtocol.decodeSocketMessage(envelope)
        assertNotNull(parsed)
        assertEquals(originalText, String(parsed!!.payload, Charsets.UTF_8))
    }

    @Test
    fun `AES 压缩帧安全跳过返回 null 不抛异常`() {
        val envelope = KuaishouProtocol.wrapSocketMessage(
            payloadType = KuaishouProtocol.PAYLOAD_SC_FEED_PUSH,
            payload = byteArrayOf(1, 2, 3, 4),
            compressionType = KuaishouProtocol.COMPRESSION_AES,
        )

        val parsed = KuaishouProtocol.decodeSocketMessage(envelope)
        assertNull("AES 帧应当安全跳过", parsed)
    }

    @Test
    fun `损坏的 GZIP 字节优雅降级不抛异常`() {
        // 只有魔数但内容损坏
        val badGzip = byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0x00, 0x99.toByte())
        val envelope = KuaishouProtocol.wrapSocketMessage(
            payloadType = KuaishouProtocol.PAYLOAD_SC_FEED_PUSH,
            payload = badGzip,
            compressionType = KuaishouProtocol.COMPRESSION_GZIP,
        )

        // 调用必须不抛出异常
        val parsed = KuaishouProtocol.decodeSocketMessage(envelope)
        assertNotNull(parsed)
    }

    // ───────────────────────── 上行报文与心跳 ─────────────────────────

    @Test
    fun `进房报文打包与字段完整性`() {
        val token = "live_token_abc"
        val liveStreamId = "stream_999"
        val pageId = "page_123456"

        val envelopeBytes = KuaishouProtocol.buildEnterRoomMessage(
            token = token,
            liveStreamId = liveStreamId,
            pageId = pageId,
            reconnectCount = 2,
        )

        val parsed = KuaishouProtocol.decodeSocketMessage(envelopeBytes)
        assertNotNull(parsed)
        assertEquals(KuaishouProtocol.PAYLOAD_CS_ENTER_ROOM, parsed!!.payloadType)

        val enterRoom = parseMessage(parsed.payload)
        assertEquals(token, enterRoom.str(1))
        assertEquals(liveStreamId, enterRoom.str(2))
        assertEquals(2L, enterRoom.num(3))
        assertEquals(pageId, enterRoom.str(7))
    }

    @Test
    fun `客户端自造 pageId 格式验证`() {
        val pageId = KuaishouProtocol.generatePageId()
        val regex = Regex("^[0-9a-f]{16}_[0-9]+$")
        assertTrue("pageId $pageId 应符合 hex16_timestamp 格式", regex.matches(pageId))
    }

    @Test
    fun `心跳报文打包验证`() {
        val heartbeatBytes = KuaishouProtocol.buildHeartbeatMessage()
        val parsed = KuaishouProtocol.decodeSocketMessage(heartbeatBytes)
        assertNotNull(parsed)
        assertEquals(KuaishouProtocol.PAYLOAD_CS_HEARTBEAT, parsed!!.payloadType)
    }

    @Test
    fun `进房应答心跳周期解析`() {
        // field 3: heartbeatIntervalMs = 15000L
        val ackPayload = pbVarint(3, 15000L)
        assertEquals(15000L, KuaishouProtocol.parseEnterRoomAck(ackPayload))

        // 缺省时回退到默认 20000L
        assertEquals(
            KuaishouProtocol.DEFAULT_HEARTBEAT_INTERVAL_MS,
            KuaishouProtocol.parseEnterRoomAck(ByteArray(0)),
        )
    }

    // ───────────────────────── Feed 推送与弹幕/礼物 ─────────────────────────

    @Test
    fun `解析聊天弹幕 WebCommentFeed`() {
        val tracker = KuaishouGiftTracker()

        // SimpleUserInfo: 1=principalId, 2=userName
        val userInfo = pbStr(1, "12345678") + pbStr(2, "快手大侠")
        // WebCommentFeed: 2=user, 3=content, 9=time
        val commentFeed = pbBytes(2, userInfo) + pbStr(3, "老铁双击666！") + pbVarint(9, 1700000000L)

        // SCWebFeedPush: field 5 = repeated commentFeeds
        val feedPush = pbBytes(5, commentFeed)

        val items = KuaishouProtocol.parseFeedPush(
            KuaishouProtocol.PAYLOAD_SC_FEED_PUSH,
            feedPush,
            atMillis = 12500L,
            tracker,
        )

        assertEquals(1, items.size)
        val item = items[0]
        assertEquals(DanmakuKind.CHAT, item.kind)
        assertEquals("老铁双击666！", item.text)
        assertEquals("快手大侠", item.user)
        assertEquals(12345678L, item.uid)
        assertEquals(12500L, item.atMillis)
    }

    @Test
    fun `礼物连击差值计算 —— 累计值不重复计入`() {
        val tracker = KuaishouGiftTracker()
        val userInfo = pbStr(1, "88888") + pbStr(2, "土豪大哥")

        // 第一次推送：comboCount = 1
        val gift1 = pbBytes(2, userInfo) +
            pbVarint(4, 2001L) + // giftId
            pbStr(6, "merge_batch_1") + // mergeKey
            pbVarint(8, 1L) // comboCount
        val items1 = KuaishouProtocol.parseFeedPush(
            KuaishouProtocol.PAYLOAD_SC_FEED_PUSH,
            pbBytes(9, gift1),
            atMillis = 1000L,
            tracker,
        )
        assertEquals(1, items1.size)
        assertEquals("礼物 #2001 ×1", items1[0].text)

        // 第二次推送：同一 mergeKey 连击到 10，增量应为 9
        val gift2 = pbBytes(2, userInfo) +
            pbVarint(4, 2001L) +
            pbStr(6, "merge_batch_1") +
            pbVarint(8, 10L)
        val items2 = KuaishouProtocol.parseFeedPush(
            KuaishouProtocol.PAYLOAD_SC_FEED_PUSH,
            pbBytes(9, gift2),
            atMillis = 2000L,
            tracker,
        )
        assertEquals(1, items2.size)
        assertEquals("礼物 #2001 ×9", items2[0].text)

        // 第三次推送：重复包（comboCount 依然是 10），增量应为 0 被丢弃
        val items3 = KuaishouProtocol.parseFeedPush(
            KuaishouProtocol.PAYLOAD_SC_FEED_PUSH,
            pbBytes(9, gift2),
            atMillis = 3000L,
            tracker,
        )
        assertTrue("重复的连击帧应被过滤", items3.isEmpty())
    }

    @Test
    fun `点赞事件被过滤不生成弹幕`() {
        val tracker = KuaishouGiftTracker()
        // field 8: likeFeeds
        val likeFeed = pbStr(1, "like_id") + pbVarint(3, 100L)
        val feedPush = pbBytes(8, likeFeed)

        val items = KuaishouProtocol.parseFeedPush(
            KuaishouProtocol.PAYLOAD_SC_FEED_PUSH,
            feedPush,
            atMillis = 5000L,
            tracker,
        )
        assertTrue("点赞不应进入录制弹幕", items.isEmpty())
    }

    @Test
    fun `防御分支 SC_WEB_COMMENT_FEED 解析验证`() {
        val tracker = KuaishouGiftTracker()
        val userInfo = pbStr(1, "ks_user") + pbStr(2, "散人观众")
        val commentMsg = pbBytes(2, userInfo) + pbStr(3, "防御分支单条弹幕")

        val items = KuaishouProtocol.parseFeedPush(
            KuaishouProtocol.PAYLOAD_SC_WEB_COMMENT_FEED,
            commentMsg,
            atMillis = 8000L,
            tracker,
        )

        assertEquals(1, items.size)
        assertEquals("防御分支单条弹幕", items[0].text)
        assertEquals("散人观众", items[0].user)
    }

    private fun gzip(data: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(data) }
        return bos.toByteArray()
    }
}
