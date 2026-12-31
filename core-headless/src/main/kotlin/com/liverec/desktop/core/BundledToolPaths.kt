package com.liverec.desktop.core

import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 纯 JVM 随包工具目录与 FFmpeg / FFprobe 路径解析器，供 `:core-headless` 与 `:daemon-headless` 零依赖复用。
 * `:app` 的 `FFmpegEngine` 可保持自身缓存逻辑或直接复用本类。
 */
object BundledToolPaths {

    private const val MAX_PATH_CACHE_ENTRIES = 64

    @Volatile
    var ffmpegPathOverride: ((String) -> String)? = null

    private val defaultSystemFfmpegCandidates = listOf(
        File("""C:\ffmpeg\ffmpeg-8.1.2-essentials_build\bin\ffmpeg.exe"""),
        File("""C:\ffmpeg\bin\ffmpeg.exe"""),
        File("""C:\Program Files\ffmpeg\bin\ffmpeg.exe"""),
    )

    private val processLauncherFile: File? by lazy {
        runCatching {
            ProcessHandle.current().info().command().orElse(null)
        }.getOrNull()?.takeIf { it.isNotBlank() }?.let { File(it) }
    }

    private val codeLocationDir: File? by lazy {
        val codeSourceFile = runCatching {
            BundledToolPaths::class.java.protectionDomain?.codeSource?.location?.toURI()?.let { File(it) }
        }.getOrNull()
        codeSourceFile?.let { if (it.isDirectory) it else it.absoluteFile.parentFile }
    }

    private data class CachedEntry(val path: String, val checkExecutable: Boolean) {
        fun isStillValid(): Boolean {
            if (path == "ffmpeg" || path == "ffprobe") return false
            val f = File(path)
            return f.isFile && (!checkExecutable || f.canExecute())
        }
    }

    private val cachedFfmpeg = ConcurrentHashMap<String, CachedEntry>()

    fun discoverBundledToolDirs(): List<File> {
        val dirs = linkedSetOf<File>()
        fun addDir(d: File?) {
            if (d?.isDirectory == true) {
                dirs += d.absoluteFile.toPath().normalize().toFile()
            }
        }
        fun addLauncher(launcher: File?) {
            val parent = launcher?.absoluteFile?.parentFile ?: return
            addDir(parent)
            addDir(File(parent, "app"))
            addDir(File(parent, "bin"))
        }
        fun propFile(key: String): File? = System.getProperty(key)?.takeIf { it.isNotBlank() }?.let { File(it).absoluteFile }

        addLauncher(propFile("jpackage.app-path"))
        val res = propFile("compose.application.resources.dir")
        addDir(res)
        addDir(res?.parentFile)
        addDir(res?.parentFile?.parentFile)
        addLauncher(processLauncherFile)
        val codeDir = codeLocationDir
        addDir(codeDir)
        addDir(codeDir?.parentFile)
        val userDir = propFile("user.dir")
        addDir(userDir)
        addDir(userDir?.let { File(it, "bin") })
        return dirs.toList()
    }

    fun resolveFfmpegPath(configuredPath: String = ""): String {
        ffmpegPathOverride?.let { override ->
            return override(configuredPath)
        }
        val key = listOf(
            configuredPath,
            System.getProperty("jpackage.app-path").orEmpty(),
            System.getProperty("compose.application.resources.dir").orEmpty(),
            System.getProperty("user.dir").orEmpty(),
        ).joinToString("|")
        val configuredFile = configuredPath.takeIf { it.isNotBlank() && it != "ffmpeg" }?.let { File(it) }
        cachedFfmpeg[key]?.let { cached ->
            val appeared = configuredFile != null &&
                cached.path != configuredFile.absolutePath &&
                configuredFile.isFile &&
                configuredFile.canExecute()
            if (!appeared && cached.isStillValid()) return cached.path
            cachedFfmpeg.remove(key, cached)
        }
        val resolved = resolveFfmpegPath(configuredPath, discoverBundledToolDirs(), defaultSystemFfmpegCandidates)
        if (resolved == "ffmpeg") return resolved
        if (cachedFfmpeg.size >= MAX_PATH_CACHE_ENTRIES) cachedFfmpeg.clear()
        val matchedConfigured = configuredFile != null && resolved == configuredFile.absolutePath
        cachedFfmpeg[key] = CachedEntry(resolved, checkExecutable = matchedConfigured)
        return resolved
    }

    fun resolveFfmpegPath(
        configuredPath: String,
        bundledDirs: List<File>,
        systemCandidates: List<File>,
    ): String {
        if (configuredPath.isNotBlank()) {
            val file = File(configuredPath)
            if (file.isFile && file.canExecute()) return file.absolutePath
        }
        val isWin = System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)
        val toolNames = if (isWin) listOf("ffmpeg.exe") else listOf("ffmpeg.exe", "ffmpeg")
        for (dir in bundledDirs) {
            for (name in toolNames) {
                val f = File(dir, name)
                if (f.isFile) return f.absolutePath
            }
        }
        for (candidate in systemCandidates) {
            if (candidate.isFile) return candidate.absolutePath
        }
        return "ffmpeg"
    }

    fun clearCacheForTest() {
        cachedFfmpeg.clear()
    }
}
