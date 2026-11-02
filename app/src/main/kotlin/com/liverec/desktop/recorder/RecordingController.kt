package com.liverec.desktop.recorder

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.danmaku.DanmakuClients
import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.data.DANMAKU_INHERIT
import com.liverec.desktop.data.INHERIT_SWITCH
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SEGMENT_INHERIT
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.data.effectiveRecordDanmaku
import com.liverec.desktop.data.effectiveSegmentMinutes
import com.liverec.desktop.data.effectiveSubtitleEngine
import com.liverec.desktop.data.effectiveSubtitleLanguage
import com.liverec.desktop.data.effectiveSwitch
import com.liverec.desktop.data.resolveSegmentMillis
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.platform.LivePlatform
import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.RoomInfo
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.translate.AutoSubtitleService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicReference

enum class Phase { IDLE, PREPARING, RECORDING, STOPPING }

/**
 * 一场录制会话。
 */
data class RecordingSession(
    val key: String,
    val platform: PlatformId,
    val roomInput: String,
    val roomId: String? = null,
    val streamerId: String? = null,
    val displayName: String? = null,
    val automatic: Boolean = false,
    val phase: Phase = Phase.PREPARING,
    val sessionDir: File? = null,
    val title: String? = null,
    val anchorName: String? = null,
    val requestedQuality: Int = QUALITY_AUTO,
    val qualityLabel: String? = null,
    val message: String? = null,
    val startedAtMillis: Long = 0L,
    val stats: RecorderStats = RecorderStats(),
) {
    val label: String get() = displayName?.takeIf { it.isNotBlank() } ?: roomId ?: roomInput
}

/**
 * 房间级的录制覆盖项。
 *
 * 为什么打成一个包：[start] 已经有八个参数了，再加五个会让所有调用点
 * 都变成一屏字符串。合起来只需一个可选参数，且默认全部继承全局。
 * 所有字段都用 [INHERIT_SWITCH] / 空串表示「跟随全局」。
 */
data class RoomOverrides(
    val autoConvertToMp4: Int = INHERIT_SWITCH,
    val deleteSourceAfterConvert: Int = INHERIT_SWITCH,
    val autoSubtitle: Int = INHERIT_SWITCH,
    val subtitleTranslate: Int = INHERIT_SWITCH,
    val subtitleEngine: String = "",
    val subtitleLanguage: String = "",
    val recordDanmakuGift: Int = INHERIT_SWITCH,
    val recordDanmakuSuperChat: Int = INHERIT_SWITCH,
) {
    companion object {
        fun of(streamer: Streamer): RoomOverrides = RoomOverrides(
            autoConvertToMp4 = streamer.autoConvertToMp4,
            deleteSourceAfterConvert = streamer.deleteSourceAfterConvert,
            autoSubtitle = streamer.autoSubtitle,
            subtitleTranslate = streamer.subtitleTranslate,
            subtitleEngine = streamer.subtitleEngine,
            subtitleLanguage = streamer.subtitleLanguage,
            recordDanmakuGift = streamer.recordDanmakuGift,
            recordDanmakuSuperChat = streamer.recordDanmakuSuperChat,
        )
    }
}

/**
 * 桌面端录制控制器：单例对象，调度多路手动或自动录制会话。
 */
object RecordingController {

    private const val TAG = "RecordingController"
    private const val HEAVY_LOSS_MILLIS = 2 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()

    private val _sessions = MutableStateFlow<List<RecordingSession>>(emptyList())
    val sessions: StateFlow<List<RecordingSession>> = _sessions.asStateFlow()

    private val jobs = mutableMapOf<String, Job>()
    private val recorders = mutableMapOf<String, FlvRecorder>()

    private var segmentMinutesProvider: () -> Int = { MonitorConfig.DEFAULT_SEGMENT_MINUTES }
    private var recordDanmakuProvider: () -> Boolean = { true }
    private var autoSubtitleProvider: () -> Boolean = { false }
    private var subtitleEngineProvider: () -> String = { "local_sensevoice" }
    private var subtitleTranslateProvider: () -> Boolean = { false }
    private var subtitleLanguageProvider: () -> String = { "" }
    private var recordDanmakuGiftProvider: () -> Boolean = { false }
    private var minGiftPriceRmbProvider: () -> Int = { 1 }
    private var recordDanmakuSuperChatProvider: () -> Boolean = { true }
    private var onLostContent: (Long) -> Unit = {}

