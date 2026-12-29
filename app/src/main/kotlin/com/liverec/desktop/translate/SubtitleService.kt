package com.liverec.desktop.translate

import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.data.AsrEngine
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.export.MediaPathLeases
import com.liverec.desktop.player.MediaProbe
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

fun MonitorConfig.subtitleOptions(snapshot: TranslatorSettingsSnapshot? = null): SubtitleOptions {
    val isCloud = subtitleModel.asrEngine != AsrEngine.SENSEVOICE_LOCAL || subtitleEngineMode == "cloud"
    val resolvedCloud = if (isCloud) EngineCatalog.resolveEffectiveCloudAsr(this) else null
    val asrKey = if (resolvedCloud != null) {
        SubtitleKeys.getAsrKeyFor(resolvedCloud.engine.id, resolvedCloud.engine.id)
            .ifBlank { subtitleAsrApiKey }
    } else {
        subtitleAsrApiKey
    }
    val canonicalProv = ModelPresets.canonicalTranslationId(subtitleModel.translationProvider)
    val trKey = SubtitleKeys.getTranslationKeyFor(canonicalProv, canonicalProv)
        .ifBlank { subtitleTranslateApiKey }
    val slot = EngineCatalog.resolveTranslationSlot(subtitleModel, canonicalProv)
    return SubtitleOptions(
        projectPath = subtitleProjectPath,
        language = subtitleLanguage,
        translate = subtitleTranslationEnabled(this),
        allowNetwork = subtitleAllowNetwork,
        executablePath = subtitleExecutablePath,
        modelSettings = effectiveSubtitleSettings(snapshot),
        modelOverridesRequested = hasSubtitleModelOverrides(),
        requestedAsrModel = subtitleAsrModelOverride.takeIf { subtitleModelMode == "override" }.orEmpty(),
        moduleEnabled = subtitleModuleEnabled,
        engineMode = if (isCloud) "cloud" else subtitleEngineMode,
        ffmpegPath = ffmpegPath,
        asrApiUrl = resolvedCloud?.endpoint ?: subtitleAsrApiUrl,
        asrApiKey = asrKey,
        asrModel = resolvedCloud?.model ?: subtitleAsrModel.ifBlank { subtitleModel.asrLocalModelId },
        translateApiUrl = subtitleTranslateApiUrl.ifBlank { subtitleModel.translationBaseUrl.ifBlank { slot.baseUrl } },
        translateApiKey = trKey,
        translateModel = subtitleTranslateModel.ifBlank { subtitleModel.translationModel.ifBlank { slot.model } },
        targetLanguage = subtitleModel.targetLang.ifBlank { subtitleTargetLanguage },
        recognizeOnly = subtitleRecognizeOnly,
        subtitleModel = if (resolvedCloud != null) {
            subtitleModel.copy(
                asrEngine = resolvedCloud.engine,
                asrEndpoint = resolvedCloud.endpoint,
                asrModel = resolvedCloud.model,
                asrWorkspaceId = resolvedCloud.workspaceId,
                asrAppId = resolvedCloud.appId,
            )
        } else {
            subtitleModel
        },
    )
}

/** One asynchronous preparation per recording; failures belong to subtitle tasks, not recording. */
class SubtitleSessionOptions(scope: CoroutineScope, config: MonitorConfig,
    prepare: suspend (MonitorConfig) -> SubtitleOptions = ::prepareSubtitleOptions) {
    private val result=scope.async { runCatching { prepare(config) } }
    suspend fun await(): SubtitleOptions = result.await().getOrThrow()
}

suspend fun prepareSubtitleOptions(config: MonitorConfig): SubtitleOptions {
    check(config.subtitleModuleEnabled) { "内置字幕模块已卸载关闭，请在设置 → 语音字幕中重新启用" }
    val state = BuiltInSubtitleRuntime.inspect(config)
    check(state.ready) { state.message }
    return config.subtitleOptions()
}

