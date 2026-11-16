package com.liverec.desktop.platform.douyin

import com.liverec.desktop.core.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.random.Random

/**
 * 抖音的匿名会话：一个 `ttwid` 加一个 `user_unique_id`。
 *
 * 这两样是弹幕 WSS 连接之前唯一的两个前置数据，而且都不是账号凭据。
 */
internal object DouyinSession {

    /** ttwid 缓存有效期：6 小时 */
    const val TTL_MILLIS: Long = 6 * 60 * 60 * 1000L

    private class Entry(val ttwid: String, val atMillis: Long)

    @Volatile
    private var entry: Entry? = null

    /** 进程身份。第一次用到时才生成，之后恒定。 */
    private val userUniqueId: String by lazy { randomUserUniqueId() }

    /** 「这个进程的匿名观众 id」，19 位数字。 */
    fun userUniqueId(): String = userUniqueId

    /**
     * 观察一次响应的 `Set-Cookie`，有可用的 ttwid 才写入。
     */
    fun observeSetCookie(setCookieHeaders: List<String>, nowMillis: Long): String? {
        val value = pickTtwid(setCookieHeaders) ?: return null
        entry = Entry(value, nowMillis)
        return value
    }

    /**
     * 现在能用的 ttwid。没有、已过期、或时钟回拨一律 null。不抛异常。
     */
    fun ttwid(nowMillis: Long): String? {
        val e = entry ?: return null
        val age = nowMillis - e.atMillis
        if (age < 0 || age >= TTL_MILLIS) {
            entry = null
            return null
        }
        return e.ttwid
    }

    /**
     * 服务端明确说不认这个 ttwid 时调它（握手 `Handshake-Status: 417`）。
     */
    fun invalidate() {
        entry = null
    }

    fun clear() {
        entry = null
    }
}

internal const val MIN_TTWID_LENGTH = 8
internal const val DOUYIN_TTWID_URL = "https://live.douyin.com/"

/**
 * 从一组 `Set-Cookie` 头里挑出 ttwid 的值。找不到返回 null。
 * ⚠️ 值必须原样返回，绝不能 percent-decode。
 */
internal fun pickTtwid(setCookieHeaders: List<String>): String? {
    var found: String? = null
    for (header in setCookieHeaders) {
        for (segment in header.split(';')) {
            val eq = segment.indexOf('=')
            if (eq <= 0) continue
            if (segment.substring(0, eq).trim() != "ttwid") continue

            val value = segment.substring(eq + 1).trim().removeSurrounding("\"")
            if (value.length < MIN_TTWID_LENGTH) continue
            if (value.any { it.isWhitespace() }) continue
            found = value
        }
    }
    return found
}

internal enum class DouyinHandshakeVerdict {
    ACCEPTED,
    SIGNATURE_REJECTED,
    TTWID_REJECTED,
    UNKNOWN,
}

internal fun classifyHandshake(handshakeStatus: String?, handshakeMsg: String?): DouyinHandshakeVerdict {
    when (handshakeStatus?.trim()) {
        "0" -> return DouyinHandshakeVerdict.ACCEPTED
        "415" -> return DouyinHandshakeVerdict.SIGNATURE_REJECTED
        "417" -> return DouyinHandshakeVerdict.TTWID_REJECTED
    }
    val msg = handshakeMsg.orEmpty()
    return when {
        msg.contains("DEVICE_BLOCKED", ignoreCase = true) -> DouyinHandshakeVerdict.SIGNATURE_REJECTED
        msg.contains("cookie", ignoreCase = true) -> DouyinHandshakeVerdict.TTWID_REJECTED
        else -> DouyinHandshakeVerdict.UNKNOWN
    }
}

internal fun randomUserUniqueId(random: Random = Random.Default): String = buildString(19) {
    append('1' + random.nextInt(9))
    repeat(18) { append('0' + random.nextInt(10)) }
}

internal suspend fun douyinFetchTtwid(
    client: OkHttpClient,
    nowMillis: () -> Long = System::currentTimeMillis,
): String? = withContext(Dispatchers.IO) {
    douyinProbeTtwid(client, head = true, nowMillis)
        ?: douyinProbeTtwid(client, head = false, nowMillis)
}

private fun douyinProbeTtwid(
    client: OkHttpClient,
    head: Boolean,
    nowMillis: () -> Long,
): String? = try {
    val builder = Request.Builder().url(DOUYIN_TTWID_URL).header("User-Agent", Http.DESKTOP_UA)
    val request = if (head) builder.head().build() else builder.build()
    client.newCall(request).execute().use { response ->
        if (response.isSuccessful) {
            DouyinSession.observeSetCookie(response.headers("Set-Cookie"), nowMillis())
        } else {
            null
        }
    }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null
}