    /**
     * 录制完成回调钩子，供转换引擎或桌面通知监听。
     *
     * 第二个参数带上本场的房间级覆盖项：后处理要据此决定转不转、
     * 转完删不删源文件，而这些值只有开始录制时才知道。
     */
    var onSessionFinished: ((File, RoomOverrides) -> Unit)? = null

    init {
        RecordingCleaner.registerActivePathsProvider { activeSessionPaths() }
    }

    fun configure(
        segmentMinutes: () -> Int,
        recordDanmaku: () -> Boolean,
        onLostContent: (Long) -> Unit = {},
        autoSubtitle: () -> Boolean = { false },
        subtitleEngine: () -> String = { "local_sensevoice" },
        subtitleTranslate: () -> Boolean = { false },
        subtitleLanguage: () -> String = { "" },
        recordDanmakuGift: () -> Boolean = { false },
        minGiftPriceRmb: () -> Int = { 1 },
        recordDanmakuSuperChat: () -> Boolean = { true },
    ) {
        segmentMinutesProvider = segmentMinutes
        recordDanmakuProvider = recordDanmaku
        this.onLostContent = onLostContent
        autoSubtitleProvider = autoSubtitle
        subtitleEngineProvider = subtitleEngine
        subtitleTranslateProvider = subtitleTranslate
        subtitleLanguageProvider = subtitleLanguage
        recordDanmakuGiftProvider = recordDanmakuGift
        minGiftPriceRmbProvider = minGiftPriceRmb
        recordDanmakuSuperChatProvider = recordDanmakuSuperChat
    }

    val activeCount: Int
        get() = _sessions.value.count { it.phase == Phase.PREPARING || it.phase == Phase.RECORDING }

    fun isRecording(key: String): Boolean = _sessions.value.any {
        it.key == key && (it.phase == Phase.PREPARING || it.phase == Phase.RECORDING)
    }

    fun session(key: String): RecordingSession? = _sessions.value.firstOrNull { it.key == key }

    fun activeSessionPaths(): Set<String> =
        _sessions.value.mapNotNull { it.sessionDir?.absolutePath }.toSet()

    fun start(
        platform: PlatformId,
        roomInput: String,
        key: String = "${platform.key}:${roomInput.trim()}",
        streamerId: String? = null,
        displayName: String? = null,
        automatic: Boolean = false,
        quality: Int = QUALITY_AUTO,
        perRoomSegmentMinutes: Int = SEGMENT_INHERIT,
        perRoomRecordDanmaku: Int = DANMAKU_INHERIT,
        overrides: RoomOverrides = RoomOverrides(),
    ): Boolean {
        val job = synchronized(lock) {
            if (jobs.containsKey(key)) {
                AppLog.w(TAG, "$key 已在录制中，忽略本次请求")
                return false
            }
            _sessions.update { current ->
                current.filterNot { it.key == key } + RecordingSession(
                    key = key,
                    platform = platform,
                    roomInput = roomInput,
                    streamerId = streamerId,
                    displayName = displayName,
                    automatic = automatic,
                    phase = Phase.PREPARING,
                    startedAtMillis = System.currentTimeMillis(),
                    message = "正在解析房间号…",
                    requestedQuality = quality,
                )
            }
            scope.launch {
                runSession(
                    key, platform, roomInput,
                    streamerId, displayName, automatic, quality,
                    perRoomSegmentMinutes, perRoomRecordDanmaku, overrides,
                )
            }.also { jobs[key] = it }
        }

        job.invokeOnCompletion {
            val finishedDir = _sessions.value.firstOrNull { it.key == key }?.sessionDir
            synchronized(lock) { jobs.remove(key) }
            _sessions.update { current -> current.filterNot { it.key == key } }
            if (finishedDir != null) {
                runCatching { onSessionFinished?.invoke(finishedDir, overrides) }
            }
        }
        return true
    }

