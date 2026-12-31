package com.liverec.desktop.core

import java.io.File
import java.util.Locale

/**
 * 房间号与路径边界严格校验器（防范 `../../` 路径穿越与 Windows 保留设备名）。
 */
object RoomIdValidator {

    const val MAX_LENGTH = 128

    private val WINDOWS_RESERVED_NAMES = setOf(
        "CON", "PRN", "AUX", "NUL", "CONIN$", "CONOUT$", "CLOCK$",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
    )

    private val ILLEGAL_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001F]""")

    sealed class Result {
        data class Valid(val roomId: String) : Result()
        data class Invalid(val reason: String) : Result()
    }

    /**
     * 校验用于 API 路由、会话目录或跨进程协议传输的房间号。
     * 允许抖音 `web:123` / `room:123` 这类合法前缀吗？注意：冒号在 Windows 文件名非法，
     * 因此协议校验区分 [validateForPath]（严格禁止冒号等文件系统非法字符）与 [validateRoomId]。
     */
    fun validateForPath(raw: String?): Result {
        if (raw == null) return Result.Invalid("房间号不能为空")
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return Result.Invalid("房间号不能为空")
        if (raw != trimmed && (raw.endsWith(' ') || raw.endsWith('.'))) {
            return Result.Invalid("房间号不能以句点或空格结尾")
        }
        if (trimmed.length > MAX_LENGTH) return Result.Invalid("房间号过长（上限 $MAX_LENGTH 字符）")
        if (trimmed == "." || trimmed == ".." || trimmed.contains("..")) {
            return Result.Invalid("房间号包含非法路径跳转片段")
        }
        if (trimmed.endsWith('.') || trimmed.endsWith(' ')) {
            return Result.Invalid("房间号不能以句点或空格结尾")
        }
        if (ILLEGAL_CHARS.containsMatchIn(trimmed)) {
            return Result.Invalid("房间号包含非法路径字符或控制字符")
        }
        if (isWindowsReservedName(trimmed)) {
            return Result.Invalid("房间号不能使用 Windows 保留设备名")
        }
        return Result.Valid(trimmed)
    }

    /**
     * 校验平台层规范化后的房间号（放行抖音 `web:`/`room:` 这种无斜杠、无穿越的前缀，
     * 禁止任何斜杠、`..`、控制字符、通配符或 Windows 保留设备名）。
     */
    fun validateRoomId(raw: String?): Result {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return Result.Invalid("房间号不能为空")
        if (trimmed.length > MAX_LENGTH) return Result.Invalid("房间号过长（上限 $MAX_LENGTH 字符）")
        if (trimmed == "." || trimmed == ".." || trimmed.contains("..")) {
            return Result.Invalid("房间号包含非法路径跳转片段")
        }
        if (trimmed.contains('/') || trimmed.contains('\\')) {
            return Result.Invalid("房间号不能包含路径分隔符")
        }
        if (trimmed.any { it < ' ' || it == '\u007f' || it in "*?\"<>|" }) {
            return Result.Invalid("房间号包含非法字符")
        }
        if (trimmed.endsWith('.') || trimmed.endsWith(' ')) {
            return Result.Invalid("房间号不能以句点或空格结尾")
        }
        val colonIdx = trimmed.indexOf(':')
        if (colonIdx >= 0) {
            val prefix = trimmed.substring(0, colonIdx)
            val rest = trimmed.substring(colonIdx + 1)
            if (prefix != "web" && prefix != "room") {
                return Result.Invalid("房间号包含非法冒号前缀")
            }
            if (rest.isEmpty() || rest.contains(':') || isWindowsReservedName(rest)) {
                return Result.Invalid("房间号冒号后内容无效")
            }
            return Result.Valid(trimmed)
        }
        if (isWindowsReservedName(trimmed)) {
            return Result.Invalid("房间号不能使用 Windows 保留设备名")
        }
        return Result.Valid(trimmed)
    }

    fun isValidRoomId(raw: String?): Boolean = validateRoomId(raw) is Result.Valid

    fun isValidForPath(raw: String?): Boolean = validateForPath(raw) is Result.Valid

    fun isWindowsReservedName(name: String): Boolean {
        val stem = name.trim().substringBefore('.').trimEnd(' ').uppercase(Locale.ROOT)
        return stem in WINDOWS_RESERVED_NAMES
    }

    /**
     * 规范化路径并严格判断是否位于 [root] 目录之内（允许等于根目录本身仅当 [allowRoot] 为 true）。
     */
    fun isWithinRoot(root: File, candidate: File, allowRoot: Boolean = false): Boolean {
        return try {
            val rootPath = root.canonicalFile.toPath().normalize()
            val candidatePath = candidate.canonicalFile.toPath().normalize()
            if (allowRoot) {
                candidatePath.startsWith(rootPath)
            } else {
                candidatePath != rootPath && candidatePath.startsWith(rootPath)
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * 将任意房间号安全清洗为单段文件名（不返回保留设备名、空串或含 `..`/非法字符）。
     */
    fun sanitizeForStorage(raw: String, maxLength: Int = 64): String {
        val safeMax = maxLength.coerceAtLeast(2)
        val cleaned = raw.trim()
            .replace(ILLEGAL_CHARS, "_")
            .replace(Regex("""\.{2,}"""), "_")
            .take(safeMax)
            .trimEnd('.', ' ', '_')
            .ifEmpty { "unknown" }
        return if (isWindowsReservedName(cleaned)) "_${cleaned.take(safeMax - 1)}" else cleaned
    }
}
