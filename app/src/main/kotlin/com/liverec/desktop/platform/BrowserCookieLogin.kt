package com.liverec.desktop.platform

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.sanitizeHttpCookieHeader
import com.liverec.desktop.platform.douyin.hasDouyinLoginSessionCookie
import com.liverec.desktop.sniffer.DetectedChromiumBrowser
import com.liverec.desktop.sniffer.WebPageSnifferUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * 基于隔离 Edge/Chrome 窗口 + 本地回环 CDP 的官方页面扫码登录规格。
 *
 * 适用于强制前端动态签名/风控挑战、无法纯 HTTP 直连扫码接口的平台（如抖音、小红书）：
 * 不破解任何风控或验证码，直接打开官方站点由用户自行扫码，登录成功后自动读取凭据并关窗。
 */
data class BrowserLoginSpec(
    val platform: PlatformId,
    val loginUrl: String,
    val cookieUrls: List<String>,
    val preferredCookieOrder: List<String>,
    val allowedCookieDomains: Set<String>,
    val windowWidth: Int = 1080,
    val windowHeight: Int = 780,
    val settleDelayMillis: Long = 800L,
)

enum class BrowserLoginStage {
    LAUNCHING,
    WAITING_FOR_LOGIN,
    VERIFYING,
}

enum class BrowserLoginErrorKind {
    LAUNCH_FAILED,
    DEBUG_CHANNEL_TIMEOUT,
    PAGE_ATTACH_FAILED,
    PAGE_LOAD_FAILED,
    UNEXPECTED_ERROR,
}

sealed interface BrowserLoginResult {
    data class Success(val cookie: String, val browserName: String) : BrowserLoginResult
    data object Cancelled : BrowserLoginResult
    data object NoBrowser : BrowserLoginResult
    data class Failed(
        val kind: BrowserLoginErrorKind,
        val browserName: String? = null,
        val detail: String? = null,
    ) : BrowserLoginResult
}

internal sealed interface BrowserLoginVerdict {
    data object NotReady : BrowserLoginVerdict
    data class Ready(val cookieHeader: String) : BrowserLoginVerdict
}

/**
 * 供登录弹窗交互使用的轻量句柄：支持一键把登录浏览器拉回前台，或手动触发立即检测。
 */
class BrowserLoginController {
    @Volatile
    internal var bringToFrontAction: (suspend () -> Unit)? = null

    internal val manualConfirmRequested: AtomicBoolean = AtomicBoolean(false)

    fun requestManualCheck() {
        manualConfirmRequested.set(true)
    }

    internal fun reset() {
        manualConfirmRequested.set(false)
        bringToFrontAction = null
    }

    suspend fun bringWindowToFront() {
        runCatching { bringToFrontAction?.invoke() }
    }
}

internal object BrowserLoginSpecs {
    val DOUYIN = BrowserLoginSpec(
        platform = PlatformId.DOUYIN,
        loginUrl = "https://live.douyin.com/",
        cookieUrls = listOf(
            "https://live.douyin.com/",
            "https://www.douyin.com/",
            "https://sso.douyin.com/",
        ),
        preferredCookieOrder = listOf(
            "sessionid",
            "sessionid_ss",
            "sid_tt",
            "sid_guard",
            "uid_tt",
            "ttwid",
            "passport_csrf_token",
            "odin_tt",
        ),
        allowedCookieDomains = setOf("douyin.com"),
    )

    val XIAOHONGSHU = BrowserLoginSpec(
        platform = PlatformId.XIAOHONGSHU,
        loginUrl = "https://www.xiaohongshu.com/explore",
        cookieUrls = listOf(
            "https://www.xiaohongshu.com/",
            "https://edith.xiaohongshu.com/",
        ),
        preferredCookieOrder = listOf(
            "web_session",
            "a1",
            "webId",
            "id_token",
            "gid",
            "xsecappid",
            "customer-sso-sid",
            "websectiga",
            "sec_poison_id",
        ),
        allowedCookieDomains = setOf("xiaohongshu.com"),
    )
}

internal fun cookieDomainAllowed(cookieDomain: String, allowedDomains: Set<String>): Boolean {
    val normalized = cookieDomain.trim().trimStart('.').lowercase()
    if (normalized.isEmpty()) return false
    return allowedDomains.any { allowed ->
        val root = allowed.trim().trimStart('.').lowercase()
        normalized == root || normalized.endsWith(".$root")
    }
}