    suspend fun recordUntilDone(
        platform: PlatformId,
        roomInput: String,
        key: String,
        streamerId: String,
        displayName: String?,
        perRoomSegmentMinutes: Int,
        perRoomRecordDanmaku: Int,
        quality: Int = QUALITY_AUTO,
        overrides: RoomOverrides = RoomOverrides(),
    ) {
        if (!start(
                platform, roomInput, key, streamerId, displayName,
                automatic = true, quality = quality,
                perRoomSegmentMinutes = perRoomSegmentMinutes,
                perRoomRecordDanmaku = perRoomRecordDanmaku,
                overrides = overrides,
            )
        ) {
            return
        }
        synchronized(lock) { jobs[key] }?.join()
    }

    fun stop(key: String) {
        val job = synchronized(lock) { jobs[key] } ?: return
        _sessions.update { current ->
            current.map { if (it.key == key) it.copy(phase = Phase.STOPPING, message = "正在收尾…") else it }
        }
        AppLog.i(TAG, "收到停止请求：$key")
        synchronized(lock) { recorders[key] }?.stop()
        job.cancel()
    }

    fun stopAll() {
        val keys = synchronized(lock) { jobs.keys.toList() }
        keys.forEach(::stop)
    }

    /**
     * 退出应用时的完整收尾：停录制 → **同步等待字幕跑完** → 合并 SRT。
     *
     * 不能只调 [stopAll] 就算完：它的 `job.cancel()` 会把字幕的等待逻辑一起取消掉，
     * 而字幕子进程本身还在跑。必须在 JVM 关闭前把它等完。
     */
    fun stopAllAndAwaitSubtitles(timeoutMillis: Long = 30_000L) {
        // 先拿快照：job 被取消后会从 _sessions 里移除，晚了就找不到目录了。
        val dirs = _sessions.value.mapNotNull { it.sessionDir }.distinct()
        stopAll()
        // 不能用全局开关判断：房间级覆盖可能让某个房间单独开着字幕，
        // 而全局是关的。对没开字幕的目录多等一会儿也无害——
        // finishSessionBlocking 只读已落盘的 subtitles.jsonl，没有就直接返回。
        dirs.forEach { dir ->
            runCatching { AutoSubtitleService.finishSessionBlocking(dir, timeoutMillis) }
        }
    }

