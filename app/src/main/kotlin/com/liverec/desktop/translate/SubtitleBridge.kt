package com.liverec.desktop.translate

import com.liverec.desktop.core.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

/**
 * 西瓜录制 → 西瓜翻译 的字幕调用层。
 *
 * 为什么是子进程而不是库
 * -------------------
 * 西瓜翻译是 Python + PyQt，不可能进这个 JVM。而且识别模型有 228MB，
 * 拉起来就占内存 —— 放在子进程里跑完就退，不会像常驻线程那样把内存一直占着。
 *
 * 桥接脚本从 jar 里解出来跑
 * -------------------------
 * `subtitle_bridge.py` 打在 jar 资源里，运行时落到临时目录。
 * 这样发布包里不用再带一份 py 文件，也不担心用户把它弄丢。
 * 每次启动都重写一次，保证与当前版本一致。
 */
object SubtitleBridge {

    private const val TAG = "SubtitleBridge"

    /**
     * 西瓜翻译的安装位置。
     *
     * 按优先级从上往下试：环境变量可以覆盖（便于把项目搬到别处），
     * 然后是当前机器上实际的位置。
     */
    fun resolveProjectRoot(override: String = ""): File? {
        val candidates = buildList {
            override.trim().takeIf { it.isNotBlank() }?.let { add(it) }
            System.getenv("LIVEREC_TRANSLATOR_HOME")?.takeIf { it.isNotBlank() }?.let { add(it) }
            add("E:\\翻译")
            add("D:\\翻译")
            add("C:\\翻译")
        }
        return candidates.asSequence()
            .map(::File)
            .firstOrNull { File(it, "tools/video_pipeline.py").isFile }
    }

    /**
     * Python 解释器。
     *
     * 优先用项目自带的 venv（它装了 sherpa-onnx / httpx / numpy）。
     * 系统 Python 大概率一个依赖都没有，所以只作为最后一档。
     */
    fun resolvePython(projectRoot: File, override: String = ""): File? {
        val candidates = buildList {
            override.trim().takeIf { it.isNotBlank() }?.let { add(File(it)) }
            System.getenv("LIVEREC_TRANSLATOR_PYTHON")?.takeIf { it.isNotBlank() }
                ?.let { add(File(it)) }
            add(File(projectRoot, "build_venv/Scripts/python.exe"))
            add(File(projectRoot, ".venv/Scripts/python.exe"))
            add(File(projectRoot, "venv/Scripts/python.exe"))
            add(File("C:\\Program Files\\Python311\\python.exe"))
        }
        return candidates.firstOrNull { it.isFile }
    }

    /**
     * 把打在 jar 里的桥接脚本落到磁盘。
     *
     * 每次都重写：脚本只有几 KB，但旧版本残留会让人调试到怀疑人生。
     */
    fun materializeScript(): File? {
        val target = File(System.getProperty("java.io.tmpdir"), "liverec-subtitle-bridge.py")
        return runCatching {
            val stream = SubtitleBridge::class.java.getResourceAsStream("/subtitle_bridge.py")
                ?: return null
            stream.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            target
        }.getOrElse { e ->
            AppLog.e(TAG, "桥接脚本落盘失败：${e.message}", e)
            null
        }
    }

    fun srtFor(video: File): File =
        File(video.parentFile, video.nameWithoutExtension + ".srt")

    fun burnedFor(video: File): File =
        File(video.parentFile, video.nameWithoutExtension + ".翻译.mp4")

