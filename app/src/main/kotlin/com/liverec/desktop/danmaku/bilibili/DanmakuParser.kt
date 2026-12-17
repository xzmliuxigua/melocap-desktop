package com.liverec.desktop.danmaku.bilibili

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.EmoteSpec
import com.liverec.desktop.danmaku.GiftMeta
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

    fun parse(
        json: String,
        atMillis: Long,
        giftIconResolver: ((Int) -> String?)? = null,
        giftTracker: BilibiliGiftTracker? = null,
    ): Parsed {
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return Parsed.Ignored
        val cmd = obj.optString("cmd", "")

        if (isProtobufPayload(obj)) return Parsed.Unsupported(cmd)

        val item = when {
            cmd.startsWith("DANMU_MSG") -> parseDanmu(obj, atMillis)
            cmd.startsWith("SUPER_CHAT_MESSAGE") -> parseSuperChat(obj, atMillis)
            cmd.startsWith("SEND_GIFT") -> parseGift(obj, atMillis, giftIconResolver, giftTracker)
            cmd.startsWith("COMBO_SEND") -> parseComboGift(obj, atMillis, giftIconResolver, giftTracker)
            cmd.startsWith("GUARD_BUY") -> parseGuard(obj, atMillis, giftIconResolver, giftTracker, isToast = false)
            cmd.startsWith("USER_TOAST_MSG") -> parseGuard(obj, atMillis, giftIconResolver, giftTracker, isToast = true)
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
        var faceUrl: String? = null

        val authoritative = info.optJSONArray(0)?.optJSONObject(15)?.optJSONObject("user")
        if (authoritative != null) {
            uid = authoritative.optLong("uid", uid)
            val base = authoritative.optJSONObject("base")
            user = base?.optString("name", user) ?: user
            faceUrl = normalizeBilibiliGiftIconUrl(base?.optString("face", "").orEmpty())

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
            userFaceUrl = faceUrl,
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
        val userInfo = d.optJSONObject("user_info")
        val faceUrl = userInfo
            ?.takeUnless { it.isNull("face") }
            ?.optString("face", "")
            ?.let(::normalizeBilibiliGiftIconUrl)
        return DanmakuItem(
            atMillis = atMillis,
            text = text,
            user = userInfo?.optString("uname", "") ?: "",
            uid = d.optLong("uid", 0L),
            kind = DanmakuKind.SUPER_CHAT,
            price = d.optInt("price", 0),
            holdMillis = d.optLong("time", 0L) * 1000L,
            userFaceUrl = faceUrl,
        )
    }

    private fun parseGift(
        obj: JSONObject,
        atMillis: Long,
        iconResolver: ((Int) -> String?)?,
        tracker: BilibiliGiftTracker?,
    ): DanmakuItem? {
        val d = obj.optJSONObject("data") ?: return null
        val name = nonBlank(d, "giftName") ?: return null
        val giftId = d.optInt("giftId", d.optInt("gift_id", 0))
        val num = count(d, "num")
        val coinType = nonBlank(d, "coin_type") ?: "gold"
        val totalCoin = coin(d, "total_coin").takeIf { it > 0 }
            ?: (coin(d, "price").toLong() * num).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val comboId = nonBlank(d, "batch_combo_id")
        val blind = d.optJSONObject("blind_gift")
        val blindBoxName = blind?.let { nonBlank(it, "original_gift_name") }
        val meta = GiftMeta(
            sourcePlatform = "bilibili",
            giftId = giftId,
            giftName = name,
            count = num,
            coinType = coinType,
            totalCoin = totalCoin,
            comboId = comboId,
            iconUrl = giftIcon(d, giftId, iconResolver),
            blindBoxName = blindBoxName,
            blindBoxPriceCoin = blind?.let { coin(it, "original_gift_price") } ?: 0,
        )
        val faceUrl = extractSenderFace(d)
        tracker?.recordSendGift(comboId, num, totalCoin)
        return DanmakuItem(
            atMillis = atMillis,
            text = giftText(name, num) + (blindBoxName?.let { "（$it）" } ?: ""),
            user = d.optString("uname", ""),
            uid = d.optLong("uid", 0L),
            kind = DanmakuKind.GIFT,
            price = paidPrice(meta),
            gift = meta,
            userFaceUrl = faceUrl,
        )
    }

    private fun parseComboGift(
        obj: JSONObject,
        atMillis: Long,
        iconResolver: ((Int) -> String?)?,
        tracker: BilibiliGiftTracker?,
    ): DanmakuItem? {
        val d = obj.optJSONObject("data") ?: return null
        val name = nonBlank(d, "gift_name") ?: nonBlank(d, "giftName") ?: return null
        val giftId = d.optInt("gift_id", d.optInt("giftId", 0))
        val comboNum = count(d, "combo_num")
        val comboTotalCoin = coin(d, "combo_total_coin")
        val comboId = nonBlank(d, "batch_combo_id")
        val coinType = nonBlank(d, "coin_type") ?: if (comboTotalCoin > 0) "gold" else ""
        val delta = if (tracker == null) {
            BilibiliGiftTracker.ComboDelta(comboNum, comboTotalCoin)
        } else {
            tracker.acceptComboSend(comboId, comboNum, comboTotalCoin) ?: return null
        }
        val meta = GiftMeta(
            sourcePlatform = "bilibili",
            giftId = giftId,
            giftName = name,
            count = delta.deltaCount,
            coinType = coinType,
            totalCoin = delta.deltaCoin,
            comboId = comboId,
            iconUrl = giftIcon(d, giftId, iconResolver),
        )
        return DanmakuItem(
            atMillis = atMillis,
            text = giftText(name, delta.deltaCount),
            user = d.optString("uname", ""),
            uid = d.optLong("uid", 0L),
            kind = DanmakuKind.GIFT,
            price = paidPrice(meta),
            gift = meta,
            userFaceUrl = extractSenderFace(d),
        )
    }

    private fun parseGuard(
        obj: JSONObject,
        atMillis: Long,
        iconResolver: ((Int) -> String?)?,
        tracker: BilibiliGiftTracker?,
        isToast: Boolean,
    ): DanmakuItem? {
        val d = obj.optJSONObject("data") ?: return null
        val guardLevel = d.optInt("guard_level", 0).coerceAtLeast(0)
        val name = nonBlank(d, if (isToast) "role_name" else "gift_name") ?: when (guardLevel) {
            1 -> "总督"
            2 -> "提督"
            3 -> "舰长"
            else -> return null
        }
        val uid = d.optLong("uid", 0L)
        val giftId = d.optInt("gift_id", 0)
        val num = count(d, "num")
        val unit = if (isToast) nonBlank(d, "unit").orEmpty() else ""
        val meta = GiftMeta(
            sourcePlatform = "bilibili",
            giftId = giftId,
            giftName = name,
            count = num,
            coinType = "gold",
            totalCoin = coin(d, "price"), // 上舰 price 本身就是总金瓜子，不再乘 num。
            guardLevel = guardLevel,
            iconUrl = iconResolver?.invoke(giftId)?.let(::normalizeBilibiliGiftIconUrl),
        )
        if (tracker?.acceptGuard(uid, guardLevel) == false) return null
        return DanmakuItem(
            atMillis = atMillis,
            text = giftText(name, num, unit),
            user = d.optString("username", ""),
            uid = uid,
            kind = DanmakuKind.MEMBER,
            medalLevel = guardLevel,
            price = paidPrice(meta),
            gift = meta,
            userFaceUrl = extractSenderFace(d),
        )
    }

    private fun extractSenderFace(d: JSONObject): String? {
        val raw = nonBlank(d, "face")
            ?: d.optJSONObject("sender_uinfo")?.optJSONObject("base")?.let { nonBlank(it, "face") }
            ?: d.optJSONObject("user_info")?.let { nonBlank(it, "face") }
            ?: return null
        return normalizeBilibiliGiftIconUrl(raw)
    }

    private fun giftIcon(d: JSONObject, giftId: Int, resolver: ((Int) -> String?)?): String? =
        normalizeBilibiliGiftIconUrl(d.optJSONObject("gift_info")?.optString("img_basic", "").orEmpty())
            ?: resolver?.invoke(giftId)?.let(::normalizeBilibiliGiftIconUrl)

    private fun paidPrice(meta: GiftMeta): Int =
        if (meta.coinType.equals("silver", ignoreCase = true)) 0 else meta.totalCoin / 1000

    private fun giftText(name: String, num: Int, unit: String = ""): String =
        if (num > 1) "$name ×$num$unit" else name

    private fun nonBlank(obj: JSONObject, key: String): String? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return obj.optString(key, "").trim().takeIf { it.isNotEmpty() }
    }

    private fun coin(obj: JSONObject, key: String): Int =
        obj.optLong(key, 0L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

    private fun count(obj: JSONObject, key: String): Int =
        obj.optLong(key, 1L).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()

    private const val DM_TYPE_BIG_EMOTE = 1
}
