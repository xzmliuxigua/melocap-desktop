package com.liverec.desktop.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 录制内核的可观测性。
 *
 * 内存保存最近 MAX_LINES 行供 UI 直接订阅，同时输出到控制台及本地日志文件。
 */
object AppLog {

    private const val MAX_LINES = 600
    private const val MAX_STACK_LINES = 80

    private fun stamp(): String = formatStamp(System.currentTimeMillis())

    /**
     * 日志行的时间戳，**带日期**。
     *
     * 只写 `HH:mm:ss.SSS` 的话，跨午夜后日志里会出现 `23:59:11` 后面
     * 跟着 `13:28:54` —— 看起来就是时间倒退。排查时会把两天的事件当成同一天的乱序，
     * 而“日志乱序”这个结论会把人往错的方向带。
     *
     * 日期在前的好处：字典序就是时间序，`sort` / `grep` 都能直接用。
     */
    internal fun formatStamp(millis: Long, zone: TimeZone = TimeZone.getDefault()): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
            .apply { timeZone = zone }
            .format(Date(millis))

    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    @Volatile
    private var logFile: File? = null

    /** 单个日志文件的上限。超了就在启动时轮转成 `.1`，别让它无限长下去。 */
    private const val MAX_FILE_BYTES = 2L * 1024L * 1024L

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
        if (file != null) {
            runCatching {
                file.parentFile?.mkdirs()
                if (file.isFile && file.length() > MAX_FILE_BYTES) {
                    val rotated = File(file.parentFile, file.name + ".1")
                    rotated.delete()
                    file.renameTo(rotated)
                }
            }
        }
        logFile = file
    }

    fun readFile(): String = runCatching { logFile?.readText().orEmpty() }.getOrDefault("")

    fun clear() {
        _lines.update { emptyList() }
        runCatching { logFile?.writeText("") }
    }

    fun crash(tag: String, message: String, t: Throwable) {
        System.err.println("[$tag] $message: ${t.message}")
        t.printStackTrace()
        write("${stamp()} E/$tag $message | ${t.javaClass.name}: ${t.message}")
        t.stackTraceToString().lineSequence()
            .take(MAX_STACK_LINES)
            .forEach { write("    $it") }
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
            }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun append(level: String, tag: String, message: String, t: Throwable?) {
        val text = "${stamp()} $level/$tag $message${t?.let { " | ${it.javaClass.simpleName}: ${it.message}" } ?: ""}"
        if (level == "E") {
            System.err.println(text)
            t?.printStackTrace()
        } else {
            println(text)
        }
        write(text)
    }

    private fun write(line: String) {
        _lines.update { current ->
            if (current.size >= MAX_LINES) (current.drop(current.size - MAX_LINES + 1) + line) else current + line
        }
        logFile?.let { file ->
            runCatching {
                file.parentFile?.mkdirs()
                file.appendText("$line\n")
            }
        }
    }
}