    private suspend fun runSession(
        key: String,
        platform: PlatformId,
        roomInput: String,
        streamerId: String?,
        displayName: String?,
        automatic: Boolean,
        quality: Int,
        perRoomSegmentMinutes: Int,
        perRoomRecordDanmaku: Int,
        overrides: RoomOverrides = RoomOverrides(),
    ) {
        var sessionDir: File? = null
        var cleanEnd = false
        var recorderRef: FlvRecorder? = null
        var mirror: Job? = null
        var danmaku: Job? = null
        val lastInfo = AtomicReference<StreamInfo?>(null)
        var meta = SessionMeta(
            platform = platform,
            roomId = roomInput,
            startedAtMillis = System.currentTimeMillis(),
            displayName = displayName,
            automatic = automatic,
        )
        var persistKey: String? = null
        // 字幕开关在这里就定下来：下面不仅要决定挂不挂回调，
        // 收尾时还要据此决定要不要等待合并。放在 try 内部的 if 里会超出作用域。
        val subtitleOn = effectiveSwitch(overrides.autoSubtitle, autoSubtitleProvider())

        try {
            val live: LivePlatform = Platforms.get(platform)
            val roomId = live.normalizeRoomId(roomInput)
                ?: throw IllegalArgumentException("认不出这个房间号：$roomInput")
            meta = meta.copy(roomId = roomId)
            mutate(key) { it.copy(roomId = roomId, message = "正在检查开播状态…") }

            val directoryKey = RoomDirectory.keyOf(platform, roomId)
            persistKey = directoryKey

            when (val status = live.checkLive(roomId)) {
                is LiveState.Living -> Unit
                LiveState.Offline -> {
                    AppLog.i(TAG, "房间 $roomId 开录前复查说未开播（${platform.displayName}），本场不录")
                    mutate(key) { it.copy(phase = Phase.IDLE, message = "房间 $roomId 当前未开播") }
                    return
                }
                is LiveState.Unavailable -> throw IllegalStateException(status.reason)
                is LiveState.RateLimited -> throw IllegalStateException(
                    "被平台限流了，${status.retryAfterMillis / 60_000} 分钟后再试",
                )
                is LiveState.Failure -> throw IllegalStateException(status.reason, status.cause)
            }

            RecordingStorage.recoverOrphans()

            val anchorName = displayName?.takeIf { it.isNotBlank() && it != roomId && it != roomInput }
                ?: RoomDirectory.anchorOf(directoryKey)?.takeIf { it.isNotBlank() }
                ?: runCatching { live.roomInfo(roomId)?.anchorName }.getOrNull()?.takeIf { it.isNotBlank() }

            if (anchorName != null) {
                RoomDirectory.remember(directoryKey, RoomInfo(anchorName = anchorName))
                if (meta.displayName.isNullOrBlank()) {
                    meta = meta.copy(displayName = anchorName)
                }
            }

            mutate(key) { it.copy(message = "正在取流…", anchorName = anchorName ?: it.anchorName) }
            val dir = RecordingStorage.newSessionDir(platform, roomId, streamerName = anchorName)
            sessionDir = dir
            AppLog.i(TAG, "会话目录 ${dir.absolutePath}")

            SessionMetaStore.write(dir, meta)

            val recorder = FlvRecorder(
                sessionDir = dir,
                resolve = {
                    live.resolveStream(roomId, quality.takeIf { it != QUALITY_AUTO })
                        .also(lastInfo::set)
                },
                segmentMillis = resolveSegmentMillis(
                    effectiveSegmentMinutes(perRoomSegmentMinutes, segmentMinutesProvider()),
                ),
            )
            synchronized(lock) { recorders[key] = recorder }
            recorderRef = recorder

            mirror = scope.launch {
                recorder.stats.collect { stats ->
                    val info = lastInfo.get()
                    if (info != null) {
                        val title = info.roomTitle?.takeIf { it.isNotBlank() }
                        val anchor = info.anchorName?.takeIf { it.isNotBlank() }
                        if (title != null && RoomDirectory.titleOf(directoryKey) != title ||
                            anchor != null && RoomDirectory.anchorOf(directoryKey) != anchor
                        ) {
                            RoomDirectory.remember(
                                directoryKey,
                                RoomInfo(title = info.roomTitle, anchorName = info.anchorName),
                            )
                        }
                    }
                    mutate(key) {
                        it.copy(
                            stats = stats,
                            title = info?.roomTitle ?: it.title,
                            anchorName = info?.anchorName ?: it.anchorName,
                            qualityLabel = info?.qualityLabel ?: it.qualityLabel,
                        )
                    }
                }
            }

            // 录制期自动字幕：每个分段正式落盘后入队识别。
            // 开关与引擎取自当前配置；关着时不挂回调，零开销。
            if (subtitleOn) {
                val engine = effectiveSubtitleEngine(overrides.subtitleEngine, subtitleEngineProvider())
                val translate = effectiveSwitch(overrides.subtitleTranslate, subtitleTranslateProvider())
                val language = effectiveSubtitleLanguage(overrides.subtitleLanguage, subtitleLanguageProvider())
                recorder.onSegmentClosed = { file, startMillis ->
                    AutoSubtitleService.onSegmentClosed(
                        sessionDir = dir,
                        segment = file,
                        startMillis = startMillis,
                        engine = engine,
                        translate = translate,
                        language = language,
                    )
                }
            }

            val recordDanmaku = effectiveRecordDanmaku(perRoomRecordDanmaku, recordDanmakuProvider())
            if (recordDanmaku) {
                danmaku = scope.launch { collectDanmaku(recorder, dir, platform, roomId, overrides) }
            } else {
                AppLog.i(TAG, "房间 $roomId 关闭了弹幕采集，本场只录视频")
            }

            mutate(key) {
                it.copy(
                    phase = Phase.RECORDING,
                    sessionDir = dir,
                    message = null,
                )
            }

            recorder.run()
            cleanEnd = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e(TAG, "录制失败：${e.message}", e)
            mutate(key) { it.copy(message = e.message ?: e.javaClass.simpleName) }
        } finally {
            mirror?.cancel()
            danmaku?.cancel()
            synchronized(lock) { recorders.remove(key) }
            sessionDir?.let { dir ->
                val segments = RecordingStorage.segments(dir)
                val finalMeta = meta.copy(
                    endedAtMillis = System.currentTimeMillis(),
                    segmentCount = segments.size,
                    totalBytes = segments.sumOf { it.length() },
                    firstTagAtMillis = recorderRef?.stats?.value?.firstTagAtMillis ?: 0L,
                    videoDurationMillis = recorderRef?.stats?.value?.outputDurationMillis ?: 0L,
                    roomTitle = RoomDirectory.titleToPersist(
                        sessionKey = persistKey.orEmpty(),
                        fromStream = lastInfo.get()?.roomTitle,
                        previous = meta.roomTitle,
                    ),
                    anchorName = RoomDirectory.anchorToPersist(
                        sessionKey = persistKey.orEmpty(),
                        fromStream = lastInfo.get()?.anchorName,
                        previous = meta.anchorName,
                    ),
                    qualityLabel = lastInfo.get()?.qualityLabel ?: meta.qualityLabel,
                    cleanEnd = cleanEnd,
                    segments = buildSegmentSpans(recorderRef?.segmentDurations().orEmpty()),
                )
                SessionMetaStore.write(dir, finalMeta)

                // 等待尚未识别完的分段（有超时），再合并成 session.srt。
                if (subtitleOn) {
                    runCatching { AutoSubtitleService.finishSession(dir) }
                }

                // 录制结束时，若抓到了弹幕，自动输出一份标准的 ASS 字幕与 B站 XML
                runCatching {
                    if (DanmakuStore.hasDanmaku(dir)) {
                        val items = DanmakuStore.read(dir)
                        if (items.isNotEmpty()) {
                            val assText = DanmakuExport.toAss(
                                items = items,
                                width = 1920,
                                height = 1080,
                                title = finalMeta.roomTitle ?: finalMeta.label,
                            )
                            File(dir, "danmaku.ass").writeText(assText, Charsets.UTF_8)

                            val xmlText = DanmakuExport.toXml(
                                items = items,
                                startedAtMillis = finalMeta.firstTagAtMillis,
                            )
                            File(dir, "danmaku.xml").writeText(xmlText, Charsets.UTF_8)
                            AppLog.i(TAG, "已自动输出 ASS 弹幕字幕与 XML 文件")
                        }
                    }
                }

                val lost = finalMeta.lostMillis
                if (lost > HEAVY_LOSS_MILLIS) {
                    AppLog.w(
                        TAG,
                        "本场少录 ${lost / 1000}s：墙钟走了 " +
                            "${(finalMeta.endedAtMillis - finalMeta.firstTagAtMillis) / 1000}s，" +
                            "文件里只有 ${finalMeta.videoDurationMillis / 1000}s",
                    )
                    runCatching { onLostContent(lost) }
                }
            }
        }
    }