/**
 * 从 CDP `Storage.getCookies` / `Network.getCookies` 返回的数组过滤有效 Cookie。
 * 忽略已过期、含非法分隔符和不在白名单域名下的条目，并按域名具体度排序（更具体的子域覆盖泛域）。
 */
internal fun extractValidCdpCookies(
    cookiesArray: JSONArray?,
    allowedDomains: Set<String>,
    nowEpochSeconds: Double = System.currentTimeMillis() / 1000.0,
): Map<String, String> {
    if (cookiesArray == null || cookiesArray.length() == 0) return emptyMap()
    data class ParsedCookie(val name: String, val value: String, val domainLen: Int, val pathLen: Int)

    val parsed = ArrayList<ParsedCookie>(cookiesArray.length())
    for (i in 0 until cookiesArray.length()) {
        val obj = cookiesArray.optJSONObject(i) ?: continue
        val domain = obj.optString("domain")
        if (!cookieDomainAllowed(domain, allowedDomains)) continue
        val expires = obj.optDouble("expires", -1.0)
        // CDP: session cookies use expires = -1 (or <= 0); positive expires must still be in the future.
        if (expires > 0.0 && expires <= nowEpochSeconds) continue
        val rawName = obj.optString("name").trim()
        val rawValue = obj.optString("value").trim()
        if (rawName.isEmpty() || rawValue.isEmpty() || rawValue.equals("deleted", ignoreCase = true)) continue
        val safeName = sanitizeHttpCookieHeader(rawName) ?: continue
        val safeValue = sanitizeHttpCookieHeader(rawValue) ?: continue
        if (safeName.contains('=') || safeName.contains(';') || safeValue.contains(';')) continue
        parsed += ParsedCookie(
            name = safeName,
            value = safeValue,
            domainLen = domain.trimStart('.').length,
            pathLen = obj.optString("path", "/").length,
        )
    }

    parsed.sortWith(compareBy<ParsedCookie>({ it.domainLen }, { it.pathLen }))
    val result = LinkedHashMap<String, String>(parsed.size)
    for (item in parsed) {
        result[item.name] = item.value
    }
    return result
}

internal fun findCookieIgnoreCase(cookies: Map<String, String>, key: String): String? =
    cookies.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value?.takeIf { it.isNotBlank() }

internal fun hasXhsStrongAuthCookie(cookies: Map<String, String>): Boolean =
    findCookieIgnoreCase(cookies, "id_token") != null ||
        findCookieIgnoreCase(cookies, "customer-sso-sid") != null

/**
 * 判断当前隔离浏览器采集到的 Cookie 与页面状态是否已经完成真实登录。
 *
 * - 抖音：必须包含 `sessionid`/`sessionid_ss`/`sid_tt`/`sid_guard`/`uid_tt` 等登录会话键，仅含 `ttwid` 绝不放行。
 * - 小红书：必须包含 `web_session`，且严格排除游客 `web_session` 误判：
 *   1. 若页面明确报告未登录 (`pageLoggedInHint == false`)，绝不因首次下发的游客 `web_session` 自动放行，
 *      仅当同时出现强登录键 (`id_token`/`customer-sso-sid`) 或用户主动点击「我已登录，立即读取」才放行；
 *   2. 轮换判定严格要求已捕获过非空游客 `baselineSession` 且当前 `web_session` 相对基线发生变化；
 *   3. 若页面状态确认已登录 (`pageLoggedInHint == true`) 则立刻放行。
 */
