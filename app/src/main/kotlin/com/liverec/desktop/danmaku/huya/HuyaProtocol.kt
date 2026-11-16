package com.liverec.desktop.danmaku.huya

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind

internal class HuyaPush(val uri: Int, val payload: ByteArray)

internal class HuyaFrame(val cmd: Int, val pushes: List<HuyaPush>)

internal class HuyaChat(val uid: Long, val nick: String, val content: String)

/**
 * 虎牙弹幕的报文层：信封拆解 + 弹幕解码 + 两个上行包（注册、心跳）。
 */
internal object HuyaProtocol {

    const val WS_URL = "wss://cdnws.api.huya.com"

    const val CMD_PUSH = 7
    const val CMD_PUSH_V2 = 22
    const val CMD_REGISTER = 16
    const val CMD_REGISTER_ACK = 17
    const val CMD_HEARTBEAT = 20
    const val CMD_HEARTBEAT_ACK = 21

    const val URI_CHAT = 1400

    const val HEARTBEAT_INTERVAL_MILLIS = 30_000L

    fun heartbeatPacket(): ByteArray = TarsWriter().apply {
        writeInt(0, CMD_HEARTBEAT.toLong())
        writeBytes(1, ByteArray(0))
        writeInt(2, 0)
        writeString(3, "")
        writeInt(4, 0)
    }.toByteArray()

    fun registerPacket(presenterUid: String): ByteArray {
        val groups = TarsWriter().apply {
            writeHead(0, TarsType.LIST)
            writeInt(0, 2)
            writeString(0, "live:$presenterUid")
            writeString(0, "chat:$presenterUid")
            writeString(1, "")
        }.toByteArray()

        return TarsWriter().apply {
            writeInt(0, CMD_REGISTER.toLong())
            writeBytes(1, groups)
        }.toByteArray()
    }

    fun parseFrame(bytes: ByteArray): HuyaFrame? {
        val r = TarsReader(bytes)
        val cmdHead = r.head() ?: return null
        val cmd = r.readInt(cmdHead.type)?.toInt() ?: return null

        val tag1 = r.head() ?: return null
        if (tag1.type != TarsType.SIMPLE_LIST) return null
        val inner = r.readSimpleList() ?: return null

        val pushes = when (cmd) {
            CMD_PUSH -> parsePush(inner)
            CMD_PUSH_V2 -> parsePushV2(inner)
            else -> emptyList()
        }
        return HuyaFrame(cmd, pushes)
    }

    private fun parsePush(inner: ByteArray): List<HuyaPush> {
        val r = TarsReader(inner)
        val typeHead = r.head() ?: return emptyList()
        r.readInt(typeHead.type) ?: return emptyList()
        val uriHead = r.head() ?: return emptyList()
        val uri = r.readInt(uriHead.type)?.toInt() ?: return emptyList()
        r.head() ?: return emptyList()
        val payload = r.readSimpleList() ?: return emptyList()
        return listOf(HuyaPush(uri, payload))
    }

    private fun parsePushV2(inner: ByteArray): List<HuyaPush> {
        val r = TarsReader(inner)
        val groupHead = r.head() ?: return emptyList()
        r.readString(groupHead.type) ?: return emptyList()
        val listHead = r.head() ?: return emptyList()
        if (listHead.type != TarsType.LIST) return emptyList()

        val count = r.readCount() ?: return emptyList()
        val out = ArrayList<HuyaPush>(minOf(count, 16))
        repeat(count) {
            val structHead = r.head() ?: return out
            if (structHead.type != TarsType.STRUCT_BEGIN) return out

            var uri: Int? = null
            var payload: ByteArray? = null
            while (true) {
                val h = r.head() ?: return out
                if (h.type == TarsType.STRUCT_END) break
                when {
                    h.tag == 0 -> uri = r.readInt(h.type)?.toInt() ?: return out
                    h.tag == 1 && h.type == TarsType.SIMPLE_LIST ->
                        payload = r.readSimpleList() ?: return out
                    else -> if (!r.skip(h.type)) return out
                }
            }
            if (uri != null && payload != null) out += HuyaPush(uri, payload)
        }
        return out
    }

    fun parseChat(payload: ByteArray): HuyaChat? {
        val r = TarsReader(payload)
        var uid = 0L
        var nick = ""
        var content: String? = null

        while (true) {
            val h = r.head() ?: break
            if (h.type == TarsType.STRUCT_END) break
            when {
                h.tag == 0 && h.type == TarsType.STRUCT_BEGIN -> {
                    while (true) {
                        val sh = r.head() ?: return null
                        if (sh.type == TarsType.STRUCT_END) break
                        when {
                            sh.tag == 0 -> uid = r.readInt(sh.type) ?: return null
                            sh.tag == 2 && (sh.type == TarsType.STRING1 || sh.type == TarsType.STRING4) ->
                                nick = r.readString(sh.type) ?: return null
                            else -> if (!r.skip(sh.type)) return null
                        }
                    }
                }
                h.tag == 3 && (h.type == TarsType.STRING1 || h.type == TarsType.STRING4) ->
                    content = r.readString(h.type) ?: return null
                else -> if (!r.skip(h.type)) return null
            }
        }

        val text = content ?: return null
        return HuyaChat(uid = uid, nick = nick, content = text)
    }

    fun toItems(frame: HuyaFrame, atMillis: Long): List<DanmakuItem> = frame.pushes
        .filter { it.uri == URI_CHAT }
        .mapNotNull { parseChat(it.payload) }
        .map { chat ->
            DanmakuItem(
                atMillis = atMillis,
                text = chat.content,
                user = chat.nick,
                uid = chat.uid,
                kind = if (chat.uid < 0L) DanmakuKind.OTHER else DanmakuKind.CHAT,
            )
        }
}
