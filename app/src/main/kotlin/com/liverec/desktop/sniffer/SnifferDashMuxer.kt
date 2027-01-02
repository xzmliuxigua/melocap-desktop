package com.liverec.desktop.sniffer

import com.liverec.desktop.core.AtomicFiles
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.Response

internal object SnifferDashMuxer {
    fun buildDashMuxArgs(
        videoPath: String,
        audioPath: String,
        outputPath: String,
    ): List<String> = listOf(
        "-y",
        "-nostdin",
        "-i", videoPath,
        "-i", audioPath,
        "-map", "0:v:0",
        "-map", "1:a:0",
        "-c", "copy",
        "-strict", "-2",
        "-movflags", "+faststart",
        "-f", "mp4",
        outputPath,
    )

    fun buildDashAacFallbackArgs(
        videoPath: String,
        audioPath: String,
        outputPath: String,
    ): List<String> = listOf(
        "-y",
        "-nostdin",
        "-i", videoPath,
        "-i", audioPath,
        "-map", "0:v:0",
        "-map", "1:a:0",
        "-c:v", "copy",
        "-c:a", "aac",
        "-b:a", "192k",
        "-movflags", "+faststart",
        "-f", "mp4",
        outputPath,
    )

    fun muxToMp4(
        ffmpegBin: String,
        videoFile: File,
        audioFile: File,
        outputTmpFile: File,
        onProcessStarted: (Process) -> Unit,
        onProcessEnded: (Process) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        fun throwIfCancelled() {
            if (isCancelled() || Thread.currentThread().isInterrupted) throw CancellationException()
        }

        fun runFfmpegOnce(args: List<String>): IOException? {
            throwIfCancelled()
            val proc = ProcessBuilder(listOf(ffmpegBin) + args).redirectErrorStream(true).start()

            try {
                onProcessStarted(proc)
                throwIfCancelled()

                val diagnostics = object {
                    @Volatile var lastDiag = ""
                }
                val drainThread = thread(isDaemon = true, name = "sniffer-dash-mux-drain") {
                    try {
                        proc.inputStream.bufferedReader().useLines { lines ->
                            lines.filter { it.isNotBlank() }.forEach { diagnostics.lastDiag = it }
                        }
                    } catch (_: IOException) {
                        // Forcible termination can close the stream.
                    }
                }

                val exitCode = try {
                    proc.waitFor().also { drainThread.join(500L) }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw CancellationException()
                }

                throwIfCancelled()
                if (exitCode != 0 || !outputTmpFile.exists() || outputTmpFile.length() <= 0L) {
                    return IOException(diagnostics.lastDiag.ifBlank { "FFmpeg 合并音视频失败（退出码 $exitCode）" })
                }
                return null
            } finally {
                if (proc.isAlive) {
                    runCatching { proc.destroyForcibly() }
                    var interrupted = Thread.interrupted()
                    val deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(2L)
                    try {
                        proc.waitFor(2, TimeUnit.SECONDS)
                    } catch (_: InterruptedException) {
                        interrupted = true
                        while (proc.isAlive) {
                            val remainingNanos = deadlineNanos - System.nanoTime()
                            if (remainingNanos <= 0L) break
                            try {
                                proc.waitFor(remainingNanos, TimeUnit.NANOSECONDS)
                                break
                            } catch (_: InterruptedException) {
                                // Keep waiting within the original timeout.
                            }
                        }
                    } finally {
                        if (interrupted) Thread.currentThread().interrupt()
                    }
                }
                onProcessEnded(proc)
            }
        }

        val videoPath = videoFile.absolutePath
        val audioPath = audioFile.absolutePath
        val outputPath = outputTmpFile.absolutePath
        val copyFailure = runFfmpegOnce(buildDashMuxArgs(videoPath, audioPath, outputPath)) ?: return

        throwIfCancelled()
        if (!outputTmpFile.delete() && outputTmpFile.exists()) {
            throw IOException("无法删除 FFmpeg 合流失败留下的临时文件", copyFailure)
        }

        val fallbackFailure = runFfmpegOnce(buildDashAacFallbackArgs(videoPath, audioPath, outputPath))
        if (fallbackFailure != null) {
            fallbackFailure.addSuppressed(copyFailure)
            throw fallbackFailure
        }
    }

