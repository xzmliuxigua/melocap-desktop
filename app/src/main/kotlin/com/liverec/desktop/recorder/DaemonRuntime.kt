package com.liverec.desktop.recorder

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.BundledToolPaths
import com.liverec.desktop.core.Http
import com.liverec.desktop.core.WindowsAutoStart
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.lang.management.ManagementFactory
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class DaemonConnection(
    val host: String,
    val port: Int,
    val token: String,
    val pid: Long,
) {
    val httpBaseUrl: String get() = "http://$host:$port"
    val wsUrl: String get() = "ws://$host:$port/v1/sessions/ws"
}

data class RemoteSessionSummary(
    val sessionId: String,
    val sessionDir: String,
    val relayKey: String,
    val relayUrl: String,
    val relayReady: Boolean,
    val detached: Boolean,
    val danmakuCount: Long,
    val platform: String?,
    val roomId: String?,
    val streamerId: String?,
    val displayName: String?,
    val qualityLabel: String?,
    val roomTitle: String?,
    val anchorName: String?,
    val automatic: Boolean,
    val running: Boolean,
    val startedAtMillis: Long,
    val firstTagAtMillis: Long,
    val outputDurationMillis: Long,
    val bytesTotal: Long,
    val segmentsOpened: Int,
    val segmentsFinished: Int,
    val reconnects: Int,
    val currentSegmentBytes: Long,
    val kbps: Int,
    val lastError: String?,
    val markerPositionMillis: Long,
    val splitPending: Boolean,
    val reconnecting: Boolean,
    val reconnectAttempt: Int,
    val segments: List<SegmentSpan> = emptyList(),
) {
    companion object {
        fun fromJson(obj: JSONObject): RemoteSessionSummary {
            val spans = obj.optJSONArray("segments")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        val s = arr.optJSONObject(i) ?: continue
                        val name = s.optString("name", "").trim()
                        if (name.isEmpty()) continue
                        add(
                            SegmentSpan(
                                name = name,
                                startMillis = s.optLong("startMillis", 0L).coerceAtLeast(0L),
                                durationMillis = s.optLong("durationMillis", 0L).coerceAtLeast(0L),
                            ),
                        )
                    }
                }
            }.orEmpty()
            return RemoteSessionSummary(
                sessionId = obj.optString("sessionId", ""),
                sessionDir = obj.optString("sessionDir", ""),
                relayKey = obj.optString("relayKey", ""),
                relayUrl = obj.optString("relayUrl", ""),
                relayReady = obj.optBoolean("relayReady", false),
                detached = obj.optBoolean("detached", false),
                danmakuCount = obj.optLong("danmakuCount", 0L),
                platform = obj.optString("platform", "").takeIf { it.isNotBlank() },
                roomId = obj.optString("roomId", "").takeIf { it.isNotBlank() },
                streamerId = obj.optString("streamerId", "").takeIf { it.isNotBlank() && it != "null" },
                displayName = obj.optString("displayName", "").takeIf { it.isNotBlank() },
                qualityLabel = obj.optString("qualityLabel", "").takeIf { it.isNotBlank() && it != "null" },
                roomTitle = obj.optString("roomTitle", "").takeIf { it.isNotBlank() && it != "null" },
                anchorName = obj.optString("anchorName", "").takeIf { it.isNotBlank() && it != "null" },
                automatic = obj.optBoolean("automatic", false),
                running = obj.optBoolean("running", false),
                startedAtMillis = obj.optLong("startedAtMillis", 0L),
                firstTagAtMillis = obj.optLong("firstTagAtMillis", 0L),
                outputDurationMillis = obj.optLong("outputDurationMillis", 0L),
                bytesTotal = obj.optLong("bytesTotal", 0L),
                segmentsOpened = obj.optInt("segmentsOpened", 0),
                segmentsFinished = obj.optInt("segmentsFinished", 0),
                reconnects = obj.optInt("reconnects", 0),
                currentSegmentBytes = obj.optLong("currentSegmentBytes", 0L),
                kbps = obj.optInt("kbps", 0),
                lastError = obj.optString("lastError", "").takeIf { it.isNotBlank() && it != "null" },
                markerPositionMillis = obj.optLong("markerPositionMillis", 0L),
                splitPending = obj.optBoolean("splitPending", false),
                reconnecting = obj.optBoolean("reconnecting", false),
                reconnectAttempt = obj.optInt("reconnectAttempt", 0),
                segments = spans,
            )
        }
    }
}

