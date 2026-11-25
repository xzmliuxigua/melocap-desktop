package com.liverec.desktop.translate

import com.liverec.desktop.core.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

sealed interface ModelImportResult {
    data class Success(
        val modelId: String,
        val modelName: String,
        val fileCount: Int,
        val totalBytes: Long,
    ) : ModelImportResult

    data class Failure(
        val reason: String,
    ) : ModelImportResult
}

/**
 * 纯 JDK 实现的模型压缩包解包导入器（防御 Zip Slip 路径逃逸）。
 * 支持 `.zip`、`.tar`、`.tar.gz` / `.tgz`，并在目标架构不匹配时自动嗅探注册为自定义模型。
 */
object LocalAsrArchiveImporter {

    private const val TAG = "LocalAsrImporter"

    suspend fun importFromArchive(
        archiveFile: File,
        rootDir: File,
        targetModelId: String,
        onProgress: (String) -> Unit = {},
    ): ModelImportResult = withContext(Dispatchers.IO) {
        if (!archiveFile.isFile) {
            return@withContext ModelImportResult.Failure("所选压缩包不存在：${archiveFile.name}")
        }
        val archiveName = archiveFile.name
        val lower = archiveName.lowercase()
        if (lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2") || lower.endsWith(".bz2")) {
            val dstDir = File(rootDir, "models/asr/$targetModelId")
            return@withContext ModelImportResult.Failure(
                "检测到 .bz2 归档（$archiveName）。零依赖内置解压暂不支持 bzip2，" +
                    "请先用系统解压后重新打包为 .zip 或使用「导入模型目录」拷贝至：\n${dstDir.absolutePath}",
            )
        }

        val cacheRoot = BuiltInSubtitleRuntime.cacheDir(rootDir).apply { mkdirs() }
        val staging = File(cacheRoot, "asr_import_staging_${System.currentTimeMillis()}")
        try {
            onProgress("正在读取压缩包：$archiveName")
            val fileCount = archiveFile.inputStream().use { stream ->
                unpackStream(stream, archiveName, staging, onProgress)
            }
            if (fileCount <= 0) {
                return@withContext ModelImportResult.Failure("压缩包为空或未找到有效模型文件")
            }

            val detected = findDetectedDir(staging)
                ?: return@withContext ModelImportResult.Failure(
                    "压缩包内未检测到完整的 ONNX+tokens 模型包或 Whisper .bin/.gguf 权重",
                )

            val (arch, _) = detected.second
            val preset = LocalAsrModelCatalog.getPresetById(rootDir, targetModelId)
            val finalId = if (preset.architecture == arch || targetModelId.startsWith("custom-")) {
                targetModelId
            } else {
                "custom-${arch.name.lowercase()}-${System.currentTimeMillis() % 10000}"
            }

            val finalDir = File(rootDir, "models/asr/$finalId")
            finalDir.deleteRecursively()
            finalDir.mkdirs()
            val totalBytes = copyDirectoryContents(detected.first, finalDir)

            if (finalId != targetModelId) {
                val customName = archiveName
                    .removeSuffix(".tar.gz")
                    .removeSuffix(".tgz")
                    .removeSuffix(".tar")
                    .removeSuffix(".zip")
                    .take(28)
                LocalAsrModelCatalog.registerCustomModel(
                    rootDir,
                    LocalAsrModelPreset(
                        id = finalId,
                        name = "$customName (${arch.name})",
                        shortName = customName.take(12),
                        badgeText = "CUS",
                        brandColorLong = 0xFF6366F1,
                        badge = "自主导入",
                        description = "用户导入的 ${arch.name} 本地识别模型。",
                        domesticDownloadUrl = "",
                        mirrorUrl = "",
                        sizeMb = (totalBytes / (1024L * 1024L)).toInt().coerceAtLeast(1),
                        supportedLangs = listOf("all"),
                        architecture = arch,
                        hint = "已解压至内置组件目录，可直接切换启用。",
                        isCustom = true,
                    ),
                )
            }

            ModelImportResult.Success(
                modelId = finalId,
                modelName = LocalAsrModelCatalog.getPresetById(rootDir, finalId).name,
                fileCount = fileCount,
                totalBytes = totalBytes,
            )
        } catch (e: Exception) {
            AppLog.w(TAG, "模型导入失败：${e.message}", e)
            ModelImportResult.Failure("导入失败：${e.message ?: e.javaClass.simpleName}")
        } finally {
            staging.deleteRecursively()
        }
    }

    internal fun unpackStream(
        inputStream: InputStream,
        archiveName: String,
        outputDir: File,
        onProgress: (String) -> Unit = {},
    ): Int {
        outputDir.mkdirs()
        val canonicalOut = outputDir.canonicalFile
        val lowerName = archiveName.lowercase()
        val buffered = if (inputStream is BufferedInputStream) inputStream else BufferedInputStream(inputStream)

        return when {
            lowerName.endsWith(".tar.gz") || lowerName.endsWith(".tgz") -> {
                onProgress("正在解压 GZip + Tar 归档…")
                GZIPInputStream(buffered).use { gz -> extractTar(gz, canonicalOut, onProgress) }
            }
            lowerName.endsWith(".tar") -> {
                onProgress("正在解包 Tar 归档…")
                extractTar(buffered, canonicalOut, onProgress)
            }
            else -> {
                onProgress("正在解包 Zip 压缩包…")
                ZipInputStream(buffered).use { zip -> extractZip(zip, canonicalOut, onProgress) }
            }
        }
    }

