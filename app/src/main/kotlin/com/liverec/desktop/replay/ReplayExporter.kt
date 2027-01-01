package com.liverec.desktop.replay

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.collapseDuplicateDanmaku
import com.liverec.desktop.data.MarkerSource
import com.liverec.desktop.data.SessionMarker
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.RecordingStorage
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class ReplayExportOutcome(
    val sessionDir: File,
    val file: File,
    val assFile: File?,
    val durationMillis: Long,
    val sizeBytes: Long,
    val sliceStartWallMillis: Long,
)

data class ReplayExportMetadata(
    val platform: PlatformId,
    val roomId: String,
    val anchorName: String,
    val displayName: String? = null,
    val roomTitle: String? = null,
    val qualityLabel: String? = null,
    val automatic: Boolean = false,
    val filterDuplicateDanmaku: Boolean = true,
    val replayTrigger: String? = null,
    val replayPeakRatio: Double? = null,
    val replayPeakBurstCount: Int? = null,
    val replayHighlightScore: Double? = null,
    val autoPeakBookmarks: Boolean = false,
    val fallbackPeakOffsetMillis: Long? = null,
)

/** 只读取已冻结的快照；整个调用结束后，无论成败都交还磁盘块引用。 */
object ReplayExporter {
    private const val TAG = "ReplayExporter"
    private const val TIMEOUT_SECONDS = 120L
    private const val STDERR_TAIL_CHARS = 8_192

