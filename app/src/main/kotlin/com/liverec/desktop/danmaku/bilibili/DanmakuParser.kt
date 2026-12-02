package com.liverec.desktop.danmaku.bilibili

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.EmoteSpec
import org.json.JSONArray
import org.json.JSONObject

internal sealed interface Parsed {
    class Item(val value: DanmakuItem) : Parsed
    class Unsupported(val cmd: String) : Parsed
    object Ignored : Parsed
}

/**
 * 把普通包正文 JSON 解析成 [DanmakuItem]。
 */
internal object DanmakuParser {

    fun parse(json: String, atMillis: Long): Parsed {
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return Parsed.Ignored
        val cmd = obj.optString("cmd", "")

        if (isProtobufPayload(obj)) return Parsed.Unsupported(cmd)

        val item = when {
            cmd.startsWith("DANMU_MSG") -> parseDanmu(obj, atMillis)
            cmd.startsWith("SUPER_CHAT_MESSAGE") -> parseSuperChat(obj, atMillis)
            cmd.startsWith("SEND_GIFT") -> parseGift(obj, atMillis)
            cmd.startsWith("GUARD_BUY") -> parseGuard(obj, atMillis)
            else -> null
        }
        return if (item == null) Parsed.Ignored else Parsed.Item(item)
    }

    private fun isProtobufPayload(obj: JSONObject): Boolean =
        obj.optJSONObject("data")?.optString("pb", "")?.isNotEmpty() == true

    private fun parseDanmu(obj: JSONObject, atMillis: Long): DanmakuItem? {
        val info = obj.optJSONArray("info") ?: return null
        val text = info.optString(1, "")
        if (text.isEmpty()) return null

        val legacy = info.optJSONArray(2)
        var uid = legacy?.optLong(0, 0L) ?: 0L
        var user = legacy?.optString(1, "") ?: ""

        var medalName: String? = null
        var medalLevel = 0

        val authoritative = info.optJSONArray(0)?.optJSONObject(15)?.optJSONObject("user")
        if (authoritative != null) {
            uid = authoritative.optLong("uid", uid)
            user = authoritative.optJSONObject("base")?.optString("name", user) ?: user

            val medal = authoritative.optJSONObject("medal")
            if (medal != null) {
                medalName = medal.optString("name", "").takeIf { it.isNotEmpty() }
                medalLevel = medal.optInt("level", 0)
            }
        }

        if (medalName == null) {
            val medal = info.optJSONArray(3)?.takeIf { it.length() > 0 }
            if (medal != null) {
                medalName = medal.optString(1, "").takeIf { it.isNotEmpty() }
                medalLevel = medal.optInt(0, 0)
            }
        }

        return DanmakuItem(
            atMillis = atMillis,
            text = text,
            user = user,
            uid = uid,
            kind = DanmakuKind.CHAT,
            medalName = medalName,
            medalLevel = medalLevel,
            emotes = parseEmotes(info, text),
        )
    }

    private fun parseEmotes(info: JSONArray, text: String): Map<String, EmoteSpec> {
        val raw = info.optJSONArray(0)?.optJSONObject(15)?.optString("extra", "").orEmpty()
        val extra = if (raw.isEmpty()) null else runCatching { JSONObject(raw) }.getOrNull()

        val inline = parseInlineEmotes(extra)
        if (inline.isNotEmpty()) return inline
        return parseBigEmote(info, extra, text)
    }

    private fun parseInlineEmotes(extra: JSONObject?): Map<String, EmoteSpec> {
        val emots = extra?.optJSONObject("emots") ?: return emptyMap()
        if (emots.length() == 0) return emptyMap()

        val out = LinkedHashMap<String, EmoteSpec>(emots.length())
        val keys = emots.keys()
        while (keys.hasNext()) {
            val token = keys.next()
            val entry = emots.optJSONObject(token) ?: continue
            val url = normalizeEmoteUrl(entry.optString("url", ""))
            if (url.isEmpty()) continue
            out[token] = EmoteSpec(url = url, descript = entry.optString("descript", ""))
        }
        return out
    }

    private fun parseBigEmote(info: JSONArray, extra: JSONObject?, text: String): Map<String, EmoteSpec> {
        val isBigEmote = when {
            extra != null && extra.has("dm_type") -> extra.optInt("dm_type", 0) == DM_TYPE_BIG_EMOTE
            else -> info.optJSONArray(0)?.optInt(12, 0) == DM_TYPE_BIG_EMOTE
        }
        if (!isBigEmote) return emptyMap()
        val emote = info.optJSONArray(0)?.optJSONObject(13) ?: return emptyMap()
        val url = normalizeEmoteUrl(emote.optString("url", ""))
        if (url.isEmpty()) return emptyMap()
        return mapOf(text to EmoteSpec(url = url, descript = text))
    }

    internal fun normalizeEmoteUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            else -> ""
        }
    }

    private fun parseSuperChat(obj: JSONObject, atMillis: Long): DanmakuItem? {
        val d = obj.optJSONObject("data") ?: return null
        val text = d.optString("message", "")
        if (text.isEmpty()) return null
        return DanmakuItem(
            atMillis = atMillis,
            text = text,
            user = d.optJSONObject("user_info")?.optString("uname", "") ?: "",
            uid = d.optLong("uid", 0L),
            kind = DanmakuKind.SUPER_CHAT,
            price = d.optInt("price", 0),
            holdMillis = d.optLong("time", 0L) * 1000L,
        )
    }

    private fun parseGift(obj: JSONObject, atMillis: Long): DanmakuItem? {
        val d = obj.optJSONObject("data") ?: return null
        val name = d.optString("giftName", "").takeIf { it.isNotEmpty() } ?: return null
        val num = d.optInt("num", 1).coerceAtLeast(1)
        val coinType = d.optString("coin_type", "gold")
        val rawPrice = if (coinType.equals("silver", ignoreCase = true)) 0 else d.optInt("price", 0) * num
        val priceRmb = rawPrice / 1000 // 1000 金瓜子 = 1 元
        return DanmakuItem(
            atMillis = atMillis,
            text = if (num > 1) "$name ×$num" else name,
            user = d.optString("uname", ""),
            uid = d.optLong("uid", 0L),
            kind = DanmakuKind.GIFT,
            price = priceRmb,
        )
    }

    private fun parseGuard(obj: JSONObject, atMillis: Long): DanmakuItem? {
        val d = obj.optJSONObject("data") ?: return null
        val name = d.optString("gift_name", "").takeIf { it.isNotEmpty() } ?: return null
        return DanmakuItem(
            atMillis = atMillis,
            text = name,
            user = d.optString("username", ""),
            uid = d.optLong("uid", 0L),
            kind = DanmakuKind.MEMBER,
            medalLevel = d.optInt("guard_level", 0),
            price = d.optInt("price", 0) / 1000,
        )
    }

    private const val DM_TYPE_BIG_EMOTE = 1
}