internal fun evaluateBrowserLogin(
    spec: BrowserLoginSpec,
    cookies: Map<String, String>,
    baselineCookies: Map<String, String>,
    pageLoggedInHint: Boolean? = null,
    manualConfirm: Boolean = false,
): BrowserLoginVerdict {
    if (cookies.isEmpty()) return BrowserLoginVerdict.NotReady
    val header = formatCookieHeader(cookies, spec.preferredCookieOrder)
    if (header.isBlank()) return BrowserLoginVerdict.NotReady

    return when (spec.platform) {
        PlatformId.DOUYIN -> {
            if (hasDouyinLoginSessionCookie(header)) {
                BrowserLoginVerdict.Ready(header)
            } else {
                BrowserLoginVerdict.NotReady
            }
        }
        PlatformId.XIAOHONGSHU -> {
            val webSession = findCookieIgnoreCase(cookies, "web_session")
                ?: return BrowserLoginVerdict.NotReady
            val baselineSession = findCookieIgnoreCase(baselineCookies, "web_session")
            val strongAuth = hasXhsStrongAuthCookie(cookies)
            val rotatedFromNonEmptyBaseline = baselineSession != null && webSession != baselineSession

            val confirmedLoggedIn = when {
                manualConfirm -> true
                pageLoggedInHint == true -> true
                strongAuth -> true
                pageLoggedInHint == false -> false
                rotatedFromNonEmptyBaseline -> true
                else -> false
            }
            if (confirmedLoggedIn) {
                BrowserLoginVerdict.Ready(header)
            } else {
                BrowserLoginVerdict.NotReady
            }
        }
        else -> {
            if (manualConfirm || pageLoggedInHint == true) {
                BrowserLoginVerdict.Ready(header)
            } else {
                BrowserLoginVerdict.NotReady
            }
        }
    }
}

/**
 * 只读检查小红书页面登录状态：
 * - 只要 `__INITIAL_STATE__.user` 存在且明确标记未登录/游客，立刻返回 `'GUEST'`，绝不扫描信息流卡片中的作者链接；
 * - 仅在 `__INITIAL_STATE__.user` 不存在时，才检查左侧导航栏的「我」个人主页入口。
 */
internal const val XHS_LOGIN_STATE_JS = """
(() => {
  try {
    const unwrap = (v) => (v && typeof v === 'object' && ('_rawValue' in v || 'value' in v))
      ? ('_rawValue' in v ? v._rawValue : v.value)
      : v;
    const st = window.__INITIAL_STATE__;
    const u = st && st.user;
    if (u) {
      const logged = unwrap(u.loggedIn);
      if (logged === true) return 'LOGGED_IN';
      if (logged === false) return 'GUEST';
      const info = unwrap(u.userInfo);
      if (info && typeof info === 'object') {
        if (info.guest === true) return 'GUEST';
        if (info.guest === false && (info.userId || info.user_id || info.nickname)) {
          return 'LOGGED_IN';
        }
      }
      return 'GUEST';
    }
    const navSelf = document.querySelector('aside a[href*="/user/profile/"], .side-bar a[href*="/user/profile/"]');
    if (navSelf) {
      const href = navSelf.getAttribute('href') || '';
      if (/\/user\/profile\/[0-9a-f]{16,}/i.test(href)) return 'LOGGED_IN';
    }
    return 'UNKNOWN';
  } catch (_) {
    return 'UNKNOWN';
  }
})()
"""

/**
 * 仅用于官方登录窗口的轻量 CDP 会话封装。
 */
private class SimpleLoginCdpClient(
    private val httpClient: OkHttpClient,
    private val wsUrl: String,
    private val originHeader: String,
) {
    private val closed = AtomicBoolean(false)
    private val opened = CompletableDeferred<Unit>()
    private val nextId = AtomicLong(1L)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<JSONObject?>>()
    @Volatile
    private var ws: WebSocket? = null

    fun isClosed(): Boolean = closed.get()

    suspend fun connect() {
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                opened.complete(Unit)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (closed.get()) return
                val msg = try {
                    JSONObject(text)
                } catch (_: JSONException) {
                    return
                }
                if (msg.has("id")) {
                    pending.remove(msg.optLong("id"))?.complete(msg.optJSONObject("result"))
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                markClosed(t)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                markClosed(null)
            }
        }

        ws = httpClient.newWebSocket(
            Request.Builder().url(wsUrl).header("Origin", originHeader).build(),
            listener,
        )
        val ok = withTimeoutOrNull(6_000L) { opened.await(); true } == true
        if (!ok || closed.get()) {
            throw IOException("CDP websocket handshake failed")
        }
    }

    suspend fun send(
        method: String,
        params: JSONObject = JSONObject(),
        sessionId: String? = null,
        timeoutMs: Long = 4_000L,
    ): JSONObject? {
        val socket = ws ?: return null
        if (closed.get()) return null
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<JSONObject?>()
        pending[id] = deferred
        val payload = JSONObject()
            .put("id", id)
            .put("method", method)
            .put("params", params)
        if (!sessionId.isNullOrBlank()) {
            payload.put("sessionId", sessionId)
        }
        if (!socket.send(payload.toString())) {
            pending.remove(id)
            return null
        }
        return try {
            withTimeoutOrNull(timeoutMs) { deferred.await() }
        } finally {
            pending.remove(id)
        }
    }

    suspend fun gracefulCloseBrowser() {
        if (closed.get()) return
        runCatching { send("Browser.close", timeoutMs = 1_500L) }
    }

    fun close() {
        markClosed(null)
    }

    private fun markClosed(cause: Throwable?) {
        if (!closed.compareAndSet(false, true)) return
        if (!opened.isCompleted) {
            if (cause != null) opened.completeExceptionally(cause) else opened.complete(Unit)
        }
        val socket = ws
        ws = null
        runCatching { socket?.close(1000, null) }
        runCatching { socket?.cancel() }
        for ((id, def) in pending) {
            pending.remove(id)
            if (!def.isCompleted) def.complete(null)
        }
    }
}

