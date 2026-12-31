package com.liverec.desktop.translate

import com.liverec.desktop.core.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.TimeUnit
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
        val cacheRoot = BuiltInSubtitleRuntime.cacheDir(rootDir).apply { mkdirs() }
        val staging = File(cacheRoot, "asr_import_staging_${System.currentTimeMillis()}")
        try {
            onProgress("正在读取压缩包：$archiveName")
            val fileCount = if (lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2")) {
                onProgress("正在调用系统 tar 解压 .tar.bz2 归档…")
                unpackTarBz2WithSystemTar(archiveFile, staging) ?: run {
                    val dstDir = File(rootDir, "models/asr/$targetModelId")
                    return@withContext ModelImportResult.Failure(
                        "检测到 .tar.bz2 归档（$archiveName），当前系统未能自动解压 bzip2。" +
                            "请先手工解压后使用「导入模型目录」导入至：\n${dstDir.absolutePath}",
                    )
                }
            } else if (lower.endsWith(".bz2")) {
                val dstDir = File(rootDir, "models/asr/$targetModelId")
                return@withContext ModelImportResult.Failure(
                    "检测到单文件 .bz2 归档（$archiveName），请先解压后再使用「导入模型目录」导入至：\n${dstDir.absolutePath}",
                )
            } else {
                archiveFile.inputStream().use { stream ->
                    unpackStream(stream, archiveName, staging, onProgress)
                }
            }
            if (fileCount <= 0) {
                return@withContext ModelImportResult.Failure("压缩包为空或未找到有效模型文件")
            }

            val preset = LocalAsrModelCatalog.getPresetById(rootDir, targetModelId)
            val detected = findDetectedDir(
                root = staging,
                nameHints = listOf(archiveName),
                preferredArch = preset.architecture,
            ) ?: return@withContext ModelImportResult.Failure(diagnoseUnsupportedStaging(staging))

            val (arch, _) = detected.second
            val isNonSmallWhisper = arch == LocalAsrArch.WHISPER &&
                LocalAsrModelCatalog.isNonSmallWhisperVariant(archiveName, detected.first)
            val finalId = when {
                targetModelId.startsWith("custom-") -> targetModelId
                isNonSmallWhisper -> "custom-whisper-${System.currentTimeMillis() % 10000}"
                preset.architecture == arch -> targetModelId
                else -> LocalAsrModelCatalog.findMatchingPreset(archiveName, arch, detected.first)?.id
                    ?: "custom-${arch.name.lowercase()}-${System.currentTimeMillis() % 10000}"
            }

            val finalDir = File(rootDir, "models/asr/$finalId")
            finalDir.deleteRecursively()
            finalDir.mkdirs()
            val totalBytes = copyDirectoryContents(detected.first, finalDir)

            if (finalId.startsWith("custom-") && LocalAsrModelCatalog.getCustomPresets(rootDir).none { it.id == finalId }) {
                val customName = LocalAsrModelCatalog.cleanCustomDisplayName(archiveName)
                LocalAsrModelCatalog.registerCustomModel(
                    rootDir,
                    LocalAsrModelPreset(
                        id = finalId,
                        name = "$customName (${arch.name})",
                        shortName = customName.take(16),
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

    private val WINDOWS_DRIVE_PREFIX_REGEX = Regex("""^[A-Za-z]:""")

    private fun runTarCommand(args: List<String>, timeoutSeconds: Long): Pair<Int, String>? {
        val proc = runCatching {
            ProcessBuilder(args)
                .redirectErrorStream(true)
                .start()
        }.getOrNull() ?: return null

        val outBuf = StringBuilder()
        val readerThread = Thread {
            runCatching {
                proc.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val chunk = CharArray(4096)
                    while (true) {
                        val n = reader.read(chunk)
                        if (n <= 0) break
                        if (outBuf.length < 2 * 1024 * 1024) {
                            outBuf.append(chunk, 0, n)
                        }
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        val finished = runCatching { proc.waitFor(timeoutSeconds, TimeUnit.SECONDS) }.getOrDefault(false)
        if (!finished) {
            runCatching { proc.destroyForcibly() }
            runCatching { readerThread.join(2000) }
            return null
        }
        runCatching { readerThread.join(5000) }
        return proc.exitValue() to outBuf.toString()
    }

    internal fun unpackTarBz2WithSystemTar(archiveFile: File, outputDir: File): Int? {
        outputDir.mkdirs()
        val canonicalOut = outputDir.canonicalFile

        // 1. 提取前先列出详细条目元数据，拒绝任何符号链接、硬链接或特殊设备文件（防链接穿透写入外部路径）
        val (verbCode, verbOut) = runTarCommand(listOf("tar", "-tvjf", archiveFile.absolutePath), 60) ?: return null
        if (verbCode != 0) {
            AppLog.w(TAG, "系统 tar 检查 .tar.bz2 条目类型失败 (code=$verbCode): ${verbOut.take(200)}")
            return null
        }
        val verbLines = verbOut.lineSequence().map { it.trimEnd() }.filter { it.isNotBlank() }.toList()
        if (verbLines.isEmpty()) return 0
        for (line in verbLines) {
            val modeChar = line.firstOrNull() ?: continue
            if (modeChar != '-' && modeChar != 'd') {
                AppLog.w(TAG, "拒绝解压含非普通文件/目录条目的 .tar.bz2 归档：$line")
                return null
            }
        }

        // 2. 提取前检查全部条目路径，杜绝绝对路径、盘符前缀与 .. 路径逃逸
        val (listCode, listOut) = runTarCommand(listOf("tar", "-tjf", archiveFile.absolutePath), 60) ?: return null
        if (listCode != 0) {
            AppLog.w(TAG, "系统 tar 列出 .tar.bz2 路径失败 (code=$listCode): ${listOut.take(200)}")
            return null
        }
        for (rawEntry in listOut.lineSequence()) {
            val entry = rawEntry.trim()
            if (entry.isEmpty()) continue
            if (entry.startsWith("/") || entry.startsWith("\\") || WINDOWS_DRIVE_PREFIX_REGEX.containsMatchIn(entry)) {
                AppLog.w(TAG, "拒绝含绝对路径的 .tar.bz2 条目：$entry")
                return null
            }
            val segments = entry.split('/', '\\')
            if (segments.any { it == ".." }) {
                AppLog.w(TAG, "拒绝含越界路径的 .tar.bz2 条目：$entry")
                return null
            }
            val targetCanon = runCatching { File(canonicalOut, entry).canonicalFile }.getOrNull()
            if (targetCanon == null || (targetCanon != canonicalOut && !isSafeChild(canonicalOut, targetCanon))) {
                AppLog.w(TAG, "拒绝越界目标路径：$entry")
                return null
            }
        }

        // 3. 所有条目均已验证安全，再并发消费输出执行解压
        val (extCode, extOut) = runTarCommand(
            listOf("tar", "-xjf", archiveFile.absolutePath, "-C", canonicalOut.absolutePath),
            180,
        ) ?: return null
        if (extCode != 0) {
            AppLog.w(TAG, "系统 tar 解压 .tar.bz2 失败 (code=$extCode): ${extOut.take(200)}")
            return null
        }

        var count = 0
        canonicalOut.walkTopDown().forEach { entry ->
            if (entry == canonicalOut) return@forEach
            if (Files.isSymbolicLink(entry.toPath())) {
                entry.delete()
                return@forEach
            }
            val canon = runCatching { entry.canonicalFile }.getOrNull()
            if (canon == null || !isSafeChild(canonicalOut, canon)) {
                entry.deleteRecursively()
                return@forEach
            }
            if (entry.isFile) count++
        }
        return count
    }

    private fun diagnoseUnsupportedStaging(staging: File): String {
        val allFiles = staging.walkTopDown().maxDepth(4).filter { it.isFile }.toList()
        return when {
            allFiles.any { it.name.contains("joiner", ignoreCase = true) && it.name.endsWith(".onnx", ignoreCase = true) } ->
                "检测到流式 Transducer / Zipformer 模型（含 joiner.onnx），当前仅支持离线 NeMo Parakeet-TDT 架构，请导入 01～06 离线 ONNX 模型包。"
            allFiles.any { it.extension.equals("safetensors", ignoreCase = true) } ->
                "检测到原始 PyTorch 权重（.safetensors），离线引擎仅支持导出后的 ONNX 模型包（如网盘 01～06）。"
            allFiles.any { it.extension.equals("nemo", ignoreCase = true) } ->
                "检测到 NVIDIA NeMo 格式权重（.nemo），离线引擎无法直接加载，请导入网盘 01～06 ONNX 模型包。"
            else ->
                "压缩包内未检测到完整的 ONNX+tokens 模型包或 Whisper .bin/.gguf 权重（建议使用网盘 01～06 离线模型包）。"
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

    private fun findDetectedDir(
        root: File,
        nameHints: List<String> = emptyList(),
        preferredArch: LocalAsrArch? = null,
    ): Pair<File, Pair<LocalAsrArch, Map<String, File>>>? {
        LocalAsrModelCatalog.detectArchitecture(root, nameHints = nameHints, preferredArch = preferredArch)?.let { return root to it }
        root.walkTopDown().maxDepth(3).filter { it.isDirectory && it != root }.forEach { dir ->
            val relPath = runCatching { dir.relativeTo(root).path }.getOrNull().orEmpty()
            val hints = if (relPath.isNotBlank()) nameHints + relPath else nameHints
            LocalAsrModelCatalog.detectArchitecture(dir, nameHints = hints, preferredArch = preferredArch)?.let { return dir to it }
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
