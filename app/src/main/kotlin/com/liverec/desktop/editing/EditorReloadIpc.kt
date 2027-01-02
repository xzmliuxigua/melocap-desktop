package com.liverec.desktop.editing

import com.liverec.desktop.core.AtomicFiles
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * 剪辑草稿本地热刷新 IPC（仅监听 `127.0.0.1` 随机端口 + 随机 Token 鉴权）。
 *
 * 作用：当外部 CLI 或 MCP 服务改写磁盘上的 `project.json` 后，向正在运行的剪辑工作台
 * （无论是内嵌在西瓜录制中还是 `--editor` 独立模式）发一条轻量 `RELOAD <projectId>` 通知，
 * 界面即可无感热刷新，不需要重启软件。
 */
object EditorReloadIpc {
    private const val ENDPOINT_DIR = ".editor-ipc"
    private const val ENDPOINT_FILE = ".editor-ipc.json"
    private const val CONNECT_TIMEOUT_MS = 250
    private const val READ_TIMEOUT_MS = 400
    private val rng = SecureRandom()

    fun endpointDir(editingRoot: File): File = File(editingRoot.absoluteFile, ENDPOINT_DIR)
    fun endpointFile(editingRoot: File): File = File(editingRoot.absoluteFile, ENDPOINT_FILE)

    class Server internal constructor(
        val editingRoot: File,
        val port: Int,
        val token: String,
        private val socket: ServerSocket,
        private val file: File,
    ) : Closeable {
        @Volatile
        private var closed = false

        override fun close() {
            if (closed) return
            closed = true
            runCatching { socket.close() }
            runCatching {
                val existing = file.takeIf { it.isFile }?.readText(Charsets.UTF_8)
                val existingToken = existing?.let { runCatching { JSONObject(it).optString("token") }.getOrNull() }
                if (existingToken == token) {
                    file.delete()
                }
            }
            // 若旧单文件仍指向当前实例（兼容历史调用），一并安全删除
            runCatching {
                val legacy = endpointFile(editingRoot)
                val existing = legacy.takeIf { it.isFile }?.readText(Charsets.UTF_8)
                val existingToken = existing?.let { runCatching { JSONObject(it).optString("token") }.getOrNull() }
                if (existingToken == token) legacy.delete()
            }
        }
    }

    /** 启动回环监听并把 `{port, token}` 原子写入 `<editingRoot>/.editor-ipc/<pid>_<port>.json`（多窗口互不覆盖）。 */
    fun startServer(
        editingRoot: File,
        onReload: (projectId: String?) -> Unit,
    ): Server? {
        val dir = editingRoot.absoluteFile
        if (!dir.exists() && !dir.mkdirs()) return null
        val ipcDir = endpointDir(dir)
        if (!ipcDir.exists() && !ipcDir.mkdirs()) return null
        val serverSocket = runCatching {
            ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        }.getOrNull() ?: return null
        val tokenBytes = ByteArray(24).also { rng.nextBytes(it) }
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes)
        val pid = ProcessHandle.current().pid()
        val file = File(ipcDir, "${pid}_${serverSocket.localPort}.json")
        val payload = JSONObject()
            .put("port", serverSocket.localPort)
            .put("token", token)
            .put("pid", pid)
            .toString()
        val wrote = runCatching { AtomicFiles.writeTextAtomic(file, payload) }.isSuccess
        if (!wrote) {
            runCatching { serverSocket.close() }
            return null
        }
        val server = Server(dir, serverSocket.localPort, token, serverSocket, file)
        Thread({
            while (!serverSocket.isClosed) {
                val client = runCatching { serverSocket.accept() }.getOrNull() ?: break
                try {
                    client.use { s ->
                        s.soTimeout = READ_TIMEOUT_MS
                        val line = s.getInputStream().bufferedReader(Charsets.UTF_8).readLine() ?: return@use
                        val parts = line.trim().split(Regex("\\s+"), limit = 3)
                        if (parts.size < 2) {
                            s.getOutputStream().write("ERR BAD_REQUEST\n".toByteArray(Charsets.UTF_8))
                            return@use
                        }
                        val providedToken = parts[0]
                        if (!constantTimeEquals(providedToken, token)) {
                            s.getOutputStream().write("ERR UNAUTHORIZED\n".toByteArray(Charsets.UTF_8))
                            return@use
                        }
                        when (parts[1].uppercase()) {
                            "RELOAD" -> {
                                val targetId = parts.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() && it != "*" }
                                onReload(targetId)
                                s.getOutputStream().write("OK RELOAD\n".toByteArray(Charsets.UTF_8))
                            }
                            "RELOAD_ALL" -> {
                                onReload(null)
                                s.getOutputStream().write("OK RELOAD_ALL\n".toByteArray(Charsets.UTF_8))
                            }
                            "PING" -> s.getOutputStream().write("OK PONG\n".toByteArray(Charsets.UTF_8))
                            else -> s.getOutputStream().write("ERR UNKNOWN_CMD\n".toByteArray(Charsets.UTF_8))
                        }
                        s.getOutputStream().flush()
                    }
                } catch (_: Exception) {
                    // 单个客户端异常断开不影响监听循环
                }
            }
        }, "EditorReloadIpcServer-${serverSocket.localPort}").apply {
            isDaemon = true
            start()
        }
        return server
    }

    /** 向指定工作区所有正在运行的剪辑工作台发送热刷新通知（自动清理失联残留端点）。 */
    fun notifyProjectChanged(editingRoot: File, projectId: String? = null): Boolean {
        val candidates = buildList {
            endpointDir(editingRoot).listFiles()?.filter { it.isFile && it.extension == "json" }?.let { addAll(it) }
            val legacy = endpointFile(editingRoot)
            if (legacy.isFile) add(legacy)
        }
        if (candidates.isEmpty()) return false
        var delivered = false
        for (file in candidates) {
            val info = runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrNull()
            if (info == null) {
                runCatching { file.delete() }
                continue
            }
            val port = info.optInt("port", -1)
            val token = info.optString("token", "")
            if (port !in 1..65535 || token.isBlank()) {
                runCatching { file.delete() }
                continue
            }
            val command = if (projectId.isNullOrBlank()) "$token RELOAD_ALL\n" else "$token RELOAD $projectId\n"
            val ok = runCatching {
                Socket().use { s ->
                    s.connect(InetSocketAddress("127.0.0.1", port), CONNECT_TIMEOUT_MS)
                    s.soTimeout = READ_TIMEOUT_MS
                    s.getOutputStream().write(command.toByteArray(Charsets.UTF_8))
                    s.getOutputStream().flush()
                    val resp = s.getInputStream().bufferedReader(Charsets.UTF_8).readLine()
                    resp?.startsWith("OK") == true
                }
            }.getOrDefault(false)
            if (ok) {
                delivered = true
            } else {
                // 仅当目标进程已不在或端口拒绝连接时清理残留端点
                val pid = info.optLong("pid", -1L)
                val alive = pid > 0L && runCatching { ProcessHandle.of(pid).map { it.isAlive }.orElse(false) }.getOrDefault(false)
                if (!alive) runCatching { file.delete() }
            }
        }
        return delivered
    }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
}
