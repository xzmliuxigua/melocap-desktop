package com.liverec.desktop.player

import com.liverec.desktop.core.AppLog
import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import java.io.File
import java.lang.ref.Reference
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.thread
import kotlin.concurrent.write
import kotlin.math.min
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data as SkiaData
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageInfo

/** `libmpv` 单次分段加载结果：区分正常完成、外部主动打断（不应回退 FFmpeg）与真正失败。 */
internal enum class MpvLoadOutcome {
    LOADED,
    CANCELLED,
    FAILED,
}

/**
 * 计算主播放器进程内 `libmpv`（SW 离屏渲染 `rgb0`）的目标渲染尺寸：
 * - 始终保持源视频宽高比，绝不放大超过源分辨率；
 * - 若已上报播放器视口物理像素，则适配进视口并受预算上限约束；
 * - 60fps 级视频（`fps > 35.0`）限制在 `1920×1080`，30fps 及以下限制在 `2560×1440`；
 * - 输出宽高强制向下取偶且 `>= 2`。
 */
internal fun computeMpvPlaybackRenderSize(
    nativeW: Int,
    nativeH: Int,
    viewportW: Int,
    viewportH: Int,
    fps: Double,
): Pair<Int, Int> {
    if (nativeW <= 0 || nativeH <= 0) {
        return 1280 to 720
    }
    val maxCapW = if (fps > 35.0) 1920 else 2560
    val maxCapH = if (fps > 35.0) 1080 else 1440

    val targetBoxW = if (viewportW > 0 && viewportH > 0) min(viewportW, maxCapW) else min(1920, maxCapW)
    val targetBoxH = if (viewportW > 0 && viewportH > 0) min(viewportH, maxCapH) else min(1080, maxCapH)

    val scale = minOf(
        1.0,
        targetBoxW.toDouble() / nativeW.toDouble(),
        targetBoxH.toDouble() / nativeH.toDouble(),
    )
    val outW = ((nativeW * scale).toInt() / 2 * 2).coerceAtLeast(2)
    val outH = ((nativeH * scale).toInt() / 2 * 2).coerceAtLeast(2)
    return outW to outH
}

/**
 * 主播放器进程内 `libmpv-2` 点播引擎（本地单文件/多段录播首选，远程流与异常时由 [PlaybackController] 回退 FFmpeg）：
 * - 复刻 `LibMpvTileSession` 已验证的线程分离、读写锁异步控制、零拷贝直写 `SkiaData` 与防 SIGSEGV 销毁铁律；
 * - 零重启支持毫秒级 `seek`、`pause/resume`、`speed`（不断声）、音量与静音；
 * - 通过 `mpv_observe_property` 订阅 `time-pos`、`eof-reached` 与 `pause`，彻底消除裸视频帧率估算音画漂移。
 */
