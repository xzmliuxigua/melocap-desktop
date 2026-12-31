package com.liverec.desktop.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 录制内核的可观测性。
 *
 * 内存保存最近 MAX_LINES 行供 UI 直接订阅，同时输出到控制台并经单写者后台线程批量落盘。
 */
object AppLog {

    private const val MAX_LINES = 600
    private const val MAX_STACK_LINES = 80

    /** 单个日志文件的上限。超了就在启动时轮转成 `.1`，别让它无限长下去。 */
    private const val MAX_FILE_BYTES = 2L * 1024L * 1024L

    private const val WRITER_BUFFER_CHARS = 16 * 1024
    private const val MAX_QUEUE_LINES = 4096
    private const val MAX_URGENT_QUEUE_LINES = MAX_QUEUE_LINES + 256
    private const val DISK_FLUSH_INTERVAL_MILLIS = 500L
    private const val DISK_FLUSH_INTERVAL_NANOS = DISK_FLUSH_INTERVAL_MILLIS * 1_000_000L
    private const val LINES_PUBLISH_INTERVAL_MILLIS = 120L
    private const val LINES_PUBLISH_INTERVAL_NANOS = LINES_PUBLISH_INTERVAL_MILLIS * 1_000_000L

    private val STAMP_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    private fun stamp(): String =
        Instant.ofEpochMilli(System.currentTimeMillis()).atZone(ZoneId.systemDefault()).format(STAMP_FORMATTER)

    /**
     * 日志行的时间戳，**带日期**。
     *
     * 只写 `HH:mm:ss.SSS` 的话，跨午夜后日志里会出现 `23:59:11` 后面
     * 跟着 `13:28:54` —— 看起来就是时间倒退。排查时会把两天的事件当成同一天的乱序，
     * 而“日志乱序”这个结论会把人往错的方向带。
     *
     * 日期在前的好处：字典序就是时间序，`sort` / `grep` 都能直接用。
     */
    fun formatStamp(millis: Long, zone: TimeZone = TimeZone.getDefault()): String =
        Instant.ofEpochMilli(millis).atZone(zone.toZoneId()).format(STAMP_FORMATTER)

    private val linesLock = Any()
    private val lineBuffer = ArrayDeque<String>(MAX_LINES)
    private var linesDirty = false
    private var lastLinesPublishNanos = 0L

    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    @Volatile
    private var logFile: File? = null

    @Volatile
    private var consoleOutputEnabled: Boolean = true

    /**
     * 开关控制台 stdout/stderr 输出。无界面后台进程退出父进程管道后应调用 `setConsoleOutputEnabled(false)`，
     * 同时底层写入也会自动吞掉 BrokenPipe 等管道异常。
     */
    fun setConsoleOutputEnabled(enabled: Boolean) {
        consoleOutputEnabled = enabled
    }

    private fun safeConsolePrintln(text: String, isError: Boolean, t: Throwable? = null) {
        if (!consoleOutputEnabled) return
        try {
            val stream = if (isError) System.err else System.out
            stream.println(text)
            if (isError && t != null) {
                t.printStackTrace(stream)
            }
            if (stream.checkError()) {
                consoleOutputEnabled = false
            }
        } catch (_: Throwable) {
            consoleOutputEnabled = false
        }
    }

    private sealed interface WriterOp {
        data class Line(val text: String, val flushImmediately: Boolean) : WriterOp
        data class Attach(val file: File?, val done: CountDownLatch) : WriterOp
        data object Clear : WriterOp
        data class Flush(val done: CountDownLatch, val closeWriter: Boolean = false) : WriterOp
    }

    private val writerLock = Object()
    private val fallbackIoLock = Any()
    private val ops = ArrayDeque<WriterOp>()
    private var attachedFile: File? = null
    private var queuedLineCount = 0
    private var droppedDiskLines = 0L
    private var workerThread: Thread? = null
    private var shutdownHookInstalled = false

    @Volatile
    private var shuttingDown = false

    fun i(tag: String, message: String) = append("I", tag, message, null)
    fun w(tag: String, message: String, t: Throwable? = null) = append("W", tag, message, t)
    fun e(tag: String, message: String, t: Throwable? = null) = append("E", tag, message, t)