sealed class DaemonProbeResult {
    data class Attached(val connection: DaemonConnection, val sessions: List<RemoteSessionSummary>) : DaemonProbeResult()
    data class QueryFailed(val connection: DaemonConnection, val reason: String) : DaemonProbeResult()
    data object NotRunning : DaemonProbeResult()
}

/**
 * 纯 Kotlin 无界面轻后台进程 (`melocap-daemon.jar` + 极简 `jlink` JRE) 生命周期与控制面客户端。
 */
object DaemonRuntime {
    private const val TAG = "DaemonRuntime"
    const val TOKEN_HEADER = "X-MeloCap-Token"
    const val UI_LAUNCH_ENV_KEY = "MELOCAP_UI_LAUNCH_JSON"
    private const val READY_TIMEOUT_MILLIS = 6_000L
    private const val SHUTDOWN_WAIT_MILLIS = 4_000L
    private const val PROTOCOL_VERSION = 1

    /** 默认轻量 JVM 参数（经 3 路 5 Mbps FLV + 3 路弹幕实测：空载 48.6 MB、3 路峰值 105.3 MB RSS）。 */
    @Volatile
    var jvmArgs: List<String> = listOf(
        "-Dfile.encoding=UTF-8",
        "-Djava.awt.headless=true",
        "-XX:+UseSerialGC",
        "-XX:+TieredCompilation",
        "-XX:TieredStopAtLevel=1",
        "-Xms16m",
        "-Xmx128m",
        "-XX:MaxMetaspaceSize=64m",
        "-XX:MaxDirectMemorySize=32m",
        "-XX:ReservedCodeCacheSize=32m",
    )

    private val lifecycleLock = Any()
    private val detachOnExit = AtomicBoolean(false)
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    @Volatile
    private var activeConnection: DaemonConnection? = null

    @Volatile
    private var ownedSpawnedPid: Long? = null

    @Volatile
    var javaExeOverrideForTest: File? = null

    @Volatile
    var daemonJarOverrideForTest: File? = null

    @Volatile
    var stateFileOverrideForTest: File? = null

    @Volatile
    var logFileOverrideForTest: File? = null

    @Volatile
    var disableDiscoveryForTest: Boolean = false

    @Volatile
    var disableTrayForTest: Boolean = false

    val wsClient: OkHttpClient by lazy {
        Http.client.newBuilder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
            .build()
    }

    private val controlClient: OkHttpClient by lazy {
        Http.client.newBuilder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    fun defaultStateFile(): File =
        stateFileOverrideForTest ?: File(System.getProperty("user.home"), ".liverec/daemon.json")

    fun defaultLogFile(): File =
        logFileOverrideForTest ?: File(System.getProperty("user.home"), ".liverec/daemon.log")

    fun requestDetachOnExit(detach: Boolean) {
        detachOnExit.set(detach)
    }

    fun currentConnection(): DaemonConnection? = activeConnection

    fun hasAvailableRuntime(): Boolean {
        if (disableDiscoveryForTest) return false
        return discoverLaunchPair() != null
    }

    data class LaunchPair(val javaExe: File, val daemonJar: File)

    fun discoverLaunchPair(): LaunchPair? {
        if (disableDiscoveryForTest) return null
        val jarOverride = daemonJarOverrideForTest
        val javaOverride = javaExeOverrideForTest
        if (jarOverride != null && javaOverride != null) {
            return if (jarOverride.isFile && javaOverride.isFile) LaunchPair(javaOverride, jarOverride) else null
        }

        val jarCandidates = buildList {
            jarOverride?.let(::add)
            System.getProperty("melocap.daemonJar")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
            System.getenv("MELOCAP_DAEMON_JAR")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
            for (dir in BundledToolPaths.discoverBundledToolDirs()) {
                add(File(dir, "daemon/melocap-daemon.jar"))
                add(File(dir, "melocap-daemon.jar"))
            }
            val userDir = File(System.getProperty("user.dir", "."))
            add(File(userDir, "daemon-headless/build/dist/melocap-daemon.jar"))
            add(File(userDir, "../daemon-headless/build/dist/melocap-daemon.jar"))
        }
        val jar = jarCandidates.firstOrNull { it.isFile } ?: return null

        val isWin = System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)
        val exeNames = if (isWin) listOf("javaw.exe", "java.exe") else listOf("java")
        val javaCandidates = buildList {
            javaOverride?.let(::add)
            System.getProperty("melocap.daemonJava")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
            System.getenv("MELOCAP_DAEMON_JAVA")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
            for (dir in BundledToolPaths.discoverBundledToolDirs()) {
                for (name in exeNames) {
                    add(File(dir, "daemon/runtime/bin/$name"))
                    add(File(dir, "daemon-runtime/bin/$name"))
                }
            }
            val userDir = File(System.getProperty("user.dir", "."))
            for (name in exeNames) {
                add(File(userDir, "daemon-headless/build/daemon-runtime/bin/$name"))
                add(File(userDir, "../daemon-headless/build/daemon-runtime/bin/$name"))
            }
            System.getProperty("java.home")?.takeIf { it.isNotBlank() }?.let { jh ->
                for (name in exeNames) add(File(jh, "bin/$name"))
            }
        }
        val javaExe = javaCandidates.firstOrNull { it.isFile } ?: return null
        return LaunchPair(javaExe, jar)
    }

