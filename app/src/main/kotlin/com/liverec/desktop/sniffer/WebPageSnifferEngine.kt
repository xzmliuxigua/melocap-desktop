package com.liverec.desktop.sniffer

import com.liverec.desktop.core.Http
import com.liverec.desktop.data.Credentials
import com.liverec.desktop.platform.PlatformId
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONObject

class WebPageSnifferEngine(
    private val profileDirProvider: () -> File = { defaultBrowserProfileDir() },
    private val browserDetector: () -> DetectedChromiumBrowser? = { detectChromiumBrowser() },
    private val loopbackHttpClient: OkHttpClient = WebPageSnifferUtils.defaultLoopbackClient(),
    private val fallbackHttpClient: OkHttpClient = Http.client,
    private val credentialProvider: (PlatformId) -> String? = { Credentials.cookieFor(it) },
) {
    private val processLock = Any()
    @Volatile private var shuttingDown = false
    @Volatile private var activeProcess: Process? = null

    fun forceStopActiveProcess() {
        val proc = synchronized(processLock) {
            shuttingDown = true
            activeProcess.also { activeProcess = null }
        }
        if (proc != null) WebPageSnifferUtils.destroyProcessTree(proc, emptyList())
    }

    suspend fun sniffPage(
        rawUrl: String,
        showWindow: Boolean,
        onStatus: (String) -> Unit,
        onResourceCaptured: (CapturedResource, ByteArray?) -> Unit,
    ): String = sniffPageWithAuth(rawUrl, showWindow, onStatus, onResourceCaptured, onAuthState = {})

    internal suspend fun preparePageAuth(
        targetUrl: String,
        syncFromSettings: Boolean = true,
        command: suspend (String, JSONObject) -> JSONObject?,
    ): PageAuthState = WebPageSnifferUtils.preparePageAuth(
        targetUrl, if (syncFromSettings) credentialProvider else { _ -> null }, command,
    )

    internal suspend fun sniffPageWithAuth(
        rawUrl: String,
        showWindow: Boolean,
        onStatus: (String) -> Unit,
        onResourceCaptured: (CapturedResource, ByteArray?) -> Unit,
        onAuthState: (PageAuthState) -> Unit,
        loginPopup: Boolean = false,
        syncFromSettings: Boolean = true,
    ): String = withContext(Dispatchers.IO) {
        val targetUrl = validateWebPageUrl(rawUrl)
            ?: throw IllegalArgumentException("请输入合法的 http:// 或 https:// 网页地址（禁止包含账号密码或非网页协议）")
        val browser = browserDetector()
        if (browser == null) {
            if (loginPopup) throw IllegalStateException("弹窗登录需要安装 Edge 或 Chrome")
            onAuthState(PageAuthState("静态解析不使用浏览器登录态", true))
            onStatus("未检测到本机 Edge / Chrome，已自动切换静态网页解析模式…")
            val (items, err) = WebPageHtmlFallback.fetchStaticPageResourcesSuspend(
                targetUrl, fallbackHttpClient, Http.DESKTOP_UA,
            )
            if (err != null && items.isEmpty()) throw IllegalStateException(err)
            items.asReversed().forEach { onResourceCaptured(it, null) }
            return@withContext "静态解析完成，发现 ${items.size} 条媒体/文件链接（安装 Edge 或 Chrome 可支持动态网页抓包）"
        }

        val profileDir = profileDirProvider().apply { mkdirs() }
        val debugPort = WebPageSnifferUtils.allocateLoopbackPort()
        val allowedOrigin = "https://melocap-${UUID.randomUUID()}.invalid"
        val args = buildBrowserLaunchArgs(
            browser.executable.absolutePath, debugPort, allowedOrigin, profileDir, showWindow,
        )
        val process = synchronized(processLock) {
            if (shuttingDown) throw CancellationException("引擎已关闭")
            ProcessBuilder(args).redirectErrorStream(true).start().also { p -> activeProcess = p }
        }
        val drainThread = thread(isDaemon = true, name = "browser-output-$debugPort") {
            try {
                process.inputStream.use { stream ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (stream.read(buffer) != -1) {
                        // Discard browser diagnostics so the output pipe cannot fill up.
                    }
                }
            } catch (_: IOException) {
                // Terminating the process can close the pipe during a read.
            }
        }
        val eventScope = CoroutineScope(SupervisorJob(coroutineContext.job) + Dispatchers.IO)
        var cdpClient: WebPageCdpSession? = null
        try {
            val wsUrl = WebPageSnifferUtils.waitForBrowserWsUrl(loopbackHttpClient, debugPort, process)
                ?: throw IllegalStateException("${browser.name} 调试通道启动超时，请关闭可能占用的后台浏览器窗口后重试")
            val session = WebPageCdpSession(
                client = loopbackHttpClient,
                wsUrl = wsUrl,
                originHeader = allowedOrigin,
                scope = eventScope,
                pageHintUrl = targetUrl,
                disableHttpCache = !showWindow,
                onResourceCaptured = onResourceCaptured,
            )
            cdpClient = session
            session.connect()
            session.sendCommand("Browser.setDownloadBehavior", JSONObject().put("behavior", "deny"), timeoutMs = 2_000L)
            session.sendCommand(
                "Target.setAutoAttach",
                JSONObject()
                    .put("autoAttach", true)
                    .put("waitForDebuggerOnStart", false)
                    .put("flatten", true),
            )
            val primarySessionId = session.ensurePrimaryPageAttached()
                ?: throw IllegalStateException("未能连接到隔离浏览器标签页")
            session.enableDomainsForSession(primarySessionId)
            onAuthState(preparePageAuth(targetUrl, syncFromSettings) { method, params ->
                session.sendCommand(method, params, primarySessionId)
            })
            onStatus(
                if (loginPopup) LOGIN_PROMPT
                else if (showWindow) "正在独立窗口中打开目标网页，关闭窗口即可结束嗅探…"
                else "正在静默加载目标网页并捕获媒体资源…",
            )
            session.markNavigationStarted()
            val navRes = session.sendCommand(
                "Page.navigate", JSONObject().put("url", targetUrl),
                sessionId = primarySessionId, timeoutMs = 8_000L,
            ) ?: throw IllegalStateException("浏览器未确认打开目标网页，请重试")
            val navError = navRes.optString("errorText")
            if (navError.isNotBlank()) {
                if (!loginPopup && navError == "net::ERR_ABORTED") {
                    session.awaitPendingCaptures(timeoutMs = 1_200L)
                    if (session.capturedCount() > 0) {
                        return@withContext "已捕获目标直链资源（共 ${session.capturedCount()} 条，未写入浏览器默认下载目录）"
                    }
                }
                throw IllegalStateException("目标网页加载失败（$navError），请检查网址是否可访问")
            }

            if (!showWindow) {
                session.awaitPrimaryLoad(timeoutMs = 14_000L)
                // 尝试静音触发懒加载的 HTML5/MSE 播放器发出首段视频请求，并立即提取一次页面播放元数据
                session.evaluateScript(
                    primarySessionId,
                    "document.querySelectorAll('video').forEach(v => { try { v.muted = true; v.play().catch(()=>{}); } catch(_){} }); true;",
                )
                session.collectDomMediaAllPages(fallbackPageUrl = targetUrl)
                delay(1_200L)
                for (step in 1..3) {
                    if (!isActive || !process.isAlive || session.isClosed()) break
                    onStatus("页面已加载，正在自动滚动触发懒加载资源（$step/3）…")
                    session.evaluateScript(
                        primarySessionId,
                        "window.scrollBy(0, Math.max(640, Math.floor(window.innerHeight * 0.85))); true;",
                    )
                    if (step == 1) {
                        session.evaluateScript(
                            primarySessionId,
                            "document.querySelectorAll('video').forEach(v => { try { v.muted = true; v.play().catch(()=>{}); } catch(_){} }); true;",
                        )
                    }
                    delay(800L)
                }
                if (isActive && process.isAlive && !session.isClosed()) {
                    onStatus("正在执行页面 DOM 媒体补漏与缩略图收尾…")
                    session.collectDomMediaAllPages(fallbackPageUrl = targetUrl)
                    session.awaitPendingCaptures(timeoutMs = 2_000L)
                }
                "单页静默抓包已完成（本次共捕获 ${session.capturedCount()} 条资源，系统代理未受影响）"
            } else {
                var tick = 0
                var emptyPageTicks = 0
                while (isActive && process.isAlive && !session.isClosed()) {
                    delay(1_000L)
                    tick++
                    emptyPageTicks = if (session.hasNoOpenPages()) emptyPageTicks + 1 else 0
                    if (emptyPageTicks >= 2) break
                    if (tick == 3 || tick % 6 == 0) {
                        try {
                            session.collectDomMediaAllPages(fallbackPageUrl = targetUrl)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Exception) {
                            // A tab may close during collection.
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                if (loginPopup && !session.hasNoOpenPages() &&
                    !(process.waitFor(1500, TimeUnit.MILLISECONDS) && process.exitValue() == 0)
                ) throw IllegalStateException("弹窗浏览器异常断开，未执行自动重抓")
                "独立窗口浏览嗅探已结束（累计捕获 ${session.capturedCount()} 条资源）"
            }
        } catch (ce: CancellationException) {
            throw ce
        } finally {
            val snapshotDescendants = runCatching {
                process.toHandle().descendants().use { it.toList() }
            }.getOrDefault(emptyList())
            runCatching { eventScope.cancel() }
            withContext(NonCancellable) { runCatching { cdpClient?.gracefulCloseBrowser() } }
            runCatching { cdpClient?.closeSocket() }
            try {
                WebPageSnifferUtils.destroyProcessTree(process, snapshotDescendants)
            } finally {
                synchronized(processLock) { if (activeProcess === process) activeProcess = null }
                runCatching { drainThread.join(500L) }
            }
        }
    }

    companion object {
        internal const val LOGIN_PROMPT = "请在弹出窗口完成登录（或切至高清晰度），关闭窗口后将自动用最新登录态重抓…"

        fun defaultBrowserProfileDir(): File = WebPageSnifferUtils.defaultBrowserProfileDir()

        fun extractFirstHttpUrl(rawText: String): String? = WebPageSnifferUtils.extractFirstHttpUrl(rawText)

        fun validateWebPageUrl(rawUrl: String): String? = WebPageSnifferUtils.validateWebPageUrl(rawUrl)

        internal fun safeFallbackReferer(documentUrl: String?, targetUrl: String): String? =
            WebPageSnifferUtils.safeFallbackReferer(documentUrl, targetUrl)

        fun detectChromiumBrowser(): DetectedChromiumBrowser? = WebPageSnifferUtils.detectChromiumBrowser()

        internal fun buildBrowserLaunchArgs(
            executablePath: String,
            debugPort: Int,
            allowedOrigin: String,
            profileDir: File,
            showWindow: Boolean,
        ): List<String> = WebPageSnifferUtils.buildBrowserLaunchArgs(
            executablePath, debugPort, allowedOrigin, profileDir, showWindow,
        )

        internal fun headerIgnoreCase(headers: JSONObject?, name: String): String? =
            WebPageSnifferUtils.headerIgnoreCase(headers, name)

        internal fun sanitizeCookieToken(raw: String): String = WebPageSnifferUtils.sanitizeCookieToken(raw)

        internal fun destroyProcessTree(process: Process, extraDescendants: List<ProcessHandle> = emptyList()) {
            WebPageSnifferUtils.destroyProcessTree(process, extraDescendants)
        }
    }
}
