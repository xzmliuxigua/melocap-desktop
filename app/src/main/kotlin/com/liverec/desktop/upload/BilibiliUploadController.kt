package com.liverec.desktop.upload

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.BilibiliDualPublishMode
import com.liverec.desktop.data.BilibiliUploadConfig
import com.liverec.desktop.data.BilibiliUploadVersionMode
import com.liverec.desktop.data.Credentials
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.data.effectiveSwitch
import com.liverec.desktop.export.MediaPathLeases
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.ConversionController
import com.liverec.desktop.postprocess.ConvertMode
import com.liverec.desktop.postprocess.ConvertPhase
import com.liverec.desktop.postprocess.ConvertTask
import com.liverec.desktop.postprocess.DanmakuBurnOptions
import com.liverec.desktop.postprocess.DanmakuBurnWorker
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.RoomOverrides
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

enum class UploadPhase {
    QUEUED,
    UPLOADING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

data class SessionUploadInspection(
    val cleanFiles: List<File>,
    val danmakuFile: File?,
    val hasDanmakuData: Boolean,
)

data class ResolvedUploadArchive(
    val label: String,
    val files: List<File>,
    val metadata: BilibiliUploadMetadata,
)

data class UploadTask(
    val id: String,
    val label: String,
    val files: List<File>,
    val sessionDir: File? = null,
    val metadata: BilibiliUploadMetadata,
    val phase: UploadPhase = UploadPhase.QUEUED,
    val progress: Float = 0f,
    val uploadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val message: String? = null,
    val bvid: String? = null,
    val aid: Long = 0L,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val completedAtMillis: Long = 0L,
    val expectedPartCount: Int = files.size,
) {
    val watchUrl: String?
        get() = bvid?.takeIf { it.isNotBlank() }?.let { "https://www.bilibili.com/video/$it" }
}

/**
 * B 站视频投稿后台队列控制器（支持录制/转封装后自动投稿与媒体库/导出作品手动投稿，含弹幕版+纯净版双版编排）。
 *
 * - 顺序单并发上传，避免高频并发触发 B 站风控；
 * - 入队即持有 `MediaPathLeases.Kind.UPLOAD` 共享租约，防止自动清理或手动删除误删等待压制或上传中的视频；
 * - 退出程序时安全取消进行中的上传并释放租约；取消等待压制的投稿任务会联动取消无其他等待者的压制任务；
 * - 场次级重试配方支持对等待压制阶段失败/取消的任务完整重跑。
 */
object BilibiliUploadController {

    private const val TAG = "BilibiliUpload"

    private enum class SeparateArchiveRole { DANMAKU, CLEAN }