    /**
     * 严格探测已有后台实例：清晰区分 `Attached(0路)`、`Attached(N路)`、`QueryFailed` 与 `NotRunning`。
     */
    fun probeExistingDaemon(): DaemonProbeResult {
        val stateFile = defaultStateFile()
        if (!stateFile.isFile) return DaemonProbeResult.NotRunning
        val conn = parseStateFile(stateFile) ?: run {
            runCatching { stateFile.delete() }
            return DaemonProbeResult.NotRunning
        }
        val pidAlive = ProcessHandle.of(conn.pid).map { it.isAlive }.orElse(false)
        if (!pidAlive && !isHealthy(conn)) {
            runCatching { stateFile.delete() }
            return DaemonProbeResult.NotRunning
        }
        if (!isHealthy(conn)) {
            return DaemonProbeResult.QueryFailed(conn, "后台进程存活但 /health 检查未通过")
        }
        val sessions = querySessions(conn)
            ?: return DaemonProbeResult.QueryFailed(conn, "查询 /v1/sessions 失败")
        synchronized(lifecycleLock) {
            activeConnection = conn
        }
        return DaemonProbeResult.Attached(conn, sessions)
    }

    /**
     * 确保轻后台已运行并完成健康检查；失败返回 `null`，由上层无缝回退至进程内 `FlvRecorder`。
     */
    fun ensureStarted(recordingRoot: File? = null, ffmpegPath: String = ""): DaemonConnection? =
        synchronized(lifecycleLock) {
            activeConnection?.takeIf { isHealthy(it) }?.let { return@synchronized it }
            when (val probe = probeExistingDaemon()) {
                is DaemonProbeResult.Attached -> return@synchronized probe.connection
                is DaemonProbeResult.QueryFailed -> {
                    // 安全边界：绝不缓存不健康/可能被 PID 复用的连接，直接回退进程内录制
                    AppLog.w(TAG, "已有轻后台状态异常（${probe.reason}），拒绝缓存以免误杀陌生进程，本次回退进程内录制")
                    return@synchronized null
                }
                DaemonProbeResult.NotRunning -> Unit
            }

            val pair = discoverLaunchPair() ?: run {
                AppLog.w(TAG, "未找到轻后台运行组件，自动回退进程内录制")
                return@synchronized null
            }

            val token = generateToken()
            val stateFile = defaultStateFile()
            val logFile = defaultLogFile()
            stateFile.parentFile?.mkdirs()
            logFile.parentFile?.mkdirs()

            val cmd = buildList {
                add(pair.javaExe.absolutePath)
                addAll(jvmArgs)
                add("-jar")
                add(pair.daemonJar.absolutePath)
                add("--state-file"); add(stateFile.absolutePath)
                add("--log-file"); add(logFile.absolutePath)
                if (recordingRoot != null) {
                    add("--recording-root"); add(recordingRoot.absolutePath)
                }
                if (ffmpegPath.isNotBlank()) {
                    add("--ffmpeg-path"); add(ffmpegPath)
                }
                if (disableTrayForTest) {
                    add("--no-tray")
                }
            }

            val pb = ProcessBuilder(cmd)
                // 彻底断开父子管道，免疫 Windows 父退出后的 BrokenPipe
                .redirectInput(ProcessBuilder.Redirect.from(nullDevice()))
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
            pb.environment()["MELOCAP_DAEMON_TOKEN"] = token
            resolveUiLaunchSpecJson()?.let { specJson ->
                pb.environment()[UI_LAUNCH_ENV_KEY] = specJson
            }

            val proc = try {
                pb.start()
            } catch (e: Exception) {
                AppLog.w(TAG, "拉起轻后台进程失败，回退进程内录制：${e.message}")
                return@synchronized null
            }

            val deadline = System.currentTimeMillis() + READY_TIMEOUT_MILLIS
            while (System.currentTimeMillis() < deadline) {
                if (!proc.isAlive) {
                    AppLog.w(TAG, "轻后台进程提前退出（exit=${proc.exitValue()}），回退进程内录制")
                    return@synchronized null
                }
                val parsed = if (stateFile.isFile) parseStateFile(stateFile) else null
                if (parsed != null && parsed.token == token && isHealthy(parsed)) {
                    activeConnection = parsed
                    ownedSpawnedPid = parsed.pid
                    AppLog.i(TAG, "轻后台已就绪：${parsed.host}:${parsed.port} (PID=${parsed.pid})")
                    return@synchronized parsed
                }
                try {
                    Thread.sleep(50L)
                } catch (_: InterruptedException) {
                    break
                }
            }

            AppLog.w(TAG, "等待轻后台就绪超时，销毁进程并回退进程内录制")
            runCatching { proc.destroyForcibly() }
            null
        }

