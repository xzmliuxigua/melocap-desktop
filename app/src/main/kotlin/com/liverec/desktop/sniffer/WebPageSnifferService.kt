package com.liverec.desktop.sniffer

import androidx.compose.ui.graphics.ImageBitmap
import com.liverec.desktop.core.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class WebPageSnifferUiState(
    val running: Boolean = false,
    val clearingProfile: Boolean = false,
    val showWindow: Boolean = false,
    val activeUrl: String = "",
    val detectedBrowserName: String? = null,
    val resources: List<CapturedResource> = emptyList(),
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val authStatusHint: String? = null,
    val isGuestSession: Boolean = false,
)

/**
 * 「指定单个网页精准嗅探」编排单例：
 * - 与全局代理嗅探（[ChannelsSnifferService]）彻底解耦，绝不触碰 Windows 系统代理与根证书；
 * - 管理隔离浏览器单页抓包会话、结果去重列表、有界缩略图缓存与独立浏览器缓存清理；
 * - 通过 [operationGen] 代际号防并发启停竞态，退出软件时由 [shutdown] 彻底清理子进程树。
 */
object WebPageSnifferService {

    private const val TAG = "WebPageSnifferService"
    private const val MAX_CAPTURED_RESOURCES = 200
    private const val MAX_PREVIEW_THUMBNAILS = 60

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val engine = WebPageSnifferEngine()
    private val operationGen = AtomicLong(0L)
    private val clearGen = AtomicLong(0L)
    private val profileMutex = Mutex()
    private val thumbDecodeSemaphore = Semaphore(2)
    private val pendingThumbDecodes = AtomicInteger(0)
    private val sizeProbeCoordinator = SnifferSizeProbeCoordinator(
        scope = scope,
        currentGeneration = { clearGen.get() },
        isShuttingDown = { shuttingDown },
        onSizeResolved = { key, size -> updateResourceSize(key, size, overwriteExisting = false) },
    )

    private val jobLock = Any()

    @Volatile
    private var shuttingDown = false

    @Volatile
    private var activeJob: Job? = null

    private val _state = MutableStateFlow(WebPageSnifferUiState())
    val state: StateFlow<WebPageSnifferUiState> = _state.asStateFlow()

