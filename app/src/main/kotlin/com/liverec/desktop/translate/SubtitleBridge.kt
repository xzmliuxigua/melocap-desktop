package com.liverec.desktop.translate

import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** A snapshot: jobs never read mutable settings halfway through a recording. */
data class SubtitleOptions(
    val projectPath: String = "",
    val pythonPath: String = "",
    val language: String = "auto",
    val translate: Boolean = false,
    val allowNetwork: Boolean = false,
)
data class SubtitleResult(val cues: List<SubtitleCue>, val warnings: List<String> = emptyList())

data class SubtitleInstallGuidance(val downloadUrl: String, val message: String)
private const val SUBTITLE_TRANSLATOR_RELEASES = "https://github.com/xzm9053-alt/live-translator/releases"
fun subtitleInstallGuidance(available: Boolean): SubtitleInstallGuidance? = if (available) null else SubtitleInstallGuidance(
    SUBTITLE_TRANSLATOR_RELEASES,
    "需要先下载安装西瓜翻译并解压，当前接入需要包含 tools/video_pipeline.py、Python 环境和本地模型的目录；仅有 EXE 的发布包不能直接连接。",
)

object SubtitleBridge {
    fun project(options: SubtitleOptions): File? = sequenceOf(
        options.projectPath, System.getenv("LIVEREC_TRANSLATOR_HOME").orEmpty(), "E:/翻译", "D:/翻译", "C:/翻译",
    ).filter { it.isNotBlank() }.map(::File).firstOrNull { File(it, "tools/video_pipeline.py").isFile && File(it, "speech/transcriber.py").isFile }
    fun python(root: File, options: SubtitleOptions): File? = sequenceOf(
        options.pythonPath, System.getenv("LIVEREC_TRANSLATOR_PYTHON").orEmpty(),
        File(root,"build_venv/Scripts/python.exe").path, File(root,".venv/Scripts/python.exe").path,
        File(root,"venv/Scripts/python.exe").path, File(root,".venv/bin/python").path,
    ).filter { it.isNotBlank() }.map(::File).firstOrNull { it.isFile }
    fun isAvailable(options: SubtitleOptions): Boolean {
        val root = project(options) ?: return false
        return python(root,options) != null && File(root,"models/sensevoice_onnx/model.int8.onnx").isFile &&
            File(root,"models/sensevoice_onnx/tokens.txt").isFile && File(root,"models/silero_vad.onnx").isFile
    }
    fun dependencyMessage(options: SubtitleOptions): String {
        val root = project(options) ?: return "未找到翻译软件，请选择包含 tools/video_pipeline.py 的目录"
        if (python(root,options) == null) return "未找到翻译软件的 Python 环境，请设置解释器路径"
        if (!File(root,"models/sensevoice_onnx/model.int8.onnx").isFile || !File(root,"models/sensevoice_onnx/tokens.txt").isFile) return "未找到本地 SenseVoice ONNX 模型"
        return "已连接 ${root.path}；本地 SenseVoice 可用"
    }
    suspend fun recognize(video: File, options: SubtitleOptions, onProgress: (String,Float)->Unit = {_,_->}): SubtitleResult = withContext(Dispatchers.IO) {
        require(video.isFile) { "视频不存在" }
        val root = project(options) ?: error("未找到翻译软件目录")
        val python = python(root,options) ?: error("未找到 Python 环境")
        val script = File.createTempFile("liverec-subtitle-", ".py")
        try {
            val resource = SubtitleBridge::class.java.getResourceAsStream("/subtitle_bridge.py") ?: error("字幕桥接资源缺失")
            resource.use { input -> script.outputStream().use { input.copyTo(it) } }
            val args = mutableListOf(python.absolutePath,"-I","-u",script.absolutePath,"--project",root.absolutePath,"--video",video.absolutePath,"--language",options.language)
            if(options.translate) args += "--translate"
            if(options.allowNetwork) args += "--allow-network"
            runCommand(args,6*60*60*1000L,onProgress)
        } finally { script.delete() }
    }
    /** Consume events while running. Redirected stderr cannot fill a pipe and stall FFmpeg/ASR. */
    internal suspend fun runCommand(command: List<String>, timeoutMillis: Long, onProgress: (String,Float)->Unit = {_,_->}): SubtitleResult = withContext(Dispatchers.IO) {
        val out = File.createTempFile("liverec-subtitle-", ".events")
        val err = File.createTempFile("liverec-subtitle-", ".stderr")
        var process: Process? = null
        try {
            val proc = ProcessBuilder(command).directory(out.parentFile).redirectOutput(out).redirectError(err).also {
                it.environment()["PYTHONIOENCODING"] = "utf-8"
            }.start()
            process=proc
            val cues = arrayListOf<SubtitleCue>()
            val warnings = arrayListOf<String>()
            var complete = false
            var failure: String? = null
            java.io.RandomAccessFile(out, "r").use { events ->
                fun handle(line: String) {
                    val event = runCatching { JSONObject(line) }.getOrNull() ?: return
                    when (event.optString("kind")) {
                        "progress" -> onProgress(event.optString("stage", "识别中"), event.optDouble("fraction", 0.0).toFloat().let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f })
                        "cue" -> {
                            val s = event.optLong("s", -1)
                            val e = event.optLong("e", -1)
                            if (s >= 0 && e > s && (event.optString("x").isNotBlank() || event.optString("y").isNotBlank())) {
                                cues += SubtitleCue(s, e, event.optString("x"), event.optString("y"))
                            }
                        }
                        "warn" -> warnings += event.optString("message")
                        "error" -> failure = event.optString("message", "识别失败")
                        "done" -> complete = true
                    }
                }
                val partial = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                fun drain() {
                    while (events.filePointer < events.length()) {
                        val count = events.read(buffer)
                        if (count <= 0) break
                        for (i in 0 until count) {
                            if (buffer[i] == 10.toByte()) {
                                val line = partial.toString("UTF-8")
                                partial.reset()
                                if (line.isNotBlank()) handle(line)
                            } else {
                                check(partial.size() < 4 * 1024 * 1024) { "字幕事件超出大小限制" }
                                partial.write(buffer[i].toInt())
                            }
                        }
                    }
                }
                withTimeout(timeoutMillis) {
                    while (proc.isAlive) {
                        drain()
                        delay(50)
                    }
                    drain()
                }
            }
            failure?.let { error(it) }
            val exitCode = proc.exitValue()
            check(exitCode == 0 && complete) { "识别进程未正常完成（退出码 $exitCode）" }
            SubtitleResult(cues.sortedBy { it.startMillis }, warnings)
        } finally {
            process?.let { proc ->
                if(proc.isAlive) {
                    val children=proc.toHandle().descendants().toList()
                    children.asReversed().forEach { it.destroyForcibly() }
                    proc.destroyForcibly()
                    proc.waitFor(2,TimeUnit.SECONDS)
                }
            }
            out.delete();err.delete()
        }
    }
}