internal class LibMpvPlaybackEngine(
    private val api: LibMpvApi,
    val videoEnabled: Boolean,
    private val onFrame: (loadToken: Long, ManagedSkiaFrame) -> Unit,
    private val onTimePos: (loadToken: Long, localMillis: Long) -> Unit,
    private val onEof: (loadToken: Long) -> Boolean,
    private val onError: (loadToken: Long, message: String) -> Unit,
) : AutoCloseable {

    private val handleRwLock = ReentrantReadWriteLock()
    // 轻量状态锁：统一保护加载状态机、EOF 延后派发、时间/时长观测与视口缩放标志；绝不跨 JNA 阻塞或 latch.await 持锁。
    private val stateLock = Any()
    @Volatile private var mpvHandle: Pointer? = null
    private val closed = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)
    private val initialized = AtomicBoolean(false)

    private val renderWake = Semaphore(0)
    @Volatile private var renderThread: Thread? = null
    @Volatile private var eventThread: Thread? = null

    private var viewportWidthPx: Int = 0
    private var viewportHeightPx: Int = 0
    private var sourceWidth: Int = 1280
    private var sourceHeight: Int = 720
    private var sourceFps: Double = 30.0
    private var targetRenderSize: Pair<Int, Int> = 1280 to 720

    private var activeLoadToken: Long = 0L
    private var minValidLoadToken: Long = 0L
    private var awaitingCommandReply: Boolean = false
    private var sawStartFile: Boolean = false
    private var awaitingFileLoaded: Boolean = false
    private var fileLoaded: Boolean = false
    private var eofReachedForToken: Long = -1L
    private var eofDispatchedForToken: Long = -1L
    private var hasRenderedFrameForToken: Long = -1L
    private var forceRedrawForResize: Boolean = false

    private var lastObservedLocalMillis: Long = 0L
    private var observedFileDurationMillis: Long = 0L
    private var pendingSeekTargetMillis: Long = -1L
    private var seekGuardUntilNanos: Long = 0L
    private var seekSeq: Long = 0L
    private var ackedSeekSeq: Long = 0L
    private var eofProbePending: Boolean = false
    private var pausedHint: Boolean = true

    private var loadLatch: CountDownLatch? = null
    private var loadOutcome: MpvLoadOutcome = MpvLoadOutcome.FAILED
    private var loadErrorMessage: String? = null
    private var firstFrameLatch: CountDownLatch? = null

    private data class RenderPreSnapshot(
        val awaitingFileLoaded: Boolean,
        val fileLoaded: Boolean,
        val activeLoadToken: Long,
        val needResizeRedraw: Boolean,
        val targetSize: Pair<Int, Int>,
    )

    fun initialize(): Boolean {
        if (closed.get() || initialized.get()) return initialized.get() && !closed.get()
        val handle = runCatching { api.mpv_create() }.getOrNull() ?: run {
            AppLog.w(TAG, "mpv_create() 返回空句柄，主播放器回退 FFmpeg")
            return false
        }
        try {
            configureOptions(handle)
            val initRc = api.mpv_initialize(handle)
            if (initRc < 0) {
                AppLog.w(TAG, "mpv_initialize() 失败：${errorText(initRc)}")
                runCatching { api.mpv_terminate_destroy(handle) }
                return false
            }

            api.mpv_observe_property(handle, OBS_TIME_POS, "time-pos", LibMpvConst.MPV_FORMAT_DOUBLE)
            api.mpv_observe_property(handle, OBS_EOF_REACHED, "eof-reached", LibMpvConst.MPV_FORMAT_FLAG)
            api.mpv_observe_property(handle, OBS_DURATION, "duration", LibMpvConst.MPV_FORMAT_DOUBLE)

            if (videoEnabled) {
                val renderReady = Semaphore(0)
                val renderInitOk = AtomicBoolean(false)
                val rThread = thread(name = "liverec-mpv-player-ren", isDaemon = true) {
                    runRenderLoop(
                        handle = handle,
                        renderInitOk = renderInitOk,
                        renderReady = renderReady,
                    )
                }
                renderThread = rThread
                renderReady.acquire()
                if (!renderInitOk.get()) {
                    AppLog.w(TAG, "libmpv 主播放器渲染上下文创建失败，回退 FFmpeg")
                    stopRequested.set(true)
                    renderWake.release()
                    joinUninterruptibly(rThread, THREAD_JOIN_TIMEOUT_MS)
                    renderThread = null
                    runCatching { api.mpv_terminate_destroy(handle) }
                    return false
                }
            }

            val eThread = thread(name = "liverec-mpv-player-evt", isDaemon = true) {
                runEventLoop(handle)
            }
            eventThread = eThread

            val published = handleRwLock.write {
                if (closed.get() || stopRequested.get()) {
                    false
                } else {
                    mpvHandle = handle
                    true
                }
            }
            if (!published) {
                stopRequested.set(true)
                renderWake.release()
                renderThread?.let { joinUninterruptibly(it, THREAD_JOIN_TIMEOUT_MS) }
                eventThread?.let { joinUninterruptibly(it, THREAD_JOIN_TIMEOUT_MS) }
                renderThread = null
                eventThread = null
                runCatching { api.mpv_terminate_destroy(handle) }
                return false
            }
            initialized.set(true)
            AppLog.i(TAG, "libmpv 主播放引擎就绪（video=$videoEnabled）")
            return true
        } catch (t: Throwable) {
            AppLog.w(TAG, "libmpv 主播放引擎初始化异常：${t.message}")
            stopRequested.set(true)
            renderWake.release()
            renderThread?.let { joinUninterruptibly(it, THREAD_JOIN_TIMEOUT_MS) }
            eventThread?.let { joinUninterruptibly(it, THREAD_JOIN_TIMEOUT_MS) }
            renderThread = null
            eventThread = null
            runCatching { api.mpv_terminate_destroy(handle) }
            return false
        }
    }

    fun updateViewportSize(widthPx: Int, heightPx: Int) {
        if (widthPx <= 0 || heightPx <= 0) return
        val shouldWake = synchronized(stateLock) {
            viewportWidthPx = widthPx
            viewportHeightPx = heightPx
            if (!videoEnabled) return@synchronized false
            val nextSize = computeMpvPlaybackRenderSize(sourceWidth, sourceHeight, widthPx, heightPx, sourceFps)
            val changed = nextSize != targetRenderSize
            targetRenderSize = nextSize
            if (changed && fileLoaded && !awaitingFileLoaded && hasRenderedFrameForToken == activeLoadToken) {
                forceRedrawForResize = true
            }
            changed || forceRedrawForResize
        }
        if (shouldWake && renderWake.availablePermits() == 0) {
            renderWake.release()
        }
    }

    /**
     * 主动打断在途的 [loadFile] 等待（用于切段、并发 seek 或关闭时立即让出控制互斥锁），
     * 并提高 [minValidLoadToken] 封堵进入 `loadFile` 前的并发漏窗，绝不把正常打断误判为解码错误触发 FFmpeg 回退。
     */
    fun cancelPendingLoad(minValidToken: Long = 0L) {
        val latches = synchronized(stateLock) {
            if (minValidToken > minValidLoadToken) {
                minValidLoadToken = minValidToken
            }
            val l1 = loadLatch
            val l2 = firstFrameLatch
            loadLatch = null
            firstFrameLatch = null
            if (awaitingFileLoaded || l1 != null || l2 != null) {
                loadOutcome = MpvLoadOutcome.CANCELLED
            }
            awaitingCommandReply = false
            sawStartFile = false
            awaitingFileLoaded = false
            fileLoaded = false
            eofReachedForToken = -1L
            eofDispatchedForToken = -1L
            hasRenderedFrameForToken = -1L
            forceRedrawForResize = false
            ackedSeekSeq = seekSeq
            eofProbePending = false
            pausedHint = true
            l1 to l2
        }
        latches.first?.countDown()
        latches.second?.countDown()
    }

    /** 唤醒事件线程复核待处理 EOF（用于控制层完成加载交接后补发提前到达的段末事件）。 */
    fun wakeEventLoop() {
        handleRwLock.read {
            val h = mpvHandle ?: return
            api.mpv_wakeup(h)
        }
    }

    /**
     * 加载指定本地媒体分段；区分成功、被外部打断与失败。
     */
    fun loadFile(
        file: File,
        startMillis: Long,
        startPaused: Boolean,
        speed: Float,
        volume: Float,
        muted: Boolean,
        videoWidth: Int,
        videoHeight: Int,
        fps: Double,
        loadToken: Long,
    ): MpvLoadOutcome {
        if (!initialized.get()) return MpvLoadOutcome.FAILED
        if (closed.get() || stopRequested.get()) return MpvLoadOutcome.CANCELLED

        val safeStart = startMillis.coerceAtLeast(0L)
        val latch = CountDownLatch(1)
        val firstFrame = if (videoEnabled && startPaused) CountDownLatch(1) else null

        val previousLatches = synchronized(stateLock) {
            if (closed.get() || stopRequested.get() || loadToken < minValidLoadToken) {
                return MpvLoadOutcome.CANCELLED
            }
            val prevL1 = loadLatch
            val prevL2 = firstFrameLatch
            sourceWidth = videoWidth.coerceAtLeast(2)
            sourceHeight = videoHeight.coerceAtLeast(2)
            sourceFps = if (fps > 1.0) fps else 30.0
            targetRenderSize = computeMpvPlaybackRenderSize(
                nativeW = sourceWidth,
                nativeH = sourceHeight,
                viewportW = viewportWidthPx,
                viewportH = viewportHeightPx,
                fps = sourceFps,
            )

            activeLoadToken = loadToken
            awaitingCommandReply = true
            sawStartFile = false
            awaitingFileLoaded = true
            fileLoaded = false
            eofReachedForToken = -1L
            eofDispatchedForToken = -1L
            hasRenderedFrameForToken = -1L
            forceRedrawForResize = false
            loadOutcome = MpvLoadOutcome.FAILED
            loadErrorMessage = null
            lastObservedLocalMillis = safeStart
            observedFileDurationMillis = 0L
            pendingSeekTargetMillis = -1L
            seekGuardUntilNanos = 0L
            ackedSeekSeq = seekSeq
            eofProbePending = false
            pausedHint = startPaused
            firstFrameLatch = firstFrame
            loadLatch = latch
            prevL1 to prevL2
        }
        previousLatches.first?.countDown()
        previousLatches.second?.countDown()

        val startArg = String.format(Locale.ROOT, "%.3f", safeStart / 1000.0)
        val dispatched = handleRwLock.read {
            val h = mpvHandle ?: return@read false
            setFlagAsync(h, "pause", startPaused)
            setDoubleAsync(h, "speed", speed.coerceIn(0.15f, 8f).toDouble())
            setFlagAsync(h, "mute", muted)
            setDoubleAsync(h, "volume", (volume.coerceIn(0f, 1f) * 100.0))
            // 显式通过 loadfile options 传 start，并使用 loadToken 作为 reply_userdata 防止切段事件串台
            val rc = if (safeStart > 0L) {
                api.mpv_command_async(h, loadToken, arrayOf("loadfile", file.absolutePath, "replace", "-1", "start=$startArg", null))
            } else {
                api.mpv_command_async(h, loadToken, arrayOf("loadfile", file.absolutePath, "replace", null))
            }
            api.mpv_wakeup(h)
            rc >= 0
        }
        if (!dispatched) {
            synchronized(stateLock) {
                if (activeLoadToken == loadToken) {
                    awaitingCommandReply = false
                    awaitingFileLoaded = false
                    sawStartFile = false
                    if (loadLatch === latch) loadLatch = null
                    if (firstFrameLatch === firstFrame) firstFrameLatch = null
                }
            }
            return MpvLoadOutcome.FAILED
        }

        val completed = try {
            latch.await(LOAD_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            synchronized(stateLock) {
                if (activeLoadToken == loadToken) {
                    awaitingCommandReply = false
                    awaitingFileLoaded = false
                    sawStartFile = false
                    if (loadLatch === latch) loadLatch = null
                    if (firstFrameLatch === firstFrame) firstFrameLatch = null
                }
            }
            Thread.currentThread().interrupt()
            return MpvLoadOutcome.CANCELLED
        }

        val (outcome, errMsg, stillActive) = synchronized(stateLock) {
            if (loadLatch === latch) loadLatch = null
            val active = !closed.get() && !stopRequested.get() && activeLoadToken == loadToken
            val resolvedOutcome = when {
                !active -> MpvLoadOutcome.CANCELLED
                loadOutcome == MpvLoadOutcome.CANCELLED -> MpvLoadOutcome.CANCELLED
                !completed -> {
                    awaitingCommandReply = false
                    awaitingFileLoaded = false
                    sawStartFile = false
                    if (firstFrameLatch === firstFrame) firstFrameLatch = null
                    MpvLoadOutcome.FAILED
                }
                else -> loadOutcome
            }
            if (resolvedOutcome != MpvLoadOutcome.LOADED && firstFrameLatch === firstFrame) {
                firstFrameLatch = null
            }
            Triple(resolvedOutcome, loadErrorMessage, active)
        }

        if (outcome != MpvLoadOutcome.LOADED) {
            if (outcome == MpvLoadOutcome.FAILED && stillActive) {
                if (!completed) {
                    AppLog.w(TAG, "libmpv 加载超时（${LOAD_TIMEOUT_MS}ms）：${file.name}")
                } else {
                    AppLog.w(TAG, "libmpv 加载失败（${errMsg ?: "未知错误"}）：${file.name}")
                }
            }
            return outcome
        }

        if (renderWake.availablePermits() == 0) {
            renderWake.release()
        }
        if (firstFrame != null) {
            // 先唤醒渲染线程再短暂等待首帧，避免初始暂停态错过回调白等 600ms
            try {
                firstFrame.await(FIRST_FRAME_WAIT_MS, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                synchronized(stateLock) {
                    if (firstFrameLatch === firstFrame) firstFrameLatch = null
                }
                return MpvLoadOutcome.CANCELLED
            }
            val cancelledDuringFirstFrame = synchronized(stateLock) {
                if (firstFrameLatch === firstFrame) firstFrameLatch = null
                closed.get() || stopRequested.get() || activeLoadToken != loadToken || loadOutcome == MpvLoadOutcome.CANCELLED
            }
            if (cancelledDuringFirstFrame) return MpvLoadOutcome.CANCELLED
        }
        return MpvLoadOutcome.LOADED
    }

    fun setPaused(paused: Boolean) {
        synchronized(stateLock) {
            pausedHint = paused
            if (!paused) {
                // 暂停态 seek 到尾帧时 mpv 可能因 playback_active 未跳变而静默置位 eof-reached，不推送事件；
                // 恢复播放时触发事件线程主动对账一次 eof-reached。
                eofProbePending = true
            }
        }
        handleRwLock.read {
            val h = mpvHandle ?: return
            setFlagAsync(h, "pause", paused)
            // 唤醒事件循环：若暂停态早已在段末收到或静默进入 eof-reached=true，恢复播放后可立即补发 onEof 切段/结束
            api.mpv_wakeup(h)
        }
    }

    fun seekLocal(localMillis: Long, exact: Boolean = true) {
        val safe = localMillis.coerceAtLeast(0L)
        val mySeekSeq = synchronized(stateLock) {
            pendingSeekTargetMillis = safe
            lastObservedLocalMillis = safe
            seekGuardUntilNanos = System.nanoTime() + SEEK_GUARD_NANOS
            eofReachedForToken = -1L
            eofDispatchedForToken = -1L
            ++seekSeq
        }
        val mode = if (exact) "absolute+exact" else "absolute+keyframes"
        val sec = String.format(Locale.ROOT, "%.3f", safe / 1000.0)
        val dispatched = handleRwLock.read {
            val h = mpvHandle ?: return@read false
            val rc = api.mpv_command_async(h, SEEK_REPLY_FLAG or mySeekSeq, arrayOf("seek", sec, mode, null))
            api.mpv_wakeup(h)
            rc >= 0
        }
        if (!dispatched) {
            synchronized(stateLock) {
                if (mySeekSeq > ackedSeekSeq) ackedSeekSeq = mySeekSeq
            }
        }
        if (renderWake.availablePermits() == 0) {
            renderWake.release()
        }
    }

    /** 原生逐帧步进（调用 mpv `frame-step` / `frame-back-step`，自动进入暂停态并由事件循环回传精确帧时间戳）。 */
    fun stepFrame(forward: Boolean): Boolean {
        val ready = synchronized(stateLock) {
            if (closed.get() || stopRequested.get() || !videoEnabled || awaitingFileLoaded || !fileLoaded) {
                return@synchronized false
            }
            pausedHint = true
            pendingSeekTargetMillis = -1L
            seekGuardUntilNanos = 0L
            if (!forward) {
                eofReachedForToken = -1L
                eofDispatchedForToken = -1L
            }
            true
        }
        if (!ready) return false
        val cmd = if (forward) "frame-step" else "frame-back-step"
        val dispatched = handleRwLock.read {
            val h = mpvHandle ?: return@read false
            val rc = api.mpv_command_async(h, 0L, arrayOf(cmd, null))
            api.mpv_wakeup(h)
            rc >= 0
        }
        if (dispatched && renderWake.availablePermits() == 0) {
            renderWake.release()
        }
        return dispatched
    }

    @Volatile
    private var lastAppliedAudioFilterSpec: String = ""

    fun setSpeed(rate: Float) {
        val safe = rate.coerceIn(0.15f, 8f).toDouble()
        handleRwLock.read {
            val h = mpvHandle ?: return
            setDoubleAsync(h, "speed", safe)
            api.mpv_wakeup(h)
        }
    }

    /** 热切换 libmpv 实时音频滤镜链（`lavfi=[...]`），空串表示关闭；相同规格自动去重免冲刷音频缓冲。 */
    fun setAudioFilter(lavfiSpec: String) {
        val normalized = lavfiSpec.trim()
        if (normalized == lastAppliedAudioFilterSpec) return
        val propVal = if (normalized.isEmpty()) "" else "lavfi=[$normalized]"
        handleRwLock.read {
            val h = mpvHandle ?: return
            val rc = api.mpv_set_property_string(h, "af", propVal)
            if (rc >= 0) {
                lastAppliedAudioFilterSpec = normalized
            }
            api.mpv_wakeup(h)
        }
    }

    fun setVolume(volume01: Float) {
        val safe = (volume01.coerceIn(0f, 1f) * 100.0)
        handleRwLock.read {
            val h = mpvHandle ?: return
            setDoubleAsync(h, "volume", safe)
            api.mpv_wakeup(h)
        }
    }

    /** 支持剪辑器 0%..200% 音量增益（配合 `volume-max=200`）。 */
    fun setGain(gain02: Float) {
        val safe = (gain02.coerceIn(0f, 2f) * 100.0)
        handleRwLock.read {
            val h = mpvHandle ?: return
            setDoubleAsync(h, "volume", safe)
            api.mpv_wakeup(h)
        }
    }

    fun setMuted(muted: Boolean) {
        handleRwLock.read {
            val h = mpvHandle ?: return
            setFlagAsync(h, "mute", muted)
            api.mpv_wakeup(h)
        }
    }

    fun currentLocalMillis(): Long = synchronized(stateLock) {
        val pending = pendingSeekTargetMillis
        if (pending >= 0L && (ackedSeekSeq < seekSeq || System.nanoTime() < seekGuardUntilNanos)) pending else lastObservedLocalMillis
    }

    /** 主动唤醒渲染线程重绘当前帧（供暂停态由 Still/空轨切回同文件同关键帧时避免旧画面残留）。 */
    fun requestRedraw() {
        val shouldWake = synchronized(stateLock) {
            if (!closed.get() && !stopRequested.get() && fileLoaded && !awaitingFileLoaded) {
                forceRedrawForResize = true
                true
            } else {
                false
            }
        }
        if (shouldWake && renderWake.availablePermits() == 0) {
            renderWake.release()
        }
    }

    /** 当前分段已观测到的最大本地时长（结合 `duration` 属性与最新 `time-pos`，用于段末修正偏短的 FLV 容器时长）。 */
    fun observedDurationMillis(): Long = synchronized(stateLock) {
        maxOf(lastObservedLocalMillis, observedFileDurationMillis)
    }

    /** 当前加载段是否已收到 `eof-reached=true`（供跨段逐帧向前步进判断）。 */
    fun isEofReachedForActiveToken(): Boolean = synchronized(stateLock) {
        fileLoaded && !awaitingFileLoaded && eofReachedForToken == activeLoadToken
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val wasInterrupted = Thread.interrupted()
        stopRequested.set(true)
        cancelPendingLoad(Long.MAX_VALUE)

        handleRwLock.read {
            val h = mpvHandle
            if (h != null) {
                runCatching { api.mpv_command_async(h, 0L, arrayOf("quit", null)) }
                runCatching { api.mpv_wakeup(h) }
            }
        }
        renderWake.release()

        val rThread = renderThread
        val eThread = eventThread
        val rDone = rThread == null || joinUninterruptibly(rThread, THREAD_JOIN_TIMEOUT_MS)
        val eDone = eThread == null || joinUninterruptibly(eThread, THREAD_JOIN_TIMEOUT_MS)
        if (rDone) renderThread = null
        if (eDone) eventThread = null

        // 严格防 SIGSEGV：仅在渲染与事件线程都彻底退出后才销毁 mpv_handle
        if (rDone && eDone) {
            val handleToDestroy = handleRwLock.write {
                val h = mpvHandle
                mpvHandle = null
                h
            }
            if (handleToDestroy != null) {
                runCatching { api.mpv_terminate_destroy(handleToDestroy) }
                    .onFailure { AppLog.w(TAG, "libmpv 主播放器销毁异常：${it.message}") }
            }
        } else {
            handleRwLock.write { mpvHandle = null }
            AppLog.w(TAG, "libmpv 主播放器退出等待超时（renderDone=$rDone, eventDone=$eDone），跳过强毁以防 SIGSEGV")
        }

        if (wasInterrupted) {
            Thread.currentThread().interrupt()
        }
    }

    private fun configureOptions(handle: Pointer) {
        fun opt(k: String, v: String) {
            api.mpv_set_option_string(handle, k, v)
        }
        if (videoEnabled) {
            opt("vo", "libmpv")
            opt("hwdec", "d3d11va-copy,auto-copy")
            opt("vd-lavc-threads", "4")
            opt("sws-scaler", "fast-bilinear")
            opt("zimg-fast", "yes")
        } else {
            opt("vid", "no")
            opt("vo", "null")
        }
        opt("ao", "wasapi,null")
        opt("audio-client-name", "MeloCap")
        opt("audio-display", "no")
        opt("audio-pitch-correction", "yes")
        opt("volume-max", "200")
        opt("video-sync", "audio")
        opt("keep-open", "yes")
        // 禁止 keep-open 在段末自动改写 pause 属性，避免与 EOF 检测竞态吞掉切段事件
        opt("keep-open-pause", "no")
        opt("idle", "yes")
        opt("osd-level", "0")
        opt("sub", "no")
        opt("osc", "no")
        opt("input-default-bindings", "no")
        opt("input-vo-keyboard", "no")
        opt("hr-seek", "yes")
        opt("hr-seek-framedrop", "yes")
        opt("cache", "yes")
        opt("demuxer-max-bytes", "64MiB")
        opt("demuxer-max-back-bytes", "32MiB")
    }

    private fun runRenderLoop(
        handle: Pointer,
        renderInitOk: AtomicBoolean,
        renderReady: Semaphore,
    ) {
        val apiTypeMem = Memory(4).apply { setString(0, LibMpvConst.MPV_RENDER_API_TYPE_SW) }
        val createParams = LibMpvApi.MpvRenderParam()
        @Suppress("UNCHECKED_CAST")
        val createArr = createParams.toArray(2) as Array<LibMpvApi.MpvRenderParam>
        createArr[0].type = LibMpvConst.MPV_RENDER_PARAM_API_TYPE
        createArr[0].data = apiTypeMem
        createArr[1].type = LibMpvConst.MPV_RENDER_PARAM_INVALID
        createArr[1].data = null

        val rctxRef = PointerByReference()
        val rrc = api.mpv_render_context_create(rctxRef, handle, createParams)
        val rctx = rctxRef.value
        if (rrc < 0 || rctx == null) {
            renderReady.release()
            return
        }

        val updateCallback = object : LibMpvApi.MpvRenderUpdateCallback {
            override fun invoke(ctx: Pointer?) {
                if (renderWake.availablePermits() == 0) {
                    renderWake.release()
                }
            }
        }
        api.mpv_render_context_set_update_callback(rctx, updateCallback, null)
        renderInitOk.set(true)
        renderReady.release()

        var (curWidth, curHeight) = synchronized(stateLock) { targetRenderSize }
        curWidth = (curWidth / 2 * 2).coerceAtLeast(2)
        curHeight = (curHeight / 2 * 2).coerceAtLeast(2)
        var curStride = align64(curWidth * 4)
        var curBufferBytes = curStride * curHeight
        var imageInfo = ImageInfo(curWidth, curHeight, ColorType.RGB_888X, ColorAlphaType.OPAQUE)

        val sizeMem = Memory(8).apply {
            setInt(0, curWidth)
            setInt(4, curHeight)
        }
        val fmtMem = Memory(8).apply { setString(0, "rgb0") }
        val strideMem = Memory(8).apply { setLong(0, curStride.toLong()) }
        val blockOnMem = Memory(4).apply { setInt(0, 1) }
        val blockOffMem = Memory(4).apply { setInt(0, 0) }
        val skipOffMem = Memory(4).apply { setInt(0, 0) }
        val skipOnMem = Memory(4).apply { setInt(0, 1) }

        val renderParams = LibMpvApi.MpvRenderParam()
        @Suppress("UNCHECKED_CAST")
        val rArr = renderParams.toArray(7) as Array<LibMpvApi.MpvRenderParam>
        rArr[0].type = LibMpvConst.MPV_RENDER_PARAM_SW_SIZE; rArr[0].data = sizeMem
        rArr[1].type = LibMpvConst.MPV_RENDER_PARAM_SW_FORMAT; rArr[1].data = fmtMem
        rArr[2].type = LibMpvConst.MPV_RENDER_PARAM_SW_STRIDE; rArr[2].data = strideMem
        rArr[3].type = LibMpvConst.MPV_RENDER_PARAM_SW_POINTER; rArr[3].data = null
        rArr[4].type = LibMpvConst.MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME; rArr[4].data = blockOnMem
        rArr[5].type = LibMpvConst.MPV_RENDER_PARAM_SKIP_RENDERING; rArr[5].data = skipOffMem
        rArr[6].type = LibMpvConst.MPV_RENDER_PARAM_INVALID; rArr[6].data = null

        val skipParams = LibMpvApi.MpvRenderParam()
        @Suppress("UNCHECKED_CAST")
        val sArr = skipParams.toArray(3) as Array<LibMpvApi.MpvRenderParam>
        sArr[0].type = LibMpvConst.MPV_RENDER_PARAM_SKIP_RENDERING; sArr[0].data = skipOnMem
        sArr[1].type = LibMpvConst.MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME; sArr[1].data = blockOnMem
        sArr[2].type = LibMpvConst.MPV_RENDER_PARAM_INVALID; sArr[2].data = null

        try {
            while (!stopRequested.get() && !closed.get()) {
                if (!renderWake.tryAcquire(120L, TimeUnit.MILLISECONDS)) continue
                if (stopRequested.get() || closed.get()) break

                val snap = synchronized(stateLock) {
                    RenderPreSnapshot(
                        awaitingFileLoaded = awaitingFileLoaded,
                        fileLoaded = fileLoaded,
                        activeLoadToken = activeLoadToken,
                        needResizeRedraw = forceRedrawForResize && hasRenderedFrameForToken == activeLoadToken,
                        targetSize = targetRenderSize,
                    )
                }

                // 加载完成前不调用 mpv_render_context_update 消费首帧标志，避免初始暂停态丢失首帧
                if (snap.awaitingFileLoaded) continue

                val flags = api.mpv_render_context_update(rctx)
                val hasNewFrame = (flags and LibMpvConst.MPV_RENDER_UPDATE_FRAME) != 0L
                if (!hasNewFrame && !(snap.fileLoaded && snap.needResizeRedraw)) continue

                if (!snap.fileLoaded) {
                    if (hasNewFrame) {
                        api.mpv_render_context_render(rctx, skipParams)
                        api.mpv_render_context_report_swap(rctx)
                    }
                    continue
                }
                val frameToken = snap.activeLoadToken

                val (wantW0, wantH0) = snap.targetSize
                val wantW = (wantW0 / 2 * 2).coerceAtLeast(2)
                val wantH = (wantH0 / 2 * 2).coerceAtLeast(2)
                if (wantW != curWidth || wantH != curHeight) {
                    val newStride = align64(wantW * 4)
                    val newBytes = newStride * wantH
                    sizeMem.setInt(0, wantW)
                    sizeMem.setInt(4, wantH)
                    strideMem.setLong(0, newStride.toLong())
                    imageInfo = ImageInfo(wantW, wantH, ColorType.RGB_888X, ColorAlphaType.OPAQUE)
                    curWidth = wantW
                    curHeight = wantH
                    curStride = newStride
                    curBufferBytes = newBytes
                }

                val rawData = runCatching { SkiaData.makeUninitialized(curBufferBytes + 64) }.getOrNull() ?: continue
                var rc = -1
                var frame: ManagedSkiaFrame? = null
                try {
                    val baseAddr = rawData.writableData()
                    val alignedAddr = (baseAddr + 63L) and 63L.inv()
                    val alignedOffset = (alignedAddr - baseAddr).toInt()
                    rArr[3].data = Pointer(alignedAddr)
                    rArr[3].writeField("data")
                    // 暂停态因视口缩放主动重绘时禁用 target_time 阻塞，确保瞬间出高清帧
                    rArr[4].data = if (hasNewFrame) blockOnMem else blockOffMem
                    rArr[4].writeField("data")
                    try {
                        rc = api.mpv_render_context_render(rctx, renderParams)
                        if (hasNewFrame) {
                            api.mpv_render_context_report_swap(rctx)
                        }
                    } finally {
                        rArr[3].data = null
                        rArr[3].writeField("data")
                        Reference.reachabilityFence(rawData)
                    }
                    if (rc >= 0 && !stopRequested.get() && !closed.get()) {
                        val sliceData = if (alignedOffset == 0) rawData else rawData.makeSubset(alignedOffset, curBufferBytes)
                        try {
                            val img = runCatching { SkiaImage.makeRaster(imageInfo, sliceData, curStride) }.getOrNull()
                            if (img != null) {
                                frame = ManagedSkiaFrame(img)
                            }
                        } finally {
                            if (sliceData !== rawData) sliceData.close()
                        }
                    }
                } finally {
                    rawData.close()
                }

                if (rc < 0 || stopRequested.get() || closed.get()) {
                    frame?.release()
                    continue
                }
                val readyFrame = frame ?: continue
                var needAnotherRedraw = false
                val latchToRelease = synchronized(stateLock) {
                    if (activeLoadToken == frameToken && fileLoaded) {
                        hasRenderedFrameForToken = frameToken
                        needAnotherRedraw = targetRenderSize != snap.targetSize
                        forceRedrawForResize = needAnotherRedraw
                        firstFrameLatch
                    } else {
                        null
                    }
                }
                onFrame(frameToken, readyFrame)
                latchToRelease?.countDown()
                if (needAnotherRedraw && renderWake.availablePermits() == 0) {
                    renderWake.release()
                }
            }
        } catch (t: Throwable) {
            if (!stopRequested.get()) {
                AppLog.w(TAG, "libmpv 主播放器渲染线程异常：${t.message}")
            }
        } finally {
            runCatching { api.mpv_render_context_set_update_callback(rctx, null, null) }
            runCatching { api.mpv_render_context_free(rctx) }
            Reference.reachabilityFence(updateCallback)
            Reference.reachabilityFence(sizeMem)
            Reference.reachabilityFence(fmtMem)
            Reference.reachabilityFence(strideMem)
            Reference.reachabilityFence(blockOnMem)
            Reference.reachabilityFence(blockOffMem)
            Reference.reachabilityFence(skipOffMem)
            Reference.reachabilityFence(skipOnMem)
            Reference.reachabilityFence(apiTypeMem)
        }
    }

    private fun runEventLoop(handle: Pointer) {
        val doublePropMem = Memory(8)
        val flagPropMem = Memory(4)
        try {
            while (!stopRequested.get() && !closed.get()) {
                val ev = api.mpv_wait_event(handle, 0.2)
                if (ev != null) {
                    when (ev.event_id) {
                        LibMpvConst.MPV_EVENT_NONE -> Unit
                        LibMpvConst.MPV_EVENT_SHUTDOWN -> return
                        LibMpvConst.MPV_EVENT_COMMAND_REPLY -> {
                            if ((ev.reply_userdata and SEEK_REPLY_FLAG) != 0L) {
                                val replySeq = ev.reply_userdata and SEEK_SEQ_MASK
                                synchronized(stateLock) {
                                    if (replySeq > ackedSeekSeq) {
                                        ackedSeekSeq = replySeq
                                    }
                                }
                            } else {
                                val failLatch = synchronized(stateLock) {
                                    if (awaitingFileLoaded && awaitingCommandReply && ev.reply_userdata == activeLoadToken) {
                                        awaitingCommandReply = false
                                        if (ev.error < 0) {
                                            awaitingFileLoaded = false
                                            sawStartFile = false
                                            loadOutcome = MpvLoadOutcome.FAILED
                                            loadErrorMessage = errorText(ev.error)
                                            loadLatch.also { loadLatch = null }
                                        } else {
                                            null
                                        }
                                    } else {
                                        null
                                    }
                                }
                                failLatch?.countDown()
                            }
                        }
                        LibMpvConst.MPV_EVENT_START_FILE -> {
                            synchronized(stateLock) {
                                if (awaitingFileLoaded && !awaitingCommandReply) {
                                    sawStartFile = true
                                }
                            }
                        }
                        LibMpvConst.MPV_EVENT_FILE_LOADED -> {
                            val loadedToken = synchronized(stateLock) {
                                if (awaitingFileLoaded && sawStartFile) activeLoadToken else null
                            }
                            if (loadedToken != null) {
                                val queriedDurationMs = queryDoublePropertyMillis(handle, "duration", doublePropMem)
                                val readyLatch = synchronized(stateLock) {
                                    if (awaitingFileLoaded && sawStartFile && activeLoadToken == loadedToken) {
                                        awaitingFileLoaded = false
                                        sawStartFile = false
                                        fileLoaded = true
                                        loadOutcome = MpvLoadOutcome.LOADED
                                        if (queriedDurationMs != null && queriedDurationMs > 0L) {
                                            observedFileDurationMillis = maxOf(observedFileDurationMillis, queriedDurationMs)
                                        }
                                        loadLatch.also { loadLatch = null }
                                    } else {
                                        null
                                    }
                                }
                                readyLatch?.countDown()
                                if (readyLatch != null && renderWake.availablePermits() == 0) {
                                    renderWake.release()
                                }
                            }
                        }
                        LibMpvConst.MPV_EVENT_PLAYBACK_RESTART -> {
                            val restartToken = synchronized(stateLock) {
                                if (!awaitingFileLoaded && fileLoaded && !stopRequested.get() && !closed.get()) {
                                    // 仅当最新一次 seek 已获 mpv 受理时才解除保护窗，避免旧 seek 的 restart 冲掉新 seek 保护期
                                    if (ackedSeekSeq >= seekSeq) {
                                        pendingSeekTargetMillis = -1L
                                        seekGuardUntilNanos = 0L
                                    }
                                    activeLoadToken
                                } else {
                                    null
                                }
                            }
                            if (restartToken != null) {
                                // seek / frame-back-step 落定后主动读取权威 time-pos，避免暂停态下被保护窗过滤导致 UI 进度失步
                                val landedMs = queryDoublePropertyMillis(handle, "time-pos", doublePropMem)
                                if (landedMs != null) {
                                    val shouldEmit = synchronized(stateLock) {
                                        if (!awaitingFileLoaded && fileLoaded && activeLoadToken == restartToken && System.nanoTime() >= seekGuardUntilNanos) {
                                            lastObservedLocalMillis = landedMs
                                            true
                                        } else {
                                            false
                                        }
                                    }
                                    if (shouldEmit) {
                                        onTimePos(restartToken, landedMs)
                                    }
                                }
                            }
                        }
                        LibMpvConst.MPV_EVENT_END_FILE -> {
                            val endData = ev.data
                            val reason = endData?.getInt(0) ?: LibMpvConst.MPV_END_FILE_REASON_EOF
                            if (reason != LibMpvConst.MPV_END_FILE_REASON_REDIRECT) {
                                var latchToRelease: CountDownLatch? = null
                                var runtimeError: Pair<Long, String>? = null
                                synchronized(stateLock) {
                                    if (awaitingFileLoaded) {
                                        // 忽略新文件 START_FILE 之前由旧段触发的结束事件，防止误判新段失败或串台回退 FFmpeg
                                        if (sawStartFile) {
                                            if (reason == LibMpvConst.MPV_END_FILE_REASON_ERROR && !stopRequested.get()) {
                                                val errCode = endData?.getInt(4) ?: 0
                                                awaitingFileLoaded = false
                                                sawStartFile = false
                                                loadOutcome = MpvLoadOutcome.FAILED
                                                loadErrorMessage = errorText(errCode)
                                                latchToRelease = loadLatch.also { loadLatch = null }
                                            } else if (reason == LibMpvConst.MPV_END_FILE_REASON_EOF) {
                                                awaitingFileLoaded = false
                                                sawStartFile = false
                                                loadOutcome = MpvLoadOutcome.FAILED
                                                loadErrorMessage = "文件为空或提前结束"
                                                latchToRelease = loadLatch.also { loadLatch = null }
                                            }
                                        }
                                    } else if (fileLoaded && reason == LibMpvConst.MPV_END_FILE_REASON_ERROR && !stopRequested.get()) {
                                        val errCode = endData?.getInt(4) ?: 0
                                        runtimeError = activeLoadToken to errorText(errCode)
                                    }
                                }
                                latchToRelease?.countDown()
                                runtimeError?.let { (tok, msg) -> onError(tok, msg) }
                            }
                        }
                        LibMpvConst.MPV_EVENT_PROPERTY_CHANGE -> {
                            val propPtr = ev.data
                            if (propPtr != null && !stopRequested.get() && !closed.get()) {
                                val prop = LibMpvApi.MpvEventProperty(propPtr)
                                when (ev.reply_userdata) {
                                    OBS_TIME_POS -> {
                                        if (prop.format == LibMpvConst.MPV_FORMAT_DOUBLE) {
                                            val secs = prop.data?.getDouble(0)
                                            if (secs != null && secs.isFinite() && secs >= 0.0) {
                                                val ms = (secs * 1000.0).toLong()
                                                val emitToken = synchronized(stateLock) {
                                                    if (awaitingFileLoaded || !fileLoaded || ackedSeekSeq < seekSeq || System.nanoTime() < seekGuardUntilNanos) {
                                                        null
                                                    } else {
                                                        lastObservedLocalMillis = ms
                                                        activeLoadToken
                                                    }
                                                }
                                                if (emitToken != null) {
                                                    onTimePos(emitToken, ms)
                                                }
                                            }
                                        }
                                    }
                                    OBS_DURATION -> {
                                        if (prop.format == LibMpvConst.MPV_FORMAT_DOUBLE) {
                                            val secs = prop.data?.getDouble(0)
                                            if (secs != null && secs.isFinite() && secs > 0.0) {
                                                val ms = (secs * 1000.0).toLong()
                                                synchronized(stateLock) {
                                                    if (!awaitingFileLoaded && fileLoaded) {
                                                        observedFileDurationMillis = maxOf(observedFileDurationMillis, ms)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    OBS_EOF_REACHED -> {
                                        if (prop.format == LibMpvConst.MPV_FORMAT_FLAG) {
                                            val reached = (prop.data?.getInt(0) ?: 0) != 0
                                            if (reached) {
                                                // 忽略新 seek 尚未被 mpv 受理前从队列中出队的陈旧 EOF 通知，防段尾回跳误触发旧 EOF
                                                val eofSnap = synchronized(stateLock) {
                                                    if (!awaitingFileLoaded && fileLoaded && ackedSeekSeq >= seekSeq) {
                                                        activeLoadToken to seekSeq
                                                    } else {
                                                        null
                                                    }
                                                }
                                                if (eofSnap != null) {
                                                    val (eofToken, eofSeekSeq) = eofSnap
                                                    val eofPosMs = queryDoublePropertyMillis(handle, "time-pos", doublePropMem)
                                                    val eofDurMs = queryDoublePropertyMillis(handle, "duration", doublePropMem)
                                                    synchronized(stateLock) {
                                                        if (!awaitingFileLoaded &&
                                                            fileLoaded &&
                                                            activeLoadToken == eofToken &&
                                                            seekSeq == eofSeekSeq &&
                                                            ackedSeekSeq >= seekSeq
                                                        ) {
                                                            if (eofPosMs != null && eofPosMs > lastObservedLocalMillis) {
                                                                lastObservedLocalMillis = eofPosMs
                                                            }
                                                            if (eofDurMs != null && eofDurMs > observedFileDurationMillis) {
                                                                observedFileDurationMillis = eofDurMs
                                                            }
                                                            eofReachedForToken = eofToken
                                                        }
                                                    }
                                                }
                                            } else {
                                                synchronized(stateLock) {
                                                    if (eofReachedForToken == activeLoadToken) eofReachedForToken = -1L
                                                    if (eofDispatchedForToken == activeLoadToken) eofDispatchedForToken = -1L
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 非热路径时机（空闲唤醒、restart 或刚恢复播放）按需主动对账 mpv 的 eof-reached，
                // 彻底规避暂停态 seek 到段尾因 playback_active 未跳变导致 mpv 永不推送 OBS_EOF_REACHED 的问题
                val idleOrRestartEvent = ev == null ||
                    ev.event_id == LibMpvConst.MPV_EVENT_NONE ||
                    ev.event_id == LibMpvConst.MPV_EVENT_PLAYBACK_RESTART
                val probeSnap = synchronized(stateLock) {
                    val now = System.nanoTime()
                    val canProbe = !awaitingFileLoaded &&
                        fileLoaded &&
                        !stopRequested.get() &&
                        !closed.get() &&
                        eofReachedForToken != activeLoadToken &&
                        eofDispatchedForToken != activeLoadToken &&
                        ackedSeekSeq >= seekSeq &&
                        now >= seekGuardUntilNanos &&
                        (idleOrRestartEvent || eofProbePending)
                    if (canProbe) {
                        eofProbePending = false
                        activeLoadToken to seekSeq
                    } else {
                        null
                    }
                }
                if (probeSnap != null) {
                    val (probeToken, probeSeekSeq) = probeSnap
                    val isSeeking = queryFlagProperty(handle, "seeking", flagPropMem) == true
                    if (!isSeeking && queryFlagProperty(handle, "eof-reached", flagPropMem) == true) {
                        val eofPosMs = queryDoublePropertyMillis(handle, "time-pos", doublePropMem)
                        val eofDurMs = queryDoublePropertyMillis(handle, "duration", doublePropMem)
                        synchronized(stateLock) {
                            // 二次校验 token 与 seekSeq，防止并发 seekLocal(0L) 与探查结果错位造成误报 EOF
                            if (!awaitingFileLoaded &&
                                fileLoaded &&
                                activeLoadToken == probeToken &&
                                seekSeq == probeSeekSeq &&
                                System.nanoTime() >= seekGuardUntilNanos
                            ) {
                                if (eofPosMs != null && eofPosMs > lastObservedLocalMillis) {
                                    lastObservedLocalMillis = eofPosMs
                                }
                                if (eofDurMs != null && eofDurMs > observedFileDurationMillis) {
                                    observedFileDurationMillis = eofDurMs
                                }
                                eofReachedForToken = probeToken
                            }
                        }
                    }
                }

                // 统一检查是否有延后的段末 EOF 需要补发（例如 seek 保护窗刚过期、或暂停态停在段末后点击了继续播放）
                val pendingEofToken = synchronized(stateLock) {
                    consumePendingEofIfReadyLocked(System.nanoTime())
                }
                if (pendingEofToken != null) {
                    val eofPosMs = queryDoublePropertyMillis(handle, "time-pos", doublePropMem)
                    val eofDurMs = queryDoublePropertyMillis(handle, "duration", doublePropMem)
                    synchronized(stateLock) {
                        if (activeLoadToken == pendingEofToken && fileLoaded) {
                            if (eofPosMs != null && eofPosMs > lastObservedLocalMillis) {
                                lastObservedLocalMillis = eofPosMs
                            }
                            if (eofDurMs != null && eofDurMs > observedFileDurationMillis) {
                                observedFileDurationMillis = eofDurMs
                            }
                        }
                    }
                    val handled = onEof(pendingEofToken)
                    if (!handled) {
                        // 若控制器因加载交接窗口或并发 pause 暂未受理，回滚已派发标记以便后续恢复播放时正常补发
                        synchronized(stateLock) {
                            if (eofDispatchedForToken == pendingEofToken) {
                                eofDispatchedForToken = -1L
                            }
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            if (!stopRequested.get()) {
                AppLog.w(TAG, "libmpv 主播放器事件线程异常：${t.message}")
            }
        } finally {
            Reference.reachabilityFence(doublePropMem)
            Reference.reachabilityFence(flagPropMem)
        }
    }

    /** 必须在 [stateLock] 内调用：检查当前段是否已满足派发 EOF 的全部条件并保证每段最多派发一次。 */
    private fun consumePendingEofIfReadyLocked(nowNanos: Long): Long? {
        if (awaitingFileLoaded || !fileLoaded || stopRequested.get() || closed.get()) return null
        val token = activeLoadToken
        if (eofReachedForToken != token) return null
        if (pausedHint) return null
        if (ackedSeekSeq < seekSeq || nowNanos < seekGuardUntilNanos) return null
        if (eofDispatchedForToken == token) return null
        eofDispatchedForToken = token
        return token
    }

    private fun queryFlagProperty(handle: Pointer, name: String, mem: Memory): Boolean? {
        val rc = runCatching { api.mpv_get_property(handle, name, LibMpvConst.MPV_FORMAT_FLAG, mem) }.getOrDefault(-1)
        if (rc < 0) return null
        return mem.getInt(0) != 0
    }

    private fun queryDoublePropertyMillis(handle: Pointer, name: String, mem: Memory): Long? {
        val rc = runCatching { api.mpv_get_property(handle, name, LibMpvConst.MPV_FORMAT_DOUBLE, mem) }.getOrDefault(-1)
        if (rc < 0) return null
        val secs = mem.getDouble(0)
        return if (secs.isFinite() && secs >= 0.0) (secs * 1000.0).toLong() else null
    }

    private fun setFlagAsync(handle: Pointer, name: String, value: Boolean) {
        val mem = Memory(4).apply { setInt(0, if (value) 1 else 0) }
        api.mpv_set_property_async(handle, 0L, name, LibMpvConst.MPV_FORMAT_FLAG, mem)
        Reference.reachabilityFence(mem)
    }

    private fun setDoubleAsync(handle: Pointer, name: String, value: Double) {
        val mem = Memory(8).apply { setDouble(0, value) }
        api.mpv_set_property_async(handle, 0L, name, LibMpvConst.MPV_FORMAT_DOUBLE, mem)
        Reference.reachabilityFence(mem)
    }

    private fun errorText(code: Int): String =
        runCatching { api.mpv_error_string(code) }.getOrNull().takeUnless { it.isNullOrBlank() } ?: "code=$code"

    private fun joinUninterruptibly(target: Thread, timeoutMs: Long): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (target.isAlive) {
            val remainMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
            if (remainMs <= 0L) return false
            try {
                target.join(remainMs)
            } catch (_: InterruptedException) {
                // 等待原生线程完全退出后再释放句柄
            }
        }
        return true
    }

    private fun align64(value: Int): Int = (value + 63) and 63.inv()

    companion object {
        private const val TAG = "LibMpvPlayer"
        private const val OBS_TIME_POS = 1L
        private const val OBS_EOF_REACHED = 2L
        private const val OBS_DURATION = 3L
        private const val LOAD_TIMEOUT_MS = 8_000L
        private const val FIRST_FRAME_WAIT_MS = 600L
        private const val THREAD_JOIN_TIMEOUT_MS = 4_000L
        private const val SEEK_GUARD_NANOS = 350_000_000L
        private const val SEEK_REPLY_FLAG = 1L shl 62
        private const val SEEK_SEQ_MASK = SEEK_REPLY_FLAG - 1L
    }
}