    suspend fun executeDashMuxDownload(
        task: SnifferDownloadTask,
        ffmpegBin: String,
        openVideoStream: suspend () -> Response,
        openAudioStream: suspend () -> Response,
        onProgress: (downloadedBytes: Long, totalBytes: Long, speedBytesPerSec: Long) -> Unit,
        onProcessStarted: (Process) -> Unit,
        onProcessEnded: (Process) -> Unit,
        isCancelled: () -> Boolean,
    ): File = withContext(Dispatchers.IO) {
        task.outputDir.mkdirs()
        val (baseName, _) = SnifferDownloadManager.splitBaseAndDotExt(task.targetFileName, "mp4")
        val progressLock = Any()
        var lastProgressNanos = System.nanoTime()
        var lastProgressBytes = 0L
        val videoDownloadedRef = AtomicLong(0L)
        val audioDownloadedRef = AtomicLong(0L)
        val videoTotalRef = AtomicLong(-1L)
        val audioTotalRef = AtomicLong(-1L)

        fun reportCombinedProgress() {
            val now = System.nanoTime()
            val downloaded = videoDownloadedRef.get() + audioDownloadedRef.get()
            val vTotal = videoTotalRef.get()
            val aTotal = audioTotalRef.get()
            val combinedTotal = when {
                vTotal > 0L && aTotal > 0L -> vTotal + aTotal
                vTotal > 0L -> maxOf(vTotal, task.totalBytes)
                aTotal > 0L -> maxOf(aTotal, task.totalBytes)
                else -> task.totalBytes
            }
            var shouldEmit = false
            var speed = 0L
            synchronized(progressLock) {
                val elapsedNanos = now - lastProgressNanos
                if (elapsedNanos >= 300_000_000L) {
                    speed = ((downloaded - lastProgressBytes).coerceAtLeast(0L) * 1_000_000_000.0 / elapsedNanos).toLong()
                    lastProgressNanos = now
                    lastProgressBytes = downloaded
                    shouldEmit = true
                }
            }
            if (shouldEmit) {
                onProgress(downloaded, combinedTotal, speed)
            }
        }

        suspend fun downloadTrack(
            open: suspend () -> Response,
            dest: File,
            downloadedRef: AtomicLong,
            totalRef: AtomicLong,
        ): Long {
            if (!isActive || isCancelled()) throw CancellationException()

            return open().use { resp ->
                val closeOnCancel = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                    if (cause != null) runCatching { resp.close() }
                }
                try {
                    if (!resp.isSuccessful) throw IOException("服务器返回 HTTP ${resp.code}")
                    val body = resp.body ?: throw IOException("响应体为空")
                    val trackLen = resp.header("Content-Length")?.toLongOrNull()
                        ?: body.contentLength().takeIf { it > 0L }
                        ?: -1L
                    if (trackLen > 0L) totalRef.set(trackLen)

                    val buffer = ByteArray(32 * 1024)
                    var bytesRead = 0L
                    body.byteStream().use { input ->
                        FileOutputStream(dest).use { output ->
                            while (true) {
                                if (!isActive || isCancelled()) throw CancellationException()
                                val count = input.read(buffer)
                                if (count < 0) break

                                output.write(buffer, 0, count)
                                bytesRead += count
                                downloadedRef.set(bytesRead)
                                reportCombinedProgress()
                            }
                        }
                    }

                    if (bytesRead == 0L) throw IOException("下载轨道为空（0 字节）")
                    if (totalRef.get() <= 0L) totalRef.set(bytesRead)
                    bytesRead
                } finally {
                    closeOnCancel?.dispose()
                }
            }
        }

        val tempFiles = ArrayList<File>(3)
        try {
            val videoTmp = File.createTempFile(".sniffer_dash_v_", ".m4s.tmp", task.outputDir)
                .also { tempFiles.add(it) }
            val audioTmp = File.createTempFile(".sniffer_dash_a_", ".m4a.tmp", task.outputDir)
                .also { tempFiles.add(it) }
            val muxTmp = File.createTempFile(".sniffer_dash_mux_", ".mp4.tmp", task.outputDir)
                .also { tempFiles.add(it) }

            val (videoDownloaded, audioDownloaded) = coroutineScope {
                val videoJob = async { downloadTrack(openVideoStream, videoTmp, videoDownloadedRef, videoTotalRef) }
                val audioJob = async { downloadTrack(openAudioStream, audioTmp, audioDownloadedRef, audioTotalRef) }
                videoJob.await() to audioJob.await()
            }
            val combinedDownloaded = videoDownloaded + audioDownloaded

            if (!isActive || isCancelled()) throw CancellationException()
            onProgress(combinedDownloaded, combinedDownloaded + 1L, 0L)

            val activeProc = AtomicReference<Process?>(null)
            val completionHook = coroutineContext[Job]?.invokeOnCompletion { cause ->
                if (cause != null) activeProc.get()?.takeIf { it.isAlive }?.destroyForcibly()
            }
            try {
                // Interrupt the blocking FFmpeg wait without waiting for job completion.
                kotlinx.coroutines.runInterruptible {
                    muxToMp4(
                        ffmpegBin,
                        videoTmp,
                        audioTmp,
                        muxTmp,
                        onProcessStarted = {
                            activeProc.set(it)
                            onProcessStarted(it)
                        },
                        onProcessEnded = {
                            activeProc.set(null)
                            onProcessEnded(it)
                        },
                        isCancelled = { !isActive || isCancelled() },
                    )
                }
            } finally {
                completionHook?.dispose()
            }

            if (!isActive || isCancelled()) throw CancellationException()
            val finalFile = AtomicFiles.moveUnique(muxTmp, task.outputDir, baseName, ".mp4")
                ?: throw IOException("无法原子保存合流后的 MP4 文件")
            finalFile
        } finally {
            for (tempFile in tempFiles) {
                if (tempFile.exists()) tempFile.delete()
            }
        }
    }
}