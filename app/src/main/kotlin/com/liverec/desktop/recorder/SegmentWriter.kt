package com.liverec.desktop.recorder

import com.liverec.desktop.core.AppLog
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * 一个正在写的分段文件。
 *
 * 抗损坏核心：
 * - 全程写 `xxx.flv.part`，正常收尾才 rename 成 `xxx.flv`。
 * - 进程被杀留下的 `.part`，启动时自动修复抢救。
 * - 每隔 5 秒执行一次 fd.sync()，将内核缓冲区真正落入存储介质。
 */
class SegmentWriter(
    val partFile: File,
    val finalFile: File,
) {

    private val fileOutput = FileOutputStream(partFile)
    private val out = BufferedOutputStream(fileOutput, BUFFER_BYTES)

    var bytes: Long = 0L
        private set

    var firstTimestamp: Long = -1L
        private set

    var lastTimestamp: Long = 0L
        private set

    private var closed = false
    private var lastSyncAt = System.currentTimeMillis()

    init {
        Flv.writeFileHeader(out)
        bytes += 13 // 9 字节 FLV 头 + 4 字节 PreviousTagSize0
    }

    fun writeTag(tag: FlvTag, timestamp: Long) {
        if (closed) return
        Flv.writeTag(out, tag, timestamp)
        bytes += 11 + tag.data.size + 4
        if (firstTimestamp < 0) firstTimestamp = timestamp
        lastTimestamp = timestamp
    }

    fun durationMillis(): Long =
        if (firstTimestamp < 0) 0L else lastTimestamp - firstTimestamp

    fun syncIfDue(): Boolean {
        if (closed) return false
        val now = System.currentTimeMillis()
        if (now - lastSyncAt < SYNC_INTERVAL_MILLIS) return false
        lastSyncAt = now
        return try {
            out.flush()
            fileOutput.fd.sync()
            true
        } catch (e: IOException) {
            AppLog.w(TAG, "sync 失败：${e.message}", e)
            false
        }
    }

    fun finish(): File? {
        if (closed) return null
        closed = true
        return try {
            out.flush()
            fileOutput.fd.sync()
            fileOutput.close()
            if (partFile.renameTo(finalFile)) {
                finalFile
            } else {
                AppLog.e(TAG, "分段改名失败：${partFile.name} → ${finalFile.name}")
                null
            }
        } catch (e: IOException) {
            AppLog.e(TAG, "分段收尾失败：${e.message}", e)
            runCatching { fileOutput.close() }
            null
        }
    }

    fun abandon() {
        if (closed) return
        closed = true
        runCatching {
            out.flush()
            fileOutput.fd.sync()
        }
        runCatching { fileOutput.close() }
    }

    private companion object {
        const val TAG = "SegmentWriter"
        const val BUFFER_BYTES = 256 * 1024
        const val SYNC_INTERVAL_MILLIS = 5_000L
    }
}
