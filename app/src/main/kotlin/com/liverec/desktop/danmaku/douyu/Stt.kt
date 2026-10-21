package com.liverec.desktop.danmaku.douyu

/**
 * STT：斗鱼弹幕正文的序列化格式。
 */
internal object Stt {

    private const val KV = "@="
    private const val ESC_SLASH = "@S"
    private const val ESC_AT = "@A"

    fun encode(vararg fields: Pair<String, String>): String {
        val sb = StringBuilder()
        for ((key, value) in fields) {
            sb.append(escape(key)).append(KV).append(escape(value)).append('/')
        }
        return sb.toString()
    }

    fun decode(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (part in text.split('/')) {
            val sep = part.indexOf(KV)
            if (sep <= 0) continue
            out[unescape(part.substring(0, sep))] = unescape(part.substring(sep + KV.length))
        }
        return out
    }

    private fun escape(text: String): String =
        text.replace("@", ESC_AT).replace("/", ESC_SLASH)

    private fun unescape(text: String): String =
        text.replace(ESC_SLASH, "/").replace(ESC_AT, "@")
}