    /**
     * 让日志开始落盘。传 `null` 是关掉。
     *
     * 超过 [MAX_FILE_BYTES] 时把现有文件改名成 `.1`（覆盖旧的 `.1`），从头再写。
     * 轮转只在 attach 时做一次 —— 写入侧每行都 stat 的话，高频日志会把 IO 拖垮。
     */
    @Synchronized
    fun attachFile(file: File?) {
        val latch = CountDownLatch(1)
        synchronized(writerLock) {
            attachedFile = file
            logFile = file
            ops.addLast(WriterOp.Attach(file, latch))
            ensureWorkerStartedLocked()
            writerLock.notifyAll()
        }
        runCatching { latch.await(2L, TimeUnit.SECONDS) }
    }

    /** 主动等待后台队列刷盘并同步最新内存快照（适用于导出日志、退出收尾与单测校验）。 */
    fun flush(timeoutMillis: Long = 2_000L): Boolean {
        flushDirtyLinesIfDue(force = true)
        val latch = CountDownLatch(1)
        val useSyncFallback: Boolean
        synchronized(writerLock) {
            val worker = workerThread
            val current = Thread.currentThread()
            when {
                worker == null && ops.isEmpty() -> return true
                worker == null || !worker.isAlive || worker === current -> {
                    if (worker != null && !worker.isAlive) workerThread = null
                    useSyncFallback = true
                }
                else -> {
                    ops.addLast(WriterOp.Flush(latch))
                    writerLock.notifyAll()
                    useSyncFallback = false
                }
            }
        }
        if (useSyncFallback) {
            return drainPendingSynchronously()
        }
        return runCatching { latch.await(timeoutMillis.coerceAtLeast(1L), TimeUnit.MILLISECONDS) }
            .getOrDefault(false)
    }

    fun readFile(): String {
        val file = logFile ?: return ""
        flush(1_000L)
        return runCatching { file.readText() }.getOrDefault("")
    }

    fun clear() {
        synchronized(linesLock) {
            lineBuffer.clear()
            linesDirty = false
            lastLinesPublishNanos = 0L
            _lines.value = emptyList()
        }
        synchronized(writerLock) {
            if (attachedFile == null && ops.isEmpty()) return
            ops.addLast(WriterOp.Clear)
            ensureWorkerStartedLocked()
            writerLock.notifyAll()
        }
    }

    fun crash(tag: String, message: String, t: Throwable) {
        safeConsolePrintln("[$tag] $message: ${t.message}", isError = true, t = t)
        write("${stamp()} E/$tag $message | ${t.javaClass.name}: ${t.message}", flushImmediately = true)
        t.stackTraceToString().lineSequence()
            .take(MAX_STACK_LINES)
            .forEach { write("    $it", flushImmediately = true) }
        flush(1_000L)
    }

