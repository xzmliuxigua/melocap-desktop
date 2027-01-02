package com.liverec.desktop.editing

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.danmaku.DanmakuChatLayout
import com.liverec.desktop.danmaku.DanmakuFilter
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.GiftBannerLogic
import com.liverec.desktop.danmaku.GiftMeta
import com.liverec.desktop.danmaku.SuperChatLogic
import com.liverec.desktop.danmaku.collapseDuplicateDanmaku
import com.liverec.desktop.danmaku.isGiftBannerEvent
import com.liverec.desktop.danmaku.isScrollingDanmaku
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.export.MediaPathLeases
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.DanmakuOverlaySpec
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.postprocess.SessionMediaTimeline
import com.liverec.desktop.recorder.RecordingCleaner
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.translate.BuiltInSubtitleEngine
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.translate.formatSrt
import com.liverec.desktop.translate.prepareSubtitleOptions
import com.liverec.desktop.translate.quickClipSlices
import com.liverec.desktop.translate.sliceCues
import com.liverec.desktop.translate.standaloneSubtitleTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

/** 一次成片导出的快照。 */
data class ExportJob(
    val id: String,
    val projectId: String,
    val projectName: String,
    val phase: ExportPhase = ExportPhase.RUNNING,
    val progress: Float = 0f,
    val message: String? = null,
    val output: File? = null,
    /** 可选副标题（供「转码队列」清晰展示任务参数，缺省回退显示项目 ID）。 */
    val subtitle: String? = null,
)

/** 播放器切片导出的请求快照（统一进入「转码队列」可见、可取消）。 */
data class QuickClipExportRequest(
    val title: String,
    val sessionDir: File? = null,
    val files: List<File>,
    val ranges: List<ClipRange>,
    val danmaku: List<DanmakuItem> = emptyList(),
    val existingSubtitles: List<SubtitleCue> = emptyList(),
    val burnDanmaku: Boolean = false,
    val burnSuperChat: Boolean = false,
    val burnSubtitles: Boolean = false,
    val autoRecognizeSubtitles: Boolean = false,
    val subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
    val danmakuStyle: DanmakuStyleConfig? = null,
    val danmakuFilter: DanmakuFilterConfig? = null,
    val videoWidth: Int = 1920,
    val videoHeight: Int = 1080,
    val configSnapshot: MonitorConfig = MonitorConfig(),
    val ffmpegPath: String = FFmpegEngine.resolveFfmpegPath(),
    /** 可选导出目录覆盖，默认使用 [ExportLibrary.root]（主要供单测隔离落盘目录）。 */
    val exportRoot: File? = null,
    /** 弹幕已在整场时间轴上过滤，切片后不得再次折叠或限流。 */
    val danmakuPreFiltered: Boolean = false,
    val burnGiftBanners: Boolean = false,
    val sessionPlatform: PlatformId? = null,
)

internal fun formatQuickClipSummary(request: QuickClipExportRequest): String {
    val totalMs = request.ranges.sumOf { (it.endMillis - it.startMillis).coerceAtLeast(0L) }
    val totalSec = totalMs / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    val durText = if (h > 0L) "%02d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    val hasAnyRangeMissingSub = request.ranges.any { r ->
        sliceCues(request.existingSubtitles, r.startMillis, r.endMillis).isEmpty()
    }
    val hasAnyRangeWithSub = request.ranges.any { r ->
        sliceCues(request.existingSubtitles, r.startMillis, r.endMillis).isNotEmpty()
    }
    val tags = buildList {
        if (request.burnDanmaku) add("烧录弹幕")
        if (request.burnSuperChat) add("烧录SC")
        if (request.burnGiftBanners) add("烧录礼物")
        if (request.autoRecognizeSubtitles && hasAnyRangeMissingSub) {
            add("识别并烧录字幕")
        } else if (request.burnSubtitles && hasAnyRangeWithSub) {
            add("烧录字幕")
        }
        if (isEmpty()) add("无损切片")
    }
    return "${request.ranges.size} 段（$durText）· ${tags.joinToString(" + ")}"
}

enum class ExportPhase {
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

/**
 * 单次成片导出的选项（导出弹窗里选的）。前三项为 null 或空白时回落到全局设置。
 *
 * @param hardwareAcceleration 编码通道（auto / nvenc / qsv / amf / none），回落 `MonitorConfig.hardwareAcceleration`
 * @param subtitleMode 字幕导出方式（none / soft / burn），回落 `MonitorConfig.subtitleExportMode`
 * @param subtitleStyle 硬压字幕的样式，回落 `MonitorConfig.subtitleStyle`
 * @param burnDanmaku 是否把弹幕压进画面
 * @param includeNormalDanmaku 压制时是否包含普通弹幕
 * @param includeSuperChat 压制时是否包含醒目留言（SC）
 * @param burnGiftBanners 压制时是否包含礼物横幅
 */
data class ClipExportOptions(
    val hardwareAcceleration: String? = null,
    val subtitleMode: String? = null,
    val subtitleStyle: SubtitleStyleConfig? = null,
    val burnDanmaku: Boolean = false,
    val includeNormalDanmaku: Boolean = true,
    val includeSuperChat: Boolean = true,
    val burnGiftBanners: Boolean = true,
    val canvasSettings: ClipCanvasSettings = ClipCanvasSettings(),
) {
    val hasAnyDanmakuLayer: Boolean get() = includeNormalDanmaku || includeSuperChat || burnGiftBanners
}

/**
 * 成片导出的后台控制器。
 *
 * ## 为什么要独立一层
 *
 * 导出是**全片重编码**，几分钟到几十分钟。用户完全可能在导出中途切去看别的页面、
 * 甚至关掉草稿 —— 这些都不应该把正在跑的 FFmpeg 弄死。
 * 所以导出跑在这个单例的独立 scope 里，界面只是订阅者。
 *
 * ## 同一个项目同时只跑一个
 *
 * 连点两次导出会得到两个名字不同的文件，那不是错，但对用户来说就是
 * 「怎么多了一个」。这里直接把重复点击当成一次。
 */
internal fun formatExportDoneMessage(outcome: FilmOutcome.Done): String =
    if (outcome.notes.isEmpty()) "已完成" else "已完成（${outcome.notes.joinToString("；")}）"

object EditingExportController {

    private const val TAG = "EditingExport"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _jobs = MutableStateFlow<List<ExportJob>>(emptyList())
    val jobs: StateFlow<List<ExportJob>> = _jobs.asStateFlow()

    private val running = HashMap<String, Job>()
    private val runningQuickClipKeys = HashMap<String, String>()
    private var shuttingDown = false // guarded by running

    init {
        RecordingCleaner.registerExportingPathsProvider(::activeExportPaths)
    }

    private fun activeExportPaths(): Set<String> = buildSet {
        for (path in MediaPathLeases.paths(MediaPathLeases.Kind.EXPORT)) {
            add(path)
            // 剪辑项目没有单一 sessionDir，可能跨多场；每个输入所在目录也交给清理器。
            File(path).parent?.let { add(it) }
        }
    }

    /**
     * 已经分配出去、但还没落盘的成片路径（统一按规范化父目录路径作键，防止 `..` 目录别名撞名）。
     */
    private val reservedOutputs = HashSet<File>()

    private fun canonicalKey(file: File): File = MediaPathLeases.key(file).toFile()

    private fun canonicalPathOf(file: File): String = canonicalKey(file).path

    fun isInputBusy(file: File): Boolean = MediaPathLeases.busy(MediaPathLeases.Kind.EXPORT, file)
    fun isSessionBusy(sessionDir: File): Boolean = MediaPathLeases.busy(MediaPathLeases.Kind.EXPORT, sessionDir)