    /**
     * 检测本地 SenseVoice 离线模型文件大小（bytes）。
     */
    fun getSenseVoiceModelSize(): Long {
        val root = resolveProjectRoot() ?: return 0L
        val onnxDir = File(root, "models/sensevoice_onnx")
        val torchDir = File(root, "models/SenseVoiceSmall")
        var total = 0L
        if (onnxDir.isDirectory) {
            total += onnxDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
        if (torchDir.isDirectory) {
            total += torchDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
        return total
    }

    /**
     * 删除本地 SenseVoice 模型文件以释放磁盘空间。
     */
    fun deleteSenseVoiceModels(): Boolean {
        val root = resolveProjectRoot() ?: return false
        var ok = true
        val onnxDir = File(root, "models/sensevoice_onnx")
        if (onnxDir.exists()) {
            ok = ok && onnxDir.deleteRecursively()
        }
        val torchDir = File(root, "models/SenseVoiceSmall")
        if (torchDir.exists()) {
            ok = ok && torchDir.deleteRecursively()
        }
        return ok
    }

    // ──────────────────── 运行 ────────────────────

    /** 一次运行的结果。 */
    data class Outcome(
        val srt: File? = null,
        val burned: File? = null,
        val cues: Int = 0,
        val segments: Int = 0,
        val failedTranslations: Int = 0,
        val warnings: List<String> = emptyList(),
        val error: String? = null,
        /** 逐句字幕。录制期自动字幕靠它累加，不靠 SRT 反解析。 */
        val cueList: List<Cue> = emptyList(),
    ) {
        val ok: Boolean get() = error == null && srt != null
    }

    /**
     * 同步跑完一条视频。调用方负责放到后台线程。
     *
     * @param onEvent 逐条回调，用于实时更新进度；传 null 则只等结果。
     */
    /** 一句字幕。与 Python 侧 `srt_formatter.Cue` 字段对应。 */
    data class Cue(
        val startMillis: Long,
        val endMillis: Long,
        val source: String,
        val translation: String,
    )

    fun run(
        video: File,
        burn: Boolean = false,
        mode: String = "both",
        asrEngine: String = "",
        asrOnly: Boolean = false,
        outFile: File? = null,
        language: String = "",
        onEvent: ((SubtitleBridgeEvent) -> Unit)? = null,
    ): Outcome {
        if (!video.isFile) return Outcome(error = "视频不存在：${video.absolutePath}")

        val projectRoot = resolveProjectRoot()
            ?: return Outcome(error = "未找到西瓜翻译目录（需要包含 tools/video_pipeline.py）")
        val python = resolvePython(projectRoot)
            ?: return Outcome(error = "未找到 Python 解释器")
        val script = materializeScript()
            ?: return Outcome(error = "桥接脚本缺失（打包时未包含资源）")

        val cmd = buildList {
            add(python.absolutePath)
            add("-u")  // 关键：不加就是块缓冲，进度会在进程结束时才一次性出来
            add(script.absolutePath)
            add("--project"); add(projectRoot.absolutePath)
            add("--video"); add(video.absolutePath)
            add("--mode"); add(mode)
            if (asrEngine.isNotBlank()) { add("--asr-engine"); add(asrEngine) }
            if (asrOnly) add("--asr-only")
            if (language.isNotBlank()) { add("--language"); add(language) }
            outFile?.let { add("--out"); add(it.absolutePath) }
            if (burn) add("--burn")
        }

        AppLog.i(TAG, "启动字幕翻译：${video.name} burn=$burn mode=$mode")

        var outcome = Outcome()
        val warnings = mutableListOf<String>()
        val cueList = mutableListOf<Cue>()

        try {
            // ⚠ 为什么要落盘而不走管道
            //
            // 应用是 javaw（GUI 子系统）启动的。用户在录制中点退出时，
            // 字幕子进程恰好在 JVM 关闭路径上启动。若 stdout 走匿名管道，
            // JVM 一退出，管道句柄就被 OS 回收，Python 下次往 stdout 写就撞
            // 断管，被 Windows 以 0xC000013A (STATUS_CONTROL_C_EXIT) 终止 ——
            // 脚本启动后第一行就是 emit("stage")，所以 87ms 就死。
            // 改成文件重定向后，子进程拿的是文件句柄，父进程死不死都能写完。
            // 实测对照：同一份脚本、同样 halt(0)，文件模式 5 条字幕正常落盘，
            // 管道模式一条都没有。
            val stdoutFile = File.createTempFile("liverec-bridge-", ".out")
            val stderrFile = File.createTempFile("liverec-bridge-", ".err")
            val proc = ProcessBuilder(cmd)
                .redirectErrorStream(false)
                .redirectOutput(stdoutFile)
                .redirectError(stderrFile)
                .also { it.environment()["PYTHONIOENCODING"] = "utf-8" }
                .start()

            val code = proc.waitFor()

            // 进程结束后才读：这样不需要任何读取线程，
            // 也就不会因为父进程死了而丢失中间事件。
            stdoutFile.useLines(Charsets.UTF_8) { lines ->
                lines.forEach { line ->
                    val event = SubtitleBridgeEvent.parse(line) ?: return@forEach
                    onEvent?.invoke(event)
                    outcome = when (event) {
                        is SubtitleBridgeEvent.Segment -> {
                            cueList += Cue(
                                startMillis = event.startMs,
                                endMillis = event.endMs,
                                source = event.source,
                                translation = event.translation,
                            )
                            outcome.copy(cueList = cueList.toList())
                        }
                        is SubtitleBridgeEvent.SrtWritten -> outcome.copy(
                            srt = File(event.path),
                            cues = event.cues,
                            segments = event.segments,
                            failedTranslations = event.failedTranslations,
                        )
                        is SubtitleBridgeEvent.Burned -> outcome.copy(burned = File(event.path))
                        is SubtitleBridgeEvent.Warning -> {
                            warnings += event.message
                            outcome.copy(warnings = warnings.toList())
                        }
                        is SubtitleBridgeEvent.Error -> {
                            AppLog.e(TAG, "字幕失败：${event.message}")
                            outcome.copy(error = event.message)
                        }
                        else -> outcome
                    }
                }
            }

            // stderr 只进日志；读它不影响结果。
            runCatching {
                stderrFile.forEachLine(Charsets.UTF_8) { line ->
                    if (line.isNotBlank()) AppLog.i("$TAG/py", line)
                }
            }
            stdoutFile.delete()
            stderrFile.delete()

            if (code != 0 && outcome.error == null) {
                outcome = outcome.copy(error = "子进程退出码 $code")
            }
        } catch (e: Exception) {
            AppLog.e(TAG, "字幕任务异常：${e.message}", e)
            outcome = outcome.copy(error = "子进程启动失败：${e.message}")
        }

        AppLog.i(
            TAG,
            "字幕任务结束：${video.name} ok=${outcome.ok} cues=${outcome.cues} "
                + "srt=${outcome.srt?.name} burned=${outcome.burned?.name}"
                + (outcome.error?.let { " err=$it" } ?: ""),
        )
        return outcome
    }

    // ──────────────────── 理解状态 ────────────────────

    /** 当前正在跑的任务（UI 直接订阅）。 */
    private val _running = MutableStateFlow<Map<String, SubtitleJob>>(emptyMap())
    val running: StateFlow<Map<String, SubtitleJob>> = _running.asStateFlow()

    /** 按视频绝对路径为键登记一个任务。 */
    fun jobKey(video: File): String = video.absolutePath

    /**
     * 后台跑一条视频。已在跑的同一视频直接跳过。
     *
     * @return false 表示该视频已有任务在跑。
     */
    suspend fun launch(
        video: File,
        burn: Boolean = false,
        mode: String = "source",
        asrEngine: String = "",
        asrOnly: Boolean = true,
        language: String = "",
    ): Boolean = withContext(Dispatchers.IO) {
        val key = jobKey(video)
        var started = false
        _running.update { current ->
            if (current.containsKey(key)) {
                current
            } else {
                started = true
                current + (key to SubtitleJob(video = video, stage = "准备中", fraction = 0f))
            }
        }
        if (!started) return@withContext false

        try {
            val outcome = run(
                video = video,
                burn = burn,
                mode = mode,
                asrEngine = asrEngine,
                asrOnly = asrOnly,
                language = language,
            ) { event ->
                _running.update { current ->
                    val job = current[key] ?: return@update current
                    val next = when (event) {
                        is SubtitleBridgeEvent.Progress -> job.copy(
                            stage = stageLabel(event.stage),
                            fraction = event.fraction,
                        )
                        is SubtitleBridgeEvent.Segment -> job.copy(segments = event.index)
                        else -> job
                    }
                    current + (key to next)
                }
            }
            _running.update { it + (key to SubtitleJob(
                video = video,
                stage = if (outcome.ok) "完成" else "失败",
                fraction = 1f,
                outcome = outcome,
                finished = true,
            )) }
            outcome.ok
        } finally {
            // 留一小会儿让 UI 显示「完成」，然后清掉；失败也清，避免卡片一直挂着红点
            kotlinx.coroutines.delay(4_000)
            _running.update { it - key }
        }
    }

    /** 中文阶段名，直接给用户看。 */
    internal fun stageLabel(stage: String): String = when (stage) {
        "loading" -> "加载识别引擎"
        "extracting" -> "识别与翻译"
        "burning" -> "压制字幕"
        "done" -> "收尾"
        else -> stage
    }
}

/** 一个正在跑（或刚跑完）的字幕任务。 */
data class SubtitleJob(
    val video: File,
    val stage: String,
    val fraction: Float,
    val segments: Int = 0,
    val outcome: SubtitleBridge.Outcome? = null,
    val finished: Boolean = false,
)
