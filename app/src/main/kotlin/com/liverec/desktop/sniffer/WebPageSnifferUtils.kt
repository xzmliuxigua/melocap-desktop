package com.liverec.desktop.sniffer

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.platform.PlatformId
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONException
import org.json.JSONObject

data class DetectedChromiumBrowser(val name: String, val executable: File)

internal data class PageAuthState(val hint: String, val isGuestSession: Boolean = false)

internal object WebPageSnifferUtils {
    private const val TAG = "WebPageSnifferUtils"
    private const val PROFILE_DIR_NAME = "sniffer_browser_profile"
    const val MAX_TRACKED_REQUESTS = 1500
    const val MAX_PENDING_IMAGES = 200
    const val MAX_INLINE_THUMBNAILS = 60
    const val MAX_THUMB_BODY_BYTES = 2 * 1024 * 1024
    const val COOKIE_CACHE_TTL_MS = 3_000L
    private val shareUrlRegex = Regex("""https?://[^\s"'<>，。！；？（）【】《》、]+""", RegexOption.IGNORE_CASE)

    val DOM_MEDIA_EXTRACT_JS: String get() = WebPageDashExtractor.DOM_MEDIA_EXTRACT_JS

    private data class CredentialSite(val platform: PlatformId, val domain: String, val markers: Set<String>)

    private val credentialSites = listOf(
        CredentialSite(PlatformId.BILIBILI, "bilibili.com", setOf("SESSDATA", "DedeUserID")),
        CredentialSite(PlatformId.DOUYIN, "douyin.com", setOf("sessionid", "sessionid_ss", "uid_tt")),
        CredentialSite(PlatformId.KUAISHOU, "kuaishou.com", setOf("passToken", "userId", "kuaishou.server.web_st")),
        CredentialSite(PlatformId.HUYA, "huya.com", setOf("yyuid", "udb_uid")),
        CredentialSite(PlatformId.DOUYU, "douyu.com", setOf("acf_auth", "acf_uid")),
        CredentialSite(PlatformId.XIAOHONGSHU, "xiaohongshu.com", setOf("web_session")),
        CredentialSite(PlatformId.MISSEVAN, "missevan.com", setOf("token", "MISSEVAN_SESSION")),
    )
    private val cookieName = Regex("""[!#$%&'*+.^_`|~0-9A-Za-z-]+""")
    private val cookieAttributes = setOf("domain", "path", "expires", "max-age", "secure", "httponly", "samesite", "priority", "partitioned")
    val guestSession = PageAuthState("当前为游客态（B站等平台可能限 480P，可点「弹窗登录并重抓」或前往设置配置凭据）", true)

    suspend fun preparePageAuth(
        targetUrl: String,
        credentialProvider: (PlatformId) -> String?,
        command: suspend (String, JSONObject) -> JSONObject?,
    ): PageAuthState {
        val target = validateWebPageUrl(targetUrl)?.toHttpUrlOrNull() ?: return guestSession
        val host = target.host.trimEnd('.')
        val site = credentialSites.firstOrNull { host == it.domain || host.endsWith(".${it.domain}") }
        if (isSensitiveCookieHost(host)) return PageAuthState("此站点不读取或同步登录态")
        val urls = JSONArray().put(target.toString())
        // An HTTP share link often upgrades to HTTPS; its existing Secure login still wins.
        if (site != null && !target.isHttps) urls.put(target.toString().replaceFirst("http:", "https:"))
        val existing = command("Network.getCookies", JSONObject().put("urls", urls))?.optJSONArray("cookies")
            ?: return PageAuthState("无法确认独立浏览器登录态，未覆盖现有凭据")
        val now = System.currentTimeMillis() / 1000.0
        for (i in 0 until existing.length()) {
            val cookie = existing.optJSONObject(i) ?: continue
            val expires = cookie.optDouble("expires", -1.0)
            if (cookie.isNull("value") || cookie.optString("value").isBlank() || (expires >= 0 && expires <= now)) continue
            val loggedIn = if (site != null) cookie.optString("name") in site.markers else cookie.optBoolean("session", expires < 0)
            if (loggedIn) return PageAuthState("已复用独立浏览器登录态")
        }

        site ?: return guestSession
        val saved = credentialProvider(site.platform)?.takeIf { it.isNotBlank() } ?: return guestSession
        val pairs = linkedMapOf<String, String>()
        for (pair in saved.split(';')) {
            if ('=' !in pair || pair.any(Char::isISOControl)) continue
            val name = pair.substringBefore('=').trim()
            val value = pair.substringAfter('=').trim()
            if (!cookieName.matches(name) || name.lowercase() in cookieAttributes || name.startsWith('$') ||
                name.startsWith("__Host-", ignoreCase = true) || value.isEmpty()
            ) continue
            pairs.putIfAbsent(name, value)
        }
        if (pairs.isEmpty()) return guestSession
        val cookies = JSONArray()
        for ((name, value) in pairs) {
            cookies.put(JSONObject().put("name", name).put("value", value).put("domain", ".${site.domain}")
                .put("path", "/").put("secure", true).put("httpOnly", name.startsWith("__Http-", ignoreCase = true)))
        }
        if (command("Network.setCookies", JSONObject().put("cookies", cookies)) == null) {
            return PageAuthState("设置页登录态同步失败，可点「弹窗登录并重抓」", true)
        }
        return if (pairs.keys.any { it in site.markers }) PageAuthState("已自动同步 ${site.platform.displayName} 设置页登录态") else guestSession
    }

