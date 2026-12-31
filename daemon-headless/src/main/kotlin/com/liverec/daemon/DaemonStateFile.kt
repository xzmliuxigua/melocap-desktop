package com.liverec.daemon

import com.liverec.desktop.core.AtomicFiles
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.security.SecureRandom

/**
 * 后台控制面连接凭证文件 `~/.liverec/daemon.json` 的原子读写与归属校验清理。
 */
internal data class DaemonState(
    val host: String,
    val port: Int,
    val pid: Long,
    val token: String,
    val startedAtMillis: Long,
    val protocolVersion: Int = PROTOCOL_VERSION,
) {
    fun toJson(): String = JSONObject()
        .put("host", host)
        .put("port", port)
        .put("pid", pid)
        .put("token", token)
        .put("startedAtMillis", startedAtMillis)
        .put("protocolVersion", protocolVersion)
        .toString(2)

    companion object {
        const val PROTOCOL_VERSION = 1

        fun fromJson(raw: String): DaemonState? = runCatching {
            val obj = JSONObject(raw)
            val host = obj.optString("host", "127.0.0.1").ifBlank { "127.0.0.1" }
            val port = obj.optInt("port", 0)
            val pid = obj.optLong("pid", 0L)
            val token = obj.optString("token", "")
            val startedAt = obj.optLong("startedAtMillis", 0L)
            val version = obj.optInt("protocolVersion", 0)
            if (port !in 1..65535 || pid <= 0L || token.length < 16 || version != PROTOCOL_VERSION) {
                return null
            }
            DaemonState(host, port, pid, token, startedAt, version)
        }.getOrNull()
    }
}

internal object DaemonStateFile {
    fun defaultFile(): File = File(System.getProperty("user.home"), ".liverec/daemon.json")

    fun generateToken(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        val hex = "0123456789abcdef".toCharArray()
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = hex[v ushr 4]
            out[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(out)
    }

    fun writeAtomic(file: File, state: DaemonState) {
        file.parentFile?.mkdirs()
        AtomicFiles.writeTextAtomic(file, state.toJson(), Charsets.UTF_8, sync = true)
        restrictOwnerPermissions(file)
    }

    /**
     * 仅当磁盘上的 `daemon.json` 仍属于本进程（pid 与 token 均一致）时才删除，避免误删新实例文件。
     */
    fun removeIfOwned(file: File, pid: Long, token: String) {
        runCatching {
            if (!file.isFile) return
            val existing = DaemonState.fromJson(file.readText(Charsets.UTF_8)) ?: return
            if (existing.pid == pid && existing.token == token) {
                file.delete()
            }
        }
    }

    private fun restrictOwnerPermissions(file: File) {
        runCatching {
            file.setReadable(false, false)
            file.setWritable(false, false)
            file.setExecutable(false, false)
            file.setReadable(true, true)
            file.setWritable(true, true)
        }
        runCatching {
            Files.setPosixFilePermissions(
                file.toPath(),
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
            )
        }
    }
}