    private suspend fun collectDanmaku(
        recorder: FlvRecorder,
        sessionDir: File,
        platform: PlatformId,
        roomId: String,
        overrides: RoomOverrides = RoomOverrides(),
    ) {
        recorder.stats.first { it.firstTagAtMillis > 0L }

        val position: () -> Long = { recorder.stats.value.outputDurationMillis }
        val client = DanmakuClients.create(platform, position) ?: run {
            AppLog.i(TAG, "${platform.displayName} 的弹幕还没实现，本场只录视频")
            return
        }

        val allowGift = effectiveSwitch(overrides.recordDanmakuGift, recordDanmakuGiftProvider())
        val allowSc = effectiveSwitch(overrides.recordDanmakuSuperChat, recordDanmakuSuperChatProvider())
        val minPrice = minGiftPriceRmbProvider()

        val store = DanmakuStore.open(sessionDir)
        try {
            client.run(roomId) { item ->
                if (item.kind == com.liverec.desktop.danmaku.DanmakuKind.GIFT && (!allowGift || item.price < minPrice)) return@run
                if (item.kind == com.liverec.desktop.danmaku.DanmakuKind.SUPER_CHAT && !allowSc) return@run
                store.append(item)
                store.syncIfDue()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "弹幕采集结束：${e.message}", e)
        } finally {
            val file = store.finish()
            if (file != null) {
                AppLog.i(TAG, "弹幕已保存：${store.count} 条（其中带表情 ${store.emoteCount} 条）")
            }
        }
    }

    private fun mutate(key: String, transform: (RecordingSession) -> RecordingSession) {
        _sessions.update { current ->
            val index = current.indexOfFirst { it.key == key }
            if (index < 0) current
            else current.toMutableList().apply { this[index] = transform(this[index]) }
        }
    }
}
