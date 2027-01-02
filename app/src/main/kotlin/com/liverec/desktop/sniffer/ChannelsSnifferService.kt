package com.liverec.desktop.sniffer

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.liverec.desktop.core.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

data class ChannelsSnifferUiState(
    val running: Boolean = false,
    val listenPort: Int = 0,
    val caInstalled: Boolean = false,
    val caCertPath: String = "",
    val captureScope: SnifferCaptureScope = SnifferCaptureScope.ALL_MEDIA,
    val upstreamProxySummary: String? = null,
    val resources: List<CapturedResource> = emptyList(),
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val busy: Boolean = false,
    val certBusy: Boolean = false,
)

/**
 * 全能资源嗅探与视频号监听服务编排单例：
 * - 管理本机根证书、Windows 系统代理 4 重兜底备份还原与本地选择性嗅探代理；
 * - 实时汇总直播流 / 视频 / 音频 / 图片 / 文件（上限 200 条）及图片缩略图（上限 60 张，有界并发与防解压炸弹校验）；
 * - 通过 `operationGen` 代际号、`certInFlight` 独立证书锁与 `shuttingDown` 彻底消除启停/切模式/卸载/退出竞态。
 */
object ChannelsSnifferService {

    private const val TAG = "ChannelsSnifferService"
    private const val MAX_CAPTURED_RESOURCES = 200
    private const val MAX_PREVIEW_THUMBNAILS = 60
    private const val MAX_THUMB_PX = 128
    private const val MAX_DECODE_SIDE_PX = 8192
    private const val MAX_DECODE_PIXELS = 36_000_000L

    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val caAuthority = LocalCaAuthority()
    private val proxyManager = WindowsSystemProxyManager()
    private val operationGen = AtomicLong(0L)
    private val clearGen = AtomicLong(0L)
    private val certInFlight = AtomicBoolean(false)
    private val thumbDecodeSemaphore = Semaphore(2)
    private val pendingThumbDecodes = AtomicInteger(0)
    private val sizeProbeCoordinator = SnifferSizeProbeCoordinator(
        scope = scope,
        currentGeneration = { clearGen.get() },
        isShuttingDown = { shuttingDown },
        onSizeResolved = { key, size -> updateResourceSize(key, size, overwriteExisting = false) },
    )

    @Volatile
    private var shuttingDown = false

    @Volatile
    private var activeProxy: ChannelsSnifferProxy? = null

    private val _state = MutableStateFlow(ChannelsSnifferUiState())
    val state: StateFlow<ChannelsSnifferUiState> = _state.asStateFlow()