    fun defaultBrowserProfileDir(): File =
        File(File(System.getProperty("user.home"), ".liverec"), PROFILE_DIR_NAME)

    fun extractFirstHttpUrl(rawText: String): String? {
        validateWebPageUrl(rawText)?.let { return it }
        val match = shareUrlRegex.find(rawText) ?: return null
        return validateWebPageUrl(match.value.trimEnd { it in ")]}，。！；,.;" })
    }

    fun validateWebPageUrl(rawUrl: String): String? {
        if (rawUrl.any { it == '\r' || it == '\n' || it == '\u0000' }) return null
        val trimmed = rawUrl.filterNot { it in "\u200B\u200C\u200D\uFEFF" }.trim()
        if ((!trimmed.startsWith("http://", ignoreCase = true) &&
                !trimmed.startsWith("https://", ignoreCase = true)) ||
            trimmed.startsWith("http:///", ignoreCase = true) ||
            trimmed.startsWith("https:///", ignoreCase = true)
        ) return null
        val parsed = trimmed.toHttpUrlOrNull() ?: return null
        if (parsed.scheme != "http" && parsed.scheme != "https") return null
        if (parsed.host.isBlank() || parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            return null
        }
        return parsed.toString()
    }

    fun safeFallbackReferer(documentUrl: String?, targetUrl: String): String? {
        val doc = documentUrl?.toHttpUrlOrNull() ?: return null
        val dst = targetUrl.toHttpUrlOrNull() ?: return null
        if (doc.scheme == "https" && dst.scheme == "http") return null
        if (doc.scheme == dst.scheme && doc.host.equals(dst.host, ignoreCase = true) &&
            doc.port == dst.port
        ) {
            return doc.newBuilder().fragment(null).build().toString()
        }
        return HttpUrl.Builder().scheme(doc.scheme).host(doc.host).port(doc.port).build().toString()
    }

    fun detectChromiumBrowser(): DetectedChromiumBrowser? {
        fun envDir(key: String) = System.getenv(key)?.takeIf { it.isNotBlank() }?.let { File(it) }
        val pf = envDir("ProgramFiles")
        val pf86 = envDir("ProgramFiles(x86)")
        val localAppData = envDir("LOCALAPPDATA")
        val edge = listOfNotNull(pf86, pf).map {
            DetectedChromiumBrowser("Microsoft Edge", File(it, "Microsoft/Edge/Application/msedge.exe"))
        }
        val chrome = listOfNotNull(pf, pf86, localAppData).map {
            DetectedChromiumBrowser("Google Chrome", File(it, "Google/Chrome/Application/chrome.exe"))
        }
        return (edge + chrome).firstOrNull { it.executable.isFile && it.executable.canExecute() }
    }

    fun buildBrowserLaunchArgs(
        executablePath: String,
        debugPort: Int,
        allowedOrigin: String,
        profileDir: File,
        showWindow: Boolean
    ): List<String> {
        val args = mutableListOf(
            executablePath,
            "--remote-debugging-port=$debugPort",
            "--remote-debugging-address=127.0.0.1",
            "--remote-allow-origins=$allowedOrigin",
            "--user-data-dir=${profileDir.absolutePath}",
            "--disk-cache-size=33554432",
            "--no-first-run",
            "--no-default-browser-check",
            "--disable-sync",
            "--disable-extensions",
            "--disable-default-apps",
            "--disable-component-update"
        )
        args += if (showWindow) {
            listOf("--window-size=1200,820", "--new-window")
        } else {
            listOf(
                "--headless=new",
                "--window-size=1440,960",
                "--mute-audio",
                "--autoplay-policy=no-user-gesture-required"
            )
        }
        args += "about:blank"
        return args
    }

