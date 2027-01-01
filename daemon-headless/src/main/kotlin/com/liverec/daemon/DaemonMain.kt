package com.liverec.daemon

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.SleepGuard
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.OutputStream
import java.io.PrintStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 西瓜录制无界面轻后台进程入口（纯 Kotlin/JVM + 极简 jlink JRE）。
 *
 * 避坑要点：
 * 1. 启动即挂接文件日志 `~/.liverec/daemon.log` 并关闭控制台输出、重定向 `System.out`/`System.err` 到吞错流，
 *    彻底杜绝父界面退出关闭管道后 Windows 抛 BrokenPipe 崩溃；
 * 2. 令牌优先从环境变量 `MELOCAP_DAEMON_TOKEN` 读取（不进命令行参数），否则随机生成 256-bit hex；
 * 3. 随机绑定 `127.0.0.1:0` 后再原子写入 `~/.liverec/daemon.json`；
 * 4. 收到 `/v1/shutdown` 或进程终止信号时，优雅停盯开播、封口全部录像并导出综合 `.ass`/`.xml` 后退出。
 */
fun main(args: Array<String>) {
    var stateFile = DaemonStateFile.defaultFile()
    var logFile = File(System.getProperty("user.home"), ".liverec/daemon.log")
    var recordingRoot: File? = null
    var ffmpegPath = ""
    var disableTray = false

    var i = 0
    while (i < args.size) {
        when (args[i]) {
            "--state-file" -> if (i + 1 < args.size) { stateFile = File(args[++i]) }
            "--log-file" -> if (i + 1 < args.size) { logFile = File(args[++i]) }
            "--recording-root" -> if (i + 1 < args.size) { recordingRoot = File(args[++i]) }
            "--ffmpeg-path" -> if (i + 1 < args.size) { ffmpegPath = args[++i] }
            "--no-tray" -> disableTray = true
        }
        i++
    }

    // 第一时间关闭控制台输出并挂接文件日志，防 Windows 父管道断开引发 BrokenPipe
    AppLog.setConsoleOutputEnabled(false)
    AppLog.attachFile(logFile)
    AppLog.installCrashHandler()
    redirectStdStreamsToNull()

    SleepGuard.registerBackend(DaemonSleepGuardBackend)
    if (recordingRoot != null) {
        RecordingStorage.setRootDirectory(recordingRoot)
    }

    val envToken = System.getenv("MELOCAP_DAEMON_TOKEN")?.trim()
    val token = if (!envToken.isNullOrEmpty() && envToken.length >= 16) envToken else DaemonStateFile.generateToken()
    val uiLaunchSpec = DaemonUiLaunchSpec.fromJsonText(System.getenv(DaemonUiLaunchSpec.ENV_KEY))
    val startedAt = System.currentTimeMillis()
    val shutdownLatch = CountDownLatch(1)
    val shutdownOnce = AtomicBoolean(false)
    val requestShutdown = {
        if (shutdownOnce.compareAndSet(false, true)) {
            shutdownLatch.countDown()
        }
    }
    val serverRef = AtomicReference<DaemonHttpServer?>()
    val trayRef = AtomicReference<DaemonTrayController>(NoopDaemonTrayController)

    val sessionManager = DaemonSessionManager(
        defaultRecordingRoot = recordingRoot,
        recordingRootLocked = (recordingRoot != null),
        defaultFfmpegPath = ffmpegPath,
        eventSink = { event ->
            serverRef.get()?.broadcastEvent(event)
            val eventType = event.optString("event", "")
            if (eventType != "session_stats" && eventType != "danmaku_sample") {
                trayRef.get().refreshStatus()
            }
        },
        hasClients = { serverRef.get()?.hasWsClients() == true },
    )
    val monitorStoreFile = File(stateFile.parentFile ?: File("."), "daemon-monitor-state.json")
    val monitorService = DaemonMonitorService(
        sessionManager = sessionManager,
        onStatusChanged = { status ->
            serverRef.get()?.broadcastEvent(
                org.json.JSONObject().put("event", "monitor_status").put("data", status),
            )
            trayRef.get().refreshStatus()
        },
        storeFile = monitorStoreFile,
    )

    val trayController: DaemonTrayController = if (!disableTray && DaemonWin32Tray.isWindows()) {
        DaemonWin32Tray(
            snapshotProvider = {
                DaemonTraySnapshot(
                    activeRecordings = sessionManager.activeCount(),
                    monitorRunning = monitorService.isRunning(),
                    monitoredRooms = monitorService.monitoredRoomCount(),
                )
            },
            recordingRootProvider = { sessionManager.defaultRecordingRoot ?: RecordingStorage.root() },
            uiLaunchSpec = uiLaunchSpec,
            onCheckNow = { monitorService.checkNow(null) },
            onShutdownRequested = requestShutdown,
            iconCacheFile = File(stateFile.parentFile ?: File("."), "daemon-tray.ico"),
        )
    } else {
        NoopDaemonTrayController
    }
    trayRef.set(trayController)

    val server = DaemonHttpServer(
        token = token,
        sessionManager = sessionManager,
        monitorService = monitorService,
        onShutdownRequested = requestShutdown,
        startedAtMillis = startedAt,
        trayController = trayController,
    )
    serverRef.set(server)
    server.start()

    val pid = ProcessHandle.current().pid()
    val state = DaemonState(
        host = "127.0.0.1",
        port = server.port,
        pid = pid,
        token = token,
        startedAtMillis = startedAt,
    )
    DaemonStateFile.writeAtomic(stateFile, state)
    AppLog.i("DaemonMain", "轻后台已就绪：127.0.0.1:${server.port} (PID=$pid, state=${stateFile.name})")

    val cleanupDone = CountDownLatch(1)
    Runtime.getRuntime().addShutdownHook(
        Thread({
            requestShutdown()
            // 等待 main 线程完成段尾封口、.ass 导出与 daemon.json 清理后再退出 JVM
            runCatching { cleanupDone.await(10L, java.util.concurrent.TimeUnit.SECONDS) }
        }, "melocap-daemon-exit-hook"),
    )

    try {
        shutdownLatch.await()
    } catch (_: InterruptedException) {
        // 正常退出
    }

    try {
        AppLog.i("DaemonMain", "正在优雅关闭轻后台……")
        runCatching { trayController.close() }
        runCatching { monitorService.shutdown() }
        runCatching {
            runBlocking { sessionManager.shutdownAllAndJoin(8_000L) }
        }
        runCatching { server.close() }
        DaemonStateFile.removeIfOwned(stateFile, pid, token)
        AppLog.i("DaemonMain", "轻后台已安全退出")
        AppLog.flush(1_500L)
    } finally {
        cleanupDone.countDown()
    }
}

private fun redirectStdStreamsToNull() {
    val sink = object : OutputStream() {
        override fun write(b: Int) = Unit
        override fun write(b: ByteArray, off: Int, len: Int) = Unit
        override fun flush() = Unit
        override fun close() = Unit
    }
    val nullPrint = PrintStream(sink, false, Charsets.UTF_8)
    runCatching { System.setOut(nullPrint) }
    runCatching { System.setErr(nullPrint) }
}
