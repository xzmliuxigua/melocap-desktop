package com.liverec.desktop.multiview

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.MultiViewScaleMode
import com.liverec.desktop.player.LibMpvApi
import com.liverec.desktop.player.LibMpvConst
import com.liverec.desktop.player.ManagedSkiaFrame
import com.liverec.desktop.player.MediaInput
import com.liverec.desktop.player.videoLocation
import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data as SkiaData
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageInfo
import java.lang.ref.Reference
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.thread
import kotlin.concurrent.write
import kotlin.math.roundToInt

/**
 * 基于进程内 `libmpv` 的监控室单格直播播放会话：
 * - 零子进程、零 TCP 搬运：在进程内由 `mpv` 完成 2~3 秒压缩包级抗突发缓存、D3D11VA 硬解（`d3d11va-copy`）、
 *   WASAPI 声卡主时钟精准音画同步，彻底消灭 HTTP-FLV 500ms CDN 分片突发导致的周期性定格；
 * - 严格原生内存与线程生命周期契约：
 *   1. `handleRwLock` 读写锁保护 `mpv_handle`：常规非阻塞异步命令（`updateAudio` / `updateScaleMode` / `requestStop`）
 *      仅持读锁并走 `mpv_command_async`，绝不阻塞 Compose UI 线程也不引发锁序反转；仅 `destroyHandleSafely` 持写锁；
 *   2. 所有 `mpv_render_context_*` 调用固定在单条 `renderThread` 上执行；收尾时采用**不可中断等待**确保 `renderThread`
 *      已调用 `mpv_render_context_free` 且 `eventThread` 已退出后，才调用 `mpv_terminate_destroy`；
 *   3. 每帧直接分配 64 字节对齐的原生 `SkiaData`（`makeUninitialized` + `writableData()` + `makeSubset`），
 *      由 `libmpv` 零拷贝直写并配合 `Reference.reachabilityFence` 保护生命周期，避免堆数组二次拷贝与 GC 停顿。
 */
