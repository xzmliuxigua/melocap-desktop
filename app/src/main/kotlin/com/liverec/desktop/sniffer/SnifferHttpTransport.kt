package com.liverec.desktop.sniffer

import com.liverec.desktop.core.Http
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/** 原始 URL 与鉴权头只在内存中使用，不得出现在诊断输出中。 */
data class SnifferRequestContext(
    val url: String,
    val referer: String? = null,
    val userAgent: String? = null,
    val cookieHeader: String? = null,
) {
    override fun toString(): String = "SnifferRequestContext(<redacted>)"
}

fun CapturedResource.toVideoRequestContext(): SnifferRequestContext =
    SnifferRequestContext(url, referer, userAgent, cookieHeader)

fun CapturedResource.toCompanionAudioRequestContext(): SnifferRequestContext? =
    companionAudioUrl?.takeIf { it.isNotBlank() }?.let { audioUrl ->
        SnifferRequestContext(audioUrl, referer, userAgent, companionAudioCookieHeader)
    }

object SnifferHttpTransport {
    /** 不使用系统代理、共享 CookieJar、缓存或认证器；base 的自定义拦截器必须可信。 */
    fun createDirectClient(base: OkHttpClient = defaultClient()): OkHttpClient = base.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .proxy(Proxy.NO_PROXY)
        .cookieJar(CookieJar.NO_COOKIES)
        .authenticator(Authenticator.NONE)
        .proxyAuthenticator(Authenticator.NONE)
        .cache(null)
        .build()

    private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    /** 网关的初始请求（包括播放列表派生请求）也必须走公网。 */
    internal fun publicOnly(client: OkHttpClient): OkHttpClient =
        if (client.dns is PublicDns) client else client.newBuilder().dns(PublicDns(client.dns)).build()

    /** 调用方负责关闭最终响应；可用 onCallCreated 持有 Call，取消响应头返回后的流式读取。 */
    suspend fun openWithSafeRedirects(
        client: OkHttpClient,
        context: SnifferRequestContext,
        method: String = "GET",
        rangeHeader: String? = null,
        maxRedirects: Int = 8,
        allowLoopbackTarget: Boolean = false,
        onCallCreated: ((Call) -> Unit)? = null,
    ): Response {
        require(method == "GET" || method == "HEAD") { "媒体请求仅支持 GET 和 HEAD" }
        require(maxRedirects >= 0) { "重定向次数不能为负数" }
        val direct = if (!client.followRedirects && !client.followSslRedirects && client.proxy == Proxy.NO_PROXY &&
            client.cookieJar === CookieJar.NO_COOKIES && client.authenticator === Authenticator.NONE &&
            client.proxyAuthenticator === Authenticator.NONE && client.cache == null
        ) client else createDirectClient(client)
        val publicClient by lazy { publicOnly(direct) }

        var url = resolveHttpUrl(context.url)
        var requirePublic = direct.dns is PublicDns
        var cookie = sanitizeHeaderValue(context.cookieHeader)
        var referer = sanitizeHeaderValue(context.referer)
        if (!url.isHttps && !isNonPublicHost(url.host) && referer?.startsWith("https://", ignoreCase = true) == true) {
            referer = null
        }
        val userAgent = sanitizeHeaderValue(context.userAgent) ?: Http.DESKTOP_UA
        val range = sanitizeHeaderValue(rangeHeader)

        for (hop in 0..maxRedirects) {
            currentCoroutineContext().ensureActive()
            if (requirePublic && isNonPublicHost(url.host)) throw IOException("拒绝访问非公网媒体地址")
            val request = Request.Builder().url(url).method(method, null).header("User-Agent", userAgent).apply {
                cookie?.let { header("Cookie", it) }
                referer?.let { header("Referer", it) }
                range?.let { header("Range", it) }
            }.build()
            val call = (if (requirePublic) publicClient else direct).newCall(request)
            try {
                onCallCreated?.invoke(call)
            } catch (e: Exception) {
                call.cancel()
                throw e
            }
            val response = call.awaitResponse()
            val location = response.header("Location")
            if (response.code !in REDIRECT_CODES || location.isNullOrBlank()) return response
            response.close()
            if (hop == maxRedirects) throw IOException("重定向次数过多（超过 $maxRedirects 次）")

            val next = resolveHttpUrl(location, url)
            if (!sameOrigin(url, next)) cookie = null
            if (url.isHttps && !next.isHttps) referer = null
            // 兼容用户直接下载内网资源；一旦进入公网，后续跳转绝不回到内网。
            if (!allowLoopbackTarget && !requirePublic && !isNonPublicHost(url.host)) requirePublic = true
            url = next
        }
        error("重定向处理异常")
    }

