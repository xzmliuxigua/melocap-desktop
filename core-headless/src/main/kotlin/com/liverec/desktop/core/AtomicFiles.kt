package com.liverec.desktop.core

import java.io.File
import java.io.FileOutputStream
import java.nio.charset.Charset
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 统一的原子落盘与安全重命名工具。
 *
 * 约定：
 * 1. 先写同目录下的唯一 `.tmp` 文件并按需 `fd.sync()`，再以 `Files.move` 替换目标；
 * 2. Windows 上 `File.renameTo` 无法覆盖已存在目标，绝不先 `target.delete()` 再改名，
 *    也不退回 `target.writeText(...)` 原地覆盖正式文件（否则写到一半中断会毁掉上一版）。
 */
object AtomicFiles {

    private const val MAX_UNIQUE_ATTEMPTS = 10_000

    /** [strict] 要求父目录仍存在、同步成功且原子替换可用；任何失败都不降级。 */
    fun writeTextAtomic(
        target: File,
        text: String,
        charset: Charset = Charsets.UTF_8,
        sync: Boolean = false,
        strict: Boolean = false,
    ) {
        val parent = target.absoluteFile.parentFile
        if (!strict) parent?.mkdirs()
        val temp = File.createTempFile(".${target.name}.", ".tmp", parent)
        try {
            val bytes = if (strict) {
                val encoded = charset.newEncoder().encode(java.nio.CharBuffer.wrap(text))
                ByteArray(encoded.remaining()).also { encoded.get(it) }
            } else text.toByteArray(charset)
            FileOutputStream(temp).use { fos ->
                fos.write(bytes)
                fos.flush()
                if (strict) fos.fd.sync()
                else if (sync) runCatching { fos.fd.sync() }
            }
            if (strict) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } else if (!promoteTemp(temp, target, replaceExisting = true)) {
                throw java.io.IOException("无法原子替换文件：${target.absolutePath}")
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    fun promoteTemp(
        temp: File,
        target: File,
        replaceExisting: Boolean = true,
    ): Boolean {
        target.absoluteFile.parentFile?.mkdirs()
        return try {
            if (replaceExisting) {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } else {
                // Windows NTFS 上带 ATOMIC_MOVE 时可能覆盖已有目标，不替换时使用标准独占 move
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                )
            }
            true
        } catch (_: AtomicMoveNotSupportedException) {
            try {
                if (replaceExisting) {
                    Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                } else {
                    Files.move(temp.toPath(), target.toPath())
                }
                true
            } catch (_: Exception) {
                false
            }
        } catch (_: FileAlreadyExistsException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    /**
     * 以无 `REPLACE_EXISTING` 的原子抢占移动文件，避免 `exists()` 检查与 `Files.move` 之间的 TOCTOU 竞态。
     */
    fun moveUnique(source: File, dir: File, baseName: String, dotExtension: String): File? {
        if (!source.exists()) return null
        dir.mkdirs()
        for (attempt in 1..MAX_UNIQUE_ATTEMPTS) {
            val suffix = if (attempt == 1) "" else "_$attempt"
            val candidate = File(dir, "$baseName$suffix$dotExtension")
            try {
                Files.move(source.toPath(), candidate.toPath())
                return candidate
            } catch (_: FileAlreadyExistsException) {
                continue
            }
        }
        return null
    }
}