/** Shared with conversion: a recognizer's source must not be deleted underneath it. */
object SubtitleMediaLocks {
    private val locks = ConcurrentHashMap<String, Mutex>()
    fun forKey(key: String): Mutex = locks.computeIfAbsent(key) { Mutex() }
    fun forDir(dir: File): Mutex = forKey(dir.canonicalPath)
    fun forFile(file: File): Mutex = forKey(file.canonicalPath)
}

/** 单文件来源由调用者决定；旧入口即使传了父目录，也不能把普通视频/切片当成整场。 */
internal fun standaloneSubtitleTarget(sessionDir: File?, files: List<File>): File? {
    val file = files.singleOrNull() ?: return null
    if (sessionDir == null || file.absoluteFile.parentFile.canonicalFile != sessionDir.canonicalFile) return file
    if (isWholeSessionVideo(file)) return null
    if (file.extension.equals("flv", ignoreCase = true) &&
        (file.name.startsWith("seg_", ignoreCase = true) || SessionMetaStore.read(sessionDir)?.segments?.any { it.name == file.name } == true)
    ) return null
    return file
}

data class SubtitleTaskState(val phase: String, val progress: Float = 0f, val message: String = "", val count: Int = 0, val busy: Boolean = true)

class SubtitleTaskQueue(
    private val scope: CoroutineScope,
    private val recognize: suspend (File, SubtitleOptions, (String, Float) -> Unit) -> SubtitleResult,
) {
    private data class Work(
        val dir: File,
        val files: List<Pair<File, Long>>,
        val options: suspend () -> SubtitleOptions,
        val append: Boolean,
        val key: String,
        val lockKey: String,
        val persistStatusFile: Boolean,
        val standaloneFile: File?,
        val lease: MediaPathLeases.Lease,
        val handle: CompletableJob,
    )
    private val lock = Any()
    private val pending = mutableMapOf<String, Int>()
    private val handles = mutableMapOf<String, MutableSet<CompletableJob>>()
    private val full = mutableSetOf<String>()
    private val revision = MutableStateFlow(0L)
    private val _jobs = MutableStateFlow<Map<String, SubtitleTaskState>>(emptyMap())
    val jobs: StateFlow<Map<String, SubtitleTaskState>> = _jobs.asStateFlow()
    private val queue = Channel<Work>(8, onUndeliveredElement = { work ->
        work.handle.cancel()
        synchronized(lock) { release(work) }
    })

    init {
        scope.launch { for (work in queue) runWork(work) }
            .invokeOnCompletion { queue.cancel() }
    }
    fun isBusy(dir: File): Boolean = isBusyKey(dir.canonicalPath)
    fun isBusyKey(key: String): Boolean = synchronized(lock) { (pending[key] ?: 0) > 0 }
    fun activePaths(): Set<String> = synchronized(lock) { pending.filterValues { it > 0 }.keys.toSet() }
    fun submit(dir: File, files: List<Pair<File,Long>>, options: SubtitleOptions): Boolean {
        val target = standaloneSubtitleTarget(dir, files.map { it.first })
        // 保留旧 submit/awaitIdle(dir) 的任务键，但写入目标和媒体锁必须跟随具体文件。
        return enqueue(dir, files, {options}, append = false, key = dir.canonicalPath,
            lockKey = (target ?: dir).canonicalPath, persistStatusFile = target == null, standaloneFile = target)
    }
    fun submitForFile(file: File, options: SubtitleOptions): Boolean =
        enqueue(file.absoluteFile.parentFile, listOf(file to 0L), {options}, append = false, key = file.canonicalPath,
            lockKey = file.canonicalPath, persistStatusFile = false, standaloneFile = file)
    fun appendSegment(dir: File, file: File, offset: Long, options: SubtitleOptions): Boolean =
        enqueue(dir, listOf(file to offset), {options}, append = true, key = dir.canonicalPath, lockKey = dir.canonicalPath, persistStatusFile = true)
    fun appendSegment(dir: File, file: File, offset: Long, options: SubtitleSessionOptions): Boolean =
        enqueue(dir, listOf(file to offset), {options.await()}, append = true, key = dir.canonicalPath, lockKey = dir.canonicalPath, persistStatusFile = true)
    private fun enqueue(
        dir: File,
        files: List<Pair<File, Long>>,
        options: suspend () -> SubtitleOptions,
        append: Boolean,
        key: String,
        lockKey: String,
        persistStatusFile: Boolean,
        standaloneFile: File? = null,
    ): Boolean = synchronized(lock) {
        if (!scope.isActive || files.isEmpty() || key in full || (!append && (pending[key] ?: 0) > 0)) return false
        val inputs = files.toList()
        // 独立视频只占自身与实际写入的同名字幕（包括尚不存在的 SRT），不占整个父目录。
        val paths = inputs.map { it.first } + (standaloneFile?.let(ExportLibrary::subtitleFileFor) ?: dir)
        val lease = MediaPathLeases.tryAcquire(MediaPathLeases.Kind.SUBTITLE, paths) ?: return false
        if (inputs.any { !it.first.isFile }) {
            lease.close()
            return false
        }
        val handle = Job(scope.coroutineContext[Job])
        val work = Work(dir, inputs, options, append, key, lockKey, persistStatusFile, standaloneFile, lease, handle)
        pending[key] = (pending[key] ?: 0) + 1
        handles.getOrPut(key) { mutableSetOf() }.add(handle)
        if (!append) full.add(key)
        // Publish before handing work to a possibly immediate worker.
        publish(dir, key, persistStatusFile, SubtitleTaskState("排队中"))
        if (queue.trySend(work).isFailure) {
            handle.cancel()
            publish(dir, key, persistStatusFile, SubtitleTaskState("未完成",message="字幕队列已满，请稍后手动生成",busy=(pending[key] ?: 0)>1))
            release(work)
            false
        } else true
    }
    fun cancel(dir: File) = cancelKey(dir.canonicalPath)
    fun cancelKey(key: String) {
        synchronized(lock) { handles[key]?.toList().orEmpty() }.forEach { it.cancel() }
    }
    suspend fun awaitIdle(dir: File) = awaitIdleKey(dir.canonicalPath)
    suspend fun awaitIdleKey(key: String) {
        while (true) {
            val observed=revision.value
            if (synchronized(lock) { (pending[key] ?: 0) == 0 }) return
            revision.first { it != observed }
        }
    }
    fun <T> guardNotBusy(key: String, errorMessage: String, block: () -> T): T = synchronized(lock) {
        check((pending[key] ?: 0) == 0 && key !in full) { errorMessage }
        block()
    }
    private suspend fun runWork(work: Work) {
        try {
            withContext(work.handle) {
                SubtitleMediaLocks.forKey(work.lockKey).withLock {
                    val options=work.options()
                    val merged=mutableListOf<SubtitleCue>()
                    val warnings=mutableListOf<String>()
                    work.files.forEachIndexed { i,(file,offset) ->
                        ensureActive()
                        publish(work.dir, work.key, work.persistStatusFile, SubtitleTaskState("识别中",i.toFloat()/work.files.size,file.name))
                        val result=recognize(file,options) { stage,p -> publish(work.dir, work.key, work.persistStatusFile, SubtitleTaskState(stage,(i+p)/work.files.size,file.name)) }
                        warnings+=result.warnings
                        merged+=result.cues.map { it.copy(startMillis=Math.addExact(it.startMillis,offset),endMillis=Math.addExact(it.endMillis,offset)) }
                    }
                    ensureActive()
                    if (merged.isEmpty()) {
                        publish(work.dir, work.key, work.persistStatusFile, SubtitleTaskState("无语音",1f,warnings.joinToString("；").ifBlank { "未检测到有效语音，保留已有字幕" }))
                    } else {
                        if (work.standaloneFile != null) {
                            AtomicFiles.writeTextAtomic(ExportLibrary.subtitleFileFor(work.standaloneFile), formatSrt(merged))
                        } else if(work.append) SubtitleStore.append(work.dir,0,merged)
                        else SubtitleStore.replace(work.dir,merged)
                        publish(work.dir, work.key, work.persistStatusFile, SubtitleTaskState(if(warnings.isEmpty()) "完成" else "部分完成",1f,warnings.joinToString("；"),merged.size))
                    }
                }
            }
        } catch(e: CancellationException) { publish(work.dir, work.key, work.persistStatusFile, SubtitleTaskState("已取消",message="已有字幕保留")) }
        catch(e: Exception) { publish(work.dir, work.key, work.persistStatusFile, SubtitleTaskState("失败",message=e.message ?: "字幕生成失败")) }
        finally { work.handle.complete();synchronized(lock) {release(work)} }
    }
    private fun release(work: Work) {
        work.lease.close()
        val n=(pending[work.key] ?: 1)-1
        if(n<=0) pending.remove(work.key) else pending[work.key]=n
        handles[work.key]?.remove(work.handle)
        if(handles[work.key].isNullOrEmpty()) handles.remove(work.key)
        if(!work.append) full.remove(work.key)
        _jobs.update { current ->
            val state = current[work.key] ?: return@update current
            current + (work.key to state.copy(busy = n > 0))
        }
        revision.update { it+1 }
    }
    private fun publish(dir: File, key: String, persistStatusFile: Boolean, state: SubtitleTaskState) {
        _jobs.update { it+(key to state) }
        if (persistStatusFile) {
            runCatching { AtomicFiles.writeTextAtomic(File(dir,"subtitle-status.json"),JSONObject().put("phase",state.phase).put("message",state.message).put("count",state.count).toString()) }
        }
    }
}

