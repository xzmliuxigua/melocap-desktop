package com.liverec.desktop.replay

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.export.ExportLibrary
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class ReplayExportOutcome(
    val file: File,
    val assFile: File?,
    val durationMillis: Long,
    val sizeBytes: Long,
    val sliceStartWallMillis: Long,
)

/** 只读取已冻结的快照；整个调用结束后，无论成败都交还磁盘块引用。 */
object ReplayExporter {
    private const val TAG = "ReplayExporter"
    private const val TIMEOUT_SECONDS = 120L
    private const val STDERR_TAIL_CHARS = 8_192

    fun exportSnapshot(
        snapshot: ReplaySnapshot,
        danmakuBuffer: ReplayDanmakuBuffer?,
        anchorName: String,
        ffmpegPath: String,
        exportRoot: File = ExportLibrary.root(),
        workRoot: File = ReplayStorage.root(),
    ): Result<ReplayExportOutcome> {
        var workDir: File? = null
        return runCatching {
            try {
                val dir = ReplayStorage.newExportWorkDir(workRoot)
                workDir = dir
                val inputs = snapshot.pinnedFiles + snapshot.memoryTailChunks.mapIndexed { index, chunk ->
                    File(dir, "tail_${index.toString().padStart(3, '0')}.flv").also(chunk::writeFlvTo)
                }
                check(inputs.isNotEmpty()) { "当前回放缓冲暂无可保存画面" }

                val ext = if (snapshot.audioOnly) ".m4a" else ".mp4"
                val outTmp = File(dir, "replay$ext.tmp")
                // 先落弹幕，避免 FFmpeg 执行期间原缓冲继续滚动而淘汰这段弹幕。
                val assTmp = File(dir, "replay.ass.tmp")
                val assSource = if (danmakuBuffer == null) null else {
                    runCatching {
                        assTmp.takeIf {
                            danmakuBuffer.exportAss(snapshot.sliceStartOutTs, snapshot.sliceEndOutTs, it) &&
                                it.isFile && it.length() > 0L
                        }
                    }.onFailure { error ->
                        AppLog.w(TAG, "回放弹幕导出失败，仍保存媒体：${error.message}", error)
                    }.getOrNull()
                }

                val command = buildList {
                    add(ffmpegPath)
                    addAll(listOf("-nostdin", "-hide_banner", "-loglevel", "warning", "-y"))
                    if (inputs.size == 1) {
                        addAll(listOf("-i", inputs.single().absolutePath))
                    } else {
                        val concat = File(dir, "concat.txt")
                        val entries = snapshot.pinnedFiles.mapIndexed { index, file ->
                            file to snapshot.pinnedChunkDurationsMillis.getOrElse(index) { 0L }
                        } + snapshot.memoryTailChunks.mapIndexed { index, chunk ->
                            inputs[snapshot.pinnedFiles.size + index] to (chunk.endOutTs - chunk.startOutTs)
                        }
                        concat.writeText(buildConcatManifest(entries), Charsets.UTF_8)
                        addAll(listOf("-f", "concat", "-safe", "0", "-i", concat.absolutePath))
                    }
                    if (snapshot.audioOnly) addAll(listOf("-vn", "-c:a", "copy"))
                    else addAll(listOf("-c", "copy"))
                    // 输出以 .tmp 结尾，必须显式指定 MP4/M4A 共用的封装器。
                    addAll(listOf("-movflags", "+faststart", "-f", "mp4", outTmp.absolutePath))
                }
                remux(command, outTmp)

                val archived = ExportLibrary.importReplay(
                    source = outTmp,
                    sourceStartedAtMillis = snapshot.sliceStartWallMillis,
                    anchorName = anchorName,
                    extension = ext,
                    assSource = assSource,
                    rootDir = exportRoot,
                ) ?: throw IOException("即时回放已转封装，但归档到作品库失败")
                ReplayExportOutcome(
                    file = archived,
                    assFile = ExportLibrary.assFileFor(archived).takeIf { it.isFile && it.length() > 0L },
                    durationMillis = snapshot.durationMillis,
                    sizeBytes = archived.length(),
                    sliceStartWallMillis = snapshot.sliceStartWallMillis,
                )
            } finally {
                // release 自身异常也不能跳过临时目录清理。
                try {
                    snapshot.release()
                } finally {
                    workDir?.let { ReplayStorage.deleteQuietly(it) }
                }
            }
        }.onFailure { error ->
            AppLog.w(TAG, "保存即时回放失败：${error.message}", error)
        }
    }

    private fun remux(command: List<String>, outTmp: File) {
        val process = ProcessBuilder(command)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectErrorStream(false)
            .start()
        val stderrTail = StringBuilder()
        var drain: Thread? = null
        var interrupted = false
        fun detail(): String = synchronized(stderrTail) { stderrTail.toString().trim() }

        try {
            process.outputStream.close()
            drain = thread(isDaemon = true, name = "replay-ffmpeg-stderr") {
                try {
                    process.errorStream.reader(Charsets.UTF_8).use { reader ->
                        val chars = CharArray(1_024)
                        while (true) {
                            val count = reader.read(chars)
                            if (count < 0) break
                            synchronized(stderrTail) {
                                stderrTail.append(chars, 0, count)
                                if (stderrTail.length > STDERR_TAIL_CHARS) {
                                    stderrTail.delete(0, stderrTail.length - STDERR_TAIL_CHARS)
                                }
                            }
                        }
                    }
                } catch (error: IOException) {
                    AppLog.w(TAG, "读取回放 FFmpeg 日志结束：${error.message}", error)
                }
            }
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                process.waitFor(5, TimeUnit.SECONDS)
                drain.join(1_000)
                throw IOException("FFmpeg 回放导出超时（${TIMEOUT_SECONDS} 秒），已强制终止。${detail()}")
            }
            drain.join(1_000)
            val exitCode = process.exitValue()
            if (exitCode != 0 || !outTmp.isFile || outTmp.length() <= 0L) {
                throw IOException("FFmpeg 回放导出失败（exit=$exitCode，未产出可用媒体）。${detail()}")
            }
        } catch (error: InterruptedException) {
            interrupted = true
            throw IOException("FFmpeg 回放导出被中断", error)
        } finally {
            try {
                if (process.isAlive) {
                    process.destroyForcibly()
                    if (!process.waitFor(5, TimeUnit.SECONDS)) {
                        AppLog.w(TAG, "FFmpeg 回放进程强制终止后仍未退出")
                    }
                }
                drain?.join(1_000)
            } catch (error: InterruptedException) {
                interrupted = true
                process.destroyForcibly()
                AppLog.w(TAG, "等待回放 FFmpeg 收尾被中断", error)
            } finally {
                for (stream in listOf(process.inputStream, process.errorStream, process.outputStream)) {
                    runCatching { stream.close() }.onFailure { error ->
                        AppLog.w(TAG, "关闭回放 FFmpeg 管道失败：${error.message}", error)
                    }
                }
                if (interrupted) Thread.currentThread().interrupt()
            }
        }
    }
}

internal fun buildConcatManifest(entries: List<Pair<File, Long>>): String = buildString {
    for ((file, durationMillis) in entries) {
        val escaped = file.absolutePath.replace("\\", "/").replace("'", "'\\''")
        append("file '").append(escaped).append("'\n")
        if (durationMillis > 0L) {
            append("duration ")
                .append(String.format(Locale.ROOT, "%.6f", durationMillis / 1_000.0))
                .append('\n')
        }
    }
}