    private val _thumbnails = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())
    val thumbnails: StateFlow<Map<String, ImageBitmap>> = _thumbnails.asStateFlow()

    /** 启动阶段检查上次是否异常退出遗留了系统代理备份，若有则立刻还原。 */
    fun recoverProxyOnStartup() {
        runCatching {
            if (proxyManager.restoreBackupIfPresent()) {
                AppLog.i(TAG, "启动自检：已自动恢复上次未正常退出遗留的系统代理配置")
            }
        }.onFailure { e ->
            AppLog.w(TAG, "启动自检恢复系统代理失败：${e.message}")
        }
    }

    fun refreshCertStatus() {
        if (shuttingDown) return
        scope.launch {
            runCatching {
                caAuthority.ensureCaLoaded()
                val trusted = caAuthority.isTrustedInWindowsRoot()
                _state.update {
                    it.copy(
                        caInstalled = trusted,
                        caCertPath = caAuthority.caCertFile().absolutePath,
                    )
                }
            }.onFailure { e ->
                AppLog.w(TAG, "检查根证书状态失败：${e.message}")
                _state.update { it.copy(errorMessage = "初始化本机证书失败：${e.message}") }
            }
        }
    }

    fun installCertificate() {
        if (shuttingDown || !certInFlight.compareAndSet(false, true)) return
        _state.update {
            it.copy(
                certBusy = true,
                errorMessage = null,
                statusMessage = "请在弹出的 Windows 安全确认框中点击「是」…",
            )
        }
        scope.launch {
            try {
                val (ok, msg) = caAuthority.installToWindowsUserRoot()
                val trusted = ok || caAuthority.isTrustedInWindowsRoot()
                if (trusted) {
                    activeProxy?.clearBypassedHosts()
                }
                _state.update {
                    it.copy(
                        certBusy = false,
                        caInstalled = trusted,
                        caCertPath = caAuthority.caCertFile().absolutePath,
                        statusMessage = if (ok) msg else null,
                        errorMessage = if (ok) null else msg,
                    )
                }
            } finally {
                certInFlight.set(false)
                _state.update { if (it.certBusy) it.copy(certBusy = false) else it }
            }
        }
    }

    fun uninstallCertificate() {
        if (shuttingDown || !certInFlight.compareAndSet(false, true)) return
        if (_state.value.running) {
            stopListening()
        }
        _state.update { it.copy(certBusy = true, errorMessage = null, statusMessage = "正在移除本机抓流根证书…") }
        scope.launch {
            try {
                val (ok, msg) = caAuthority.uninstallFromWindowsUserRoot()
                _state.update {
                    it.copy(
                        certBusy = false,
                        caInstalled = caAuthority.isTrustedInWindowsRoot(),
                        statusMessage = if (ok) msg else null,
                        errorMessage = if (ok) null else msg,
                    )
                }
            } finally {
                certInFlight.set(false)
                _state.update { if (it.certBusy) it.copy(certBusy = false) else it }
            }
        }
    }

    fun setCaptureScope(captureScope: SnifferCaptureScope) {
        if (shuttingDown) return
        val wasRunning = _state.value.running
        _state.update { it.copy(captureScope = captureScope) }
        if (wasRunning) {
            startListening(captureScope = captureScope)
        }
    }

    /** 将缩略图解码、下载完成或后台探测确认的文件大小原地回写到已捕获列表。 */
    fun updateResourceSize(dedupKey: String, sizeBytes: Long, overwriteExisting: Boolean = false) {
        if (shuttingDown || sizeBytes <= 0L) return
        _state.update { current ->
            val updated = SnifferClassifier.backfillSize(current.resources, dedupKey, sizeBytes, overwriteExisting)
            if (updated === current.resources) current else current.copy(resources = updated)
        }
    }

    fun clearCaptured() {
        clearGen.incrementAndGet()
        sizeProbeCoordinator.reset()
        _state.update { it.copy(resources = emptyList()) }
        _thumbnails.value = emptyMap()
    }

    fun startListening(captureScope: SnifferCaptureScope = _state.value.captureScope) {
        if (shuttingDown) return
        val gen = operationGen.incrementAndGet()
        _state.update { it.copy(busy = true, errorMessage = null, captureScope = captureScope) }

        scope.launch {
            synchronized(lock) {
                if (shuttingDown || operationGen.get() != gen) {
                    return@synchronized
                }

                stopProxyLocked(restoreSystemProxy = false)
                try {
                    caAuthority.ensureCaLoaded()
                    val trusted = caAuthority.isTrustedInWindowsRoot()
                    if (shuttingDown || operationGen.get() != gen) {
                        stopProxyLocked(restoreSystemProxy = true)
                        return@synchronized
                    }

                    val preSnapshot = proxyManager.peekOriginalSnapshot()
                    val preUpstream = WindowsSystemProxyManager.parseUpstream(preSnapshot, selfPort = -1)

                    val proxy = ChannelsSnifferProxy(
                        caAuthority = caAuthority,
                        upstreamProxy = preUpstream,
                        captureScope = captureScope,
                        bindPort = 0,
                        onResourceCaptured = ::recordCapturedResource,
                    )
                    val port = proxy.start()

                    if (shuttingDown || operationGen.get() != gen) {
                        runCatching { proxy.stop() }
                        stopProxyLocked(restoreSystemProxy = true)
                        return@synchronized
                    }

                    activeProxy = proxy
                    val upstreamAfterBackup = try {
                        proxyManager.enableLocalProxy(port)
                    } catch (e: Exception) {
                        stopProxyLocked(restoreSystemProxy = true)
                        throw e
                    }

                    // 关键防竞态：enableLocalProxy 期间若已被停机/关窗/退出，立即回滚并绝不回写 running=true
                    if (shuttingDown || operationGen.get() != gen) {
                        stopProxyLocked(restoreSystemProxy = true)
                        return@synchronized
                    }

                    val effectiveUpstream = upstreamAfterBackup ?: preUpstream
                    val tip = buildString {
                        append("正在监听 127.0.0.1:$port（${captureScope.label}）")
                        if (!trusted) {
                            append(" · 未安装本机证书时仅捕获 HTTP，请先点击右上角安装证书")
                        }
                    }
                    _state.update {
                        it.copy(
                            running = true,
                            listenPort = port,
                            caInstalled = trusted,
                            caCertPath = caAuthority.caCertFile().absolutePath,
                            upstreamProxySummary = effectiveUpstream?.displayAddress,
                            statusMessage = tip,
                            errorMessage = null,
                            busy = false,
                        )
                    }
                } catch (e: Exception) {
                    AppLog.w(TAG, "启动资源嗅探失败：${e.message}", e)
                    stopProxyLocked(restoreSystemProxy = true)
                    if (!shuttingDown && operationGen.get() == gen) {
                        _state.update {
                            it.copy(
                                running = false,
                                listenPort = 0,
                                busy = false,
                                errorMessage = "启动监听失败：${e.message}",
                            )
                        }
                    }
                }
            }
        }
    }

    /** 立即作废在途启动并异步停机还原代理，绝不阻塞 UI 主线程。 */
    fun stopListening() {
        val gen = operationGen.incrementAndGet()
        val hadActivity = activeProxy != null || _state.value.running || _state.value.busy
        if (hadActivity) {
            _state.update {
                it.copy(
                    running = false,
                    listenPort = 0,
                    upstreamProxySummary = null,
                    busy = false,
                    statusMessage = if (it.running) "已停止嗅探并恢复原系统代理" else it.statusMessage,
                )
            }
        }
        scope.launch {
            synchronized(lock) {
                if (operationGen.get() != gen) return@synchronized
                stopProxyLocked(restoreSystemProxy = true)
                _state.update {
                    it.copy(
                        running = false,
                        listenPort = 0,
                        upstreamProxySummary = null,
                        busy = false,
                    )
                }
            }
        }
    }

    /** 停止监听并等待系统代理还原完成，避免启动 Chromium 时仍使用本地嗅探代理。 */
    suspend fun stopListeningAndAwait() {
        val hadActivity = activeProxy != null || _state.value.running || _state.value.busy
        if (!hadActivity) return
        val gen = operationGen.incrementAndGet()
        _state.update {
            it.copy(
                running = false,
                listenPort = 0,
                upstreamProxySummary = null,
                busy = false,
                statusMessage = if (it.running) "已停止嗅探并恢复原系统代理" else it.statusMessage,
            )
        }
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                if (operationGen.get() != gen) return@synchronized
                stopProxyLocked(restoreSystemProxy = true)
                _state.update {
                    it.copy(
                        running = false,
                        listenPort = 0,
                        upstreamProxySummary = null,
                        busy = false,
                    )
                }
            }
        }
    }

    /** 应用退出时同步清理监听、还原系统代理并取消残留嗅探下载进程。 */
    fun shutdownAndRestoreProxy() {
        shuttingDown = true
        operationGen.incrementAndGet()
        clearGen.incrementAndGet()
        synchronized(lock) {
            stopProxyLocked(restoreSystemProxy = true)
            _state.update {
                it.copy(
                    running = false,
                    listenPort = 0,
                    upstreamProxySummary = null,
                    busy = false,
                    certBusy = false,
                )
            }
            _thumbnails.value = emptyMap()
        }
        runCatching { WebPageSnifferService.shutdown() }
        runCatching { SnifferDownloadManager.shared.cancelAll() }
        runCatching { SnifferImageRepository.clearPrivateCacheIfInitialized() }
        sizeProbeCoordinator.reset()
        runCatching { scope.cancel() }
    }

    private fun stopProxyLocked(restoreSystemProxy: Boolean) {
        runCatching { activeProxy?.stop() }
        activeProxy = null
        if (restoreSystemProxy) {
            runCatching { proxyManager.restoreBackupIfPresent() }
        }
    }

    private fun recordCapturedResource(resource: CapturedResource, previewBytes: ByteArray?) {
        val captureClearGen = clearGen.get()
        AppLog.i(TAG, "捕获资源 [${resource.kind.label}/${resource.formatBadge}] ${resource.host} (${resource.suggestedFilename})")
        var retainedResource: CapturedResource? = null
        _state.update { current ->
            val updated = SnifferClassifier.insertWithCap(
                existing = current.resources,
                incoming = resource,
                maxCount = MAX_CAPTURED_RESOURCES,
                merge = { existing, incoming -> existing.mergeProxyCapture(incoming) },
            )
            retainedResource = updated.firstOrNull { it.dedupKey == resource.dedupKey }
            current.copy(resources = updated)
        }
        val toProbe = retainedResource
        if (toProbe != null && toProbe.kind != SnifferResourceKind.LIVE && toProbe.contentLength <= 0L && !shuttingDown) {
            sizeProbeCoordinator.enqueueIfNeeded(toProbe, captureClearGen)
        }
        if (previewBytes != null && previewBytes.isNotEmpty() && !shuttingDown) {
            if (pendingThumbDecodes.incrementAndGet() <= MAX_PREVIEW_THUMBNAILS) {
                scope.launch {
                    try {
                        thumbDecodeSemaphore.withPermit {
                            if (shuttingDown || clearGen.get() != captureClearGen) return@withPermit
                            val bmp = decodeThumbnailBitmap(previewBytes) ?: return@withPermit
                            if (shuttingDown || clearGen.get() != captureClearGen) return@withPermit
                            _thumbnails.update { current ->
                                if (clearGen.get() != captureClearGen) return@update current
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
            } else {
                pendingThumbDecodes.decrementAndGet()
            }
        }
    }

    internal fun decodeThumbnailBitmap(bytes: ByteArray): ImageBitmap? {
        val skiaThumbnail = runCatching {
            val raw = SkiaImage.makeFromEncoded(bytes)
            try {
                val w = raw.width
                val h = raw.height
                if (w <= 0 || h <= 0) return@runCatching null
                // 防解压炸弹（如超小 PNG 解码出 20000x20000 耗尽本地内存）
                if (w > MAX_DECODE_SIDE_PX || h > MAX_DECODE_SIDE_PX || w.toLong() * h.toLong() > MAX_DECODE_PIXELS) {
                    return@runCatching null
                }
                if (w <= MAX_THUMB_PX && h <= MAX_THUMB_PX) {
                    return@runCatching raw.toComposeImageBitmap()
                }
                val scale = MAX_THUMB_PX.toFloat() / maxOf(w, h).toFloat()
                val dstW = (w * scale).roundToInt().coerceIn(1, MAX_THUMB_PX)
                val dstH = (h * scale).roundToInt().coerceIn(1, MAX_THUMB_PX)
                Surface.makeRasterN32Premul(dstW, dstH).use { surface ->
                    surface.canvas.drawImageRect(
                        raw,
                        Rect.makeWH(w.toFloat(), h.toFloat()),
                        Rect.makeWH(dstW.toFloat(), dstH.toFloat()),
                        SamplingMode.MITCHELL,
                        null,
                        true,
                    )
                    surface.makeImageSnapshot().use { resized ->
                        resized.toComposeImageBitmap()
                    }
                }
            } finally {
                raw.close()
            }
        }.getOrNull()
        if (skiaThumbnail != null || detectIsoBmffImageFormat(bytes) == null) return skiaThumbnail
        return SnifferImageRepository.shared.decodeInlineThumbnail(bytes, MAX_THUMB_PX)
    }
}