    /** 入队前一次性取得全部输入；删除若先完成，不能再接纳指向已消失文件的任务。 */
    internal fun leaseInputs(
        files: List<File>,
        sessionDir: File? = null,
        output: File? = null,
        subtitleSources: List<File> = files,
    ): MediaPathLeases.Lease? {
        // 字幕是可选读取项；即使还未创建也保护该路径。目录租约仍只用于真实的场次。
        val paths = files + subtitleSources.map(ExportLibrary::subtitleFileFor) + listOfNotNull(sessionDir, output)
        val lease = MediaPathLeases.tryAcquire(MediaPathLeases.Kind.EXPORT, paths) ?: return null
        if (files.any { !it.isFile }) {
            lease.close()
            return null
        }
        return lease
    }

    /** 取一个没被占的成片路径，并在进程内占住它。 */
    internal fun reserveOutput(
        dir: File,
        atMillis: Long,
        name: String,
        fileNameTemplate: String = com.liverec.desktop.core.FileNamingTemplate.DEFAULT_EXPORT_FILE_TEMPLATE,
    ): File = synchronized(reservedOutputs) {
        val base = baseNameOf(atMillis, name, fileNameTemplate)
        var candidate = canonicalKey(nextFilmFile(dir, atMillis, name, fileNameTemplate))
        var n = 2
        while (candidate in reservedOutputs || ExportLibrary.stemOccupied(candidate)) {
            candidate = canonicalKey(File(dir, "${base}_$n$FILM_SUFFIX"))
            n++
        }
        reservedOutputs += candidate
        candidate
    }

    internal fun releaseOutput(file: File) {
        synchronized(reservedOutputs) { reservedOutputs -= canonicalKey(file) }
    }

    fun isOutputBusy(output: File): Boolean {
        val key = canonicalKey(output)
        if (synchronized(reservedOutputs) { key in reservedOutputs }) return true
        return _jobs.value.any { it.phase == ExportPhase.RUNNING && it.output?.let(::canonicalKey) == key }
    }

    fun jobFor(projectId: String): ExportJob? =
        _jobs.value.firstOrNull { it.projectId == projectId && it.phase == ExportPhase.RUNNING }

    /**
     * 解析本次导出使用的弹幕样式：优先显式覆盖，否则默认继承 `MonitorHost.config.value.danmakuStyle`
     *（无全局宿主或调用方在 `configSnapshot` 显式指定自定义样式时使用快照值）。
     */
    internal fun resolveDanmakuStyle(
        explicit: DanmakuStyleConfig? = null,
        configSnapshot: MonitorConfig? = null,
    ): DanmakuStyleConfig {
        if (explicit != null) return explicit.sanitized()
        val live = EditorHostRegistry.current().currentConfig()?.danmakuStyle
        val snapshot = configSnapshot?.danmakuStyle
        return when {
            live != null && (snapshot == null || snapshot == DanmakuStyleConfig()) -> live.sanitized()
            snapshot != null -> snapshot.sanitized()
            else -> DanmakuStyleConfig()
        }
    }

    /**
     * 解析本次导出使用的弹幕过滤配置：优先显式覆盖，否则默认继承 `MonitorHost.config.value.danmakuFilter`
     *（无全局宿主或调用方在 `configSnapshot` 显式指定自定义过滤规则时使用快照值）。
     */
    internal fun resolveDanmakuFilter(
        explicit: DanmakuFilterConfig? = null,
        configSnapshot: MonitorConfig? = null,
    ): DanmakuFilterConfig {
        if (explicit != null) return explicit.sanitized()
        val live = EditorHostRegistry.current().currentConfig()?.danmakuFilter
        val snapshot = configSnapshot?.danmakuFilter
        return when {
            live != null && (snapshot == null || snapshot == DanmakuFilterConfig()) -> live.sanitized()
            snapshot != null -> snapshot.sanitized()
            else -> DanmakuFilterConfig()
        }
    }

    /** 按实际 `travelMillis` 回溯切片滚动弹幕与 SC；内容过滤由调用方单次执行，礼物横幅另行切片。 */
    internal fun sliceDanmakuForQuickClip(
        danmaku: List<DanmakuItem>,
        startMs: Long,
        endMs: Long,
        includeNormal: Boolean,
        includeSuperChat: Boolean,
        travelMillis: Long = DanmakuLayout.TRAVEL_MILLIS,
        sessionPlatform: PlatformId? = null,
        offsetMillis: Long = 0L,
    ): List<DanmakuItem> {
        val effectiveStart = startMs - offsetMillis
        val effectiveEnd = endMs - offsetMillis
        if (effectiveEnd <= effectiveStart) return emptyList()
        val safeTravel = travelMillis.coerceAtLeast(1_000L)
        val leadWindowStart = effectiveStart - safeTravel
        return danmaku.mapNotNull { item ->
            if (item.kind == DanmakuKind.SUPER_CHAT) {
                if (!includeSuperChat) {
                    null
                } else {
                    val effEnd = item.atMillis + SuperChatLogic.effectiveHoldMillis(item)
                    if (effEnd <= effectiveStart || item.atMillis >= effectiveEnd) {
                        null
                    } else {
                        val cs = maxOf(item.atMillis, effectiveStart) - effectiveStart
                        val ce = minOf(effEnd, effectiveEnd) - effectiveStart
                        item.copy(atMillis = cs, holdMillis = (ce - cs).coerceAtLeast(1L))
                    }
                }
            } else {
                if (includeNormal && item.isScrollingDanmaku(sessionPlatform) &&
                    item.atMillis > leadWindowStart && item.atMillis < effectiveEnd
                ) {
                    item.copy(atMillis = item.atMillis - effectiveStart)
                } else {
                    null
                }
            }
        }
    }

    internal fun sliceChatStreamGiftsForQuickClip(
        items: List<DanmakuItem>,
        startMs: Long,
        endMs: Long,
        windowMillis: Long,
        offsetMillis: Long = 0L,
    ): List<DanmakuItem> {
        val effectiveStart = startMs - offsetMillis
        val effectiveEnd = endMs - offsetMillis
        if (effectiveEnd <= effectiveStart) return emptyList()
        val leadWindowStart = effectiveStart - windowMillis.coerceAtLeast(1_000L)
        return items.mapNotNull { item ->
            if (item.atMillis > leadWindowStart && item.atMillis < effectiveEnd) {
                item.copy(atMillis = item.atMillis - effectiveStart)
            } else {
                null
            }
        }
    }