    internal fun sameOrigin(first: HttpUrl, second: HttpUrl): Boolean =
        first.scheme == second.scheme && first.host == second.host && first.port == second.port

    internal fun resolveHttpUrl(raw: String, base: HttpUrl? = null): HttpUrl {
        if (raw.any { it.isISOControl() || it == '\\' }) throw IOException("无效的 HTTP/HTTPS 链接")
        val value = raw.trim(' ')
        val authorityAndRest = when {
            value.startsWith("http://", true) || value.startsWith("https://", true) -> value.substringAfter("://")
            SCHEME.containsMatchIn(value) -> throw IOException("仅允许 HTTP/HTTPS 链接")
            base == null -> throw IOException("仅允许 HTTP/HTTPS 链接")
            value.startsWith("//") -> value.substring(2)
            else -> null
        }
        if (authorityAndRest != null) {
            val authority = authorityAndRest.takeWhile { it != '/' && it != '?' && it != '#' }
            if (authority.isEmpty() || '@' in authority) throw IOException("无效的 HTTP/HTTPS 主机或用户凭据")
        }
        val url = (if (base == null) value.toHttpUrlOrNull() else base.resolve(value))
            ?: throw IOException("无效的 HTTP/HTTPS 链接")
        if (url.encodedUsername.isNotEmpty() || url.encodedPassword.isNotEmpty()) {
            throw IOException("HTTP/HTTPS 链接不得包含用户凭据")
        }
        return url
    }

    internal fun sanitizeHeaderValue(value: String?): String? = value
        ?.filter { it == '\t' || it in ' '..'~' }
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    private val SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")

    // OkHttp 可能跳过数字 IP 的 DNS 查询，因此请求入队前单独检查。
    private fun isNonPublicHost(host: String): Boolean {
        val name = host.trimEnd('.')
        if (name == "localhost" || name.endsWith(".localhost")) return true
        val literal = when {
            ':' in name -> InetAddress.getByName(name) // 已由 HttpUrl 验证为 IPv6
            name.all { it in '0'..'9' || it == '.' } -> ipv4Literal(name) ?: return true
            else -> return false
        }
        return !literal.isPublicAddress()
    }

    /** 支持 JVM 可解析的缩写 IPv4；不对数字主机名发起额外 DNS 查询。 */
    private fun ipv4Literal(host: String): InetAddress? {
        val parts = host.split('.')
        if (parts.size !in 1..4 || parts.any { it.length > 1 && it.startsWith('0') }) return null
        var value = 0L
        for (part in parts.dropLast(1)) {
            val octet = part.toIntOrNull()?.takeIf { it in 0..255 } ?: return null
            value = (value shl 8) or octet.toLong()
        }
        val tailBits = (5 - parts.size) * 8
        val tail = parts.last().toLongOrNull()?.takeIf { it >= 0L && it < (1L shl tailBits) } ?: return null
        value = (value shl tailBits) or tail
        return InetAddress.getByAddress(ByteArray(4) { (value ushr (8 * (3 - it))).toByte() })
    }

    private fun InetAddress.isPublicAddress(): Boolean {
        if (isAnyLocalAddress || isLoopbackAddress || isLinkLocalAddress || isSiteLocalAddress || isMulticastAddress) {
            return false
        }
        val bytes = address
        val first = bytes[0].toInt() and 0xff
        val second = bytes[1].toInt() and 0xff
        return if (bytes.size == 4) {
            first in 1..223 && !(first == 100 && second in 64..127) && !(first == 198 && second in 18..19)
        } else {
            // 只允许全局单播；不允许 ULA、本地映射或 6to4 访问内网 IPv4。
            first in 0x20..0x3f && !(first == 0x20 && second == 0x02)
        }
    }

    private data class PublicDns(val delegate: Dns) : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val addresses = delegate.lookup(hostname)
            // 在实际连接所用的 DNS 中检查，避免「检查后再次解析」的重绑定窗口。
            if (addresses.any { !it.isPublicAddress() }) throw UnknownHostException("拒绝访问非公网媒体地址")
            return addresses
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        if (!continuation.isActive) return@suspendCancellableCoroutine
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                // TLS、DNS 和上游诊断可能包含带签名的 URL；不传播原始消息。
                continuation.resumeWithException(IOException("媒体服务器请求失败（${e.javaClass.simpleName}）"))
            }

            override fun onResponse(call: Call, response: Response) {
                continuation.resume(response) { runCatching { response.close() } }
            }
        })
    }
}