internal class LibMpvTileSession(
    private val api: LibMpvApi,
    slotIndex: Int,
    private val label: String,
    renderSpec: MultiViewRenderSpec,
    private val initialScaleMode: MultiViewScaleMode,
    private val isLocalRelay: Boolean,
    private val initialAudioEnabled: Boolean,
    private val initialVolume: Float,
    private val onFrame: (ManagedSkiaFrame) -> Unit,
    private val onFirstVideo: () -> Unit,
    private val onAudioOnly: () -> Unit,
    private val onAudioLevel: ((Float) -> Unit)? = null,
    private val onHealthChanged: ((MultiViewStreamHealth) -> Unit)? = null,
    initialRenderSuspended: Boolean = false,
    initialAutoCatchUp: Boolean = false,
    initialAudioNormalize: Boolean = false,
) {
    internal data class SessionResult(
        val gotAnyMedia: Boolean,
        val initFailed: Boolean = false,
    )

    private val handleRwLock = ReentrantReadWriteLock()
    private val stopRequested = AtomicBoolean(false)
    private val gotVideoFrame = AtomicBoolean(false)
    private val gotFileLoaded = AtomicBoolean(false)
    private val enteredAudioOnly = AtomicBoolean(false)
    private val endFileReached = AtomicBoolean(false)
    private val forceRedrawPending = AtomicBoolean(false)
    private val expectedSeamlessStops = java.util.concurrent.atomic.AtomicInteger(0)
    private val lastActivityNanos = AtomicLong(System.nanoTime())
    private val finishedLatch = CountDownLatch(1)

    @Volatile private var currentSlotIndex: Int = slotIndex
    @Volatile private var mpvHandle: Pointer? = null
    @Volatile private var audioEnabled: Boolean = initialAudioEnabled
    @Volatile private var volume: Float = initialVolume.coerceIn(0f, 1f)
    @Volatile private var scaleMode: MultiViewScaleMode = initialScaleMode
    @Volatile private var targetRenderSpec: MultiViewRenderSpec = renderSpec
    @Volatile private var renderSuspended: Boolean = initialRenderSuspended
    @Volatile private var autoCatchUpEnabled: Boolean = initialAutoCatchUp
    @Volatile private var audioNormalizeEnabled: Boolean = initialAudioNormalize
    @Volatile private var manualCatchUpRequested: Boolean = false
    @Volatile private var currentSpeed: Float = 1f
    @Volatile private var seamlessRelayActive: Boolean = isLocalRelay

    private val renderWake = Semaphore(0)

    /** 跨槽迁移时热更新槽位号（仅影响日志与遥测标识，零重连）。 */
    fun updateSlotIndex(newSlotIndex: Int) {
        currentSlotIndex = newSlotIndex
    }

    /** 运行中热更新输出分辨率与帧率上限（零重连、零重建渲染上下文，并立刻触发当前帧锐利重绘）。 */
    fun updateRenderSpec(spec: MultiViewRenderSpec) {
        if (targetRenderSpec == spec) return
        targetRenderSpec = spec
        forceRedrawPending.set(true)
        renderWake.release()
    }

    /**
     * 暂停或恢复画面光栅化输出：
     * - 暂停态下以 `MPV_RENDER_PARAM_SKIP_RENDERING` 排空队列，几乎零 CPU/零像素拷贝，但保持拉流与音画时钟同步；
     * - 恢复后立即以非阻塞模式重绘当前缓存帧（<8ms 出图），彻底消除退聚焦/切页回跳的瞬时停顿。
     */
    fun setRenderSuspended(suspended: Boolean) {
        if (renderSuspended == suspended) return
        renderSuspended = suspended
        if (!suspended) {
            lastActivityNanos.set(System.nanoTime())
            forceRedrawPending.set(true)
            renderWake.release()
        }
    }

    /** 非阻塞异步调整发声开关与音量（绝不阻塞 UI 线程，零重连）。 */
    fun updateAudio(enabled: Boolean, vol: Float) {
        val clamped = vol.coerceIn(0f, 1f)
        audioEnabled = enabled
        volume = clamped
        handleRwLock.read {
            val h = mpvHandle ?: return
            if (stopRequested.get()) return
            applyAudioAsyncLocked(h, enabled, clamped)
        }
    }

    /** 非阻塞异步切换适应/铺满裁切（绝不阻塞 UI 线程，无需重连）。 */
    fun updateScaleMode(mode: MultiViewScaleMode) {
        scaleMode = mode
        handleRwLock.read {
            val h = mpvHandle ?: return
            if (stopRequested.get()) return
            applyScaleModeAsyncLocked(h, mode)
        }
    }

    /** 开关响度均衡（防爆音）：采用带标签 `@dynaudnorm` 增删，绝不覆盖 `@astats` 电平采集滤镜。 */
    fun setAudioNormalize(enabled: Boolean) {
        if (audioNormalizeEnabled == enabled) return
        audioNormalizeEnabled = enabled
        handleRwLock.read {
            val h = mpvHandle ?: return
            if (stopRequested.get()) return
            applyAudioNormalizeAsyncLocked(h, enabled)
        }
    }

    /** 开关自动防延迟漂移（缓冲积压超阈值平滑加速追齐，回落后自动回 1.0x）。 */
    fun setAutoCatchUp(enabled: Boolean) {
        autoCatchUpEnabled = enabled
        if (!enabled && !manualCatchUpRequested && currentSpeed > 1.001f) {
            applySpeedAsync(1f)
        }
    }

    /** 手动触发一次性低延迟无感追帧：不黑屏不重连，以 1.25x 平滑消化本地缓冲积压再自动回 1.0x。 */
    fun triggerManualCatchUp() {
        manualCatchUpRequested = true
    }

    /**
     * 同句柄平滑切换至本地同源 FLV 中继流（开录/开回放就绪后自动降本省一半外网带宽，
     * 保留上一帧不黑屏并精准吞掉 replace 触发的一次 MPV_END_FILE_REASON_STOP）。
     */
    fun switchUrlSeamless(newUrl: String, localRelay: Boolean): Boolean {
        if (stopRequested.get() || endFileReached.get() || !gotFileLoaded.get()) return false
        return handleRwLock.read {
            val h = mpvHandle ?: return false
            if (stopRequested.get() || endFileReached.get() || !gotFileLoaded.get()) return false
            expectedSeamlessStops.incrementAndGet()
            seamlessRelayActive = localRelay
            val cacheStr = if (localRelay) "1.5" else "2.5"
            runCatching {
                api.mpv_command_async(h, 0L, arrayOf("set", "cache-secs", cacheStr, null))
                api.mpv_command_async(h, 0L, arrayOf("set", "demuxer-readahead-secs", cacheStr, null))
                val rc = api.mpv_command_async(h, 0L, arrayOf("loadfile", newUrl, "replace", null))
                if (rc < 0) {
                    expectedSeamlessStops.decrementAndGet()
                    false
                } else {
                    lastActivityNanos.set(System.nanoTime())
                    true
                }
            }.getOrElse {
                expectedSeamlessStops.decrementAndGet()
                false
            }
        }
    }

    private fun applySpeedAsync(speed: Float) {
        val clamped = speed.coerceIn(1f, 1.35f)
        if (kotlin.math.abs(currentSpeed - clamped) < 0.01f) return
        currentSpeed = clamped
        handleRwLock.read {
            val h = mpvHandle ?: return
            if (stopRequested.get()) return
            val formatted = String.format(Locale.ROOT, "%.2f", clamped)
            runCatching {
                api.mpv_command_async(h, 0L, arrayOf("set", "speed", formatted, null))
            }
        }
    }

    /** 非阻塞请求中止当前会话并唤醒全部阻塞线程（可从任意线程重复调用）。 */
    fun requestStop() {
        if (!stopRequested.compareAndSet(false, true)) return
        renderWake.release()
        handleRwLock.read {
            val h = mpvHandle ?: return
            runCatching {
                api.mpv_command_async(h, 0L, arrayOf("quit", null))
                api.mpv_wakeup(h)
            }
        }
    }

    /** 等待 `libmpv` 渲染线程、事件线程与原生句柄彻底销毁（供退出收尾使用）。 */
    fun awaitFinished(timeoutMillis: Long = 2_000L): Boolean =
        runCatching { finishedLatch.await(timeoutMillis.coerceAtLeast(100L), TimeUnit.MILLISECONDS) }.getOrDefault(false)

    /**
     * 阻塞执行单条流地址的完整 `libmpv` 播放生命周期，直到流断开、超时或外部调用 [requestStop]。
     */
    fun runBlocking(
        input: MediaInput.RemoteSingle,
        audioOnlyHint: Boolean,
        isDisposed: () -> Boolean,
    ): SessionResult {
        try {
            return runBlockingInternal(input, audioOnlyHint, isDisposed)
        } finally {
            finishedLatch.countDown()
        }
    }

    private fun runBlockingInternal(
        input: MediaInput.RemoteSingle,
        audioOnlyHint: Boolean,
        isDisposed: () -> Boolean,
    ): SessionResult {
        if (stopRequested.get() || isDisposed()) return SessionResult(gotAnyMedia = false)

        val handle = api.mpv_create() ?: run {
            AppLog.w(TAG, "监控室格 #$currentSlotIndex（$label）mpv_create 返回空句柄")
            return SessionResult(gotAnyMedia = false, initFailed = true)
        }

        try {
            configureOptions(handle, input, audioOnlyHint)
            val initRc = api.mpv_initialize(handle)
            if (initRc < 0) {
                AppLog.w(TAG, "监控室格 #$currentSlotIndex（$label）mpv_initialize 失败：${errorText(initRc)}")
                runCatching { api.mpv_terminate_destroy(handle) }
                return SessionResult(gotAnyMedia = false, initFailed = true)
            }
        } catch (t: Throwable) {
            AppLog.w(TAG, "监控室格 #$currentSlotIndex（$label）初始化 libmpv 异常：${t.message}")
            runCatching { api.mpv_terminate_destroy(handle) }
            return SessionResult(gotAnyMedia = false, initFailed = true)
        }

        val published = handleRwLock.write {
            if (stopRequested.get() || isDisposed()) {
                false
            } else {
                mpvHandle = handle
                // 补写 mpv_initialize 期间可能到来的最新音量/静音/响度均衡/缩放变更，消除起播竞态丢状态
                applyAudioAsyncLocked(handle, audioEnabled, volume)
                if (audioNormalizeEnabled) {
                    applyAudioNormalizeAsyncLocked(handle, true)
                }
                if (!audioOnlyHint) {
                    applyScaleModeAsyncLocked(handle, scaleMode)
                }
                true
            }
        }
        if (!published) {
            runCatching { api.mpv_terminate_destroy(handle) }
            return SessionResult(gotAnyMedia = false)
        }

        var renderThread: Thread? = null
        var eventThread: Thread? = null
        var initFailed = false

        try {
            if (!audioOnlyHint) {
                val renderReady = Semaphore(0)
                val renderInitOk = AtomicBoolean(false)
                renderThread = thread(isDaemon = true, name = "liverec-mpv-ren-$currentSlotIndex") {
                    runRenderLoop(
                        handle = handle,
                        renderInitOk = renderInitOk,
                        renderReady = renderReady,
                        isDisposed = isDisposed,
                    )
                }
                if (!renderReady.tryAcquire(5, TimeUnit.SECONDS) || !renderInitOk.get()) {
                    AppLog.w(TAG, "监控室格 #$currentSlotIndex（$label）创建 libmpv 渲染上下文失败")
                    initFailed = !stopRequested.get() && !isDisposed()
                    return SessionResult(gotAnyMedia = false, initFailed = initFailed)
                }
            }

            eventThread = thread(isDaemon = true, name = "liverec-mpv-evt-$currentSlotIndex") {
                runEventLoop(handle, audioOnlyHint, isDisposed)
            }

            val url = input.videoLocation()
            val loadRc = handleRwLock.read {
                if (stopRequested.get() || isDisposed() || mpvHandle !== handle) -1
                else api.mpv_command_async(handle, 0L, arrayOf("loadfile", url, null))
            }
            if (loadRc < 0) {
                return SessionResult(gotAnyMedia = false)
            }

            val startNanos = System.nanoTime()
            lastActivityNanos.set(startNanos)
            var fileLoadedAtNanos = 0L
            var lastAudioTimePos: String? = null
            var smoothedVu = 0f
            var lastEmittedVu = -1f
            var vuQueryFailStreak = 0
            var healthTickCounter = 0

            while (!stopRequested.get() && !endFileReached.get() && !isDisposed()) {
                Thread.sleep(100L)
                val now = System.nanoTime()
                if (gotFileLoaded.get() && fileLoadedAtNanos == 0L) {
                    fileLoadedAtNanos = now
                }

                // 1Hz 采集流健康诊断与执行无感低延迟追帧滞回状态机
                healthTickCounter++
                if (healthTickCounter >= 10 && (gotVideoFrame.get() || enteredAudioOnly.get())) {
                    healthTickCounter = 0
                    val cacheDur = queryPropertyString(handle, "demuxer-cache-duration")?.toFloatOrNull()?.coerceAtLeast(0f) ?: 0f
                    val nextSpeed = computeNextCatchUpSpeed(
                        cacheDurationSec = cacheDur,
                        currentSpeed = currentSpeed,
                        autoEnabled = autoCatchUpEnabled,
                        manualRequested = manualCatchUpRequested,
                    )
                    if (manualCatchUpRequested && nextSpeed <= 1.001f) {
                        manualCatchUpRequested = false
                    }
                    applySpeedAsync(nextSpeed)

                    val healthCb = onHealthChanged
                    if (healthCb != null && !renderSuspended) {
                        val fps = queryPropertyString(handle, "estimated-vf-fps")?.toFloatOrNull()?.coerceAtLeast(0f) ?: 0f
                        val vBitrate = queryPropertyString(handle, "video-bitrate")?.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                        val aBitrate = queryPropertyString(handle, "audio-bitrate")?.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                        val totalKbps = ((vBitrate + aBitrate) / 1000.0).roundToInt().coerceAtLeast(0)
                        val vw = queryPropertyString(handle, "video-params/w")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                        val vh = queryPropertyString(handle, "video-params/h")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                        val hwdec = queryPropertyString(handle, "hwdec-current").orEmpty().trim()
                        healthCb(
                            MultiViewStreamHealth(
                                engine = "libmpv",
                                cacheDurationSec = cacheDur,
                                fps = fps,
                                bitrateKbps = totalKbps,
                                videoWidth = vw,
                                videoHeight = vh,
                                hwdec = if (hwdec.equals("no", ignoreCase = true)) "" else hwdec,
                                speed = currentSpeed,
                                catchUpActive = currentSpeed > 1.02f,
                            ),
                        )
                    }
                }

                // libmpv 原生音频电平采样（10Hz 轻量查询 @astats 元数据；隐藏/热待机态自动跳过）
                val vuCallback = onAudioLevel
                if (vuCallback != null &&
                    !renderSuspended &&
                    (gotVideoFrame.get() || enteredAudioOnly.get()) &&
                    vuQueryFailStreak < VU_MAX_FAIL_STREAK
                ) {
                    val rawDb = queryAudioRmsDb(handle)
                    if (rawDb != null) {
                        vuQueryFailStreak = 0
                        val target = dbfsToVuLevel(rawDb)
                        smoothedVu = if (target > smoothedVu) {
                            smoothedVu * 0.35f + target * 0.65f
                        } else {
                            smoothedVu * 0.72f + target * 0.28f
                        }
                        if (smoothedVu < 0.015f) smoothedVu = 0f
                        if (lastEmittedVu < 0f || kotlin.math.abs(smoothedVu - lastEmittedVu) >= 0.02f || (smoothedVu == 0f && lastEmittedVu != 0f)) {
                            lastEmittedVu = smoothedVu
                            vuCallback(smoothedVu)
                        }
                    } else {
                        vuQueryFailStreak++
                    }
                }

                // 若流加载完成超过 2.5s 仍无视频帧且存在音轨，自动识别为纯音频电台
                if (!audioOnlyHint &&
                    !gotVideoFrame.get() &&
                    !enteredAudioOnly.get() &&
                    fileLoadedAtNanos > 0L &&
                    now - fileLoadedAtNanos >= AUDIO_ONLY_DETECT_NANOS
                ) {
                    val hasVideo = queryPropertyString(handle, "video-params/w")?.toIntOrNull()?.let { it > 0 } == true
                    val hasAudio = queryPropertyString(handle, "audio-params/samplerate")?.toIntOrNull()?.let { it > 0 } == true
                    if (!hasVideo && hasAudio && enteredAudioOnly.compareAndSet(false, true)) {
                        lastActivityNanos.set(now)
                        onAudioOnly()
                    }
                }

                // 仅纯音频模式下通过 time-pos 真实前进判定保活；视频流一旦出帧立刻交回视频帧看门狗
                if (enteredAudioOnly.get() && !gotVideoFrame.get()) {
                    val timePos = queryPropertyString(handle, "time-pos")
                    if (timePos != null && timePos != lastAudioTimePos) {
                        lastAudioTimePos = timePos
                        lastActivityNanos.set(now)
                    }
                }

                val hasMedia = gotVideoFrame.get() || enteredAudioOnly.get()
                val idleLimit = if (hasMedia) STREAM_STALL_TIMEOUT_NANOS else FIRST_MEDIA_TIMEOUT_NANOS
                if (now - lastActivityNanos.get() > idleLimit) {
                    AppLog.w(
                        TAG,
                        "监控室格 #$currentSlotIndex（$label）libmpv 超过 ${idleLimit / 1_000_000_000L}s 无新画面，触发重连",
                    )
                    break
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            // 收尾必须先保存并清空当前线程中断位，不可中断等待 renderThread 完成 mpv_render_context_free 与 eventThread 退出
            val wasInterrupted = Thread.interrupted()
            try {
                requestStop()
                val renderExited = joinUninterruptibly(renderThread, SHUTDOWN_JOIN_TIMEOUT_MS)
                val eventExited = joinUninterruptibly(eventThread, SHUTDOWN_JOIN_TIMEOUT_MS)
                if (renderExited && eventExited) {
                    destroyHandleSafely(handle)
                } else {
                    // 严禁在活线程仍在访问原生句柄时强行 mpv_terminate_destroy（否则触发 JVM SIGSEGV）
                    handleRwLock.write {
                        if (mpvHandle === handle) mpvHandle = null
                    }
                    AppLog.w(
                        TAG,
                        "监控室格 #$currentSlotIndex（$label）libmpv 收尾等待超时（renderExited=$renderExited, eventExited=$eventExited），跳过危险销毁以保护进程",
                    )
                }
            } finally {
                if (wasInterrupted) Thread.currentThread().interrupt()
            }
        }

        return SessionResult(
            gotAnyMedia = gotVideoFrame.get() || enteredAudioOnly.get(),
            initFailed = initFailed,
        )
    }

    private fun runRenderLoop(
        handle: Pointer,
        renderInitOk: AtomicBoolean,
        renderReady: Semaphore,
        isDisposed: () -> Boolean,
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

        val initialSpec = targetRenderSpec
        var curWidth = (initialSpec.width / 2 * 2).coerceAtLeast(2)
        var curHeight = (initialSpec.height / 2 * 2).coerceAtLeast(2)
        var curStride = align64(curWidth * 4)
        var curBufferBytes = curStride * curHeight
        var curTargetFps = initialSpec.fps.coerceIn(15, 60)
        var imageInfo = ImageInfo(curWidth, curHeight, ColorType.RGB_888X, ColorAlphaType.OPAQUE)

        val sizeMem = Memory(8).apply {
            setInt(0, curWidth)
            setInt(4, curHeight)
        }
        val fmtMem = Memory(8).apply { setString(0, "rgb0") }
        val strideMem = Memory(8).apply { setLong(0, curStride.toLong()) }
        val blockMem = Memory(4).apply { setInt(0, 1) }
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
        rArr[4].type = LibMpvConst.MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME; rArr[4].data = blockMem
        rArr[5].type = LibMpvConst.MPV_RENDER_PARAM_SKIP_RENDERING; rArr[5].data = skipOffMem
        rArr[6].type = LibMpvConst.MPV_RENDER_PARAM_INVALID; rArr[6].data = null

        val immediateRenderParams = LibMpvApi.MpvRenderParam()
        @Suppress("UNCHECKED_CAST")
        val irArr = immediateRenderParams.toArray(7) as Array<LibMpvApi.MpvRenderParam>
        irArr[0].type = LibMpvConst.MPV_RENDER_PARAM_SW_SIZE; irArr[0].data = sizeMem
        irArr[1].type = LibMpvConst.MPV_RENDER_PARAM_SW_FORMAT; irArr[1].data = fmtMem
        irArr[2].type = LibMpvConst.MPV_RENDER_PARAM_SW_STRIDE; irArr[2].data = strideMem
        irArr[3].type = LibMpvConst.MPV_RENDER_PARAM_SW_POINTER; irArr[3].data = null
        irArr[4].type = LibMpvConst.MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME; irArr[4].data = blockOffMem
        irArr[5].type = LibMpvConst.MPV_RENDER_PARAM_SKIP_RENDERING; irArr[5].data = skipOffMem
        irArr[6].type = LibMpvConst.MPV_RENDER_PARAM_INVALID; irArr[6].data = null

        val skipParams = LibMpvApi.MpvRenderParam()
        @Suppress("UNCHECKED_CAST")
        val sArr = skipParams.toArray(3) as Array<LibMpvApi.MpvRenderParam>
        sArr[0].type = LibMpvConst.MPV_RENDER_PARAM_SKIP_RENDERING; sArr[0].data = skipOnMem
        sArr[1].type = LibMpvConst.MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME; sArr[1].data = blockMem
        sArr[2].type = LibMpvConst.MPV_RENDER_PARAM_INVALID; sArr[2].data = null

        var minUploadIntervalNanos = computeMinUploadIntervalNanos(curTargetFps)
        var lastUploadStartNanos = 0L
        var wasSuspended = renderSuspended
        var diagStartNanos = System.nanoTime()
        var diagFrames = 0L
        var diagMaxGapMs = 0L
        var diagPrevNanos = 0L

        try {
            while (!stopRequested.get() && !endFileReached.get() && !isDisposed()) {
                if (!renderWake.tryAcquire(120L, TimeUnit.MILLISECONDS)) continue
                if (stopRequested.get() || endFileReached.get() || isDisposed()) break

                val flags = api.mpv_render_context_update(rctx)
                val hasNewFrame = (flags and LibMpvConst.MPV_RENDER_UPDATE_FRAME) != 0L
                val immediateRedraw = !hasNewFrame &&
                    gotVideoFrame.get() &&
                    !renderSuspended &&
                    forceRedrawPending.compareAndSet(true, false)
                if (!hasNewFrame && !immediateRedraw) continue
                if (hasNewFrame) {
                    forceRedrawPending.set(false)
                }

                // 媒体文件真正加载完成前的初始清屏回调为全黑帧，直接 SKIP 排空不提前点亮黑底；
                // 隐藏保活期（单格聚焦时的其余格 / 切页热待机）同样 SKIP 排空，零光栅化开销且保持流同步
                val suspendedNow = renderSuspended
                if (!gotFileLoaded.get() || suspendedNow) {
                    if (hasNewFrame) {
                        api.mpv_render_context_render(rctx, skipParams)
                        api.mpv_render_context_report_swap(rctx)
                    }
                    if (gotFileLoaded.get()) {
                        lastActivityNanos.set(System.nanoTime())
                        wasSuspended = true
                    }
                    continue
                }

                // 检测动态分辨率/帧率变更，零重连热切换离屏目标参数
                val desired = targetRenderSpec
                val wantW = (desired.width / 2 * 2).coerceAtLeast(2)
                val wantH = (desired.height / 2 * 2).coerceAtLeast(2)
                val wantFps = desired.fps.coerceIn(15, 60)
                if (wantW != curWidth || wantH != curHeight || wantFps != curTargetFps) {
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
                    curTargetFps = wantFps
                    minUploadIntervalNanos = computeMinUploadIntervalNanos(wantFps)
                    lastUploadStartNanos = 0L
                }

                if (wasSuspended) {
                    wasSuspended = false
                    lastUploadStartNanos = 0L
                    diagPrevNanos = 0L
                }

                // 必须以唤醒渲染前的时间戳 nowBeforeRender 同相位比对节流间隔：
                // mpv_render_context_render(BLOCK_FOR_TARGET_TIME=1) 内部会阻塞等待目标 PTS，
                // 若误用 afterRender 比对会减掉全部提前唤醒+渲染耗时，把 30fps 误砍成 15fps、60fps->30fps 误砍成 20fps。
                val nowBeforeRender = System.nanoTime()
                if (!immediateRedraw && shouldSkipFrameForTargetFps(lastUploadStartNanos, nowBeforeRender, minUploadIntervalNanos)) {
                    api.mpv_render_context_render(rctx, skipParams)
                    api.mpv_render_context_report_swap(rctx)
                    lastActivityNanos.set(System.nanoTime())
                    continue
                }

                // 零拷贝直写 Skia 原生 SkData：消除 JNA Memory -> ByteArray -> SkData 双重整帧拷贝与巨型堆数组 GC 停顿
                val rawData = runCatching { SkiaData.makeUninitialized(curBufferBytes + 64) }.getOrNull() ?: continue
                var rc = -1
                var frame: ManagedSkiaFrame? = null
                try {
                    val baseAddr = rawData.writableData()
                    val alignedAddr = (baseAddr + 63L) and 63L.inv()
                    val alignedOffset = (alignedAddr - baseAddr).toInt()
                    val activeArr = if (immediateRedraw) irArr else rArr
                    val activeParams = if (immediateRedraw) immediateRenderParams else renderParams
                    activeArr[3].data = Pointer(alignedAddr)
                    activeArr[3].writeField("data")
                    try {
                        rc = api.mpv_render_context_render(rctx, activeParams)
                        if (hasNewFrame) {
                            api.mpv_render_context_report_swap(rctx)
                        }
                    } finally {
                        activeArr[3].data = null
                        activeArr[3].writeField("data")
                        Reference.reachabilityFence(rawData)
                    }
                    if (rc >= 0 && !stopRequested.get() && !isDisposed()) {
                        val sliceData = if (alignedOffset == 0) {
                            rawData
                        } else {
                            rawData.makeSubset(alignedOffset, curBufferBytes)
                        }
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

                if (rc < 0 || stopRequested.get() || isDisposed()) {
                    frame?.release()
                    continue
                }

                val afterRender = System.nanoTime()
                lastUploadStartNanos = nowBeforeRender
                lastActivityNanos.set(afterRender)
                val readyFrame = frame ?: continue

                onFrame(readyFrame)
                if (gotVideoFrame.compareAndSet(false, true)) {
                    enteredAudioOnly.set(false)
                    diagStartNanos = afterRender
                    diagPrevNanos = afterRender
                    diagFrames = 0L
                    diagMaxGapMs = 0L
                    onFirstVideo()
                } else {
                    diagFrames++
                    if (diagPrevNanos > 0L) {
                        val gapMs = (afterRender - diagPrevNanos) / 1_000_000L
                        if (gapMs > diagMaxGapMs) diagMaxGapMs = gapMs
                    }
                    diagPrevNanos = afterRender
                    val elapsed = afterRender - diagStartNanos
                    if (elapsed >= DIAG_LOG_INTERVAL_NANOS) {
                        val actualFps = diagFrames * 1_000_000_000.0 / elapsed.toDouble()
                        AppLog.i(
                            TAG,
                            String.format(
                                Locale.ROOT,
                                "监控室格 #%d（%s）遥测：engine=libmpv target=%dx%d@%d actualFps=%.1f maxGap=%dms relay=%s",
                                currentSlotIndex,
                                label,
                                curWidth,
                                curHeight,
                                curTargetFps,
                                actualFps,
                                diagMaxGapMs,
                                isLocalRelay,
                            ),
                        )
                        diagStartNanos = afterRender
                        diagFrames = 0L
                        diagMaxGapMs = 0L
                    }
                }
            }
        } catch (t: Throwable) {
            if (!stopRequested.get()) {
                AppLog.w(TAG, "监控室格 #$currentSlotIndex（$label）libmpv 渲染线程异常：${t.message}")
            }
        } finally {
            runCatching { api.mpv_render_context_set_update_callback(rctx, null, null) }
            runCatching { api.mpv_render_context_free(rctx) }
            Reference.reachabilityFence(updateCallback)
            Reference.reachabilityFence(sizeMem)
            Reference.reachabilityFence(fmtMem)
            Reference.reachabilityFence(strideMem)
            Reference.reachabilityFence(blockMem)
            Reference.reachabilityFence(blockOffMem)
            Reference.reachabilityFence(skipOffMem)
            Reference.reachabilityFence(skipOnMem)
            Reference.reachabilityFence(apiTypeMem)
        }
    }

    private fun runEventLoop(handle: Pointer, audioOnlyHint: Boolean, isDisposed: () -> Boolean) {
        try {
            while (!stopRequested.get() && !isDisposed()) {
                val ev = api.mpv_wait_event(handle, 0.25) ?: continue
                when (ev.event_id) {
                    LibMpvConst.MPV_EVENT_SHUTDOWN -> {
                        endFileReached.set(true)
                        renderWake.release()
                        return
                    }
                    LibMpvConst.MPV_EVENT_FILE_LOADED -> {
                        gotFileLoaded.set(true)
                        lastActivityNanos.set(System.nanoTime())
                        renderWake.release()
                        if (audioOnlyHint && enteredAudioOnly.compareAndSet(false, true)) {
                            onAudioOnly()
                        }
                    }
                    LibMpvConst.MPV_EVENT_END_FILE -> {
                        val endData = ev.data
                        val reason = endData?.getInt(0) ?: LibMpvConst.MPV_END_FILE_REASON_EOF
                        if (reason == LibMpvConst.MPV_END_FILE_REASON_REDIRECT) {
                            // 播放列表或 302 重定向自动续播下一条真实流，绝不误杀会话
                            lastActivityNanos.set(System.nanoTime())
                            continue
                        }
                        if (reason == LibMpvConst.MPV_END_FILE_REASON_STOP && expectedSeamlessStops.get() > 0) {
                            expectedSeamlessStops.decrementAndGet()
                            lastActivityNanos.set(System.nanoTime())
                            continue
                        }
                        if (reason == LibMpvConst.MPV_END_FILE_REASON_ERROR && !stopRequested.get()) {
                            val errCode = endData?.getInt(4) ?: 0
                            AppLog.w(TAG, "监控室格 #$currentSlotIndex（$label）libmpv 播放结束（error=${errorText(errCode)}）")
                        }
                        endFileReached.set(true)
                        renderWake.release()
                        return
                    }
                }
            }
        } catch (_: Throwable) {
            // 退出阶段正常收尾
        }
    }

    private fun configureOptions(handle: Pointer, input: MediaInput.RemoteSingle, audioOnlyHint: Boolean) {
        fun opt(k: String, v: String) {
            api.mpv_set_option_string(handle, k, v)
        }

        if (audioOnlyHint) {
            opt("vid", "no")
            opt("vo", "null")
        } else {
            opt("vo", "libmpv")
            opt("hwdec", "d3d11va-copy,auto-copy")
            // 显式限制每路解码线程数（4 线程兼顾 1080p60/4K 软解回退与热聚焦放大），防止 20 核主机每格默认拉起 16 线程导致 64+ 线程争抢
            opt("vd-lavc-threads", "4")
            opt("sws-scaler", "fast-bilinear")
            opt("zimg-fast", "yes")
            opt("panscan", if (scaleMode == MultiViewScaleMode.COVER) "1.0" else "0.0")
        }

        opt("ao", "wasapi,null")
        opt("audio-client-name", "MeloCap")
        opt("audio-display", "no")
        opt("audio-pitch-correction", "yes")
        val afFilters = buildList {
            if (onAudioLevel != null) add(AF_ASTATS)
            if (audioNormalizeEnabled) add(AF_DYNAUDNORM)
        }
        if (afFilters.isNotEmpty()) {
            opt("af", afFilters.joinToString(","))
        }
        opt("mute", if (audioEnabled && volume > 0.001f) "no" else "yes")
        opt("volume", (volume * 100f).roundToInt().coerceIn(0, 100).toString())

        // 压缩包级直播抗突发缓冲：8MiB 足以容纳 2s+ 高码率 1080p60/4K60 突发，同时较 12MiB 降低 33% 多路解复用原生内存
        opt("cache", "yes")
        opt("cache-secs", if (isLocalRelay) "1.5" else "2.5")
        opt("demuxer-readahead-secs", if (isLocalRelay) "1.5" else "2.5")
        opt("demuxer-max-bytes", "8MiB")
        opt("demuxer-max-back-bytes", "512KiB")
        opt("video-sync", "audio")
        opt("osd-level", "0")
        opt("sub", "no")
        opt("osc", "no")
        opt("input-default-bindings", "no")
        opt("input-vo-keyboard", "no")
        opt("idle", "yes")
        opt("keep-open", "no")
        opt("force-seekable", "no")
        opt("network-timeout", "15")
        opt("tls-verify", "no")
        opt("demuxer-lavf-o", "fflags=+genpts")

        if (!input.isRtmp && !isLocalRelay) {
            for ((rawKey, rawValue) in input.headers) {
                val key = sanitizeHeaderPart(rawKey)
                val value = sanitizeHeaderPart(rawValue)
                if (key.isEmpty() || value.isEmpty()) continue
                when {
                    key.equals("user-agent", ignoreCase = true) -> opt("user-agent", value)
                    key.equals("referer", ignoreCase = true) -> opt("referrer", value)
                    else -> opt("http-header-fields-append", "$key: $value")
                }
            }
        }
    }

    private fun applyAudioAsyncLocked(handle: Pointer, enabled: Boolean, clampedVol: Float) {
        runCatching {
            api.mpv_command_async(handle, 0L, arrayOf("set", "mute", if (enabled && clampedVol > 0.001f) "no" else "yes", null))
            api.mpv_command_async(handle, 0L, arrayOf("set", "volume", (clampedVol * 100f).roundToInt().coerceIn(0, 100).toString(), null))
        }
    }

    private fun applyScaleModeAsyncLocked(handle: Pointer, mode: MultiViewScaleMode) {
        runCatching {
            api.mpv_command_async(handle, 0L, arrayOf("set", "panscan", if (mode == MultiViewScaleMode.COVER) "1.0" else "0.0", null))
        }
    }

    private fun applyAudioNormalizeAsyncLocked(handle: Pointer, enabled: Boolean) {
        runCatching {
            if (enabled) {
                api.mpv_command_async(handle, 0L, arrayOf("af", "add", AF_DYNAUDNORM, null))
            } else {
                api.mpv_command_async(handle, 0L, arrayOf("af", "remove", "@dynaudnorm", null))
            }
        }
    }

    private fun queryPropertyString(handle: Pointer, name: String): String? = handleRwLock.read {
        if (mpvHandle !== handle || stopRequested.get()) return null
        val ptr = runCatching { api.mpv_get_property_string(handle, name) }.getOrNull() ?: return null
        try {
            ptr.getString(0, "UTF-8")
        } finally {
            runCatching { api.mpv_free(ptr) }
        }
    }

    private fun queryAudioRmsDb(handle: Pointer): Float? {
        val direct = queryPropertyString(handle, "af-metadata/astats/lavfi.astats.Overall.RMS_level")
        if (direct != null) {
            return parseAudioDbValue(direct)
        }
        val raw = queryPropertyString(handle, "af-metadata/astats") ?: return null
        val match = RMS_DB_REGEX.find(raw) ?: return null
        return parseAudioDbValue(match.groupValues[1])
    }

    private fun destroyHandleSafely(handle: Pointer) {
        val toDestroy = handleRwLock.write {
            if (mpvHandle === handle) {
                mpvHandle = null
                handle
            } else {
                null
            }
        }
        if (toDestroy != null) {
            runCatching { api.mpv_terminate_destroy(toDestroy) }
        }
    }

    private fun joinUninterruptibly(t: Thread?, timeoutMs: Long): Boolean {
        if (t == null) return true
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(100L))
        while (t.isAlive) {
            val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
            if (remainingMs <= 0L) break
            try {
                t.join(remainingMs)
            } catch (_: InterruptedException) {
                // 忽略中断继续等至截止时间，避免跳过原生资源释放导致 JVM 崩溃
            }
        }
        return !t.isAlive
    }

    private fun errorText(rc: Int): String =
        runCatching { api.mpv_error_string(rc) }.getOrNull() ?: "rc=$rc"

    internal companion object {
        private const val TAG = "MultiViewMpv"
        private const val FIRST_MEDIA_TIMEOUT_NANOS = 15_000_000_000L
        private const val STREAM_STALL_TIMEOUT_NANOS = 15_000_000_000L
        private const val AUDIO_ONLY_DETECT_NANOS = 2_500_000_000L
        private const val DIAG_LOG_INTERVAL_NANOS = 30_000_000_000L
        private const val SHUTDOWN_JOIN_TIMEOUT_MS = 4_000L
        private const val VU_MAX_FAIL_STREAK = 40
        private const val AF_ASTATS = "@astats:lavfi=[astats=metadata=1:reset=1:measure_overall=RMS_level:measure_perchannel=none]"
        private const val AF_DYNAUDNORM = "@dynaudnorm:lavfi=[dynaudnorm=f=150:g=15]"
        private val RMS_DB_REGEX = Regex("""RMS_level["'=:\s]+(-?\d+(?:\.\d+)?|-inf|inf)""", RegexOption.IGNORE_CASE)

        internal fun parseAudioDbValue(raw: String): Float? {
            val trimmed = raw.trim().lowercase(Locale.ROOT)
            if (trimmed.isEmpty()) return null
            if (trimmed == "-inf" || trimmed == "-infinity") return -100f
            val parsed = trimmed.toFloatOrNull() ?: return null
            return if (parsed.isFinite()) parsed else -100f
        }

        internal fun dbfsToVuLevel(db: Float): Float {
            if (!db.isFinite() || db <= -56f) return 0f
            return ((db + 56f) / 50f).coerceIn(0f, 1f)
        }

        /**
         * 低延迟追帧滞回状态机：
         * - 手动触发追帧：只要缓冲 > 1.3s 即以 1.25x 平滑追至 <= 1.1s 自动回落 1.0x；
         * - 自动防漂移：缓冲超过 3.8s 启动 1.16x，回落至 <= 1.8s 恢复 1.0x，避免频繁变速震荡。
         */
        internal fun computeNextCatchUpSpeed(
            cacheDurationSec: Float,
            currentSpeed: Float,
            autoEnabled: Boolean,
            manualRequested: Boolean,
        ): Float {
            val dur = if (cacheDurationSec.isFinite()) cacheDurationSec.coerceAtLeast(0f) else 0f
            if (manualRequested) {
                return if (dur > 1.15f) 1.25f else 1.0f
            }
            if (!autoEnabled) return 1.0f
            return if (currentSpeed > 1.02f) {
                if (dur <= 1.8f) 1.0f else 1.16f
            } else {
                if (dur >= 3.8f) 1.16f else 1.0f
            }
        }

        internal fun align64(bytes: Int): Int = ((bytes + 63) / 64) * 64

        internal fun sanitizeHeaderPart(raw: String): String =
            raw.replace("\r", "").replace("\n", "").trim()

        /**
         * 计算目标帧率对应的最小唤醒上传间隔：
         * - >=55fps 全量放行；
         * - 20~54fps 取目标周期 72%（30fps -> 24ms），既为 30fps 流留出 9.3ms 抖动余量绝不误丢帧，
         *   又能精准隔帧过滤 60fps 流的 16.67ms 中间帧；
         * - <20fps 取 80%（15fps -> 53.3ms），精准过滤 60fps 的 50ms 帧。
         */
        internal fun computeMinUploadIntervalNanos(targetFps: Int): Long {
            val fps = targetFps.coerceIn(15, 60)
            if (fps >= 55) return 0L
            val period = 1_000_000_000L / fps
            val ratioPct = if (fps >= 20) 72L else 80L
            return (period * ratioPct) / 100L
        }

        internal fun shouldSkipFrameForTargetFps(
            lastUploadStartNanos: Long,
            nowBeforeRenderNanos: Long,
            minUploadIntervalNanos: Long,
        ): Boolean =
            minUploadIntervalNanos > 0L &&
                lastUploadStartNanos != 0L &&
                (nowBeforeRenderNanos - lastUploadStartNanos) in 0 until minUploadIntervalNanos
    }
}
