package com.liverec.desktop.danmaku.bilibili

import java.net.URLEncoder
import java.security.MessageDigest

/**
 * B站 Wbi 签名。纯计算，不需要 JS 引擎。
 */
internal object Wbi {

    private val MIXIN_KEY_ENC_TAB = intArrayOf(
        46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35, 27, 43, 5, 49,
        33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13, 37, 48, 7, 16, 24, 55, 40,
        61, 26, 17, 0, 1, 60, 51, 30, 4, 22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11,
        36, 20, 34, 44, 52,
    )

    fun mixinKey(imgKey: String, subKey: String): String {
        val raw = imgKey + subKey
        if (raw.length < 64) return ""
        return buildString(32) {
            for (i in 0 until 32) append(raw[MIXIN_KEY_ENC_TAB[i]])
        }
    }

    fun signedQuery(
        params: Map<String, String>,
        imgKey: String,
        subKey: String,
        wts: Long,
    ): String {
        val mixin = mixinKey(imgKey, subKey)
        require(mixin.isNotEmpty()) { "Wbi 密钥长度不合法：imgKey=${imgKey.length} subKey=${subKey.length}" }

        val sorted = (params + ("wts" to wts.toString())).toSortedMap()
        val query = sorted.entries.joinToString("&") { (k, v) ->
            val cleaned = v.filterNot { it in "!'()*" }
            "${encode(k)}=${encode(cleaned)}"
        }
        return "$query&w_rid=${md5(query + mixin)}"
    }

    private fun encode(s: String): String =
        URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5")
            .digest(s.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