    private val _thumbnails = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())
    val thumbnails: StateFlow<Map<String, ImageBitmap>> = _thumbnails.asStateFlow()

    fun refreshBrowserStatus() {
        if (shuttingDown) return
        scope.launch {
            val detected = runCatching { WebPageSnifferEngine.detectChromiumBrowser() }.getOrNull()
            _state.update { it.copy(detectedBrowserName = detected?.name) }
        }
    }

    fun setShowWindow(show: Boolean) {
        _state.update { it.copy(showWindow = show) }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    fun startSniff(rawUrl: String, showWindow: Boolean = _state.value.showWindow, clearPrevious: Boolean = true) {
        startSession(rawUrl, showWindow, clearPrevious, loginAndRetry = false)
    }

    fun loginAndResniff(rawUrl: String) {
        startSession(rawUrl, showWindow = true, clearPrevious = true, loginAndRetry = true)
    }

    private fun startSession(rawUrl: String, showWindow: Boolean, clearPrevious: Boolean, loginAndRetry: Boolean) {
        synchronized(jobLock) {
            if (shuttingDown) return
            val validUrl = WebPageSnifferEngine.validateWebPageUrl(rawUrl)
            if (validUrl == null) {
                _state.update {
                    it.copy(
                        errorMessage = "请输入合法的 http:// 或 https:// 网页地址（视频号直播请切到「实时嗅探」标签）",
                        statusMessage = null,
                    )
                }
                return
            }

            val gen = operationGen.incrementAndGet()
            activeJob?.cancel()

            if (clearPrevious) {
                clearGen.incrementAndGet()
                sizeProbeCoordinator.reset()
                _thumbnails.value = emptyMap()
            }

            _state.update {
                it.copy(
                    running = true,
                    showWindow = showWindow,
                    activeUrl = validUrl,
                    resources = if (clearPrevious) emptyList() else it.resources,
                    statusMessage = if (loginAndRetry) WebPageSnifferEngine.LOGIN_PROMPT else "正在准备隔离单页嗅探环境…",
                    errorMessage = null,
                    authStatusHint = null,
                    isGuestSession = false,
                )
            }

            activeJob = scope.launch {
                try {
                    ChannelsSnifferService.stopListeningAndAwait()
                    if (operationGen.get() != gen || shuttingDown) return@launch

                    // 所有嗅探会话与缓存清理共用同一把锁，确保浏览器配置目录不会被并发访问。
                    val summary = profileMutex.withLock {
                        if (operationGen.get() != gen || shuttingDown) return@withLock null
                        suspend fun pass(visible: Boolean, loginPopup: Boolean, syncFromSettings: Boolean) = engine.sniffPageWithAuth(
                            rawUrl = validUrl,
                            showWindow = visible,
                            loginPopup = loginPopup,
                            syncFromSettings = syncFromSettings,
                            onAuthState = { auth ->
                                synchronized(jobLock) {
                                    if (operationGen.get() == gen && !shuttingDown) {
                                        _state.update { it.copy(authStatusHint = auth.hint, isGuestSession = auth.isGuestSession) }
                                    }
                                }
                            },
                            onStatus = { msg ->
                                synchronized(jobLock) {
                                    if (operationGen.get() == gen && !shuttingDown) {
                                        _state.update { it.copy(statusMessage = msg) }
                                    }
                                }
                            },
                            onResourceCaptured = { resource, previewBytes ->
                                synchronized(jobLock) {
                                    if (operationGen.get() == gen && !shuttingDown) {
                                        recordCapturedResource(resource, previewBytes)
                                    }
                                }
                            },
                        )
                        val first = pass(showWindow, loginAndRetry, syncFromSettings = true)
                        if (!loginAndRetry) return@withLock first
                        currentCoroutineContext().ensureActive()
                        synchronized(jobLock) {
                            if (operationGen.get() != gen || shuttingDown) return@withLock null
                            _state.update { it.copy(showWindow = false, statusMessage = "窗口已关闭，正在用最新登录态静默重抓…") }
                        }
                        // The preceding popup may have deliberately switched accounts or logged out.
                        pass(visible = false, loginPopup = false, syncFromSettings = false)
                    } ?: return@launch

                    synchronized(jobLock) {
                        if (operationGen.get() == gen && !shuttingDown) {
                            _state.update { cur ->
                                val finalSummary = if (
                                    summary.contains("静态解析完成") ||
                                    summary.contains("已捕获目标直链资源")
                                ) {
                                    summary
                                } else {
                                    "指定网页嗅探完成（已捕获 ${cur.resources.size} 条资源）"
                                }
                                cur.copy(
                                    running = false,
                                    statusMessage = finalSummary,
                                    errorMessage = null,
                                )
                            }
                        }
                    }
                } catch (_: CancellationException) {
                    synchronized(jobLock) {
                        if (operationGen.get() == gen && !shuttingDown) {
                            _state.update {
                                it.copy(
                                    running = false,
                                    statusMessage = "已停止指定网页嗅探（已捕获 ${it.resources.size} 条资源）",
                                )
                            }
                        }
                    }
                } catch (e: Exception) {
                    AppLog.w(TAG, "单页嗅探失败：${e.message}")
                    synchronized(jobLock) {
                        if (operationGen.get() == gen && !shuttingDown) {
                            _state.update {
                                it.copy(
                                    running = false,
                                    statusMessage = null,
                                    errorMessage = e.message ?: "网页嗅探失败",
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    fun stopSniff() {
        synchronized(jobLock) {
            operationGen.incrementAndGet()
            activeJob?.cancel()
            activeJob = null
            _state.update {
                if (it.running) {
                    it.copy(
                        running = false,
                        statusMessage = "已停止指定网页嗅探（已捕获 ${it.resources.size} 条资源）",
                    )
                } else it
            }
        }
    }

    fun clearCaptured() {
        clearGen.incrementAndGet()
        sizeProbeCoordinator.reset()
        _state.update { it.copy(resources = emptyList()) }
        _thumbnails.value = emptyMap()
    }

    /** 将缩略图解码、下载完成或后台探测确认的文件大小原地回写到已捕获列表。 */
    fun updateResourceSize(dedupKey: String, sizeBytes: Long, overwriteExisting: Boolean = false) {
        if (shuttingDown || sizeBytes <= 0L) return
        _state.update { current ->
            val updated = SnifferClassifier.backfillSize(current.resources, dedupKey, sizeBytes, overwriteExisting)
            if (updated === current.resources) current else current.copy(resources = updated)
        }
    }

    fun clearBrowserProfile() {
        synchronized(jobLock) {
            if (shuttingDown || _state.value.clearingProfile) return
            if (_state.value.running) {
                _state.update {
                    it.copy(errorMessage = "请先停止当前网页嗅探，再清理独立浏览器缓存与登录态")
                }
                return
            }

            val gen = operationGen.get()
            _state.update { it.copy(clearingProfile = true) }

            scope.launch {
                try {
                    profileMutex.withLock {
                        if (shuttingDown || _state.value.running || operationGen.get() != gen) {
                            return@withLock
                        }

                        val dir = WebPageSnifferEngine.defaultBrowserProfileDir()
                        var ok = runCatching {
                            if (dir.exists()) dir.deleteRecursively() else true
                        }.getOrDefault(false)
                        if (!ok && dir.exists()) {
                            delay(350L)
                            ok = runCatching { dir.deleteRecursively() }.getOrDefault(false)
                        }
                        runCatching { SnifferImageRepository.shared.clearPrivateCache() }

                        synchronized(jobLock) {
                            if (!shuttingDown && operationGen.get() == gen) {
                                _state.update {
                                    if (ok) {
                                        it.copy(
                                            statusMessage = "已清理单页嗅探独立浏览器缓存与登录状态",
                                            errorMessage = null,
                                            authStatusHint = null,
                                            isGuestSession = false,
                                        )
                                    } else {
                                        it.copy(errorMessage = "部分浏览器缓存文件仍被占用，请稍后重试")
                                    }
                                }
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.w(TAG, "清理单页嗅探浏览器缓存失败：${e.message}")
                    synchronized(jobLock) {
                        if (!shuttingDown && operationGen.get() == gen) {
                            _state.update {
                                it.copy(errorMessage = e.message ?: "清理独立浏览器缓存与登录态失败")
                            }
                        }
                    }
                } finally {
                    _state.update { it.copy(clearingProfile = false) }
                }
            }
        }
    }

    fun shutdown() {
        synchronized(jobLock) {
            shuttingDown = true
            operationGen.incrementAndGet()
            clearGen.incrementAndGet()
            runCatching { activeJob?.cancel() }
            activeJob = null
        }
        runCatching { engine.forceStopActiveProcess() }
        sizeProbeCoordinator.reset()
        _thumbnails.value = emptyMap()
        _state.update { it.copy(running = false, clearingProfile = false) }
        runCatching { scope.cancel() }
    }

    private fun recordCapturedResource(resource: CapturedResource, previewBytes: ByteArray?) {
        val captureClearGen = clearGen.get()
        AppLog.i(TAG, "单页捕获 [${resource.kind.label}/${resource.formatBadge}] ${resource.host} (${resource.suggestedFilename})")
        var retainedResource: CapturedResource? = null
        _state.update { current ->
            val updated = SnifferClassifier.insertWithCap(
                existing = current.resources,
                incoming = resource,
                maxCount = MAX_CAPTURED_RESOURCES,
                merge = { existing, incoming -> existing.mergeWebCapture(incoming) },
            )
            retainedResource = updated.firstOrNull { it.dedupKey == resource.dedupKey }
            current.copy(resources = updated)
        }
        val toProbe = retainedResource
        if (toProbe != null && toProbe.kind != SnifferResourceKind.LIVE && toProbe.contentLength <= 0L && !shuttingDown) {
            sizeProbeCoordinator.enqueueIfNeeded(toProbe, captureClearGen)
        }
        if (previewBytes != null && previewBytes.isNotEmpty() && !shuttingDown) {
            if (pendingThumbDecodes.incrementAndGet() > MAX_PREVIEW_THUMBNAILS) {
                pendingThumbDecodes.decrementAndGet()
                return
            }
            scope.launch {
                try {
                    thumbDecodeSemaphore.withPermit {
                        if (shuttingDown || clearGen.get() != captureClearGen) return@withPermit
                        val bmp = ChannelsSnifferService.decodeThumbnailBitmap(previewBytes) ?: return@withPermit
                        if (shuttingDown || clearGen.get() != captureClearGen) return@withPermit
                        _thumbnails.update { current ->
                            if (shuttingDown || clearGen.get() != captureClearGen) return@update current
                            val next = LinkedHashMap<String, ImageBitmap>(current.size + 1)
                            next[resource.dedupKey] = bmp
                            for ((k, v) in current) {
                                if (k == resource.dedupKey) continue
                                if (next.size >= MAX_PREVIEW_THUMBNAILS) break
                                next[k] = v
                            }
                            next
                        }
                    }
                } finally {
                    pendingThumbDecodes.decrementAndGet()
                }
            }
        }
    }
}