object SubtitleService {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    val queue=SubtitleTaskQueue(scope) { file,options,progress ->
        BuiltInSubtitleEngine.recognize(
            video = file,
            options = options,
            authorize = { checkLiveAuthorization(options) },
            onProgress = progress,
        )
    }
    internal fun checkLiveAuthorization(
        options: SubtitleOptions,
        liveConfig: MonitorConfig? = com.liverec.desktop.monitor.MonitorHost.currentConfigOrNull(),
    ) {
        if (liveConfig == null) return
        if (!liveConfig.subtitleModuleEnabled) {
            throw CancellationException("内置字幕模块已停用，字幕任务已中止")
        }
        val useCloudAsr = options.engineMode == "cloud" || options.subtitleModel.asrEngine != AsrEngine.SENSEVOICE_LOCAL
        if (useCloudAsr && !liveConfig.subtitleAllowNetwork) {
            val resolvedCloud = EngineCatalog.resolveEffectiveCloudAsr(liveConfig)
            val endpoint = options.asrApiUrl.ifBlank { resolvedCloud.endpoint }
            val isLocal = endpoint.isNotBlank() && EndpointUrlPolicy.isLocalOrPrivateUrl(endpoint)
            if (!isLocal) {
                throw java.io.IOException("已关闭「允许联网（在线识别与翻译）」，已中止后续云端识别上传")
            }
        }
    }
    val jobs get()=queue.jobs
    fun activePaths()=queue.activePaths()
    fun isBusyKey(key: String) = queue.isBusyKey(key)
    fun cancel(dir: File)=queue.cancel(dir)
    fun cancelKey(key: String) = queue.cancelKey(key)
    fun onSegmentClosed(dir: File,file: File,offset: Long,options: SubtitleOptions) { queue.appendSegment(dir,file,offset,options) }
    fun onSegmentClosed(dir: File,file: File,offset: Long,options: SubtitleSessionOptions) { queue.appendSegment(dir,file,offset,options) }
    fun prepareSession(config: MonitorConfig)=SubtitleSessionOptions(scope,config)
    suspend fun finishSession(dir: File) { withTimeoutOrNull(1500) { queue.awaitIdle(dir) } }
    suspend fun shutdown() {
        val keys=queue.activePaths().toList()
        keys.forEach(queue::cancelKey)
        withTimeoutOrNull(2000) { keys.forEach {queue.awaitIdleKey(it)} }
        BuiltInSubtitleEngine.releaseMemory()
    }
    suspend fun generate(dir: File, files: List<File>, config: MonitorConfig): Boolean = withContext(Dispatchers.IO) {
        standaloneSubtitleTarget(dir, files)?.let { return@withContext generateForFile(it, config) }
        val lease = MediaPathLeases.tryAcquire(MediaPathLeases.Kind.SUBTITLE, files + dir) ?: return@withContext false
        lease.use { generateSession(dir, files, config) }
    }

