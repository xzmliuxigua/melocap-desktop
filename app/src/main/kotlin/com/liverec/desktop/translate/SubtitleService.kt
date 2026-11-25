package com.liverec.desktop.translate

import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.data.AsrEngine
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.recorder.RecordingStorage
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
    val activeAsrEngine = if (subtitleModel.asrEngine != AsrEngine.SENSEVOICE_LOCAL) {
        subtitleModel.asrEngine
    } else if (subtitleEngineMode == "cloud") {
        AsrEngine.WHISPER_API
    } else {
        AsrEngine.SENSEVOICE_LOCAL
    }
    val asrKey = SubtitleKeys.getAsrKeyFor(activeAsrEngine.id, activeAsrEngine.id)
        .ifBlank { subtitleAsrApiKey }
    val canonicalProv = ModelPresets.canonicalTranslationId(subtitleModel.translationProvider)
    val trKey = SubtitleKeys.getTranslationKeyFor(canonicalProv, canonicalProv)
        .ifBlank { subtitleTranslateApiKey }
    val slot = EngineCatalog.resolveTranslationSlot(subtitleModel, canonicalProv)
    val asrSlot = EngineCatalog.resolveAsrSlot(subtitleModel, activeAsrEngine)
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
        engineMode = if (activeAsrEngine != AsrEngine.SENSEVOICE_LOCAL) "cloud" else subtitleEngineMode,
        ffmpegPath = ffmpegPath,
        asrApiUrl = subtitleAsrApiUrl.ifBlank { asrSlot.endpoint.ifBlank { subtitleModel.asrEndpoint } },
        asrApiKey = asrKey,
        asrModel = if (activeAsrEngine != AsrEngine.SENSEVOICE_LOCAL) {
            asrSlot.model.ifBlank { subtitleModel.asrModel.ifBlank { subtitleAsrModel } }
        } else {
            subtitleAsrModel.ifBlank { subtitleModel.asrLocalModelId }
        },
        translateApiUrl = subtitleTranslateApiUrl.ifBlank { subtitleModel.translationBaseUrl.ifBlank { slot.baseUrl } },
        translateApiKey = trKey,
        translateModel = subtitleTranslateModel.ifBlank { subtitleModel.translationModel.ifBlank { slot.model } },
        targetLanguage = subtitleModel.targetLang.ifBlank { subtitleTargetLanguage },
        recognizeOnly = subtitleRecognizeOnly,
        subtitleModel = subtitleModel,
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
        val handle: CompletableJob,
    )
    private val queue = Channel<Work>(8)
    private val lock = Any()
    private val pending = mutableMapOf<String, Int>()
    private val handles = mutableMapOf<String, MutableSet<CompletableJob>>()
    private val full = mutableSetOf<String>()
    private val revision = MutableStateFlow(0L)
    private val _jobs = MutableStateFlow<Map<String, SubtitleTaskState>>(emptyMap())
    val jobs: StateFlow<Map<String, SubtitleTaskState>> = _jobs.asStateFlow()

    init { scope.launch { for (work in queue) runWork(work) } }
    fun isBusy(dir: File): Boolean = isBusyKey(dir.canonicalPath)
    fun isBusyKey(key: String): Boolean = synchronized(lock) { (pending[key] ?: 0) > 0 }
    fun activePaths(): Set<String> = synchronized(lock) { pending.filterValues { it > 0 }.keys.toSet() }
    fun submit(dir: File, files: List<Pair<File,Long>>, options: SubtitleOptions): Boolean =
        enqueue(dir, files, {options}, append = false, key = dir.canonicalPath, lockKey = dir.canonicalPath, persistStatusFile = true)
    fun submitForFile(file: File, options: SubtitleOptions): Boolean =
        enqueue(file.parentFile ?: File("."), listOf(file to 0L), {options}, append = false, key = file.canonicalPath, lockKey = file.canonicalPath, persistStatusFile = false)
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
    ): Boolean = synchronized(lock) {
        if (files.isEmpty() || key in full || (!append && (pending[key] ?: 0) > 0)) return false
        val handle = Job()
        val work = Work(dir, files, options, append, key, lockKey, persistStatusFile, handle)
        pending[key] = (pending[key] ?: 0) + 1
        handles.getOrPut(key) { mutableSetOf() }.add(handle)
        if (!append) full.add(key)
        // Publish before handing work to a possibly immediate worker.
        publish(dir, key, persistStatusFile, SubtitleTaskState("排队中"))
        if (queue.trySend(work).isFailure) {
            release(work)
            publish(dir, key, persistStatusFile, SubtitleTaskState("未完成",message="字幕队列已满，请稍后手动生成",busy=(pending[key] ?: 0)>0))
            false
        } else true
    }
    fun cancel(dir: File) = cancelKey(dir.canonicalPath)
    fun cancelKey(key: String) = synchronized(lock) { handles[key]?.forEach { it.cancel() } }
    suspend fun awaitIdle(dir: File) = awaitIdleKey(dir.canonicalPath)
    suspend fun awaitIdleKey(key: String) {
        while (true) {
            val observed=revision.value
            if (synchronized(lock) { (pending[key] ?: 0) == 0 }) return
            revision.first { it != observed }
        }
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
                        if (!work.append && work.files.size == 1 && !File(work.dir,"session.json").isFile) {
                            AtomicFiles.writeTextAtomic(File(work.files[0].first.parentFile,work.files[0].first.nameWithoutExtension+".srt"),formatSrt(merged))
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
    val queue=SubtitleTaskQueue(scope) { file,options,progress -> BuiltInSubtitleEngine.recognize(file,options,progress) }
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
        queue.submit(dir,inputs,options)
    }
    suspend fun generateForFile(file: File, config: MonitorConfig): Boolean = withContext(Dispatchers.IO) {
        require(file.isFile) { "视频文件不存在" }
        val ffmpegBin = com.liverec.desktop.postprocess.FFmpegEngine.resolveFfmpegPath(config.ffmpegPath)
        val duration = MediaProbe.probe(file, ffmpegBin).durationMillis
        require(duration > 0L) { "无法确定 ${file.name} 的时长" }
        val options = prepareSubtitleOptions(config)
        queue.submitForFile(file, options)
    }
    fun importSrt(dir: File, text: String, video: File? = null) {
        check(!queue.isBusy(dir)) {"字幕任务仍在运行，请先取消"}
        val cues=parseSrt(text)
        require(cues.isNotEmpty()) {"SRT 没有有效字幕"}
        if (video != null && !File(dir,"session.json").isFile) {
            AtomicFiles.writeTextAtomic(File(video.parentFile,video.nameWithoutExtension+".srt"),formatSrt(cues))
        } else SubtitleStore.replace(dir,cues)
    }
}