    fun exportSnapshot(
        snapshot: ReplaySnapshot,
        danmakuItems: List<DanmakuItem>,
        metadata: ReplayExportMetadata,
        ffmpegPath: String,
        recordingsRoot: File = RecordingStorage.root(),
        workRoot: File = ReplayStorage.root(),
        zone: TimeZone = TimeZone.getDefault(),
        danmakuStyle: com.liverec.desktop.data.DanmakuStyleConfig = com.liverec.desktop.monitor.MonitorHost.currentConfigOrNull()?.danmakuStyle
            ?: com.liverec.desktop.data.DanmakuStyleConfig(),
        sessionDirTemplate: String = com.liverec.desktop.monitor.MonitorHost.currentConfigOrNull()?.sessionDirNameTemplate
            ?: com.liverec.desktop.core.FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE,
    ): Result<ReplayExportOutcome> {
        var workDir: File? = null
        return runCatching {
            try {
                val dir = ReplayStorage.newExportWorkDir(workRoot)
                workDir = dir
                val entries: List<Pair<File, Long>> = if (snapshot.orderedChunks.isNotEmpty()) {
                    snapshot.orderedChunks.mapIndexed { index, item ->
                        val padded = index.toString().padStart(4, '0')
                        when (item) {
                            is ReplaySnapshotChunk.Disk -> item.file to item.durationMillis
                            is ReplaySnapshotChunk.Ram -> {
                                val target = File(dir, "chunk_$padded.flv")
                                item.block.writeTo(target)
                                target to item.durationMillis
                            }
                            is ReplaySnapshotChunk.MemoryTail -> {
                                val target = File(dir, "tail_$padded.flv")
                                item.chunk.writeFlvTo(target)
                                target to item.durationMillis
                            }
                        }
                    }
                } else {
                    val tailFiles = snapshot.memoryTailChunks.mapIndexed { index, chunk ->
                        File(dir, "tail_${index.toString().padStart(3, '0')}.flv").also(chunk::writeFlvTo)
                    }
                    snapshot.pinnedFiles.mapIndexed { index, file ->
                        file to snapshot.pinnedChunkDurationsMillis.getOrElse(index) { 0L }
                    } + snapshot.memoryTailChunks.mapIndexed { index, chunk ->
                        tailFiles[index] to (chunk.endOutTs - chunk.startOutTs)
                    }
                }
                val inputs = entries.map { it.first }
                check(inputs.isNotEmpty()) { "当前回放缓冲暂无可保存画面" }

                val outTmp = File(dir, "${RecordingStorage.MP4_NAME}.tmp")
                val command = buildList {
                    add(ffmpegPath)
                    addAll(listOf("-nostdin", "-hide_banner", "-loglevel", "warning", "-y"))
                    if (inputs.size == 1) {
                        addAll(listOf("-i", inputs.single().absolutePath))
                    } else {
                        val concat = File(dir, "concat.txt")
                        concat.writeText(buildConcatManifest(entries), Charsets.UTF_8)
                        addAll(listOf("-f", "concat", "-safe", "0", "-i", concat.absolutePath))
                    }
                    if (snapshot.audioOnly) addAll(listOf("-vn", "-c:a", "copy"))
                    else addAll(listOf("-c", "copy"))
                    addAll(listOf("-movflags", "+faststart", "-f", "mp4", outTmp.absolutePath))
                }
                remux(command, outTmp)

                var jsonlSource: File? = null
                var assSource: File? = null
                var xmlSource: File? = null
                if (danmakuItems.isNotEmpty()) {
                    val jsonlTmp = File(dir, "${RecordingStorage.DANMAKU_JSONL_NAME}.tmp")
                    runCatching {
                        if (DanmakuStore.writeAll(jsonlTmp, danmakuItems)) jsonlTmp
                        else null
                    }.onFailure { error ->
                        AppLog.w(TAG, "回放原始弹幕导出失败，仍保存媒体：${error.message}", error)
                    }.getOrNull().also { jsonlSource = it }

                    val exportItems = runCatching {
                        if (metadata.filterDuplicateDanmaku) collapseDuplicateDanmaku(danmakuItems)
                        else danmakuItems
                    }.onFailure { error ->
                        AppLog.w(TAG, "回放弹幕去重失败，ASS/XML 使用原始弹幕：${error.message}", error)
                    }.getOrElse { danmakuItems }

                    val assTmp = File(dir, "${RecordingStorage.DANMAKU_ASS_NAME}.tmp")
                    runCatching {
                        val ass = DanmakuExport.toCombinedAss(
                            items = exportItems,
                            width = 1920,
                            height = 1080,
                            title = metadata.displayName ?: metadata.anchorName,
                            style = danmakuStyle,
                            includeNormal = true,
                            includeSuperChat = true,
                            includeGiftBanners = true,
                            sessionPlatform = metadata.platform,
                        )
                        if (ass.lineSequence().any { it.startsWith("Dialogue: ") }) {
                            assTmp.writeText(ass, Charsets.UTF_8)
                            assTmp.takeIf { it.isFile && it.length() > 0L }
                        } else null
                    }.onFailure { error ->
                        AppLog.w(TAG, "回放 ASS 弹幕导出失败，仍保存媒体：${error.message}", error)
                    }.getOrNull().also { assSource = it }

                    val xmlTmp = File(dir, "${RecordingStorage.DANMAKU_XML_NAME}.tmp")
                    runCatching {
                        xmlTmp.writeText(
                            DanmakuExport.toXml(exportItems, startedAtMillis = snapshot.sliceStartWallMillis),
                            Charsets.UTF_8,
                        )
                        xmlTmp.takeIf { it.isFile && it.length() > 0L }
                    }.onFailure { error ->
                        AppLog.w(TAG, "回放 XML 弹幕导出失败，仍保存媒体：${error.message}", error)
                    }.getOrNull().also { xmlSource = it }
                }

                val autoMarkers = if (metadata.autoPeakBookmarks) {
                    runCatching {
                        val nowMillis = System.currentTimeMillis()
                        ReplayPeakBookmarkExtractor.extract(
                            danmakuItems = danmakuItems,
                            durationMillis = snapshot.durationMillis,
                            fallbackTriggerOffsetMillis = metadata.fallbackPeakOffsetMillis,
                            sessionPlatform = metadata.platform,
                        ).map { peak ->
                            SessionMarker(
                                positionMillis = peak.positionMillis,
                                label = peak.label,
                                createdAtMillis = nowMillis,
                                source = MarkerSource.AUTO_PEAK,
                            )
                        }
                    }.onFailure { error ->
                        AppLog.w(TAG, "提取回放高能峰值书签失败，仍保存媒体：${error.message}", error)
                    }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }

                val meta = SessionMeta(
                    platform = metadata.platform,
                    roomId = metadata.roomId,
                    startedAtMillis = snapshot.sliceStartWallMillis,
                    firstTagAtMillis = snapshot.sliceStartWallMillis,
                    roomTitle = metadata.roomTitle,
                    anchorName = metadata.anchorName,
                    displayName = metadata.displayName ?: metadata.anchorName,
                    qualityLabel = metadata.qualityLabel,
                    automatic = metadata.automatic,
                    endedAtMillis = snapshot.sliceStartWallMillis + snapshot.durationMillis,
                    segmentCount = 0,
                    totalBytes = outTmp.length(),
                    cleanEnd = true,
                    videoDurationMillis = snapshot.durationMillis,
                    instantReplay = true,
                    replayTrigger = metadata.replayTrigger,
                    replayPeakRatio = metadata.replayPeakRatio?.takeIf { it.isFinite() },
                    replayPeakBurstCount = metadata.replayPeakBurstCount,
                    replayHighlightScore = metadata.replayHighlightScore?.takeIf { it.isFinite() },
                )
                val sessionDir = RecordingStorage.importReplaySession(
                    mp4Source = outTmp,
                    meta = meta,
                    danmakuJsonlSource = jsonlSource,
                    danmakuAssSource = assSource,
                    danmakuXmlSource = xmlSource,
                    rootDir = recordingsRoot,
                    zone = zone,
                    initialMarkers = autoMarkers,
                    nameTemplate = sessionDirTemplate,
                ) ?: throw IOException("即时回放已转封装，但归档到录播媒体库失败")
                val archivedFile = RecordingStorage.mp4In(sessionDir)
                ReplayExportOutcome(
                    sessionDir = sessionDir,
                    file = archivedFile,
                    assFile = RecordingStorage.danmakuAssIn(sessionDir).takeIf {
                        it.isFile && it.length() > 0L
                    },
                    durationMillis = snapshot.durationMillis,
                    sizeBytes = archivedFile.length(),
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
                        AppLog.w(TAG, "回放 FFmpeg 进程强制终止后仍未退出")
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
