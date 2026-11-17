package com.liverec.desktop.translate

import com.liverec.desktop.core.AtomicFiles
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

fun MonitorConfig.subtitleOptions() = SubtitleOptions(projectPath=subtitleProjectPath, language=subtitleLanguage, translate=subtitleTranslate, allowNetwork=subtitleAllowNetwork, executablePath=subtitleExecutablePath)

/** Shared with conversion: a recognizer's source must not be deleted underneath it. */
object SubtitleMediaLocks {
    private val locks = ConcurrentHashMap<String, Mutex>()
    fun forDir(dir: File): Mutex = locks.computeIfAbsent(dir.canonicalPath) { Mutex() }
}

data class SubtitleTaskState(val phase: String, val progress: Float = 0f, val message: String = "", val count: Int = 0, val busy: Boolean = true)

class SubtitleTaskQueue(
    private val scope: CoroutineScope,
    private val recognize: suspend (File, SubtitleOptions, (String, Float) -> Unit) -> SubtitleResult,
) {
    private data class Work(val dir: File, val files: List<Pair<File,Long>>, val options: SubtitleOptions, val append: Boolean, val key: String, val handle: CompletableJob)
    private val queue = Channel<Work>(8)
    private val lock = Any()
    private val pending = mutableMapOf<String, Int>()
    private val handles = mutableMapOf<String, MutableSet<CompletableJob>>()
    private val full = mutableSetOf<String>()
    private val revision = MutableStateFlow(0L)
    private val _jobs = MutableStateFlow<Map<String, SubtitleTaskState>>(emptyMap())
    val jobs: StateFlow<Map<String, SubtitleTaskState>> = _jobs.asStateFlow()

    init { scope.launch { for (work in queue) runWork(work) } }
    fun isBusy(dir: File): Boolean = synchronized(lock) { (pending[dir.canonicalPath] ?: 0) > 0 }
    fun activePaths(): Set<String> = synchronized(lock) { pending.filterValues { it > 0 }.keys.toSet() }
    fun submit(dir: File, files: List<Pair<File,Long>>, options: SubtitleOptions): Boolean = enqueue(dir, files, options, false)
    fun appendSegment(dir: File, file: File, offset: Long, options: SubtitleOptions): Boolean = enqueue(dir,listOf(file to offset),options,true)
    private fun enqueue(dir: File, files: List<Pair<File,Long>>, options: SubtitleOptions, append: Boolean): Boolean = synchronized(lock) {
        val key = dir.canonicalPath
        if (files.isEmpty() || key in full || (!append && (pending[key] ?: 0) > 0)) return false
        val handle = Job()
        val work = Work(dir,files,options,append,key,handle)
        pending[key] = (pending[key] ?: 0) + 1
        handles.getOrPut(key) { mutableSetOf() }.add(handle)
        if (!append) full.add(key)
        if (queue.trySend(work).isFailure) {
            release(work)
            publish(dir,SubtitleTaskState("未完成",message="字幕队列已满，请稍后手动生成"))
            false
        } else {
            publish(dir,SubtitleTaskState("排队中"))
            true
        }
    }
    fun cancel(dir: File) = synchronized(lock) { handles[dir.canonicalPath]?.forEach { it.cancel() } }
    suspend fun awaitIdle(dir: File) {
        val key=dir.canonicalPath
        while (true) {
            val observed=revision.value
            if (synchronized(lock) { (pending[key] ?: 0) == 0 }) return
            revision.first { it != observed }
        }
    }
    private suspend fun runWork(work: Work) {
        try {
            withContext(work.handle) {
                SubtitleMediaLocks.forDir(work.dir).withLock {
                    val merged=mutableListOf<SubtitleCue>()
                    val warnings=mutableListOf<String>()
                    work.files.forEachIndexed { i,(file,offset) ->
                        ensureActive()
                        publish(work.dir,SubtitleTaskState("识别中",i.toFloat()/work.files.size,file.name))
                        val result=recognize(file,work.options) { stage,p -> publish(work.dir,SubtitleTaskState(stage,(i+p)/work.files.size,file.name)) }
                        warnings+=result.warnings
                        merged+=result.cues.map { it.copy(startMillis=Math.addExact(it.startMillis,offset),endMillis=Math.addExact(it.endMillis,offset)) }
                    }
                    ensureActive()
                    if (merged.isEmpty()) {
                        publish(work.dir,SubtitleTaskState("无语音",1f,warnings.joinToString("；").ifBlank { "未检测到有效语音，保留已有字幕" }))
                    } else {
                        if (!work.append && work.files.size == 1 && !File(work.dir,"session.json").isFile) {
                            AtomicFiles.writeTextAtomic(File(work.files[0].first.parentFile,work.files[0].first.nameWithoutExtension+".srt"),formatSrt(merged))
                        } else if(work.append) SubtitleStore.append(work.dir,0,merged)
                        else SubtitleStore.replace(work.dir,merged)
                        publish(work.dir,SubtitleTaskState(if(warnings.isEmpty()) "完成" else "部分完成",1f,warnings.joinToString("；"),merged.size))
                    }
                }
            }
        } catch(e: CancellationException) { publish(work.dir,SubtitleTaskState("已取消",message="已有字幕保留")) }
        catch(e: Exception) { publish(work.dir,SubtitleTaskState("失败",message=e.message ?: "字幕生成失败")) }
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
    private fun publish(dir: File, state: SubtitleTaskState) {
        _jobs.update { it+(dir.canonicalPath to state) }
        runCatching { AtomicFiles.writeTextAtomic(File(dir,"subtitle-status.json"),JSONObject().put("phase",state.phase).put("message",state.message).put("count",state.count).toString()) }
    }
}

object SubtitleService {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    val queue=SubtitleTaskQueue(scope) { file,options,progress -> SubtitleBridge.recognize(file,options,progress) }
    val jobs get()=queue.jobs
    fun activePaths()=queue.activePaths()
    fun cancel(dir: File)=queue.cancel(dir)
    fun onSegmentClosed(dir: File,file: File,offset: Long,options: SubtitleOptions) { queue.appendSegment(dir,file,offset,options) }
    suspend fun finishSession(dir: File) { withTimeoutOrNull(1500) { queue.awaitIdle(dir) } }
    suspend fun shutdown() {
        val dirs=queue.activePaths().map(::File)
        dirs.forEach(queue::cancel)
        withTimeoutOrNull(2000) { dirs.forEach {queue.awaitIdle(it)} }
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
        check(dir.absolutePath !in com.liverec.desktop.recorder.RecordingController.activeSessionPaths()) {"请停止录制后生成整场字幕"}
        queue.submit(dir,inputs,config.subtitleOptions())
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