    /**
     * 开始导出。同一个项目已经在导出时直接返回那个任务。
     *
     * @return 新建或已有的任务 id；[plan] 不可导时 `null`
     */
    fun start(
        projectId: String,
        projectName: String,
        plan: ExportPlan,
        filmsDir: File,
        burnDanmaku: Boolean = false,
        danmakuStyle: DanmakuStyleConfig? = null,
        danmakuFilter: DanmakuFilterConfig? = null,
        subtitleModeOverride: String? = null,
        explicitSubtitles: List<SubtitleCue>? = null,
        options: ClipExportOptions? = null,
        segmentsForDanmaku: List<ClipSegment> = emptyList(),
    ): String? {
        if (plan !is ExportPlan.Ready) return null
        val snapshot = plan.copy(
            slices = plan.slices.toList(),
            audioSlices = plan.audioSlices.toList(),
            pipSlices = plan.pipSlices.toList(),
            textOverlays = plan.textOverlays.toList(),
        )
        val configSnapshot = EditorHostRegistry.current().currentConfig()
        val config = configSnapshot
        val resolvedDanmakuStyle = resolveDanmakuStyle(danmakuStyle, configSnapshot)
        val resolvedDanmakuFilter = resolveDanmakuFilter(danmakuFilter, configSnapshot)
        val effectiveBurnDanmaku = options?.burnDanmaku ?: burnDanmaku
        val effectiveHw = options?.hardwareAcceleration?.takeIf { it.isNotBlank() }
            ?: config?.hardwareAcceleration ?: "auto"
        val effectiveSubtitleMode = subtitleModeOverride
            ?: options?.subtitleMode?.takeIf { it.isNotBlank() }
            ?: configSnapshot?.subtitleExportMode ?: "soft"
        val effectiveSubtitleStyle = options?.subtitleStyle ?: config?.subtitleStyle
        val subtitlesSnapshot = explicitSubtitles?.toList()

        val id: String
        val output: File
        val handle: Job
        synchronized(running) {
            if (shuttingDown) return null
            jobFor(projectId)?.let { return it.id }

            id = UUID.randomUUID().toString()
            val inputs = (
                snapshot.slices.map { it.file } +
                    snapshot.audioSlices.map { it.file } +
                    snapshot.pipSlices.map { it.file }
                ).distinct()
            val exportTemplate = config?.exportFileNameTemplate
                ?: com.liverec.desktop.core.FileNamingTemplate.DEFAULT_EXPORT_FILE_TEMPLATE
            output = reserveOutput(filmsDir, System.currentTimeMillis(), projectName, exportTemplate)
            val subtitleSources = snapshot.slices.filterNot { it.isStill }.map { it.file }.distinct()
            val lease = leaseInputs(inputs, output = output, subtitleSources = subtitleSources) ?: run {
                releaseOutput(output)
                return null
            }
            val subtitleTags = buildList {
                add("剪辑成片")
                if (effectiveBurnDanmaku && (options?.hasAnyDanmakuLayer != false)) {
                    add("含弹幕烧录")
                    if (options?.includeNormalDanmaku == true) add("含普通弹幕")
                    if (options?.includeSuperChat == true) add("含醒目留言")
                    if (options?.burnGiftBanners == true) add("含礼物横幅")
                }
                if (effectiveSubtitleMode == "burn" && !subtitlesSnapshot.isNullOrEmpty()) add("含字幕烧录")
            }
            val job = ExportJob(
                id = id,
                projectId = projectId,
                projectName = projectName,
                message = "准备导出成片…",
                output = output,
                subtitle = subtitleTags.joinToString(" · "),
            )
            _jobs.update { it + job }

            handle = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val danmakuBurn = options?.let {
                        prepareDanmakuBurn(
                            options = it.copy(burnDanmaku = effectiveBurnDanmaku),
                            segments = segmentsForDanmaku,
                            collapseDuplicates = resolvedDanmakuFilter.collapseDuplicates,
                            danmakuFilter = resolvedDanmakuFilter,
                            danmakuOffsetMillis = resolvedDanmakuStyle.offsetMillis,
                        )
                    }
                    // 偏移已在切片阶段计入 items，压制样式归零以免渲染器二次偏移。
                    val burnDanmakuOverlay = danmakuBurn?.overlay?.copy(
                        style = resolvedDanmakuStyle.copy(offsetMillis = 0L),
                    )
                    val outcome = FilmExporter.export(
                        plan = snapshot,
                        output = output,
                        ffmpegBin = config?.let { FFmpegEngine.resolveFfmpegPath(it.ffmpegPath) }
                            ?: EditorHostRegistry.current().resolveFfmpegPath(),
                        hardwareAcceleration = effectiveHw,
                        subtitleMode = effectiveSubtitleMode,
                        subtitleStyle = effectiveSubtitleStyle,
                        burnDanmakuOverlay = burnDanmakuOverlay,
                        burnDanmaku = if (options != null) burnDanmakuOverlay != null else effectiveBurnDanmaku,
                        danmakuStyle = resolvedDanmakuStyle,
                        // options 分支已在 prepareDanmakuBurn 中完成过滤，避免导出器再次过滤；旧调用保留原过滤路径。
                        danmakuFilter = if (options == null) resolvedDanmakuFilter else null,
                        explicitSubtitles = subtitlesSnapshot,
                        onStage = { stage -> mutate(id) { it.copy(message = stage) } },
                        onProgress = { p -> mutate(id) { it.copy(progress = p) } },
                        canvasSettings = options?.canvasSettings ?: ClipCanvasSettings(),
                    )
                    when (outcome) {
                        is FilmOutcome.Done -> withContext(NonCancellable) {
                            val completedOutcome = danmakuBurn?.note?.let { note ->
                                outcome.copy(notes = outcome.notes + note)
                            } ?: outcome
                            mutate(id) {
                                it.copy(
                                    phase = ExportPhase.COMPLETED,
                                    progress = 1f,
                                    message = formatExportDoneMessage(completedOutcome),
                                    output = outcome.output,
                                )
                            }
                            runCatching {
                                EditorHostRegistry.current().onFilmExported(outcome.output)
                                val outCanonical = outcome.output.canonicalFile
                                if (outCanonical.toPath().startsWith(EditorHostRegistry.current().recordingsRoot().canonicalFile.toPath())) {
                                    RecordingStorage.notifyChanged()
                                }
                            }
                        }
                        is FilmOutcome.Failed -> mutate(id) {
                            it.copy(phase = ExportPhase.FAILED, message = outcome.reason)
                        }
                    }
                } catch (e: CancellationException) {
                    mutate(id) { it.copy(phase = ExportPhase.CANCELLED, message = "已取消") }
                    throw e
                } catch (e: Exception) {
                    AppLog.e(TAG, "导出异常：${e.message}", e)
                    mutate(id) { it.copy(phase = ExportPhase.FAILED, message = e.message ?: "未知异常") }
                }
            }