    fun isHealthy(conn: DaemonConnection): Boolean = runCatching {
        val req = Request.Builder()
            .url("${conn.httpBaseUrl}/health")
            .header(TOKEN_HEADER, conn.token)
            .build()
        controlClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return false
            val obj = JSONObject(resp.body?.string().orEmpty())
            obj.optBoolean("ok", false) && obj.optInt("protocolVersion", 0) == PROTOCOL_VERSION
        }
    }.getOrDefault(false)

    fun querySessions(conn: DaemonConnection): List<RemoteSessionSummary>? = runCatching {
        val req = Request.Builder()
            .url("${conn.httpBaseUrl}/v1/sessions")
            .header(TOKEN_HEADER, conn.token)
            .build()
        controlClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val arr = JSONArray(resp.body?.string().orEmpty())
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(RemoteSessionSummary.fromJson(it)) }
                }
            }
        }
    }.getOrNull()

    fun startSession(conn: DaemonConnection, payload: JSONObject): Result<RemoteSessionSummary> = runCatching {
        val req = Request.Builder()
            .url("${conn.httpBaseUrl}/v1/sessions/start")
            .header(TOKEN_HEADER, conn.token)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        controlClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                error("后台开录失败 (HTTP ${resp.code}): $body")
            }
            RemoteSessionSummary.fromJson(JSONObject(body))
        }
    }

    fun stopSession(conn: DaemonConnection, sessionId: String): Boolean = postEmpty(conn, "/v1/sessions/$sessionId/stop")

    fun splitSession(conn: DaemonConnection, sessionId: String): String? = runCatching {
        val req = Request.Builder()
            .url("${conn.httpBaseUrl}/v1/sessions/$sessionId/split")
            .header(TOKEN_HEADER, conn.token)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        controlClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            JSONObject(resp.body?.string().orEmpty()).optString("status").takeIf { it.isNotBlank() }
        }
    }.getOrNull()

    fun updateSessionSegment(conn: DaemonConnection, sessionId: String, wireMinutes: Int): Boolean = runCatching {
        val body = JSONObject().put("segmentMinutes", wireMinutes).toString().toRequestBody(jsonMediaType)
        val req = Request.Builder()
            .url("${conn.httpBaseUrl}/v1/sessions/$sessionId/segment")
            .header(TOKEN_HEADER, conn.token)
            .patch(body)
            .build()
        controlClient.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    fun detachSession(conn: DaemonConnection, sessionId: String): Boolean = postEmpty(conn, "/v1/sessions/$sessionId/detach")

    fun detachAll(conn: DaemonConnection): Int = runCatching {
        val req = Request.Builder()
            .url("${conn.httpBaseUrl}/v1/detach-all")
            .header(TOKEN_HEADER, conn.token)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        controlClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return 0
            JSONObject(resp.body?.string().orEmpty()).optInt("detachedCount", 0)
        }
    }.getOrDefault(0)

    fun getMonitorConfig(conn: DaemonConnection): JSONObject? = runCatching {
        val req = Request.Builder()
            .url("${conn.httpBaseUrl}/v1/monitor/config")
            .header(TOKEN_HEADER, conn.token)
            .build()
        controlClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            JSONObject(resp.body?.string().orEmpty())
        }
    }.getOrNull()

    fun putMonitorConfig(conn: DaemonConnection, payload: JSONObject): Boolean = runCatching {
        val req = Request.Builder()
            .url("${conn.httpBaseUrl}/v1/monitor/config")
            .header(TOKEN_HEADER, conn.token)
            .put(payload.toString().toRequestBody(jsonMediaType))
            .build()
        controlClient.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    fun disarmMonitor(conn: DaemonConnection): Boolean = postEmpty(conn, "/v1/monitor/disarm")

    fun showDaemonTray(language: String? = null): Boolean {
        val conn = currentConnection() ?: return false
        return showDaemonTray(conn, language)
    }

    fun showDaemonTray(conn: DaemonConnection, language: String? = null): Boolean = runCatching {
        val payload = JSONObject().apply {
            if (!language.isNullOrBlank()) put("language", language)
        }
        val req = Request.Builder()
            .url("${conn.httpBaseUrl}/v1/tray/show")
            .header(TOKEN_HEADER, conn.token)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        controlClient.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    fun hideDaemonTray(): Boolean {
        val conn = currentConnection() ?: return false
        return hideDaemonTray(conn)
    }

    fun hideDaemonTray(conn: DaemonConnection): Boolean = postEmpty(conn, "/v1/tray/hide")

    internal fun resolveUiLaunchSpecJson(
        appPathProperty: String? = System.getProperty("jpackage.app-path"),
        currentProcessCommand: String? = ProcessHandle.current().info().command().orElse(null),
        jvmInputArgs: List<String> = runCatching { ManagementFactory.getRuntimeMXBean().inputArguments }.getOrDefault(emptyList()),
        classPath: String? = System.getProperty("java.class.path"),
        sunJavaCommand: String? = System.getProperty("sun.java.command"),
        userDirPath: String? = System.getProperty("user.dir"),
        isWindows: Boolean = System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true),
    ): String? {
        val packaged = WindowsAutoStart.resolvePackagedExecutable(
            appPathProperty = appPathProperty,
            isWindows = isWindows,
        )
        if (packaged is WindowsAutoStart.Availability.Supported) {
            val exeFile = File(packaged.exePath)
            return JSONObject()
                .put("command", JSONArray(listOf(exeFile.absolutePath)))
                .put("fallbackCommand", JSONArray())
                .put("workDir", exeFile.parentFile?.absolutePath ?: userDirPath.orEmpty())
                .toString()
        }

        val javaExe = resolvePreferredJavaExe(currentProcessCommand, isWindows) ?: return null
        val safeJvmArgs = jvmInputArgs.filterNot { arg ->
            arg.startsWith("-agentlib:", ignoreCase = true) ||
                arg.startsWith("-Xrunjdwp", ignoreCase = true) ||
                arg.startsWith("-javaagent:", ignoreCase = true)
        }
        val userDir = userDirPath?.takeIf { it.isNotBlank() }?.let(::File)
        val uberJarCandidate = userDir?.let { File(it, "app/build/compose/jars/MeloCap-windows-x64-2.0.jar") }
            ?.takeIf { it.isFile }

        val cp = classPath?.trim().orEmpty()
        if (cp.isNotEmpty() && !cp.contains(File.pathSeparatorChar) && cp.endsWith(".jar", ignoreCase = true)) {
            val runningJar = File(cp).absoluteFile
            if (runningJar.isFile) {
                val primary = buildList {
                    add(javaExe.absolutePath)
                    addAll(safeJvmArgs)
                    add("-jar")
                    add(runningJar.absolutePath)
                }
                val fallback = if (uberJarCandidate != null && uberJarCandidate.canonicalPath != runningJar.canonicalPath) {
                    buildList {
                        add(javaExe.absolutePath)
                        addAll(safeJvmArgs)
                        add("-jar")
                        add(uberJarCandidate.absolutePath)
                    }
                } else {
                    emptyList()
                }
                return JSONObject()
                    .put("command", JSONArray(primary))
                    .put("fallbackCommand", JSONArray(fallback))
                    .apply {
                        val wd = userDir?.takeIf { it.isDirectory }?.absolutePath ?: runningJar.parentFile?.absolutePath
                        if (!wd.isNullOrBlank()) put("workDir", wd)
                    }
                    .toString()
            }
        }

        val mainClass = sunJavaCommand?.trim()?.substringBefore(' ')?.takeIf { it == "com.liverec.desktop.MainKt" }
        if (mainClass != null && cp.isNotEmpty()) {
            val primary = buildList {
                add(javaExe.absolutePath)
                addAll(safeJvmArgs)
                add("-cp")
                add(cp)
                add(mainClass)
            }
            val fallback = if (uberJarCandidate != null) {
                buildList {
                    add(javaExe.absolutePath)
                    addAll(safeJvmArgs)
                    add("-jar")
                    add(uberJarCandidate.absolutePath)
                }
            } else {
                emptyList()
            }
            return JSONObject()
                .put("command", JSONArray(primary))
                .put("fallbackCommand", JSONArray(fallback))
                .apply {
                    userDir?.takeIf { it.isDirectory }?.let { put("workDir", it.absolutePath) }
                }
                .toString()
        }

        return null
    }

    private fun resolvePreferredJavaExe(currentProcessCommand: String?, isWindows: Boolean): File? {
        val raw = currentProcessCommand?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val current = File(raw)
        if (!current.isFile) return null
        if (isWindows && current.name.equals("java.exe", ignoreCase = true)) {
            val javaw = File(current.parentFile, "javaw.exe")
            if (javaw.isFile) return javaw
        }
        return current
    }

    fun shutdownIfNotDetached() {
        if (detachOnExit.getAndSet(false)) {
            AppLog.i(TAG, "已启用后台挂机退出，保留轻后台进程继续运行")
            synchronized(lifecycleLock) {
                activeConnection = null
            }
            return
        }
        shutdown()
    }

    fun shutdown() = synchronized(lifecycleLock) {
        detachOnExit.set(false)
        val conn = activeConnection
        val spawnedPid = ownedSpawnedPid
        activeConnection = null
        ownedSpawnedPid = null
        if (conn == null) return@synchronized
        val healthyNow = isHealthy(conn)
        if (healthyNow) {
            runCatching { postEmpty(conn, "/v1/shutdown") }
        }
        // 仅当 PID 由当前桌面端亲手拉起或刚刚通过 token 健康校验时才允许等待/强杀，避免误杀操作系统复用的陌生 PID
        if (spawnedPid == conn.pid || healthyNow) {
            val handle = ProcessHandle.of(conn.pid).orElse(null)
            if (handle != null && handle.isAlive) {
                val deadline = System.currentTimeMillis() + SHUTDOWN_WAIT_MILLIS
                while (handle.isAlive && System.currentTimeMillis() < deadline) {
                    runCatching { Thread.sleep(50L) }
                }
                if (handle.isAlive && spawnedPid == conn.pid) {
                    AppLog.w(TAG, "轻后台优雅退出超时，强制终止 PID=${conn.pid}")
                    runCatching { handle.destroyForcibly() }
                }
            }
        }
    }

    private fun postEmpty(conn: DaemonConnection, path: String): Boolean = runCatching {
        val req = Request.Builder()
            .url("${conn.httpBaseUrl}$path")
            .header(TOKEN_HEADER, conn.token)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        controlClient.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    private fun parseStateFile(file: File): DaemonConnection? = runCatching {
        val obj = JSONObject(file.readText(Charsets.UTF_8))
        val host = obj.optString("host", "127.0.0.1").ifBlank { "127.0.0.1" }
        val port = obj.optInt("port", 0)
        val pid = obj.optLong("pid", 0L)
        val token = obj.optString("token", "")
        val version = obj.optInt("protocolVersion", 0)
        if (port !in 1..65535 || pid <= 0L || token.length < 16 || version != PROTOCOL_VERSION) null
        else DaemonConnection(host, port, token, pid)
    }.getOrNull()

    private fun generateToken(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        val hex = "0123456789abcdef".toCharArray()
        return buildString(64) {
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                append(hex[v ushr 4])
                append(hex[v and 0x0F])
            }
        }
    }

    private fun nullDevice(): File =
        if (System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)) File("NUL") else File("/dev/null")
}