    private fun extractZip(
        zipIn: ZipInputStream,
        canonicalOut: File,
        onProgress: (String) -> Unit,
    ): Int {
        var count = 0
        var entry = zipIn.nextEntry
        while (entry != null) {
            val target = File(canonicalOut, entry.name).canonicalFile
            if (!isSafeChild(canonicalOut, target)) {
                AppLog.w(TAG, "跳过越界路径: ${entry.name}")
                zipIn.closeEntry()
                entry = zipIn.nextEntry
                continue
            }
            if (entry.isDirectory) {
                target.mkdirs()
            } else {
                target.parentFile?.mkdirs()
                FileOutputStream(target).use { out -> zipIn.copyTo(out) }
                count++
                if (count % 5 == 0) onProgress("已解包 $count 个文件…")
            }
            zipIn.closeEntry()
            entry = zipIn.nextEntry
        }
        return count
    }

    private fun extractTar(
        tarStream: InputStream,
        canonicalOut: File,
        onProgress: (String) -> Unit,
    ): Int {
        var count = 0
        val header = ByteArray(512)
        val buffer = ByteArray(8192)
        while (true) {
            val read = readFully(tarStream, header)
            if (read < 512 || header.all { it == 0.toByte() }) break

            val name = parseTarString(header, 0, 100)
            val prefix = parseTarString(header, 345, 155)
            val fullName = if (prefix.isNotEmpty()) "$prefix/$name" else name
            val size = parseTarOctal(header, 124, 12)
            val typeFlag = header[156].toInt().toChar()

            if (fullName.isBlank()) break
            val target = File(canonicalOut, fullName).canonicalFile
            val safe = isSafeChild(canonicalOut, target)

            if (typeFlag == '5' || fullName.endsWith('/')) {
                if (safe) target.mkdirs()
            } else if (typeFlag == '0' || typeFlag == '\u0000') {
                if (safe) {
                    target.parentFile?.mkdirs()
                    FileOutputStream(target).use { out ->
                        var remaining = size
                        while (remaining > 0L) {
                            val chunk = minOf(remaining, buffer.size.toLong()).toInt()
                            val n = tarStream.read(buffer, 0, chunk)
                            if (n <= 0) break
                            out.write(buffer, 0, n)
                            remaining -= n
                        }
                    }
                    count++
                    if (count % 5 == 0) onProgress("已解包 $count 个文件…")
                } else {
                    skipFully(tarStream, size)
                }
            } else {
                skipFully(tarStream, size)
            }

            val pad = ((512L - (size % 512L)) % 512L)
            if (pad > 0) skipFully(tarStream, pad)
        }
        return count
    }

    private fun findDetectedDir(root: File): Pair<File, Pair<LocalAsrArch, Map<String, File>>>? {
        LocalAsrModelCatalog.detectArchitecture(root)?.let { return root to it }
        root.walkTopDown().maxDepth(3).filter { it.isDirectory }.forEach { dir ->
            LocalAsrModelCatalog.detectArchitecture(dir)?.let { return dir to it }
        }
        return null
    }

    private fun copyDirectoryContents(src: File, dst: File): Long {
        var total = 0L
        src.listFiles()?.forEach { f ->
            val target = File(dst, f.name)
            if (f.isDirectory) {
                target.mkdirs()
                total += copyDirectoryContents(f, target)
            } else {
                f.copyTo(target, overwrite = true)
                total += f.length()
            }
        }
        return total
    }

    internal fun isSafeChild(parentCanonical: File, childCanonical: File): Boolean {
        val parentPath = parentCanonical.path.let { if (it.endsWith(File.separator)) it else "$it${File.separator}" }
        return childCanonical.path.startsWith(parentPath)
    }

    private fun readFully(stream: InputStream, dst: ByteArray): Int {
        var offset = 0
        while (offset < dst.size) {
            val n = stream.read(dst, offset, dst.size - offset)
            if (n <= 0) break
            offset += n
        }
        return offset
    }

    private fun skipFully(stream: InputStream, bytes: Long) {
        var remaining = bytes
        val buf = ByteArray(4096)
        while (remaining > 0L) {
            val n = stream.read(buf, 0, minOf(remaining, buf.size.toLong()).toInt())
            if (n <= 0) break
            remaining -= n
        }
    }

    private fun parseTarString(buf: ByteArray, offset: Int, len: Int): String {
        var end = offset
        val limit = offset + len
        while (end < limit && buf[end] != 0.toByte()) end++
        return String(buf, offset, end - offset, Charsets.UTF_8).trim()
    }

    private fun parseTarOctal(buf: ByteArray, offset: Int, len: Int): Long {
        val raw = parseTarString(buf, offset, len).trim()
        if (raw.isEmpty()) return 0L
        return raw.toLongOrNull(8) ?: 0L
    }
}
