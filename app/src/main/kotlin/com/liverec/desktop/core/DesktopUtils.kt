package com.liverec.desktop.core

import java.awt.Desktop
import java.io.File
import java.net.URI

object DesktopUtils {

    fun openUrl(url: String) {
        if (url.isBlank()) return
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(url))
            } else {
                startDetached("rundll32", "url.dll,FileProtocolHandler", url)
            }
        } catch (e: Exception) {
            AppLog.w("DesktopUtils", "无法打开网页 $url：${e.message}")
        }
    }

    fun openDirectory(dir: File, createIfMissing: Boolean = false) {
        val target = if (dir.isFile) dir.parentFile ?: dir else dir
        if (!target.exists()) {
            if (createIfMissing) {
                target.mkdirs()
            } else {
                AppLog.w("DesktopUtils", "目录不存在，已跳过打开：${target.absolutePath}")
                return
            }
        }
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(target)
            } else {
                startDetached("explorer.exe", target.absolutePath)
            }
        } catch (e: Exception) {
            AppLog.w("DesktopUtils", "无法在资源管理器中打开目录 ${target.absolutePath}：${e.message}")
        }
    }

    fun openFile(file: File) {
        if (!file.exists()) return
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(file)
            } else {
                startDetached("explorer.exe", file.absolutePath)
            }
        } catch (e: Exception) {
            AppLog.w("DesktopUtils", "无法打开文件 ${file.absolutePath}：${e.message}")
        }
    }

    /**
     * 已知支持外挂字幕传参启动的常用第三方播放器
     */
    data class KnownPlayer(
        val name: String,
        val exeFile: File,
    )

    /**
     * 自动探测系统中安装的专业播放器（PotPlayer、VLC、mpv 等）
     */
    fun detectInstalledPlayers(): List<KnownPlayer> {
        val candidates = listOf(
            // PotPlayer 64-bit & 32-bit
            "PotPlayer" to File("C:\\Program Files\\DAUM\\PotPlayer\\PotPlayer64.exe"),
            "PotPlayer" to File("C:\\Program Files (x86)\\DAUM\\PotPlayer\\PotPlayer.exe"),
            "PotPlayer" to File(System.getProperty("user.home") + "\\AppData\\Local\\DAUM\\PotPlayer\\PotPlayer64.exe"),
            // VLC Media Player
            "VLC" to File("C:\\Program Files\\VideoLAN\\VLC\\vlc.exe"),
            "VLC" to File("C:\\Program Files (x86)\\VideoLAN\\VLC\\vlc.exe"),
            // mpv
            "mpv" to File("C:\\Program Files\\mpv\\mpv.exe"),
            "mpv" to File("C:\\mpv\\mpv.exe"),
        )
        return candidates.filter { it.second.isFile && it.second.canExecute() }
            .distinctBy { it.second.absolutePath }
            .map { KnownPlayer(it.first, it.second) }
    }

    /**
     * 使用指定播放器或自动探测专业播放器播放视频，并自动挂载 .ass 弹幕字幕
     */
    fun playVideoWithDanmaku(
        videoFile: File,
        assFile: File? = null,
        customPlayerPath: String? = null,
        autoLoadDanmaku: Boolean = true,
    ) {
        if (!videoFile.exists()) return

        // 1. 尝试使用用户自定义指定的播放器
        val playerExe: File? = customPlayerPath?.trim()?.takeIf { it.isNotBlank() }?.let { File(it) }
            ?.takeIf { it.isFile && it.canExecute() }
            ?: detectInstalledPlayers().firstOrNull()?.exeFile

        val hasSubtitle = autoLoadDanmaku && assFile != null && assFile.isFile && assFile.exists()

        if (playerExe != null && playerExe.exists()) {
            try {
                val exeName = playerExe.name.lowercase()
                val cmd = mutableListOf<String>()

                when {
                    exeName.contains("potplayer") -> {
                        cmd += playerExe.absolutePath
                        cmd += videoFile.absolutePath
                        if (hasSubtitle) {
                            cmd += assFile!!.absolutePath
                        }
                    }
                    exeName.contains("vlc") -> {
                        cmd += playerExe.absolutePath
                        cmd += videoFile.absolutePath
                        if (hasSubtitle) {
                            cmd += "--sub-file=${assFile!!.absolutePath}"
                        }
                    }
                    exeName.contains("mpv") -> {
                        cmd += playerExe.absolutePath
                        cmd += videoFile.absolutePath
                        if (hasSubtitle) {
                            cmd += "--sub-file=${assFile!!.absolutePath}"
                        }
                    }
                    else -> {
                        cmd += playerExe.absolutePath
                        cmd += videoFile.absolutePath
                        if (hasSubtitle) {
                            cmd += assFile!!.absolutePath
                        }
                    }
                }

                AppLog.i("DesktopUtils", "调用播放器启动：${playerExe.name}，挂载弹幕：$hasSubtitle")
                startDetached(*cmd.toTypedArray())
                return
            } catch (e: Exception) {
                AppLog.w("DesktopUtils", "调用播放器 ${playerExe.absolutePath} 失败：${e.message}，回退到默认方式")
            }
        }

        // 2. 回退到系统默认关联播放器
        openFile(videoFile)
    }

    data class ExternalStreamLaunchResult(
        val launched: Boolean,
        val playerName: String? = null,
        val message: String,
    )

    /**
     * 使用本地专业播放器（PotPlayer / VLC / mpv 或自定义路径）直接播放直播流 URL：
     * - 当传入本地同源中继流（`http://127.0.0.1:...flv`，无 Header 依赖）时，三款播放器均可零额外流量直接播放；
     * - 当传入需自定义 HTTP Header 的直连直播流时，优先挑选 `mpv`（支持 `--http-header-fields`）或传递 `Referer`/`User-Agent` 给 VLC。
     */
    fun playStreamUrl(
        url: String,
        headers: Map<String, String> = emptyMap(),
        title: String? = null,
        customPlayerPath: String? = null,
    ): ExternalStreamLaunchResult {
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty()) {
            return ExternalStreamLaunchResult(false, null, "直播流地址为空")
        }
        val installed = detectInstalledPlayers()
        val customExe = customPlayerPath?.trim()?.takeIf { it.isNotBlank() }?.let { File(it) }
            ?.takeIf { it.isFile && it.canExecute() }
        val needsHeaders = headers.isNotEmpty()
        val playerExe: File? = when {
            customExe != null -> customExe
            needsHeaders -> installed.firstOrNull { it.name.equals("mpv", ignoreCase = true) }?.exeFile
                ?: installed.firstOrNull()?.exeFile
            else -> installed.firstOrNull()?.exeFile
        }
        if (playerExe == null) {
            return ExternalStreamLaunchResult(
                launched = false,
                playerName = null,
                message = "未检测到 PotPlayer、VLC 或 mpv，请在系统设置中指定外部播放器路径",
            )
        }
        val exeName = playerExe.name.lowercase()
        val cleanTitle = title?.replace("\r", "")?.replace("\n", "")?.trim().orEmpty()
        val cmd = mutableListOf(playerExe.absolutePath)
        when {
            exeName.contains("mpv") -> {
                if (cleanTitle.isNotEmpty()) {
                    cmd += "--force-media-title=$cleanTitle"
                }
                headers.forEach { (k, v) ->
                    val ck = k.replace("\r", "").replace("\n", "").trim()
                    val cv = v.replace("\r", "").replace("\n", "").trim()
                    if (ck.isEmpty() || cv.isEmpty()) return@forEach
                    when {
                        ck.equals("user-agent", ignoreCase = true) -> cmd += "--user-agent=$cv"
                        ck.equals("referer", ignoreCase = true) -> cmd += "--referrer=$cv"
                        else -> cmd += "--http-header-fields-append=$ck: $cv"
                    }
                }
                cmd += cleanUrl
            }
            exeName.contains("vlc") -> {
                headers.entries.firstOrNull { it.key.equals("referer", ignoreCase = true) }?.value?.trim()
                    ?.takeIf { it.isNotEmpty() }?.let { cmd += "--http-referrer=$it" }
                headers.entries.firstOrNull { it.key.equals("user-agent", ignoreCase = true) }?.value?.trim()
                    ?.takeIf { it.isNotEmpty() }?.let { cmd += "--http-user-agent=$it" }
                if (cleanTitle.isNotEmpty()) {
                    cmd += "--meta-title=$cleanTitle"
                }
                cmd += cleanUrl
            }
            else -> {
                cmd += cleanUrl
            }
        }
        return try {
            AppLog.i("DesktopUtils", "调用外部播放器播放直播流：${playerExe.name}（headers=${headers.size}）")
            startDetached(*cmd.toTypedArray())
            val note = if (needsHeaders && exeName.contains("potplayer")) {
                "已交由 ${playerExe.name} 打开（若该平台校验防盗链，开启录制或回放后可通过本地同源零流量播放）"
            } else {
                "已交由 ${playerExe.name} 打开直播流"
            }
            ExternalStreamLaunchResult(true, playerExe.name, note)
        } catch (e: Exception) {
            AppLog.w("DesktopUtils", "调用外部播放器播放直播流失败：${e.message}")
            ExternalStreamLaunchResult(false, playerExe.name, "启动外部播放器失败：${e.message ?: ""}")
        }
    }

    private fun startDetached(vararg cmd: String) {
        val process = ProcessBuilder(*cmd)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        runCatching { process.outputStream.close() }
    }
}