    @Synchronized
    fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is CrashForwarder) return
        Thread.setDefaultUncaughtExceptionHandler(CrashForwarder(previous))
    }

    private class CrashForwarder(
        private val previous: Thread.UncaughtExceptionHandler?,
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, error: Throwable) {
            runCatching {
                crash("CRASH", "线程「${thread.name}」未捕获异常", error)
                i("CRASH", "崩溃记录结束")
                flush(1_000L)
            }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun append(level: String, tag: String, message: String, t: Throwable?) {
        val text = "${stamp()} $level/$tag $message${t?.let { " | ${it.javaClass.simpleName}: ${it.message}" } ?: ""}"
        safeConsolePrintln(text, isError = (level == "E"), t = t)
        write(text, flushImmediately = (level == "E" || level == "W"))
    }

    private fun write(line: String, flushImmediately: Boolean) {
        var needWakeForLines = false
        synchronized(linesLock) {
            if (lineBuffer.size >= MAX_LINES) lineBuffer.removeFirst()
            lineBuffer.addLast(line)
            val nowNanos = System.nanoTime()
            if (lastLinesPublishNanos == 0L ||
                _lines.value.isEmpty() ||
                nowNanos - lastLinesPublishNanos >= LINES_PUBLISH_INTERVAL_NANOS
            ) {
                _lines.value = lineBuffer.toList()
                linesDirty = false
                lastLinesPublishNanos = nowNanos
            } else {
                linesDirty = true
                needWakeForLines = true
            }
        }
        val effectiveUrgent = flushImmediately || shuttingDown
        synchronized(writerLock) {
            val hasFile = attachedFile != null
            if (hasFile) {
                val limit = if (effectiveUrgent) MAX_URGENT_QUEUE_LINES else MAX_QUEUE_LINES
                if (queuedLineCount >= limit) {
                    droppedDiskLines++
                } else {
                    ops.addLast(WriterOp.Line(line, effectiveUrgent))
                    queuedLineCount++
                }
            }
            if (hasFile || needWakeForLines) {
                ensureWorkerStartedLocked()
                writerLock.notifyAll()
            }
        }
    }

    private fun ensureWorkerStartedLocked() {
        val existing = workerThread
        if (existing != null && existing.isAlive) return
        val thread = Thread(::runWriterLoop, "LiveRec-AppLog-Writer").apply {
            isDaemon = true
            start()
        }
        workerThread = thread
        if (!shutdownHookInstalled) {
            shutdownHookInstalled = true
            runCatching {
                Runtime.getRuntime().addShutdownHook(
                    Thread({ shutdownFlush() }, "LiveRec-AppLog-Shutdown"),
                )
            }
        }
    }

    private fun shutdownFlush() {
        // 退出阶段强制后续尾部日志立即刷盘，且不提前关闭后台通道以免与 finishBackendShutdown 竞态丢日志。
        shuttingDown = true
        flush(1_000L)
    }

    /** 写者线程不可用或自调用时（如写者线程自身崩溃进 CrashForwarder）的兜底同步刷盘，避免死等并保住崩溃日志。 */
    private fun drainPendingSynchronously(): Boolean = synchronized(fallbackIoLock) {
        val pending = ArrayList<WriterOp>()
        var targetFile: File?
        var dropped = 0L
        synchronized(writerLock) {
            targetFile = attachedFile
            while (ops.isNotEmpty()) {
                val op = ops.removeFirst()
                if (op is WriterOp.Line) queuedLineCount--
                pending.add(op)
            }
            if (droppedDiskLines > 0L) {
                dropped = droppedDiskLines
                droppedDiskLines = 0L
            }
        }
        var currentFile = targetFile
        val bufferedLines = StringBuilder()
        if (dropped > 0L) {
            bufferedLines.append("${stamp()} W/AppLog 磁盘日志队列满，已丢弃 $dropped 条日志\n")
        }
        fun flushBuffered() {
            if (bufferedLines.isEmpty()) return
            val file = currentFile ?: run { bufferedLines.setLength(0); return }
            runCatching {
                file.parentFile?.mkdirs()
                FileOutputStream(file, true).use { fos ->
                    fos.write(bufferedLines.toString().toByteArray(Charsets.UTF_8))
                    fos.flush()
                }
            }
            bufferedLines.setLength(0)
        }
        for (op in pending) {
            when (op) {
                is WriterOp.Line -> bufferedLines.append(op.text).append('\n')
                is WriterOp.Attach -> {
                    try {
                        flushBuffered()
                        currentFile = op.file
                        if (op.file != null) {
                            runCatching {
                                op.file.parentFile?.mkdirs()
                                if (op.file.isFile && op.file.length() > MAX_FILE_BYTES) {
                                    val rotated = File(op.file.parentFile, op.file.name + ".1")
                                    rotated.delete()
                                    op.file.renameTo(rotated)
                                }
                            }
                        }
                    } finally {
                        op.done.countDown()
                    }
                }
                WriterOp.Clear -> {
                    bufferedLines.setLength(0)
                    currentFile?.let { file ->
                        runCatching {
                            file.parentFile?.mkdirs()
                            FileOutputStream(file, false).close()
                        }
                    }
                }
                is WriterOp.Flush -> {
                    try {
                        flushBuffered()
                    } finally {
                        op.done.countDown()
                    }
                }
            }
        }
        flushBuffered()
        true
    }

    private fun nextLinesWaitMillis(): Long = synchronized(linesLock) {
        if (!linesDirty) return@synchronized Long.MAX_VALUE
        val elapsed = System.nanoTime() - lastLinesPublishNanos
        if (elapsed >= LINES_PUBLISH_INTERVAL_NANOS) 0L
        else ((LINES_PUBLISH_INTERVAL_NANOS - elapsed) / 1_000_000L).coerceAtLeast(1L)
    }

    private fun flushDirtyLinesIfDue(force: Boolean) {
        synchronized(linesLock) {
            if (!linesDirty) return
            val nowNanos = System.nanoTime()
            if (force || nowNanos - lastLinesPublishNanos >= LINES_PUBLISH_INTERVAL_NANOS) {
                _lines.value = lineBuffer.toList()
                linesDirty = false
                lastLinesPublishNanos = nowNanos
            }
        }
    }

    private fun runWriterLoop() {
        // 写者线程异常退出后重建时，从当前挂载文件续写（原 Attach 操作已被旧线程消费）
        var workerFile: File? = synchronized(writerLock) { attachedFile }
        var writer: BufferedWriter? = null
        var hasUnflushedData = false
        var lastDiskFlushNanos = System.nanoTime()
        val batch = ArrayList<WriterOp>(64)

        fun closeWriter() {
            val current = writer ?: return
            writer = null
            runCatching { current.flush() }
            runCatching { current.close() }
            hasUnflushedData = false
        }

        fun ensureWriter(): BufferedWriter? {
            writer?.let { return it }
            val file = workerFile ?: return null
            return runCatching {
                file.parentFile?.mkdirs()
                BufferedWriter(
                    OutputStreamWriter(FileOutputStream(file, true), Charsets.UTF_8),
                    WRITER_BUFFER_CHARS,
                ).also { writer = it }
            }.getOrNull()
        }

        fun flushWriterNow() {
            val current = writer
            if (current != null && hasUnflushedData) {
                runCatching { current.flush() }
                    .onFailure { closeWriter() }
            }
            hasUnflushedData = false
            lastDiskFlushNanos = System.nanoTime()
        }

        try {
            while (true) {
                batch.clear()
                var droppedCount = 0L

                synchronized(writerLock) {
                    while (ops.isEmpty()) {
                        val linesWaitMs = nextLinesWaitMillis()
                        val diskWaitMs = if (hasUnflushedData) {
                            val elapsed = System.nanoTime() - lastDiskFlushNanos
                            if (elapsed >= DISK_FLUSH_INTERVAL_NANOS) 0L
                            else ((DISK_FLUSH_INTERVAL_NANOS - elapsed) / 1_000_000L).coerceAtLeast(1L)
                        } else {
                            Long.MAX_VALUE
                        }
                        val waitMs = minOf(linesWaitMs, diskWaitMs)
                        if (waitMs == 0L) break
                        try {
                            if (waitMs == Long.MAX_VALUE) {
                                writerLock.wait()
                            } else {
                                writerLock.wait(waitMs)
                            }
                        } catch (_: InterruptedException) {
                            return
                        }
                    }
                    while (ops.isNotEmpty() && batch.size < 256) {
                        val op = ops.removeFirst()
                        if (op is WriterOp.Line) queuedLineCount--
                        batch.add(op)
                    }
                    if (droppedDiskLines > 0L) {
                        droppedCount = droppedDiskLines
                        droppedDiskLines = 0L
                    }
                }

                var urgentFlush = false
                if (droppedCount > 0L) {
                    ensureWriter()?.let { out ->
                        runCatching {
                            out.write("${stamp()} W/AppLog 磁盘日志队列满，已丢弃 $droppedCount 条日志\n")
                            hasUnflushedData = true
                            urgentFlush = true
                        }.onFailure { closeWriter() }
                    }
                }

                for (op in batch) {
                    when (op) {
                        is WriterOp.Line -> {
                            ensureWriter()?.let { out ->
                                runCatching {
                                    out.write(op.text)
                                    out.write("\n")
                                    hasUnflushedData = true
                                    if (op.flushImmediately || shuttingDown) urgentFlush = true
                                }.onFailure { closeWriter() }
                            }
                        }
                        is WriterOp.Attach -> {
                            try {
                                closeWriter()
                                workerFile = op.file
                                if (op.file != null) {
                                    runCatching {
                                        op.file.parentFile?.mkdirs()
                                        if (op.file.isFile && op.file.length() > MAX_FILE_BYTES) {
                                            val rotated = File(op.file.parentFile, op.file.name + ".1")
                                            rotated.delete()
                                            op.file.renameTo(rotated)
                                        }
                                    }
                                }
                                lastDiskFlushNanos = System.nanoTime()
                            } finally {
                                op.done.countDown()
                            }
                        }
                        WriterOp.Clear -> {
                            closeWriter()
                            workerFile?.let { file ->
                                runCatching {
                                    file.parentFile?.mkdirs()
                                    FileOutputStream(file, false).close()
                                }
                            }
                            lastDiskFlushNanos = System.nanoTime()
                        }
                        is WriterOp.Flush -> {
                            try {
                                flushWriterNow()
                                if (op.closeWriter) closeWriter()
                            } finally {
                                op.done.countDown()
                            }
                        }
                    }
                }

                if (hasUnflushedData && (urgentFlush || shuttingDown || System.nanoTime() - lastDiskFlushNanos >= DISK_FLUSH_INTERVAL_NANOS)) {
                    flushWriterNow()
                }
                flushDirtyLinesIfDue(force = false)
            }
        } finally {
            flushWriterNow()
            closeWriter()
            synchronized(writerLock) {
                if (workerThread === Thread.currentThread()) {
                    workerThread = null
                }
            }
        }
    }
}