    fun headerIgnoreCase(headers: JSONObject?, name: String): String? {
        if (headers == null) return null
        val key = headers.keys().asSequence().firstOrNull { it.equals(name, ignoreCase = true) }
            ?: return null
        return if (headers.isNull(key)) null else headers.optString(key)
    }

    fun sanitizeCookieToken(raw: String): String =
        raw.filterNot { it == '\r' || it == '\n' || it == '\u0000' }.trim()

    fun isSensitiveCookieHost(host: String): Boolean {
        val norm = SnifferClassifier.normalizeHost(host)
        return when (norm) {
            "" -> true
            "127.0.0.1", "localhost" -> false
            else -> SnifferClassifier.isHardDeniedHost(norm)
        }
    }

    fun allocateLoopbackPort(): Int =
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    fun defaultLoopbackClient(): OkHttpClient =
        OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(5, SECONDS)
            .readTimeout(0, SECONDS)
            .writeTimeout(10, SECONDS)
            .build()

    suspend fun waitForBrowserWsUrl(
        loopbackHttpClient: OkHttpClient,
        debugPort: Int,
        process: Process
    ): String? {
        val client = loopbackHttpClient.newBuilder()
            .connectTimeout(1, SECONDS)
            .readTimeout(1500, MILLISECONDS)
            .callTimeout(2, SECONDS)
            .followRedirects(false)
            .build()
        val request = Request.Builder().url("http://127.0.0.1:$debugPort/json/version").build()
        val prefix = "ws://127.0.0.1:$debugPort/"
        return withTimeoutOrNull(9_000L) {
            while (process.isAlive) {
                try {
                    val body = suspendCancellableCoroutine<String?> { cont ->
                        val call = client.newCall(request)
                        cont.invokeOnCancellation { runCatching { call.cancel() } }
                        call.enqueue(object : Callback {
                            override fun onFailure(call: Call, e: IOException) {
                                if (cont.isActive) cont.resumeWithException(e)
                            }

                            override fun onResponse(call: Call, response: Response) {
                                try {
                                    val text = response.use {
                                        if (it.isSuccessful) it.body?.string() else null
                                    }
                                    if (cont.isActive) cont.resume(text)
                                } catch (e: Exception) {
                                    if (cont.isActive) cont.resumeWithException(e)
                                }
                            }
                        })
                    }
                    val wsUrl = body?.let { JSONObject(it).optString("webSocketDebuggerUrl") }
                    if (wsUrl != null && wsUrl.startsWith(prefix)) return@withTimeoutOrNull wsUrl
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IOException) {
                    // The debugging endpoint may not be listening yet.
                } catch (_: JSONException) {
                    // Retry an incomplete version response.
                }
                delay(120L)
            }
            null
        }
    }

    fun destroyProcessTree(process: Process, extraDescendants: List<ProcessHandle> = emptyList()) {
        val children = linkedMapOf<Long, ProcessHandle>()
        var interrupted = false
        try {
            extraDescendants.forEach { children[it.pid()] = it }
            process.toHandle().descendants().use { stream ->
                stream.forEach { children[it.pid()] = it }
            }
            if (!process.waitFor(800, MILLISECONDS)) {
                process.destroyForcibly()
                process.waitFor(1500, MILLISECONDS)
            }
        } catch (e: Exception) {
            interrupted = e is InterruptedException
            AppLog.w(TAG, "Could not wait for browser shutdown: $e")
            runCatching { process.destroyForcibly() }
        } finally {
            for (child in children.values) {
                try {
                    if (child.isAlive) child.destroyForcibly()
                } catch (e: Exception) {
                    AppLog.w(TAG, "Could not terminate browser child ${child.pid()}: $e")
                }
            }
            val start = System.nanoTime()
            val timeout = MILLISECONDS.toNanos(600)
            try {
                while (children.values.any { it.isAlive }) {
                    val remaining = timeout - (System.nanoTime() - start)
                    if (remaining <= 0) break
                    java.util.concurrent.TimeUnit.NANOSECONDS.sleep(
                        minOf(remaining, MILLISECONDS.toNanos(50))
                    )
                }
            } catch (_: InterruptedException) {
                interrupted = true
            } finally {
                if (interrupted) Thread.currentThread().interrupt()
            }
        }
    }
}
