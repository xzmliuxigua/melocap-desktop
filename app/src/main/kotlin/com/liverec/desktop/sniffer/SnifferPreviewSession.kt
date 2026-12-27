package com.liverec.desktop.sniffer

import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.player.ManagedSkiaFrame
import com.liverec.desktop.player.MediaInput
import com.liverec.desktop.player.PlaybackController
import com.liverec.desktop.player.PlaybackPhase
import com.liverec.desktop.player.PlayerState
import com.liverec.desktop.postprocess.FFmpegEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 嗅探媒体预览会话：统一封装「优先本地已下载文件 / 远程隔离媒体网关直连」的播放生命周期，
 * 确保关闭时确定性释放解码子进程、网关套接字与协程，绝不干扰后台 [SnifferDownloadManager] 下载任务。
 */
class SnifferPreviewSession private constructor(
    val resource: CapturedResource,
    val localFile: File?,
    val mediaInput: MediaInput,
    val controller: PlaybackController,
    private val gateway: SnifferMediaGateway?,
    private val registeredEntryIds: List<String>,
) : AutoCloseable {

    private val closed = AtomicBoolean(false)
    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var autoPlayJob: Job? = null

    val isUsingLocalFile: Boolean get() = localFile != null
    val state: StateFlow<PlayerState> get() = controller.state
    val frame: StateFlow<ManagedSkiaFrame?> get() = controller.frame

    fun start(autoPlay: Boolean = true) {
        synchronized(lock) {
            if (closed.get()) return
            autoPlayJob?.cancel()
            autoPlayJob = null
            controller.open()
            if (autoPlay && !closed.get()) {
                autoPlayJob = scope.launch {
                    val thisJob = coroutineContext[Job]
                    val settled = controller.state.first {
                        it.phase != PlaybackPhase.PREPARING && it.phase != PlaybackPhase.IDLE
                    }
                    if (settled.phase == PlaybackPhase.PAUSED) {
                        synchronized(lock) {
                            // 取消不会抢占已离开挂起点的任务；只允许本次 start 开播。
                            if (autoPlayJob === thisJob && !closed.get()) controller.playOnInitialPause()
                        }
                    }
                }
            }
        }
    }

    fun retry() {
        if (!closed.get()) {
            start(autoPlay = true)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val jobToCancel = synchronized(lock) {
            val current = autoPlayJob
            autoPlayJob = null
            current
        }
        jobToCancel?.cancel()
        scope.cancel()
        runCatching { controller.close() }
        gateway?.let { gw ->
            registeredEntryIds.forEach { entryId ->
                runCatching { gw.unregister(entryId) }
            }
            runCatching { gw.close() }
        }
    }

    companion object {
        fun isMediaPreviewable(kind: SnifferResourceKind): Boolean =
            kind == SnifferResourceKind.VIDEO ||
                kind == SnifferResourceKind.AUDIO ||
                kind == SnifferResourceKind.LIVE

        fun open(
            resource: CapturedResource,
            localFile: File? = null,
            ffmpegPath: String = FFmpegEngine.resolveFfmpegPath(
                MonitorHost.currentConfigOrNull()?.ffmpegPath.orEmpty(),
            ),
            allowLoopbackUpstreamForTest: Boolean = false,
        ): SnifferPreviewSession {
            val usableLocal = localFile?.takeIf { it.isFile && it.length() > 0L }
            if (usableLocal != null) {
                val input = MediaInput.LocalFile(usableLocal)
                val controller = PlaybackController.forMediaInput(ffmpegPath, input)
                return SnifferPreviewSession(
                    resource = resource,
                    localFile = usableLocal,
                    mediaInput = input,
                    controller = controller,
                    gateway = null,
                    registeredEntryIds = emptyList(),
                )
            }

            val gateway = SnifferMediaGateway(allowLoopbackUpstream = allowLoopbackUpstreamForTest)
            return try {
                val audioCtx = resource.toCompanionAudioRequestContext()
                val input: MediaInput
                val registeredIds: List<String>
                if (audioCtx != null) {
                    val videoEndpoint = gateway.register(
                        context = resource.toVideoRequestContext(),
                        hintExtension = resource.extension.ifBlank { "mp4" },
                    )
                    val audioEndpoint = gateway.register(
                        context = audioCtx,
                        hintExtension = "m4a",
                    )
                    input = MediaInput.RemoteDash(
                        videoUrl = videoEndpoint.localUrl,
                        audioUrl = audioEndpoint.localUrl,
                        displayName = resource.suggestedFilename,
                    )
                    registeredIds = listOf(videoEndpoint.entryId, audioEndpoint.entryId)
                } else {
                    val endpoint = gateway.register(
                        context = resource.toVideoRequestContext(),
                        hintExtension = resource.extension.ifBlank { null },
                    )
                    input = MediaInput.RemoteSingle(
                        url = endpoint.localUrl,
                        displayName = resource.suggestedFilename,
                        isLive = resource.kind == SnifferResourceKind.LIVE,
                    )
                    registeredIds = listOf(endpoint.entryId)
                }
                val controller = PlaybackController.forMediaInput(ffmpegPath, input)
                SnifferPreviewSession(
                    resource = resource,
                    localFile = null,
                    mediaInput = input,
                    controller = controller,
                    gateway = gateway,
                    registeredEntryIds = registeredIds,
                )
            } catch (t: Throwable) {
                runCatching { gateway.close() }
                throw t
            }
        }

        fun friendlyPreviewError(rawError: String?, isLive: Boolean): String {
            val text = rawError.orEmpty()
            return when {
                text.contains("401") || text.contains("403") ->
                    "链接已过期或需要登录态，可点「弹窗登录并重抓」后再试"
                text.contains("404") ->
                    "目标媒体资源已失效（404），请重新抓取网页"
                text.contains("timeout", ignoreCase = true) || text.contains("超时") ->
                    "媒体连接超时，请检查网络后点「重试」"
                isLive ->
                    "直播流连接失败或已下播，可点「重试」或直接存为 MP4"
                else ->
                    "预览加载失败，可点「重试」或先下载到本地播放"
            }
        }
    }
}