            running[id] = handle
            handle.invokeOnCompletion { cause ->
                // 兜底：若协程在进入 try 前（LAZY 窗口或调度器排队期）被取消/异常终止，绝不让 _jobs 永久停留在 RUNNING
                mutate(id) { existing ->
                    if (existing.phase != ExportPhase.RUNNING) {
                        existing
                    } else if (cause is CancellationException) {
                        existing.copy(phase = ExportPhase.CANCELLED, message = "已取消")
                    } else {
                        existing.copy(phase = ExportPhase.FAILED, message = cause?.message ?: "导出已终止")
                    }
                }
                // 任务结束（成功/失败/取消）都释放占位，否则同一个路径永远拿不到第二次
                releaseOutput(output)
                synchronized(running) {
                    lease.close()
                    running.remove(id)
                }
            }
        }
        handle.start()
        return id
    }

    /** 原子预留一个未被占用的切片临时输出路径（统一规范化键，防止并发切片撞名 clip_001.mp4）。 */
    internal fun reserveClipFile(dir: File): File = synchronized(reservedOutputs) {
        var idx = RecordingStorage.nextClipIndexIn(dir)
        var candidate = canonicalKey(RecordingStorage.clipIn(dir, idx))
        while (candidate in reservedOutputs || ExportLibrary.stemOccupied(candidate)) {
            idx++
            candidate = canonicalKey(RecordingStorage.clipIn(dir, idx))
        }
        reservedOutputs += candidate
        candidate
    }

    internal fun resolveQuickClipFiles(request: QuickClipExportRequest): List<File> {
        if (request.files.isNotEmpty()) return request.files
        val dir = request.sessionDir ?: return emptyList()
        val best = RecordingStorage.bestVideoIn(dir)
        if (best != null && best.extension.lowercase() in setOf("mp4", "mkv")) {
            return listOf(best)
        }
        return RecordingStorage.segments(dir).ifEmpty { listOfNotNull(best) }
    }

    private fun isRecordingSessionDir(dir: File, exportRoot: File): Boolean {
        if (canonicalKey(dir) == canonicalKey(exportRoot)) return false
        if (SessionMetaStore.read(dir) != null) return true
        if (RecordingStorage.segments(dir).isNotEmpty()) return true
        if (DanmakuStore.hasDanmaku(dir)) return true
        return false
    }

    internal fun quickClipFingerprint(request: QuickClipExportRequest): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun field(value: Any?) {
            val bytes = value.toString().toByteArray(Charsets.UTF_8)
            val n = bytes.size
            digest.update(byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()))
            digest.update(bytes)
        }
        field(request.sessionDir?.let(::canonicalPathOf)); field(request.exportRoot?.let(::canonicalPathOf))
        field(request.title); field(request.ffmpegPath); field(request.configSnapshot.hardwareAcceleration)
        field(request.files.size); request.files.forEach { field(canonicalPathOf(it)) }
        field(request.ranges.size); request.ranges.forEach { field(it.startMillis); field(it.endMillis) }
        field(request.burnDanmaku); field(request.burnSuperChat); field(request.danmakuPreFiltered)
        field(request.burnGiftBanners); field(request.sessionPlatform?.key)
        field(request.burnSubtitles); field(request.autoRecognizeSubtitles)
        if (request.burnDanmaku || request.burnSuperChat || request.burnGiftBanners) {
            field(resolveDanmakuStyle(request.danmakuStyle, request.configSnapshot))
            field(resolveDanmakuFilter(request.danmakuFilter, request.configSnapshot))
        }
        if (request.burnSubtitles || request.autoRecognizeSubtitles) field(request.subtitleStyle)
        if (request.autoRecognizeSubtitles) with(request.configSnapshot) {
            // 只把识别/翻译快照喂给摘要，密钥和字幕正文不进入任务 ID 或日志。
            listOf(subtitleModel, subtitleModuleEnabled, subtitleEngineMode, subtitleAllowNetwork, subtitleLanguage,
                subtitleAsrApiUrl, subtitleAsrApiKey, subtitleAsrModel, subtitleModelMode, subtitleAsrModelOverride,
                subtitleTranslate, subtitleRecognizeOnly, subtitleTranslateApiUrl, subtitleTranslateApiKey, subtitleTranslateModel,
                subtitleTargetLanguage, subtitleTranslationBackendOverride, subtitleTranslationBaseUrlOverride,
                subtitleTranslationModelOverride, subtitleSourceLanguageOverride, subtitleTargetLanguageOverride,
                subtitleDomainStyleOverride, subtitleExecutablePath, subtitleProjectPath, ffmpegPath).forEach(::field)
        }
        field(request.existingSubtitles.size); request.existingSubtitles.forEach(::field)
        field(request.danmaku.size); request.danmaku.forEach(::field)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest.digest())
    }

    /** 使用实际命中的首个切片；整场成片查 sidecar，原始 FLV 用该段在 session.json 中的起点。 */
    internal fun archiveSourceOffset(sessionDir: File, first: ExportSlice, compactStartMillis: Long): Long {
        val local = first.inMillis
        val span = SessionMediaTimeline.read(first.file)?.spans?.firstOrNull {
            local >= it.mediaStartMillis && local < it.mediaEndMillis
        }
        if (span != null) return span.sourceStartMillis + (local - span.mediaStartMillis).coerceAtMost(span.sourceDurationMillis - 1)
        val segment = SessionMetaStore.read(sessionDir)?.segments?.firstOrNull { it.name == first.file.name }
        return segment?.let { it.startMillis + local } ?: compactStartMillis
    }

    /**
     * 启动播放器快速切片导出任务（支持自动识别所选片段字幕并按自定义样式烧录），
     * 统一注册到 [jobs]，在「转码队列」实时展示当前执行步骤、百分比并支持取消。
     * 对相同在途选区请求原子去重，避免连点重复入队。
     */
    fun startQuickClip(request: QuickClipExportRequest): String {
        val effectiveFiles = resolveQuickClipFiles(request).toList()
        val session = request.sessionDir?.takeIf { dir ->
            standaloneSubtitleTarget(dir, effectiveFiles) == null && isRecordingSessionDir(dir, request.exportRoot ?: ExportLibrary.root())
        }
        val resolvedStyle = resolveDanmakuStyle(request.danmakuStyle, request.configSnapshot)
        val resolvedFilter = resolveDanmakuFilter(request.danmakuFilter, request.configSnapshot)
        return enqueueQuickClip(request.copy(
            sessionDir = session,
            files = effectiveFiles,
            ranges = request.ranges.toList(),
            existingSubtitles = request.existingSubtitles.toList(),
            danmaku = request.danmaku.toList(),
            danmakuStyle = resolvedStyle,
            danmakuFilter = resolvedFilter,
        ))
    }

    private fun enqueueQuickClip(request: QuickClipExportRequest): String {
        val fingerprint = quickClipFingerprint(request)
        val effectiveFiles = request.files
        val id: String
        val handle: Job
        synchronized(running) {
            runningQuickClipKeys[fingerprint]?.let { existingId ->
                if (existingId in running) return existingId
            }
            id = "clip-${UUID.randomUUID()}"
            val firstFile = effectiveFiles.firstOrNull()
            val fallbackName = request.sessionDir?.name?.takeIf { it.isNotBlank() }
                ?: firstFile?.nameWithoutExtension?.takeIf { it.isNotBlank() }
                ?: "视频"
            val projectId = "quick-clip:${request.sessionDir?.name ?: firstFile?.name ?: "standalone"}"
            val jobTitle = "切片「${request.title.ifBlank { fallbackName }}」"
            val jobSubtitle = formatQuickClipSummary(request)
            val initialJob = ExportJob(
                id = id,
                projectId = projectId,
                projectName = jobTitle,
                phase = ExportPhase.RUNNING,
                progress = 0f,
                message = "准备切片导出…",
                output = null,
                subtitle = jobSubtitle,
            )
            val lease = if (shuttingDown) null else leaseInputs(effectiveFiles, request.sessionDir)
            if (lease == null) {
                val reason = when {
                    shuttingDown -> "应用正在退出"
                    effectiveFiles.any { !it.isFile } -> "视频源文件不存在"
                    else -> "视频源正在删除或归档，请稍后重试"
                }
                _jobs.update { it + initialJob.copy(phase = ExportPhase.FAILED, message = reason) }
                return id
            }
            _jobs.update { it + initialJob }
            runningQuickClipKeys[fingerprint] = id
            handle = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                try {
                    runQuickClip(id, request, effectiveFiles)
                } catch (e: CancellationException) {
                    mutate(id) { it.copy(phase = ExportPhase.CANCELLED, message = "已取消") }
                    throw e
                } catch (e: Exception) {
                    AppLog.e(TAG, "切片导出异常：${e.message}", e)
                    mutate(id) { it.copy(phase = ExportPhase.FAILED, message = e.message ?: "切片导出失败") }
                }
            }
            running[id] = handle
            handle.invokeOnCompletion { cause ->
                mutate(id) { existing ->
                    if (existing.phase != ExportPhase.RUNNING) {
                        existing
                    } else if (cause is CancellationException) {
                        existing.copy(phase = ExportPhase.CANCELLED, message = "已取消")
                    } else {
                        existing.copy(phase = ExportPhase.FAILED, message = cause?.message ?: "切片导出已终止")
                    }
                }
                synchronized(running) {
                    lease.close()
                    running.remove(id)
                    if (runningQuickClipKeys[fingerprint] == id) {
                        runningQuickClipKeys.remove(fingerprint)
                    }
                }
            }
        }
        handle.start()
        return id
    }

    private suspend fun runQuickClip(id: String, request: QuickClipExportRequest, effectiveFiles: List<File>) {
        val dir = request.sessionDir
        val ranges = request.ranges
        if (ranges.isEmpty()) {
            mutate(id) { it.copy(phase = ExportPhase.FAILED, message = "未选择任何切片区间") }
            return
        }
        if (effectiveFiles.isEmpty()) {
            mutate(id) { it.copy(phase = ExportPhase.FAILED, message = "未找到可供截取的视频源文件") }
            return
        }
        effectiveFiles.firstOrNull { !it.isFile }?.let { missing ->
            mutate(id) { it.copy(phase = ExportPhase.FAILED, message = "视频源文件不存在：${missing.name}") }
            return
        }

        val effectivePlatform = request.sessionPlatform ?: dir?.let { SessionMetaStore.read(it)?.platform }
        val resolvedDanmakuStyle = resolveDanmakuStyle(request.danmakuStyle, request.configSnapshot)
        val resolvedDanmakuFilter = resolveDanmakuFilter(request.danmakuFilter, request.configSnapshot)
        val effectiveBurnNormal = request.burnDanmaku && resolvedDanmakuStyle.showNormal
        val effectiveBurnSc = request.burnSuperChat && resolvedDanmakuStyle.showSuperChat
        val scrollingAndSuperChats = request.danmaku.filter { item ->
            if (item.kind == DanmakuKind.SUPER_CHAT) effectiveBurnSc
            else effectiveBurnNormal && item.isScrollingDanmaku(effectivePlatform)
        }
        // 先在整场坐标中过滤，再切片；已过滤的快照绝不再次折叠或限流。
        val filteredScrollingAndSuperChats = if (request.danmakuPreFiltered) {
            scrollingAndSuperChats
        } else {
            DanmakuFilter.apply(scrollingAndSuperChats, resolvedDanmakuFilter)
        }
        val giftBanners = if (request.burnGiftBanners) {
            val sourceGifts = request.danmaku.filter {
                it.kind != DanmakuKind.SUPER_CHAT && it.isGiftBannerEvent(effectivePlatform)
            }
            if (request.danmakuPreFiltered) {
                // 只能保留调用方快照中仍存在的礼物，不能用未对齐的原始场次弹幕回填。
                sourceGifts
            } else {
                DanmakuFilter.apply(
                    sourceGifts,
                    resolvedDanmakuFilter.copy(
                        // 礼物层由本次勾选决定；仍遵守关键词、用户等内容规则。
                        allowGift = true,
                        allowMember = true,
                        // 礼物事件交给横幅连击聚合，不挤占滚动弹幕密度，也不折叠丢失金额/数量。
                        collapseDuplicates = false,
                        maxPerSecond = 0,
                    ),
                )
            }
        } else {
            emptyList()
        }

        val targetExportRoot = request.exportRoot ?: ExportLibrary.root()
        val standaloneStageDir = if (dir == null) File(File(targetExportRoot, ".clip-tmp"), id) else null
        val stageDir = dir ?: checkNotNull(standaloneStageDir)

        val anyRangeNeedsRecognize = request.autoRecognizeSubtitles && ranges.any { r ->
            sliceCues(request.existingSubtitles, r.startMillis, r.endMillis).isEmpty()
        }
        val subtitleOptions = if (anyRangeNeedsRecognize) {
            mutate(id) { it.copy(progress = 0.01f, message = "检查语音字幕引擎…") }
            prepareSubtitleOptions(request.configSnapshot)
        } else null

        mutate(id) { it.copy(progress = 0.02f, message = "探测视频时长信息…") }
        val clipFiles = effectiveFiles.map { file ->
            currentCoroutineContext().ensureActive()
            val dur = MediaProbe.probe(file, request.ffmpegPath).durationMillis
            if (dur <= 0L) {
                mutate(id) { it.copy(phase = ExportPhase.FAILED, message = "无法确定 ${file.name} 的视频时长") }
                return
            }
            file to dur
        }

        var successCount = 0
        var failedCount = 0
        var archivedCount = 0
        var lastOutput: File? = null
        val notes = mutableListOf<String>()
        var lastFailureReason: String? = null
        val rangeSpan = 0.96f / ranges.size.coerceAtLeast(1)

        try {
            ranges.forEachIndexed { idx, range ->
                currentCoroutineContext().ensureActive()
                val prefix = if (ranges.size > 1) "第 ${idx + 1}/${ranges.size} 段 · " else ""
                val baseP = 0.02f + idx * rangeSpan
                fun rangeProgress(local: Float): Float = (baseP + local.coerceIn(0f, 1f) * rangeSpan).coerceIn(0f, 0.99f)

                val outputFile = reserveClipFile(stageDir)
                var tempAudioWav: File? = null
                try {
                    val slices = quickClipSlices(clipFiles, range.startMillis, range.endMillis)
                    if (slices.isEmpty()) {
                        failedCount++
                        lastFailureReason = "${prefix}所选时间段超出视频有效范围"
                        return@forEachIndexed
                    }

                    // 1) 按当前选区与已有字幕的实际交集决定是否做片段级识别
                    val existingRangeCues = sliceCues(request.existingSubtitles, range.startMillis, range.endMillis)
                    val recognizeThisRange = request.autoRecognizeSubtitles && existingRangeCues.isEmpty() && subtitleOptions != null
                    val clipSubtitles: List<SubtitleCue> = if (recognizeThisRange) {
                        mutate(id) {
                            it.copy(
                                progress = rangeProgress(0.03f),
                                message = "${prefix}提取切片音频准备识别字幕…",
                            )
                        }
                        val wav = File.createTempFile("liverec-clip-asr-", ".wav").also { tempAudioWav = it }
                        when (FFmpegEngine.extractSlicesAudioWavStatus(slices, wav, request.ffmpegPath)) {
                            FFmpegEngine.AudioExtractStatus.NO_AUDIO -> {
                                notes += "${prefix}所选片段不含音轨，已按无字幕导出"
                                emptyList()
                            }
                            FFmpegEngine.AudioExtractStatus.FAILED -> {
                                error("切片音频提取失败")
                            }
                            FFmpegEngine.AudioExtractStatus.OK -> {
                                mutate(id) {
                                    it.copy(
                                        progress = rangeProgress(0.08f),
                                        message = "${prefix}识别切片字幕中…",
                                    )
                                }
                                val asrResult = BuiltInSubtitleEngine.recognize(
                                    video = wav,
                                    options = subtitleOptions!!,
                                    onProgress = { stage, p ->
                                        mutate(id) {
                                            it.copy(
                                                progress = rangeProgress(0.08f + 0.34f * p.coerceIn(0f, 1f)),
                                                message = "${prefix}字幕识别：$stage",
                                            )
                                        }
                                    },
                                    authorize = {
                                        com.liverec.desktop.translate.SubtitleService.checkLiveAuthorization(subtitleOptions)
                                    },
                                )
                                if (asrResult.warnings.isNotEmpty()) {
                                    notes += asrResult.warnings
                                }
                                if (asrResult.cues.isEmpty()) {
                                    notes += "${prefix}未检测到有效语音，已按无字幕导出"
                                }
                                asrResult.cues
                            }
                        }
                    } else {
                        existingRangeCues
                    }

                    val effectiveBurnSub = (request.burnSubtitles || recognizeThisRange) && clipSubtitles.isNotEmpty()
                    val encodeStart = if (recognizeThisRange) 0.44f else 0.05f

                    // 2) 分别截取滚动弹幕/SC 与跨入点仍有效的礼物横幅，已计入 offsetMillis 偏移并归零到当前切片。
                    val danmakuOffsetMs = resolvedDanmakuStyle.offsetMillis
                    val bakedDanmakuStyle = resolvedDanmakuStyle.copy(offsetMillis = 0L)
                    val danmakuOverlay = if (effectiveBurnNormal || effectiveBurnSc || request.burnGiftBanners) {
                        mutate(id) {
                            it.copy(
                                progress = rangeProgress(encodeStart),
                                message = "${prefix}准备弹幕/SC/礼物烧录轨…",
                            )
                        }
                        val isChatStream = resolvedDanmakuStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM
                        val leadWindowMs = if (isChatStream) {
                            DanmakuChatLayout.windowMillisFor(resolvedDanmakuStyle.speedFactor)
                        } else {
                            DanmakuLayout.travelMillisFor(resolvedDanmakuStyle.speedFactor)
                        }
                        val sliced = sliceDanmakuForQuickClip(
                            danmaku = filteredScrollingAndSuperChats,
                            startMs = range.startMillis,
                            endMs = range.endMillis,
                            includeNormal = effectiveBurnNormal,
                            includeSuperChat = effectiveBurnSc,
                            travelMillis = leadWindowMs,
                            sessionPlatform = effectivePlatform,
                            offsetMillis = danmakuOffsetMs,
                        )
                        // 传统滚动用横幅连击持留切片；聊天流模式下与正文统一按 chatWindow 保留入点前仍在流内的礼物/上舰。
                        val slicedGifts = if (isChatStream) {
                            if (!request.burnGiftBanners) emptyList()
                            else sliceChatStreamGiftsForQuickClip(
                                items = giftBanners,
                                startMs = range.startMillis,
                                endMs = range.endMillis,
                                windowMillis = leadWindowMs,
                                offsetMillis = danmakuOffsetMs,
                            )
                        } else {
                            GiftBannerLogic.sliceBannersForClip(
                                items = giftBanners,
                                clipStartMs = range.startMillis,
                                clipEndMs = range.endMillis,
                                sessionPlatform = effectivePlatform,
                                offsetMillis = danmakuOffsetMs,
                            )
                        }
                        DanmakuOverlaySpec(
                            items = (sliced + slicedGifts).sortedBy { it.atMillis },
                            includeNormal = effectiveBurnNormal,
                            includeSuperChat = effectiveBurnSc,
                            style = bakedDanmakuStyle,
                            filter = null,
                            includeGiftBanners = request.burnGiftBanners,
                            sessionPlatform = effectivePlatform,
                        ).takeIf { it.items.isNotEmpty() }
                    } else null

                    // 3) 仅按实际命中的切片数与烧录开关决定是否重编码
                    val needTranscode = danmakuOverlay != null || effectiveBurnSub || slices.size > 1
                    val ok = if (needTranscode) {
                        val duration = slices.sumOf { it.durationMillis }
                        val plan = ExportPlan.Ready(slices, emptyList(), duration, 0L)
                        val subMode = when {
                            effectiveBurnSub -> "burn"
                            clipSubtitles.isNotEmpty() -> "soft"
                            else -> "none"
                        }
                        val outcome = FilmExporter.export(
                            plan = plan,
                            output = outputFile,
                            ffmpegBin = request.ffmpegPath,
                            hardwareAcceleration = request.configSnapshot.hardwareAcceleration,
                            subtitleMode = subMode,
                            burnDanmakuOverlay = danmakuOverlay,
                            danmakuStyle = bakedDanmakuStyle,
                            // 快照已在上游过滤，禁止 FilmExporter 回退到全局规则后再次折叠或误删礼物。
                            danmakuFilter = null,
                            subtitleStyle = if (effectiveBurnSub) request.subtitleStyle else null,
                            explicitSubtitles = clipSubtitles,
                            onStage = { stage ->
                                mutate(id) { it.copy(message = "${prefix}$stage") }
                            },
                            onProgress = { p ->
                                mutate(id) {
                                    it.copy(
                                        progress = rangeProgress(encodeStart + (0.95f - encodeStart) * p.coerceIn(0f, 1f)),
                                    )
                                }
                            },
                        )
                        when (outcome) {
                            is FilmOutcome.Done -> {
                                notes += outcome.notes
                                true
                            }
                            is FilmOutcome.Failed -> {
                                failedCount++
                                lastFailureReason = "${prefix}${outcome.reason}"
                                false
                            }
                        }
                    } else {
                        mutate(id) {
                            it.copy(
                                progress = rangeProgress(0.35f),
                                message = "${prefix}正在无损极速切片…",
                            )
                        }
                        val singleSlice = slices[0]
                        val cutOk = FFmpegEngine.cutClipMillis(
                            inputFile = singleSlice.file,
                            outputFile = outputFile,
                            startMillis = singleSlice.inMillis,
                            durationMillis = singleSlice.durationMillis,
                            burnDanmakuFile = null,
                            ffmpegBin = request.ffmpegPath,
                        )
                        if (cutOk && clipSubtitles.isNotEmpty()) {
                            runCatching {
                                AtomicFiles.writeTextAtomic(
                                    File(outputFile.parentFile, outputFile.nameWithoutExtension + ".srt"),
                                    formatSrt(clipSubtitles),
                                )
                            }.onFailure { err ->
                                notes += "${prefix}视频已导出，外挂字幕写入失败：${err.message}"
                            }
                        }
                        if (!cutOk) {
                            failedCount++
                            lastFailureReason = "${prefix}无损切片执行失败，详情见日志"
                        }
                        cutOk
                    }

                    // 4) 归档至「导出作品」（已落盘后在 NonCancellable 中提交归档并通知刷新）
                    if (ok) {
                        withContext(NonCancellable) {
                            mutate(id) {
                                it.copy(
                                    progress = rangeProgress(0.97f),
                                    message = "${prefix}归档至「导出作品」…",
                                )
                            }
                            val archived = if (dir != null) {
                                ExportLibrary.archiveClip(
                                    clipFile = outputFile,
                                    sessionDir = dir,
                                    offsetInVideoMillis = archiveSourceOffset(dir, slices.first(), range.startMillis),
                                    fallbackAnchorName = request.title,
                                    rootDir = targetExportRoot,
                                    fileNameTemplate = request.configSnapshot.exportFileNameTemplate,
                                )
                            } else {
                                ExportLibrary.archiveStandaloneClip(
                                    clipFile = outputFile,
                                    sourceFiles = effectiveFiles,
                                    offsetInVideoMillis = range.startMillis,
                                    fallbackTitle = request.title,
                                    rootDir = targetExportRoot,
                                    fileNameTemplate = request.configSnapshot.exportFileNameTemplate,
                                )
                            }
                            if (archived != null) {
                                successCount++
                                archivedCount++
                                lastOutput = archived
                            } else if (dir != null) {
                                successCount++
                                notes += "${prefix}归档失败，切片及已有字幕保留在 ${outputFile.absolutePath} 旁"
                                lastOutput = outputFile
                            } else {
                                failedCount++
                                lastFailureReason = "${prefix}切片归档至导出目录失败"
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failedCount++
                    lastFailureReason = "${prefix}${e.message ?: "处理异常"}"
                    AppLog.w(TAG, "切片选区 #${idx + 1} 失败：${e.message}", e)
                } finally {
                    tempAudioWav?.delete()
                    releaseOutput(outputFile)
                }
            }
        } finally {
            if (standaloneStageDir != null) {
                finishStandaloneStage(standaloneStageDir)?.let { retained ->
                    val hint = "未归档文件保留在 ${retained.absolutePath}"
                    if (failedCount > 0) lastFailureReason = listOfNotNull(lastFailureReason, hint).joinToString("；")
                    else notes += hint
                    AppLog.w(TAG, hint)
                }
            }
        }

        withContext(NonCancellable) {
            if (successCount == 0) {
                mutate(id) {
                    it.copy(
                        phase = ExportPhase.FAILED,
                        message = lastFailureReason ?: "切片导出失败，详情见日志",
                    )
                }
            } else {
                val baseMsg = when {
                    failedCount > 0 ->
                        "已导出 $successCount/${ranges.size} 个切片（$failedCount 段失败：${lastFailureReason ?: "见日志"}）"
                    archivedCount == successCount ->
                        "已导出 $successCount 个切片至「导出作品」"
                    else ->
                        "已导出 $successCount 个切片（$archivedCount 个已归档）"
                }
                val noteSuffix = notes.distinct().takeIf { it.isNotEmpty() }?.joinToString("；")?.let { "（$it）" }.orEmpty()
                mutate(id) {
                    it.copy(
                        phase = ExportPhase.COMPLETED,
                        progress = 1f,
                        message = baseMsg + noteSuffix,
                        output = lastOutput,
                    )
                }
            }
        }
    }

    /** 归档才有权移走已编码的文件；finally 不销毁尚未提交的视频或字幕。 */
    internal fun finishStandaloneStage(stage: File): File? {
        if (!stage.isDirectory) return null
        val tmpRoot = stage.parentFile
        val entries = stage.listFiles()
        val retained = if (entries == null || entries.any { it.extension in setOf("srt", "mp4") }) {
            // 首选移出临时树。若 Windows 禁止移动目录，标记留在原地供手动恢复。
            runCatching { File(stage, FilmExporter.CLIP_RECOVERY_MARKER).createNewFile() }
            val recovery = File(tmpRoot.parentFile, "未归档-${stage.name}")
            runCatching { Files.move(stage.toPath(), recovery.toPath()); recovery }.getOrElse { stage }
        } else {
            stage.deleteRecursively()
            null
        }
        tmpRoot.delete() // 只可能删除空目录，不能影响其他并发任务
        return retained
    }

    /** 仅取消运行中的播放器快速切片任务（供应用退出清理使用）。 */
    fun cancelQuickClips() {
        val clipIds = _jobs.value
            .filter { it.phase == ExportPhase.RUNNING && it.id.startsWith("clip-") }
            .map { it.id }
        clipIds.forEach(::cancel)
    }

    fun cancel(id: String) {
        synchronized(running) { running[id]?.cancel() }
    }

    /**
     * 取消指定导出任务并等待协程（含底层 FFmpeg 进程终止与文件句柄释放）退出。
     * @return 任务不存在或已在 [timeoutMillis] 内彻底结束返回 `true`；超时返回 `false`。
     */
    suspend fun cancelAndJoin(id: String, timeoutMillis: Long = 5_000L): Boolean {
        val handle = synchronized(running) { running[id] } ?: return true
        handle.cancel()
        val done = withTimeoutOrNull(timeoutMillis.coerceAtLeast(1L)) {
            handle.join()
            true
        }
        return done == true
    }

    fun cancelAll() {
        val jobs = synchronized(running) { running.values.toList() }
        jobs.forEach { it.cancel() }
    }

    /** 拒绝新的提交，共用一个退出时限（不是每个任务各等一次）。 */
    suspend fun shutdownAndJoin(timeoutMillis: Long): Boolean {
        val handles = synchronized(running) {
            shuttingDown = true
            running.values.toList()
        }
        handles.forEach { it.cancel() }
        return withTimeoutOrNull(timeoutMillis) { handles.joinAll(); true } == true
    }

    internal fun isJobActive(id: String): Boolean = synchronized(running) { id in running }

    fun dismiss(id: String) {
        cancel(id)
        _jobs.update { list -> list.filterNot { it.id == id } }
    }

    fun clearFinished() {
        _jobs.update { list -> list.filter { it.phase == ExportPhase.RUNNING } }
    }

    /** 弹幕压制的准备结果：[overlay] 为 null 时不压；[note] 不为 null 时补进导出结果的说明里。 */
    internal data class DanmakuBurn(val overlay: DanmakuOverlaySpec?, val note: String? = null)

    /**
     * 按 [options] 准备要压进成片的弹幕。
     *
     * 读不到弹幕不拦导出：成片照常出，只在结果里说一句「已按无弹幕导出」——
     * 勾了压制却拿到一份没有弹幕的成片，不说一声的话看起来就像压制坏了。
     *
     * [collapseDuplicates] 跟随设置里的「重复弹幕折叠」，与播放页切片、整场压制保持一致。
     */
    internal suspend fun prepareDanmakuBurn(
        options: ClipExportOptions,
        segments: List<ClipSegment>,
        collapseDuplicates: Boolean,
        recordingsRoot: File = RecordingStorage.root(),
        danmakuFilter: DanmakuFilterConfig? = null,
        materialOf: ((ClipSource) -> ClipMaterial?)? = null,
        danmakuOffsetMillis: Long = 0L,
    ): DanmakuBurn {
        if (!options.burnDanmaku) return DanmakuBurn(overlay = null)
        if (!options.hasAnyDanmakuLayer) {
            return DanmakuBurn(overlay = null, note = "没有勾选普通弹幕、礼物横幅或醒目留言，已按无弹幕导出")
        }
        if (segments.isEmpty()) {
            AppLog.w(TAG, "要求压制弹幕，但调用方没有传 segmentsForDanmaku")
            return DanmakuBurn(overlay = null, note = NO_DANMAKU_NOTE)
        }

        val projection = withContext(Dispatchers.IO) {
            projectDanmakuForBurn(options, segments, recordingsRoot, danmakuFilter, materialOf, danmakuOffsetMillis)
        }
        val cleanFilter = danmakuFilter?.sanitized()
        val filteredScrollingAndSuperChats = when {
            cleanFilter != null -> {
                // 图层选择与每场平台已先判定；滚动弹幕与 SC 保留通用折叠和密度限流。
                val filterForSelectedLayers = cleanFilter.copy(
                    allowChat = true,
                    allowGift = true,
                    allowSuperChat = true,
                    allowMember = true,
                    allowOther = true,
                    collapseDuplicates = cleanFilter.collapseDuplicates || collapseDuplicates,
                    duplicateWindowMillis = if (cleanFilter.collapseDuplicates) {
                        cleanFilter.duplicateWindowMillis
                    } else {
                        DanmakuFilterConfig.DEFAULT_DUPLICATE_WINDOW_MILLIS
                    },
                )
                DanmakuFilter.apply(projection.scrollingAndSuperChats, filterForSelectedLayers)
            }
            collapseDuplicates -> collapseDuplicateDanmaku(projection.scrollingAndSuperChats)
            else -> projection.scrollingAndSuperChats
        }
        val filteredGiftBanners = if (cleanFilter != null) {
            val filterForSelectedLayers = cleanFilter.copy(
                allowChat = true,
                allowGift = true,
                allowSuperChat = true,
                allowMember = true,
                allowOther = true,
                collapseDuplicates = false,
                maxPerSecond = 0,
            )
            DanmakuFilter.apply(projection.giftBanners, filterForSelectedLayers)
        } else {
            projection.giftBanners
        }
        val items = (filteredScrollingAndSuperChats + filteredGiftBanners).sortedBy { it.atMillis }
        if (items.isEmpty()) return DanmakuBurn(overlay = null, note = NO_DANMAKU_NOTE)

        return DanmakuBurn(
            overlay = DanmakuOverlaySpec(
                items = items,
                includeNormal = options.includeNormalDanmaku,
                includeSuperChat = options.includeSuperChat,
                includeGiftBanners = options.burnGiftBanners,
                sessionPlatform = projection.sessionPlatform,
            ),
        )
    }

    private data class SessionDanmaku(
        val platform: PlatformId?,
        val scrollingAndSuperChats: List<DanmakuItem>,
        val giftBanners: List<DanmakuItem>,
    )

    private data class ProjectedBurnDanmaku(
        val scrollingAndSuperChats: List<DanmakuItem>,
        val giftBanners: List<DanmakuItem>,
        val sessionPlatform: PlatformId?,
    )

    private fun projectDanmakuForBurn(
        options: ClipExportOptions,
        segments: List<ClipSegment>,
        recordingsRoot: File,
        danmakuFilter: DanmakuFilterConfig?,
        materialOf: ((ClipSource) -> ClipMaterial?)?,
        danmakuOffsetMillis: Long = 0L,
    ): ProjectedBurnDanmaku {
        val cache = mutableMapOf<File, SessionDanmaku>()
        val materialCache = mutableMapOf<ClipSource, ClipMaterial?>()
        val resolveMaterial = materialOf ?: ClipMaterialResolver(
            recordingsRoot = recordingsRoot,
            projectDir = recordingsRoot,
        )::resolve
        val platforms = mutableSetOf<PlatformId?>()
        val projectedScrollingAndSuperChats = ArrayList<DanmakuItem>()
        val projectedGiftBanners = ArrayList<DanmakuItem>()
        var projectOffset = 0L
        for (segment in segments) {
            if (segment !is ClipSegment.Video || segment.source.kind != ClipSourceKind.SESSION) {
                projectOffset += segment.durationMillis
                continue
            }
            if (segment.inMillis >= segment.outMillis) continue

            val dir = RecordingStorage.resolveRelative(recordingsRoot, segment.source.ref)
            if (dir == null) {
                projectOffset += segment.durationMillis
                continue
            }
            val source = cache.getOrPut(dir) {
                val platform = SessionMetaStore.read(dir)?.platform
                val scrollingAndSuperChats = ArrayList<DanmakuItem>()
                val giftBanners = ArrayList<DanmakuItem>()
                for (item in DanmakuStore.read(dir)) {
                    when {
                        item.kind == DanmakuKind.SUPER_CHAT -> if (
                            options.includeSuperChat && (danmakuFilter?.allowSuperChat != false)
                        ) scrollingAndSuperChats += item
                        item.isGiftBannerEvent(platform) -> if (options.burnGiftBanners) giftBanners += item
                        options.includeNormalDanmaku && item.isScrollingDanmaku(platform) &&
                            isAllowedByDanmakuFilterKind(item.kind, danmakuFilter) -> scrollingAndSuperChats += item
                    }
                }
                SessionDanmaku(platform, scrollingAndSuperChats, giftBanners)
            }
            platforms += source.platform
            val speed = sanitizeSpeed(segment.speed)
            val usableParts = materialCache.getOrPut(segment.source) { resolveMaterial(segment.source) }
                ?.parts
                .orEmpty()
                .filter { it.endMillis > it.startMillis }
            val contiguousSpans = ArrayList<Pair<Long, Long>>(usableParts.size)
            for (part in usableParts.sortedBy { it.startMillis }) {
                val last = contiguousSpans.lastOrNull()
                if (last != null && part.startMillis <= last.second) {
                    contiguousSpans[contiguousSpans.lastIndex] = last.first to maxOf(last.second, part.endMillis)
                } else {
                    contiguousSpans += part.startMillis to part.endMillis
                }
            }
            val windows = if (usableParts.isEmpty()) {
                listOf(Triple(Long.MIN_VALUE, segment.inMillis, segment.outMillis))
            } else {
                contiguousSpans.mapNotNull { (spanStart, spanEnd) ->
                    val start = maxOf(segment.inMillis, spanStart)
                    val end = minOf(segment.outMillis, spanEnd)
                    if (end > start) Triple(spanStart, start, end) else null
                }
            }
            val orderedWindows = if (segment.reversed) windows.asReversed() else windows
            val segCurve = segment.speedCurve
            val segSrcTotalD = segment.sourceDurationMillis.coerceAtLeast(1L).toDouble()
            var partOffset = projectOffset
            for ((spanStart, start, end) in orderedWindows) {
                val effectiveStart = start - danmakuOffsetMillis
                val effectiveEnd = end - danmakuOffsetMillis
                val span = (effectiveEnd - effectiveStart).coerceAtLeast(0L)
                val subCurve = segCurve?.let { c ->
                    val u0 = ((start - segment.inMillis).toDouble() / segSrcTotalD).toFloat().coerceIn(0f, 1f)
                    val u1 = ((end - segment.inMillis).toDouble() / segSrcTotalD).toFloat().coerceIn(0f, 1f)
                    if (segment.reversed) c.sliceForSubRange((1f - u1).coerceIn(0f, 1f), (1f - u0).coerceIn(0f, 1f))
                    else c.sliceForSubRange(u0, u1)
                }
                val windowDur = subCurve?.outputDurationMillis(span) ?: scaledDurationMillis(span, speed)
                fun mapWinOffset(off: Long): Long = if (subCurve != null) {
                    subCurve.sourceToTimelineMillis(off.coerceIn(0L, span), span).coerceIn(0L, windowDur)
                } else {
                    scaledOffsetMillis(off.coerceIn(0L, span), speed).coerceIn(0L, windowDur)
                }
                if (span <= 0L) continue
                for (item in source.scrollingAndSuperChats) {
                    if (item.kind == DanmakuKind.SUPER_CHAT) {
                        val hold = SuperChatLogic.effectiveHoldMillis(item)
                        val visibleStart = maxOf(effectiveStart, item.atMillis)
                        val visibleEnd = minOf(effectiveEnd, item.atMillis.coerceAtMost(Long.MAX_VALUE - hold) + hold)
                        if (visibleEnd > visibleStart) {
                            if (segment.reversed) {
                                val revStart = (effectiveEnd - visibleEnd).coerceIn(0L, span)
                                val revEnd = (effectiveEnd - visibleStart).coerceIn(revStart, span)
                                val atOut = partOffset + mapWinOffset(revStart)
                                val endOut = minOf(partOffset + windowDur, partOffset + mapWinOffset(revEnd))
                                if (endOut > atOut) {
                                    projectedScrollingAndSuperChats += item.copy(
                                        atMillis = atOut,
                                        holdMillis = endOut - atOut,
                                    )
                                }
                            } else {
                                val atOut = partOffset + mapWinOffset(visibleStart - effectiveStart)
                                val endOut = partOffset + mapWinOffset(visibleEnd - effectiveStart)
                                projectedScrollingAndSuperChats += item.copy(
                                    atMillis = atOut,
                                    holdMillis = (endOut - atOut).coerceAtLeast(1L),
                                )
                            }
                        }
                    } else if (item.atMillis >= effectiveStart && item.atMillis < effectiveEnd) {
                        val atOut = if (segment.reversed) {
                            partOffset + mapWinOffset((effectiveEnd - item.atMillis).coerceIn(0L, span))
                        } else {
                            partOffset + mapWinOffset(item.atMillis - effectiveStart)
                        }
                        projectedScrollingAndSuperChats += item.copy(atMillis = atOut)
                    }
                }
                val spanGifts = if (spanStart == Long.MIN_VALUE) {
                    source.giftBanners
                } else {
                    val shiftedSpanStart = spanStart - danmakuOffsetMillis
                    source.giftBanners.filter { it.atMillis in shiftedSpanStart until effectiveEnd }
                }
                for (banner in GiftBannerLogic.sliceBannersForClip(
                    items = spanGifts,
                    clipStartMs = start,
                    clipEndMs = end,
                    sessionPlatform = source.platform,
                    offsetMillis = danmakuOffsetMillis,
                )) {
                    // 混合项目没有统一平台；只给依赖会话兜底的旧 B 站礼物补来源。
                    val retainedGift = if (source.platform == PlatformId.BILIBILI && !banner.isGiftBannerEvent()) {
                        // 数量仍由旧文本中「×N」解析，不用 GiftMeta 默认值覆盖。
                        GiftMeta(sourcePlatform = PlatformId.BILIBILI.key, count = 0)
                    } else banner.gift
                    val outAt: Long
                    val outHold: Long
                    if (segment.reversed) {
                        val rawEndRel = (banner.atMillis + banner.holdMillis).coerceAtMost(span)
                        val revStart = (span - rawEndRel).coerceIn(0L, span)
                        val revEnd = (span - banner.atMillis).coerceIn(revStart, span)
                        outAt = partOffset + scaledOffsetMillis(revStart, speed)
                        val endOut = minOf(partOffset + windowDur, partOffset + scaledOffsetMillis(revEnd, speed))
                        outHold = if (banner.holdMillis > 0L) (endOut - outAt).coerceAtLeast(1L) else 0L
                    } else {
                        outAt = partOffset + scaledOffsetMillis(banner.atMillis, speed)
                        outHold = if (banner.holdMillis > 0L) {
                            scaledDurationMillis(banner.holdMillis, speed)
                        } else {
                            0L
                        }
                    }
                    projectedGiftBanners += banner.copy(
                        atMillis = outAt,
                        holdMillis = outHold,
                        gift = retainedGift,
                    )
                }
                partOffset += windowDur
            }
            projectOffset = partOffset
        }
        return ProjectedBurnDanmaku(
            scrollingAndSuperChats = projectedScrollingAndSuperChats.sortedBy { it.atMillis },
            giftBanners = projectedGiftBanners.sortedBy { it.atMillis },
            sessionPlatform = platforms.singleOrNull(),
        )
    }

    private fun isAllowedByDanmakuFilterKind(kind: DanmakuKind, filter: DanmakuFilterConfig?): Boolean =
        when (kind) {
            DanmakuKind.CHAT -> filter?.allowChat != false
            DanmakuKind.GIFT -> filter?.allowGift != false
            DanmakuKind.SUPER_CHAT -> filter?.allowSuperChat != false
            DanmakuKind.MEMBER -> filter?.allowMember != false
            DanmakuKind.OTHER -> filter?.allowOther != false
        }

    private const val NO_DANMAKU_NOTE = "所选片段里没有可压制的弹幕，已按无弹幕导出"

    private fun mutate(id: String, transform: (ExportJob) -> ExportJob) {
        _jobs.update { current ->
            val index = current.indexOfFirst { it.id == id }
            if (index < 0) current else current.toMutableList().apply { this[index] = transform(this[index]) }
        }
    }
}