    private suspend fun generateSession(dir: File, files: List<File>, config: MonitorConfig): Boolean {
        require(dir.isDirectory && files.all { it.isFile }) { "录播源不存在" }
        val spans=SessionMetaStore.read(dir)?.segments.orEmpty().associateBy {it.name}
        var offset=0L
        val inputs=files.map { file ->
            val span=spans[file.name]
            val start=span?.startMillis ?: offset
            val duration=span?.durationMillis ?: MediaProbe.probe(file,com.liverec.desktop.postprocess.FFmpegEngine.resolveFfmpegPath(config.ffmpegPath)).durationMillis
            require(duration>0) {"无法确定 ${file.name} 的时长"}
            offset=start+duration
            file to start
        }
        val targetCanonical = runCatching { dir.canonicalPath }.getOrElse { dir.absolutePath }
        val activeRecPaths = com.liverec.desktop.recorder.RecordingController.activeSessionPaths()
            .mapTo(mutableSetOf()) { p -> runCatching { File(p).canonicalPath }.getOrElse { File(p).absolutePath } }
        check(targetCanonical !in activeRecPaths) {"请停止录制后生成整场字幕"}
        val options = prepareSubtitleOptions(config)
        return queue.submit(dir,inputs,options)
    }
    suspend fun generateForFile(file: File, config: MonitorConfig): Boolean = withContext(Dispatchers.IO) {
        val lease = MediaPathLeases.tryAcquire(MediaPathLeases.Kind.SUBTITLE, ExportLibrary.mediaAndSubtitleFiles(file))
            ?: return@withContext false
        lease.use {
            require(file.isFile) { "视频文件不存在" }
            val ffmpegBin = com.liverec.desktop.postprocess.FFmpegEngine.resolveFfmpegPath(config.ffmpegPath)
            val duration = MediaProbe.probe(file, ffmpegBin).durationMillis
            require(duration > 0L) { "无法确定 ${file.name} 的时长" }
            queue.submitForFile(file, prepareSubtitleOptions(config))
        }
    }
    fun importSrt(dir: File, text: String, video: File? = null) {
        val target = video ?: dir
        val cues=parseSrt(text)
        require(cues.isNotEmpty()) {"SRT 没有有效字幕"}
        val paths = video?.let(ExportLibrary::mediaAndSubtitleFiles) ?: listOf(dir)
        val lease = checkNotNull(MediaPathLeases.tryAcquire(MediaPathLeases.Kind.SUBTITLE, paths)) {
            "文件正在删除或归档，请稍后重试"
        }
        lease.use {
            queue.guardNotBusy(target.canonicalPath, "字幕任务仍在运行，请先取消") {
                if (video != null) {
                    require(video.isFile) { "视频文件不存在" }
                    AtomicFiles.writeTextAtomic(ExportLibrary.subtitleFileFor(video), formatSrt(cues))
                } else {
                    require(dir.isDirectory) { "录播目录不存在" }
                    SubtitleStore.replace(dir,cues)
                }
            }
        }
    }
}