    private data class SessionUploadRetryRecipe(
        val sessionDir: File,
        val baseMetadata: BilibiliUploadMetadata,
        val versionMode: BilibiliUploadVersionMode,
        val dualPublishMode: BilibiliDualPublishMode,
        val burnDisplayMode: DanmakuDisplayMode?,
        val fallbackToCleanOnBurnFailure: Boolean,
        val overrides: RoomOverrides,
        val archiveRole: SeparateArchiveRole? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val uploadGate = Semaphore(1)

    private val _tasks = MutableStateFlow<List<UploadTask>>(emptyList())
    val tasks: StateFlow<List<UploadTask>> = _tasks.asStateFlow()

    private val jobs = mutableMapOf<String, Job>()
    private val activeCalls = ConcurrentHashMap<String, AtomicReference<Call?>>()
    private val autoUploadedSessionKeys = ConcurrentHashMap<String, Long>()
    private val retryRecipes = ConcurrentHashMap<String, SessionUploadRetryRecipe>()
    private val burnWaiters = ConcurrentHashMap<String, MutableSet<String>>()
    private val uploadToBurnTask = ConcurrentHashMap<String, String>()

    @Volatile
    private var shuttingDown = false

    @Volatile
    private var registered = false

    @Volatile
    internal var uploaderProvider: () -> BilibiliUploader = { BilibiliUploader() }

    @Volatile
    internal var cookieProvider: () -> String? = { Credentials.cookieFor(PlatformId.BILIBILI) }

    @Volatile
    internal var burnLauncher: (File, RoomOverrides, DanmakuBurnOptions, DanmakuStyleConfig?, Boolean) -> String =
        { sessionDir, overrides, burnOptions, styleSnapshot, automatic ->
            ConversionController.enqueue(
                sessionDir = sessionDir,
                mode = ConvertMode.BURN_DANMAKU,
                overrides = overrides,
                burnOptions = burnOptions,
                automatic = automatic,
                styleSnapshot = styleSnapshot,
            )
        }

    @Volatile
    internal var burnAwaiter: suspend (String) -> ConvertTask? = { taskId ->
        ConversionController.awaitTask(taskId)
    }

    @Volatile
    internal var burnCanceller: (String) -> Unit = { taskId ->
        ConversionController.cancel(taskId)
    }

    @Volatile
    internal var hasBurnableDanmakuChecker: (File, DanmakuBurnOptions, DanmakuStyleConfig?) -> Boolean =
        { sessionDir, options, styleSnapshot ->
            DanmakuBurnWorker.hasBurnableDanmaku(sessionDir, options, style = styleSnapshot)
        }

    val activeCount: Int
        get() = _tasks.value.count { it.phase == UploadPhase.QUEUED || it.phase == UploadPhase.UPLOADING }

    fun isSessionBusy(dir: File): Boolean {
        val target = RecordingStorage.normalizePathKey(dir)
        val prefix = "$target${File.separator}"
        return _tasks.value.any { task ->
            if (task.phase != UploadPhase.QUEUED && task.phase != UploadPhase.UPLOADING) return@any false
            val sessionKey = task.sessionDir?.let { RecordingStorage.normalizePathKey(it) }
            if (sessionKey == target) return@any true
            task.files.any { f ->
                val fk = RecordingStorage.normalizePathKey(f)
                fk == target || fk.startsWith(prefix)
            }
        }
    }

    fun ensureRegistered() {
        synchronized(lock) {
            if (registered) return
            registered = true
            RecordingController.addSessionFinishedListener { finishedDir, overrides ->
                onRecordingFinished(finishedDir, overrides)
            }
            ConversionController.addTransmuxCompletedListener { sessionDir, outputFile, overrides ->
                onTransmuxCompleted(sessionDir, outputFile, overrides)
            }
        }
    }

    private fun sessionCanonicalKey(dir: File): String =
        runCatching { dir.canonicalPath }.getOrElse { dir.absolutePath }

    private fun onRecordingFinished(sessionDir: File, overrides: RoomOverrides) {
        if (shuttingDown) return
        val config = MonitorHost.currentConfigOrNull() ?: return
        val uploadCfg = config.bilibiliUpload
        if (!effectiveSwitch(overrides.autoUploadBilibili, uploadCfg.autoUploadEnabled)) return

        // 若同时启用了自动转 MP4 且尚未生成 session.mp4，则等待转封装完成后再触发自动投稿（含双版自动压制）
        val willAutoTransmux = effectiveSwitch(overrides.autoConvertToMp4, config.autoConvertToMp4)
        val mp4 = File(sessionDir, RecordingStorage.MP4_NAME)
        if (willAutoTransmux && !(mp4.isFile && mp4.length() > 0L)) {
            AppLog.i(TAG, "已开启自动转 MP4，等待转封装完成后自动投稿：${sessionDir.name}")
            return
        }

        val targetFiles = if (mp4.isFile && mp4.length() > 0L) {
            listOf(mp4)
        } else {
            RecordingStorage.segments(sessionDir).filter { it.isFile && it.length() > 0L }
        }
        maybeAutoEnqueueSession(
            sessionDir = sessionDir,
            files = targetFiles,
            uploadCfg = uploadCfg,
            overrides = overrides,
            burnDisplayMode = config.danmakuStyle.displayMode,
        )
    }

    private fun onTransmuxCompleted(sessionDir: File, outputFile: File, overrides: RoomOverrides) {
        if (shuttingDown) return
        val config = MonitorHost.currentConfigOrNull() ?: return
        val uploadCfg = config.bilibiliUpload
        if (!effectiveSwitch(overrides.autoUploadBilibili, uploadCfg.autoUploadEnabled)) return
        maybeAutoEnqueueSession(
            sessionDir = sessionDir,
            files = listOf(outputFile),
            uploadCfg = uploadCfg,
            overrides = overrides,
            burnDisplayMode = config.danmakuStyle.displayMode,
        )
    }

    private fun maybeAutoEnqueueSession(
        sessionDir: File,
        files: List<File>,
        uploadCfg: BilibiliUploadConfig,
        overrides: RoomOverrides = RoomOverrides(),
        burnDisplayMode: DanmakuDisplayMode? = null,
    ) {
        val validFiles = files.filter { it.isFile && it.length() > 0L }
        val hasExistingDanmaku = RecordingStorage.danmakuMp4In(sessionDir).let { it.isFile && it.length() > 0L }
        if (validFiles.isEmpty() && !hasExistingDanmaku) {
            AppLog.i(TAG, "场次没有可用的视频文件，跳过自动投稿：${sessionDir.name}")
            return
        }

        val meta = SessionMetaStore.read(sessionDir)
        val durationSec = (meta?.durationMillis ?: 0L) / 1000L
        if (uploadCfg.minDurationSeconds > 0 && meta != null && durationSec < uploadCfg.minDurationSeconds) {
            AppLog.i(TAG, "录播时长 ${durationSec}s 低于自动投稿门槛 ${uploadCfg.minDurationSeconds}s，跳过自动投稿：${sessionDir.name}")
            return
        }

        val key = sessionCanonicalKey(sessionDir)
        val now = System.currentTimeMillis()
        var duplicate = false
        autoUploadedSessionKeys.compute(key) { _, prev ->
            if (prev != null && now - prev < 10 * 60 * 1000L) {
                duplicate = true
                prev
            } else {
                now
            }
        }
        if (duplicate) {
            AppLog.i(TAG, "该场次已在自动投稿队列中，跳过重复入队：${sessionDir.name}")
            return
        }

        val metadata = buildSessionMetadata(sessionDir, uploadCfg)
        if (!uploadCfg.versionMode.needsDanmaku) {
            val label = metadata.title.ifBlank { sessionDir.name }
            enqueue(label = label, files = validFiles, sessionDir = sessionDir, metadata = metadata)
        } else {
            enqueueSessionUpload(
                sessionDir = sessionDir,
                baseMetadata = metadata,
                versionMode = uploadCfg.versionMode,
                dualPublishMode = uploadCfg.dualPublishMode,
                burnDisplayMode = burnDisplayMode,
                forceReburn = false,
                fallbackToCleanOnBurnFailure = uploadCfg.fallbackToCleanOnBurnFailure,
                overrides = overrides,
                automatic = true,
            )
        }
    }

    /**
     * 仅挑出场次纯净版视频文件：无损封装 MP4 > 软字幕 MKV > 原始分段 > 非弹幕兜底视频。
     */
    fun pickCleanFilesForSession(sessionDir: File): List<File> {
        val preferred = listOf(
            File(sessionDir, RecordingStorage.MP4_NAME),
            File(sessionDir, RecordingStorage.MKV_NAME),
        ).firstOrNull { it.isFile && it.length() > 0L }
        if (preferred != null) return listOf(preferred)
        val segments = RecordingStorage.segments(sessionDir).filter { it.isFile && it.length() > 0L }
        if (segments.isNotEmpty()) return segments
        val fallback = RecordingStorage.bestVideoIn(sessionDir)
            ?.takeIf { it.isFile && it.length() > 0L && !it.name.equals(RecordingStorage.DANMAKU_MP4_NAME, ignoreCase = true) }
        return listOfNotNull(fallback)
    }

    /** 探测场次中纯净版、弹幕硬压制版与可压制弹幕数据的现状。 */
    fun inspectSessionForUpload(
        sessionDir: File,
        burnOptions: DanmakuBurnOptions = DanmakuBurnOptions(),
        styleSnapshot: DanmakuStyleConfig? = null,
    ): SessionUploadInspection {
        val cleanFiles = pickCleanFilesForSession(sessionDir)
        val danmakuFile = RecordingStorage.danmakuMp4In(sessionDir).takeIf { it.isFile && it.length() > 0L }
        val hasDanmakuData = hasBurnableDanmakuChecker(sessionDir, burnOptions, styleSnapshot)
        return SessionUploadInspection(
            cleanFiles = cleanFiles,
            danmakuFile = danmakuFile,
            hasDanmakuData = hasDanmakuData,
        )
    }

    /** 为独立投稿的双版稿件标题追加版本后缀（幂等且严格控制在 80 字符内）。 */
    fun appendArchiveVersionSuffix(baseTitle: String, suffix: String): String {
        val cleanBase = baseTitle.trim().ifBlank { "直播录像" }
        val tag = "【${suffix.trim()}】"
        if (cleanBase.endsWith(tag)) return cleanBase.take(80)
        val maxBaseLen = (80 - tag.length).coerceAtLeast(1)
        return "${cleanBase.take(maxBaseLen)}$tag"
    }

    /**
     * 按版本模式与双版发布方式解析最终的投稿稿件列表（纯函数，便于完整单测覆盖）。
     */
    fun buildSessionUploadArchives(
        cleanFiles: List<File>,
        danmakuFile: File?,
        versionMode: BilibiliUploadVersionMode,
        dualPublishMode: BilibiliDualPublishMode,
        baseMetadata: BilibiliUploadMetadata,
    ): List<ResolvedUploadArchive> {
        val validClean = cleanFiles.filter { it.isFile && it.length() > 0L }
        val validDanmaku = danmakuFile?.takeIf { it.isFile && it.length() > 0L }
        if (validClean.isEmpty() && validDanmaku == null) return emptyList()

        fun cleanPartTitles(): List<String> =
            if (validClean.size == 1) listOf("纯净版")
            else validClean.indices.map { "纯净版 Part ${it + 1}" }

        fun singleCleanArchive(withSuffix: Boolean): ResolvedUploadArchive {
            val title = if (withSuffix) appendArchiveVersionSuffix(baseMetadata.title, "纯净版") else baseMetadata.title
            val partTitles = if (validClean.size > 1) validClean.indices.map { "纯净版 Part ${it + 1}" } else emptyList()
            return ResolvedUploadArchive(
                label = title.ifBlank { validClean.first().nameWithoutExtension },
                files = validClean,
                metadata = baseMetadata.copy(title = title, partTitles = partTitles),
            )
        }

        fun singleDanmakuArchive(withSuffix: Boolean): ResolvedUploadArchive {
            val dm = checkNotNull(validDanmaku)
            val title = if (withSuffix) appendArchiveVersionSuffix(baseMetadata.title, "弹幕版") else baseMetadata.title
            return ResolvedUploadArchive(
                label = title.ifBlank { dm.nameWithoutExtension },
                files = listOf(dm),
                metadata = baseMetadata.copy(title = title, partTitles = emptyList()),
            )
        }

        return when (versionMode) {
            BilibiliUploadVersionMode.CLEAN_ONLY ->
                if (validClean.isNotEmpty()) listOf(singleCleanArchive(withSuffix = false))
                else listOf(singleDanmakuArchive(withSuffix = false))

            BilibiliUploadVersionMode.DANMAKU_ONLY ->
                if (validDanmaku != null) listOf(singleDanmakuArchive(withSuffix = false))
                else emptyList()

            BilibiliUploadVersionMode.DUAL_DANMAKU_FIRST,
            BilibiliUploadVersionMode.DUAL_CLEAN_FIRST -> {
                if (validDanmaku == null) return listOf(singleCleanArchive(withSuffix = false))
                if (validClean.isEmpty()) return listOf(singleDanmakuArchive(withSuffix = false))
                val danmakuFirst = versionMode == BilibiliUploadVersionMode.DUAL_DANMAKU_FIRST
                if (dualPublishMode == BilibiliDualPublishMode.SEPARATE_ARCHIVES) {
                    val dm = singleDanmakuArchive(withSuffix = true)
                    val clean = singleCleanArchive(withSuffix = true)
                    if (danmakuFirst) listOf(dm, clean) else listOf(clean, dm)
                } else {
                    val cleanTitles = cleanPartTitles()
                    val orderedFiles = if (danmakuFirst) listOf(validDanmaku) + validClean else validClean + validDanmaku
                    val orderedParts = if (danmakuFirst) listOf("弹幕版") + cleanTitles else cleanTitles + "弹幕版"
                    listOf(
                        ResolvedUploadArchive(
                            label = baseMetadata.title.ifBlank { orderedFiles.first().nameWithoutExtension },
                            files = orderedFiles,
                            metadata = baseMetadata.copy(partTitles = orderedParts),
                        ),
                    )
                }
            }
        }
    }

    /**
     * 按优先级挑出场次待投稿视频文件：带弹幕 MP4 > 无损封装 MP4 > 软字幕 MKV > 原始分段 > 兜底视频。
     */
    fun pickUploadFilesForSession(sessionDir: File): List<File> {
        val preferred = listOf(
            File(sessionDir, RecordingStorage.DANMAKU_MP4_NAME),
            File(sessionDir, RecordingStorage.MP4_NAME),
            File(sessionDir, RecordingStorage.MKV_NAME),
        ).firstOrNull { it.isFile && it.length() > 0L }
        if (preferred != null) return listOf(preferred)
        return RecordingStorage.segments(sessionDir)
            .filter { it.isFile && it.length() > 0L }
            .ifEmpty { listOfNotNull(RecordingStorage.bestVideoIn(sessionDir)?.takeIf { it.isFile && it.length() > 0L }) }
    }

    fun buildSessionMetadata(
        sessionDir: File,
        uploadCfg: BilibiliUploadConfig = MonitorHost.currentConfigOrNull()?.bilibiliUpload ?: BilibiliUploadConfig(),
    ): BilibiliUploadMetadata {
        val meta = SessionMetaStore.read(sessionDir)
        val anchor = meta?.anchorName?.takeIf { it.isNotBlank() }
            ?: meta?.displayName?.takeIf { it.isNotBlank() }
            ?: sessionDir.parentFile?.name
            ?: ""
        val roomId = meta?.roomId.orEmpty()
        val title = meta?.roomTitle.orEmpty()
        val platformName = meta?.platform?.displayName.orEmpty()
        val startedAt = meta?.startedAtMillis?.takeIf { it > 0L } ?: sessionDir.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()

        val renderedTitle = BilibiliUploader.renderTemplate(
            template = uploadCfg.titleTemplate,
            anchorName = anchor,
            roomId = roomId,
            title = title,
            platformName = platformName,
            atMillis = startedAt,
        ).ifBlank { "${anchor.ifBlank { "直播录像" }} $roomId".trim() }.take(80)

        val renderedSource = BilibiliUploader.renderTemplate(
            template = uploadCfg.sourceTemplate,
            anchorName = anchor,
            roomId = roomId,
            title = title,
            platformName = platformName,
            atMillis = startedAt,
        ).ifBlank { "$platformName $roomId".trim() }

        val renderedDesc = BilibiliUploader.renderTemplate(
            template = uploadCfg.descTemplate,
            anchorName = anchor,
            roomId = roomId,
            title = title,
            platformName = platformName,
            atMillis = startedAt,
        )

        val coverFile = if (uploadCfg.uploadCover) {
            listOf("cover.jpg", "cover.png", "cover.webp")
                .map { File(sessionDir, it) }
                .firstOrNull { it.isFile && it.length() > 0L }
        } else {
            null
        }

        return BilibiliUploadMetadata(
            title = renderedTitle,
            copyright = uploadCfg.copyright,
            source = renderedSource,
            tid = uploadCfg.tid,
            tags = uploadCfg.tags,
            desc = renderedDesc,
            coverFile = coverFile,
            line = uploadCfg.line,
        )
    }

    /**
     * 场次级投稿统一编排入口（支持单版、同稿双 P、分两稿发布以及按需自动补压弹幕版）。
     * 返回所有已入队的投稿任务 ID 列表。
     */
    fun enqueueSessionUpload(
        sessionDir: File,
        baseMetadata: BilibiliUploadMetadata,
        versionMode: BilibiliUploadVersionMode,
        dualPublishMode: BilibiliDualPublishMode = BilibiliDualPublishMode.MULTI_PART,
        burnDisplayMode: DanmakuDisplayMode? = null,
        forceReburn: Boolean = false,
        fallbackToCleanOnBurnFailure: Boolean = true,
        overrides: RoomOverrides = RoomOverrides(),
        automatic: Boolean = false,
    ): List<String> {
        if (shuttingDown) {
            AppLog.i(TAG, "应用正在退出，拒绝入队场次投稿任务：${sessionDir.name}")
            return emptyList()
        }

        val currentStyle = MonitorHost.currentConfigOrNull()?.danmakuStyle ?: DanmakuStyleConfig()
        val styleSnapshot = (burnDisplayMode?.let { currentStyle.copy(displayMode = it) } ?: currentStyle).sanitized()
        val burnOptions = DanmakuBurnOptions(displayMode = styleSnapshot.displayMode)
        val inspection = inspectSessionForUpload(sessionDir, burnOptions, styleSnapshot)
        val baseTitle = baseMetadata.title.ifBlank { sessionDir.name }

        fun enqueueArchives(archives: List<ResolvedUploadArchive>): List<String> =
            archives.map { archive ->
                enqueue(
                    label = archive.label,
                    files = archive.files,
                    sessionDir = sessionDir,
                    metadata = archive.metadata,
                )
            }

        if (versionMode == BilibiliUploadVersionMode.CLEAN_ONLY) {
            val cleanArchives = buildSessionUploadArchives(
                cleanFiles = inspection.cleanFiles,
                danmakuFile = null,
                versionMode = BilibiliUploadVersionMode.CLEAN_ONLY,
                dualPublishMode = dualPublishMode,
                baseMetadata = baseMetadata,
            )
            return if (cleanArchives.isNotEmpty()) {
                enqueueArchives(cleanArchives)
            } else {
                listOf(enqueueFailedPlaceholder(baseTitle, sessionDir, baseMetadata, "没有找到可上传的视频文件"))
            }
        }

        // 已有弹幕版且不要求重压 → 直接入队上传
        if (!forceReburn && inspection.danmakuFile != null) {
            val readyArchives = buildSessionUploadArchives(
                cleanFiles = inspection.cleanFiles,
                danmakuFile = inspection.danmakuFile,
                versionMode = versionMode,
                dualPublishMode = dualPublishMode,
                baseMetadata = baseMetadata,
            )
            return enqueueArchives(readyArchives)
        }

        // 零弹幕场次：跳过压制，双版或开启回退时直接上传纯净版
        if (!inspection.hasDanmakuData) {
            return if (versionMode.isDual || fallbackToCleanOnBurnFailure) {
                if (inspection.cleanFiles.isNotEmpty()) {
                    AppLog.i(TAG, "场次暂无可压制弹幕，跳过压制直接上传纯净版：${sessionDir.name}")
                    enqueueArchives(
                        buildSessionUploadArchives(
                            cleanFiles = inspection.cleanFiles,
                            danmakuFile = null,
                            versionMode = BilibiliUploadVersionMode.CLEAN_ONLY,
                            dualPublishMode = dualPublishMode,
                            baseMetadata = baseMetadata,
                        ),
                    )
                } else if (automatic) {
                    AppLog.i(TAG, "场次既无弹幕也无纯净版视频，跳过自动投稿：${sessionDir.name}")
                    emptyList()
                } else {
                    listOf(enqueueFailedPlaceholder(baseTitle, sessionDir, baseMetadata, "没有找到可上传的纯净版视频文件"))
                }
            } else if (automatic) {
                AppLog.i(TAG, "场次零弹幕且未启用纯净版回退，跳过自动投稿：${sessionDir.name}")
                emptyList()
            } else {
                listOf(
                    enqueueFailedPlaceholder(
                        baseTitle,
                        sessionDir,
                        baseMetadata,
                        "当前场次没有可压制的弹幕数据",
                        retryRecipe = SessionUploadRetryRecipe(
                            sessionDir = sessionDir,
                            baseMetadata = baseMetadata,
                            versionMode = versionMode,
                            dualPublishMode = dualPublishMode,
                            burnDisplayMode = burnDisplayMode,
                            fallbackToCleanOnBurnFailure = fallbackToCleanOnBurnFailure,
                            overrides = overrides,
                        ),
                    ),
                )
            }
        }

        // 有可压制弹幕但缺少纯净底片且无现有弹幕版，无法发起硬压制
        if (inspection.cleanFiles.isEmpty()) {
            return if (automatic) {
                AppLog.i(TAG, "缺少纯净版底片，无法压制弹幕版，跳过自动投稿：${sessionDir.name}")
                emptyList()
            } else {
                listOf(
                    enqueueFailedPlaceholder(
                        baseTitle,
                        sessionDir,
                        baseMetadata,
                        "缺少纯净版视频文件，无法压制弹幕版",
                        retryRecipe = SessionUploadRetryRecipe(
                            sessionDir = sessionDir,
                            baseMetadata = baseMetadata,
                            versionMode = versionMode,
                            dualPublishMode = dualPublishMode,
                            burnDisplayMode = burnDisplayMode,
                            fallbackToCleanOnBurnFailure = fallbackToCleanOnBurnFailure,
                            overrides = overrides,
                        ),
                    ),
                )
            }
        }

        val leaseTargets = buildList {
            add(sessionDir)
            baseMetadata.coverFile?.let { add(it) }
        }
        val burnTaskDeferred = CompletableDeferred<String?>()

        val resultIds: List<String>
        if (versionMode.isDual && dualPublishMode == BilibiliDualPublishMode.SEPARATE_ARCHIVES) {
            val danmakuFirst = versionMode == BilibiliUploadVersionMode.DUAL_DANMAKU_FIRST
            val dmTitle = appendArchiveVersionSuffix(baseTitle, "弹幕版")
            val cleanTitle = appendArchiveVersionSuffix(baseTitle, "纯净版")
            val dmMeta = baseMetadata.copy(title = dmTitle, partTitles = emptyList())
            val cleanMeta = baseMetadata.copy(title = cleanTitle, partTitles = emptyList())
            val firstDone = CompletableDeferred<Unit>()
            val dmIsFirst = danmakuFirst

            fun enqueueDanmakuWaiting(): String {
                val isFirst = dmIsFirst
                val recipe = SessionUploadRetryRecipe(
                    sessionDir = sessionDir,
                    baseMetadata = dmMeta,
                    versionMode = BilibiliUploadVersionMode.DANMAKU_ONLY,
                    dualPublishMode = BilibiliDualPublishMode.MULTI_PART,
                    burnDisplayMode = burnDisplayMode,
                    fallbackToCleanOnBurnFailure = false,
                    overrides = overrides,
                    archiveRole = SeparateArchiveRole.DANMAKU,
                )
                return launchUploadTask(
                    label = dmTitle,
                    initialFiles = emptyList(),
                    sessionDir = sessionDir,
                    metadata = dmMeta,
                    leaseTargets = leaseTargets,
                    initialMessage = "等待弹幕压制完成…",
                    expectedPartCount = 1,
                    retryRecipe = recipe,
                    onCompleted = if (isFirst) ({ firstDone.complete(Unit) }) else null,
                    prepareBeforeUpload = { taskId ->
                        val burnId = burnTaskDeferred.await()
                        if (burnId == null) {
                            return@launchUploadTask PrepareResult.Cancel("弹幕压制未启动，已取消弹幕版投稿")
                        }
                        val outcome = burnAwaiter(burnId)
                        releaseBurnWaiter(taskId, cancelBurnIfLast = false)
                        val prep = when {
                            outcome == null || outcome.phase == ConvertPhase.CANCELLED ->
                                PrepareResult.Cancel("弹幕压制已取消，已取消弹幕版投稿")
                            outcome.phase == ConvertPhase.COMPLETED -> {
                                val dmFile = RecordingStorage.danmakuMp4In(sessionDir).takeIf { it.isFile && it.length() > 0L }
                                if (dmFile != null) {
                                    PrepareResult.Ready(dmTitle, listOf(dmFile), dmMeta, 1)
                                } else {
                                    PrepareResult.Fail("弹幕压制已完成，但未找到弹幕版视频文件")
                                }
                            }
                            else -> PrepareResult.Fail("弹幕硬压制失败，未发布弹幕版")
                        }
                        if (!isFirst && prep is PrepareResult.Ready) firstDone.await()
                        prep
                    },
                )
            }

            fun enqueueCleanWaiting(): String {
                val isFirst = !dmIsFirst
                val recipe = SessionUploadRetryRecipe(
                    sessionDir = sessionDir,
                    baseMetadata = cleanMeta,
                    versionMode = BilibiliUploadVersionMode.CLEAN_ONLY,
                    dualPublishMode = BilibiliDualPublishMode.MULTI_PART,
                    burnDisplayMode = null,
                    fallbackToCleanOnBurnFailure = true,
                    overrides = overrides,
                    archiveRole = SeparateArchiveRole.CLEAN,
                )
                return launchUploadTask(
                    label = cleanTitle,
                    initialFiles = emptyList(),
                    sessionDir = sessionDir,
                    metadata = cleanMeta,
                    leaseTargets = leaseTargets,
                    initialMessage = "等待弹幕压制完成…",
                    expectedPartCount = inspection.cleanFiles.size.coerceAtLeast(1),
                    retryRecipe = recipe,
                    onCompleted = if (isFirst) ({ firstDone.complete(Unit) }) else null,
                    prepareBeforeUpload = { taskId ->
                        val burnId = burnTaskDeferred.await()
                        if (burnId == null) {
                            return@launchUploadTask PrepareResult.Cancel("弹幕压制未启动，已取消纯净版投稿")
                        }
                        val outcome = burnAwaiter(burnId)
                        releaseBurnWaiter(taskId, cancelBurnIfLast = false)
                        if (outcome == null || outcome.phase == ConvertPhase.CANCELLED) {
                            return@launchUploadTask PrepareResult.Cancel("弹幕压制已取消，已取消纯净版投稿")
                        }
                        if (outcome.phase != ConvertPhase.COMPLETED && !fallbackToCleanOnBurnFailure) {
                            return@launchUploadTask PrepareResult.Cancel("弹幕硬压制失败，已取消纯净版发布")
                        }
                        val cleanFiles = pickCleanFilesForSession(sessionDir)
                        if (cleanFiles.isEmpty()) {
                            PrepareResult.Fail("未找到可上传的纯净版视频文件")
                        } else {
                            if (!isFirst) firstDone.await()
                            val parts = if (cleanFiles.size > 1) cleanFiles.indices.map { "纯净版 Part ${it + 1}" } else emptyList()
                            PrepareResult.Ready(cleanTitle, cleanFiles, cleanMeta.copy(partTitles = parts), cleanFiles.size)
                        }
                    },
                )
            }

            resultIds = if (danmakuFirst) {
                listOf(enqueueDanmakuWaiting(), enqueueCleanWaiting())
            } else {
                listOf(enqueueCleanWaiting(), enqueueDanmakuWaiting())
            }
        } else {
            val expectedParts = if (versionMode.isDual) {
                1 + inspection.cleanFiles.size.coerceAtLeast(1)
            } else {
                1
            }
            val recipe = SessionUploadRetryRecipe(
                sessionDir = sessionDir,
                baseMetadata = baseMetadata,
                versionMode = versionMode,
                dualPublishMode = BilibiliDualPublishMode.MULTI_PART,
                burnDisplayMode = burnDisplayMode,
                fallbackToCleanOnBurnFailure = fallbackToCleanOnBurnFailure,
                overrides = overrides,
            )
            val taskId = launchUploadTask(
                label = baseTitle,
                initialFiles = emptyList(),
                sessionDir = sessionDir,
                metadata = baseMetadata,
                leaseTargets = leaseTargets,
                initialMessage = "等待弹幕压制完成…",
                expectedPartCount = expectedParts,
                retryRecipe = recipe,
                prepareBeforeUpload = { id ->
                    val burnId = burnTaskDeferred.await()
                    if (burnId == null) {
                        return@launchUploadTask PrepareResult.Cancel("弹幕压制未启动，已取消投稿")
                    }
                    val outcome = burnAwaiter(burnId)
                    releaseBurnWaiter(id, cancelBurnIfLast = false)
                    when {
                        outcome == null || outcome.phase == ConvertPhase.CANCELLED ->
                            PrepareResult.Cancel("弹幕压制已取消，已取消投稿")
                        outcome.phase == ConvertPhase.COMPLETED -> {
                            val refreshedDm = RecordingStorage.danmakuMp4In(sessionDir).takeIf { it.isFile && it.length() > 0L }
                            val refreshedClean = pickCleanFilesForSession(sessionDir)
                            if (refreshedDm == null && !fallbackToCleanOnBurnFailure) {
                                PrepareResult.Fail("弹幕压制已完成，但未找到弹幕版视频文件")
                            } else {
                                val resolved = buildSessionUploadArchives(
                                    cleanFiles = refreshedClean,
                                    danmakuFile = refreshedDm,
                                    versionMode = if (refreshedDm == null) BilibiliUploadVersionMode.CLEAN_ONLY else versionMode,
                                    dualPublishMode = BilibiliDualPublishMode.MULTI_PART,
                                    baseMetadata = baseMetadata,
                                ).firstOrNull()
                                if (resolved == null) {
                                    PrepareResult.Fail("未找到可上传的视频文件")
                                } else {
                                    PrepareResult.Ready(resolved.label, resolved.files, resolved.metadata, resolved.files.size)
                                }
                            }
                        }
                        else -> {
                            val refreshedClean = pickCleanFilesForSession(sessionDir)
                            if (fallbackToCleanOnBurnFailure && refreshedClean.isNotEmpty()) {
                                AppLog.w(TAG, "弹幕硬压制失败，回退仅上传纯净版：${sessionDir.name}")
                                val fallback = buildSessionUploadArchives(
                                    cleanFiles = refreshedClean,
                                    danmakuFile = null,
                                    versionMode = BilibiliUploadVersionMode.CLEAN_ONLY,
                                    dualPublishMode = BilibiliDualPublishMode.MULTI_PART,
                                    baseMetadata = baseMetadata,
                                ).first()
                                PrepareResult.Ready(fallback.label, fallback.files, fallback.metadata, fallback.files.size)
                            } else {
                                PrepareResult.Fail("弹幕硬压制失败，已中止投稿")
                            }
                        }
                    }
                },
            )
            resultIds = listOf(taskId)
        }

        // 仅在上传任务成功持有 UPLOAD 租约并处于 QUEUED 状态后才发起硬压制，绝不产生孤儿压制任务
        val queuedIds = resultIds.filter { id ->
            _tasks.value.firstOrNull { it.id == id }?.phase == UploadPhase.QUEUED
        }
        if (queuedIds.isEmpty()) {
            burnTaskDeferred.complete(null)
            return resultIds
        }
        val burnTaskId = runCatching {
            burnLauncher(sessionDir, overrides, burnOptions, styleSnapshot, automatic)
        }.getOrElse { err ->
            AppLog.e(TAG, "启动弹幕压制任务失败：${err.message}", err)
            burnTaskDeferred.complete(null)
            return resultIds
        }
        synchronized(lock) {
            val waiters = burnWaiters.computeIfAbsent(burnTaskId) { mutableSetOf() }
            for (id in queuedIds) {
                waiters.add(id)
                uploadToBurnTask[id] = burnTaskId
            }
        }
        burnTaskDeferred.complete(burnTaskId)
        return resultIds
    }

    private fun releaseBurnWaiter(uploadTaskId: String, cancelBurnIfLast: Boolean) {
        val burnToCancel = synchronized(lock) {
            val burnId = uploadToBurnTask.remove(uploadTaskId) ?: return
            val waiters = burnWaiters[burnId] ?: return
            waiters.remove(uploadTaskId)
            if (waiters.isEmpty()) {
                burnWaiters.remove(burnId)
                if (cancelBurnIfLast) burnId else null
            } else {
                null
            }
        }
        if (burnToCancel != null) {
            runCatching { burnCanceller(burnToCancel) }
                .onFailure { err -> AppLog.w(TAG, "联动取消弹幕压制任务失败：${err.message}", err) }
        }
    }

    fun enqueue(
        label: String,
        files: List<File>,
        sessionDir: File? = null,
        metadata: BilibiliUploadMetadata,
    ): String {
        val validFiles = files.filter { it.isFile && it.length() > 0L }
        if (shuttingDown) {
            AppLog.i(TAG, "应用正在退出，拒绝入队投稿任务：$label")
            return UUID.randomUUID().toString()
        }
        if (validFiles.isEmpty()) {
            return enqueueFailedPlaceholder(label, sessionDir, metadata, "没有找到可上传的视频文件", rawFiles = files)
        }
        val leaseTargets = buildList {
            addAll(validFiles)
            sessionDir?.let { add(it) }
            metadata.coverFile?.let { add(it) }
        }
        return launchUploadTask(
            label = label,
            initialFiles = validFiles,
            sessionDir = sessionDir,
            metadata = metadata,
            leaseTargets = leaseTargets,
            initialMessage = "等待上传…",
            expectedPartCount = validFiles.size,
            prepareBeforeUpload = null,
        )
    }

    private sealed class PrepareResult {
        data class Ready(
            val label: String,
            val files: List<File>,
            val metadata: BilibiliUploadMetadata,
            val expectedPartCount: Int,
        ) : PrepareResult()

        data class Fail(val message: String) : PrepareResult()
        data class Cancel(val message: String) : PrepareResult()
    }

    private fun enqueueFailedPlaceholder(
        label: String,
        sessionDir: File?,
        metadata: BilibiliUploadMetadata,
        message: String,
        rawFiles: List<File> = emptyList(),
        retryRecipe: SessionUploadRetryRecipe? = null,
    ): String {
        val id = UUID.randomUUID().toString()
        if (retryRecipe != null) {
            retryRecipes[id] = retryRecipe
        }
        _tasks.update {
            it + UploadTask(
                id = id,
                label = label,
                files = rawFiles,
                sessionDir = sessionDir,
                metadata = metadata,
                phase = UploadPhase.FAILED,
                message = message,
                completedAtMillis = System.currentTimeMillis(),
            )
        }
        return id
    }

    private fun launchUploadTask(
        label: String,
        initialFiles: List<File>,
        sessionDir: File?,
        metadata: BilibiliUploadMetadata,
        leaseTargets: List<File>,
        initialMessage: String,
        expectedPartCount: Int,
        retryRecipe: SessionUploadRetryRecipe? = null,
        onCompleted: (() -> Unit)? = null,
        prepareBeforeUpload: (suspend (String) -> PrepareResult)?,
    ): String {
        val id = UUID.randomUUID().toString()
        val initialBytes = initialFiles.sumOf { it.length() }

        if (shuttingDown) {
            AppLog.i(TAG, "应用正在退出，拒绝入队投稿任务：$label")
            onCompleted?.invoke()
            return id
        }

        val lease = MediaPathLeases.tryAcquire(MediaPathLeases.Kind.UPLOAD, leaseTargets)
        if (lease == null) {
            if (retryRecipe != null) {
                retryRecipes[id] = retryRecipe
            }
            _tasks.update {
                it + UploadTask(
                    id = id,
                    label = label,
                    files = initialFiles,
                    sessionDir = sessionDir,
                    metadata = metadata,
                    phase = UploadPhase.FAILED,
                    totalBytes = initialBytes,
                    message = "视频文件正被删除或独占操作占用，请稍后重试",
                    completedAtMillis = System.currentTimeMillis(),
                    expectedPartCount = expectedPartCount,
                )
            }
            onCompleted?.invoke()
            return id
        }

        val task = UploadTask(
            id = id,
            label = label,
            files = initialFiles,
            sessionDir = sessionDir,
            metadata = metadata,
            phase = UploadPhase.QUEUED,
            totalBytes = initialBytes,
            message = initialMessage,
            expectedPartCount = expectedPartCount,
        )
        val callRef = AtomicReference<Call?>(null)

        val job = try {
            val handle = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    var activeLabel = label
                    var activeFiles = initialFiles
                    var activeMetadata = metadata
                    var activeTotalBytes = initialBytes

                    if (prepareBeforeUpload != null) {
                        when (val prep = prepareBeforeUpload(id)) {
                            is PrepareResult.Ready -> {
                                activeLabel = prep.label
                                activeFiles = prep.files.filter { it.isFile && it.length() > 0L }
                                activeMetadata = prep.metadata
                                activeTotalBytes = activeFiles.sumOf { it.length() }
                                mutate(id) {
                                    it.copy(
                                        label = activeLabel,
                                        files = activeFiles,
                                        metadata = activeMetadata,
                                        totalBytes = activeTotalBytes,
                                        expectedPartCount = prep.expectedPartCount,
                                        message = "等待上传…",
                                    )
                                }
                            }
                            is PrepareResult.Fail -> {
                                mutate(id) {
                                    it.copy(
                                        phase = UploadPhase.FAILED,
                                        speedBytesPerSec = 0L,
                                        message = prep.message,
                                        completedAtMillis = System.currentTimeMillis(),
                                    )
                                }
                                return@launch
                            }
                            is PrepareResult.Cancel -> {
                                mutate(id) {
                                    it.copy(
                                        phase = UploadPhase.CANCELLED,
                                        speedBytesPerSec = 0L,
                                        message = prep.message,
                                        completedAtMillis = System.currentTimeMillis(),
                                    )
                                }
                                return@launch
                            }
                        }
                    }

                    if (activeFiles.isEmpty()) {
                        mutate(id) {
                            it.copy(
                                phase = UploadPhase.FAILED,
                                speedBytesPerSec = 0L,
                                message = "没有找到可上传的视频文件",
                                completedAtMillis = System.currentTimeMillis(),
                            )
                        }
                        return@launch
                    }

                    uploadGate.withPermit {
                        mutate(id) {
                            it.copy(phase = UploadPhase.UPLOADING, message = "正在连接 B 站上传通道…")
                        }
                        val result = uploaderProvider().uploadAndSubmit(
                            files = activeFiles,
                            metadata = activeMetadata,
                            rawCookie = cookieProvider(),
                            onProgress = { snap ->
                                mutate(id) {
                                    it.copy(
                                        phase = UploadPhase.UPLOADING,
                                        progress = snap.fraction,
                                        uploadedBytes = snap.uploadedBytes,
                                        totalBytes = snap.totalBytes,
                                        speedBytesPerSec = snap.speedBytesPerSec,
                                        message = snap.stageMessage,
                                    )
                                }
                            },
                            registerCall = { call -> callRef.set(call) },
                        )
                        mutate(id) {
                            it.copy(
                                phase = UploadPhase.COMPLETED,
                                progress = 1f,
                                uploadedBytes = activeTotalBytes,
                                speedBytesPerSec = 0L,
                                bvid = result.bvid,
                                aid = result.aid,
                                message = if (result.bvid.isNotBlank()) "投稿成功：${result.bvid}" else "投稿成功",
                                completedAtMillis = System.currentTimeMillis(),
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.e(TAG, "B 站投稿失败（$label）：${e.message}", e)
                    mutate(id) {
                        it.copy(
                            phase = UploadPhase.FAILED,
                            speedBytesPerSec = 0L,
                            message = e.message ?: "上传失败",
                            completedAtMillis = System.currentTimeMillis(),
                        )
                    }
                }
            }

            synchronized(lock) {
                if (shuttingDown) {
                    lease.close()
                    handle.cancel()
                    AppLog.i(TAG, "应用正在退出，拒绝入队投稿任务：$label")
                    onCompleted?.invoke()
                    return id
                }
                if (retryRecipe != null) {
                    retryRecipes[id] = retryRecipe
                }
                jobs[id] = handle
                activeCalls[id] = callRef
                _tasks.update { it + task }
                handle.invokeOnCompletion { cause ->
                    lease.close()
                    activeCalls.remove(id)?.getAndSet(null)?.cancel()
                    if (cause is CancellationException) {
                        releaseBurnWaiter(id, cancelBurnIfLast = true)
                    } else {
                        releaseBurnWaiter(id, cancelBurnIfLast = false)
                    }
                    mutate(id) { existing ->
                        if (existing.phase != UploadPhase.QUEUED && existing.phase != UploadPhase.UPLOADING) {
                            existing
                        } else if (cause is CancellationException) {
                            existing.copy(
                                phase = UploadPhase.CANCELLED,
                                speedBytesPerSec = 0L,
                                message = "已取消投稿",
                                completedAtMillis = System.currentTimeMillis(),
                            )
                        } else {
                            existing.copy(
                                phase = UploadPhase.FAILED,
                                speedBytesPerSec = 0L,
                                message = cause?.message ?: "上传已终止",
                                completedAtMillis = System.currentTimeMillis(),
                            )
                        }
                    }
                    synchronized(lock) { jobs.remove(id) }
                    onCompleted?.invoke()
                }
            }
            handle
        } catch (t: Throwable) {
            lease.close()
            onCompleted?.invoke()
            throw t
        }
        job.start()
        return id
    }

    fun retry(taskId: String): String? {
        val (old, recipe) = synchronized(lock) {
            val found = _tasks.value.firstOrNull {
                it.id == taskId && (it.phase == UploadPhase.FAILED || it.phase == UploadPhase.CANCELLED)
            } ?: return null
            val savedRecipe = retryRecipes.remove(taskId)
            _tasks.update { list -> list.filterNot { it.id == taskId } }
            found to savedRecipe
        }
        if (recipe != null && (old.files.isEmpty() || recipe.archiveRole != null || recipe.versionMode.needsDanmaku)) {
            return when (recipe.archiveRole) {
                SeparateArchiveRole.DANMAKU -> enqueueSessionUpload(
                    sessionDir = recipe.sessionDir,
                    baseMetadata = recipe.baseMetadata,
                    versionMode = BilibiliUploadVersionMode.DANMAKU_ONLY,
                    dualPublishMode = BilibiliDualPublishMode.MULTI_PART,
                    burnDisplayMode = recipe.burnDisplayMode,
                    forceReburn = false,
                    fallbackToCleanOnBurnFailure = false,
                    overrides = recipe.overrides,
                    automatic = false,
                ).firstOrNull()
                SeparateArchiveRole.CLEAN -> enqueueSessionUpload(
                    sessionDir = recipe.sessionDir,
                    baseMetadata = recipe.baseMetadata,
                    versionMode = BilibiliUploadVersionMode.CLEAN_ONLY,
                    dualPublishMode = BilibiliDualPublishMode.MULTI_PART,
                    burnDisplayMode = null,
                    forceReburn = false,
                    fallbackToCleanOnBurnFailure = true,
                    overrides = recipe.overrides,
                    automatic = false,
                ).firstOrNull()
                null -> enqueueSessionUpload(
                    sessionDir = recipe.sessionDir,
                    baseMetadata = recipe.baseMetadata,
                    versionMode = recipe.versionMode,
                    dualPublishMode = recipe.dualPublishMode,
                    burnDisplayMode = recipe.burnDisplayMode,
                    forceReburn = false,
                    fallbackToCleanOnBurnFailure = recipe.fallbackToCleanOnBurnFailure,
                    overrides = recipe.overrides,
                    automatic = false,
                ).firstOrNull()
            }
        }
        return enqueue(
            label = old.label,
            files = old.files,
            sessionDir = old.sessionDir,
            metadata = old.metadata,
        )
    }

    fun cancel(taskId: String) {
        releaseBurnWaiter(taskId, cancelBurnIfLast = true)
        activeCalls[taskId]?.get()?.cancel()
        synchronized(lock) { jobs[taskId] }?.cancel()
    }

    fun remove(taskId: String) {
        cancel(taskId)
        retryRecipes.remove(taskId)
        _tasks.update { list -> list.filterNot { it.id == taskId } }
    }

    fun clearFinished() {
        val removedIds = mutableListOf<String>()
        _tasks.update { list ->
            val kept = ArrayList<UploadTask>(list.size)
            for (t in list) {
                if (t.phase == UploadPhase.QUEUED || t.phase == UploadPhase.UPLOADING) {
                    kept += t
                } else {
                    removedIds += t.id
                }
            }
            kept
        }
        removedIds.forEach { retryRecipes.remove(it) }
    }

    fun beginShutdown() {
        shuttingDown = true
    }

    fun cancelAll() {
        val snapshotJobs = synchronized(lock) { jobs.values.toList() }
        val waiterIds = synchronized(lock) { uploadToBurnTask.keys.toList() }
        waiterIds.forEach { releaseBurnWaiter(it, cancelBurnIfLast = true) }
        activeCalls.values.forEach { ref -> runCatching { ref.get()?.cancel() } }
        snapshotJobs.forEach { it.cancel() }
    }

    internal fun resetForTest() {
        cancelAll()
        shuttingDown = false
        _tasks.value = emptyList()
        autoUploadedSessionKeys.clear()
        retryRecipes.clear()
        synchronized(lock) {
            burnWaiters.clear()
            uploadToBurnTask.clear()
        }
        uploaderProvider = { BilibiliUploader() }
        cookieProvider = { Credentials.cookieFor(PlatformId.BILIBILI) }
        burnLauncher = { sessionDir, overrides, burnOptions, styleSnapshot, automatic ->
            ConversionController.enqueue(
                sessionDir = sessionDir,
                mode = ConvertMode.BURN_DANMAKU,
                overrides = overrides,
                burnOptions = burnOptions,
                automatic = automatic,
                styleSnapshot = styleSnapshot,
            )
        }
        burnAwaiter = { taskId -> ConversionController.awaitTask(taskId) }
        burnCanceller = { taskId -> ConversionController.cancel(taskId) }
        hasBurnableDanmakuChecker = { sessionDir, options, styleSnapshot ->
            DanmakuBurnWorker.hasBurnableDanmaku(sessionDir, options, style = styleSnapshot)
        }
    }

    private fun mutate(id: String, transform: (UploadTask) -> UploadTask) {
        _tasks.update { list ->
            val idx = list.indexOfFirst { it.id == id }
            if (idx < 0) list else list.toMutableList().apply { this[idx] = transform(this[idx]) }
        }
    }
}