/**
 * 拉起独立 Edge/Chrome 浏览器官方登录页，等待用户扫码登录并自动回收 Cookie。
 */
class BrowserCookieLoginClient(
    private val browserDetector: () -> DetectedChromiumBrowser? = { WebPageSnifferUtils.detectChromiumBrowser() },
    private val loopbackHttpClient: OkHttpClient = sharedLoopbackClient,
    private val tempProfileRootProvider: () -> File = { defaultTempProfileRoot() },
) {

    suspend fun login(
        spec: BrowserLoginSpec,
        controller: BrowserLoginController = BrowserLoginController(),
        onStageChanged: suspend (BrowserLoginStage, String) -> Unit = { _, _ -> },
    ): BrowserLoginResult = withContext(Dispatchers.IO) {
        controller.reset()
        val browser = browserDetector() ?: return@withContext BrowserLoginResult.NoBrowser

        val debugPort = try {
            WebPageSnifferUtils.allocateLoopbackPort()
        } catch (e: Exception) {
            return@withContext BrowserLoginResult.Failed(
                kind = BrowserLoginErrorKind.LAUNCH_FAILED,
                browserName = browser.name,
                detail = e.message,
            )
        }

        val profileDir = File(tempProfileRootProvider(), "$PROFILE_PREFIX${UUID.randomUUID()}")
        if (!profileDir.exists() && !profileDir.mkdirs()) {
            return@withContext BrowserLoginResult.Failed(
                kind = BrowserLoginErrorKind.LAUNCH_FAILED,
                browserName = browser.name,
                detail = "mkdir failed",
            )
        }

        val allowedOrigin = "https://melocap-login-${UUID.randomUUID()}.invalid"
        val args = buildLoginBrowserArgs(
            executablePath = browser.executable.absolutePath,
            debugPort = debugPort,
            allowedOrigin = allowedOrigin,
            profileDir = profileDir,
            width = spec.windowWidth,
            height = spec.windowHeight,
        )

        onStageChanged(BrowserLoginStage.LAUNCHING, browser.name)
        val process = try {
            ProcessBuilder(args).redirectErrorStream(true).start()
        } catch (e: Exception) {
            cleanupProfileDir(profileDir)
            return@withContext BrowserLoginResult.Failed(
                kind = BrowserLoginErrorKind.LAUNCH_FAILED,
                browserName = browser.name,
                detail = e.message ?: e.javaClass.simpleName,
            )
        }
        activeProcesses.add(process)
        activeProfileDirs.add(profileDir)

        val drainThread = thread(isDaemon = true, name = "login-browser-drain-$debugPort") {
            try {
                process.inputStream.use { stream ->
                    val buf = ByteArray(4096)
                    while (stream.read(buf) != -1) {
                        // Discard browser stdout/stderr so pipe cannot block.
                    }
                }
            } catch (_: IOException) {
            }
        }

        var cdp: SimpleLoginCdpClient? = null
        try {
            val wsUrl = WebPageSnifferUtils.waitForBrowserWsUrl(loopbackHttpClient, debugPort, process)
                ?: return@withContext BrowserLoginResult.Failed(
                    kind = BrowserLoginErrorKind.DEBUG_CHANNEL_TIMEOUT,
                    browserName = browser.name,
                )

            val session = SimpleLoginCdpClient(loopbackHttpClient, wsUrl, allowedOrigin)
            cdp = session
            session.connect()
            session.send("Browser.setDownloadBehavior", JSONObject().put("behavior", "deny"), timeoutMs = 2_000L)

            var activePage = attachAnyPageTarget(session)
                ?: return@withContext BrowserLoginResult.Failed(
                    kind = BrowserLoginErrorKind.PAGE_ATTACH_FAILED,
                    browserName = browser.name,
                )

            enablePageSessionDomains(session, activePage.sessionId)

            controller.bringToFrontAction = {
                val sid = activePage.sessionId
                session.send("Page.bringToFront", sessionId = sid, timeoutMs = 2_000L)
            }

            val nav = session.send(
                "Page.navigate",
                JSONObject().put("url", spec.loginUrl),
                sessionId = activePage.sessionId,
                timeoutMs = 10_000L,
            )
            val navErr = nav?.optString("errorText").orEmpty()
            if (navErr.isNotBlank() && navErr != "net::ERR_ABORTED") {
                return@withContext BrowserLoginResult.Failed(
                    kind = BrowserLoginErrorKind.PAGE_LOAD_FAILED,
                    browserName = browser.name,
                    detail = navErr,
                )
            }
            session.send("Page.bringToFront", sessionId = activePage.sessionId, timeoutMs = 2_000L)
            onStageChanged(BrowserLoginStage.WAITING_FOR_LOGIN, browser.name)

            var baselineCookies: Map<String, String> = emptyMap()
            var consecutiveNoPages = 0

            while (isActive && process.isAlive && !session.isClosed()) {
                currentCoroutineContext().ensureActive()
                val manual = controller.manualConfirmRequested.getAndSet(false)

                val pageTargets = listOpenPageTargets(session)
                if (pageTargets != null) {
                    if (pageTargets.isEmpty()) {
                        consecutiveNoPages++
                        if (consecutiveNoPages >= 2) {
                            return@withContext BrowserLoginResult.Cancelled
                        }
                    } else {
                        consecutiveNoPages = 0
                        // 若用户切到新标签页并关掉了原标签页，自动重附着到存活页面继续检测
                        if (pageTargets.none { it == activePage.targetId }) {
                            attachAnyPageTarget(session)?.let { reattached ->
                                activePage = reattached
                                enablePageSessionDomains(session, activePage.sessionId)
                            }
                        }
                    }
                }

                val cookies = fetchSpecCookies(session, activePage.sessionId, spec)
                val pageHint = queryPageLoggedInHint(session, activePage.sessionId, spec.platform)

                // 小红书：无论冷启动耗时尚久，首次下发的游客 web_session 一律记录为基线，绝不把游客态误判为登录
                if (spec.platform == PlatformId.XIAOHONGSHU &&
                    findCookieIgnoreCase(baselineCookies, "web_session") == null &&
                    findCookieIgnoreCase(cookies, "web_session") != null &&
                    pageHint != true &&
                    !hasXhsStrongAuthCookie(cookies)
                ) {
                    baselineCookies = cookies
                }

                val verdict = evaluateBrowserLogin(
                    spec = spec,
                    cookies = cookies,
                    baselineCookies = baselineCookies,
                    pageLoggedInHint = pageHint,
                    manualConfirm = manual,
                )

                if (verdict is BrowserLoginVerdict.Ready) {
                    onStageChanged(BrowserLoginStage.VERIFYING, browser.name)
                    if (spec.settleDelayMillis > 0L) {
                        delay(spec.settleDelayMillis)
                    }
                    val settledCookies = fetchSpecCookies(session, activePage.sessionId, spec)
                    val finalHeader = formatCookieHeader(
                        settledCookies.ifEmpty { cookies },
                        spec.preferredCookieOrder,
                    ).ifBlank { verdict.cookieHeader }
                    AppLog.i(TAG, "${spec.platform.displayName} 官方窗口扫码登录成功，已自动回收凭据")
                    return@withContext BrowserLoginResult.Success(
                        cookie = finalHeader,
                        browserName = browser.name,
                    )
                }

                if (manual) {
                    onStageChanged(BrowserLoginStage.WAITING_FOR_LOGIN, MANUAL_NOT_READY_TOKEN)
                }

                // 拆成短步长等待，点击「立即读取」或取消时 150ms 内即时响应
                repeat(6) {
                    if (!isActive || !process.isAlive || session.isClosed()) return@repeat
                    if (controller.manualConfirmRequested.get()) return@repeat
                    delay(150L)
                }
            }

            currentCoroutineContext().ensureActive()
            BrowserLoginResult.Cancelled
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            AppLog.w(TAG, "${spec.platform.displayName} 官方窗口登录异常：${e.message}")
            BrowserLoginResult.Failed(
                kind = BrowserLoginErrorKind.UNEXPECTED_ERROR,
                browserName = browser.name,
                detail = e.message,
            )
        } finally {
            controller.bringToFrontAction = null
            activeProcesses.remove(process)
            val descendants = runCatching { process.toHandle().descendants().toList() }.getOrDefault(emptyList())
            withContext(NonCancellable) {
                runCatching { cdp?.gracefulCloseBrowser() }
            }
            runCatching { cdp?.close() }
            runCatching { WebPageSnifferUtils.destroyProcessTree(process, descendants) }
            runCatching { drainThread.join(400L) }
            cleanupProfileDir(profileDir)
            activeProfileDirs.remove(profileDir)
        }
    }

    private data class AttachedPage(val targetId: String, val sessionId: String)

    private suspend fun enablePageSessionDomains(session: SimpleLoginCdpClient, sessionId: String) {
        session.send("Page.enable", sessionId = sessionId)
        session.send("Network.enable", sessionId = sessionId)
        session.send("Runtime.enable", sessionId = sessionId)
    }

    private suspend fun attachAnyPageTarget(session: SimpleLoginCdpClient): AttachedPage? {
        repeat(20) {
            val targetIds = listOpenPageTargets(session)
            if (!targetIds.isNullOrEmpty()) {
                for (targetId in targetIds) {
                    val attached = session.send(
                        "Target.attachToTarget",
                        JSONObject().put("targetId", targetId).put("flatten", true),
                        timeoutMs = 3_000L,
                    )
                    val sid = attached?.optString("sessionId").orEmpty()
                    if (sid.isNotBlank()) return AttachedPage(targetId, sid)
                }
            }
            delay(150L)
        }
        return null
    }

    /**
     * 返回当前存活的 `page` targetId 列表；若 RPC 超时或异常则返回 `null`（避免单次抖动误判关窗）。
     */
    private suspend fun listOpenPageTargets(session: SimpleLoginCdpClient): List<String>? {
        val result = session.send("Target.getTargets", timeoutMs = 2_000L) ?: return null
        val targets = result.optJSONArray("targetInfos") ?: return null
        val ids = ArrayList<String>(targets.length())
        for (i in 0 until targets.length()) {
            val info = targets.optJSONObject(i) ?: continue
            if (info.optString("type") == "page") {
                val id = info.optString("targetId")
                if (id.isNotBlank()) ids += id
            }
        }
        return ids
    }

    private suspend fun fetchSpecCookies(
        session: SimpleLoginCdpClient,
        pageSessionId: String,
        spec: BrowserLoginSpec,
    ): Map<String, String> {
        // 优先使用浏览器级 Storage.getCookies：即使跨标签页/弹窗登录也能采集到同 Profile 下全部有效 Cookie
        val browserLevel = session.send("Storage.getCookies", timeoutMs = 2_500L)
            ?.optJSONArray("cookies")
        if (browserLevel != null) {
            val extracted = extractValidCdpCookies(browserLevel, spec.allowedCookieDomains)
            if (extracted.isNotEmpty()) return extracted
        }

        val urls = JSONArray()
        spec.cookieUrls.forEach { urls.put(it) }
        val pageLevel = session.send(
            "Network.getCookies",
            JSONObject().put("urls", urls),
            sessionId = pageSessionId,
            timeoutMs = 3_000L,
        )
        return extractValidCdpCookies(pageLevel?.optJSONArray("cookies"), spec.allowedCookieDomains)
    }

    private suspend fun queryPageLoggedInHint(
        session: SimpleLoginCdpClient,
        pageSessionId: String,
        platform: PlatformId,
    ): Boolean? {
        if (platform != PlatformId.XIAOHONGSHU) return null
        val res = session.send(
            "Runtime.evaluate",
            JSONObject()
                .put("expression", XHS_LOGIN_STATE_JS)
                .put("returnByValue", true),
            sessionId = pageSessionId,
            timeoutMs = 2_000L,
        )
        return when (res?.optJSONObject("result")?.optString("value")) {
            "LOGGED_IN" -> true
            "GUEST" -> false
            else -> null
        }
    }

    companion object {
        private const val TAG = "BrowserCookieLogin"
        internal const val MANUAL_NOT_READY_TOKEN = "MANUAL_NOT_READY"
        internal const val PROFILE_PREFIX = "melocap-login-"

        private val sharedLoopbackClient: OkHttpClient by lazy {
            WebPageSnifferUtils.defaultLoopbackClient()
        }
        private val activeProcesses = ConcurrentHashMap.newKeySet<Process>()
        private val activeProfileDirs = ConcurrentHashMap.newKeySet<File>()

        private fun defaultTempProfileRoot(): File =
            File(System.getProperty("java.io.tmpdir"))

        /**
         * 应用退出收尾钩子：强杀仍在运行中的独立登录浏览器进程，并尽量清理对应临时目录。
         */
        fun shutdownAll() {
            val procs = activeProcesses.toList()
            activeProcesses.clear()
            for (proc in procs) {
                runCatching { WebPageSnifferUtils.destroyProcessTree(proc) }
            }
            val dirs = activeProfileDirs.toList()
            activeProfileDirs.clear()
            for (dir in dirs) {
                cleanupProfileDir(dir)
            }
        }

        /**
         * 启动期清扫上次异常崩溃或强退遗留的 `melocap-login-*` 临时目录（跳过当前活跃会话）。
         */
        fun cleanupStaleProfiles(
            tempRoot: File = defaultTempProfileRoot(),
            minAgeMillis: Long = 10 * 60 * 1000L,
            nowMillis: Long = System.currentTimeMillis(),
        ): Int {
            val activePaths = activeProfileDirs.mapTo(HashSet()) { it.absolutePath }
            val candidates = tempRoot.listFiles { f ->
                f.isDirectory && f.name.startsWith(PROFILE_PREFIX)
            } ?: return 0
            var removed = 0
            for (dir in candidates) {
                if (dir.absolutePath in activePaths) continue
                val age = nowMillis - dir.lastModified()
                if (minAgeMillis > 0L && age < minAgeMillis) continue
                if (runCatching { dir.deleteRecursively() }.getOrDefault(false) || !dir.exists()) {
                    removed++
                }
            }
            return removed
        }

        internal fun buildLoginBrowserArgs(
            executablePath: String,
            debugPort: Int,
            allowedOrigin: String,
            profileDir: File,
            width: Int,
            height: Int,
        ): List<String> = listOf(
            executablePath,
            "--remote-debugging-port=$debugPort",
            "--remote-debugging-address=127.0.0.1",
            "--remote-allow-origins=$allowedOrigin",
            "--user-data-dir=${profileDir.absolutePath}",
            "--disk-cache-size=16777216",
            "--no-first-run",
            "--no-default-browser-check",
            "--disable-sync",
            "--disable-extensions",
            "--disable-default-apps",
            "--disable-component-update",
            "--window-size=$width,$height",
            "--new-window",
            "about:blank",
        )

        internal fun cleanupProfileDir(dir: File) {
            val delays = longArrayOf(120L, 200L, 300L, 400L, 500L)
            for (attempt in 0..delays.size) {
                if (!dir.exists()) return
                val deleted = runCatching { dir.deleteRecursively() }.getOrDefault(false)
                if (deleted || !dir.exists()) return
                if (attempt < delays.size) {
                    runCatching { Thread.sleep(delays[attempt]) }
                }
            }
            if (dir.exists()) {
                AppLog.w(TAG, "临时登录目录暂未完全释放（将在下次启动时自动清扫）：${dir.name}")
            }
        }
    }
}
