package com.liverec.desktop.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 录制内核的可观测性。
 *
 * 内存保存最近 MAX_LINES 行供 UI 直接订阅，同时输出到控制台及本地日志文件。
 */
object AppLog {

    private const val MAX_LINES = 600
    private const val MAX_STACK_LINES = 80

    private fun stamp(): String = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())

    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    @Volatile
    private var logFile: File? = null

    fun i(tag: String, message: String) = append("I", tag, message, null)
    fun w(tag: String, message: String, t: Throwable? = null) = append("W", tag, message, t)
    fun e(tag: String, message: String, t: Throwable? = null) = append("E", tag, message, t)

    @Synchronized
    fun attachFile(file: File?) {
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
