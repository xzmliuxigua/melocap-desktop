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
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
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
    private val onEof: (loadToken: Long) -> Unit,
    private val onError: (loadToken: Long, message: String) -> Unit,
) : AutoCloseable {

    private val handleRwLock = ReentrantReadWriteLock()
    @Volatile private var mpvHandle: Pointer? = null
    private val closed = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)
    private val initialized = AtomicBoolean(false)

    private val renderWake = Semaphore(0)
    @Volatile private var renderThread: Thread? = null
    @Volatile private var eventThread: Thread? = null

    @Volatile private var viewportWidthPx: Int = 0
    @Volatile private var viewportHeightPx: Int = 0
    @Volatile private var sourceWidth: Int = 1280
    @Volatile private var sourceHeight: Int = 720
    @Volatile private var sourceFps: Double = 30.0
    @Volatile private var targetRenderSize: Pair<Int, Int> = 1280 to 720

    @Volatile private var activeLoadToken: Long = 0L
    @Volatile private var awaitingCommandReply: Boolean = false
    @Volatile private var sawStartFile: Boolean = false
    @Volatile private var awaitingFileLoaded: Boolean = false
    @Volatile private var fileLoaded: Boolean = false
    @Volatile private var eofDispatchedForToken: Long = -1L

    @Volatile private var lastObservedLocalMillis: Long = 0L
    @Volatile private var pendingSeekTargetMillis: Long = -1L
    @Volatile private var seekGuardUntilNanos: Long = 0L
    @Volatile private var pausedHint: Boolean = true

    private val loadResultRef = AtomicReference<CountDownLatch?>(null)
    @Volatile private var loadSucceeded: Boolean = false
    @Volatile private var loadErrorMessage: String? = null
    @Volatile private var firstFrameLatch: CountDownLatch? = null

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
        viewportWidthPx = widthPx
        viewportHeightPx = heightPx
        if (!videoEnabled) return
        targetRenderSize = computeMpvPlaybackRenderSize(sourceWidth, sourceHeight, widthPx, heightPx, sourceFps)
        if (renderWake.availablePermits() == 0) {
            renderWake.release()
        }
    }

    /**
     * 加载指定本地媒体分段；失败或超时时返回 `false`，由调用方回退 FFmpeg 管线。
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
    ): Boolean {
        if (closed.get() || stopRequested.get() || !initialized.get()) return false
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

        val safeStart = startMillis.coerceAtLeast(0L)
        val latch = CountDownLatch(1)
        val firstFrame = if (videoEnabled && startPaused) CountDownLatch(1) else null

        activeLoadToken = loadToken
        awaitingCommandReply = true
        sawStartFile = false
        awaitingFileLoaded = true
        fileLoaded = false
        eofDispatchedForToken = -1L
        loadSucceeded = false
        loadErrorMessage = null
        lastObservedLocalMillis = safeStart
        pendingSeekTargetMillis = -1L
        seekGuardUntilNanos = 0L
        pausedHint = startPaused
        firstFrameLatch = firstFrame
        loadResultRef.set(latch)

        val startArg = String.format(Locale.ROOT, "%.3f", safeStart / 1000.0)
        val dispatched = handleRwLock.read {
            val h = mpvHandle ?: return@read false
            setFlagAsync(h, "pause", startPaused)
            setDoubleAsync(h, "speed", speed.coerceIn(0.25f, 4f).toDouble())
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
            awaitingCommandReply = false
            awaitingFileLoaded = false
            sawStartFile = false
            loadResultRef.compareAndSet(latch, null)
            firstFrameLatch = null
            return false
        }

        val completed = try {
            latch.await(LOAD_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            awaitingCommandReply = false
            awaitingFileLoaded = false
            sawStartFile = false
            loadResultRef.compareAndSet(latch, null)
            firstFrameLatch = null
            Thread.currentThread().interrupt()
            return false
        }
        loadResultRef.compareAndSet(latch, null)
        if (!completed || !loadSucceeded || closed.get() || activeLoadToken != loadToken) {
            if (!completed) {
                awaitingCommandReply = false
                awaitingFileLoaded = false
                sawStartFile = false
                AppLog.w(TAG, "libmpv 加载超时（${LOAD_TIMEOUT_MS}ms）：${file.name}")
            } else if (!loadSucceeded) {
                AppLog.w(TAG, "libmpv 加载失败（${loadErrorMessage ?: "未知错误"}）：${file.name}")
            }
            firstFrameLatch = null
            return false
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
            }
            if (firstFrameLatch === firstFrame) firstFrameLatch = null
        }
        return true
    }

    fun setPaused(paused: Boolean) {
        pausedHint = paused
        handleRwLock.read {
            val h = mpvHandle ?: return
            setFlagAsync(h, "pause", paused)
            api.mpv_wakeup(h)
        }
    }

    fun seekLocal(localMillis: Long, exact: Boolean = true) {
        val safe = localMillis.coerceAtLeast(0L)
        pendingSeekTargetMillis = safe
        lastObservedLocalMillis = safe
        seekGuardUntilNanos = System.nanoTime() + SEEK_GUARD_NANOS
        eofDispatchedForToken = -1L
        val mode = if (exact) "absolute+exact" else "absolute+keyframes"
        val sec = String.format(Locale.ROOT, "%.3f", safe / 1000.0)
        handleRwLock.read {
            val h = mpvHandle ?: return
            api.mpv_command_async(h, 0L, arrayOf("seek", sec, mode, null))
            api.mpv_wakeup(h)
        }
        if (renderWake.availablePermits() == 0) {
            renderWake.release()
        }
    }

    fun setSpeed(rate: Float) {
        val safe = rate.coerceIn(0.25f, 4f).toDouble()
        handleRwLock.read {
            val h = mpvHandle ?: return
            setDoubleAsync(h, "speed", safe)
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

    fun setMuted(muted: Boolean) {
        handleRwLock.read {
            val h = mpvHandle ?: return
            setFlagAsync(h, "mute", muted)
            api.mpv_wakeup(h)
        }
    }

    fun currentLocalMillis(): Long {
        val pending = pendingSeekTargetMillis
        return if (pending >= 0L && System.nanoTime() < seekGuardUntilNanos) pending else lastObservedLocalMillis
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val wasInterrupted = Thread.interrupted()
        stopRequested.set(true)
        awaitingFileLoaded = false
        fileLoaded = false
        loadResultRef.getAndSet(null)?.countDown()
        firstFrameLatch?.countDown()
        firstFrameLatch = null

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

        var (curWidth, curHeight) = targetRenderSize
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
        val blockMem = Memory(4).apply { setInt(0, 1) }
        val skipOffMem = Memory(4).apply { setInt(0, 0) }
        val skipOnMem = Memory(4).apply { setInt(0, 1) }

        val renderParams = LibMpvApi.MpvRenderParam()
        @Suppress("UNCHECKED_CAST")
        val rArr = renderParams.toArray(7) as Array<LibMpvApi.MpvRenderParam>
        rArr[0].type = LibMpvConst.MPV_RENDER_PARAM_SW_SIZE; rArr[0].data = sizeMem
        rArr[1].type = LibMpvConst.MPV_RENDER_PARAM_SW_FORMAT; rArr[1].data = fmtMem
        rArr[2].type = LibMpvConst.MPV_RENDER_PARAM_SW_STRIDE; rArr[2].data = strideMem
        rArr[3].type = LibMpvConst.MPV_RENDER_PARAM_SW_POINTER; rArr[3].data = null
        rArr[4].type = LibMpvConst.MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME; rArr[4].data = blockMem
        rArr[5].type = LibMpvConst.MPV_RENDER_PARAM_SKIP_RENDERING; rArr[5].data = skipOffMem
        rArr[6].type = LibMpvConst.MPV_RENDER_PARAM_INVALID; rArr[6].data = null

        val skipParams = LibMpvApi.MpvRenderParam()
        @Suppress("UNCHECKED_CAST")
        val sArr = skipParams.toArray(3) as Array<LibMpvApi.MpvRenderParam>
        sArr[0].type = LibMpvConst.MPV_RENDER_PARAM_SKIP_RENDERING; sArr[0].data = skipOnMem
        sArr[1].type = LibMpvConst.MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME; sArr[1].data = blockMem
        sArr[2].type = LibMpvConst.MPV_RENDER_PARAM_INVALID; sArr[2].data = null

        try {
            while (!stopRequested.get() && !closed.get()) {
                if (!renderWake.tryAcquire(120L, TimeUnit.MILLISECONDS)) continue
                if (stopRequested.get() || closed.get()) break

                // 加载完成前不调用 mpv_render_context_update 消费首帧标志，避免初始暂停态丢失首帧
                if (awaitingFileLoaded) continue

                val flags = api.mpv_render_context_update(rctx)
                if ((flags and LibMpvConst.MPV_RENDER_UPDATE_FRAME) == 0L) continue

                if (!fileLoaded) {
                    api.mpv_render_context_render(rctx, skipParams)
                    api.mpv_render_context_report_swap(rctx)
                    continue
                }
                val frameToken = activeLoadToken

                val (wantW0, wantH0) = targetRenderSize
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
                    try {
                        rc = api.mpv_render_context_render(rctx, renderParams)
                        api.mpv_render_context_report_swap(rctx)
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
                onFrame(frameToken, readyFrame)
                firstFrameLatch?.countDown()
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
            Reference.reachabilityFence(blockMem)
            Reference.reachabilityFence(skipOffMem)
            Reference.reachabilityFence(skipOnMem)
            Reference.reachabilityFence(apiTypeMem)
        }
    }

    private fun runEventLoop(handle: Pointer) {
        try {
            while (!stopRequested.get() && !closed.get()) {
                val ev = api.mpv_wait_event(handle, 0.2) ?: continue
                when (ev.event_id) {
                    LibMpvConst.MPV_EVENT_NONE -> continue
                    LibMpvConst.MPV_EVENT_SHUTDOWN -> return
                    LibMpvConst.MPV_EVENT_COMMAND_REPLY -> {
                        if (awaitingFileLoaded && awaitingCommandReply && ev.reply_userdata == activeLoadToken) {
                            awaitingCommandReply = false
                            if (ev.error < 0) {
                                awaitingFileLoaded = false
                                sawStartFile = false
                                loadSucceeded = false
                                loadErrorMessage = errorText(ev.error)
                                loadResultRef.getAndSet(null)?.countDown()
                            }
                        }
                    }
                    LibMpvConst.MPV_EVENT_START_FILE -> {
                        if (awaitingFileLoaded && !awaitingCommandReply) {
                            sawStartFile = true
                        }
                    }
                    LibMpvConst.MPV_EVENT_FILE_LOADED -> {
                        if (awaitingFileLoaded && sawStartFile) {
                            awaitingFileLoaded = false
                            sawStartFile = false
                            fileLoaded = true
                            loadSucceeded = true
                            loadResultRef.getAndSet(null)?.countDown()
                            if (renderWake.availablePermits() == 0) {
                                renderWake.release()
                            }
                        }
                    }
                    LibMpvConst.MPV_EVENT_PLAYBACK_RESTART -> {
                        if (!awaitingFileLoaded) {
                            // seek 完成后解除保护窗口
                            pendingSeekTargetMillis = -1L
                            seekGuardUntilNanos = 0L
                        }
                    }
                    LibMpvConst.MPV_EVENT_END_FILE -> {
                        val endData = ev.data
                        val reason = endData?.getInt(0) ?: LibMpvConst.MPV_END_FILE_REASON_EOF
                        if (reason == LibMpvConst.MPV_END_FILE_REASON_REDIRECT) continue
                        if (awaitingFileLoaded) {
                            // 忽略新文件 START_FILE 之前由旧段触发的结束事件，防止误判新段失败或串台回退 FFmpeg
                            if (!sawStartFile) continue
                            if (reason == LibMpvConst.MPV_END_FILE_REASON_ERROR && !stopRequested.get()) {
                                val errCode = endData?.getInt(4) ?: 0
                                awaitingFileLoaded = false
                                sawStartFile = false
                                loadSucceeded = false
                                loadErrorMessage = errorText(errCode)
                                loadResultRef.getAndSet(null)?.countDown()
                            } else if (reason == LibMpvConst.MPV_END_FILE_REASON_EOF) {
                                awaitingFileLoaded = false
                                sawStartFile = false
                                loadSucceeded = false
                                loadErrorMessage = "文件为空或提前结束"
                                loadResultRef.getAndSet(null)?.countDown()
                            }
                        } else if (fileLoaded && reason == LibMpvConst.MPV_END_FILE_REASON_ERROR && !stopRequested.get()) {
                            val errCode = endData?.getInt(4) ?: 0
                            onError(activeLoadToken, errorText(errCode))
                        }
                    }
                    LibMpvConst.MPV_EVENT_PROPERTY_CHANGE -> {
                        if (awaitingFileLoaded || !fileLoaded || stopRequested.get() || closed.get()) continue
                        val propPtr = ev.data ?: continue
                        val prop = LibMpvApi.MpvEventProperty(propPtr)
                        val token = activeLoadToken
                        when (ev.reply_userdata) {
                            OBS_TIME_POS -> {
                                if (prop.format == LibMpvConst.MPV_FORMAT_DOUBLE) {
                                    val secs = prop.data?.getDouble(0) ?: continue
                                    if (!secs.isFinite() || secs < 0.0) continue
                                    if (System.nanoTime() < seekGuardUntilNanos) continue
                                    val ms = (secs * 1000.0).toLong()
                                    lastObservedLocalMillis = ms
                                    onTimePos(token, ms)
                                }
                            }
                            OBS_EOF_REACHED -> {
                                if (prop.format == LibMpvConst.MPV_FORMAT_FLAG) {
                                    val reached = (prop.data?.getInt(0) ?: 0) != 0
                                    if (!reached) {
                                        if (eofDispatchedForToken == token) eofDispatchedForToken = -1L
                                        continue
                                    }
                                    if (System.nanoTime() < seekGuardUntilNanos) continue
                                    if (!pausedHint && eofDispatchedForToken != token) {
                                        eofDispatchedForToken = token
                                        onEof(token)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            if (!stopRequested.get()) {
                AppLog.w(TAG, "libmpv 主播放器事件线程异常：${t.message}")
            }
        }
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
        private const val LOAD_TIMEOUT_MS = 8_000L
        private const val FIRST_FRAME_WAIT_MS = 600L
        private const val THREAD_JOIN_TIMEOUT_MS = 4_000L
        private const val SEEK_GUARD_NANOS = 350_000_000L
    }
}
